import tempfile
import unittest
from pathlib import Path

from scripts.analyze_fd_classes import analyze, compare, read_histogram


def populate(directory, fixture_growth=2, activity_growth=0, pid=123):
    for cycle in range(1, 7):
        (directory / f"meta-{cycle}.txt").write_text(f"{cycle},{pid},50,0,1000,4\n")
        for prefix, growth in (("control-", 0), ("activity-", activity_growth), ("", fixture_growth)):
            (directory / f"{prefix}fd-{cycle}.txt").write_text(
                f"other,40\nsync_file,{2 + growth * cycle}\nvanished,1\n")
            (directory / f"{prefix}meminfo-{cycle}.txt").write_text(
                f"** MEMINFO in pid {pid} [com.androidmocks.app] **\n"
                " Pss Total\n Native Heap 100 0\n TOTAL 200 0\n")


class FdClassesTest(unittest.TestCase):
    def test_class_trends_and_control_difference(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            populate(directory, activity_growth=1)
            report = analyze(directory)
            self.assertEqual(report["phases"]["collector"]["metrics"]["observed_total"]["slope_per_cycle"], 0)
            self.assertEqual(report["phases"]["fixture"]["metrics"]["sync_file"]["slope_per_cycle"], 2)
            self.assertEqual(report["slope_differences_per_cycle"]["sync_file"]["fixture_minus_activity"], 1)
            self.assertEqual(report["phases"]["fixture"]["samples"][0]["observed_total"], 44)

    def test_comparison_separate_processes(self):
        with tempfile.TemporaryDirectory() as root:
            before, after = Path(root) / "before", Path(root) / "after"
            before.mkdir()
            after.mkdir()
            populate(before, pid=123)
            populate(after, fixture_growth=0, pid=456)
            result = compare(analyze(before), analyze(after))
            self.assertEqual(result["control_adjusted_change"]["sync_file"], -2)

    def test_missing_control(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            populate(directory)
            (directory / "activity-fd-3.txt").unlink()
            with self.assertRaises(FileNotFoundError):
                analyze(directory)

    def test_mismatched_control_pid(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            populate(directory)
            path = directory / "activity-meminfo-3.txt"
            path.write_text(path.read_text().replace("pid 123", "pid 999"))
            with self.assertRaises(ValueError):
                analyze(directory)

    def test_invalid_histograms(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / "fd.txt"
            for sample in ("", "vanished,1\n", "device,1\ndevice,2\n", "unknown,1\n",
                           "device,-1\n", "device,0\n", "device,1,2\n"):
                with self.subTest(sample=sample):
                    path.write_text(sample)
                    with self.assertRaises(ValueError):
                        read_histogram(path)

    def test_missing_class_zero_and_vanished_separate(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / "fd.txt"
            path.write_text("device,3\nvanished,2\n")
            values = read_histogram(path)
            self.assertEqual(values["sync_file"], 0)
            self.assertEqual(values["vanished"], 2)


if __name__ == "__main__":
    unittest.main()
