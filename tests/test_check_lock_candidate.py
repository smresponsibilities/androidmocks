import tempfile
import unittest
from pathlib import Path
from scripts.check_lock_candidate import check


class CandidateTest(unittest.TestCase):
    def test_exact_graph_and_no_trust_bypass(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("gradle", "app", "core-model"):
                (root / name).mkdir()
            (root / "app/gradle.lockfile").write_text("a:b:1=debugRuntimeClasspath\n")
            (root / "core-model/gradle.lockfile").write_text("x:y:1=runtimeClasspath\n")
            (root / "buildscript-gradle.lockfile").write_text("x:y:2=classpath\n")
            metadata = root / "gradle/verification-metadata.xml"
            base = '<verification-metadata><configuration><verify-metadata>true</verify-metadata>{}</configuration><components><component group="a" name="b" version="1"><artifact name="b.jar"><sha256 value="' + "a"*64 + '"/></artifact></component></components></verification-metadata>'
            metadata.write_text(base.format(""))
            check(root, {"debugRuntimeClasspath": ["a:b:1"]})
            with self.assertRaises(ValueError):
                check(root, {"debugRuntimeClasspath": ["a:b:2"]})
            metadata.write_text(base.format('<trusted-artifacts><trust group=".*" regex="true"/></trusted-artifacts>'))
            with self.assertRaises(ValueError):
                check(root, {"debugRuntimeClasspath": ["a:b:1"]})
