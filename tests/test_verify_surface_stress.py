import tempfile
import unittest
from pathlib import Path

from scripts.verify_surface_stress import verify


def populate(directory, growth=0, graphics=True):
    for cycle in range(1, 101):
        (directory / f"meta-{cycle}.txt").write_text(f"{cycle},123,{50 + cycle * growth},0,1000,4\n")
        (directory / f"fd-{cycle}.txt").write_text(f"other,{49 + cycle * growth}\nvanished,1\n")
        (directory / f"timing-{cycle}.txt").write_text(f"{cycle},1000\n")
        gpu = " EGL mtrack 0 0\n GL mtrack 0 0\n Gfx dev 0 0\n" if graphics else ""
        (directory / f"meminfo-{cycle}.txt").write_text(
            "** MEMINFO in pid 123 [com.androidmocks.app] **\n Pss Total\n Native Heap 100 0\n"
            + gpu + " TOTAL 200 0\nApp Summary\n Graphics: 0\n TOTAL PSS: 200\n")
    (directory / "completed.txt").write_text("100,123\n")


class SurfaceStressVerifierTest(unittest.TestCase):
    def check_case(self, modify, error):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            populate(directory)
            modify(directory)
            with self.assertRaises(error):
                verify(directory)

    def test_complete_flat(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            populate(directory)
            report = verify(directory)
            self.assertEqual(report["completed_cycles"], 100)
            self.assertEqual(report["status"], "within-proposed-limits")
            self.assertEqual(report["fd_classes"]["observed_total"]["delta"], 0)

    def test_growth_is_not_clearance(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            populate(directory, growth=1)
            self.assertEqual(verify(directory)["status"], "suspected-growth")

    def test_missing_graphics_inconclusive(self):
        with tempfile.TemporaryDirectory() as temp:
            directory = Path(temp)
            populate(directory, graphics=False)
            self.assertEqual(verify(directory)["status"], "inconclusive")

    def test_missing_sample(self):
        self.check_case(lambda p: (p / "meta-47.txt").unlink(), FileNotFoundError)

    def test_wrong_completion(self):
        self.check_case(lambda p: (p / "completed.txt").write_text("99,123"), ValueError)

    def test_wrong_timing_cycle(self):
        self.check_case(lambda p: (p / "timing-47.txt").write_text("46,1000"), ValueError)

    def test_wrong_process(self):
        self.check_case(lambda p: (p / "meta-47.txt").write_text("47,321,50,0,1000,4"), ValueError)


if __name__ == "__main__":
    unittest.main()
