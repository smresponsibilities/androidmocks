import tempfile
from pathlib import Path
import unittest
from scripts.audit_dependency_advisories import inventory, scan


class AdvisoryTests(unittest.TestCase):
    def test_scope_union(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "gradle").mkdir()
            (root / "app").mkdir()
            (root / "app/gradle.lockfile").write_text("# lock\na:b:1=debugRuntimeClasspath,testRuntimeClasspath\nempty=foo\n")
            (root / "gradle/verification-metadata.xml").write_text(
                '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">'
                '<components><component group="a" name="b" version="1"/>'
                '<component group="c" name="d" version="2"/></components></verification-metadata>')
            p = inventory(root)
            self.assertEqual(p[("a", "b", "1")], {"verification-metadata",
                             "app/gradle.lockfile:debugRuntimeClasspath",
                             "app/gradle.lockfile:testRuntimeClasspath"})
            self.assertEqual(p[("c", "d", "2")], {"verification-metadata"})

    def test_pagination_and_deduplication(self):
        def query(q):
            if q[0].get("page_token"):
                return [{"vulns": [{"id": "CVE-B"}, {"id": "CVE-A"}]}]
            return [{"vulns": [{"id": "CVE-A"}], "next_page_token": "page"}]
        rows = scan({("a", "b", "1"): {"scope"}}, query)
        self.assertEqual(rows[0]["advisory_ids"], ["CVE-A", "CVE-B"])

    def test_invalid_response_rejected(self):
        for response in ([], [{"error": "failure"}]):
            with self.subTest(response=response), self.assertRaises(ValueError):
                scan({("a", "b", "1"): {"scope"}}, lambda _: response)
