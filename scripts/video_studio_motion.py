"""Independent, fixed-fixture verifier for the private Android Studio motion gate."""
import argparse
from fractions import Fraction
import json
from pathlib import Path

from scripts.video_surface_markers import quantize_tick, run
from scripts.video_timing_oracle import Rate

SIZE = (1280, 720)
# Quarter resolution preserves the small perspective changes observed on the
# authored Android timeline. 160x90 reduced several distinct pairs to two
# pixels. Area thresholds scale 4x, instead of weakening the noise floor.
SAMPLE = (320, 180)
MIN_COLOR_PIXELS = 120
MIN_ADJACENT_MASK_DELTA = 16
FRAME_COUNT = 30
FRAME_BYTES = SAMPLE[0] * SAMPLE[1] * 3
RATE = Rate(30)


def verify_ticks(pts, timebase):
    expected = [quantize_tick(RATE.pts(i), timebase) for i in range(FRAME_COUNT)]
    if len(pts) != FRAME_COUNT or any(type(t) is not int for t in pts) or pts != expected:
        raise ValueError("Studio container does not carry the exact 30 authored timestamps")


def inspect_screen_and_motion(rgb):
    if len(rgb) != FRAME_BYTES * FRAME_COUNT:
        raise ValueError("unexpected decoded Studio frame size/count")
    frames = [rgb[offset:offset + FRAME_BYTES] for offset in range(0, len(rgb), FRAME_BYTES)]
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
    if motion<MIN_ADJACENT_MASK_DELTA:
        index=deltas.index(motion)
        raise ValueError(f"unexpected repeated or unresolved frame pair {index}/{index+1}: "
                         f"{distinct}/{FRAME_COUNT} unique masks; adjacent delta {motion} < "
                         f"{MIN_ADJACENT_MASK_DELTA} at {SAMPLE[0]}x{SAMPLE[1]}")
    if distinct!=FRAME_COUNT:
        raise ValueError(f"unexpected non-adjacent repeated screen frame: {distinct}/{FRAME_COUNT} unique masks")
    first,last=frames[0],frames[-1]
    changed=sum(
        max(abs(first[i+j]-last[i+j]) for j in range(3)) >= 28
        for i in range(0,FRAME_BYTES,3)
    )
    if changed < SAMPLE[0]*SAMPLE[1]//100:
        raise ValueError("authored start and end framing do not differ sufficiently")
    return {"sample_dimensions":list(SAMPLE),"distinct_decoded_screen_masks":distinct,
            "changed_start_end_sample_pixels":changed,
            "minimum_adjacent_screen_mask_delta":motion,
            "min_magenta_pixels":min(a for a,_ in counts),"min_cyan_pixels":min(b for _,b in counts)}


def inspect(path):
    data=json.loads(run(["ffprobe","-v","error","-show_streams","-show_frames","-show_entries",
        "stream=codec_name,codec_type,width,height,time_base:stream_side_data=rotation:frame=pts,pict_type",
        "-of","json",str(path)]))
    streams,frames=data["streams"],data["frames"]
    if len(streams)!=1:
        raise ValueError("expected one silent Studio video track")
    s=streams[0]
    if (s["codec_type"],s["codec_name"],s["width"],s["height"]) != ("video","h264",*SIZE):
        raise ValueError("expected full Studio 1280x720 AVC")
    if any(info.get("rotation",0)!=0 for info in s.get("side_data_list",[])):
        raise ValueError("unexpected Studio video rotation")
    if any(frame.get("pict_type") not in {"I","P"} for frame in frames):
        raise ValueError("unexpected Studio frame picture type")
    timebase=Fraction(s["time_base"])
    pts=[int(frame["pts"]) for frame in frames]
    verify_ticks(pts,timebase)
    decoded=run(["ffmpeg","-v","error","-nostdin","-noautorotate","-i",str(path),"-map","0:v:0",
        "-vf",f"scale={SAMPLE[0]}:{SAMPLE[1]}:flags=area","-fps_mode","passthrough",
        "-f","rawvideo","-pix_fmt","rgb24","-"])
    appearance=inspect_screen_and_motion(decoded)
    return {"width":SIZE[0],"height":SIZE[1],"container_pts_ticks":pts,"time_base":str(timebase),
            "timestamp_tolerance_ticks":0,**appearance}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video",type=Path)
    args=parser.parse_args()
    print(json.dumps(inspect(args.video),indent=2))


if __name__=="__main__":
    main()
