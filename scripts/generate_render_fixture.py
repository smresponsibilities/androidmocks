"""Original, deterministic GLB 2.0 fixture for M0/B02; no external assets."""
import argparse
import json
import math
from pathlib import Path
import struct
import zlib

WIDTH = 0.072
HEIGHT = 0.150
THICKNESS = 0.0084
CHAMFER = 0.006
SCREEN_WIDTH = 0.064
SCREEN_HEIGHT = 0.138
SCREEN_Z = THICKNESS / 2 + 0.00015
PNG_WIDTH, PNG_HEIGHT = 64, 128
COLORS = ((220, 35, 55), (35, 170, 80), (40, 90, 230), (245, 210, 40))


def png_chunk(tag, data):
    return (struct.pack(">I", len(data)) + tag + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff))


def screen_png():
    """RGB image: distinct quadrant colors plus alternating light/dark tiles."""
    rows = bytearray()
    for y in range(PNG_HEIGHT):
        rows.append(0)  # PNG filter None
        for x in range(PNG_WIDTH):
            rgb = COLORS[2 * (y >= PNG_HEIGHT // 2) + (x >= PNG_WIDTH // 2)]
            scale = 1 if (x // 8 + y // 8) % 2 == 0 else 0.55
            rows.extend(round(c * scale) for c in rgb)
    return (b"\x89PNG\r\n\x1a\n"
            + png_chunk(b"IHDR", struct.pack(">IIBBBBB", PNG_WIDTH, PNG_HEIGHT, 8, 2, 0, 0, 0))
            + png_chunk(b"IDAT", zlib.compress(bytes(rows), 9))
            + png_chunk(b"IEND", b""))


def body_geometry():
    """Chamfered slab, front/rear caps and individually flat-shaded side faces."""
    w, h, z, c = WIDTH / 2, HEIGHT / 2, THICKNESS / 2, CHAMFER
    ring = [(-w+c, -h), (w-c, -h), (w, -h+c), (w, h-c),
            (w-c, h), (-w+c, h), (-w, h-c), (-w, -h+c)]
    pos, normals, indices = [], [], []
    for depth, direction in [(z, 1), (-z, -1)]:
        start = len(pos)
        pos.extend((x, y, depth) for x, y in ring)
        normals.extend([(0, 0, direction)] * 8)
        for i in range(1, 7):
            face = (start, start+i, start+i+1)
            indices.extend(face if direction == 1 else face[::-1])
    for i, (x0, y0) in enumerate(ring):
        x1, y1 = ring[(i+1) % 8]
        dx, dy = x1-x0, y1-y0
        length = math.hypot(dx, dy)
        normal = (dy/length, -dx/length, 0)
        start = len(pos)
        pos.extend([(x0, y0, -z), (x1, y1, -z), (x1, y1, z), (x0, y0, z)])
        normals.extend([normal] * 4)
        indices.extend(start+j for j in (0, 1, 2, 0, 2, 3))
    return pos, normals, indices


def make_glb():
    doc = {"asset": {"version": "2.0", "generator": "AndroidMocks original M0 fixture"},
           "scene": 0, "scenes": [{"nodes": [0, 1]}],
           "nodes": [{"name": "body", "mesh": 0}, {"name": "screen", "mesh": 1}],
           "meshes": [], "bufferViews": [], "accessors": [], "buffers": [],
           "extensionsUsed": ["KHR_materials_unlit"],
           "materials": [
               {"name": "enclosure", "pbrMetallicRoughness": {
                   "baseColorFactor": [0.12, 0.16, 0.2, 1], "metallicFactor": 0.25,
                   "roughnessFactor": 0.42}},
               {"name": "screen", "extensions": {"KHR_materials_unlit": {}},
                "pbrMetallicRoughness": {"baseColorTexture": {"index": 0},
                                         "metallicFactor": 0, "roughnessFactor": 1}}],
           "images": [], "textures": [{"source": 0, "sampler": 0}],
           "samplers": [{"magFilter": 9728, "minFilter": 9728,
                         "wrapS": 33071, "wrapT": 33071}]}
    binary = bytearray()

    def view(data, target=None):
        binary.extend(b"\0" * (-len(binary) % 4))
        entry = {"buffer": 0, "byteOffset": len(binary), "byteLength": len(data)}
        if target is not None:
            entry["target"] = target
        binary.extend(data)
        doc["bufferViews"].append(entry)
        return len(doc["bufferViews"]) - 1

    def vectors(values, size, kind, bounds=False):
        entry = {"bufferView": view(b"".join(struct.pack("<" + "f"*size, *v) for v in values), 34962),
                 "componentType": 5126, "count": len(values), "type": kind}
        if bounds:
            # Match min/max to the actual stored float32 values.
            stored = [struct.unpack("<" + "f"*size, struct.pack("<" + "f"*size, *v)) for v in values]
            entry.update(min=[min(v[i] for v in stored) for i in range(size)],
                         max=[max(v[i] for v in stored) for i in range(size)])
        doc["accessors"].append(entry)
        return len(doc["accessors"]) - 1

    def mesh(name, pos, normals, indices, material, uv=None):
        attrs = {"POSITION": vectors(pos, 3, "VEC3", True),
                 "NORMAL": vectors(normals, 3, "VEC3")}
        if uv is not None:
            attrs["TEXCOORD_0"] = vectors(uv, 2, "VEC2")
        doc["accessors"].append({
            "bufferView": view(struct.pack("<" + "H"*len(indices), *indices), 34963),
            "componentType": 5123, "count": len(indices), "type": "SCALAR"})
        doc["meshes"].append({"name": name, "primitives": [{
            "attributes": attrs, "indices": len(doc["accessors"])-1,
            "material": material, "mode": 4}]})

    mesh("body", *body_geometry(), 0)
    w, h = SCREEN_WIDTH / 2, SCREEN_HEIGHT / 2
    mesh("screen", [(-w, -h, SCREEN_Z), (w, -h, SCREEN_Z),
                    (w, h, SCREEN_Z), (-w, h, SCREEN_Z)],
         [(0, 0, 1)] * 4, [0, 1, 2, 0, 2, 3], 1,
         [(0, 1), (1, 1), (1, 0), (0, 0)])
    doc["images"].append({"bufferView": view(screen_png()), "mimeType": "image/png"})
    binary.extend(b"\0" * (-len(binary) % 4))
    doc["buffers"].append({"byteLength": len(binary)})
    metadata = json.dumps(doc, sort_keys=True, separators=(",", ":")).encode()
    metadata += b" " * (-len(metadata) % 4)
    total = 12 + 8 + len(metadata) + 8 + len(binary)
    return (struct.pack("<4sII", b"glTF", 2, total)
            + struct.pack("<I4s", len(metadata), b"JSON") + metadata
            + struct.pack("<I4s", len(binary), b"BIN\0") + bytes(binary))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.output.suffix.lower() != ".glb":
        parser.error("output must end in .glb")
    data = make_glb()
    # No accidental overwrite of an existing fixture.
    with args.output.open("xb") as f:
        f.write(data)
    import hashlib
    print(f"{args.output}: {len(data)} bytes; SHA-256 {hashlib.sha256(data).hexdigest()}")


if __name__ == "__main__":
    main()
