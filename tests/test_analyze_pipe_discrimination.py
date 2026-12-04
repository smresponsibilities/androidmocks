import csv
import tempfile
import unittest
from pathlib import Path

from scripts.analyze_pipe_discrimination import FIELDS, analyze


class PipeDiscriminationTest(unittest.TestCase):
    def populate(self, directory, bad=None):
        (directory / "completed.txt").write_text("engine,42,6\n")
        with (directory / "samples.csv").open("w", newline="") as stream:
            writer = csv.writer(stream)
            writer.writerow(FIELDS)
            for i in range(8):
                count = min(i, 6)
                row = [i, "baseline" if i == 0 else "tail" if i == 7 else "cycle",
                       42, i * 500 if i < 7 else 8000, 90+count, count,
                       0, count, 0, 10, 0, 0, 1, 1, 0, 8, 0]
                if i == 4 and bad:
                    row[FIELDS.index(bad[0])] = bad[1]
                writer.writerow(row)

    def test_slope_and_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            self.populate(p)
            report = analyze(p, "engine")
            self.assertEqual(report["trends"]["pipe_goldfish_dprctd"]["slope_per_cycle"], 1)
            self.assertEqual(report["samples"][-1]["emulator_pipe"], 6)

    def test_bad_invariants(self):
        for bad in (("emulator_pipe", 99), ("task_count", 11), ("pid", 43),
                    ("cycle", 8), ("total_fd", 131), ("other", "/private/path")):
            with self.subTest(bad=bad), tempfile.TemporaryDirectory() as tmp:
                p = Path(tmp)
                self.populate(p, bad)
                with self.assertRaises(ValueError):
                    analyze(p, "engine")

    def test_missing_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            self.populate(p)
            f = p / "samples.csv"
            f.write_text("\n".join(f.read_text().splitlines()[:-1])+"\n")
            with self.assertRaises(ValueError):
                analyze(p, "engine")
