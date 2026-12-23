#!/usr/bin/env python3
"""Render the web app's coloured type emblems to PNGs for the exe.

The web version (client/src/App.tsx, CARD_TYPE_EMBLEM) uses Lucide
icons (lucide-react v0.469.0, ISC licence) with one colour per card
type: PawPrint green, Zap yellow, WandSparkles violet, Cog sand,
MoonStar blue, Orbit gold, Swords red, Mountain green, Users pink,
plus the Settings gear. The exact Lucide path data is embedded below
and rasterised as strokes (strokeWidth 2.3 on a 24 viewBox, round
caps/joins, supersampled) in the exact web colours, so the Windows
client shows the same symbols as web/APK instead of the old
all-gold filled emblems. Nothing is redrawn by hand.

Run: python3 tools/make_type_icons.py   (needs Pillow)
Output: assets/symbols/type_*.png + gear.png, embedded via
include_bytes!. Reuses the SVG path parser of make_symbols.py.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from make_symbols import parse_path  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(BASE, "assets", "symbols")
SIZE = 256
SS = 4
STROKE = 2.3  # web filter icons: strokeWidth 2.3

# (file, web colour, Lucide elements: ("path", d) / ("circle", cx, cy, r)
#  / ("line", x1, y1, x2, y2) / ("polyline", [(x, y), ...]))
ICONS = [
    ("type_creature", "#86efac", [  # PawPrint
        ("circle", 11, 4, 2), ("circle", 18, 8, 2), ("circle", 20, 16, 2),
        ("path", "M9 10a5 5 0 0 1 5 5v3.5a3.5 3.5 0 0 1-6.84 1.045Q6.52 17.48 4.46 16.84A3.5 3.5 0 0 1 5.5 10Z"),
    ]),
    ("type_instant", "#fde047", [  # Zap
        ("path", "M4 14a1 1 0 0 1-.78-1.63l9.9-10.2a.5.5 0 0 1 .86.46l-1.92 6.02A1 1 0 0 0 13 10h7a1 1 0 0 1 .78 1.63l-9.9 10.2a.5.5 0 0 1-.86-.46l1.92-6.02A1 1 0 0 0 11 14z"),
    ]),
    ("type_sorcery", "#c4b5fd", [  # WandSparkles
        ("path", "m21.64 3.64-1.28-1.28a1.21 1.21 0 0 0-1.72 0L2.36 18.64a1.21 1.21 0 0 0 0 1.72l1.28 1.28a1.2 1.2 0 0 0 1.72 0L21.64 5.36a1.2 1.2 0 0 0 0-1.72"),
        ("path", "m14 7 3 3"), ("path", "M5 6v4"), ("path", "M19 14v4"),
        ("path", "M10 2v2"), ("path", "M7 8H3"), ("path", "M21 16h-4"),
        ("path", "M11 3H9"),
    ]),
    ("type_artifact", "#d8c9a3", [  # Cog
        ("path", "M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16Z"),
        ("path", "M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4Z"),
        ("path", "M12 2v2"), ("path", "M12 22v-2"),
        ("path", "m17 20.66-1-1.73"), ("path", "M11 10.27 7 3.34"),
        ("path", "m20.66 17-1.73-1"), ("path", "m3.34 7 1.73 1"),
        ("path", "M14 12h8"), ("path", "M2 12h2"),
        ("path", "m20.66 7-1.73 1"), ("path", "m3.34 17 1.73-1"),
        ("path", "m17 3.34-1 1.73"), ("path", "m11 13.73-4 6.93"),
    ]),
    ("type_enchantment", "#93c5fd", [  # MoonStar
        ("path", "M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9"),
        ("path", "M20 3v4"), ("path", "M22 5h-4"),
    ]),
    ("type_planeswalker", "#f0c35c", [  # Orbit
        ("circle", 12, 12, 3), ("circle", 19, 5, 2), ("circle", 5, 19, 2),
        ("path", "M10.4 21.9a10 10 0 0 0 9.941-15.416"),
        ("path", "M13.5 2.1a10 10 0 0 0-9.841 15.416"),
    ]),
    ("type_battle", "#fca5a5", [  # Swords
        ("polyline", [(14.5, 17.5), (3, 6), (3, 3), (6, 3), (17.5, 14.5)]),
        ("line", 13, 19, 19, 13), ("line", 16, 16, 20, 20),
        ("line", 19, 21, 21, 19),
        ("polyline", [(14.5, 6.5), (18, 3), (21, 3), (21, 6), (17.5, 9.5)]),
        ("line", 5, 14, 9, 18), ("line", 7, 17, 4, 20),
        ("line", 3, 19, 5, 21),
    ]),
    ("type_land", "#a3d97e", [  # Mountain
        ("path", "m8 3 4 8 5-5 5 15H2L8 3z"),
    ]),
    ("type_kindred", "#f9a8d4", [  # Users
        ("path", "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2"),
        ("circle", 9, 7, 4),
        ("path", "M22 21v-2a4 4 0 0 0-3-3.87"),
        ("path", "M16 3.13a4 4 0 0 1 0 7.75"),
    ]),
    ("gear", "#b9c6da", [  # Settings
        ("path", "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z"),
        ("circle", 12, 12, 3),
    ]),
]


def hex_rgb(s):
    return tuple(int(s[i:i + 2], 16) for i in (1, 3, 5)) + (255,)


def render(elements, colour):
    big = SIZE * SS
    scale = big / 24.0
    width = max(1, round(STROKE * scale))
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    def pt(p):
        return (p[0] * scale, p[1] * scale)

    def stroke(points):
        if len(points) < 2:
            return
        draw.line([pt(p) for p in points], fill=colour, width=width,
                  joint="curve")
        # Round caps (PIL lines have square ends).
        r = width / 2.0
        for p in (points[0], points[-1]):
            x, y = pt(p)
            draw.ellipse([x - r, y - r, x + r, y + r], fill=colour)

    for el in elements:
        if el[0] == "path":
            for poly in parse_path(el[1]):
                stroke(poly)
        elif el[0] == "circle":
            _, cx, cy, r = el
            box = [(cx - r) * scale, (cy - r) * scale,
                   (cx + r) * scale, (cy + r) * scale]
            draw.ellipse(box, outline=colour, width=width)
        elif el[0] == "line":
            stroke([(el[1], el[2]), (el[3], el[4])])
        elif el[0] == "polyline":
            stroke(el[1])
    return img.resize((SIZE, SIZE), Image.LANCZOS)


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, colour, elements in ICONS:
        img = render(elements, hex_rgb(colour))
        img.save(os.path.join(OUT, name + ".png"))
        alpha = img.getchannel("A")
        covered = sum(1 for v in alpha.getdata() if v > 16) / (SIZE * SIZE)
        print(name, colour, "coverage %.3f" % covered)


if __name__ == "__main__":
    main()
