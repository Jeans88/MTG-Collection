#!/usr/bin/env python3
"""Render the real MTG Collection symbols to PNGs embedded in the exe.

Sources in assets/symbol-sources/ are the exact Android vector
drawables of the APK: mana_*.xml generated from Scryfall's official
symbology SVGs (https://svgs.scryfall.io/card-symbols/<X>.svg, see
android/tools/make_symbols.py) and type_*.xml, the gold type emblems
of web/APK (paw, bolt, moon+star, gear, sparkles, genuine
Planeswalker symbol, mountain, shield, gem). Nothing is redrawn by
hand here: the vector paths are rasterised as-is (even-odd fill,
supersampled), so the Windows client shows the same symbols as
web/APK. The multicolour symbol has no Scryfall glyph; it is
composed from the five real mana symbols in a ring.

Run: python3 tools/make_symbols.py   (needs Pillow + numpy)
Output: assets/symbols/*.png, embedded via include_bytes!.
"""
import math
import os
import re
import xml.etree.ElementTree as ET

import numpy as np
from PIL import Image

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(BASE, "assets", "symbol-sources")
OUT = os.path.join(BASE, "assets", "symbols")
SIZE = 256          # final PNG size
SS = 3              # supersampling factor
ANDROID = "{http://schemas.android.com/apk/res/android}"

TOKEN = re.compile(r"([MLHVCSTQAZmlhvcstqaz])|(-?\d*\.?\d+(?:[eE][-+]?\d+)?)")


