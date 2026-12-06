import unittest
from scripts.parse_meminfo_slope import COLUMNS, analyze, parse_meminfo


def samples():
    return [dict(zip(COLUMNS, (cycle, 123, 50+(cycle//10)%2, 0, 1000000,
                               800, 1000, 2000, 400, 3400, 8000)))
            for cycle in range(10, 101, 10)]


class TelemetryTest(unittest.TestCase):
    def test_flat_noisy(self):
        self.assertEqual(analyze(samples())["status"], "within-proposed-limits")

    def test_fd_leak(self):
        rows = samples()
        for row in rows:
            row["fd_count"] += row["cycle"]
        report = analyze(rows)
        self.assertEqual(report["status"], "suspected-growth")
        self.assertIn("fd_count", report["failures"][0])

    def test_gpu_leak_even_if_heap_flat(self):
        rows = samples()
        for row in rows:
            row["gl_kb"] += row["cycle"]*256
        self.assertEqual(analyze(rows)["status"], "suspected-growth")

    def test_entity_change(self):
        rows = samples()
        rows[3]["entity_count"] = 1
        self.assertEqual(analyze(rows)["status"], "suspected-growth")

    def test_missing_not_zero(self):
        rows = samples()
        rows[2]["egl_kb"] = None
        report = analyze(rows)
        self.assertEqual(report["status"], "inconclusive")
        self.assertEqual(report["metrics"]["egl_kb"]["missing_cycles"], [30])

    def test_invalid_runs(self):
        for rows in [samples()[:-1], samples()[::-1], samples()+samples()[-1:]]:
            with self.assertRaises(ValueError):
                analyze(rows)
        rows = samples()
        rows[3]["pid"] = 456
        with self.assertRaises(ValueError):
            analyze(rows)

    def test_parse_meminfo(self):
        report = """** MEMINFO in pid 123 [com.androidmocks.app] **
                 Pss  Private  Private  SwapPss  Rss    Heap
               Total    Dirty    Clean    Dirty  Total   Size
        Native Heap      800      700       10        0   1200   2000
           Gfx dev      400      400        0        0    400
        EGL mtrack     1000     1000        0        0   1000
         GL mtrack     2000     2000        0        0   2000
             TOTAL     8000     7000      100        0   9000
        App Summary
          Graphics: 3400
        """
        result = parse_meminfo(report, 123)
        self.assertEqual(result["native_pss_kb"], 800)
        self.assertEqual(result["graphics_summary_kb"], 3400)
        self.assertEqual(result["total_pss_kb"], 8000)
        with self.assertRaises(ValueError):
            parse_meminfo(report, 124)
        self.assertIsNone(parse_meminfo(report.replace("EGL mtrack     1000", "Other mmap     1000"), 123)["egl_kb"])
        with self.assertRaises(ValueError):
            parse_meminfo(report.replace("TOTAL     8000", "Other     8000"), 123)

    def test_graphics_summary_pss_rss_columns(self):
        base = """** MEMINFO in pid 123 [com.androidmocks.app] **
                 Pss  Private  Private  SwapPss  Rss  Heap
        Native Heap  800 700 10 0 1200 2000
        TOTAL 8000 7000 100 0 9000
        App Summary
        """
        for row, expected in [("Graphics: 3400", 3400),
                              ("Graphics: 3400 98765", 3400),
                              ("Graphics: 0 98765", 0),
                              ("Graphics: 3400 98765 123", None),
                              ("TOTAL PSS: 8000 TOTAL RSS: 9000\nGraphics: 42", None)]:
            with self.subTest(row=row):
                self.assertEqual(parse_meminfo(base + row, 123)["graphics_summary_kb"], expected)
        with self.assertRaises(ValueError):
            parse_meminfo(base + "Graphics: 3 4\nGraphics: 4 5", 123)
