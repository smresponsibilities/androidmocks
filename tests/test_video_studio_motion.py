import json
import unittest
from fractions import Fraction
from pathlib import Path
from unittest.mock import patch

from scripts.video_studio_motion import (
    FRAME_BYTES, FRAME_COUNT, PORTRAIT, PORTRAIT_MIN_ADJACENT_MASK_DELTA, PORTRAIT_SAMPLE, SAMPLE,
    inspect, inspect_portrait_gallery_receipt, inspect_screen_and_motion, verify_ticks,
)


def frames(size=SAMPLE):
    width,height=size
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

    def test_portrait_decodes_at_its_own_shape_without_accepting_the_720p_control(self):
        decoded = b"".join(frames(PORTRAIT_SAMPLE))
        ticks = list(range(0,90_000,3_000))
        source = {"streams":[{"codec_type":"video","codec_name":"h264","width":1080,
                              "height":1920,"time_base":"1/90000"}],
                  "frames":[{"pts":pts,"pict_type":"I" if pts==0 else "P"} for pts in ticks]}
        with patch("scripts.video_studio_motion.run",side_effect=[json.dumps(source),decoded]) as decoder:
            report=inspect(Path("gallery.mp4"),PORTRAIT)
        self.assertEqual(report["sample_dimensions"],[360,640])
        self.assertEqual(report["required_adjacent_screen_mask_delta"],64)
        self.assertEqual(report["distinct_decoded_screen_masks"],30)
        self.assertEqual(report["container_pts_ticks"],ticks)
        self.assertIn("scale=360:640:flags=area",decoder.call_args_list[1].args[0])
        for width,height,rotation in ((1280,720,0),(1920,1080,0),(1080,1920,90)):
            source["streams"][0].update(width=width,height=height,side_data_list=[{"rotation":rotation}])
            with patch("scripts.video_studio_motion.run",return_value=json.dumps(source)) as decoder:
                with self.assertRaisesRegex(ValueError,"1080x1920|rotation"):
                    inspect(Path("wrong.mp4"),PORTRAIT)
                self.assertEqual(decoder.call_count,1,"reject wrong geometry before decoding")

    def test_portrait_rejects_distinct_masks_that_only_change_at_a_noise_scale(self):
        good=list(frames(PORTRAIT_SAMPLE))
        # Repeated pose with scattered chroma changes has different RGB and
        # a unique mask, but the motion acceptance must not call it a new pose.
        mutated=bytearray(good[10])
        for pixel in range(24,84):
            mutated[pixel*3:pixel*3+3]=bytes((200,0,200))
        good[11]=bytes(mutated)
        with self.assertRaisesRegex(ValueError,r"frame pair 10/11: 30/30 unique masks; adjacent delta 60 < 64"):
            inspect_screen_and_motion(b"".join(good),PORTRAIT_SAMPLE,
                                      minimum_delta=PORTRAIT_MIN_ADJACENT_MASK_DELTA)

    def test_portrait_receipt_rejects_unobserved_cancellation_or_wrong_visible_bytes(self):
        receipt = (
            "profile=full-hd-portrait\nsubmittedBeforeCancel=30\ncancelledPendingBytes=50032\n"
            "visibilityRequestsOnCancel=0\npendingRollbacks=1\nconfirmedBytes=52399\n"
            "retryGalleryMs=8750\nprivateScratchClean=true\n"
            "originalDocumentUnchanged=true\nsyntheticGalleryRowRemoved=true\n"
        )
        self.assertEqual(inspect_portrait_gallery_receipt(receipt,52_399),{
            "cancellation_rolled_back_real_pending_bytes":50_032,
            "cancelled_visibility_requests":0,"confirmed_visible_bytes":52_399,
            "retry_to_verified_visible_ms":8750,"private_scratch_clean":True,
            "original_document_unchanged":True,"synthetic_gallery_row_removed":True,
        })
        for wrong in (
            receipt.replace("full-hd-portrait","hd-landscape"),
            receipt.replace("50032","0"),
            receipt.replace("visibilityRequestsOnCancel=0","visibilityRequestsOnCancel=1"),
            receipt.replace("pendingRollbacks=1","pendingRollbacks=0"),
            receipt.replace("submittedBeforeCancel=30","submittedBeforeCancel=29"),
            receipt.replace("confirmedBytes=52399","confirmedBytes=52398"),
            receipt.replace("privateScratchClean=true","privateScratchClean=false"),
            receipt.replace("syntheticGalleryRowRemoved=true\n",""),
            receipt.replace("retryGalleryMs=8750","retryGalleryMs=120001"),
            receipt+"pendingRollbacks=1\n",
        ):
            with self.subTest(wrong=wrong),self.assertRaises(ValueError):
                inspect_portrait_gallery_receipt(wrong,52_399)
        with self.assertRaisesRegex(ValueError,"byte or timing"):
            inspect_portrait_gallery_receipt(receipt,52_398)

    def test_no_duplicate_shifted_or_missing_container_ticks(self):
        timescale=Fraction(1,90000)
        ticks=list(range(0,90000,3000))
        verify_ticks(ticks,timescale)
        for damaged in ([1]+ticks[1:],ticks[:12]+ticks[11:-1],ticks[:-1]):
            with self.assertRaisesRegex(ValueError,"exact"):
                verify_ticks(damaged,timescale)
