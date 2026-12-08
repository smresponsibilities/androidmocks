"""Original synthetic studio probe, GGX importance-prefiltered cubemap, no external assets.

AMIB v1: 124-byte little-endian header (magic/version/size/levels + 27 SH floats),
then RGBA16F mip-major, six faces +X/-X/+Y/-Y/+Z/-Z, row-major.
"""
import math
import struct

SIZE=64
LEVELS=7
SAMPLES=128
FILENAME="studio-reflections.amibl"
HEADER=struct.Struct("<4sIII27f")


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


def softbox(center, up_hint, hw, hh, feather, color):
    c=normalize(center)
    right=normalize(cross(up_hint,c))
    return c,right,cross(c,right),hw,hh,feather,color


SOFTBOXES=(
    softbox((-.75,.55,.85),(0,1,0),.38,.52,.045,(8.,7.5,7.)),
    # Narrow vertical grazing strip and restrained opposite-side catchlight.
    # Keep peak radiance bounded; Linear grading may clip extreme highlights.
    softbox((.92,.12,.36),(0,1,0),.10,.68,.025,(12.,12.8,14.)),
    softbox((-.96,.08,-.22),(0,1,0),.075,.54,.022,(2.3,2.7,3.2)),
    softbox((.05,.96,-.25),(0,0,1),.58,.24,.055,(3.,3.1,3.4)),
    # Keep the broad rear fill restrained, with a narrow offset rear rim.
    softbox((.15,.28,-1.),(0,1,0),.52,.58,.09,(2.8,2.9,3.1)),
    softbox((-.70,.18,-.72),(0,1,0),.07,.48,.023,(4.2,4.5,4.9)),
)


def smoothstep(a,b,x):
    t=max(0.,min(1.,(x-a)/(b-a)))
    return t*t*(3.-2.*t)


def radiance(n):
    floor=.045*max(0.,-n[1])
    sky=.035*max(0.,n[1])
    rgb=[.030+floor+.9*sky,.032+floor+sky,.038+floor+1.15*sky]
    for c,right,up,hw,hh,f,color in SOFTBOXES:
        z=dot(n,c)
        if z<=.05:
            continue
        x,y=abs(dot(n,right)/z),abs(dot(n,up)/z)
        if x>=hw+f or y>=hh+f:
            continue
        w=(1.-smoothstep(hw-f,hw+f,x))*(1.-smoothstep(hh-f,hh+f,y))
        w*=.8+.2*max(0.,1.-.5*((x/hw)**2+(y/hh)**2))
        for k in range(3):
            rgb[k]+=w*color[k]
    return tuple(rgb)


def solid_angle(x,y,size):
    # Exact integral over a cubemap texel, not the center-point differential.
    def area(u,v):
        return math.atan2(u*v,math.sqrt(1.+u*u+v*v))
    u0,v0=2*x/size-1,2*y/size-1
    u1,v1=2*(x+1)/size-1,2*(y+1)/size-1
    return area(u1,v1)-area(u0,v1)-area(u1,v0)+area(u0,v0)


def sh_radiance(size=SIZE, sample=radiance):
    """Orthonormal real SH, l(l+1)+m, Condon-Shortley signs; RGB interleaved."""
    coeff=[[0.,0.,0.] for _ in range(9)]
    for face in range(6):
        for y in range(size):
            for x in range(size):
                n=direction(face,2*(x+.5)/size-1,2*(y+.5)/size-1)
                nx,ny,nz=n
                basis=(.28209479177387814,-.4886025119029199*ny,
                       .4886025119029199*nz,-.4886025119029199*nx,
                       1.0925484305920792*nx*ny,-1.0925484305920792*ny*nz,
                       .31539156525252005*(3*nz*nz-1),-1.0925484305920792*nx*nz,
                       .5462742152960396*(nx*nx-ny*ny))
                w=solid_angle(x,y,size)
                rgb=sample(n)
                for i,b in enumerate(basis):
                    for k in range(3):
                        coeff[i][k]+=b*w*rgb[k]
    return [v for c in coeff for v in c]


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
    data=bytearray(HEADER.pack(b"AMIB",1,SIZE,LEVELS,*sh_radiance()))
    for level in range(LEVELS):
        size=SIZE>>level
        samples=kernel(level) if level else None
        for face in range(6):
            for y in range(size):
                for x in range(size):
                    n=direction(face,2*(x+.5)/size-1,2*(y+.5)/size-1)
                    rgb=prefilter(n,samples) if samples is not None else radiance(n)
                    data.extend(struct.pack("<4e",*rgb,1.))
    return bytes(data)
