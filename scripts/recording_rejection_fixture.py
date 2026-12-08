"""Generate tiny real adversarial MP4s; assert encoded metadata with ffprobe.

All source frames are original FFmpeg test patterns. HLG-Main is deliberately
8-bit HLG-tagged, not a claim of standards-compliant HDR mastering.
"""
import argparse
import json
import subprocess
from pathlib import Path

NAMES = ("main10-sdr.mp4", "hlg-main.mp4", "multiple-video.mp4")


def run(args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, timeout=60).stdout


def verify(folder):
    reports = {}
    for name in NAMES:
        path = folder / name
        probe = json.loads(run(["ffprobe", "-v", "error", "-count_frames",
                                "-show_streams", "-of", "json", str(path)]))
        tracks = probe["streams"]
        expected_count = 2 if name == "multiple-video.mp4" else 1
        if len(tracks) != expected_count or any(t["codec_type"] != "video" for t in tracks):
            raise ValueError(f"{name}: wrong track count/type")
        for track in tracks:
            if (track["width"], track["height"], int(track["nb_read_frames"])) != (96, 64, 2):
                raise ValueError(f"{name}: wrong dimensions or decoded frame count")
            if name == "main10-sdr.mp4":
                expected = ("hevc", "Main 10", "yuv420p10le", "bt709", "bt709", "bt709")
            elif name == "hlg-main.mp4":
                expected = ("hevc", "Main", "yuv420p", "arib-std-b67", "bt2020", "bt2020nc")
            else:
                expected = ("h264", "Constrained Baseline", "yuv420p", "bt709", "bt709", "bt709")
            actual = tuple(track[key] for key in ("codec_name", "profile", "pix_fmt",
                                                  "color_transfer", "color_primaries", "color_space"))
            if actual != expected:
                raise ValueError(f"{name}: unexpected metadata {actual}")
        reports[name] = {"tracks": len(tracks), "codec": tracks[0]["codec_name"],
                         "profile": tracks[0]["profile"], "transfer": tracks[0]["color_transfer"],
                         "decoded_frames_per_track": 2}
    return reports


def generate(folder):
    folder.mkdir(parents=True, exist_ok=True)
    if any((folder / name).exists() for name in NAMES):
        raise FileExistsError("Refusing to overwrite rejection corpus")
    common = ["ffmpeg", "-v", "error", "-nostdin", "-f", "lavfi", "-i",
              "testsrc2=size=96x64:rate=10:duration=0.2"]
    for name, pix, profile, transfer, primaries, matrix in (
            (NAMES[0], "yuv420p10le", "main10", "bt709", "bt709", "bt709"),
            (NAMES[1], "yuv420p", "main", "arib-std-b67", "bt2020", "bt2020nc")):
        run(common + ["-threads", "1", "-c:v", "libx265", "-pix_fmt", pix,
                      "-profile:v", profile, "-x265-params",
                      "pools=1:frame-threads=1:keyint=30:min-keyint=30:bframes=0:log-level=error",
                      "-color_range", "tv", "-color_trc", transfer, "-color_primaries", primaries,
                      "-colorspace", matrix, "-bsf:v",
                      "hevc_metadata=colour_primaries=" + ("1:transfer_characteristics=1:matrix_coefficients=1"
                          if profile == "main10" else "9:transfer_characteristics=18:matrix_coefficients=9") + ":video_full_range_flag=0",
                      "-tag:v", "hvc1", "-movflags", "+faststart", str(folder / name)])
    run(common + ["-map", "0:v", "-map", "0:v", "-threads", "1", "-c:v", "libx264",
                  "-profile:v", "baseline", "-pix_fmt", "yuv420p", "-bf", "0", "-g", "30",
                  "-color_range", "tv", "-color_trc", "bt709", "-color_primaries", "bt709",
                  "-colorspace", "bt709", "-bsf:v",
                  "h264_metadata=colour_primaries=1:transfer_characteristics=1:matrix_coefficients=1:video_full_range_flag=0",
                  "-movflags", "+faststart", str(folder / NAMES[2])])
    return verify(folder)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["generate", "verify"])
    parser.add_argument("folder", type=Path)
    args = parser.parse_args()
    print(json.dumps((generate if args.action == "generate" else verify)(args.folder), indent=2))
