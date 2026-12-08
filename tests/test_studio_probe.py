import math
import struct
import unittest
from scripts.generate_studio_probe import SIZE,LEVELS,HEADER,direction,make_probe,solid_angle,sh_radiance,radiance,SOFTBOXES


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
        self.assertEqual(124,HEADER.size)
        self.assertEqual(len(a),HEADER.size+sum((SIZE>>l)**2*6*8 for l in range(LEVELS)))
        magic,version,size,levels,*sh=HEADER.unpack_from(a)
        self.assertEqual((b"AMIB",1,SIZE,LEVELS),(magic,version,size,levels))
        self.assertTrue(all(math.isfinite(v) for v in sh))
        self.assertGreater(max(abs(v) for v in sh[3:]),.01)
        pixels=list(struct.iter_unpack("<4e",a[HEADER.size:]))
        self.assertTrue(all(math.isfinite(v) and v>=0 for p in pixels for v in p))
        self.assertTrue(all(p[3]==1 for p in pixels))
        self.assertGreater(max(max(p[:3]) for p in pixels),1)
        self.assertLess(max(max(p[:3]) for p in pixels[-6:]),max(max(p[:3]) for p in pixels[:6*SIZE*SIZE]))

    def test_exact_solid_angle_and_constant_sh(self):
        self.assertAlmostEqual(6*sum(solid_angle(x,y,16) for y in range(16) for x in range(16)),4*math.pi,places=10)
        sh=sh_radiance(16,lambda n:(1.,.5,.25))
        for a,b in zip(sh[:3],(math.sqrt(4*math.pi),.5*math.sqrt(4*math.pi),.25*math.sqrt(4*math.pi))):
            self.assertAlmostEqual(a,b,places=9)
        self.assertTrue(all(abs(v)<1e-10 for v in sh[3:]))

    def test_rim_strip_has_bounded_hdr_peak_and_secondary_catchlight(self):
        right=SOFTBOXES[1]
        left=SOFTBOXES[2]
        self.assertLessEqual(right[3],.10)
        self.assertGreater(min(radiance(right[0])),12)
        self.assertLess(max(radiance(right[0])),16)
        self.assertGreater(min(radiance(left[0])),2)
        self.assertLess(max(radiance(left[0])),5)

    def test_rear_fill_is_broad_and_bounded(self):
        fills=[box for box in SOFTBOXES if box[0][2]<-.9 and box[3]>.4 and box[4]>.4]
        self.assertEqual(len(fills),1)
        rear=fills[0]
        self.assertLess(rear[0][2],-.9)
        self.assertGreater(rear[3],.4)
        self.assertGreater(rear[4],.4)
        self.assertTrue(all(2.5<v<4.5 for v in radiance(rear[0])))

    def test_offset_rear_rim_is_narrow_and_bounded(self):
        rims=[box for box in SOFTBOXES if box[0][2]<-.6 and box[3]<=.1 and box[4]>=.4]
        self.assertEqual(len(rims),1)
        rim=rims[0]
        self.assertGreater(min(radiance(rim[0])),3)
        self.assertLess(max(radiance(rim[0])),10)
