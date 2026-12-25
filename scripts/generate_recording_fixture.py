#!/usr/bin/env python3
"""Generate an original, small, silent VFR Android decoder fixture with five visible markers."""
import argparse
import json
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory

TIMES_US = [0, 80_000, 440_000, 720_000, 1_040_000]
COLORS = [bytes(t) for t in [(240, 10, 10), (10, 240, 10), (10, 10, 240), (240, 240, 10), (240, 10, 240)]]
WIDTH, HEIGHT = 240, 320


def verify(path):
    probe = json.loads(subprocess.check_output([
        "ffprobe", "-v", "error", "-show_frames", "-show_streams", "-of", "json", str(path)
    ]))
    assert len(probe["streams"]) == 1, "Unexpected audio or additional stream"
    video = probe["streams"][0]
    assert (video["width"], video["height"]) == (WIDTH, HEIGHT)
    assert video["codec_name"] == "h264" and video["has_b_frames"] > 0
    assert [round(float(frame["pts_time"])*1e6) for frame in probe["frames"]] == TIMES_US
    assert any(frame["pict_type"] == "B" for frame in probe["frames"])
    pixel_bytes = subprocess.check_output([
        "ffmpeg", "-v", "error", "-i", str(path), "-vf", "crop=2:2:120:160",
        "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"
    ])
    assert len(pixel_bytes) == len(COLORS)*12
    for index, color in enumerate(COLORS):
        decoded = pixel_bytes[index*12:index*12+3]
        assert all((a>180)==(b>180) for a,b in zip(decoded,color)), (index, decoded)
    print(f"PASS: {len(COLORS)} VFR B-frame markers, exact PTS {TIMES_US}, {path.stat().st_size} bytes, no audio")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("asset", type=Path)
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    path = args.asset.resolve()
    if not args.verify_only:
        with TemporaryDirectory() as temp:
            root = Path(temp)
            entries = ["ffconcat version 1.0"]
            for index,color in enumerate(COLORS):
                name = f"marker-{index}.ppm"
                (root/name).write_bytes(f"P6\n{WIDTH} {HEIGHT}\n255\n".encode() + color*(WIDTH*HEIGHT))
                entries.append(f"file {name}")
                if index+1 < len(TIMES_US):
                    entries.append(f"duration {(TIMES_US[index+1]-TIMES_US[index])/1e6:.6f}")
            (root/"input.txt").write_text("\n".join(entries)+"\n",encoding="utf-8")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-safe", "0", "-f", "concat",
                "-i", "input.txt", "-map", "0:v", "-fps_mode", "vfr", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-profile:v", "main", "-threads", "1",
                "-x264-params", "scenecut=0:b-adapt=0:keyint=16:min-keyint=16:ref=1",
                "-bf", "2", "-video_track_timescale", "1000000", "-map_metadata", "-1",
                "-movflags", "+faststart", str(path)],cwd=root,check=True)
    verify(path)


if __name__ == "__main__":
    main()
