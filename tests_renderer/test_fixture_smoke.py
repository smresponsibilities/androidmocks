import tempfile
import unittest
from pathlib import Path

from PIL import Image, ImageDraw

from scripts.fixture_smoke import crashes, demo_pixels, pixels, ready, viewport_bounds


class FixtureSmokeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.xml = self.root / "window.xml"
        self.png = self.root / "screen.png"
        self.log = self.root / "crash.txt"
        self.xml.write_text(
            '<hierarchy><node package="com.androidmocks.app" '
            'content-desc="Interactive synthetic 3D device" bounds="[40,40][120,120]"/>'
            '<node package="com.androidmocks.app" text="3D frame submitted"/></hierarchy>'
        )

    def colored(self, origin, flip=False):
        image = Image.new("RGB", (160, 160), (25, 25, 25))
        x, y = origin
        colors = [(220, 35, 55), (35, 170, 80), (40, 90, 230), (245, 210, 40)]
        if flip:
            colors[0], colors[1] = colors[1], colors[0]
        draw = ImageDraw.Draw(image)
        for i, color in enumerate(colors):
            a, b = x + (i % 2) * 20, y + (i // 2) * 20
            draw.rectangle((a, b, a + 19, b + 19), fill=color)
        image.save(self.png)

    def test_valid_roi_and_ready(self):
        self.colored((55, 55))
        self.assertEqual(viewport_bounds(self.xml), (40, 40, 120, 120))
        ready(self.xml)
        pixels(self.png, self.xml)

    def test_colored_ui_outside_roi_cannot_pass(self):
        self.colored((0, 0))
        with self.assertRaisesRegex(ValueError, "Missing visible"):
            pixels(self.png, self.xml)

    def test_consumer_demo_distinguishes_diagnostic_quadrants(self):
        self.colored((55, 55))
        with self.assertRaisesRegex(ValueError, "Field Notes"):
            demo_pixels(self.png, self.xml)
        image = Image.new("RGB", (160, 160), (25, 25, 25))
        draw = ImageDraw.Draw(image)
        draw.rectangle((60, 46, 99, 114), fill=(244, 241, 232))
        draw.rectangle((64, 70, 95, 94), fill=(32, 83, 66))
        image.save(self.png)
        demo_pixels(self.png, self.xml)

    def test_flipped_screen_fails(self):
        self.colored((55, 55), flip=True)
        with self.assertRaisesRegex(ValueError, "orientation"):
            pixels(self.png, self.xml)

    def test_missing_duplicate_or_outside_bounds_fail(self):
        self.colored((55, 55))
        for text in [
            "<hierarchy/>",
            self.xml.read_text().replace("</hierarchy>", self.xml.read_text().split("<hierarchy>")[1]),
            self.xml.read_text().replace("[120,120]", "[200,200]"),
        ]:
            self.xml.write_text(text)
            with self.assertRaises(ValueError):
                pixels(self.png, self.xml)

    def test_native_and_java_crashes_fail(self):
        for line in ["E AndroidRuntime: FATAL EXCEPTION: main",
                     "F libc: Fatal signal 11 (SIGSEGV), code 1",
                     "F DEBUG: signal 6 (SIGABRT), code -1",
                     "F DEBUG: backtrace:", "F DEBUG: Abort message: 'error'"]:
            with self.subTest(line=line):
                self.log.write_text(line + "\n")
                with self.assertRaisesRegex(ValueError, "Crash evidence"):
                    crashes(self.log)

    def test_clean_and_nonfatal_signal_mentions_pass(self):
        for line in ["", "I Runtime: installed SIGSEGV handler"]:
            self.log.write_text(line)
            crashes(self.log)
