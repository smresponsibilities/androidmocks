"""Verify every generated Maven POM/module metadata checksum from the frozen B01 archive.

Only canonical repository bytes are accepted. Missing or mismatched metadata
blocks this gate; no lock or verification XML is installed by this script.
"""
import argparse
from collections import Counter
import time
from email.utils import parsedate_to_datetime
import hashlib
import io
import json
from pathlib import Path
import urllib.error
import xml.etree.ElementTree as ET
import zipfile

from scripts.audit_canonical_artifacts import (SOURCE_SHA, SOURCE_COMMIT, HASH, TOKEN,
    CENTRAL, GOOGLE, fetch, open_evidence)

NS = {"v": "https://schema.gradle.org/dependency-verification"}
LIMIT = 4 * 1024 * 1024
# Google Maven owns AndroidX and AGP publications. Other known source groups
# are checked at canonical Central; exact 404 may additionally check Google.
# No arbitrary URLs or redirects, and no fallback after a byte mismatch.
GOOGLE_PREFIXES = ("androidx.", "com.android.")
GOOGLE_GROUPS = {"com.android", "com.google.testing.platform"}


def parse_metadata(raw):
    root = ET.fromstring(raw)
    if root.findtext("v:configuration/v:verify-metadata", namespaces=NS) != "true":
        raise ValueError("Expected metadata verification enabled")
    rows = []
    identities = set()
    for node in root.findall(".//v:component", NS):
        group, module, version = (node.attrib[k] for k in ("group", "name", "version"))
        if not all(TOKEN.fullmatch(x) and ".." not in x for x in (group, module, version)):
            raise ValueError("Invalid component identity")
        for item in node.findall("v:artifact", NS):
            name = item.attrib["name"]
            key = (group, module, version, name)
            if key in identities:
                raise ValueError("Duplicate artifact identity")
            identities.add(key)
            if not name.endswith((".pom", ".module")):
                continue
            if name not in (module + "-" + version + ".pom", module + "-" + version + ".module"):
                raise ValueError("Nonstandard metadata filename")
            digests = item.findall("v:sha256", NS)
            if len(digests) != 1 or not HASH.fullmatch(digests[0].get("value", "")):
                raise ValueError("Missing or ambiguous SHA256")
            rows.append({"coordinate": ":".join((group,module,version)), "filename":name,
                         "sha256":digests[0].attrib["value"]})
    if not rows:
        raise ValueError("Empty metadata inventory")
    return rows, len(identities)


def urls(row):
    group, module, version = row["coordinate"].split(":")
    name = row["filename"]
    if not all(TOKEN.fullmatch(x) and ".." not in x for x in (group,module,version,name)):
        raise ValueError("Invalid metadata path")
    if name not in (module+"-"+version+".pom", module+"-"+version+".module"):
        raise ValueError("Unexpected metadata filename")
    suffix = group.replace(".", "/")+"/"+module+"/"+version+"/"+name
    if group.startswith(GOOGLE_PREFIXES) or group in GOOGLE_GROUPS:
        return [GOOGLE+suffix]
    return [CENTRAL+suffix, GOOGLE+suffix]


def verify(row, read=fetch):
    report = dict(row, attempts=[])
    for url in urls(row):
        try:
            data = read(url, LIMIT)
        except urllib.error.HTTPError as exc:
            report["attempts"].append({"url":url,"http_status":exc.code})
            if exc.code == 404:
                continue
            return dict(report,status="unavailable",error="HTTP "+str(exc.code))
        except Exception as exc:
            report["attempts"].append({"url":url,"error":str(exc)[:300]})
            return dict(report,status="unavailable",error="Canonical transport failure")
        actual = hashlib.sha256(data).hexdigest()
        return dict(report, url=url, bytes=len(data), canonical_sha256=actual,
                    status="byte_match" if actual == row["sha256"] else "mismatch")
    return dict(report,status="unavailable",error="Canonical metadata not found")


PRIOR_SHA = "447a3f0819f2b11d423a3183eed763ff70b236e9561b261ae5eef0c577aa6874"


