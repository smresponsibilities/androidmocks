"""Verify real native turntable outputs; descriptive metrics, not quality scores."""
import argparse
import hashlib
import json
from pathlib import Path
from PIL import Image, ImageStat

DEVICES = ("phone", "slab", "tablet")
BASELINE = ("front", "middle", "hero", "rear")
EXTENDED = BASELINE + ("side", "rear-straight", "rear-edge", "rear-silver")


def inspect(root, poses=EXTENDED):
    report = {}
    for device in DEVICES:
        pixel_hashes = set()
        shots = {}
        for pose in poses:
            path = root / f"{device}-{pose}-still.png"
            with Image.open(path) as image:
                if image.format != "PNG" or image.size != (720, 1280):
                    raise ValueError(f"Invalid dimensions or format: {path.name}")
                rgba = image.convert("RGBA")
                if rgba.getchannel("A").getextrema() != (255, 255):
                    raise ValueError(f"Expected opaque capture: {path.name}")
                rgb = rgba.convert("RGB")
                digest = hashlib.sha256(rgb.tobytes()).hexdigest()
                if digest in pixel_hashes:
                    raise ValueError(f"Duplicate decoded image: {path.name}")
                pixel_hashes.add(digest)
                luma = ImageStat.Stat(rgb.convert("L"))
                if luma.stddev[0] < 1:
                    raise ValueError(f"Flat image: {path.name}")
                shots[pose] = {"pixel_sha256": digest,
                               "png_sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                               "luma_mean": round(luma.mean[0], 3),
                               "luma_stddev": round(luma.stddev[0], 3)}
        report[device] = shots
    return {"capture_count": sum(map(len, report.values())), "devices": report,
            "scope": "Decoded native opaque stills; luminance metrics are descriptive only"}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--historical-baseline", action="store_true",
                        help="Inspect older four-angle artifacts; never use for new CI")
    args = parser.parse_args()
    print(json.dumps(inspect(args.root, BASELINE if args.historical_baseline else EXTENDED), indent=2))
