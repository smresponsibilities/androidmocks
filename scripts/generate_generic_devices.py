"""Original generic rounded devices; deterministic, embedded glTF 2.0, no external assets."""
import argparse
from dataclasses import dataclass
import hashlib
import json
import math
from pathlib import Path
import struct

from scripts.generate_render_fixture import screen_png


@dataclass(frozen=True)
class Device:
    width: float
    height: float
    thickness: float
    radius: float
    bevel: float
    bezel: float

    def __post_init__(self):
        v = (self.width, self.height, self.thickness, self.radius, self.bevel, self.bezel)
        if not all(math.isfinite(x) and x > 0 for x in v):
            raise ValueError("Nonpositive or nonfinite dimension")
        if not (0.04 <= self.width <= 0.4 and 0.06 <= self.height <= 0.5
                and 0.003 <= self.thickness <= 0.04):
            raise ValueError("Unsupported device dimensions")
        if not (self.bevel < self.thickness / 2 and self.bevel < self.bezel < self.radius
                and self.radius < min(self.width, self.height) / 2):
            raise ValueError("Invalid corner, bevel or bezel")


PRESETS = {
    # Stable asset/project IDs; original industrial design studies in meters.
    "phone": Device(.0776, .1628, .0082, .0045, .00070, .0015),
    "tablet": Device(.178, .246, .0058, .013, .00075, .0058),
    "slab": Device(.072, .1528, .0085, .0105, .00075, .0017),
}


def ring(w, h, radius, segments):
    """CCW from upper right on +Z; return radial unit normals with positions."""
    out = []
    for cx, cy, start in ((w/2-radius, h/2-radius, 0), (-w/2+radius, h/2-radius, 90),
                          (-w/2+radius, -h/2+radius, 180), (w/2-radius, -h/2+radius, 270)):
        for i in range(segments + 1):
            angle = math.radians(start + 90*i/segments)
            nx, ny = math.cos(angle), math.sin(angle)
            out.append((cx+radius*nx, cy+radius*ny, nx, ny))
    return out


def enclosure(device, segments, fillet_steps=4):
    """Closed bevelled extrusion; smooth corner/fillet normals, flat front/rear caps."""
    d = device
    pos, normals, indices = [], [], []
    # Quarter-circle fillets between flat cap and straight side; exact endpoints.
    profile = []
    for k in range(fillet_steps+1):
        theta = -math.pi/2 + k*math.pi/(2*fillet_steps)
        profile.append((d.bevel*(1-math.cos(theta)), -d.thickness/2+d.bevel+d.bevel*math.sin(theta),
                        math.cos(theta), math.sin(theta)))
    for k in range(fillet_steps+1):
        theta = k*math.pi/(2*fillet_steps)
        profile.append((d.bevel*(1-math.cos(theta)), d.thickness/2-d.bevel+d.bevel*math.sin(theta),
                        math.cos(theta), math.sin(theta)))
    n = 4*(segments+1)
    for inset, z, radial, nz in profile:
        for x,y,nx,ny in ring(d.width-2*inset,d.height-2*inset,d.radius-inset,segments):
            pos.append((x,y,z))
            normals.append((nx*radial,ny*radial,nz))
    for layer in range(len(profile)-1):
        for i in range(n):
            j=(i+1)%n
            a,b,c,e=layer*n+i,layer*n+j,(layer+1)*n+j,(layer+1)*n+i
            indices.extend((a,b,c,a,c,e))
    # Use the same perimeter vertices as the fillet; cap normal is already axial.
    for layer, sign in ((0,-1),(len(profile)-1,1)):
        center=len(pos)
        pos.append((0,0,profile[layer][1]))
        normals.append((0,0,sign))
        for i in range(n):
            a,b=layer*n+i,layer*n+(i+1)%n
            indices.extend((center,a,b) if sign==1 else (center,b,a))
    return pos,normals,indices


def screen(device, segments):
    """Independent rounded front screen, top-left texture origin. Gap is provisional."""
    d=device
    w,h=d.width-2*d.bezel,d.height-2*d.bezel
    perimeter=ring(w,h,d.radius-d.bezel,segments)
    pos=[(0,0,d.thickness/2+0.00015)]+[(x,y,d.thickness/2+0.00015) for x,y,_,_ in perimeter]
    uv=[(x/w+.5,.5-y/h) for x,y,_ in pos]
    n=len(perimeter)
    indices=[k for i in range(n) for k in (0,i+1,(i+1)%n+1)]
    return pos,[(0,0,1)]*len(pos),indices,uv


@dataclass(frozen=True)
class Detail:
    """Small original decorative solid; separate from the device-size policy."""
    width: float
    height: float
    thickness: float
    radius: float
    bevel: float


