import tempfile
import unittest
from pathlib import Path

from scripts.collect_fixture_telemetry import collect, read_metadata


class CollectTelemetryTest(unittest.TestCase):
    def test_metadata(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / "meta-1.txt"
            path.write_text("1,123,50,2,1000,8\n")
            self.assertEqual(read_metadata(path, 1), dict(cycle=1, pid=123, fd_count=50, entity_count=2, native_heap_bytes=1000))
            for invalid in ("2,123,50,2,1000,8", "1,0,50,2,1000,8", "1,123,0,2,1000,8", "1,123,50,8,1000,8", "1,123,50,2,-1,8", "1,123,50,2,1000", "1,123,50,2,1000,8\n1,123,50,2,1000,8"):
                path.write_text(invalid)
                with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                    read_metadata(path, 1)

    def test_collection_rejects_missing_and_restarted_process(self):
        with tempfile.TemporaryDirectory() as root:
            directory = Path(root)
            for cycle in range(1, 7):
                (directory / f"meta-{cycle}.txt").write_text(f"{cycle},123,50,2,1000,8")
                (directory / f"meminfo-{cycle}.txt").write_text(f"raw-{cycle}")
            def parse(raw, pid):
                self.assertTrue(raw.startswith("raw-"))
                self.assertIn(pid, (123, 456))
                return {"total_pss_kb": 8000}
            self.assertEqual(len(collect(directory, 6, parse)), 6)
            (directory / "meta-6.txt").write_text("6,456,50,2,1000,8")
            with self.assertRaises(ValueError):
                collect(directory, 6, parse)
            (directory / "meminfo-6.txt").unlink()
            with self.assertRaises(FileNotFoundError):
                collect(directory, 6, parse)
