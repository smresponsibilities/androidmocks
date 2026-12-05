"""Extract only required files from the exact successful fast build; verify source and APK hashes."""
import hashlib
from pathlib import Path
import sys
import zipfile

APKS = (
    "app/build/outputs/apk/debug/app-debug.apk",
    "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
    "app/build/outputs/apk/release/app-release-unsigned.apk",
)
REQUIRED = (*APKS, "evidence/source-commit.txt", "evidence/apk-SHA256SUMS",
            "evidence/lint-results-debug.txt", "evidence/filament-aar-sha256.txt")


def extract(archive, sha, root=Path(".")):
    with zipfile.ZipFile(archive) as z:
        for name in REQUIRED:
            if z.namelist().count(name) != 1:
                raise ValueError("Missing or duplicate member: " + name)
        if z.read("evidence/source-commit.txt").decode().strip() != sha:
            raise ValueError("Source revision mismatch")
        if "No issues found" not in z.read("evidence/lint-results-debug.txt").decode():
            raise ValueError("Strict lint evidence missing")
        manifest = {}
        for line in z.read("evidence/apk-SHA256SUMS").decode().splitlines():
            digest, name = line.split("  ", 1)
            if name in manifest:
                raise ValueError("Duplicate APK hash")
            manifest[name] = digest
        if set(manifest) != set(APKS):
            raise ValueError("Unexpected APK inventory")
        for name in APKS:
            if hashlib.sha256(z.read(name)).hexdigest() != manifest[name]:
                raise ValueError("APK checksum mismatch: " + name)
        for name in REQUIRED:
            dest = root / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(z.read(name))


if __name__ == "__main__":
    extract(sys.argv[1], sys.argv[2])
