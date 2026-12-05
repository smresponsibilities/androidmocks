import math
import struct
import unittest
from scripts.generate_studio_probe import SIZE,LEVELS,direction,make_probe


class StudioProbeTest(unittest.TestCase):
    def test_faces_are_unit_and_opposed(self):
        self.assertEqual((1.,0.,0.),direction(0,0,0))
        self.assertEqual((-1.,0.,0.),direction(1,0,0))
        for face in range(6):
            for u,v in ((-.9,.9),(0,0),(.9,-.9)):
                self.assertAlmostEqual(sum(x*x for x in direction(face,u,v)),1.)

    def test_probe_deterministic_bounded_hdr_and_mip_chain(self):
        a=make_probe()
        self.assertEqual(a,make_probe())
        self.assertEqual(len(a),sum((SIZE>>l)**2*6*16 for l in range(LEVELS)))
        pixels=list(struct.iter_unpack("<4f",a))
        self.assertTrue(all(math.isfinite(v) and v>=0 for p in pixels for v in p))
        self.assertTrue(all(p[3]==1 for p in pixels))
        self.assertGreater(max(max(p[:3]) for p in pixels),1)
        self.assertLess(max(max(p[:3]) for p in pixels[-6:]),max(max(p[:3]) for p in pixels[:6*SIZE*SIZE]))
