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

from scripts.video_timing_oracle import MICROS, Rate

WIDTH = HEIGHT = 320
COLS, ROWS = 8, 18
FRAME_BYTES = WIDTH * HEIGHT
# Exact fixture geometry: generate_render_fixture.py. CameraRig distance .25 m,
# vertical FOV 45 degrees, no pan/roll. Pixel centers in top-down decoded images.
SCREEN_W, SCREEN_H, SCREEN_Z = .064, .138, .00435
SUPPORTED_SIZES = {(320, 320), (1280, 720)}


def cell_center(col, row, width=WIDTH, height=HEIGHT):
    scale = height / (2 * (.25 - SCREEN_Z) * math.tan(math.radians(22.5)))
    left, top = (width - SCREEN_W * scale) / 2, (height - SCREEN_H * scale) / 2
    step_x, step_y = SCREEN_W * scale / COLS, SCREEN_H * scale / ROWS
    return (int(left + (col + .5) * step_x), int(top + (row + .5) * step_y))


def decode_marker(image, width=WIDTH, height=HEIGHT):
    if (width, height) not in SUPPORTED_SIZES or len(image) != width * height:
        raise ValueError("incorrect decoded frame size")
    def mean(col, row):
        x, y = cell_center(col, row, width, height)
        return sum(image[(y+dy)*width+x+dx] for dy in range(-2,3)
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


def quantize_tick(pts_us, timebase):
    if timebase.numerator != 1:
        raise ValueError("MP4 timebase must be a reciprocal timescale")
    # MPEG4Writer rounds to the nearest track tick; reversing that operation
    # with integer microseconds can falsely accept a wrong container timestamp.
    return (pts_us * timebase.denominator + MICROS // 2) // MICROS


def verify(images, pts_values, rate=Rate(30), duration_us=1_000_000, *,
           timebase=Fraction(1, MICROS), width=WIDTH, height=HEIGHT):
    count = rate.count(duration_us)
    if len(images)!=count or len(pts_values)!=count:
        raise ValueError("decoded frame count mismatch")
    for i,(image,pts) in enumerate(zip(images,pts_values)):
        want = rate.pts(i)
        tick = quantize_tick(want, timebase)
        if type(pts) is not int or pts != tick:
            raise ValueError(f"frame {i}: container PTS {pts} != {tick} ticks at {timebase}")
        marker = decode_marker(image,width,height)
        if marker != (i,want):
            raise ValueError(f"frame {i}: decoded marker {marker} != {(i,want)}")
    return count


def run(args):
    return subprocess.run(args,check=True,stdout=subprocess.PIPE,timeout=90).stdout


def inspect(path, width=WIDTH, height=HEIGHT):
    if (width, height) not in SUPPORTED_SIZES:
        raise ValueError("unrecognized diagnostic dimensions")
    report = json.loads(run(["ffprobe","-v","error","-show_streams","-show_frames","-show_entries",
        "stream=codec_name,codec_type,width,height,time_base:stream_side_data=rotation:frame=pts,pict_type",
        "-of","json",str(path)]))
    streams,frames=report["streams"],report["frames"]
    if len(streams)!=1 or streams[0]["codec_type"]!="video":
        raise ValueError("expected one silent video track")
    stream=streams[0]
    if (stream["codec_name"],stream["width"],stream["height"]) != ("h264",width,height):
        raise ValueError("unexpected codec or dimensions")
    if any(info.get("rotation",0) != 0 for info in stream.get("side_data_list",[])):
        raise ValueError("unexpected video rotation")
    if len(frames)!=30 or any(f.get("pict_type") not in {"I","P"} for f in frames):
        raise ValueError("unexpected frame count or picture type")
    timebase=Fraction(stream["time_base"])
    pts=[int(f["pts"]) for f in frames]
    raw=run(["ffmpeg","-v","error","-nostdin","-noautorotate","-i",str(path),"-map","0:v:0",
        "-fps_mode","passthrough","-f","rawvideo","-pix_fmt","gray","-"])
    frame_bytes=width*height
    if len(raw)!=len(frames)*frame_bytes:
        raise ValueError("decoded byte count mismatch")
    images=[raw[i:i+frame_bytes] for i in range(0,len(raw),frame_bytes)]
    rate = Rate(30)
    count=verify(images,pts,rate,timebase=timebase,width=width,height=height)
    marker_pts=[rate.pts(i) for i in range(count)]
    delta=max(abs(tick*timebase*MICROS-intended) for tick,intended in zip(pts,marker_pts))
    return {"frames":count,"codec":"h264","width":width,"height":height,"time_base":str(timebase),
            "container_pts_ticks":pts,"marker_pts_us":marker_pts,"decoded_marker_crc":"passed",
            "container_max_quantization_error_us":str(delta),"timestamp_tolerance_ticks":0}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video",type=Path)
    parser.add_argument("--width",type=int,default=WIDTH)
    parser.add_argument("--height",type=int,default=HEIGHT)
    args=parser.parse_args()
    print(json.dumps(inspect(args.video,args.width,args.height),indent=2))


if __name__=="__main__":
    main()
