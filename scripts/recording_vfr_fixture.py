"""Generate and independently verify a tiny original VFR recording fixture."""
import argparse
from fractions import Fraction
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

COLORS = [(230,32,32),(32,230,32),(32,32,230),(230,230,32)]
PTS = [0,40000,140000,210000]
EXPECTED = [0,1,1,1,2,2,3]  # trim [20ms,250ms), 30fps


def run(args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, timeout=90).stdout


def probe(path):
    data=json.loads(run(["ffprobe","-v","error","-show_streams","-show_frames",
                         "-of","json",str(path)]))
    if len(data["streams"])!=1:
        raise ValueError("expected one silent track")
    s=data["streams"][0]
    if s["codec_name"]!="h264" or s["codec_type"]!="video":
        raise ValueError("expected AVC")
    tb=Fraction(s["time_base"])
    times=[int(int(f["pts"])*tb*1000000) for f in data["frames"]]
    return s,times


def classify(rgb):
    distances=[sum((a-b)**2 for a,b in zip(rgb,c)) for c in COLORS]
    winner=min(range(4),key=distances.__getitem__)
    # Allow renderer/codec color changes but reject gray/black and ambiguous hues.
    if max(rgb)-min(rgb)<60 or sorted(distances)[1]-distances[winner]<4000:
        raise ValueError(f"ambiguous marker {list(rgb)}")
    return winner


def classify_rendered(rgb):
    """Hue identity, not agreement with the original unlit RGB code values.

    Require a dominant channel for primaries, or two near-equal dominant
    channels for yellow. The intervening hue band is deliberately ambiguous.
    Never use the expected frame index to resolve an ambiguous classification.
    """
    r,g,b=rgb
    if r-g>=60 and r-b>=60:
        return 0
    if g-r>=60 and g-b>=60:
        return 1
    if b-r>=60 and b-g>=60:
        return 2
    if abs(r-g)<=40 and min(r,g)-b>=60:
        return 3
    raise ValueError(f"ambiguous rendered marker {list(rgb)}")


def sample_rgb(path, center=False):
    vf="crop=32:32:(iw-32)/2:(ih-32)/2,scale=1:1:flags=area" if center else "scale=1:1:flags=area"
    raw=run(["ffmpeg","-v","error","-xerror","-nostdin","-i",str(path),
             "-vf",vf,"-fps_mode","passthrough","-f","rawvideo","-pix_fmt","rgb24",
             "-threads","1","-"])
    if len(raw)%3:
        raise ValueError("partial RGB sample")
    return [list(raw[i:i+3]) for i in range(0,len(raw),3)]


def markers(path):
    return [classify(rgb) for rgb in sample_rgb(path)]


def verify_source(path):
    s,pts=probe(path)
    if (s["width"],s["height"],s["duration_ts"],s["time_base"])!=(320,640,250000,"1/1000000"):
        raise ValueError("fixture dimensions or duration mismatch")
    if (s["color_range"],s["color_space"],s["color_transfer"],s["color_primaries"])!=("tv","bt709","bt709","bt709"):
        raise ValueError("fixture color tags mismatch")
    if pts!=PTS or markers(path)!=list(range(4)):
        raise ValueError("fixture PTS or marker mismatch")
    return {"source_pts_us":pts,"markers":list(range(4)),
            "sha256":hashlib.sha256(path.read_bytes()).hexdigest()}


def generate(path):
    if path.exists():
        raise FileExistsError(path)
    with tempfile.TemporaryDirectory() as td:
        raw=Path(td)/"source.rgb"
        cfr=Path(td)/"cfr.mp4"
        raw.write_bytes(b"".join(bytes(c)*320*640 for c in COLORS))
        run(["ffmpeg","-v","error","-f","rawvideo","-pixel_format","rgb24",
             "-video_size","320x640","-framerate","25","-i",str(raw),
             "-vf","scale=out_color_matrix=bt709:out_range=tv,format=yuv420p",
             "-c:v","libx264","-profile:v","baseline","-crf","12","-bf","0","-g","1",
             "-video_track_timescale","1000000",str(cfr)])
        ts="if(eq(N,0),0,if(eq(N,1),40000,if(eq(N,2),140000,210000)))"
        bsf=("h264_metadata=colour_primaries=1:transfer_characteristics=1:matrix_coefficients=1:"
             f"video_full_range_flag=0,setts=pts='{ts}':dts='{ts}':"
             "duration='if(eq(N,1),100000,if(eq(N,2),70000,40000))'")
        run(["ffmpeg","-v","error","-i",str(cfr),"-c","copy","-bsf:v",bsf,
             "-color_primaries","bt709","-color_trc","bt709","-colorspace","bt709",
             "-color_range","tv","-video_track_timescale","1000000","-movflags","+faststart",str(path)])
    return verify_source(path)


def verify_export(path):
    s,pts=probe(path)
    if (s["width"],s["height"])!=(1280,720):
        raise ValueError("unexpected export dimensions")
    if pts!=[i*1000000//30 for i in range(7)]:
        raise ValueError("export timestamp mismatch")
    samples=sample_rgb(path,center=True)
    actual=[classify_rendered(rgb) for rgb in samples]
    if actual!=EXPECTED:
        raise ValueError(f"export marker order {actual} != {EXPECTED}")
    return {"pts_us":pts,"center_markers":actual,"expected":EXPECTED,
            "center_rgb":samples,
            "delta_from_nominal_source_rgb":[[v-n for v,n in zip(rgb,COLORS[index])]
                for rgb,index in zip(samples,actual)],
            "limitations":"center-region hue identity only; RGB deltas are descriptive, not a color-fidelity pass or pixel-perfect CRC or pose proof"}


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action",choices=["generate","verify-source","verify-export"])
    parser.add_argument("path",type=Path)
    args=parser.parse_args()
    fn={"generate":generate,"verify-source":verify_source,"verify-export":verify_export}[args.action]
    print(json.dumps(fn(args.path),indent=2))
