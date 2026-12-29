"""Fail if an APK omits, duplicates or changes the deterministic GLB asset."""
import argparse
import hashlib
from zipfile import ZipFile

from generate_render_fixture import make_glb


def verify(apk):
    expected = make_glb()
    with ZipFile(apk) as archive:
        entries = [entry for entry in archive.infolist() if entry.filename == "assets/fixture.glb"]
        if len(entries) != 1:
            raise ValueError(f"Expected one packaged fixture, found {len(entries)}")
        actual = archive.read(entries[0])
        if actual != expected:
            raise ValueError("Packaged fixture differs from deterministic generator output")
    return hashlib.sha256(actual).hexdigest()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    args = parser.parse_args()
    print(f"{args.apk}: fixture SHA-256 {verify(args.apk)}")
