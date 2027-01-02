#!/usr/bin/env python3
"""Audit packaged ELF LOAD segments and APK/AAB alignment requirements."""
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


def audit_libraries(artifact, pattern, errors, require_native=True):
    with zipfile.ZipFile(artifact) as archive, tempfile.TemporaryDirectory() as temp:
        libs = [entry for entry in archive.infolist()
                if re.fullmatch(pattern, entry.filename)]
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


def proto_fields(payload):
    """Read just the protobuf wire types used by the generated BundleConfig."""
    at = 0

    def varint():
        nonlocal at
        value = 0
        for shift in range(0, 70, 7):
            if at >= len(payload):
                raise ValueError("Truncated BundleConfig varint")
            byte = payload[at]
            at += 1
            value |= (byte & 127) << shift
            if byte < 128:
                if shift == 63 and byte > 1:
                    raise ValueError("Oversized BundleConfig varint")
                return value
        raise ValueError("Oversized BundleConfig varint")

    while at < len(payload):
        key = varint()
        number, wire = key >> 3, key & 7
        if not 0 < number < 1 << 29:
            raise ValueError("Invalid BundleConfig field number")
        if wire == 0:
            yield number, wire, varint()
        else:
            size = varint() if wire == 2 else {1: 8, 5: 4}.get(wire)
            if size is None or size > len(payload) - at:
                raise ValueError("Unsupported or truncated BundleConfig field")
            end = at + size
            yield number, wire, payload[at:end]
            at = end


def bundle_alignment(payload):
    # google/bundletool src/main/proto/config.proto:
    # BundleConfig.optimizations(2).uncompress_native_libraries(2).alignment(2).
    def single(message, number, wire):
        values = [(kind, value) for field, kind, value in proto_fields(message) if field == number]
        if len(values) != 1 or values[0][0] != wire:
            raise ValueError("Missing, repeated or invalid BundleConfig alignment field")
        return values[0][1]

    native = single(single(payload, 2, 2), 2, 2)
    if single(native, 1, 0) != 1 or single(native, 2, 0) != 2:
        raise ValueError("Bundle must request uncompressed PAGE_ALIGNMENT_16K APK libraries")


def audit_bundle(bundle):
    with bundle.open("rb") as source:
        print(f"AAB {bundle.name}: SHA256 {hashlib.file_digest(source, 'sha256').hexdigest()}")
    with zipfile.ZipFile(bundle) as archive:
        configs = [entry for entry in archive.infolist() if entry.filename == "BundleConfig.pb"]
        if len(configs) != 1 or not 0 < configs[0].file_size <= 1024 * 1024:
            raise ValueError("Missing, repeated, or oversized BundleConfig.pb")
        bundle_alignment(archive.read(configs[0]))
    errors = []
    audit_libraries(bundle, r"[^/]+/lib/[^/]+/[^/]+\.so", errors)
    for error in errors:
        print(f"FAIL: {error}", flush=True)
    if errors:
        raise SystemExit(1)
    print("PASS: AAB requests PAGE_ALIGNMENT_16K and all packaged ELF LOAD segments align")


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
    audit_libraries(apk, r"lib/[^/]+/[^/]+\.so", errors, require_native)
    for error in errors:
        print(f"FAIL: {error}", flush=True)
    if errors:
        raise SystemExit(1)
    print("PASS: packaged ELF and APK zip alignment (not 16 KiB runtime certification)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--zipalign", help="Required for APK audits, not used for AABs")
    args = parser.parse_args()
    if args.apk.suffix == ".aab":
        audit_bundle(args.apk)
    elif args.apk.suffix == ".apk" and args.zipalign:
        audit(args.apk, args.zipalign)
    else:
        parser.error("supply an .aab or an .apk plus --zipalign")
