"""Verify every generated Maven POM/module metadata checksum from the frozen B01 archive.

Only canonical repository bytes are accepted. Missing or mismatched metadata
blocks this gate; no lock or verification XML is installed by this script.
"""
import argparse
from collections import Counter
import concurrent.futures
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive",type=Path)
    parser.add_argument("output",type=Path)
    args = parser.parse_args()
    _,_,_,manifest_count = open_evidence(args.archive)
    raw = args.archive.read_bytes()
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("Source archive changed")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        rows,total = parse_metadata(z.read("gradle/verification-metadata.xml"))
    args.output.mkdir(parents=True,exist_ok=True)
    counts=Counter()
    with (args.output/"metadata-review.jsonl").open("x") as out:
        with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
            for row in pool.map(verify,rows):
                out.write(json.dumps(row)+"\n")
                out.flush()
                counts[row["status"]]+=1
                print(row["coordinate"],row["filename"],row["status"],flush=True)
    summary={"source_commit":SOURCE_COMMIT,"source_archive_sha256":SOURCE_SHA,
             "manifest_members":manifest_count,"verification_entries":total,
             "metadata_entries":len(rows),"binary_entries_not_audited_here":total-len(rows),
             "statuses":dict(counts),"scope":"Canonical Maven POM/module bytes only. No signature, binary or full trust clearance."}
    (args.output/"summary.json").write_text(json.dumps(summary,indent=2)+"\n")
    if counts["byte_match"] != len(rows):
        raise SystemExit("Canonical metadata verification incomplete")


if __name__ == "__main__":
    main()
