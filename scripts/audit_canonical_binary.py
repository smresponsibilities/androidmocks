"""Reconcile every binary checksum in frozen B01 XML, then optionally verify remaining bytes.

Preparation performs no Maven requests. Execution is deliberately separate from
the metadata audit to avoid simultaneous repository traffic.
"""
import argparse
from collections import Counter
import hashlib
import io
import json
from pathlib import Path
from urllib.parse import urlsplit
import urllib.error
import xml.etree.ElementTree as ET
import zipfile

from scripts.audit_canonical_artifacts import (
    SOURCE_SHA, SOURCE_COMMIT, HASH, TOKEN, CENTRAL, GOOGLE, fetch, open_evidence,
    selected, artifact_url,
)
from scripts.audit_canonical_metadata import NS, GOOGLE_PREFIXES, GOOGLE_GROUPS, RateLimitedReader

REVIEW_SHA = "1ae05c442dd7b9675bb37fc8cd4c0711c25b91ec662c51457112a316d3c8e63e"
LIMIT = 128 * 1024 * 1024


def key(row):
    return row["coordinate"], row["filename"]


def binary_rows(raw):
    root = ET.fromstring(raw)
    if root.findtext("v:configuration/v:verify-metadata", namespaces=NS) != "true":
        raise ValueError("Metadata verification must be enabled")
    rows, seen = [], set()
    for node in root.findall(".//v:component", NS):
        coordinate = ":".join(node.attrib[k] for k in ("group","name","version"))
        for item in node.findall("v:artifact", NS):
            name = item.attrib["name"]
            if not name.endswith((".aar",".jar")):
                continue
            row = {"coordinate": coordinate, "filename": name}
            if key(row) in seen:
                raise ValueError("Duplicate binary identity")
            seen.add(key(row))
            urls(row)
            digests = item.findall("v:sha256", NS)
            if len(digests) != 1 or not HASH.fullmatch(digests[0].get("value","")):
                raise ValueError("Missing or ambiguous binary digest")
            row["sha256"] = digests[0].get("value")
            rows.append(row)
    if not rows:
        raise ValueError("Empty binary inventory")
    return rows


def urls(row):
    group,module,version = row["coordinate"].split(":")
    name = row["filename"]
    if not all(TOKEN.fullmatch(v) and ".." not in v for v in (group,module,version,name)):
        raise ValueError("Invalid binary identity")
    stem = module+"-"+version
    if not name.endswith((".aar",".jar")):
        raise ValueError("Unexpected binary extension")
    if name.startswith((stem+".",stem+"-")):
        published=name
    elif (group.startswith("androidx.") and module.endswith("-android")
            and name==module.removesuffix("-android")+"-release.aar"):
        published=stem+".aar"
    else:
        raise ValueError("Unexpected canonical binary filename")
    suffix = group.replace(".","/")+"/"+module+"/"+version+"/"+published
    if group.startswith(GOOGLE_PREFIXES) or group in GOOGLE_GROUPS:
        return [GOOGLE+suffix]
    return [CENTRAL+suffix,GOOGLE+suffix]


def reconcile(rows, review, inventory):
    if review["source_archive_sha256"] != SOURCE_SHA or review["source_commit"] != SOURCE_COMMIT:
        raise ValueError("Review source identity mismatch")
    expected = {key(r):r for r in selected(inventory)}
    by_key = {key(r):r for r in rows}
    matched, seen = {}, set()
    for prior in review["artifacts"]:
        k = key(prior)
        if k in seen or k not in expected:
            raise ValueError("Prior selected identity mismatch")
        seen.add(k)
        item = expected[k]
        if (prior["status"] != "byte_match" or prior["sha256"] != item["sha256"]
                or prior["canonical_sha256"] != item["sha256"]
                or prior["bytes"] != item["bytes"] or prior["canonical_bytes"] != item["bytes"]
                or prior["scopes"] != item["scopes"]
                or prior["scope_occurrences"] != item["scope_occurrences"]):
            raise ValueError("Invalid selected match")
        # Frozen audit used standard filenames and known AndroidX aliases. No
        # fetching metadata or trusting arbitrary URL paths during preparation.
        url,_ = artifact_url(item, lambda *_: (_ for _ in ()).throw(ValueError("Unexpected metadata alias")))
        if prior["url"] != url:
            raise ValueError("Selected canonical URL mismatch")
        canonical_name = urlsplit(url).path.rsplit("/",1)[-1]
        candidates = {(prior["coordinate"], name) for name in (prior["filename"],canonical_name)}
        candidates = {k for k in candidates if k in by_key and by_key[k]["sha256"]==prior["sha256"]
                      and url in urls(by_key[k])}
        if len(candidates)!=1:
            raise ValueError("Selected binary missing or ambiguous in XML")
        binary_key = candidates.pop()
        if binary_key in matched:
            raise ValueError("Duplicate canonical XML match")
        matched[binary_key] = dict(by_key[binary_key],status="byte_match",
                                  canonical_sha256=prior["sha256"],bytes=prior["bytes"],
                                  url=url,evidence="prior_selected_review")
    if seen != set(expected) or len(matched) != 67 or len(rows) != 327:
        raise ValueError("Frozen binary coverage mismatch")
    return matched


