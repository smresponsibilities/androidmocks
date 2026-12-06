"""Match bundled high-LOD assets with generated original candidate manifest."""
import hashlib
import json
import sys
import zipfile
from scripts.generate_generic_devices import PRESETS, make_glb
from scripts.generate_studio_probe import FILENAME, make_probe

with zipfile.ZipFile(sys.argv[1]) as z:
    manifest=json.loads(z.read("assets/manifest.json"))
    assert z.read("assets/"+FILENAME)==make_probe()
    assert len(manifest)==3
    assert {r["name"] for r in manifest}==set(PRESETS)
    for r in manifest:
        name=r["name"]
        assert r["file"]==f"{name}-high.glb" and r["lod"]=="high"
        data=z.read("assets/"+r["file"])
        assert data==make_glb(PRESETS[name],24)
        assert len(data)==r["bytes"] and hashlib.sha256(data).hexdigest()==r["sha256"]
print("Three deterministic high-LOD original models match packaged manifest")
