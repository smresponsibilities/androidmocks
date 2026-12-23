import json
import math
import struct
import unittest
import zlib

from scripts.generate_render_fixture import (
    make_glb, screen_png, WIDTH, HEIGHT, THICKNESS, SCREEN_WIDTH, SCREEN_HEIGHT,
    SCREEN_Z, PNG_WIDTH, PNG_HEIGHT, COLORS,
)


def unpack_glb(data):
    magic, version, total = struct.unpack_from("<4sII", data)
    assert (magic, version, total) == (b"glTF", 2, len(data))
    length, kind = struct.unpack_from("<I4s", data, 12)
    assert kind == b"JSON" and length % 4 == 0
    doc = json.loads(data[20:20+length])
    size, kind = struct.unpack_from("<I4s", data, 20+length)
    assert kind == b"BIN\0" and size % 4 == 0
    binary = data[28+length:]
    assert len(binary) == size == doc["buffers"][0]["byteLength"]
    return doc, binary


def accessor(doc, binary, idx):
    a = doc["accessors"][idx]
    v = doc["bufferViews"][a["bufferView"]]
    n = {"VEC3": 3, "VEC2": 2, "SCALAR": 1}[a["type"]]
    fmt = "<" + {5126: "f", 5123: "H"}[a["componentType"]] * n
    size = struct.calcsize(fmt)
    assert size * a["count"] == v["byteLength"]
    return list(struct.iter_unpack(fmt, binary[v["byteOffset"]:v["byteOffset"]+v["byteLength"]]))


class RenderFixtureTests(unittest.TestCase):
    def setUp(self):
        self.raw = make_glb()
        self.doc, self.binary = unpack_glb(self.raw)

    def test_reproducible(self):
        self.assertEqual(self.raw, make_glb())
        self.assertLess(len(self.raw), 20000)

    def test_views_aligned_bounded_and_embedded(self):
        self.assertEqual(len(self.doc["buffers"]), 1)
        self.assertNotIn("uri", self.doc["buffers"][0])
        for v in self.doc["bufferViews"]:
            self.assertEqual(v["byteOffset"] % 4, 0)
            self.assertGreater(v["byteLength"], 0)
            self.assertLessEqual(v["byteOffset"] + v["byteLength"], len(self.binary))
        self.assertEqual(self.doc["images"][0]["mimeType"], "image/png")
        self.assertNotIn("uri", self.doc["images"][0])

    def test_geometry_winding_and_normals(self):
        for mesh in self.doc["meshes"]:
            p = mesh["primitives"][0]
            attrs = p["attributes"]
            pos = accessor(self.doc, self.binary, attrs["POSITION"])
            normals = accessor(self.doc, self.binary, attrs["NORMAL"])
            indices = [x[0] for x in accessor(self.doc, self.binary, p["indices"])]
            self.assertEqual(len(pos), len(normals))
            self.assertEqual(len(indices) % 3, 0)
            self.assertTrue(all(0 <= i < len(pos) for i in indices))
            for n in normals:
                self.assertAlmostEqual(math.sqrt(sum(x*x for x in n)), 1, places=6)
            for a, b, c in zip(indices[::3], indices[1::3], indices[2::3]):
                u = [pos[b][i]-pos[a][i] for i in range(3)]
                v = [pos[c][i]-pos[a][i] for i in range(3)]
                cross = (u[1]*v[2]-u[2]*v[1], u[2]*v[0]-u[0]*v[2], u[0]*v[1]-u[1]*v[0])
                self.assertGreater(sum(cross[i]*normals[a][i] for i in range(3)), 0)

    def test_independent_screen_and_dimensions(self):
        self.assertEqual([n["name"] for n in self.doc["nodes"]], ["body", "screen"])
        body, screen = [m["primitives"][0] for m in self.doc["meshes"]]
        self.assertNotEqual(body["material"], screen["material"])
        self.assertIn("KHR_materials_unlit", self.doc["materials"][screen["material"]]["extensions"])
        for p, expected in [(body, (WIDTH, HEIGHT, THICKNESS)), (screen, (SCREEN_WIDTH, SCREEN_HEIGHT, 0))]:
            pos = accessor(self.doc, self.binary, p["attributes"]["POSITION"])
            for i, size in enumerate(expected):
                self.assertAlmostEqual(max(v[i] for v in pos)-min(v[i] for v in pos), size, places=7)
        pos = accessor(self.doc, self.binary, screen["attributes"]["POSITION"])
        self.assertTrue(all(abs(p[2]-SCREEN_Z) < 1e-7 for p in pos))
        self.assertEqual(accessor(self.doc, self.binary, screen["attributes"]["TEXCOORD_0"]),
                         [(0, 1), (1, 1), (1, 0), (0, 0)])

    def test_png_orientation_and_crc(self):
        v = self.doc["bufferViews"][self.doc["images"][0]["bufferView"]]
        png = self.binary[v["byteOffset"]:v["byteOffset"]+v["byteLength"]]
        self.assertEqual(png, screen_png())
        self.assertEqual(png[:8], b"\x89PNG\r\n\x1a\n")
        offset, idat = 8, b""
        while offset < len(png):
            size, tag = struct.unpack_from(">I4s", png, offset)
            data = png[offset+8:offset+8+size]
            crc = struct.unpack_from(">I", png, offset+8+size)[0]
            self.assertEqual(crc, zlib.crc32(tag + data) & 0xffffffff)
            if tag == b"IHDR":
                self.assertEqual(struct.unpack(">IIBBBBB", data),
                                 (PNG_WIDTH, PNG_HEIGHT, 8, 2, 0, 0, 0))
            if tag == b"IDAT":
                idat += data
            offset += size + 12
        decoded = zlib.decompress(idat)
        stride = 1 + PNG_WIDTH*3
        self.assertEqual(len(decoded), stride*PNG_HEIGHT)
        for x, y, color in [(0, 0, COLORS[0]), (32, 0, COLORS[1]),
                            (0, 64, COLORS[2]), (32, 64, COLORS[3])]:
            start = y*stride+1+x*3
            self.assertEqual(tuple(decoded[start:start+3]), color)
