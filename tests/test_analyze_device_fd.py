import tempfile
import unittest
from pathlib import Path

from scripts.analyze_device_fd import analyze, device_counts, PHASES


class DeviceFdTest(unittest.TestCase):
    def test_four_phase_growth(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            for cycle in range(1, 7):
                (p / f"meta-{cycle}.txt").write_text(f"{cycle},123,50,0,1000,4\n")
                for phase, prefix in PHASES.items():
                    count = 4 + (cycle if phase == "fixture" else 0)
                    (p / f"{prefix}fd-{cycle}.txt").write_text(f"device,{count}\nother,30\n")
                    (p / f"{prefix}device-fd-{cycle}.txt").write_text(f"gpu_device,{count}\n")
                    (p / f"{prefix}meminfo-{cycle}.txt").write_text(
                        "** MEMINFO in pid 123 [com.androidmocks.app] **\n Pss Total\n Native Heap 100 0\n TOTAL 200 0\n")
            self.assertEqual(analyze(p)["fixture_minus_surface_slopes"]["gpu_device"], 1)
            (p / "surface-device-fd-2.txt").unlink()
            with self.assertRaises(FileNotFoundError):
                analyze(p)

    def test_no_path_or_bad_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "sample"
            for value in ("/dev/private,1\n", "gpu_device,0\n", "gpu_device,1\ngpu_device,1\n",
                          "gpu_device,2\n"):
                p.write_text(value)
                with self.assertRaises(ValueError):
                    device_counts(p, 1)

    def test_empty_valid_only_for_zero_devices(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "sample"
            p.write_text("")
            self.assertEqual(sum(device_counts(p, 0).values()), 0)
            with self.assertRaises(ValueError):
                device_counts(p, 1)


if __name__ == "__main__":
    unittest.main()