def lens_rim(part, segments):
    """Open machined ring; cap and side normals are deliberately discontinuous."""
    d = part
    outer = ring(d.width, d.height, d.radius, segments)
    opening = d.width - .0016
    inner = ring(opening, opening, opening*.48, segments)
    n = len(outer)
    pos, normals, indices = [], [], []
    def layer(points, z, normal):
        start = len(pos)
        for x,y,nx,ny in points:
            pos.append((x,y,z))
            normals.append(normal(nx,ny))
        return start
    def bridge(a,b,reverse=False):
        for i in range(n):
            j=(i+1)%n
            tris=(a+i,a+j,b+j,a+i,b+j,b+i)
            if reverse:
                tris=tuple(tris[k] for k in (0,2,1,3,5,4))
            indices.extend(tris)
    lo,hi=-d.thickness/2,d.thickness/2
    a=layer(outer,lo,lambda x,y:(x,y,0))
    b=layer(outer,hi,lambda x,y:(x,y,0))
    bridge(a,b)
    a=layer(inner,lo,lambda x,y:(-x,-y,0))
    b=layer(inner,hi,lambda x,y:(-x,-y,0))
    bridge(a,b,True)
    for z,sign in ((lo,-1),(hi,1)):
        a=layer(outer,z,lambda x,y:(0,0,sign))
        b=layer(inner,z,lambda x,y:(0,0,sign))
        bridge(a,b,sign<0)
    return pos,normals,indices


def detail_mesh(part, center, side, segments, hollow=False):
    """Reuse the closed bevelled solid; proper rotations preserve triangle winding."""
    positions, normals, indices = lens_rim(part, segments) if hollow else enclosure(part, segments, fillet_steps=2)
    def rotate(v):
        x,y,z=v
        if side == "rear":
            return -x,y,-z
        if side == "right":
            return z,y,-x
        if side == "front":
            return x,y,z
        if side == "bottom":
            return x,-z,y
        raise ValueError("Unsupported detail orientation")
    transformed=[tuple(a+b for a,b in zip(rotate(p),center)) for p in positions]
    return transformed,[rotate(n) for n in normals],indices


def device_details(d):
    """Original industrial archetypes, no branded CAD, logo or model downloads.

    Front optics and port inserts are independent dark surface geometry, not
    Boolean holes through the screen or chassis. Open rear rings remain actual
    annuli, with lens glass below the outward rim. Distances in meters.
    """
    rear=-d.thickness/2
    front=d.thickness/2
    tablet=d.width>.12
    ultra=d==PRESETS["phone"]
    def disc(diameter,thickness,bevel):
        return Detail(diameter,diameter,thickness,diameter*.48,bevel)
    def optics(i,x,y,diameter,base):
        rim_t=.0011
        center=base-.00045
        glass_d=diameter-.0018
        yield f"rear-lens-rim-{i}",disc(diameter,rim_t,.00025),(x,y,center),"rear",3
        yield f"rear-lens-glass-{i}",disc(glass_d,.00105,.00018),(x,y,center+.00021),"rear",4
    if ultra:
        # Individual rings: three large vertical optics, two smaller offset
        # optics. The arrangement is an original generic product study.
        x=-d.width/2+.013
        y=d.height/2-.014
        for i in range(3):
            yield from optics(i+1,x,y-i*.015,.0116,rear)
        for i in range(2):
            yield from optics(i+4,x+.015,y-.007-i*.015,.0072,rear)
        flash=(x+.015,y-.039,rear-.00018)
        yield "rear-flash",disc(.0036,.0004,.00008),flash,"rear",7
    elif tablet:
        x=-d.width/2+.017
        y=d.height/2-.017
        yield "rear-camera-plate",Detail(.022,.023,.0016,.005,.00035),(x,y,rear-.00055),"rear",3
        yield from optics(1,x-.003,y+.002,.009,rear-.00135)
        yield "rear-flash",disc(.0035,.0004,.00008),(x+.005,y-.004,rear-.00145),"rear",7
    else:
        # Horizontal capsule module with dark optical window.
        y=d.height/2-.022
        yield "rear-camera-visor",Detail(d.width-.005,.018,.0025,.0088,.0005),(0,y,rear-.00085),"rear",3
        yield "rear-visor-window",Detail(.052,.013,.0008,.0062,.00018),(-.005,y,rear-.00205),"rear",2
        for i,x in enumerate((-.022,-.008,.006),1):
            yield from optics(i,x,y,.0098,rear-.0024)
        yield "rear-flash",disc(.0036,.00045,.00008),(.024,y,rear-.00205),"rear",7
    # Keep the front screen UV surface and glare contract unchanged. Optical
    # inset sits above the transparent glare plane and does not alter texture UV.
    cx=d.width/2-d.bezel-.003 if tablet else 0.
    cy=0. if tablet else d.height/2-d.bezel-.0038
    yield "front-selfie-surround",disc(.0026,.00025,.00006),(cx,cy,front+.00022),"front",2
    yield "front-selfie-glass",disc(.0015,.00022,.00005),(cx,cy,front+.00022),"front",4
    if not tablet:
        yield "front-earpiece",Detail(.013,.00054,.00018,.00025,.00004),(0,d.height/2-.00075,front+.00006),"front",2
        # Dark decorative rail inlays and connector/speaker inserts, not
        # simulated through-holes. Avoid coplanar surfaces.
        for i,y in enumerate((d.height*.30,-d.height*.33),1):
            yield f"side-antenna-{i}",Detail(d.thickness*.68,.00065,.00022,.00030,.00005),(d.width/2+.00006,y,0),"right",2
        yield "bottom-usbc",Detail(.0084,.0025,.00028,.00120,.00006),(0,-d.height/2-.00007,0),"bottom",2
        for i,x in enumerate((.010,.013,.016),1):
            yield f"bottom-speaker-{i}",disc(.0014,.00024,.00005),(x,-d.height/2-.00006,0),"bottom",2
    for i,y in enumerate((d.height*.23,d.height*.06)):
        width=d.thickness*.46
        height=min(.014,d.height*.115)
        yield f"side-button-{i+1}", Detail(width,height,.0012,width*.45,.0002), (d.width/2+.00035,y,0),"right",3