def parse_path(d):
    """SVG/Android path -> list of subpaths (lists of points)."""
    tokens = [(m.group(1), m.group(2)) for m in TOKEN.finditer(d)]
    i = 0
    cmd = None
    cur = (0.0, 0.0)
    start = (0.0, 0.0)
    prev_ctrl = None
    subpaths = []
    poly = None

    def nums(n):
        nonlocal i
        out = []
        for _ in range(n):
            while i < len(tokens) and tokens[i][0] is not None:
                i += 1
            out.append(float(tokens[i][1]))
            i += 1
        return out

    def has_num():
        return i < len(tokens) and tokens[i][0] is None

    def line_to(p):
        nonlocal cur
        poly.append(p)
        cur = p

    def cubic(p1, p2, p3):
        nonlocal cur, prev_ctrl
        p0 = cur
        steps = 48
        for s in range(1, steps + 1):
            t = s / steps
            mt = 1 - t
            x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
            y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
            poly.append((x, y))
        prev_ctrl = p2
        cur = p3

    def quad(p1, p2):
        nonlocal cur, prev_ctrl
        p0 = cur
        steps = 36
        for s in range(1, steps + 1):
            t = s / steps
            mt = 1 - t
            x = mt**2 * p0[0] + 2 * mt * t * p1[0] + t**2 * p2[0]
            y = mt**2 * p0[1] + 2 * mt * t * p1[1] + t**2 * p2[1]
            poly.append((x, y))
        prev_ctrl = p1
        cur = p2

    def arc(rx, ry, rot, large, sweep, p):
        nonlocal cur
        # Endpoint -> centre parametrisation (SVG spec F.6.5).
        x1, y1 = cur
        x2, y2 = p
        rx, ry = abs(rx), abs(ry)
        if rx == 0 or ry == 0 or (x1 == x2 and y1 == y2):
            line_to(p)
            return
        phi = math.radians(rot % 360.0)
        cos_p, sin_p = math.cos(phi), math.sin(phi)
        dx, dy = (x1 - x2) / 2.0, (y1 - y2) / 2.0
        x1p = cos_p * dx + sin_p * dy
        y1p = -sin_p * dx + cos_p * dy
        lam = x1p**2 / rx**2 + y1p**2 / ry**2
        if lam > 1:
            rx *= math.sqrt(lam)
            ry *= math.sqrt(lam)
        num = rx**2 * ry**2 - rx**2 * y1p**2 - ry**2 * x1p**2
        den = rx**2 * y1p**2 + ry**2 * x1p**2
        co = math.sqrt(max(0.0, num / den)) if den else 0.0
        if large == sweep:
            co = -co
        cxp = co * rx * y1p / ry
        cyp = -co * ry * x1p / rx
        cx = cos_p * cxp - sin_p * cyp + (x1 + x2) / 2.0
        cy = sin_p * cxp + cos_p * cyp + (y1 + y2) / 2.0

        def angle(ux, uy, vx, vy):
            dot = ux * vx + uy * vy
            length = math.hypot(ux, uy) * math.hypot(vx, vy)
            a = math.acos(max(-1.0, min(1.0, dot / length))) if length else 0.0
            return -a if ux * vy - uy * vx < 0 else a

        theta = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        delta = angle((x1p - cxp) / rx, (y1p - cyp) / ry,
                      (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if not sweep and delta > 0:
            delta -= 2 * math.pi
        elif sweep and delta < 0:
            delta += 2 * math.pi
        steps = max(12, int(abs(delta) / (math.pi / 36)))
        for s in range(1, steps + 1):
            t = theta + delta * s / steps
            ex, ey = rx * math.cos(t), ry * math.sin(t)
            poly.append((cos_p * ex - sin_p * ey + cx,
                         sin_p * ex + cos_p * ey + cy))
        cur = p

    while i < len(tokens):
        if tokens[i][0] is not None:
            cmd = tokens[i][0]
            i += 1
            if cmd in "Zz":
                if poly:
                    poly.append(start)
                    subpaths.append(poly)
                    poly = None
                cur = start
                continue
        if cmd is None:
            break
        rel = cmd.islower()
        c = cmd.upper()
        if c == "M":
            x, y = nums(2)
            if rel:
                x, y = cur[0] + x, cur[1] + y
            if poly:
                subpaths.append(poly)
            poly = [(x, y)]
            cur = start = (x, y)
            cmd = "l" if rel else "L"
            prev_ctrl = None
        elif c == "L":
            x, y = nums(2)
            if rel:
                x, y = cur[0] + x, cur[1] + y
            line_to((x, y))
            prev_ctrl = None
        elif c == "H":
            (x,) = nums(1)
            line_to(((cur[0] + x) if rel else x, cur[1]))
            prev_ctrl = None
        elif c == "V":
            (y,) = nums(1)
            line_to((cur[0], (cur[1] + y) if rel else y))
            prev_ctrl = None
        elif c == "C":
            v = nums(6)
            pts = [(v[0], v[1]), (v[2], v[3]), (v[4], v[5])]
            if rel:
                pts = [(cur[0] + x, cur[1] + y) for x, y in pts]
            cubic(*pts)
        elif c == "S":
            v = nums(4)
            pts = [(v[0], v[1]), (v[2], v[3])]
            if rel:
                pts = [(cur[0] + x, cur[1] + y) for x, y in pts]
            p1 = (2 * cur[0] - prev_ctrl[0], 2 * cur[1] - prev_ctrl[1]) \
                if prev_ctrl else cur
            cubic(p1, pts[0], pts[1])
        elif c == "Q":
            v = nums(4)
            pts = [(v[0], v[1]), (v[2], v[3])]
            if rel:
                pts = [(cur[0] + x, cur[1] + y) for x, y in pts]
            quad(*pts)
        elif c == "T":
            v = nums(2)
            p2 = (cur[0] + v[0], cur[1] + v[1]) if rel else (v[0], v[1])
            p1 = (2 * cur[0] - prev_ctrl[0], 2 * cur[1] - prev_ctrl[1]) \
                if prev_ctrl else cur
            quad(p1, p2)
        elif c == "A":
            v = nums(7)
            p = (cur[0] + v[5], cur[1] + v[6]) if rel else (v[5], v[6])
            arc(v[0], v[1], v[2], v[3] != 0, v[4] != 0, p)
            prev_ctrl = None
        else:
            break
        if not has_num() and i < len(tokens) and tokens[i][0] is None:
            continue
    if poly:
        subpaths.append(poly)
    return subpaths


def fill_mask(subpaths, w, h):
    """Even-odd scanline fill -> boolean mask (h, w)."""
    mask = np.zeros((h, w), dtype=bool)
    edges = []
    for poly in subpaths:
        for (x1, y1), (x2, y2) in zip(poly, poly[1:] + poly[:1]):
            if y1 != y2:
                edges.append((x1, y1, x2, y2))
    if not edges:
        return mask
    edges = np.array(edges, dtype=np.float64)
    for row in range(h):
        y = row + 0.5
        sel = ((edges[:, 1] <= y) & (edges[:, 3] > y)) | \
              ((edges[:, 3] <= y) & (edges[:, 1] > y))
        e = edges[sel]
        if len(e) == 0:
            continue
        xs = e[:, 0] + (y - e[:, 1]) * (e[:, 2] - e[:, 0]) / (e[:, 3] - e[:, 1])
        xs.sort()
        for a, b in zip(xs[0::2], xs[1::2]):
            lo = max(0, int(math.ceil(a - 0.5)))
            hi = min(w - 1, int(math.floor(b - 0.5)))
            if hi >= lo:
                mask[row, lo:hi + 1] = True
    return mask


def hex_rgba(s):
    s = (s or "#000000").lstrip("#")
    if len(s) == 3:
        s = "".join(c * 2 for c in s)
    if len(s) == 8:  # AARRGGBB (Android)
        return tuple(int(s[i:i + 2], 16) for i in (2, 4, 6, 0))
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4)) + (255,)


