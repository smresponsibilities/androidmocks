import json
from pathlib import Path
import tempfile
import unittest

from PIL import Image
from scripts.blind_mockup_pair import prepare


class BlindMockupPairTests(unittest.TestCase):
    def test_exact_pixels_and_private_mapping(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name, color in (("product-one", "red"), ("product-two", "blue")):
                Image.new("RGB", (32, 48), color).save(root / (name + ".png"))
            reviewer = root / "review"
            key = root / "private.json"
            prepare(root / "product-one.png", root / "product-two.png", reviewer, key)
            self.assertEqual(sorted(p.name for p in reviewer.iterdir()), ["A.png", "B.png", "scorecard.csv"])
            mapping = json.loads(key.read_text())["mapping"]
            for label, entry in mapping.items():
                with Image.open(entry["source"]) as source, Image.open(reviewer / (label + ".png")) as result:
                    self.assertEqual(source.tobytes(), result.tobytes())
                    self.assertEqual(result.info, {})
            with self.assertRaises(FileExistsError):
                prepare(root / "product-one.png", root / "product-two.png", reviewer, key)

    def test_refuses_unmatched_or_identical(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            a, b = root / "a.png", root / "b.png"
            Image.new("RGB", (32, 48), "red").save(a)
            Image.new("RGB", (48, 32), "blue").save(b)
            with self.assertRaisesRegex(ValueError, "dimensions"):
                prepare(a, b, root / "review", root / "key.json")
            Image.new("RGB", (32, 48), "red").save(b)
            with self.assertRaisesRegex(ValueError, "identical"):
                prepare(a, b, root / "review", root / "key.json")

    def test_refuses_transparency_and_public_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            a, b = root / "a.png", root / "b.png"
            Image.new("RGBA", (32, 48), (0, 0, 0, 0)).save(a)
            Image.new("RGB", (32, 48), "blue").save(b)
            with self.assertRaisesRegex(ValueError, "opaque"):
                prepare(a, b, root / "review", root / "key.json")
            with self.assertRaisesRegex(ValueError, "outside"):
                prepare(a, b, root / "review", root / "review" / "key.json")
