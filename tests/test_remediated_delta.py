import unittest
from scripts.audit_remediated_delta import compare, canonical_url, inventory

class DeltaTest(unittest.TestCase):
    def test_distinguishes_existing_digest_changes_from_new_files(self):
        a, b, c = ("g", "a", "1", "a.jar"), ("g", "b", "1", "b.jar"), ("g", "c", "1", "c.jar")
        self.assertEqual(compare({a: "x", b: "y"}, {a: "z", c: "w"}),
                         {"unchanged": [], "changed_digest": [a], "added": [c], "removed": [b]})

    def test_only_expected_paths(self):
        self.assertEqual(canonical_url(("org.jdom", "jdom2", "2.0.6.1", "jdom2-2.0.6.1.jar")),
                         "https://repo.maven.apache.org/maven2/org/jdom/jdom2/2.0.6.1/jdom2-2.0.6.1.jar")
        for key in [("org.jdom", "jdom2", "2.0.6", "jdom2-2.0.6.jar"),
                    ("org.jdom", "jdom2", "2.0.6.1", "../x.jar")]:
            with self.assertRaises(ValueError):
                canonical_url(key)

    def test_reject_ambiguous_checksums(self):
        raw = ('<verification-metadata xmlns="https://schema.gradle.org/dependency-verification">'
               '<components><component group="g" name="a" version="1">'
               '<artifact name="a.jar"><sha256 value="' + '0'*64 + '"/><sha256 value="' + '1'*64 +
               '"/></artifact></component></components></verification-metadata>')
        with self.assertRaises(ValueError):
            inventory(raw)
