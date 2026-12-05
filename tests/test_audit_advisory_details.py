import unittest
from scripts.audit_advisory_details import build_evidence,detail

class AdvisoryDetailsTest(unittest.TestCase):
    def test_build_substitution_not_selected(self):
        coordinate="g:a:1"
        result=build_evidence(coordinate,["+--- g:a:1 -> 2 (*)","| +--- g:a:1"])
        self.assertEqual(result["selected_lines"],["| +--- g:a:1"])
        self.assertEqual(result["substituted_lines"],["+--- g:a:1 -> 2 (*)"])

    def test_missing_severity_or_package_fails_review(self):
        i="GHSA-xxph-c9ww-hj94"
        data={"ghsa_id":i,"severity":"high","vulnerabilities":[{"package":{"ecosystem":"maven","name":"g:a"},"vulnerable_version_range":"< 2","first_patched_version":{"identifier":"2"}}]}
        self.assertEqual(detail(i,data,"g:a:1")["status"],"review_required")
        self.assertEqual(detail(i,data,"g:b:1")["status"],"incomplete")
        self.assertEqual(detail(i,dict(data,severity=None),"g:a:1")["status"],"incomplete")
        self.assertEqual(detail(i,dict(data,withdrawn_at="2026-01-01"),"g:a:1")["status"],"withdrawn_review_required")
        with self.assertRaises(ValueError):
            detail(i,dict(data,ghsa_id="other"),"g:a:1")
