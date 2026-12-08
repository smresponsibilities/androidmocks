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


def control_bounds(path, label):
    """Find one enabled clickable control by exact text or accessibility label."""
    root = ET.parse(path)
    parents = {child: node for node in root.iter() for child in node}
    matches = set()
    for node in root.iter("node"):
        if node.get("package") != "com.androidmocks.app":
            continue
        if label not in (node.get("text"), node.get("content-desc")):
            continue
        current = node
        while current is not None and current.tag == "node":
            if (current.get("package") == "com.androidmocks.app"
                    and current.get("clickable") == "true"
                    and current.get("enabled") == "true"):
                matches.add(bounds(current))
                break
            current = parents.get(current)
    if len(matches) != 1:
        raise ValueError(f"Expected one enabled {label!r} control, found {len(matches)}")
    return next(iter(matches))


def control_center(path, label):
    x0, y0, x1, y1 = control_bounds(path, label)
    return (x0+x1)//2, (y0+y1)//2


def large_text_layout(hierarchy, density, width, height):
    density, width, height = map(int, (density, width, height))
    if min(density, width, height) <= 0:
        raise ValueError("Invalid guest display metrics")
    minimum = 48 * density / 160
    actions = control_bounds(hierarchy, "Actions")
    export = control_bounds(hierarchy, "Export")
    viewport = viewport_bounds(hierarchy)
    for label, (x0, y0, x1, y1) in (("Actions", actions), ("Export", export)):
        if x1 > width or y1 > height or min(x1-x0, y1-y0) + 1 < minimum:
            raise ValueError(f"{label} is clipped or below 48dp: {(x0,y0,x1,y1)}")
    if min(actions[2], export[2]) > max(actions[0], export[0]) and min(actions[3], export[3]) > max(actions[1], export[1]):
        raise ValueError("Primary controls overlap")
    if viewport[2] > width or viewport[3] > height or viewport[3]-viewport[1] < minimum:
        raise ValueError("Viewport is clipped or too small")
    print("PASS: large-text primary controls and viewport fit the guest display")


def export_footer_layout(hierarchy, density, width, height, save_label="Save PNG"):
    density, width, height = map(int, (density, width, height))
    if min(density, width, height) <= 0:
        raise ValueError("Invalid guest display metrics")
    minimum = 48 * density / 160
    save = control_bounds(hierarchy, save_label)
    gallery = control_bounds(hierarchy, "Gallery")
    for label, (x0, y0, x1, y1) in ((save_label, save), ("Gallery", gallery)):
        if x1 > width or y1 > height or min(x1-x0, y1-y0) + 1 < minimum:
            raise ValueError(f"{label} is clipped or below 48dp: {(x0,y0,x1,y1)}")
    if min(save[2], gallery[2]) > max(save[0], gallery[0]) and min(save[3], gallery[3]) > max(save[1], gallery[1]):
        raise ValueError("Export footer controls overlap")
    print("PASS: Save and Gallery visible without scrolling, 48dp minimum")


def tap_control(path, label):
    print(*control_center(path, label))


# Production Journal.prepare appends its own canonical UUID to the original
# timestamped export filename; exact consumer still names only.
RELEASE_PNG = re.compile(r"AndroidMocks-[0-9]+-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.png")

def release_names(path):
    for name in sorted(set(Path(path).read_text().splitlines())):
        if RELEASE_PNG.fullmatch(name):
            print(name)


def verify_release_png(path):
    from PIL import Image
    with Image.open(path) as image:
        if image.format != "PNG" or image.mode != "RGBA":
            raise ValueError("Expected transparent RGBA PNG")
        image.load()
        if image.size != (640, 640):
            raise ValueError(f"Unexpected still dimensions: {image.size}")
        alpha = image.getchannel("A")
        if alpha.getextrema() != (0, 255):
            raise ValueError("Export lacks fully transparent and opaque pixels")
        if not all(alpha.getpixel(p) == 0 for p in (
            (0, 0), (image.width-1, 0), (0, image.height-1),
            (image.width-1, image.height-1)
        )):
            raise ValueError("Transparent corners not preserved")
    print("PASS: minified release produced a decoded transparent 640px PNG")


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
    {"tap": tap, "ready": ready, "crashes": crashes, "pixels": pixels, "demo_pixels": demo_pixels, "tap_control": tap_control, "release_png": verify_release_png, "release_names": release_names, "export_footer_layout": export_footer_layout, "large_text_layout": large_text_layout}[sys.argv[1]](*sys.argv[2:])
