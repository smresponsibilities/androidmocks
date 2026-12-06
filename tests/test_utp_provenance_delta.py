import unittest
from scripts.audit_utp_provenance_delta import FIXED, OLD, compare, canonical_url

class UtpProvenanceTest(unittest.TestCase):
    def test_exact_candidate_coordinates(self):
        self.assertEqual(14, len(FIXED))
        self.assertEqual(25, len(OLD))
        self.assertFalse(FIXED & OLD)
        for g,n,v in FIXED:
            self.assertTrue(canonical_url((g,n,v,f"{n}-{v}.jar")).endswith(f"/{n}-{v}.jar"))

    def test_reject_old_or_unrelated(self):
        for g,n,v in list(OLD)+[("example","unexpected","1")]:
            with self.assertRaises(ValueError):
                canonical_url((g,n,v,f"{n}-{v}.jar"))

    def test_changed_digest_not_reused(self):
        k=("g","a","1","a.jar")
        self.assertEqual([k],compare({k:"a"},{k:"b"})["changed_digest"])
