"""Independent, fixed-fixture verifier for the private Android Studio motion gate."""
import argparse
from fractions import Fraction
import json
from pathlib import Path
import re

from scripts.video_surface_markers import quantize_tick, run
from scripts.video_timing_oracle import Rate

LANDSCAPE = "hd-landscape"
PORTRAIT = "full-hd-portrait"
PROFILES = {LANDSCAPE: (1280, 720), PORTRAIT: (1080, 1920)}
# The landscape historical gate must not change. For the portrait Android
# clip, a 4x area average reduces the first true movement to 15 mask pixels.
# A 3x area average resolves the contour while a 64-pixel floor is over twice
# as strict per sampled area as the former portrait floor (16 at 270×480).
SAMPLE = (320, 180)
PORTRAIT_SAMPLE = (360, 640)
MIN_COLOR_PIXELS = 120
MIN_ADJACENT_MASK_DELTA = 16
PORTRAIT_MIN_ADJACENT_MASK_DELTA = 64
FRAME_COUNT = 30
FRAME_BYTES = SAMPLE[0] * SAMPLE[1] * 3
RATE = Rate(30)


def verify_ticks(pts, timebase):
    expected = [quantize_tick(RATE.pts(i), timebase) for i in range(FRAME_COUNT)]
    if len(pts) != FRAME_COUNT or any(type(t) is not int for t in pts) or pts != expected:
        raise ValueError("Studio container does not carry the exact 30 authored timestamps")


def inspect_screen_and_motion(rgb, sample=SAMPLE, *, minimum_delta=MIN_ADJACENT_MASK_DELTA):
    frame_bytes = sample[0]*sample[1]*3
    if len(rgb) != frame_bytes * FRAME_COUNT:
        raise ValueError("unexpected decoded Studio frame size/count")
    frames = [rgb[offset:offset + frame_bytes] for offset in range(0, len(rgb), frame_bytes)]
    screen_masks=[]
    counts=[]
    for i,frame in enumerate(frames):
        pixels=zip(frame[::3],frame[1::3],frame[2::3])
        # Compare saturated screen geometry rather than raw RGB fingerprints:
        # lossy I/P frames can decode the same submitted image with different bytes.
        classified=bytes(
            1 if r>=110 and b>=110 and min(r,b)-g>=40 else
            2 if g>=110 and b>=110 and min(g,b)-r>=40 else 0
            for r,g,b in pixels
        )
        magenta,cyan=classified.count(1),classified.count(2)
        if min(magenta,cyan)<MIN_COLOR_PIXELS:
            raise ValueError(f"frame {i} missing authored screen colors ({magenta} magenta, {cyan} cyan)")
        counts.append((magenta,cyan))
        screen_masks.append(classified)
    distinct=len(set(screen_masks))
    deltas=[sum(a!=b for a,b in zip(lhs,rhs)) for lhs,rhs in zip(screen_masks,screen_masks[1:])]
    motion=min(deltas)
    if motion<minimum_delta:
        index=deltas.index(motion)
        raise ValueError(f"unexpected repeated or unresolved frame pair {index}/{index+1}: "
                         f"{distinct}/{FRAME_COUNT} unique masks; adjacent delta {motion} < "
                         f"{minimum_delta} at {sample[0]}x{sample[1]}")
    if distinct!=FRAME_COUNT:
        raise ValueError(f"unexpected non-adjacent repeated screen frame: {distinct}/{FRAME_COUNT} unique masks")
    first,last=frames[0],frames[-1]
    changed=sum(
        max(abs(first[i+j]-last[i+j]) for j in range(3)) >= 28
        for i in range(0,frame_bytes,3)
    )
    if changed < sample[0]*sample[1]//100:
        raise ValueError("authored start and end framing do not differ sufficiently")
    return {"sample_dimensions":list(sample),"distinct_decoded_screen_masks":distinct,
            "changed_start_end_sample_pixels":changed,
            "minimum_adjacent_screen_mask_delta":motion,
            "required_adjacent_screen_mask_delta":minimum_delta,
            "min_magenta_pixels":min(a for a,_ in counts),"min_cyan_pixels":min(b for _,b in counts)}


