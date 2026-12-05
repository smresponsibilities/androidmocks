import unittest
from scripts.capture_presentation import candidates, latency, MAX_TIME


class PresentationDiagnosticTest(unittest.TestCase):
    def test_only_owned_fixture_surface(self):
        good = "SurfaceView[com.androidmocks.app/.FixtureActivity]#12"
        self.assertEqual(candidates(good + "\nSurfaceView[other.com.androidmocks.app/.FixtureActivity]#13\nSurfaceView[com.androidmocks.app/.MainActivity]#1"), [good])

    def test_ambiguous_candidates_retained(self):
        a = "SurfaceView[com.androidmocks.app/.FixtureActivity]#1"
        b = a[:-1] + "2"
        self.assertEqual(candidates(a+"\n"+b), [a,b])

    def test_pending_and_zero_not_presentation(self):
        result = latency(f"16666667\n0 0 0\n100 {MAX_TIME} 120\n100 140 120\n")
        self.assertEqual(result["pending_rows"], 1)
        self.assertEqual(result["zero_rows"], 1)
        self.assertEqual(result["rows"][0]["actual_minus_ready_ns"], 20)

    def test_no_valid_frame(self):
        for raw in ("", "0\n", "16666667\n0 0 0\n", "16666667\npermission denied"):
            with self.subTest(raw=raw):
                self.assertEqual(latency(raw)["status"], "unavailable")
