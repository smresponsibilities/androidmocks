import unittest
from scripts.check_utp_candidate import APPS, TARGETS, verify

class UtpCandidateTest(unittest.TestCase):
    def graphs(self):
        before = {n: ["example:unchanged:1"] for n in APPS}
        after = dict(before)
        for name, (group, old, new) in TARGETS.items():
            before[name] = [f"{group}:test:{old}"]
            after[name] = [f"{group}:test:{new}"]
        return before, after

    def test_exact_scoped_changes(self):
        before, after = self.graphs()
        self.assertEqual(set(TARGETS), set(verify(before, after)))

    def test_app_drift_rejected(self):
        before, after = self.graphs()
        after["debugRuntimeClasspath"] = ["example:unchanged:2"]
        with self.assertRaises(ValueError):
            verify(before, after)

    def test_mixed_or_missing_family_rejected(self):
        before, after = self.graphs()
        name = next(iter(TARGETS))
        after[name] += before[name]
        with self.assertRaises(ValueError):
            verify(before, after)
        after[name] = []
        with self.assertRaises(ValueError):
            verify(before, after)
