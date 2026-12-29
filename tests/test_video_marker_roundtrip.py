import unittest
from scripts.video_marker_roundtrip import pixels, read_marker, WIDTH
from scripts.video_timing_oracle import Frame


class MarkerTests(unittest.TestCase):
    def test_marker_roundtrip(self):
        frame = Frame(123456, 9999, 1_234_567_890)
        self.assertEqual(read_marker(pixels(frame), frame.pts_us), frame)

    def test_marker_rejects_corrupted_cell(self):
        image = bytearray(pixels(Frame(7, 0, 123)))
        for y in range(8):
            for x in range(8):
                image[y*WIDTH+x] = 255-image[y*WIDTH+x]
        with self.assertRaises(ValueError):
            read_marker(image, 0)

    def test_marker_rejects_ambiguous_and_truncated(self):
        image = bytearray(pixels(Frame(0, 0, 0)))
        for y in range(8):
            for x in range(8):
                image[y*WIDTH+x] = 128
        with self.assertRaises(ValueError):
            read_marker(image, 0)
        with self.assertRaises(ValueError):
            read_marker(image[:-1], 0)
