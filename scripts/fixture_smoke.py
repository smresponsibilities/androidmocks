"""Check the real emulator screen, not renderer status alone."""
import re
import sys
from pathlib import Path
import xml.etree.ElementTree as ET


def tap(path):
    for node in ET.parse(path).iter("node"):
        if node.get("text") == "Open 3D fixture":
            x0, y0, x1, y1 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
            if x1 > x0 and y1 > y0:
                print((x0+x1)//2, (y0+y1)//2)
                return
    raise ValueError("Open 3D fixture button not visible")


def bounds(node):
    value = node.get("bounds", "")
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", value)
    if not match:
        raise ValueError(f"Malformed node bounds: {value!r}")
    x0, y0, x1, y1 = map(int, match.groups())
    if x1 <= x0 or y1 <= y0:
        raise ValueError("Empty node bounds")
    return x0, y0, x1, y1


def viewport_bounds(path):
    nodes = [n for n in ET.parse(path).iter("node")
             if n.get("package") == "com.androidmocks.app"
             and n.get("content-desc") == "Interactive synthetic 3D device"]
    if len(nodes) != 1:
        raise ValueError(f"Expected exactly one fixture viewport, found {len(nodes)}")
    return bounds(nodes[0])


def ready(path):
    viewport_bounds(path)
    if not any(n.get("package") == "com.androidmocks.app"
               and n.get("text") == "3D frame submitted"
               for n in ET.parse(path).iter("node")):
        raise ValueError("Fixture has not submitted a frame")


# Fresh isolated AVD, intentionally fail on guest native or Java crash, not
# merely the AndroidRuntime Java exception header. Avoid bare SIGSEGV mentions
# from normal diagnostics (e.g. installed signal handlers).
CRASH = re.compile(
    r"FATAL EXCEPTION|Fatal signal\s+\d+|"
    r"signal\s+(?:6|7|11)\s+\(SIG(?:ABRT|BUS|SEGV)\)|"
    r"Abort message:|\bbacktrace:\s*$", re.MULTILINE | re.IGNORECASE
)


def crashes(path):
    for line in Path(path).read_text(encoding="utf-8", errors="replace").splitlines():
        if CRASH.search(line):
            raise ValueError(f"Crash evidence in {path}: {line}")


def pixels(path, hierarchy):
    from PIL import Image
    with Image.open(path) as source:
        img = source.convert("RGB")
    x0, y0, x1, y1 = viewport_bounds(hierarchy)
    if x1 > img.width or y1 > img.height:
        raise ValueError(f"Viewport bounds exceed screenshot: {(x0, y0, x1, y1)}")
    img = img.crop((x0, y0, x1, y1))
    groups = {name: [0, 0, 0] for name in ("red", "green", "blue", "yellow")}
    for y in range(img.height):
        for x in range(img.width):
            r, g, b = img.getpixel((x, y))
            name = None
            if r > 60 and r > 1.35*g and r > 1.35*b:
                name = "red"
            elif g > 60 and g > 1.35*r and g > 1.35*b:
                name = "green"
            elif b > 60 and b > 1.35*r and b > 1.35*g:
                name = "blue"
            elif min(r, g) > 80 and min(r, g) > 1.45*b and max(r, g) < 1.45*min(r, g):
                name = "yellow"
            if name:
                v = groups[name]
                v[0] += 1
                v[1] += x
                v[2] += y
    for name, (count, _, _) in groups.items():
        if count < 150:
            raise ValueError(f"Missing visible fixture quadrant {name}: {count} pixels")
    centers = {k: (v[1]/v[0], v[2]/v[0]) for k, v in groups.items()}
    r, g, b, y = [centers[k] for k in ("red", "green", "blue", "yellow")]
    if not (r[0] < g[0] and b[0] < y[0] and r[1] < b[1] and g[1] < y[1]):
        raise ValueError(f"Unexpected screen orientation: {centers}")
    print("PASS: visible original GLB screen, four correctly oriented color regions", groups)

def demo_pixels(path, hierarchy):
    """Consumer launch must display the original cream/forest demo, not the RGBY fixture."""
    from PIL import Image
    with Image.open(path) as source:
        img = source.convert("RGB")
    x0, y0, x1, y1 = viewport_bounds(hierarchy)
    if x1 > img.width or y1 > img.height:
        raise ValueError("Viewport outside screenshot")
    img = img.crop((x0, y0, x1, y1)).resize((256, 256))
    paper = forest = 0
    for r, g, b in img.getdata():
        if r > 145 and g > 140 and b > 115 and r >= g >= b and r-b < 65:
            paper += 1
        if g > 45 and g > 1.22*r and g > 1.06*b:
            forest += 1
    if paper <= 120 or forest <= 80:
        raise ValueError(f"Field Notes not visible: paper={paper}, forest={forest}")
    print(f"PASS: Field Notes screen: paper={paper}, forest={forest}")


if __name__ == "__main__":
    {"tap": tap, "ready": ready, "crashes": crashes, "pixels": pixels, "demo_pixels": demo_pixels}[sys.argv[1]](*sys.argv[2:])
