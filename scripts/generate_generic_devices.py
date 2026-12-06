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
    "phone": Device(.074, .154, .008, .012, .0012, .0028),
    "tablet": Device(.178, .246, .007, .016, .0011, .006),
    "slab": Device(.082, .146, .011, .007, .0015, .004),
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


def enclosure(device, segments):
    """Closed bevelled extrusion; smooth corner/fillet normals, flat front/rear caps."""
    d = device
    pos, normals, indices = [], [], []
    # Quarter-circle fillets between flat cap and straight side; exact endpoints.
    profile = []
    for k in range(5):
        theta = -math.pi/2 + k*math.pi/8
        profile.append((d.bevel*(1-math.cos(theta)), -d.thickness/2+d.bevel+d.bevel*math.sin(theta),
                        math.cos(theta), math.sin(theta)))
    for k in range(5):
        theta = k*math.pi/8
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
    positions, normals, indices = lens_rim(part, segments) if hollow else enclosure(part, segments)
    def rotate(v):
        x,y,z=v
        if side == "rear":
            return -x,y,-z
        if side == "right":
            return z,y,-x
        raise ValueError("Unsupported detail orientation")
    transformed=[tuple(a+b for a,b in zip(rotate(p),center)) for p in positions]
    return transformed,[rotate(n) for n in normals],indices


def device_details(d):
    """Independent generic hardware accents, no manufacturer likeness or trademarks."""
    rear=-d.thickness/2
    tablet=d.width > .12
    lens_radius=.0042 if tablet else .0038
    gap=.002
    lens_count=1 if tablet else 2
    plate_width=2*lens_radius+.005
    plate_height=lens_count*2*lens_radius+(lens_count-1)*gap+.005
    cx=-d.width/2+max(d.radius,.010)+plate_width/2
    cy=d.height/2-max(d.radius,.010)-plate_height/2
    # Each rear piece is partially embedded in its support, not coplanar with it.
    yield "rear-camera-plate", Detail(plate_width,plate_height,.0016,.003,.00035), (cx,cy,rear-.0006), "rear",2
    for i in range(lens_count):
        y=cy+(lens_count-1)*(.5)*(2*lens_radius+gap)-i*(2*lens_radius+gap)
        yield f"rear-lens-rim-{i+1}", Detail(2*lens_radius,2*lens_radius,.0011,lens_radius*.95,.00025), (cx,y,rear-.00185),"rear",3
        diameter=2*lens_radius-.0018
        yield f"rear-lens-glass-{i+1}", Detail(diameter,diameter,.00105,diameter*.48,.00018), (cx,y,rear-.001795),"rear",4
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
         "extensionsUsed":["KHR_materials_unlit"],
         "materials":[{"name":"enclosure","pbrMetallicRoughness":{"baseColorFactor":[.22,.24,.28,1],
                       "metallicFactor":.92,"roughnessFactor":.26}},
                      {"name":"screen","extensions":{"KHR_materials_unlit":{}},
                       "pbrMetallicRoughness":{"baseColorTexture":{"index":0},"metallicFactor":0,"roughnessFactor":1}},
                      {"name":"camera-plate","pbrMetallicRoughness":{"baseColorFactor":[.05,.055,.07,1],"metallicFactor":0,"roughnessFactor":.14}},
                      {"name":"machined-detail","pbrMetallicRoughness":{"baseColorFactor":[.30,.32,.36,1],"metallicFactor":.8,"roughnessFactor":.24}},
                      {"name":"lens-glass","pbrMetallicRoughness":{"baseColorFactor":[.012,.018,.035,1],"metallicFactor":0,"roughnessFactor":.04}},
                      {"name":"front-bezel","pbrMetallicRoughness":{"baseColorFactor":[.012,.014,.018,1],"metallicFactor":0,"roughnessFactor":.05}},
                      {"name":"rear-back","pbrMetallicRoughness":{"baseColorFactor":[.11,.13,.16,1],"metallicFactor":0,"roughnessFactor":.42}}],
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
        p,n,i=detail_mesh(part,center,side,min(segments,8),hollow=name.startswith("rear-lens-rim-"))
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
