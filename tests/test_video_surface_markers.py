import struct
import unittest
import zlib
from scripts.video_surface_markers import (WIDTH, HEIGHT, COLS, ROWS, FRAME_BYTES,
    cell_center, decode_marker, verify)
from scripts.video_timing_oracle import Rate


def fixture(index, pts):
    # Independent synthetic cell-center oracle; not Android render evidence.
    payload=struct.pack(">IQ",index,pts)
    data=payload+struct.pack(">I",zlib.crc32(payload)&0xffffffff)
    image=bytearray([100])*FRAME_BYTES
    for row in range(ROWS):
        for col in range(COLS):
            bit=(col%2 if row==0 else 1-col%2 if row==ROWS-1 else
                 (data[row-1]>>(7-col))&1)
            x,y=cell_center(col,row)
            for dy in range(-2,3):
                for dx in range(-2,3):
                    image[(y+dy)*WIDTH+x+dx]=225 if bit else 20
    return image


class SurfaceMarkerTests(unittest.TestCase):
    def test_roundtrip(self):
        self.assertEqual(decode_marker(fixture(123,987654)),(123,987654))

    def test_crc_and_ambiguous_cells(self):
        image=fixture(1,33333)
        x,y=cell_center(0,1)
        for dy in range(-2,3):
            for dx in range(-2,3):
                image[(y+dy)*WIDTH+x+dx]=225
        with self.assertRaisesRegex(ValueError,"CRC"):
            decode_marker(image)
        for dy in range(-2,3):
            for dx in range(-2,3):
                image[(y+dy)*WIDTH+x+dx]=120
        with self.assertRaisesRegex(ValueError,"ambiguous"):
            decode_marker(image)

    def test_wrong_orientation(self):
        image=fixture(1,33333)
        upside=b"".join(image[y*WIDTH:(y+1)*WIDTH] for y in range(HEIGHT-1,-1,-1))
        with self.assertRaisesRegex(ValueError,"orientation"):
            decode_marker(upside)

    def test_repeat_wrong_pts_and_missing_frames(self):
        rate=Rate(30)
        pts=[rate.pts(i) for i in range(3)]
        images=[fixture(i,t) for i,t in enumerate(pts)]
        self.assertEqual(verify(images,pts,rate,100000),3)
        with self.assertRaisesRegex(ValueError,"decoded marker"):
            verify([images[0],images[0],images[2]],pts,rate,100000)
        with self.assertRaisesRegex(ValueError,"container PTS"):
            verify(images,[0,33334,66666],rate,100000)
        with self.assertRaisesRegex(ValueError,"count"):
            verify(images[:2],pts,rate,100000)
