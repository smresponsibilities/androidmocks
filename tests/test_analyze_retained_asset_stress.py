import unittest
from scripts.analyze_retained_asset_stress import verify

class AssetStressTest(unittest.TestCase):
    def rows(self):
        return [dict(cycle=i,phase="before" if i==-1 else "baseline" if i==0 else "tail" if i==51 else "cycle",
                     pid=7,elapsed_ms=(i+1)*100,fd=60,pipe=1,entities=0,
                     native_heap_bytes=100,pss_kib=100,loaded_entities=8 if 1<=i<=50 else 0)
                for i in range(-1,52)]
    def test_flat(self):
        self.assertEqual([],verify(self.rows(),"7,50")["flagged"])
    def test_retained_or_missing_asset(self):
        for field,value in [("entities",1),("loaded_entities",0)]:
            rows=self.rows()
            rows[15][field]=value
            with self.assertRaises(ValueError):
                verify(rows,"7,50")
    def test_missing_row(self):
        with self.assertRaises(ValueError):
            verify(self.rows()[:-1],"7,50")
