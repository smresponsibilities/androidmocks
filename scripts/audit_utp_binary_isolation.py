"""Verify exact targeted Gradle-resolved binary bytes independently; not full lock approval."""
import hashlib
import io
import json
from pathlib import Path
import sys
import zipfile
from scripts.audit_utp_provenance_delta import FIXED, verify_bytes
from scripts.check_utp_candidate import TARGETS

SOURCE_SHA = "e62899288e3d3f106dd9a12b0fea8081d95330c6f7bb058896a2b6887519d3f6"

def main():
    archive, directory = Path(sys.argv[1]), Path(sys.argv[2])
    raw = archive.read_bytes()
    if hashlib.sha256(raw).hexdigest() != SOURCE_SHA:
        raise ValueError("Preflight ZIP checksum differs")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        expected = json.loads(z.read("after.json"))
    selected = json.loads((directory/"utp-binaries.json").read_text())
    if set(selected) != set(TARGETS):
        raise ValueError("Unexpected host configuration set")
    binaries = {}
    for name, result in selected.items():
        if result["components"] != expected[name]:
            raise ValueError("Selected graph differs from passing preflight: "+name)
        for row in result["artifacts"]:
            key = tuple(row["coordinate"].split(":")) + (row["filename"],)
            if key[:3] not in FIXED or not key[3].endswith(".jar"):
                raise ValueError("Unexpected binary: "+str(key))
            if key in binaries and binaries[key] != row:
                raise ValueError("Conflicting selected bytes: "+str(key))
            binaries[key] = row
    if {k[:3] for k in binaries} != FIXED or len(binaries) != len(FIXED):
        raise ValueError("Incomplete fixed binary inventory")
    checks = []
    for key, row in sorted(binaries.items()):
        try:
            check = verify_bytes(key, row["sha256"])
            if check.get("bytes") != row["bytes"]:
                check["status"] = "length_mismatch"
        except (OSError, ValueError) as exc:
            check = {"key": key, "status": "unavailable", "error": str(exc)}
        checks.append(check)
        (directory/"binary-review.json").write_text(json.dumps({"checks": checks},indent=2)+"\n")
    if any(c["status"] != "byte_match" for c in checks):
        raise SystemExit("Incomplete independent binary verification")
    print(f"Verified {len(checks)} selected JAR bytes against canonical Central; not metadata/lock approval.")

if __name__ == "__main__":
    main()
