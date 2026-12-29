"""Software H.264 oracle experiment; never an Android codec or GPU certification."""
import argparse
import json
from pathlib import Path
import struct
import subprocess
import zlib
from fractions import Fraction

from scripts.video_timing_oracle import Frame, Rate, expected_frames, verify_frames

CELL = 8
COLS, ROWS = 16, 8
WIDTH, HEIGHT = COLS * CELL, ROWS * CELL
SIZE = WIDTH * HEIGHT


def marker(frame):
    payload = struct.pack(">IQ", frame.frame_id, frame.source_pts_us)
    return payload + struct.pack(">I", zlib.crc32(payload) & 0xffffffff)


def pixels(frame):
    bits = [(byte >> shift) & 1 for byte in marker(frame) for shift in range(7, -1, -1)]
    result = bytearray()
    for y in range(ROWS):
        row = b"".join(bytes([235 if bit else 16]) * CELL for bit in bits[y*COLS:(y+1)*COLS])
        result.extend(row * CELL)
    return bytes(result)


def read_marker(image, pts_us):
    if len(image) != SIZE:
        raise ValueError("unexpected decoded image size")
    bits = []
    for y in range(ROWS):
        for x in range(COLS):
            values = [image[(y*CELL+dy)*WIDTH+x*CELL+dx]
                      for dy in range(2, 6) for dx in range(2, 6)]
            mean = sum(values) / len(values)
            if 80 < mean < 175:
                raise ValueError("ambiguous decoded marker cell")
            bits.append(int(mean >= 175))
    data = bytes(sum(bits[i+j] << (7-j) for j in range(8)) for i in range(0, len(bits), 8))
    payload, crc = data[:12], struct.unpack(">I", data[12:])[0]
    if zlib.crc32(payload) & 0xffffffff != crc:
        raise ValueError("decoded marker CRC mismatch")
    frame_id, source_pts = struct.unpack(">IQ", payload)
    return Frame(frame_id, pts_us, source_pts)


def run(args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, timeout=90).stdout


def roundtrip(directory, rate, bframes):
    directory.mkdir(parents=True, exist_ok=False)
    # Irregular source identities are baked into pixels; this does not decode a VFR source.
    expected = list(expected_frames(rate, [0, 19_000, 78_000, 200_000, 713_000, 1_600_000], 0, 2_000_000))
    raw = directory / "frames.gray"
    raw.write_bytes(b"".join(pixels(f) for f in expected))
    video = directory / "roundtrip.mp4"
    run(["ffmpeg", "-v", "error", "-nostdin", "-n", "-f", "rawvideo",
         "-pixel_format", "gray", "-video_size", f"{WIDTH}x{HEIGHT}",
         "-framerate", f"{rate.numerator}/{rate.denominator}", "-i", str(raw),
         "-an", "-c:v", "libx264", "-crf", "23", "-pix_fmt", "yuv420p",
         "-bf", str(bframes), "-video_track_timescale", str(rate.numerator),
         str(video)])
    report = json.loads(run(["ffprobe", "-v", "error", "-select_streams", "v:0",
                             "-show_frames", "-show_streams",
                             "-show_entries", "frame=pts,pict_type:stream=time_base,width,height",
                             "-of", "json", str(video)]))
    stream, frames = report["streams"][0], report["frames"]
    if (stream["width"], stream["height"]) != (WIDTH, HEIGHT):
        raise ValueError("unexpected decoded dimensions")
    timebase = Fraction(stream["time_base"])
    decoded = run(["ffmpeg", "-v", "error", "-nostdin", "-i", str(video),
                   "-map", "0:v:0", "-fps_mode", "passthrough", "-f", "rawvideo",
                   "-pix_fmt", "gray", "-"])
    if len(decoded) != len(frames)*SIZE:
        raise ValueError("decoded image and timestamp counts disagree")
    observed = [read_marker(decoded[i*SIZE:(i+1)*SIZE],
                            int(Fraction(int(f["pts"])) * timebase * 1_000_000))
                for i, f in enumerate(frames)]
    count = verify_frames(expected, observed)
    if bframes and not any(f["pict_type"] == "B" for f in frames):
        raise ValueError("B-frame exercise did not produce B frames")
    print(f"PASS {rate.numerator}/{rate.denominator}, bf={bframes}: {count} decoded markers and exact PTS")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    for rate, bframes in [(Rate(30), 0), (Rate(30000, 1001), 2)]:
        roundtrip(args.output / f"fps-{rate.numerator}-{rate.denominator}", rate, bframes)


if __name__ == "__main__":
    main()
