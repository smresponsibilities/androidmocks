import tempfile
import unittest
from pathlib import Path
from PIL import Image, ImageDraw
from scripts.turntable_evidence import DEVICES, EXTENDED, inspect


class TurntableEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        for device in DEVICES:
            for index, pose in enumerate(EXTENDED):
                im = Image.new("RGB", (720, 1280), (40, 50, 60))
                ImageDraw.Draw(im).rectangle((100+index, 150, 580, 1100), fill=(180, 190, 200))
                im.save(self.root / f"{device}-{pose}-still.png")

    def test_complete_matrix(self):
        self.assertEqual(inspect(self.root)["capture_count"], 24)

    def test_duplicate_decoded_pixels(self):
        with Image.open(self.root / "phone-rear-still.png") as im:
            im.save(self.root / "phone-rear-edge-still.png", compress_level=0)
        with self.assertRaisesRegex(ValueError, "Duplicate decoded image"):
            inspect(self.root)

    def test_incomplete_or_transparent(self):
        path = self.root / "phone-side-still.png"
        path.unlink()
        with self.assertRaises(FileNotFoundError):
            inspect(self.root)
        Image.new("RGBA", (720, 1280), (20, 30, 40, 0)).save(path)
        with self.assertRaisesRegex(ValueError, "opaque"):
            inspect(self.root)