def make_glb(device, segments=12):
    if type(segments) is not int or not 4 <= segments <= 32:
        raise ValueError("Unsupported corner resolution")
    doc={"asset":{"version":"2.0","generator":"AndroidMocks original generic device factory"},
         "scene":0,"scenes":[{"nodes":[0,1]}],
         "nodes":[{"name":"enclosure","mesh":0},{"name":"screen","mesh":1}],
         "meshes":[],"accessors":[],"bufferViews":[],"buffers":[],
         "extensionsUsed":["KHR_materials_unlit","KHR_materials_clearcoat"],
         "materials":[{"name":"enclosure","pbrMetallicRoughness":{"baseColorFactor":[.22,.24,.28,1],
                       "metallicFactor":.92,"roughnessFactor":.22}},
                      {"name":"screen","extensions":{"KHR_materials_unlit":{}},
                       "pbrMetallicRoughness":{"baseColorTexture":{"index":0},"metallicFactor":0,"roughnessFactor":1}},
                      {"name":"camera-plate","pbrMetallicRoughness":{"baseColorFactor":[.05,.055,.07,1],"metallicFactor":0,"roughnessFactor":.14}},
                      {"name":"machined-detail","pbrMetallicRoughness":{"baseColorFactor":[.30,.32,.36,1],"metallicFactor":.8,"roughnessFactor":.19}},
                      {"name":"lens-glass","pbrMetallicRoughness":{"baseColorFactor":[.018,.028,.050,1],"metallicFactor":0,"roughnessFactor":.065}},
                      {"name":"front-bezel","pbrMetallicRoughness":{"baseColorFactor":[.012,.014,.018,1],"metallicFactor":0,"roughnessFactor":.05}},
                      {"name":"rear-back","extensions":{"KHR_materials_clearcoat":{"clearcoatFactor":.65,"clearcoatRoughnessFactor":.13}},
                       "pbrMetallicRoughness":{"baseColorFactor":[.11,.13,.16,1],"metallicFactor":0,"roughnessFactor":.32}},
                      {"name":"flash-diffuser","pbrMetallicRoughness":{"baseColorFactor":[.82,.78,.65,1],"metallicFactor":0,"roughnessFactor":.35}}],
         "images":[],"textures":[{"source":0,"sampler":0}],
         "samplers":[{"magFilter":9729,"minFilter":9987,"wrapS":33071,"wrapT":33071}]}
    binary=bytearray()

    def view(data,target=None):
        binary.extend(b"\0"*(-len(binary)%4))
        item={"buffer":0,"byteOffset":len(binary),"byteLength":len(data)}
        if target is not None:
            item["target"]=target
        binary.extend(data)
        doc["bufferViews"].append(item)
        return len(doc["bufferViews"])-1

    def floats(values, size, bounds=False):
        fmt="<"+"f"*size
        raw=b"".join(struct.pack(fmt,*v) for v in values)
        item={"bufferView":view(raw,34962),"componentType":5126,"count":len(values),"type":"VEC"+str(size)}
        if bounds:
            stored=list(struct.iter_unpack(fmt,raw))
            item.update(min=[min(v[i] for v in stored) for i in range(size)],
                        max=[max(v[i] for v in stored) for i in range(size)])
        doc["accessors"].append(item)
        return len(doc["accessors"])-1

    def mesh(name,pos,normals,indices,material,uv=None,groups=None):
        attrs={"POSITION":floats(pos,3,True),"NORMAL":floats(normals,3)}
        if uv is not None:
            attrs["TEXCOORD_0"]=floats(uv,2)
        primitives=[]
        for group,mat in (groups if groups is not None else [(indices,material)]):
            doc["accessors"].append({"bufferView":view(struct.pack("<"+"H"*len(group),*group),34963),
                                      "componentType":5123,"count":len(group),"type":"SCALAR"})
            primitives.append({"attributes":attrs,"indices":len(doc["accessors"])-1,"material":mat,"mode":4})
        doc["meshes"].append({"name":name,"primitives":primitives})

    p,n,i=enclosure(device,segments)
    cap=4*(segments+1)*3
    mesh("enclosure",p,n,i,0,groups=[(i[:-2*cap],0),(i[-cap:],5),(i[-2*cap:-cap],6)])
    p,n,i,uv=screen(device,segments)
    mesh("screen",p,n,i,1,uv)
    for name,part,center,side,material in device_details(device):
        detail_segments=min(segments,6 if name.startswith(("rear-lens-rim-","rear-lens-glass-")) else 4)
        if name.startswith("front-selfie-"):
            # Planar optics at exactly 0.07 mm above screen; disjoint ring/disk.
            outer=ring(part.width,part.height,part.radius,8)
            inner=ring(.0015,.0015,.0015*.48,8) if name.endswith("surround") else None
            cx,cy,z=center
            if inner is None:
                p=[(cx,cy,z)]+[(cx+x,cy+y,z) for x,y,_,_ in outer]
                i=[k for j in range(len(outer)) for k in (0,j+1,(j+1)%len(outer)+1)]
            else:
                count=len(outer)
                p=[(cx+x,cy+y,z) for x,y,_,_ in outer+inner]
                i=[]
                for j in range(count):
                    q=(j+1)%count
                    i.extend((j,q,count+q,j,count+q,count+j))
            n=[(0,0,1)]*len(p)
        else:
            p,n,i=detail_mesh(part,center,side,detail_segments,hollow=name.startswith("rear-lens-rim-"))
        index=len(doc["meshes"])
        mesh(name,p,n,i,material)
        doc["nodes"].append({"name":name,"mesh":index})
        doc["scenes"][0]["nodes"].append(index)
    # Separate opt-in front surface: opaque screen remains unchanged. The runtime
    # hides this entity entirely for OFF, rather than relying on alpha zero.
    p,n,i,_=screen(device,segments)
    p=[(x,y,z+.00020) for x,y,z in p]
    material=len(doc["materials"])
    doc["materials"].append({"name":"screen-glare","alphaMode":"BLEND",
        "pbrMetallicRoughness":{"baseColorFactor":[.08,.08,.08,.16],
                               "metallicFactor":0,"roughnessFactor":.22}})
    index=len(doc["meshes"])
    mesh("screen-glare",p,n,i,material)
    doc["nodes"].append({"name":"screen-glare","mesh":index})
    doc["scenes"][0]["nodes"].append(index)
    doc["images"].append({"bufferView":view(screen_png()),"mimeType":"image/png"})
    binary.extend(b"\0"*(-len(binary)%4))
    doc["buffers"].append({"byteLength":len(binary)})
    metadata=json.dumps(doc,sort_keys=True,separators=(",",":"),allow_nan=False).encode()
    metadata+=b" "*(-len(metadata)%4)
    return (struct.pack("<4sII",b"glTF",2,28+len(metadata)+len(binary))
            +struct.pack("<I4s",len(metadata),b"JSON")+metadata
            +struct.pack("<I4s",len(binary),b"BIN\0")+binary)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir",type=Path,required=True)
    parser.add_argument("--high-only",action="store_true")
    args=parser.parse_args()
    args.output_dir.mkdir(parents=True,exist_ok=False)
    entries=[]
    for name,device in PRESETS.items():
        for lod,segments in ((("high",24),) if args.high_only else (("low",4),("medium",12),("high",24))):
            filename=f"{name}-{lod}.glb"
            data=make_glb(device,segments)
            (args.output_dir/filename).write_bytes(data)
            entries.append({"name":name,"lod":lod,"file":filename,"bytes":len(data),
                            "sha256":hashlib.sha256(data).hexdigest(),"dimensions_m":vars(device),
                            "source":"original procedural code","license":"Apache-2.0","review":"candidate"})
    from scripts.generate_studio_probe import FILENAME, make_probe
    (args.output_dir/FILENAME).write_bytes(make_probe())
    (args.output_dir/"manifest.json").write_text(json.dumps(entries,indent=2,sort_keys=True)+"\n")

if __name__=="__main__":
    main()
