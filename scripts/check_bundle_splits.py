#!/usr/bin/env python3
"""Check native payload coverage and alignment in bundletool-generated APKs."""
import argparse
import hashlib
from pathlib import Path
import re
import shutil
import tempfile
import zipfile

from scripts.check_16kb_alignment import audit


def check_config(config):
    """Require the actual bundletool JSON policy, not a textual substring."""
    native = config.get("optimizations", {}).get("uncompressNativeLibraries", {})
    if native.get("enabled") is not True or native.get("alignment") != "PAGE_ALIGNMENT_16K":
        raise ValueError("Bundle must enable uncompressed native libraries with PAGE_ALIGNMENT_16K")


def native_payloads(archive, pattern, stored=False):
    result = {}
    for entry in archive.infolist():
        match = re.fullmatch(pattern, entry.filename)
        if not match:
            continue
        name = match.group(1)
        if name in result or not 0 < entry.file_size <= 256 * 1024 * 1024:
            raise ValueError(f"Duplicate or invalid native payload: {entry.filename}")
        if stored and entry.compress_type != zipfile.ZIP_STORED:
            raise ValueError(f"Compressed native APK payload: {entry.filename}")
        with archive.open(entry) as stream:
            result[name] = hashlib.file_digest(stream, 'sha256').hexdigest()
    return result


def check(bundle, apks, release, zipalign):
    with zipfile.ZipFile(bundle) as archive:
        expected = native_payloads(archive, r'base/(lib/[^/]+/[^/]+\.so)')
    with zipfile.ZipFile(release) as archive:
        reference = native_payloads(archive, r'(lib/[^/]+/[^/]+\.so)')
    if not expected or expected.keys() != reference.keys():
        raise ValueError('Bundle native library names differ from release APK')
    if not {'arm64-v8a', 'x86_64'} <= {name.split('/')[1] for name in expected}:
        raise ValueError('Missing required 64-bit ABI')
    seen = {}
    with zipfile.ZipFile(apks) as archive, tempfile.TemporaryDirectory() as temp:
        entries = [e for e in archive.infolist() if e.filename.endswith('.apk')]
        if not entries or len({e.filename for e in entries}) != len(entries):
            raise ValueError('Missing or duplicate APKs')
        for entry in entries:
            if not 0 < entry.file_size <= 512 * 1024 * 1024:
                raise ValueError(f'Invalid APK size: {entry.filename}')
            path = Path(temp) / 'split.apk'
            with archive.open(entry) as src, path.open('wb') as dst:
                shutil.copyfileobj(src, dst)
            print(f'CHECK {entry.filename}', flush=True)
            with zipfile.ZipFile(path) as split:
                libs = native_payloads(split, r'(lib/[^/]+/[^/]+\.so)', stored=True)
            for name, digest in libs.items():
                if expected.get(name) != digest:
                    raise ValueError(f'Unexpected or changed native payload: {name}')
                seen[name] = digest
            audit(path, zipalign, require_native=bool(libs))
    if seen != expected:
        raise ValueError(f'Missing native payloads: {sorted(expected.keys() - seen.keys())}')
    print(f'PASS: {len(entries)} APKs, {len(seen)} unique native payloads; not runtime certification')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('apks', type=Path)
    parser.add_argument('release', type=Path)
    parser.add_argument('--zipalign', required=True)
    args = parser.parse_args()
    check(args.bundle, args.apks, args.release, args.zipalign)
