import tempfile
import unittest
from pathlib import Path

from scripts.analyze_native_stage import analyze


def populate(p):
    (p / "completed.txt").write_text("engine,123,6\n")
    for phase in ("control", "stage"):
        for cycle in range(1, 7):
            count = 4 + (cycle if phase == "stage" else 0)
            (p / f"{phase}-fd-{cycle}.txt").write_text(f"device,{count}\nother,30\n")
            (p / f"{phase}-device-fd-{cycle}.txt").write_text(f"emulator_pipe,{count}\n")
            (p / f"{phase}-unknown-fd-{cycle}.txt").write_text("")
            (p / f"{phase}-meminfo-{cycle}.txt").write_text(
                "** MEMINFO in pid 123 [com.androidmocks.app] **\n Pss Total\n Native Heap 100 0\n TOTAL 200 0\n")


class NativeStageAnalysisTest(unittest.TestCase):
    def test_stage_slope(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            populate(p)
            self.assertEqual(analyze(p, "engine")["stage_minus_control_slopes"]["emulator_pipe"], 1)

    def test_mismatched_stage(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            populate(p)
            with self.assertRaises(ValueError):
                analyze(p, "swapchain")

    def test_missing_sample(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            populate(p)
            (p / "stage-fd-4.txt").unlink()
            with self.assertRaises(FileNotFoundError):
                analyze(p, "engine")

    def test_mismatched_pid(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            populate(p)
            f = p / "control-meminfo-3.txt"
            f.write_text(f.read_text().replace("pid 123", "pid 456"))
            with self.assertRaises(ValueError):
                analyze(p, "engine")
