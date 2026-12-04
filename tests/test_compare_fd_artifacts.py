import hashlib
import tempfile
import unittest
import warnings
from pathlib import Path
from zipfile import ZipFile

from scripts.compare_fd_artifacts import compare_archives, load_archive
from test_analyze_fd_classes import populate


def make_archive(root, name, growth=2, fingerprint="device:16", omit=None, duplicate=False, passed=True):
    directory = root / (name + "-samples")
    directory.mkdir()
    populate(directory, fixture_growth=growth)
    path = root / (name + ".zip")
    entries = {
        "fingerprint.txt": fingerprint,
        "gpu-mode.txt": "Emulator graphics mode: swangle",
        "emulator-version.txt": "Android emulator version 37.3.10.0\nlicense",
        "host-packages.txt": "libpulse0\t1\npython3-pil\t2",
        "fixture-debug.txt": "fixture SHA-256 " + "a" * 64,
        "pixelcopy-instrumentation.txt": "\n".join(
            [f"INSTRUMENTATION_STATUS: test=test{i}" for i in range(6)]
            + ["OK (6 tests)" if passed else "FAILURES!!!", "INSTRUMENTATION_CODE: -1"]),
    }
    entries.update({"telemetry/" + p.name: p.read_text() for p in directory.iterdir()})
    with ZipFile(path, "w") as archive:
        for key, value in entries.items():
            if key != omit:
                archive.writestr(key, value)
        if duplicate:
            with warnings.catch_warnings():
                warnings.simplefilter("ignore", UserWarning)
                archive.writestr("fingerprint.txt", fingerprint)
    return path, hashlib.sha256(path.read_bytes()).hexdigest()


class CompareArtifactTest(unittest.TestCase):
    def test_matched_comparison(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            before, bsha = make_archive(root, "before")
            after, asha = make_archive(root, "after", growth=0)
            result = compare_archives(before, after, bsha, asha)
            self.assertEqual(result["comparison"]["control_adjusted_change"]["sync_file"], -2)

    def test_mismatched_fingerprint(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            before, bsha = make_archive(root, "before")
            after, asha = make_archive(root, "after", fingerprint="device:8")
            with self.assertRaisesRegex(ValueError, "fingerprint"):
                compare_archives(before, after, bsha, asha)

    def test_digest_mismatch(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, _ = make_archive(Path(tmp), "before")
            with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
                load_archive(path, "0" * 64)

    def test_missing_control(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, sha = make_archive(Path(tmp), "before", omit="telemetry/activity-fd-2.txt")
            with self.assertRaisesRegex(ValueError, "exactly one"):
                load_archive(path, sha)

    def test_duplicate_member(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, sha = make_archive(Path(tmp), "before", duplicate=True)
            with self.assertRaisesRegex(ValueError, "exactly one"):
                load_archive(path, sha)

    def test_failed_instrumentation(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, sha = make_archive(Path(tmp), "before", passed=False)
            with self.assertRaisesRegex(ValueError, "six named"):
                load_archive(path, sha)

    def test_same_archive_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, sha = make_archive(Path(tmp), "before")
            with self.assertRaisesRegex(ValueError, "distinct"):
                compare_archives(path, path, sha, sha)


if __name__ == "__main__":
    unittest.main()
