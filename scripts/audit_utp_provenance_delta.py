"""Compare exact frozen verification inventory; independently check new fixed-version bytes.
Unreviewed metadata stays in CI artifacts. Unexpected delta fails closed.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

SOURCE_SHA = "e2be07fd7150a364a5068deea0e3d34e32e70c6bc58ce5cf18dd2e4a6d1621bc"
NS = {"v": "https://schema.gradle.org/dependency-verification"}
FIXED = {("io.netty", "netty-buffer", "4.1.141.Final"),
    ("io.netty", "netty-codec-http2", "4.1.141.Final"),
    ("io.netty", "netty-codec-http", "4.1.141.Final"),
    ("io.netty", "netty-codec-socks", "4.1.141.Final"),
    ("io.netty", "netty-codec", "4.1.141.Final"),
    ("io.netty", "netty-common", "4.1.141.Final"),
    ("io.netty", "netty-handler-proxy", "4.1.141.Final"),
    ("io.netty", "netty-handler", "4.1.141.Final"),
    ("io.netty", "netty-resolver", "4.1.141.Final"),
    ("io.netty", "netty-transport-native-unix-common", "4.1.141.Final"),
    ("io.netty", "netty-transport", "4.1.141.Final"),
    ("org.bouncycastle", "bcpkix-jdk18on", "1.87"),
    ("org.bouncycastle", "bcprov-jdk18on", "1.87"),
    ("org.bouncycastle", "bcutil-jdk18on", "1.87")}
OLD = {("io.netty", "netty-buffer", "4.1.93.Final"),
    ("io.netty", "netty-buffer", "4.1.110.Final"),
    ("io.netty", "netty-codec-http2", "4.1.93.Final"),
    ("io.netty", "netty-codec-http2", "4.1.110.Final"),
    ("io.netty", "netty-codec-http", "4.1.93.Final"),
    ("io.netty", "netty-codec-http", "4.1.110.Final"),
    ("io.netty", "netty-codec-socks", "4.1.93.Final"),
    ("io.netty", "netty-codec-socks", "4.1.110.Final"),
    ("io.netty", "netty-codec", "4.1.93.Final"),
    ("io.netty", "netty-codec", "4.1.110.Final"),
    ("io.netty", "netty-common", "4.1.93.Final"),
    ("io.netty", "netty-common", "4.1.110.Final"),
    ("io.netty", "netty-handler-proxy", "4.1.93.Final"),
    ("io.netty", "netty-handler-proxy", "4.1.110.Final"),
    ("io.netty", "netty-handler", "4.1.93.Final"),
    ("io.netty", "netty-handler", "4.1.110.Final"),
    ("io.netty", "netty-resolver", "4.1.93.Final"),
    ("io.netty", "netty-resolver", "4.1.110.Final"),
    ("io.netty", "netty-transport-native-unix-common", "4.1.93.Final"),
    ("io.netty", "netty-transport-native-unix-common", "4.1.110.Final"),
    ("io.netty", "netty-transport", "4.1.93.Final"),
    ("io.netty", "netty-transport", "4.1.110.Final"),
    ("org.bouncycastle", "bcpkix-jdk18on", "1.79"),
    ("org.bouncycastle", "bcprov-jdk18on", "1.79"),
    ("org.bouncycastle", "bcutil-jdk18on", "1.79")}
TOKEN = re.compile(r"[A-Za-z0-9_.-]+")

def inventory(raw):
    root = ET.fromstring(raw)
    result = {}
    for component in root.findall(".//v:component", NS):
        coordinate = tuple(component.attrib[k] for k in ("group", "name", "version"))
        for artifact in component.findall("v:artifact", NS):
            key = coordinate + (artifact.attrib["name"],)
            hashes = artifact.findall("v:sha256", NS)
            if key in result or len(hashes) != 1 or not re.fullmatch(r"[0-9a-f]{64}", hashes[0].attrib["value"]):
                raise ValueError("Ambiguous digest or duplicate artifact: " + str(key))
            result[key] = hashes[0].attrib["value"]
    if not result:
        raise ValueError("Empty verification inventory")
    return result

def compare(before, after):
    return {
        "unchanged": sorted(k for k in before.keys() & after.keys() if before[k] == after[k]),
        "changed_digest": sorted(k for k in before.keys() & after.keys() if before[k] != after[k]),
        "added": sorted(after.keys() - before.keys()),
        "removed": sorted(before.keys() - after.keys()),
    }

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise ValueError("Unexpected redirect")

def canonical_url(key):
    group, name, version, filename = key
    if key[:3] not in FIXED or any(not TOKEN.fullmatch(t) or t in (".", "..") for t in key):
        raise ValueError("Unreviewed coordinate or path")
    if filename not in {f"{name}-{version}.{ext}" for ext in ("pom", "jar", "module")}:
        raise ValueError("Unreviewed artifact name")
    return f"https://repo.maven.apache.org/maven2/{group.replace('.', '/')}/{name}/{version}/{filename}"

def verify_bytes(key, expected):
    url = canonical_url(key)
    opener = urllib.request.build_opener(NoRedirect())
    digest = hashlib.sha256()
    size = 0
    with opener.open(url, timeout=30) as response:
        if response.status != 200 or response.geturl() != url:
            raise ValueError("Unexpected response")
        while chunk := response.read(65536):
            size += len(chunk)
            if size > 20 * 1024 * 1024:
                raise ValueError("Artifact exceeds bound")
            digest.update(chunk)
    actual = digest.hexdigest()
    return {"key": key, "url": url, "sha256": actual, "bytes": size,
            "status": "byte_match" if actual == expected and size else "mismatch"}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("frozen", type=Path)
    parser.add_argument("evidence", type=Path)
    args = parser.parse_args()
    raw = args.frozen.read_bytes()
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("Frozen archive digest mismatch")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        if len(z.namelist()) != len(set(z.namelist())):
            raise ValueError("Duplicate frozen archive member")
        before = inventory(z.read("gradle/verification-metadata.xml"))
    if len(before) != 799:
        raise ValueError("Unexpected frozen count")
    after = inventory((args.evidence / "gradle/verification-metadata.xml").read_bytes())
    delta = compare(before, after)
    report = {"source_sha256": SOURCE_SHA, "frozen_count": len(before),
              "candidate_count": len(after), "delta": delta, "checks": []}
    problems = []
    if delta["changed_digest"]:
        problems.append("Existing artifact digest changed")
    if not FIXED <= {k[:3] for k in delta["added"] if k[3].endswith(".jar")}:
        problems.append("All 14 fixed-version JARs must be new")
    if any(k[:3] not in OLD for k in delta["removed"]):
        problems.append("Unexpected removal")
    for key in delta["added"]:
        try:
            result = verify_bytes(key, after[key])
        except (OSError, ValueError) as exc:
            result = {"key": key, "status": "unverified", "error": str(exc)}
        report["checks"].append(result)
        if result["status"] != "byte_match":
            problems.append("Unverified addition: " + str(key))
    scan = json.loads((args.evidence / "advisories.json").read_text())
    findings = {tuple(row["coordinate"].split(":")): row["advisory_ids"] for row in scan["components"]}
    selected = json.loads((args.evidence / "utp-selected.json").read_text())
    from scripts.check_utp_candidate import TARGETS, APPS
    selected_fixed = {tuple(c.split(":")) for name in TARGETS for c in selected[name]}
    if not FIXED <= selected_fixed or OLD & selected_fixed:
        problems.append("Targeted UTP graph has missing fixed or retained old versions")
    for key in FIXED:
        if key not in findings or findings[key]:
            problems.append("Fixed coordinate missing or advisory match: " + str(key))
    report["problems"] = problems
    (args.evidence / "provenance-delta.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps({k: len(v) for k, v in delta.items()}))
    print("Independent new byte checks:", len(report["checks"]))
    if problems:
        raise SystemExit("; ".join(problems))

if __name__ == "__main__":
    main()
