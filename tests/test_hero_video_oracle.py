import copy
import unittest
from scripts.hero_video_oracle import COUNT, FRAME_BYTES, verify


class HeroVideoOracleTests(unittest.TestCase):
    def setUp(self):
        self.meta = {"streams": [{"codec_type": "video", "codec_name": "h264",
                     "width": 1080, "height": 1920, "time_base": "1/1000000"}],
                     "frames": [{"pts": i*1000000//30, "key_frame": int(i==0),
                                 "pict_type": "I" if i==0 else "P"} for i in range(COUNT)]}
        self.raw = b"".join(bytes([20,110+i,40,220,220,220])*(FRAME_BYTES//6)
                           for i in range(COUNT))

    def test_valid_motion(self):
        result = verify(self.meta, self.raw)
        self.assertEqual(result["frames"],90)
        self.assertEqual(len(result["adjacent_frame_deltas"]),89)

    def test_wrong_timestamp(self):
        self.meta["frames"][20]["pts"] += 1
        with self.assertRaisesRegex(ValueError,"presentation"):
            verify(self.meta,self.raw)

    def test_missing_or_blank_frame(self):
        with self.assertRaisesRegex(ValueError,"count"):
            verify(self.meta,self.raw[:-FRAME_BYTES])
        blank = self.raw[:FRAME_BYTES*12] + bytes(FRAME_BYTES) + self.raw[FRAME_BYTES*13:]
        with self.assertRaisesRegex(ValueError,"frame 12"):
            verify(self.meta,blank)

    def test_static_and_missing_screen(self):
        with self.assertRaisesRegex(ValueError,"motion"):
            verify(self.meta,self.raw[:FRAME_BYTES]*COUNT)
        gray = bytes([20,20,20,230,230,230])*(FRAME_BYTES//6)*COUNT
        with self.assertRaisesRegex(ValueError,"green"):
            verify(self.meta,gray)

    def test_track_and_rotation(self):
        bad=copy.deepcopy(self.meta)
        bad["streams"].append({"codec_type":"audio"})
        with self.assertRaisesRegex(ValueError,"silent"):
            verify(bad,self.raw)
        bad=copy.deepcopy(self.meta)
        bad["streams"][0]["side_data_list"]=[{"rotation":90}]
        with self.assertRaisesRegex(ValueError,"rotation"):
            verify(bad,self.raw)
