"""Original synthetic studio probe, GGX importance-prefiltered cubemap, no external assets.

Raw RGBA32F little-endian: mip-major, six faces +X/-X/+Y/-Y/+Z/-Z, row-major.
The GPU stores RGBA16F. The direct key and constant diffuse fill are separate.
"""
import math
import struct

SIZE=32
LEVELS=6
SAMPLES=128
FILENAME="studio-reflections.rgba32f"


def dot(a,b):
    return sum(x*y for x,y in zip(a,b))


def normalize(v):
    length=math.sqrt(dot(v,v))
    return tuple(x/length for x in v)


def cross(a,b):
    x,y,z=a
    u,v,w=b
    return (y*w-z*v,z*u-x*w,x*v-y*u)


def direction(face,u,v):
    return normalize(((1,-v,-u),(-1,-v,u),(u,1,v),(u,-1,-v),
                      (u,-v,1),(-u,-v,-1))[face])


# Broad high-radiance key and narrow rim lobes over a low neutral environment.
PANELS=(
    (normalize((-1,.7,1)),14,(2.6,2.3,2.0)),
    (normalize((1,.1,.45)),38,(1.2,1.45,1.9)),
    (normalize((.1,1,-.7)),10,(.65,.70,.75)),
)


def radiance(n):
    rgb=[.10,.105,.12]
    for center,sharpness,color in PANELS:
        weight=math.exp(sharpness*(dot(n,center)-1))
        for c in range(3):
            rgb[c]+=weight*color[c]
    return tuple(rgb)


def radical_inverse(i):
    result=0.
    factor=.5
    while i:
        if i&1:
            result+=factor
        factor*=.5
        i>>=1
    return result


def kernel(level):
    # Invert Filament's perceptualRoughness*(2-perceptualRoughness) LOD fit.
    p=1-math.sqrt(1-level/(LEVELS-1))
    alpha=p*p
    out=[]
    for i in range(SAMPLES):
        phi=2*math.pi*(i+.5)/SAMPLES
        u=radical_inverse(i)
        cos_theta=math.sqrt((1-u)/(1+(alpha*alpha-1)*u))
        sin_theta=math.sqrt(max(0,1-cos_theta*cos_theta))
        out.append((math.cos(phi)*sin_theta,math.sin(phi)*sin_theta,cos_theta))
    return out


def prefilter(n,samples):
    tangent=normalize(cross((0,0,1) if abs(n[2])<.999 else (1,0,0),n))
    bitangent=cross(n,tangent)
    total=[0.,0.,0.]
    weight=0.
    # V=N; importance-sample GGX half vectors, reflect V and weight by N.L.
    for x,y,z in samples:
        light=tuple(2*z*(x*t+y*b+z*k)-k for t,b,k in zip(tangent,bitangent,n))
        nol=2*z*z-1
        if nol>0:
            rgb=radiance(light)
            for c in range(3):
                total[c]+=rgb[c]*nol
            weight+=nol
    return tuple(c/weight for c in total)


def make_probe():
    data=bytearray()
    for level in range(LEVELS):
        size=SIZE>>level
        samples=kernel(level) if level else None
        for face in range(6):
            for y in range(size):
                for x in range(size):
                    n=direction(face,2*(x+.5)/size-1,2*(y+.5)/size-1)
                    rgb=prefilter(n,samples) if samples is not None else radiance(n)
                    data.extend(struct.pack("<4f",*rgb,1.))
    return bytes(data)
