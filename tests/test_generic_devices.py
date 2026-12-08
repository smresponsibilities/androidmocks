import collections
import json
import math
import struct
import unittest
from scripts.generate_generic_devices import Device, PRESETS, make_glb, enclosure, screen


def unpack(data):
    magic,version,total=struct.unpack_from("<4sII",data)
    assert (magic,version,total)==(b"glTF",2,len(data))
    n,tag=struct.unpack_from("<I4s",data,12)
    assert tag==b"JSON"
    doc=json.loads(data[20:20+n])
    size,tag=struct.unpack_from("<I4s",data,20+n)
    assert tag==b"BIN\0"
    binary=data[28+n:]
    assert size==len(binary)==doc["buffers"][0]["byteLength"]
    return doc,binary


def values(doc,binary,index):
    a=doc["accessors"][index]
    v=doc["bufferViews"][a["bufferView"]]
    fmt="<"+{5126:"f",5123:"H"}[a["componentType"]]*{"VEC3":3,"VEC2":2,"SCALAR":1}[a["type"]]
    assert v["byteLength"]==a["count"]*struct.calcsize(fmt)
    return list(struct.iter_unpack(fmt,binary[v["byteOffset"]:v["byteOffset"]+v["byteLength"]]))


class GenericDeviceTest(unittest.TestCase):
    def test_all_nine_are_deterministic_embedded_bounded(self):
        hashes=set()
        for device in PRESETS.values():
            for n in (4,12,24):
                raw=make_glb(device,n)
                self.assertEqual(raw,make_glb(device,n))
                hashes.add(raw)
                self.assertLess(len(raw),200000)
                doc,binary=unpack(raw)
                names=[x["name"] for x in doc["nodes"]]
                self.assertEqual(["enclosure","screen"],names[:2])
                self.assertEqual(len(names),len(set(names)))
                self.assertEqual(list(range(len(names))),doc["scenes"][0]["nodes"])
                self.assertNotIn("uri",doc["buffers"][0])
                self.assertNotIn("uri",doc["images"][0])
                for v in doc["bufferViews"]:
                    self.assertEqual(v["byteOffset"]%4,0)
                    self.assertGreater(v["byteLength"],0)
                    self.assertLessEqual(v["byteOffset"]+v["byteLength"],len(binary))
        self.assertEqual(9,len(hashes))

    def test_closed_oriented_enclosure_and_unit_normals(self):
        for d in PRESETS.values():
            for n in (4,12,24):
                doc,binary=unpack(make_glb(d,n))
                p=doc["meshes"][0]["primitives"][0]
                pos=values(doc,binary,p["attributes"]["POSITION"])
                norm=values(doc,binary,p["attributes"]["NORMAL"])
                parts=doc["meshes"][0]["primitives"]
                self.assertEqual([0,5,6],[q["material"] for q in parts])
                self.assertTrue(all(q["attributes"]==p["attributes"] for q in parts))
                indices=[x[0] for q in parts for x in values(doc,binary,q["indices"])]
                edges=collections.Counter()
                directed=collections.Counter()
                self.assertEqual(len(pos),len(norm))
                for v in norm:
                    self.assertAlmostEqual(sum(x*x for x in v),1,places=6)
                for a,b,c in zip(indices[::3],indices[1::3],indices[2::3]):
                    self.assertTrue(all(0<=i<len(pos) for i in (a,b,c)))
                    u=[pos[b][i]-pos[a][i] for i in range(3)]
                    v=[pos[c][i]-pos[a][i] for i in range(3)]
                    cross=(u[1]*v[2]-u[2]*v[1],u[2]*v[0]-u[0]*v[2],u[0]*v[1]-u[1]*v[0])
                    for i in (a,b,c):
                        self.assertGreater(sum(x*y for x,y in zip(cross,norm[i])),0)
                    for x,y in ((a,b),(b,c),(c,a)):
                        edges[tuple(sorted((x,y)))]+=1
                        directed[x,y]+=1
                self.assertTrue(all(n==2 for n in edges.values()))
                self.assertTrue(all(n==1 and directed[y,x]==1 for (x,y),n in directed.items()))
                self.assertEqual(2,len(pos)-len(edges)+len(indices)//3)
                for axis,expected in enumerate((d.width,d.height,d.thickness)):
                    self.assertAlmostEqual(max(v[axis] for v in pos)-min(v[axis] for v in pos),expected,places=7)

    def test_rounded_screen_uv_material_and_dimensions(self):
        for d in PRESETS.values():
            doc,binary=unpack(make_glb(d))
            p=doc["meshes"][1]["primitives"][0]
            pos=values(doc,binary,p["attributes"]["POSITION"])
            uv=values(doc,binary,p["attributes"]["TEXCOORD_0"])
            w,h=d.width-2*d.bezel,d.height-2*d.bezel
            self.assertIn("KHR_materials_unlit",doc["materials"][p["material"]]["extensions"])
            self.assertNotEqual(p["material"],doc["meshes"][0]["primitives"][0]["material"])
            for (x,y,z),(u,v) in zip(pos,uv):
                self.assertAlmostEqual(z,d.thickness/2+.00015,places=7)
                self.assertAlmostEqual(u,x/w+.5,places=6)
                self.assertAlmostEqual(v,.5-y/h,places=6)
                self.assertTrue(0<=u<=1 and 0<=v<=1)

    def test_rear_clearcoat_is_isolated_at_every_lod(self):
        for device in PRESETS.values():
            for segments in (4,12,24):
                doc,_=unpack(make_glb(device,segments))
                self.assertIn("KHR_materials_clearcoat",doc["extensionsUsed"])
                coated=[m for m in doc["materials"]
                        if "KHR_materials_clearcoat" in m.get("extensions",{})]
                self.assertEqual(["rear-back"],[m["name"] for m in coated])
                self.assertEqual({"clearcoatFactor":.65,"clearcoatRoughnessFactor":.13},
                                 coated[0]["extensions"]["KHR_materials_clearcoat"])
                self.assertEqual(0,coated[0]["pbrMetallicRoughness"]["metallicFactor"])
                self.assertEqual(.32,coated[0]["pbrMetallicRoughness"]["roughnessFactor"])
                self.assertEqual({"KHR_materials_unlit":{}},doc["materials"][1]["extensions"])
                self.assertEqual([0,5,6],[p["material"] for p in doc["meshes"][0]["primitives"]])

    def test_original_detail_geometry_and_materials(self):
        for name,d in PRESETS.items():
            doc,binary=unpack(make_glb(d,24))
            meshes={m["name"]:m["primitives"][0] for m in doc["meshes"]}
            lenses={"phone":5,"tablet":1,"slab":3}[name]
            rear=next(m for m in doc["materials"] if m["name"]=="rear-back")
            self.assertEqual(.32,rear["pbrMetallicRoughness"]["roughnessFactor"])
            self.assertEqual(0,rear["pbrMetallicRoughness"]["metallicFactor"])
            glass=next(m for m in doc["materials"] if m["name"]=="lens-glass")["pbrMetallicRoughness"]
            self.assertEqual(.065,glass["roughnessFactor"])
            self.assertEqual(0,glass["metallicFactor"])
            self.assertIn("front-selfie-glass",meshes)
            self.assertIn("front-selfie-surround",meshes)
            self.assertIn("rear-flash",meshes)
            if name=="phone":
                self.assertNotIn("rear-camera-plate",meshes)
            if name=="slab":
                self.assertIn("rear-camera-visor",meshes)
                self.assertIn("rear-visor-window",meshes)
            if name!="tablet":
                for detail in ("front-earpiece","bottom-usbc","side-antenna-1","side-antenna-2"):
                    self.assertIn(detail,meshes)
            self.assertEqual(lenses,sum(key.startswith("rear-lens-rim-") for key in meshes))
            self.assertEqual(lenses,sum(key.startswith("rear-lens-glass-") for key in meshes))
            for key,p in meshes.items():
                if key in ("enclosure","screen","screen-glare"):
                    continue
                pos=values(doc,binary,p["attributes"]["POSITION"])
                norm=values(doc,binary,p["attributes"]["NORMAL"])
                indices=[x[0] for x in values(doc,binary,p["indices"])]
                self.assertTrue(all(math.isfinite(v) for xyz in pos for v in xyz))
                self.assertTrue(all(0<=i<len(pos) for i in indices))
                self.assertTrue(all(abs(sum(v*v for v in xyz)-1)<1e-6 for xyz in norm))
                for a,b,c in zip(indices[::3],indices[1::3],indices[2::3]):
                    u=[pos[b][i]-pos[a][i] for i in range(3)]
                    v=[pos[c][i]-pos[a][i] for i in range(3)]
                    cross=(u[1]*v[2]-u[2]*v[1],u[2]*v[0]-u[0]*v[2],u[0]*v[1]-u[1]*v[0])
                    self.assertGreater(sum(x*y for x,y in zip(cross,norm[a])),0)
                self.assertIn(p["material"],(2,3,4,7))
                if key.startswith("rear-"):
                    self.assertLess(min(z for x,y,z in pos),-d.thickness/2)
                    self.assertLess(max(abs(x) for x,y,z in pos),d.width/2)
                    self.assertLess(max(abs(y) for x,y,z in pos),d.height/2)
                elif key.startswith("side-"):
                    self.assertGreater(max(x for x,y,z in pos),d.width/2)
                    self.assertLess(max(abs(z) for x,y,z in pos),d.thickness/2)
                elif key.startswith("front-"):
                    self.assertGreater(max(z for x,y,z in pos),d.thickness/2)
                    self.assertLess(max(abs(x) for x,y,z in pos),d.width/2)
                    self.assertLess(max(abs(y) for x,y,z in pos),d.height/2)
                elif key.startswith("bottom-"):
                    self.assertLess(min(y for x,y,z in pos),-d.height/2)
                    self.assertLess(max(abs(z) for x,y,z in pos),d.thickness/2)
                else:
                    self.fail(f"Unclassified detail {key}")
            self.assertEqual(1,meshes["screen"]["material"])
            self.assertEqual(9987,doc["samplers"][0]["minFilter"])
            for j in range(1,lenses+1):
                rim=meshes[f"rear-lens-rim-{j}"]
                glass=meshes[f"rear-lens-glass-{j}"]
                rp=values(doc,binary,rim["attributes"]["POSITION"])
                gp=values(doc,binary,glass["attributes"]["POSITION"])
                self.assertAlmostEqual(min(z for _,_,z in gp)-min(z for _,_,z in rp),.000235,places=7)
                # Center ray must miss every rim triangle: no cap can hide the glass.
                cx=(min(x for x,_,_ in rp)+max(x for x,_,_ in rp))/2
                cy=(min(y for _,y,_ in rp)+max(y for _,y,_ in rp))/2
                ids=[x[0] for x in values(doc,binary,rim["indices"])]
                for a,b,c in zip(ids[::3],ids[1::3],ids[2::3]):
                    xyz=[rp[k] for k in (a,b,c)]
                    signs=[(q[0]-p[0])*(cy-p[1])-(q[1]-p[1])*(cx-p[0])
                           for p,q in zip(xyz,xyz[1:]+xyz[:1])]
                    self.assertFalse(min(signs)>1e-12 or max(signs)<-1e-12)


    def test_glare_is_separate_bounded_front_surface(self):
        for d in PRESETS.values():
            for lod in (4,12,24):
                doc,binary=unpack(make_glb(d,lod))
                meshes={m["name"]:m["primitives"][0] for m in doc["meshes"]}
                original=meshes["screen"]
                glare=meshes["screen-glare"]
                material=doc["materials"][glare["material"]]
                self.assertNotEqual(original["material"],glare["material"])
                self.assertEqual("BLEND",material["alphaMode"])
                self.assertNotIn("extensions",material)
                self.assertGreater(material["pbrMetallicRoughness"]["baseColorFactor"][3],0)
                self.assertLess(material["pbrMetallicRoughness"]["baseColorFactor"][3],1)
                p=values(doc,binary,original["attributes"]["POSITION"])
                q=values(doc,binary,glare["attributes"]["POSITION"])
                self.assertEqual(len(p),len(q))
                for (x,y,z),(xx,yy,zz) in zip(p,q):
                    self.assertEqual((x,y),(xx,yy))
                    self.assertAlmostEqual(zz-z,.00020,places=7)
                self.assertEqual(values(doc,binary,original["indices"]),values(doc,binary,glare["indices"]))
                self.assertTrue(all(k==(0.,0.,1.) for k in values(doc,binary,glare["attributes"]["NORMAL"])))

    def test_recess_and_optical_materials_at_every_lod(self):
        for name,d in PRESETS.items():
            for lod in (4,12,24):
                with self.subTest(device=name,lod=lod):
                    doc,binary=unpack(make_glb(d,lod))
                    mats={m["name"]:m["pbrMetallicRoughness"] for m in doc["materials"]}
                    self.assertEqual(.22,mats["enclosure"]["roughnessFactor"])
                    self.assertEqual(.19,mats["machined-detail"]["roughnessFactor"])
                    self.assertEqual(.065,mats["lens-glass"]["roughnessFactor"])
                    self.assertEqual([.018,.028,.050,1],mats["lens-glass"]["baseColorFactor"])
                    meshes={m["name"]:m["primitives"][0] for m in doc["meshes"]}
                    for key,rim in meshes.items():
                        if not key.startswith("rear-lens-rim-"):
                            continue
                        glass=meshes[key.replace("-rim-","-glass-")]
                        rp=values(doc,binary,rim["attributes"]["POSITION"])
                        gp=values(doc,binary,glass["attributes"]["POSITION"])
                        recess=min(z for _,_,z in gp)-min(z for _,_,z in rp)
                        self.assertAlmostEqual(.000235,recess,places=7)
                        # The glass is still outside the backing, with positive
                        # clearance from the rim's outward face; no buried lens.
                        self.assertLess(min(z for _,_,z in gp),-d.thickness/2)
                        self.assertGreater(recess,0)
                        self.assertLess(recess,max(z for _,_,z in rp)-min(z for _,_,z in rp))

    def test_lod_monotonic(self):
        for d in PRESETS.values():
            counts=[len(enclosure(d,n)[0]) for n in (4,12,24)]
            self.assertLess(counts[0],counts[1])
            self.assertLess(counts[1],counts[2])

    def test_invalid_dimensions_and_segments(self):
        for args in [(math.nan,.15,.008,.01,.001,.003),(.07,.15,.008,.01,.005,.006),
                     (.07,.15,.008,.04,.001,.003),(.07,.15,.008,.01,.003,.002)]:
            with self.assertRaises(ValueError):
                Device(*args)
        for n in (0,3,33,4.5,True):
            with self.assertRaises(ValueError):
                make_glb(PRESETS["phone"],n)

    def test_flagship_dimensions_and_camera_bounds(self):
        expected={"phone":(.0776,.1628,.0082,.0045,.0015,.094),
                  "slab":(.072,.1528,.0085,.0105,.0017,.09),
                  "tablet":(.178,.246,.0058,.013,.0058,.16)}
        for name,d in PRESETS.items():
            w,h,z,r,b,radius=expected[name]
            self.assertEqual((d.width,d.height,d.thickness,d.radius,d.bezel),(w,h,z,r,b))
            doc,binary=unpack(make_glb(d,24))
            for mesh in doc["meshes"]:
                for p in mesh["primitives"]:
                    for point in values(doc,binary,p["attributes"]["POSITION"]):
                        self.assertLess(math.sqrt(sum(v*v for v in point)),radius)

    def test_selfie_optics_are_planar_and_near_screen(self):
        for d in PRESETS.values():
            doc,binary=unpack(make_glb(d,24))
            for mesh in doc["meshes"]:
                if mesh["name"].startswith("front-selfie-"):
                    p=mesh["primitives"][0]
                    for _,_,z in values(doc,binary,p["attributes"]["POSITION"]):
                        self.assertAlmostEqual(z-d.thickness/2-.00015,.00007,places=7)