def inspect(path, profile=LANDSCAPE):
    size=PROFILES[profile]
    sample=PORTRAIT_SAMPLE if profile==PORTRAIT else SAMPLE
    minimum_delta=(PORTRAIT_MIN_ADJACENT_MASK_DELTA if profile==PORTRAIT else MIN_ADJACENT_MASK_DELTA)
    data=json.loads(run(["ffprobe","-v","error","-show_streams","-show_frames","-show_entries",
        "stream=codec_name,codec_type,width,height,time_base:stream_side_data=rotation:frame=pts,pict_type",
        "-of","json",str(path)]))
    streams,frames=data["streams"],data["frames"]
    if len(streams)!=1:
        raise ValueError("expected one silent Studio video track")
    s=streams[0]
    if (s["codec_type"],s["codec_name"],s["width"],s["height"]) != ("video","h264",*size):
        raise ValueError(f"expected full Studio {size[0]}x{size[1]} AVC")
    if any(info.get("rotation",0)!=0 for info in s.get("side_data_list",[])):
        raise ValueError("unexpected Studio video rotation")
    if any(frame.get("pict_type") not in {"I","P"} for frame in frames):
        raise ValueError("unexpected Studio frame picture type")
    timebase=Fraction(s["time_base"])
    pts=[int(frame["pts"]) for frame in frames]
    verify_ticks(pts,timebase)
    decoded=run(["ffmpeg","-v","error","-nostdin","-noautorotate","-i",str(path),"-map","0:v:0",
        "-vf",f"scale={sample[0]}:{sample[1]}:flags=area","-fps_mode","passthrough",
        "-f","rawvideo","-pix_fmt","rgb24","-"])
    appearance=inspect_screen_and_motion(decoded,sample,minimum_delta=minimum_delta)
    return {"width":size[0],"height":size[1],"container_pts_ticks":pts,"time_base":str(timebase),
            "timestamp_tolerance_ticks":0,**appearance}


def inspect_portrait_gallery_receipt(receipt, visible_bytes):
    # This receipt belongs only to the exact 1080x1920 Gallery source. Never
    # accept a 720p control, zero-byte cancellation or an unverified retry.
    expected = {
        "profile": PORTRAIT,
        "submittedBeforeCancel": "30",
        "cancelledPendingBytes": None,
        "visibilityRequestsOnCancel": "0",
        "pendingRollbacks": "1",
        "confirmedBytes": None,
        "retryGalleryMs": None,
        "privateScratchClean": "true",
        "originalDocumentUnchanged": "true",
        "syntheticGalleryRowRemoved": "true",
    }
    lines = receipt.splitlines()
    if not receipt.endswith("\n") or len(lines)!=len(expected):
        raise ValueError("missing exact Studio portrait Gallery receipt")
    numbers = {}
    for (key, constant), line in zip(expected.items(),lines):
        actual, equal, value = line.partition("=")
        if not equal or actual!=key or (constant is not None and value!=constant):
            raise ValueError(f"incorrect Studio portrait Gallery {key}")
        if constant is None:
            if not re.fullmatch(r"[1-9][0-9]{0,8}",value):
                raise ValueError(f"invalid Studio portrait Gallery {key}")
            numbers[key] = int(value)
    if not (12 <= numbers["cancelledPendingBytes"] <= 8_388_608 and
            12 <= numbers["confirmedBytes"] == visible_bytes <= 8_388_608 and
            1 <= numbers["retryGalleryMs"] <= 120_000):
        raise ValueError("invalid Studio portrait Gallery byte or timing bounds")
    return {"cancellation_rolled_back_real_pending_bytes":numbers["cancelledPendingBytes"],
            "cancelled_visibility_requests":0,"confirmed_visible_bytes":visible_bytes,
            "retry_to_verified_visible_ms":numbers["retryGalleryMs"],"private_scratch_clean":True,
            "original_document_unchanged":True,"synthetic_gallery_row_removed":True}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video",type=Path)
    parser.add_argument("--profile", choices=PROFILES, default=LANDSCAPE)
    parser.add_argument("--gallery-receipt", type=Path)
    args=parser.parse_args()
    if (args.profile == PORTRAIT) != (args.gallery_receipt is not None):
        parser.error("the full-hd-portrait profile requires its exact Gallery receipt")
    transaction = ({} if args.gallery_receipt is None else inspect_portrait_gallery_receipt(
        args.gallery_receipt.read_text(encoding="utf-8"),args.video.stat().st_size))
    print(json.dumps({**inspect(args.video,args.profile),**transaction},indent=2))


if __name__=="__main__":
    main()
