import unittest
from scripts.check_build_classpath import verify

class ClasspathGateTest(unittest.TestCase):
    def test_before_and_after(self):
        before = "+--- org.bitbucket.b_c:jose4j:0.9.5\n\\--- org.jdom:jdom2:2.0.6"
        after = "+--- org.bitbucket.b_c:jose4j:0.9.5 -> 0.9.6\n\\--- org.jdom:jdom2:2.0.6 -> 2.0.6.1"
        self.assertEqual(2, len(verify(before, "before")))
        self.assertEqual(2, len(verify(after, "after")))

    def test_missing_or_old_or_failed(self):
        good = "org.bitbucket.b_c:jose4j:0.9.6\norg.jdom:jdom2:2.0.6.1"
        for invalid in ("", good.replace("2.0.6.1", "2.0.6"), good + "\norg.jdom:jdom2:2.0.6", good + " FAILED"):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                verify(invalid, "after")

    def test_substituted_version_is_not_selected(self):
        with self.assertRaises(ValueError):
            verify("org.bitbucket.b_c:jose4j:0.9.6 -> 0.9.5\norg.jdom:jdom2:2.0.6.1", "after")
