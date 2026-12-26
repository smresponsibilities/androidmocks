from fractions import Fraction
import struct
import unittest
import zlib
from scripts.video_surface_markers import (WIDTH, HEIGHT, COLS, ROWS, FRAME_BYTES,
    cell_center, decode_marker, verify)
from scripts.video_timing_oracle import Rate


def fixture(index, pts, width=WIDTH, height=HEIGHT):
    # Independent synthetic cell-center oracle; not Android render evidence.
    payload=struct.pack(">IQ",index,pts)
    data=payload+struct.pack(">I",zlib.crc32(payload)&0xffffffff)
    image=bytearray([100])*(width*height)
    for row in range(ROWS):
        for col in range(COLS):
            bit=(col%2 if row==0 else 1-col%2 if row==ROWS-1 else
                 (data[row-1]>>(7-col))&1)
            x,y=cell_center(col,row,width,height)
            for dy in range(-2,3):
                for dx in range(-2,3):
                    image[(y+dy)*width+x+dx]=225 if bit else 20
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

    def test_quantized_native_ticks_and_sub_microsecond_mutation(self):
        rate=Rate(30)
        images=[fixture(i,rate.pts(i)) for i in range(3)]
        # Dec 26 API36 muxer used a 90kHz clock; its canonical ticks do not
        # all convert back to the original integer timestamps exactly.
        self.assertEqual(verify(images,[0,3000,6000],rate,100000,
                                timebase=Fraction(1,90000)),3)
        with self.assertRaisesRegex(ValueError,"3001 != 3000 ticks"):
            verify(images,[0,3001,6000],rate,100000,timebase=Fraction(1,90000))
        fine=Fraction(1,3000000)
        ticks=[3*rate.pts(i) for i in range(3)]
        delayed=[tick+1 for tick in ticks]
        # These late frames used to pass after integer-microsecond truncation.
        self.assertEqual([int(t*fine*1000000) for t in delayed],[rate.pts(i) for i in range(3)])
        self.assertEqual(verify(images,ticks,rate,100000,timebase=fine),3)
        with self.assertRaisesRegex(ValueError,"1 != 0 ticks"):
            verify(images,delayed,rate,100000,timebase=fine)

    def test_wide_fixture_verifies_without_scaling_or_resolution_fallback(self):
        width,height=1280,720
        rate=Rate(30)
        images=[fixture(i,rate.pts(i),width,height) for i in range(3)]
        self.assertEqual(verify(images,[0,3000,6000],rate,100000,
                                timebase=Fraction(1,90000),width=width,height=height),3)
        with self.assertRaisesRegex(ValueError,"frame size"):
            verify(images,[0,3000,6000],rate,100000,timebase=Fraction(1,90000))
        with self.assertRaisesRegex(ValueError,"frame size"):
            decode_marker(images[0],720,1280)
