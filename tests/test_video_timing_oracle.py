from dataclasses import replace
import unittest

from scripts.video_timing_oracle import Frame, Rate, expected_frames, verify_frames


class VideoTimingTests(unittest.TestCase):
    def test_integer_rate(self):
        r = Rate(30)
        self.assertEqual(r.count(10_000_000), 300)
        self.assertEqual(r.pts(299), 9_966_666)
        self.assertEqual(r.pts(300), 10_000_000)

    def test_ntsc_no_accumulated_rounding(self):
        r = Rate(30000, 1001)
        self.assertEqual(r.count(10_000_000), 300)
        self.assertEqual(r.pts(30_000), 1_001_000_000)
        self.assertEqual({r.pts(n+1)-r.pts(n) for n in range(100)}, {33366, 33367})

    def test_exclusive_duration_boundary(self):
        r = Rate(30)
        self.assertEqual(r.count(0), 0)
        self.assertEqual(r.count(33333), 1)
        self.assertEqual(r.count(33334), 2)
        for duration in (1, 33333, 33334, 100000, 100001):
            n = r.count(duration)
            self.assertLess(r.pts(n-1), duration)
            self.assertGreaterEqual(r.pts(n), duration)

    def test_vfr_trim_and_hold(self):
        frames = list(expected_frames(Rate(25), [0, 19000, 78000, 200000], 30000, 150000))
        self.assertEqual(frames, [Frame(0, 0, 19000), Frame(1, 40000, 19000),
                                  Frame(2, 80000, 78000)])

    def test_exact_sample_boundary(self):
        frames = list(expected_frames(Rate(25), [0, 40000, 80000, 120000], 0, 120000))
        self.assertEqual([f.source_pts_us for f in frames], [0, 40000, 80000])

    def test_invalid_inputs(self):
        for args in [(0, 1), (30, 0), (1_000_001, 1), (True, 1)]:
            with self.subTest(args=args), self.assertRaises(ValueError):
                Rate(*args)
        for samples in ([], [0, 0], [50000, 0], [-1, 0], [100]):
            with self.subTest(samples=samples), self.assertRaises(ValueError):
                list(expected_frames(Rate(30), samples, 0, 100000))
        with self.assertRaises(ValueError):
            list(expected_frames(Rate(30), [0], 10, 10))

    def test_rejects_drops_duplicates_wrong_source_and_drift(self):
        frames = list(expected_frames(Rate(30), [0, 50000], 0, 100000))
        self.assertEqual(verify_frames(frames, frames), 3)
        bad_cases = [frames[:-1], [frames[0], frames[0], frames[2]],
                     [frames[0], replace(frames[1], source_pts_us=50000), frames[2]],
                     [frames[0], replace(frames[1], pts_us=34000), frames[2]],
                     [frames[0], frames[2], frames[1]]]
        for bad in bad_cases:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                verify_frames(frames, bad)

    def test_explicit_container_offset(self):
        frames = list(expected_frames(Rate(30), [0], 0, 100000))
        observed = [replace(f, pts_us=f.pts_us+10_000) for f in frames]
        with self.assertRaises(ValueError):
            verify_frames(frames, observed)
        self.assertEqual(verify_frames(frames, observed, offset_us=10_000), 3)

    def test_bounded_tolerance(self):
        frames = list(expected_frames(Rate(30), [0], 0, 100000))
        observed = [frames[0], replace(frames[1], pts_us=frames[1].pts_us+1), frames[2]]
        self.assertEqual(verify_frames(frames, observed, tolerance_us=1), 3)
        with self.assertRaises(ValueError):
            verify_frames(frames, observed, tolerance_us=1001)
        with self.assertRaises(ValueError):
            verify_frames(frames, [frames[0], replace(frames[1], pts_us=0), frames[2]], tolerance_us=1000)

    def test_bounded_fixture_size(self):
        with self.assertRaises(ValueError):
            list(expected_frames(Rate(1_000_000), [0], 0, 1_000_001))
