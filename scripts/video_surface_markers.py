"""Independent decoder for the Android Filament screen-marker diagnostic.

The known front-facing camera and fixture geometry determine sample positions.
No pixel-location search, flipping, frame sorting or inferred timestamp offset.
"""
import argparse
from fractions import Fraction
import json
import math
from pathlib import Path
import struct
import subprocess
import zlib

from scripts.video_timing_oracle import Rate

WIDTH = HEIGHT = 320
COLS, ROWS = 8, 18
FRAME_BYTES = WIDTH * HEIGHT
# Exact fixture geometry: generate_render_fixture.py. CameraRig distance .25 m,
# vertical FOV 45 degrees, no pan/roll. Pixel centers in top-down decoded images.
SCREEN_W, SCREEN_H, SCREEN_Z = .064, .138, .00435
SCALE = HEIGHT / (2 * (.25 - SCREEN_Z) * math.tan(math.radians(22.5)))
LEFT, TOP = (WIDTH - SCREEN_W * SCALE) / 2, (HEIGHT - SCREEN_H * SCALE) / 2
STEP_X, STEP_Y = SCREEN_W * SCALE / COLS, SCREEN_H * SCALE / ROWS


def cell_center(col, row):
    return (int(LEFT + (col + .5) * STEP_X), int(TOP + (row + .5) * STEP_Y))


def decode_marker(image):
    if len(image) != FRAME_BYTES:
        raise ValueError("incorrect decoded frame size")
    def mean(col, row):
        x, y = cell_center(col, row)
        return sum(image[(y+dy)*WIDTH+x+dx] for dy in range(-2,3)
                   for dx in range(-2,3)) / 25
    anchors = [(mean(c,r), (c%2 if r==0 else 1-c%2))
               for r in (0,ROWS-1) for c in range(COLS)]
    black = max(v for v,b in anchors if b==0)
    white = min(v for v,b in anchors if b==1)
    if white-black < 50:
        raise ValueError("marker calibration contrast or orientation failed")
    lo, hi = black+(white-black)*.30, black+(white-black)*.70
    bits = []
    for row in range(1,ROWS-1):
        for col in range(COLS):
            v = mean(col,row)
            if lo < v < hi:
                raise ValueError("ambiguous marker cell")
            bits.append(int(v>=hi))
    data = bytes(sum(bits[i+j] << (7-j) for j in range(8))
                 for i in range(0,len(bits),8))
    index, pts, crc = struct.unpack(">IQI",data)
    if zlib.crc32(data[:12]) & 0xffffffff != crc:
        raise ValueError("marker CRC mismatch")
    return index, pts


def verify(images, pts_values, rate=Rate(30), duration_us=1_000_000):
    count = rate.count(duration_us)
    if len(images)!=count or len(pts_values)!=count:
        raise ValueError("decoded frame count mismatch")
    for i,(image,pts) in enumerate(zip(images,pts_values)):
        want = rate.pts(i)
        if pts != want:
            raise ValueError(f"frame {i}: container PTS {pts} != {want}")
        marker = decode_marker(image)
        if marker != (i,want):
            raise ValueError(f"frame {i}: decoded marker {marker} != {(i,want)}")
    return count


def run(args):
    return subprocess.run(args,check=True,stdout=subprocess.PIPE,timeout=90).stdout


def inspect(path):
    report = json.loads(run(["ffprobe","-v","error","-select_streams","v:0",
        "-show_streams","-show_frames","-show_entries",
        "stream=codec_name,width,height,time_base:frame=pts,pict_type",
        "-of","json",str(path)]))
    stream,frames=report["streams"][0],report["frames"]
    if (stream["codec_name"],stream["width"],stream["height"]) != ("h264",WIDTH,HEIGHT):
        raise ValueError("unexpected codec or dimensions")
    if len(frames)!=30 or any(f.get("pict_type")=="B" for f in frames):
        raise ValueError("unexpected frame count or B frames")
    timebase=Fraction(stream["time_base"])
    pts=[int(Fraction(int(f["pts"]))*timebase*1_000_000) for f in frames]
    raw=run(["ffmpeg","-v","error","-nostdin","-i",str(path),"-map","0:v:0",
        "-fps_mode","passthrough","-f","rawvideo","-pix_fmt","gray","-"])
    if len(raw)!=len(frames)*FRAME_BYTES:
        raise ValueError("decoded byte count mismatch")
    images=[raw[i:i+FRAME_BYTES] for i in range(0,len(raw),FRAME_BYTES)]
    count=verify(images,pts)
    return {"frames":count,"codec":"h264","time_base":str(timebase),
            "pts_us":pts,"decoded_marker_crc":"passed","timestamp_tolerance_us":0}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video",type=Path)
    args=parser.parse_args()
    print(json.dumps(inspect(args.video),indent=2))


if __name__=="__main__":
    main()
