import tempfile
import unittest
from pathlib import Path
from subprocess import TimeoutExpired
from unittest.mock import patch

from scripts.run_surface_stress import expected_samples, export_samples, instrumentation_ok, run


class StressRunnerTest(unittest.TestCase):
    def test_expected_unique_samples(self):
        names = expected_samples()
        self.assertEqual(len(names), 401)
        self.assertEqual(len(set(names)), 401)
        self.assertEqual(names[-1], "completed.txt")

    def test_partial_exports_preserved(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "telemetry"

            def read(name, timeout):
                if name == "fd-10.txt":
                    raise TimeoutExpired("adb", timeout)
                if name == "meminfo-20.txt":
                    return b""
                return b"evidence"

            errors = export_samples(path, read)
            self.assertEqual(len(errors), 2)
            self.assertEqual(len(list(path.iterdir())), 399)
            self.assertTrue((path / "completed.txt").is_file())

    def test_expired_export_budget(self):
        with tempfile.TemporaryDirectory() as tmp:
            with patch("scripts.run_surface_stress.time.monotonic", side_effect=[0, 181]):
                errors = export_samples(Path(tmp) / "telemetry", lambda *_: b"data")
            self.assertIn("budget exhausted", errors[0])

    def test_instrumentation_completion(self):
        good = "OK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        self.assertTrue(instrumentation_ok(good, 0))
        for log, rc in ((good, 1), (good, None), ("OK (1 test)", 0),
                        (good + "FAILURES!!!", 0), (good.replace("(1 test)", "(2 tests)"), 0)):
            self.assertFalse(instrumentation_ok(log, rc))

    def test_physical_serial_rejected_before_adb(self):
        with tempfile.TemporaryDirectory() as tmp:
            with patch("scripts.run_surface_stress.adb") as adb:
                with self.assertRaises(ValueError):
                    run("physical123", Path(tmp) / "out")
                adb.assert_not_called()


if __name__ == "__main__":
    unittest.main()
