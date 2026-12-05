"""Map exact native APK bytes to selected AARs; never infer DEX attribution."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import zipfile


def sha(data):
    return hashlib.sha256(data).hexdigest()


def unique_members(z):
    names = [i.filename for i in z.infolist()]
    if len(names) != len(set(names)):
        raise ValueError("Duplicate archive member")
    return z.infolist()


def member_sha(z, info):
    with z.open(info) as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def map_apk(inventory, apk, configuration):
    selected = inventory[configuration]
    native = {}
    for item in selected["artifacts"]:
        file = Path(item["path"])
        if file.name != item["filename"] or file.stat().st_size != item["bytes"]:
            raise ValueError("Selected artifact identity mismatch")
        with file.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != item["sha256"]:
                raise ValueError("Selected artifact hash mismatch")
        if file.suffix != ".aar":
            continue
        with zipfile.ZipFile(file) as z:
            for info in unique_members(z):
                if re.fullmatch(r"jni/[^/]+/[^/]+\.so", info.filename):
                    key = ("lib/" + info.filename[4:], member_sha(z, info))
                    native.setdefault(key, set()).add(item["coordinate"])
    rows = []
    with zipfile.ZipFile(apk) as z:
        for info in unique_members(z):
            name = info.filename
            if re.fullmatch(r"lib/[^/]+/[^/]+\.so", name):
                digest = member_sha(z, info)
                matches = sorted(native.get((name, digest), ()))
                rows.append({"member":name,"sha256":digest,"bytes":info.file_size,
                             "candidates":matches,"attribution":"exact_bytes" if len(matches)==1 else "ambiguous" if matches else "unknown"})
            elif re.fullmatch(r"classes(?:[0-9]+)?\.dex", name):
                rows.append({"member":name,"sha256":member_sha(z, info),"bytes":info.file_size,
                             "candidates":[],"attribution":"unknown_dex"})
    if not any(row["member"].endswith(".dex") for row in rows):
        raise ValueError("No DEX in APK")
    if not any(row["member"].endswith(".so") for row in rows):
        raise ValueError("No native libraries in APK")
    with apk.open("rb") as stream:
        apk_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    return {"configuration":configuration,"apk_sha256":apk_hash,
            "selected_components":selected["components"],"members":rows,
            "scope":"exact native byte matches only; stripped libraries and merged DEX may be unknown; not SBOM or reachability clearance"}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--inventory",type=Path,required=True)
    p.add_argument("--apk",type=Path,required=True)
    p.add_argument("--configuration",required=True)
    p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    report=map_apk(json.loads(a.inventory.read_text()),a.apk,a.configuration)
    a.output.write_text(json.dumps(report,indent=2)+"\n")


if __name__=="__main__":
    main()
