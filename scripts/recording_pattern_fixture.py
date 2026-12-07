"""Generate original 1080x1920 VFR quadrants, one-pixel luma border, and CRC32 payload.
The barcode carries frame identity and timestamp; it does not pretend a lossy
H.264/HEVC stream can preserve a CRC of the entire RGB framebuffer.
"""
import argparse
import json
import struct
import tempfile
import zlib
from pathlib import Path
from PIL import Image, ImageDraw
from scripts.recording_vfr_fixture import run, COLORS, PTS

W,H=1080,1920
CELL=12
X,Y=60,60
PAYLOAD_BITS=64

def payload(index):
    identity=struct.pack(">I",index)
    return identity+struct.pack(">I",zlib.crc32(identity+struct.pack(">I",PTS[index])))

def frame(index):
    image=Image.new("RGB",(W,H))
    draw=ImageDraw.Draw(image)
    for q in range(4):
        x=(q%2)*W//2
        y=(q//2)*H//2
        draw.rectangle((x,y,x+W//2-1,y+H//2-1),fill=COLORS[(q+index)%4])
    draw.rectangle((0,0,W-1,H-1),outline=(255,255,255),width=1)
    for i,byte in enumerate(payload(index)):
        for j in range(8):
            n=i*8+j
            x=X+n*CELL
            bit=(byte>>(7-j))&1
            draw.rectangle((x,Y,x+CELL-1,Y+CELL*3-1),fill=(255,255,255) if bit else (0,0,0))
    return image

def decode_barcode(image):
    bits=[]
    for n in range(PAYLOAD_BITS):
        x=X+n*CELL+CELL//2
        r,g,b=image.getpixel((x,Y+CELL))
        value=(r+g+b)/3
        if 70<value<185:
            raise ValueError("ambiguous CRC barcode cell")
        bits.append(int(value>=185))
    result=bytes(sum(bits[i+j]<<(7-j) for j in range(8)) for i in range(0,len(bits),8))
    index=struct.unpack(">I",result[:4])[0]
    if index not in range(len(PTS)) or result!=payload(index):
        raise ValueError("CRC mismatch")
    return index

def verify(path,codec="h264",hdr=False):
    p=json.loads(run(["ffprobe","-v","error","-show_streams","-show_frames","-of","json",str(path)]))
    stream=p["streams"][0]
    if (stream["codec_name"],stream["width"],stream["height"])!=(codec,W,H):
        raise ValueError("unexpected codec or dimensions")
    if hdr:
        if stream["profile"]!="Main 10" or stream["pix_fmt"]!="yuv420p10le" or stream["color_transfer"]!="smpte2084":
            raise ValueError("HDR fixture not Main10/PQ")
        return {"codec":codec,"profile":stream["profile"],"hdr":True}
    if codec=="hevc" and stream["profile"]!="Main":
        raise ValueError("HEVC fixture is not Main profile")
    if (stream["pix_fmt"],stream["color_range"],stream["color_space"],stream["color_transfer"],stream["color_primaries"])!=("yuv420p","tv","bt709","bt709","bt709"):
        raise ValueError("SDR fixture color metadata mismatch")
    from fractions import Fraction
    times=[int(int(f["pts"])*Fraction(stream["time_base"])*1000000) for f in p["frames"]]
    if times!=PTS: raise ValueError(f"unexpected PTS: {times}")
    raw=run(["ffmpeg","-v","error","-i",str(path),"-fps_mode","passthrough","-f","rawvideo",
             "-pix_fmt","rgb24","-threads","1","-"])
    stride=W*H*3
    if len(raw)!=stride*4: raise ValueError("wrong decoded frame count")
    from scripts.recording_vfr_fixture import classify
    for i in range(4):
        image=Image.frombytes("RGB",(W,H),raw[i*stride:(i+1)*stride])
        if decode_barcode(image)!=i: raise ValueError("unexpected CRC marker")
        for q,(x,y) in enumerate([(W//4,H//4),(3*W//4,H//4),(W//4,3*H//4),(3*W//4,3*H//4)]):
            if classify(image.getpixel((x,y)))!=(q+i)%4: raise ValueError("quadrant mismatch")
        # Single-pixel white border is checked on luma, not chroma-subsampled RGB.
        for x,y in [(W//2,0),(0,H//2),(W-1,H//2),(W//2,H-1)]:
            if sum(image.getpixel((x,y)))/3<140: raise ValueError("missing edge border")
    return {"codec":codec,"profile":stream["profile"],"pts_us":times,"crc_frames":4,"dimensions":[W,H]}

def generate(path,codec="h264",hdr=False):
    if path.exists(): raise FileExistsError(path)
    with tempfile.TemporaryDirectory() as tmp:
        raw=Path(tmp)/"source.rgb"
        with raw.open("wb") as out:
            for i in range(4):
                im=frame(i)
                assert decode_barcode(im)==i
                out.write(im.tobytes())
        cfr=Path(tmp)/"cfr.mp4"
        pix="yuv420p10le" if hdr else "yuv420p"
        encoder=["-c:v","libx264","-profile:v","baseline","-crf","8","-bf","0","-g","1"] if codec=="h264" else [
            "-c:v","libx265","-profile:v","main10" if hdr else "main","-crf","8","-x265-params","pools=1:frame-threads=1:keyint=30:min-keyint=30:bframes=0"]
        trc="smpte2084" if hdr else "bt709"
        run(["ffmpeg","-v","error","-f","rawvideo","-pixel_format","rgb24","-video_size",f"{W}x{H}",
             "-framerate","25","-i",str(raw),"-vf",f"scale=out_color_matrix=bt709:out_range=tv,format={pix}",
             *encoder,"-color_primaries","bt709","-color_trc",trc,"-colorspace","bt709","-color_range","tv",
             "-video_track_timescale","1000000",str(cfr)])
        ts="if(eq(N,0),0,if(eq(N,1),40000,if(eq(N,2),140000,210000)))"
        metadata=(f"{codec}_metadata=colour_primaries=1:transfer_characteristics={16 if hdr else 1}:"
                  "matrix_coefficients=1:video_full_range_flag=0")
        bsf=f"{metadata},setts=pts='{ts}':dts='{ts}':duration='if(eq(N,1),100000,if(eq(N,2),70000,40000))'"
        run(["ffmpeg","-v","error","-i",str(cfr),"-c","copy","-bsf:v",bsf,"-video_track_timescale","1000000",
             "-movflags","+faststart",str(path)])
    return verify(path,codec,hdr)

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("action",choices=["generate","verify"])
    parser.add_argument("path",type=Path)
    parser.add_argument("--codec",choices=["h264","hevc"],default="h264")
    parser.add_argument("--hdr",action="store_true")
    args=parser.parse_args()
    print(json.dumps((generate if args.action=="generate" else verify)(args.path,args.codec,args.hdr),indent=2))
