import unittest
from scripts import recording_pattern_fixture as p

class RecordingPatternTests(unittest.TestCase):
    def test_original_pattern_crc_and_edges(self):
        for i in range(4):
            im=p.frame(i)
            self.assertEqual(i,p.decode_barcode(im))
            self.assertEqual((255,255,255),im.getpixel((0,100)))
            self.assertEqual((255,255,255),im.getpixel((p.W-1,100)))
            self.assertEqual(p.COLORS[i],im.getpixel((p.W//4,p.H//4)))
    def test_barcode_bit_flip_rejected(self):
        im=p.frame(0)
        from PIL import ImageDraw
        n=40
        x=p.X+n*p.CELL
        value=im.getpixel((x+p.CELL//2,p.Y+p.CELL))[0]
        ImageDraw.Draw(im).rectangle((x,p.Y,x+p.CELL-1,p.Y+p.CELL*3-1),fill=(255-value,)*3)
        with self.assertRaisesRegex(ValueError,"CRC"):
            p.decode_barcode(im)
