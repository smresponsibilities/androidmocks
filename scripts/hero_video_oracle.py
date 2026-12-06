"""Independent host validation of the three-second imported-screen hero clip."""
import argparse
from fractions import Fraction
import hashlib
import json
from pathlib import Path
import subprocess

COUNT = 90
EDGE = 96
FRAME_BYTES = EDGE * EDGE * 3


def sha(path):
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def verify(metadata, raw):
    streams, frames = metadata["streams"], metadata["frames"]
    if len(streams) != 1:
        raise ValueError("expected one silent video track")
    stream = streams[0]
    if (stream["codec_type"], stream["codec_name"], stream["width"], stream["height"]) != (
            "video", "h264", 1080, 1920):
        raise ValueError("unexpected hero output format")
    if any(int(side.get("rotation", 0)) != 0 for side in stream.get("side_data_list", [])):
        raise ValueError("unexpected display rotation")
    if len(frames) != COUNT or len(raw) != COUNT * FRAME_BYTES:
        raise ValueError("incorrect decoded count")
    if frames[0].get("key_frame") != 1 or any(f.get("pict_type") == "B" for f in frames):
        raise ValueError("initial keyframe or B-frame violation")
    tb = Fraction(stream["time_base"])
    pts = [int(int(f["pts"]) * tb * 1000000) for f in frames]
    if pts != [i * 1000000 // 30 for i in range(COUNT)]:
        raise ValueError("incorrect frame presentation order")
    images = [raw[i:i+FRAME_BYTES] for i in range(0, len(raw), FRAME_BYTES)]
    green_counts, luma_ranges = [], []
    for index, image in enumerate(images):
        rgb = list(zip(image[0::3], image[1::3], image[2::3]))
        luma = [(3*r + 6*g + b)//10 for r,g,b in rgb]
        span = max(luma)-min(luma)
        green = sum(g > r+12 and g > b+8 for r,g,b in rgb)
        if span <= 16 or green <= 12:
            raise ValueError(f"frame {index}: missing visible scene or green screen content")
        green_counts.append(green)
        luma_ranges.append(span)
    deltas = [sum(abs(a-b) for a,b in zip(images[0], image))/FRAME_BYTES for image in images]
    if max(deltas) < .5:
        raise ValueError("no meaningful motion variation")
    adjacent = [sum(abs(a-b) for a,b in zip(a_img,b_img))/FRAME_BYTES
                for a_img,b_img in zip(images, images[1:])]
    return {"frames": COUNT, "dimensions": [1080,1920], "pts_us": pts,
            "timestamp_tolerance_us": 0, "minimum_green_pixels": min(green_counts),
            "minimum_luma_range": min(luma_ranges), "max_delta_from_first": max(deltas),
            "adjacent_frame_deltas": adjacent,
            "hold_start_mean_delta": sum(adjacent[:14])/14,
            "motion_mean_delta": sum(adjacent[15:74])/59,
            "hold_end_mean_delta": sum(adjacent[75:])/14,
            "limitations": "Coarse visual content/motion checks; not exact pose, color or screen identity."}


def run(args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, timeout=120).stdout


def inspect(directory):
    source = directory / "shared-screen.png"
    video = directory / "hero-fhd-portrait.mp4"
    manifest = dict(line.split("=", 1) for line in
                    (directory / "capture.txt").read_text(encoding="utf-8").splitlines())
    if manifest["screen_sha256"] != sha(source) or manifest["video_sha256"] != sha(video):
        raise ValueError("capture hash mismatch")
    if (manifest["dimensions"], manifest["frames"], manifest["duration_us"]) != (
            "1080x1920", "90", "3000000"):
        raise ValueError("capture manifest does not match benchmark")
    if video.stat().st_size > 64*1024*1024:
        raise ValueError("benchmark video exceeds size limit")
    metadata = json.loads(run(["ffprobe", "-v", "error", "-show_streams", "-show_frames",
        "-show_entries", "stream=codec_type,codec_name,width,height,time_base:stream_side_data=rotation:frame=pts,pict_type,key_frame",
        "-of", "json", str(video)]))
    raw = run(["ffmpeg", "-v", "error", "-xerror", "-nostdin", "-noautorotate",
        "-i", str(video), "-map", "0:v:0", "-vf", f"scale={EDGE}:{EDGE}:flags=area",
        "-fps_mode", "passthrough", "-frames:v", str(COUNT+1), "-f", "rawvideo",
        "-pix_fmt", "rgb24", "-threads", "1", "-"])
    result = verify(metadata, raw)
    result.update(source_sha256=manifest["screen_sha256"], video_sha256=manifest["video_sha256"])
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("evidence_directory", type=Path)
    args = parser.parse_args()
    print(json.dumps(inspect(args.evidence_directory), indent=2))