def resume_matches(path, expected):
    """Retain only exact successful rows from a digest-pinned prior audit."""
    raw = path.read_bytes()
    if hashlib.sha256(raw).hexdigest() != PRIOR_SHA:
        raise ValueError("Prior audit archive SHA256 mismatch")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        if len(z.namelist()) != len(set(z.namelist())):
            raise ValueError("Duplicate prior archive member")
        summary = json.loads(z.read("summary.json"))
        rows = [json.loads(line) for line in z.read("metadata-review.jsonl").splitlines()]
    if summary["source_archive_sha256"] != SOURCE_SHA or summary["source_commit"] != SOURCE_COMMIT:
        raise ValueError("Prior source identity mismatch")
    by_key = {(r["coordinate"],r["filename"]):r for r in expected}
    seen, matched = set(), {}
    for row in rows:
        key = row["coordinate"],row["filename"]
        if key in seen or key not in by_key or row["sha256"] != by_key[key]["sha256"]:
            raise ValueError("Prior audit row identity mismatch")
        seen.add(key)
        if row["status"] == "byte_match":
            if row["canonical_sha256"] != row["sha256"] or row["url"] not in urls(by_key[key]) or not 0 < row["bytes"] <= LIMIT:
                raise ValueError("Invalid prior match")
            matched[key] = dict(row, evidence="prior_verified_archive")
        elif row["status"] != "unavailable" or row.get("error") != "HTTP 429":
            raise ValueError("Unexpected prior failure; do not discard mismatch")
    if seen != set(by_key) or len(matched) != 186 or len(rows) != 472:
        raise ValueError("Prior coverage mismatch")
    return matched


class RateLimitedReader:
    """Serial requests, bounded Retry-After handling, fail closed on repeated 429."""
    def __init__(self, read=fetch, sleep=time.sleep, clock=time.monotonic, wall=time.time):
        self.read, self.sleep, self.clock, self.wall = read, sleep, clock, wall
        self.last = None
        self.blocked = False

    def __call__(self, url, limit):
        if self.blocked:
            raise OSError("Rate limit circuit open; request not sent")
        for attempt in range(3):
            now = self.clock()
            if self.last is not None:
                self.sleep(max(0, 1.25 - (now-self.last)))
            self.last = self.clock()
            try:
                return self.read(url,limit)
            except urllib.error.HTTPError as exc:
                if exc.code != 429:
                    raise
                header = exc.headers.get("Retry-After") if exc.headers else None
                wait = 30 * (attempt+1)
                if header:
                    try:
                        delay = float(header)
                    except ValueError:
                        try:
                            delay = parsedate_to_datetime(header).timestamp()-self.wall()
                        except (ValueError, TypeError, OverflowError):
                            delay = wait
                    wait = max(wait,delay)
                if attempt == 2 or wait > 120:
                    self.blocked = True
                    raise
                self.sleep(wait)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive",type=Path)
    parser.add_argument("output",type=Path)
    parser.add_argument("--prior",type=Path,required=True)
    args = parser.parse_args()
    _,_,_,manifest_count = open_evidence(args.archive)
    raw = args.archive.read_bytes()
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("Source archive changed")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        rows,total = parse_metadata(z.read("gradle/verification-metadata.xml"))
    args.output.mkdir(parents=True,exist_ok=True)
    prior=resume_matches(args.prior,rows)
    reader=RateLimitedReader()
    counts=Counter()
    with (args.output/"metadata-review.jsonl").open("x") as out:
        for item in rows:
            key=item["coordinate"],item["filename"]
            row=prior[key] if key in prior else dict(verify(item,reader),evidence="current_request")
            out.write(json.dumps(row)+"\n")
            out.flush()
            counts[row["status"]]+=1
            print(row["coordinate"],row["filename"],row["status"],flush=True)
    summary={"source_commit":SOURCE_COMMIT,"source_archive_sha256":SOURCE_SHA,
             "manifest_members":manifest_count,"verification_entries":total,
             "metadata_entries":len(rows),"binary_entries_not_audited_here":total-len(rows),
             "statuses":dict(counts),"reused_verified_matches":len(prior),"scope":"Canonical Maven POM/module bytes only. No signature, binary or full trust clearance."}
    (args.output/"summary.json").write_text(json.dumps(summary,indent=2)+"\n")
    if counts["byte_match"] != len(rows):
        raise SystemExit("Canonical metadata verification incomplete")


if __name__ == "__main__":
    main()
