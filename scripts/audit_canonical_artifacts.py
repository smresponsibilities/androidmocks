"""Audit selected public Maven artifact bytes against an exact prior CI archive.

Canonical HTTPS byte equivalence is not a publisher signature, SBOM, or
vulnerability reachability determination. No generated trust metadata is installed.
"""
import argparse
import concurrent.futures
import hashlib
import io
import json
from pathlib import Path
import re
import urllib.request
import zipfile

SOURCE_SHA = "2b797d58c34278b6a09bb934a04dab75d3757187abb18ff3f5c76e3313c7ab42"
SOURCE_COMMIT = "71e84cdf5aa03a8661ce58138d6435f98517608c"
SCOPES = ("debugRuntimeClasspath", "releaseRuntimeClasspath", "debugUnitTestRuntimeClasspath", "debugAndroidTestRuntimeClasspath")
TOKEN = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.+-]{0,199}")
HASH = re.compile(r"[a-f0-9]{64}")
CENTRAL = "https://repo.maven.apache.org/maven2/"
GOOGLE = "https://dl.google.com/dl/android/maven2/"
CENTRAL_GROUPS = {"com.google.android.filament", "com.google.guava", "org.jetbrains", "org.jetbrains.kotlin", "org.jetbrains.kotlinx", "org.jspecify", "junit", "org.hamcrest"}


def open_evidence(path):
    data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != SOURCE_SHA:
        raise ValueError("Source archive SHA256 mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        names = z.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate ZIP member")
        manifest = {}
        for line in z.read("SHA256SUMS").decode().splitlines():
            digest, name = line.split("  ", 1)
            name = name.removeprefix("./")
            if name in manifest or not HASH.fullmatch(digest):
                raise ValueError("Invalid evidence manifest")
            manifest[name] = digest
        if set(manifest) != set(names) - {"SHA256SUMS"}:
            raise ValueError("Incomplete evidence manifest")
        for name, digest in manifest.items():
            if hashlib.sha256(z.read(name)).hexdigest() != digest:
                raise ValueError("Evidence member mismatch")
        if z.read("source-commit.txt").decode().strip() != SOURCE_COMMIT:
            raise ValueError("Source commit mismatch")
        return (json.loads(z.read("selected-artifacts.json")), json.loads(z.read("advisories.json")),
                z.read("build-environment.txt").decode(), len(manifest))


def canonical_base(coordinate):
    group, module, version = coordinate.split(":")
    if not all(TOKEN.fullmatch(v) and ".." not in v for v in (group,module,version)):
        raise ValueError("Invalid Maven coordinate")
    if group.startswith("androidx."):
        root = GOOGLE
    elif group in CENTRAL_GROUPS:
        root = CENTRAL
    else:
        raise ValueError("Unreviewed repository group")
    return root + group.replace(".", "/") + "/" + module + "/" + version + "/", module, version


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError("Unexpected repository redirect")


def fetch(url, maximum):
    if not (url.startswith(CENTRAL) or url.startswith(GOOGLE)):
        raise ValueError("Noncanonical repository")
    opener = urllib.request.build_opener(NoRedirect())
    with opener.open(urllib.request.Request(url, headers={"User-Agent":"AndroidMocks-provenance-audit/1"}), timeout=25) as response:
        data = response.read(maximum+1)
    if len(data) > maximum:
        raise ValueError("Download exceeded size limit")
    return data


def artifact_url(item, read=fetch):
    base, module, version = canonical_base(item["coordinate"])
    name = item["filename"]
    if not TOKEN.fullmatch(name) or ".." in name or not name.endswith((".aar", ".jar")):
        raise ValueError("Unexpected artifact filename")
    if name.startswith(module+"-"+version+".") or name.startswith(module+"-"+version+"-"):
        return base+name, None
    # Exact observed AndroidX KMP publication convention: a local release AAR
    # alias for the Android-target module. The URL is derived from the selected
    # coordinate, not from untrusted metadata. verify() still requires both
    # the archived SHA256 and size to match the canonical downloaded bytes.
    if (base.startswith(GOOGLE) and module.endswith("-android")
            and name == module.removesuffix("-android") + "-release.aar"):
        return base + module + "-" + version + ".aar", None
    # Gradle module metadata can assign a local artifact name differing from its
    # published URL (e.g. Compose animation-release.aar).
    meta_url = base+module+"-"+version+".module"
    raw = read(meta_url, 4*1024*1024)
    meta = json.loads(raw)
    component = meta.get("component", {})
    if ":".join(component.get(k, "") for k in ("group","module","version")) != item["coordinate"]:
        raise ValueError("Module metadata identity mismatch")
    matches = set()
    for variant in meta.get("variants", []):
        for entry in variant.get("files", []):
            if entry.get("name") != name or entry.get("size") != item["bytes"]:
                continue
            digest = entry.get("sha256")
            if digest is not None and digest != item["sha256"]:
                continue
            target = entry.get("url", "")
            if TOKEN.fullmatch(target) and ".." not in target and target.endswith((".aar", ".jar")):
                matches.add(target)
    if len(matches) != 1:
        raise ValueError("Missing or ambiguous published module artifact URL")
    return base+matches.pop(), hashlib.sha256(raw).hexdigest()


