import unittest
from scripts.check_16kb_alignment import load_segments


def load(align="0x4000", offset="0x000000", vaddr="0x000000"):
    return f"  LOAD {offset} {vaddr} 0x000000 0x1000 0x1000 R E {align}"


class AlignmentTest(unittest.TestCase):
    def test_16k_and_larger(self):
        self.assertEqual(load_segments(load() + "\n" + load("0x10000")), [16384, 65536])

    def test_4k_or_mixed_rejected(self):
        for report in [load("0x1000"), load() + "\n" + load("0x2000")]:
            with self.assertRaises(ValueError):
                load_segments(report)

    def test_missing_or_invalid_rejected(self):
        for report in ["DYNAMIC only", "LOAD 0", load("0x6000"), load("0")]:
            with self.assertRaises(ValueError):
                load_segments(report)

    def test_incongruent_offsets_rejected(self):
        with self.assertRaises(ValueError):
            load_segments(load(offset="0x1000", vaddr="0x2000"))
        self.assertEqual(load_segments(load(offset="0x1000", vaddr="0x5000")), [16384])