def render(xml_path):
    root = ET.parse(xml_path).getroot()
    vw = float(root.get(ANDROID + "viewportWidth", 24))
    vh = float(root.get(ANDROID + "viewportHeight", 24))
    big = SIZE * SS
    scale = big / max(vw, vh)
    ox = (big - vw * scale) / 2.0
    oy = (big - vh * scale) / 2.0
    canvas = np.zeros((big, big, 4), dtype=np.float64)

    def walk(el, transform):
        tag = el.tag.split("}")[-1]
        if tag == "group":
            rot = float(el.get(ANDROID + "rotation", 0))
            px = float(el.get(ANDROID + "pivotX", 0))
            py = float(el.get(ANDROID + "pivotY", 0))
            a = math.radians(rot)
            cos_a, sin_a = math.cos(a), math.sin(a)

            def grouped(p, t=transform):
                x, y = p[0] - px, p[1] - py
                return t((px + x * cos_a - y * sin_a,
                          py + x * sin_a + y * cos_a))
            for child in el:
                walk(child, grouped)
            return
        if tag == "path":
            d = el.get(ANDROID + "pathData", "")
            color = hex_rgba(el.get(ANDROID + "fillColor", "#000000"))
            subpaths = []
            for poly in parse_path(d):
                subpaths.append([
                    (ox + transform(p)[0] * scale,
                     oy + transform(p)[1] * scale) for p in poly
                ])
            mask = fill_mask(subpaths, big, big)
            if mask.any():
                src = np.array(color, dtype=np.float64) / 255.0
                dst_a = canvas[:, :, 3]
                out_a = src[3] + dst_a * (1 - src[3])
                for ch in range(3):
                    canvas[:, :, ch] = np.where(
                        mask,
                        (src[ch] * src[3] +
                         canvas[:, :, ch] * dst_a * (1 - src[3])) /
                        np.maximum(out_a, 1e-9),
                        canvas[:, :, ch])
                canvas[:, :, 3] = np.where(mask, out_a, dst_a)
        for child in el:
            if tag != "group":
                walk(child, transform)

    walk(root, lambda p: p)
    img = Image.fromarray((np.clip(canvas, 0, 1) * 255).astype(np.uint8), "RGBA")
    return img.resize((SIZE, SIZE), Image.LANCZOS)


def main():
    os.makedirs(OUT, exist_ok=True)
    names = ["mana_w", "mana_u", "mana_b", "mana_r", "mana_g", "mana_c",
             "type_creature", "type_instant", "type_sorcery",
             "type_artifact", "type_enchantment", "type_planeswalker",
             "type_land", "type_battle", "type_other"]
    rendered = {}
    for name in names:
        img = render(os.path.join(SRC, name + ".xml"))
        img.save(os.path.join(OUT, name + ".png"))
        rendered[name] = img
        alpha = np.array(img)[:, :, 3]
        print(name, "coverage %.3f" % (alpha > 16).mean())
    # Multicolour: the five real mana symbols in a ring on a gold disc.
    multi = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    from PIL import ImageDraw
    draw = ImageDraw.Draw(multi)
    draw.ellipse([2, 2, SIZE - 3, SIZE - 3], fill=(232, 190, 96, 255))
    small = int(SIZE * 0.42)
    for i, name in enumerate(["mana_w", "mana_u", "mana_b", "mana_r", "mana_g"]):
        a = -math.pi / 2 + i * 2 * math.pi / 5
        cx = SIZE / 2 + math.cos(a) * SIZE * 0.27
        cy = SIZE / 2 + math.sin(a) * SIZE * 0.27
        icon = rendered[name].resize((small, small), Image.LANCZOS)
        multi.alpha_composite(icon, (int(cx - small / 2), int(cy - small / 2)))
    multi.save(os.path.join(OUT, "mana_m.png"))
    print("mana_m composed from the five real mana symbols")


if __name__ == "__main__":
    main()
    # Then the web version's coloured Lucide type emblems and
    # gear overwrite the gold type emblems above (same file
    # names), so the release workflow only needs this one call.
    from make_type_icons import main as make_type_icons
    make_type_icons()