def verify(item, read=fetch):
    row = {k:item[k] for k in ("coordinate","filename","bytes","sha256","scopes")}
    row["scope_occurrences"] = item.get("scope_occurrences",{s:1 for s in item["scopes"]})
    try:
        if not HASH.fullmatch(item["sha256"]) or not 0 < item["bytes"] <= 128*1024*1024:
            raise ValueError("Invalid expected hash/size")
        url, metadata_hash = artifact_url(item, read)
        row.update({"url":url,"module_metadata_sha256":metadata_hash})
        data = read(url, item["bytes"])
        actual = hashlib.sha256(data).hexdigest()
        row.update({"canonical_sha256":actual,"canonical_bytes":len(data),
                    "status":"byte_match" if actual==item["sha256"] and len(data)==item["bytes"] else "mismatch"})
    except Exception as exc:
        # Preserve partial evidence; every unavailable/mismatched artifact fails the gate.
        row.update({"status":"unavailable","error":str(exc)[:400]})
    return row


def selected(inventory):
    if set(inventory) != set(SCOPES):
        raise ValueError("Unexpected configuration inventory")
    items = {}
    for scope in SCOPES:
        for raw in inventory[scope]["artifacts"]:
            if raw["coordinate"] not in inventory[scope]["components"]:
                raise ValueError("Artifact missing from selected graph")
            key = (raw["coordinate"],raw["filename"])
            item = items.setdefault(key,{k:raw[k] for k in ("coordinate","filename","bytes","sha256")}|{"scopes":[],"scope_occurrences":{}})
            if item["bytes"] != raw["bytes"] or item["sha256"] != raw["sha256"]:
                raise ValueError("Conflicting selected artifact identity")
            # Gradle can emit the same resolved artifact through multiple variants.
            # Collapse byte-identical identities, but retain multiplicity as evidence.
            item["scope_occurrences"][scope] = item["scope_occurrences"].get(scope,0)+1
            if scope not in item["scopes"]:
                item["scopes"].append(scope)
    if not items or len(items)>200:
        raise ValueError("Unexpected artifact inventory size")
    return list(items.values())


def advisory_scope(inventory, advisories, build):
    rows=[]
    for item in advisories["components"]:
        if not item["advisory_ids"]:
            continue
        coordinate=item["coordinate"]
        selected_scopes=[scope for scope in SCOPES if coordinate in inventory[scope]["components"]]
        utp=[v for v in item["evidence"] if ":_internal-unified-test-platform-" in v]
        # Exact coordinate token on an actual selected build environment line;
        # metadata-only evidence never becomes a build-only claim.
        build_lines=[line.strip() for line in build.splitlines() if re.search(r"(?<![A-Za-z0-9_.:-])"+re.escape(coordinate)+r"(?![A-Za-z0-9_.:-])",line)]
        rows.append({"coordinate":coordinate,"advisory_ids":item["advisory_ids"],"selected_scopes":selected_scopes,
                     "utp_evidence":utp,"build_environment_matches":build_lines,
                     "scope":"selected_app_graph" if selected_scopes else "host_test_infrastructure" if utp else "build_graph_evidence" if build_lines else "unknown"})
    return rows


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("archive",type=Path)
    p.add_argument("output",type=Path)
    args=p.parse_args()
    inventory,advisories,build,count=open_evidence(args.archive)
    items=selected(inventory)
    args.output.mkdir(parents=True,exist_ok=True)
    scopes=advisory_scope(inventory,advisories,build)
    (args.output/"advisory-scope.json").write_text(json.dumps(scopes,indent=2)+"\n")
    rows=[]
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
        for row in executor.map(verify,items):
            rows.append(row)
            # Incremental evidence survives a runner timeout.
            with (args.output/"canonical-artifacts.jsonl").open("a") as out:
                out.write(json.dumps(row)+"\n")
            print(row["coordinate"],row["filename"],row["status"],flush=True)
    report={"source_archive_sha256":SOURCE_SHA,"source_commit":SOURCE_COMMIT,"verified_manifest_members":count,
            "selected_artifacts":len(rows),"byte_matches":sum(r["status"]=="byte_match" for r in rows),
            "advisory_coordinates":len(scopes),"scope":"canonical HTTPS bytes only; no signatures, DEX provenance, exploitability or full SBOM clearance","artifacts":rows}
    (args.output/"report.json").write_text(json.dumps(report,indent=2)+"\n")
    if any(r["status"]!="byte_match" for r in rows):
        raise SystemExit("Canonical artifact verification incomplete")


if __name__=="__main__":
    main()