def verify(row, read=fetch):
    report = dict(row,attempts=[])
    for url in urls(row):
        try:
            data = read(url,LIMIT)
        except urllib.error.HTTPError as exc:
            report["attempts"].append({"url":url,"http_status":exc.code})
            if exc.code == 404:
                continue
            return dict(report,status="unavailable",error="HTTP "+str(exc.code))
        except Exception as exc:
            return dict(report,status="unavailable",error=str(exc)[:300])
        actual = hashlib.sha256(data).hexdigest()
        return dict(report,url=url,bytes=len(data),canonical_sha256=actual,
                    status="byte_match" if data and actual==row["sha256"] else "mismatch")
    return dict(report,status="unavailable",error="Canonical binary not found")


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("source",type=Path)
    p.add_argument("review",type=Path)
    p.add_argument("output",type=Path)
    p.add_argument("--execute",action="store_true")
    a=p.parse_args()
    inventory,_,_,manifest_count=open_evidence(a.source)
    raw=a.source.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=SOURCE_SHA:
        raise ValueError("Source archive changed")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        rows=binary_rows(z.read("gradle/verification-metadata.xml"))
    raw=a.review.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=REVIEW_SHA:
        raise ValueError("Selected review digest mismatch")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        if len(z.namelist())!=len(set(z.namelist())):
            raise ValueError("Duplicate review ZIP member")
        review=json.loads(z.read("report.json"))
    matched=reconcile(rows,review,inventory)
    pending=[r for r in rows if key(r) not in matched]
    if len(pending)!=260:
        raise ValueError("Unexpected remaining coverage")
    a.output.mkdir(parents=True,exist_ok=True)
    (a.output/"plan.json").write_text(json.dumps({"source_commit":SOURCE_COMMIT,
        "source_sha256":SOURCE_SHA,"review_sha256":REVIEW_SHA,"manifest_members":manifest_count,
        "binary_entries":len(rows),"prior_verified":len(matched),"remaining":len(pending),
        "remaining_entries":pending,"mode":"execute" if a.execute else "prepare_only"},indent=2)+"\n")
    print(f"Binary XML entries {len(rows)}; prior exact canonical matches {len(matched)}; remaining {len(pending)}")
    if not a.execute:
        return
    reader=RateLimitedReader()
    counts=Counter()
    with (a.output/"binary-review.jsonl").open("x") as out:
        for item in rows:
            row=matched[key(item)] if key(item) in matched else dict(verify(item,reader),evidence="current_request")
            out.write(json.dumps(row)+"\n")
            out.flush()
            counts[row["status"]]+=1
            print(row["coordinate"],row["filename"],row["status"],flush=True)
    (a.output/"summary.json").write_text(json.dumps({"source_commit":SOURCE_COMMIT,
        "source_sha256":SOURCE_SHA,"review_sha256":REVIEW_SHA,"statuses":dict(counts),
        "scope":"canonical bytes only; not signatures or full provenance clearance"},indent=2)+"\n")
    if counts["byte_match"]!=len(rows):
        raise SystemExit("Canonical binary review incomplete")


if __name__=="__main__":
    main()
