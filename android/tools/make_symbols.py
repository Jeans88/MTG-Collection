#!/usr/bin/env python3
import json, os, re, urllib.request, xml.etree.ElementTree as ET

BASE = os.path.expanduser("~/workspace/magic-apk")
OUT = os.path.join(BASE, "app/src/main/res/drawable")
os.makedirs(OUT, exist_ok=True)
data = json.load(open(os.path.join(BASE, "tools/symbology.json")))["data"]

def resname(symbol):
    s = symbol.strip("{}").lower()
    s = s.replace("/", "_").replace("½", "half").replace("∞", "inf")
    s = re.sub(r"[^a-z0-9_]", "_", s)
    return "mana_" + s

def circle_path(cx, cy, r):
    return (f"M{cx-r},{cy} a{r},{r} 0 1,0 {2*r},0 a{r},{r} 0 1,0 {-2*r},0")

def ellipse_path(cx, cy, rx, ry):
    return (f"M{cx-rx},{cy} a{rx},{ry} 0 1,0 {2*rx},0 a{rx},{ry} 0 1,0 {-2*rx},0")

count = 0
for sym in data:
    symbol, uri = sym["symbol"], sym["svg_uri"]
    try:
        req = urllib.request.Request(uri, headers={"User-Agent": "MagicKartensammlung/1.0"})
        svg = urllib.request.urlopen(req, timeout=30).read().decode()
    except Exception as e:
        print("skip", symbol, e); continue
    root = ET.fromstring(svg)
    vb = root.get("viewBox", "0 0 100 100").split()
    w, h = float(vb[2]), float(vb[3])
    paths = []
    def walk(el, inherited_fill):
        fill = el.get("fill", inherited_fill)
        tag = el.tag.split("}")[-1]
        if tag == "path" and el.get("d"):
            paths.append((el.get("d"), fill))
        elif tag == "circle":
            paths.append((circle_path(float(el.get("cx", 0)), float(el.get("cy", 0)), float(el.get("r", 0))), fill))
        elif tag == "ellipse":
            paths.append((ellipse_path(float(el.get("cx", 0)), float(el.get("cy", 0)),
                                        float(el.get("rx", 0)), float(el.get("ry", 0))), fill))
        elif tag == "rect":
            x, y = float(el.get("x", 0)), float(el.get("y", 0))
            rw, rh = float(el.get("width", 0)), float(el.get("height", 0))
            paths.append((f"M{x},{y} h{rw} v{rh} h{-rw} Z", fill))
        elif tag in ("polygon", "polyline") and el.get("points"):
            pts = re.findall(r"-?[\d.]+", el.get("points"))
            d = "M" + " L".join(f"{pts[i]},{pts[i+1]}" for i in range(0, len(pts) - 1, 2)) + " Z"
            paths.append((d, fill))
        for c in el:
            walk(c, fill)
    walk(root, "#000000")
    if not paths:
        print("no paths", symbol); continue
    lines = ['<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    android:width="24dp" android:height="24dp"',
             f'    android:viewportWidth="{w:g}" android:viewportHeight="{h:g}">']
    for d, fill in paths:
        if not fill or fill == "none":
            fill = "#0D0F0F"
        if len(fill) == 4:  # #RGB
            fill = "#" + "".join(c * 2 for c in fill[1:])
        d = d.replace('"', "").replace("\n", " ")
        lines.append(f'    <path android:fillColor="{fill}" android:pathData="{d}"/>')
    lines.append("</vector>")
    with open(os.path.join(OUT, resname(symbol) + ".xml"), "w") as f:
        f.write("\n".join(lines))
    count += 1
print("wrote", count, "symbol drawables")
