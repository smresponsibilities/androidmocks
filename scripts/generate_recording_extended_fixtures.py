#!/usr/bin/env python3
"""Generate original silent inputs for late VFR seeks, device rotation and 60 fps preview."""
import argparse
import json
import subprocess as proc
from pathlib import Path
from tempfile import TemporaryDirectory

LATE_US = [0, 120_000, 400_000, 2_760_000, 5_200_000, 5_280_000, 5_640_000, 5_920_000, 6_240_000]
COLORS = [(238, 15, 15), (14, 238, 14), (14, 14, 238), (238, 238, 14), (238, 14, 238),
          (14, 238, 238), (238, 238, 238), (15, 15, 15), (238, 15, 15)]


def ff(*args, cwd=None):
    proc.run(["ffmpeg", "-v", "error", "-y", *args], cwd=cwd, check=True)


def generate_late(path):
    with TemporaryDirectory() as tmp:
        root = Path(tmp)
        entries = ["ffconcat version 1.0"]
        w, h = 160, 240
        for i, color in enumerate(COLORS):
            name = f"marker-{i}.ppm"
            pixels = bytes(color)*(w//2) + bytes((248, 180, 22))*(w//2)
            base = bytes((16, 118, 240))*(w//2) + bytes((48, 24, 72))*(w//2)
            (root/name).write_bytes(f"P6\n{w} {h}\n255\n".encode() + pixels*(h//2) + base*(h//2))
            entries.append(f"file {name}")
            if i+1 < len(LATE_US):
                entries.append(f"duration {(LATE_US[i+1]-LATE_US[i])/1e6:.6f}")
        (root/"input.txt").write_text("\n".join(entries)+"\n", encoding="utf-8")
        ff("-safe", "0", "-f", "concat", "-i", "input.txt", "-map", "0:v", "-fps_mode", "vfr",
           "-c:v", "libx264", "-pix_fmt", "yuv420p", "-profile:v", "main", "-threads", "1",
           "-x264-params", "scenecut=0:b-adapt=0:keyint=4:min-keyint=4:ref=1", "-bf", "2",
           "-video_track_timescale", "1000000", "-map_metadata", "-1", "-movflags", "+faststart",
           "plain.mp4", cwd=root)
        ff("-display_rotation", "90", "-i", "plain.mp4", "-c", "copy", "-map", "0:v",
           "-map_metadata", "-1", "-movflags", "+faststart", str(path), cwd=root)


def generate_sixty(path):
    ff("-f", "lavfi", "-i", "testsrc2=size=144x256:rate=60:duration=4", "-map", "0:v:0", "-an",
       "-c:v", "libx264", "-pix_fmt", "yuv420p", "-profile:v", "main", "-threads", "1", "-g", "30",
       "-bf", "2", "-video_track_timescale", "1000000", "-map_metadata", "-1", "-movflags", "+faststart", str(path))


def probe(path):
    result = json.loads(proc.check_output([
        "ffprobe", "-v", "error", "-show_frames", "-show_streams", "-of", "json", str(path)
    ]))
    assert len(result["streams"]) == 1
    stream = result["streams"][0]
    assert stream["codec_name"] == "h264" and stream["has_b_frames"] > 0
    return stream, result["frames"]


def verify_late(path):
    stream, frames = probe(path)
    assert (stream["width"], stream["height"]) == (160, 240)
    assert [x["rotation"] for x in stream["side_data_list"]] == [90]
    assert [int(x["pts"]) for x in frames] == LATE_US
    assert [int(x["pts"]) for x in frames if x["key_frame"]] == [0, 5_200_000, 6_240_000]
    assert sum(x["pict_type"] == "B" for x in frames) >= 2
    # FFmpeg honors the display matrix. The changing quadrant moved to bottom left.
    pixels = proc.check_output([
        "ffmpeg", "-v", "error", "-i", str(path), "-vf", "crop=2:2:40:120",
        "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"
    ])
    assert len(pixels) == len(COLORS)*12
    for i, color in enumerate(COLORS):
        assert all((a > 180) == (b > 180) for a, b in zip(pixels[12*i:12*i+3], color))
    print(f"PASS: {len(frames)} exact rotated VFR markers; late sync 5200000µs; no audio")


def verify_sixty(path):
    stream, frames = probe(path)
    assert (stream["width"], stream["height"], stream["duration"], stream["avg_frame_rate"]) == (
        144, 256, "4.000000", "60/1"
    )
    assert [int(x["pts"]) for x in frames] == [(i*1_000_000+30)//60 for i in range(240)]
    print(f"PASS: {len(frames)} exact 60fps timestamps over 4 seconds, with B-frames and no audio")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    late = (args.directory/"recording-late-rotated.mp4").resolve()
    sixty = (args.directory/"recording-sixty-fps.mp4").resolve()
    if not args.verify_only:
        generate_late(late)
        generate_sixty(sixty)
    verify_late(late)
    verify_sixty(sixty)


if __name__ == "__main__":
    main()
