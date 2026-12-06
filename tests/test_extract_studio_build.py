import hashlib
from pathlib import Path
import tempfile
import unittest
import zipfile

from scripts.extract_studio_build import APKS, extract


class StudioBuildTransferTest(unittest.TestCase):
    def create(self, path, source="a"*40, tampered=False, mapping_tampered=False, release_lint="No issues found."):
        with zipfile.ZipFile(path, "w") as z:
            manifest = []
            for name in APKS:
                raw = name.encode()
                manifest.append(hashlib.sha256(raw).hexdigest()+"  "+name)
                z.writestr(name, raw+b"bad" if tampered else raw)
            z.writestr("evidence/source-commit.txt", source)
            z.writestr("evidence/apk-SHA256SUMS", "\n".join(manifest))
            z.writestr("evidence/lint-results-debug.txt", "No issues found.")
            z.writestr("evidence/lint-results-release.txt", release_lint)
            mapping=b"com.example.Original -> a:"
            z.writestr("evidence/r8-mapping.txt", mapping+b"bad" if mapping_tampered else mapping)
            z.writestr("evidence/r8-SHA256SUMS", hashlib.sha256(mapping).hexdigest()+"  evidence/r8-mapping.txt")
            z.writestr("evidence/filament-aar-sha256.txt", "verified")

    def test_transfer_and_reject_wrong_commit(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            archive=root/"build.zip"
            self.create(archive)
            extract(archive, "a"*40, root)
            self.assertTrue(all((root/n).is_file() for n in APKS))
            with self.assertRaises(ValueError):
                extract(archive, "b"*40, root)

    def test_tamper(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            archive=root/"build.zip"
            self.create(archive,tampered=True)
            with self.assertRaises(ValueError):
                extract(archive,"a"*40,root)

    def test_release_lint_and_mapping_are_mandatory(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            archive=root/"build.zip"
            for kwargs in ({"release_lint":"Found 1 error"}, {"mapping_tampered":True}):
                self.create(archive, **kwargs)
                with self.assertRaises(ValueError):
                    extract(archive,"a"*40,root)
