import unittest
from scripts.analyze_retained_surface_stress import verify

class StressTest(unittest.TestCase):
    def rows(self):
        return [dict(cycle=i, phase="before" if i==-1 else "baseline" if i==0 else "tail" if i==101 else "cycle",
                     pid=7, elapsed_ms=(i+1)*500, fd=60, pipe=1, entities=0 if i in (-1,101) else 8,
                     native_heap_bytes=100, pss_kib=100, engine_opens=int(i>=0),
                     attachments=min(i+1,101), frames=min(i+1,101)) for i in range(-1,102)]

    def test_flat(self):
        self.assertEqual([], verify(self.rows(),"7,100")["flagged"])

    def test_bad_cycle_or_entity_rejected(self):
        rows=self.rows()
        for bad in [rows[:-1], [dict(r, entities=9) if r["cycle"]==35 else r for r in rows]]:
            with self.assertRaises(ValueError):
                verify(bad,"7,100")

    def test_slow_growth_flagged(self):
        rows=self.rows()
        for r in rows[1:-1]:
            r["fd"] += r["cycle"]//5
        self.assertIn("fd",verify(rows,"7,100")["flagged"])
