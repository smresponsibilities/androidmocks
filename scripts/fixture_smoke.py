"""Check the real emulator screen, not renderer status alone."""
import re
import sys
import xml.etree.ElementTree as ET


def tap(path):
    for node in ET.parse(path).iter("node"):
        if node.get("text") == "Open 3D fixture":
            x0, y0, x1, y1 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
            if x1 > x0 and y1 > y0:
                print((x0+x1)//2, (y0+y1)//2)
                return
    raise ValueError("Open 3D fixture button not visible")


def pixels(path):
    from PIL import Image
    img = Image.open(path).convert("RGB")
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


if __name__ == "__main__":
    {"tap": tap, "pixels": pixels}[sys.argv[1]](sys.argv[2])
