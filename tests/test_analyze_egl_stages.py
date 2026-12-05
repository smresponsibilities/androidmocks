import csv
import tempfile
import unittest
from pathlib import Path
from scripts.analyze_egl_stages import PHASES, analyze
from scripts.analyze_pipe_discrimination import FIELDS


class EglStagesTest(unittest.TestCase):
    def test_all_modes_and_missing_stage(self):
        for mode, phases in PHASES.items():
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                path = Path(tmp)
                (path / "completed.txt").write_text(f"{mode},42,6\n")
                sequence = [(0, "baseline")]
                if mode == "pbuffer_held":
                    sequence.extend([(0, "held_initialized"), (0, "held_configured")])
                sequence.extend((c, p) for c in range(1, 7) for p in phases)
                if mode == "pbuffer_held":
                    sequence.append((7, "held_terminated"))
                sequence.append((7, "tail"))
                with (path / "samples.csv").open("w", newline="") as stream:
                    writer = csv.writer(stream)
                    writer.writerow(FIELDS)
                    for i, (c, p) in enumerate(sequence):
                        n = min(c, 6)
                        writer.writerow([c, p, 42, i*10+(5000 if p=="tail" else 0),
                                         90+n, n, 0, n, 0, 10, 0, 0, 0, 0, 1, 9, 0])
                self.assertEqual(analyze(path, mode)["settled_trends"]["emulator_pipe"]["slope_per_cycle"], 1)
                f = path / "samples.csv"
                lines = f.read_text().splitlines()
                f.write_text("\n".join(lines[:3]+lines[4:])+"\n")
                with self.assertRaises(ValueError):
                    analyze(path, mode)
