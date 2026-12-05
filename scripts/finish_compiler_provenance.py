"""Finish two redirect-blocked compiler artifacts using exact publisher assets."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import zipfile

from scripts.audit_canonical_artifacts import SOURCE_SHA, SOURCE_COMMIT, open_evidence
from scripts.audit_canonical_binary import binary_rows, key, urls, REVIEW_SHA

PRIOR_SHA = "683784ee234795d1eb19ac278c9e7b26bae7ad320dabdcc22b1c9affb982437b"
ASSETS = {
    "2.4.0": (587835542, 60351320, "c2b25e8c1c93ec416ba4327f5e31eaec0f0c8847241b9353e294b8db9dce564f"),
    "2.4.20": (587891620, 58593245, "cf97161430683fb9af96dc6a7017ffae1fe8737b80d12eee11f2fe3e76f8ded8"),
}


def check_asset(row, release):
    version = row["coordinate"].split(":")[-1]
    asset_id, size, digest = ASSETS[version]
    name = f"kotlin-compiler-embeddable-{version}.jar"
    url = f"https://github.com/JetBrains/kotlin/releases/download/v{version}/{name}"
    if (row["coordinate"] != f"org.jetbrains.kotlin:kotlin-compiler-embeddable:{version}"
            or row["filename"] != name or row["sha256"] != digest
            or release.get("tag_name") != f"v{version}" or release.get("draft") is not False
            or release.get("prerelease") is not False):
        raise ValueError("Publisher release identity mismatch")
    assets = [a for a in release["assets"] if a["name"] == name]
    if len(assets) != 1:
        raise ValueError("Missing or ambiguous asset")
    a = assets[0]
    if (a["id"] != asset_id or a["size"] != size or a.get("digest") != "sha256:"+digest
            or a["browser_download_url"] != url or a.get("state") != "uploaded"):
        raise ValueError("Publisher asset metadata mismatch")
    return a


def verify_publisher(row):
    version = row["coordinate"].split(":")[-1]
    result = subprocess.run(["gh","api",f"repos/JetBrains/kotlin/releases/tags/v{version}"],
                            check=True,capture_output=True,text=True,timeout=30)
    asset = check_asset(row,json.loads(result.stdout))
    with tempfile.TemporaryDirectory() as directory:
        dest = Path(directory)/row["filename"]
        subprocess.run(["gh","release","download",f"v{version}","--repo","JetBrains/kotlin",
                        "--pattern",row["filename"],"--output",str(dest)],check=True,timeout=180)
        if dest.stat().st_size != asset["size"]:
            raise ValueError("Downloaded asset size mismatch")
        with dest.open("rb") as stream:
            actual=hashlib.file_digest(stream,"sha256").hexdigest()
        if actual != row["sha256"]:
            raise ValueError("Downloaded publisher bytes mismatch")
    return dict(row,status="byte_match",canonical_sha256=actual,bytes=asset["size"],
                url=asset["browser_download_url"],publisher_asset_id=asset["id"],
                evidence="official_jetbrains_release_bytes")


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("source",type=Path)
    p.add_argument("prior",type=Path)
    p.add_argument("output",type=Path)
    a=p.parse_args()
    open_evidence(a.source)
    raw=a.source.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=SOURCE_SHA:
        raise ValueError("Source digest changed")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        expected={key(r):r for r in binary_rows(z.read("gradle/verification-metadata.xml"))}
    raw=a.prior.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=PRIOR_SHA:
        raise ValueError("Prior archive digest mismatch")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        if len(z.namelist())!=len(set(z.namelist())):
            raise ValueError("Duplicate archive member")
        summary=json.loads(z.read("summary.json"))
        rows=[json.loads(l) for l in z.read("binary-review.jsonl").splitlines()]
    if (summary["source_commit"]!=SOURCE_COMMIT or summary["source_sha256"]!=SOURCE_SHA
            or summary["review_sha256"]!=REVIEW_SHA or summary["statuses"]!={"byte_match":325,"unavailable":2}):
        raise ValueError("Prior report identity mismatch")
    seen=set()
    pending=[]
    complete={}
    for row in rows:
        k=key(row)
        if k in seen or k not in expected or row["sha256"]!=expected[k]["sha256"]:
            raise ValueError("Prior identity mismatch")
        seen.add(k)
        if row["status"]=="byte_match":
            if row["canonical_sha256"]!=row["sha256"] or row["url"] not in urls(expected[k]) or not 0<row["bytes"]<=128*1024*1024:
                raise ValueError("Invalid prior match")
            complete[k]=dict(row,evidence="prior_binary_archive")
        elif row["status"]=="unavailable" and row.get("error")=="Unexpected repository redirect":
            pending.append(expected[k])
        else:
            raise ValueError("Unexpected previous failure")
    if seen!=set(expected) or len(complete)!=325 or {r["coordinate"] for r in pending}!={f"org.jetbrains.kotlin:kotlin-compiler-embeddable:{v}" for v in ASSETS}:
        raise ValueError("Unexpected pending coverage")
    a.output.mkdir(parents=True,exist_ok=True)
    for item in pending:
        try:
            complete[key(item)]=verify_publisher(item)
        except (OSError,ValueError,KeyError,subprocess.SubprocessError) as exc:
            complete[key(item)]=dict(item,status="unavailable",error=type(exc).__name__)
        (a.output/"binary-review.jsonl").write_text("".join(json.dumps(complete[k])+"\n" for k in expected if k in complete))
    n=sum(row["status"]=="byte_match" for row in complete.values())
    report={"source_sha256":SOURCE_SHA,"source_commit":SOURCE_COMMIT,"prior_sha256":PRIOR_SHA,
            "binary_entries":len(expected),"verified":n,"publisher_verified":n-325,
            "scope":"Canonical repository or exact official publisher asset bytes, not signature or security clearance"}
    (a.output/"summary.json").write_text(json.dumps(report,indent=2)+"\n")
    print(json.dumps(report,indent=2))
    if n!=327:
        raise SystemExit("Binary provenance remains incomplete")

if __name__=="__main__":
    main()
