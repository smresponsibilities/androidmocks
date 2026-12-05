"""Collect authoritative GHSA severity and patch evidence for the frozen OSV matches.
No version upgrades, exploitability claims or automatic risk acceptance.
"""
import argparse
from collections import Counter
import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import zipfile
from scripts.audit_canonical_artifacts import SOURCE_SHA, SOURCE_COMMIT, open_evidence, advisory_scope

REVIEW_SHA="1ae05c442dd7b9675bb37fc8cd4c0711c25b91ec662c51457112a316d3c8e63e"
ID=re.compile(r"GHSA-[23456789cfghjmpqrvwx]{4}-[23456789cfghjmpqrvwx]{4}-[23456789cfghjmpqrvwx]{4}")
SEVERITIES={"low","medium","high","critical"}

def build_evidence(coordinate, lines):
    exact=re.compile(r"(?<![A-Za-z0-9_.:-])"+re.escape(coordinate)+r"(?![A-Za-z0-9_.:-])")
    selected,substituted=[],[]
    for line in lines:
        m=exact.search(line)
        if not m:
            raise ValueError("Unexpected build evidence")
        (substituted if line[m.end():].lstrip().startswith("->") else selected).append(line)
    return {"selected_lines":selected,"substituted_lines":substituted}

def get_advisory(advisory):
    if not ID.fullmatch(advisory):
        raise ValueError("Invalid GHSA ID")
    result=subprocess.run(["gh","api","--method","GET","/advisories/"+advisory,
                           "-H","Accept: application/vnd.github+json"],
                          check=True,capture_output=True,text=True,timeout=30)
    return json.loads(result.stdout)

def detail(advisory,data,coordinate):
    if data.get("ghsa_id")!=advisory:
        raise ValueError("Advisory identity mismatch")
    group,module,version=coordinate.split(":")
    severity=data.get("severity")
    entries=[]
    for v in data.get("vulnerabilities",[]):
        package=v.get("package") or {}
        if package.get("ecosystem")=="maven" and package.get("name")==group+":"+module:
            entries.append({"vulnerable_version_range":v.get("vulnerable_version_range"),
                            "first_patched_version":v.get("first_patched_version")})
    status="review_required"
    if severity not in SEVERITIES or not entries or any(not x["vulnerable_version_range"] for x in entries):
        status="incomplete"
    if data.get("withdrawn_at"):
        status="withdrawn_review_required"
    return {"ghsa_id":advisory,"coordinate":coordinate,"severity":severity,
            "cve_id":data.get("cve_id"),"summary":data.get("summary"),"url":data.get("html_url"),
            "updated_at":data.get("updated_at"),"withdrawn_at":data.get("withdrawn_at"),
            "cvss":data.get("cvss"),"matching_package_ranges":entries,"status":status,
            "scope_note":"Range evidence from GHSA; affected-version match from frozen OSV query, not a reachability or patch guarantee."}

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("source",type=Path)
    p.add_argument("review",type=Path)
    p.add_argument("output",type=Path)
    args=p.parse_args()
    inventory,advisories,build,_=open_evidence(args.source)
    scopes=advisory_scope(inventory,advisories,build)
    raw=args.review.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=REVIEW_SHA:
        raise ValueError("Scope evidence digest mismatch")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        if len(z.namelist())!=len(set(z.namelist())):
            raise ValueError("Duplicate evidence member")
        prior=json.loads(z.read("advisory-scope.json"))
        if prior!=scopes:
            raise ValueError("Scope evidence differs from frozen source")
    ids=sorted({i for row in scopes for i in row["advisory_ids"]})
    if len(scopes)!=20 or len(ids)!=51 or sum(len(row["advisory_ids"]) for row in scopes)!=91:
        raise ValueError("Unexpected frozen advisory inventory")
    args.output.mkdir(parents=True,exist_ok=True)
    records={}
    with (args.output/"advisories.jsonl").open("x") as out:
        for i in ids:
            try:
                records[i]=get_advisory(i)
            except (OSError,subprocess.SubprocessError,ValueError) as exc:
                records[i]={"error":type(exc).__name__}
            out.write(json.dumps({"ghsa_id":i,"data":records[i]})+"\n")
            out.flush()
    rows=[]
    for row in scopes:
        build_scope=build_evidence(row["coordinate"],row["build_environment_matches"])
        for i in row["advisory_ids"]:
            try:
                d=detail(i,records[i],row["coordinate"])
            except (ValueError,KeyError,TypeError) as exc:
                d={"ghsa_id":i,"coordinate":row["coordinate"],"severity":None,"status":"incomplete","error":type(exc).__name__}
            rows.append(dict(d,scope=row["scope"],selected_scopes=row["selected_scopes"],
                             utp_evidence=row["utp_evidence"],build_evidence=build_scope))
    summary={"source_sha256":SOURCE_SHA,"source_commit":SOURCE_COMMIT,"review_sha256":REVIEW_SHA,
             "coordinates":len(scopes),"unique_advisories":len(ids),"pairs":len(rows),
             "severity_counts_by_pair":dict(Counter(x["severity"] or "unknown" for x in rows)),
             "statuses":dict(Counter(x["status"] for x in rows)),
             "scope":"Evidence only; unknown severity blocks review, all known advisories still require risk disposition."}
    (args.output/"review.json").write_text(json.dumps({"summary":summary,"rows":rows},indent=2)+"\n")
    print(json.dumps(summary,indent=2))
    if any(x["status"]=="incomplete" for x in rows):
        raise SystemExit("Advisory evidence incomplete")

if __name__=="__main__":
    main()
