import unittest
from fractions import Fraction

from scripts.video_studio_motion import FRAME_BYTES, FRAME_COUNT, SAMPLE, inspect_screen_and_motion, verify_ticks


def frames():
    width,height=SAMPLE
    for n in range(FRAME_COUNT):
        result=bytearray((24,24,24))*(width*height)
        for y in range(9,81):
            start=(y*width+30+n)*3
            end=start+40*3
            result[start:end]=bytes((200,0,200))*20+bytes((0,200,200))*20
        yield bytes(result)


class StudioMotionProofTests(unittest.TestCase):
    def test_all_frames_need_both_screen_colors_and_visible_continuous_motion(self):
        good=list(frames())
        self.assertEqual(inspect_screen_and_motion(b"".join(good))["distinct_decoded_screen_masks"],FRAME_COUNT)
        static=list(good)
        static[11]=static[10]
        with self.assertRaisesRegex(ValueError,"repeated"):
            inspect_screen_and_motion(b"".join(static))
        # A codec is allowed to alter the decoded RGB of a duplicated input;
        # nearest-bin mask geometry must still see the repeated frame.
        static[11]=bytes(value+1 for value in static[10])
        with self.assertRaisesRegex(ValueError,"frame pair 10/11"):
            inspect_screen_and_motion(b"".join(static))
        static[11]=static[9]
        with self.assertRaisesRegex(ValueError,"non-adjacent repeated"):
            inspect_screen_and_motion(b"".join(static))
        missing=list(good)
        missing[11]=bytes(FRAME_BYTES)
        with self.assertRaisesRegex(ValueError,"frame 11 missing authored screen"):
            inspect_screen_and_motion(b"".join(missing))
        with self.assertRaisesRegex(ValueError,"size/count"):
            inspect_screen_and_motion(b"".join(good[:-1]))

    def test_no_duplicate_shifted_or_missing_container_ticks(self):
        timescale=Fraction(1,90000)
        ticks=list(range(0,90000,3000))
        verify_ticks(ticks,timescale)
        for damaged in ([1]+ticks[1:],ticks[:12]+ticks[11:-1],ticks[:-1]):
            with self.assertRaisesRegex(ValueError,"exact"):
                verify_ticks(damaged,timescale)
