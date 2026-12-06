"""Prepare a blinded pair from two matched opaque still exports.

No resize, crop, sharpening, exposure correction or logo removal.
Keep the private key outside the reviewer folder. This is not a video benchmark.
"""
import argparse
import hashlib
import json
from pathlib import Path
import secrets

from PIL import Image

MAX_PIXELS = 16_777_216


def load_image(path):
    with Image.open(path) as image:
        if image.width * image.height > MAX_PIXELS:
            raise ValueError("image exceeds benchmark pixel limit")
        if getattr(image, "n_frames", 1) != 1:
            raise ValueError("expected one still frame")
        # Refuse to silently flatten transparency or strip an orientation transform.
        if image.getexif().get(274, 1) != 1:
            raise ValueError("export must already have normal pixel orientation")
        if image.mode not in ("RGB", "RGBA"):
            raise ValueError("expected RGB or RGBA export")
        if image.mode == "RGBA" and image.getchannel("A").getextrema() != (255, 255):
            raise ValueError("opaque benchmark requires opaque input")
        # Require explicit standard sRGB workflow from the capture operator.
        # Do not convert embedded wide-gamut profiles to sRGB silently.
        if image.info.get("icc_profile"):
            raise ValueError("normalize both captures to sRGB before this comparison")
        pixels = image.convert("RGB")
        # Reconstruct from pixels to omit source EXIF, text and product metadata.
        return Image.frombytes("RGB", pixels.size, pixels.tobytes())


def prepare(first, second, output, key_path):
    first, second, output, key_path = map(Path, (first, second, output, key_path))
    if output.resolve() == key_path.resolve() or output.resolve() in key_path.resolve().parents:
        raise ValueError("private reveal key must be outside reviewer directory")
    if output.exists() or key_path.exists():
        raise FileExistsError("refusing to overwrite benchmark or key")
    inputs = [first, second]
    images = [load_image(path) for path in inputs]
    if images[0].size != images[1].size:
        raise ValueError("matched output dimensions required")
    if images[0].tobytes() == images[1].tobytes():
        raise ValueError("identical pixel data cannot establish a product comparison")
    order = [0, 1]
    if secrets.randbelow(2):
        order.reverse()
    output.mkdir(parents=False, exist_ok=False)
    key = {}
    for label, index in zip(("A", "B"), order):
        dest = output / f"{label}.png"
        images[index].save(dest, format="PNG")
        key[label] = {"source": str(inputs[index].resolve()),
                      "source_sha256": hashlib.sha256(inputs[index].read_bytes()).hexdigest(),
                      "review_sha256": hashlib.sha256(dest.read_bytes()).hexdigest()}
    (output / "scorecard.csv").write_text(
        "criterion,A_0_to_5,B_0_to_5,notes\n"
        "silhouette_and_geometry,,,\n"
        "materials_and_reflections,,,\n"
        "lighting_and_contact,,,\n"
        "screen_readability,,,\n"
        "composition_and_depth,,,\n"
        "edge_and_aliasing_quality,,,\n", encoding="utf-8")
    with key_path.open("x", encoding="utf-8") as handle:
        json.dump({"dimensions": list(images[0].size), "mapping": key}, handle, indent=2)
    return output


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path)
    parser.add_argument("second", type=Path)
    parser.add_argument("review_directory", type=Path)
    parser.add_argument("private_key", type=Path)
    args = parser.parse_args()
    prepare(args.first, args.second, args.review_directory, args.private_key)
