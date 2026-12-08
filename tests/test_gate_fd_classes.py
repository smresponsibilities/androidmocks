import unittest
from scripts.gate_fd_classes import evaluate, APP_CANDIDATES, GPU_CANDIDATES, EMULATOR_CANDIDATES


def row(**changes):
    return {**dict.fromkeys(APP_CANDIDATES + GPU_CANDIDATES + EMULATOR_CANDIDATES, 4), **changes}


class FdClassGateTest(unittest.TestCase):
    def test_flat(self):
        self.assertEqual(evaluate([row() for _ in range(5)], row())["status"], "within-class-limits")

    def test_app_slope_and_tail_independently_fail(self):
        self.assertEqual(evaluate([row(file=i) for i in range(5)], row(file=0))["class_gate_failures"], ["file"])
        self.assertEqual(evaluate([row() for _ in range(5)], row(pipe=6))["class_gate_failures"], ["pipe"])

    def test_gpu_recovered_vs_sustained(self):
        samples = [row(sync_file=i) for i in range(5)]
        self.assertEqual(evaluate(samples, row(sync_file=0))["class_gate_failures"], [])
        self.assertEqual(evaluate(samples, row(sync_file=3))["class_gate_failures"], ["sync_file"])

    def test_emulator_growth_not_clearance(self):
        report = evaluate([row(emulator_pipe=i) for i in range(5)], row(emulator_pipe=4))
        self.assertEqual(report["status"], "unresolved-emulator-growth")
        self.assertEqual(report["unresolved_emulator_classes"], ["emulator_pipe"])

    def test_reject_missing_sample(self):
        with self.assertRaises(ValueError):
            evaluate([row() for _ in range(4)], row())
        with self.assertRaises(ValueError):
            evaluate([row() for _ in range(5)], {})
