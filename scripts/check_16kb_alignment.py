#!/usr/bin/env python3
"""Audit packaged ELF LOAD segments and uncompressed APK entry alignment."""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

PAGE = 16384


def load_segments(report):
    segments = []
    for line in report.splitlines():
        fields = line.split()
        if not fields or fields[0] != "LOAD":
            continue
        if len(fields) < 8:
            raise ValueError(f"Malformed LOAD segment: {line}")
        offset, vaddr, alignment = int(fields[1], 0), int(fields[2], 0), int(fields[-1], 0)
        if alignment < PAGE or alignment & (alignment - 1):
            raise ValueError(f"LOAD alignment {alignment:#x} below/invalid for 16 KiB: {line}")
        if (offset - vaddr) % PAGE:
            raise ValueError(f"LOAD offset/address not congruent at 16 KiB: {line}")
        segments.append(alignment)
    if not segments:
        raise ValueError("No ELF LOAD segments")
    return segments


def audit(apk, zipalign, require_native=True):
    errors = []
    with apk.open('rb') as source:
        digest = hashlib.file_digest(source, 'sha256').hexdigest()
    print(f"APK {apk.name}: SHA256 {digest}", flush=True)
    result = subprocess.run(
        [zipalign, "-v", "-c", "-P", "16", "4", str(apk)],
        text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60,
    )
    print(result.stdout, end="", flush=True)
    if result.returncode:
        errors.append("APK zipalign verification failed")
    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory() as temp:
        libs = [entry for entry in archive.infolist()
                if re.fullmatch(r"lib/[^/]+/[^/]+\.so", entry.filename)]
        if require_native and not libs:
            errors.append("No packaged native libraries; cannot certify renderer")
        if len({entry.filename for entry in libs}) != len(libs):
            errors.append("Duplicate native library entries")
        for entry in libs:
            print(f"LIB {entry.filename} ({entry.file_size} bytes)", flush=True)
            # No extraction to archive-controlled paths.
            path = Path(temp) / "library.so"
            try:
                if not 0 < entry.file_size <= 256 * 1024 * 1024:
                    raise ValueError("Native entry outside audit size bound")
                with archive.open(entry) as source, path.open("wb") as dest:
                    import shutil
                    shutil.copyfileobj(source, dest)
                result = subprocess.run(
                    ["readelf", "-lW", str(path)], text=True,
                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30,
                )
                print(result.stdout, end="", flush=True)
                if result.returncode:
                    raise ValueError("readelf failed")
                alignments = load_segments(result.stdout)
                print(f"PASS {entry.filename}: LOAD alignments {alignments}", flush=True)
            except (ValueError, OSError, subprocess.TimeoutExpired, zipfile.BadZipFile) as exc:
                errors.append(f"{entry.filename}: {exc}")
    for error in errors:
        print(f"FAIL: {error}", flush=True)
    if errors:
        raise SystemExit(1)
    print("PASS: packaged ELF and APK zip alignment (not 16 KiB runtime certification)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--zipalign", required=True)
    args = parser.parse_args()
    audit(args.apk, args.zipalign)
