#!/usr/bin/env python3
"""Fetch/generate every binary asset of MTG Collection (Rundum-Paket).

Downloads the genuine images from their original sources and writes
them to the places the Android and Windows builds expect:

- android flags (straight rectangles, flagcdn.com)
- genuine Magic card back (Scryfall) + MAGIC wordmark (Wikimedia)
  for Android (drawable-nodpi) and Windows (windows/assets)
- launcher icons: golden Planeswalker symbol (original Scryfall
  symbology SVG) on dark background, all mipmap sizes + round
- gradle-wrapper.jar (Gradle 8.7.0, matches AGP 8.5.2)

Needs: pip install pillow cairosvg
Run from the repository root: python3 tools/fetch_binary_assets.py
"""
import io
import os
import urllib.request

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ANDROID_RES = os.path.join(ROOT, "android", "app", "src", "main", "res")
DRAWABLE = os.path.join(ANDROID_RES, "drawable-nodpi")
WINDOWS_ASSETS = os.path.join(ROOT, "windows", "assets")

FLAGS = {"en": "gb", "de": "de", "es": "es", "fr": "fr",
         "it": "it", "pt": "pt", "nl": "nl", "ja": "jp"}
GOLD = (212, 175, 55, 255)
ICON_BG = (20, 16, 11, 255)


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "MTG-Collection asset fetch"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        return resp.read()


def save(data, *path_parts):
    path = os.path.join(*path_parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as fh:
        fh.write(data)
    print(path, len(data))
    return path


def flags():
    for code, country in FLAGS.items():
        data = fetch(f"https://flagcdn.com/w640/{country}.png")
        img = Image.open(io.BytesIO(data)).convert("RGB")
        height = round(img.height * 228 / img.width)
        img = img.resize((228, height), Image.LANCZOS)
        buf = io.BytesIO()
        img.save(buf, "PNG", optimize=True)
        save(buf.getvalue(), DRAWABLE, f"flag_{code}.png")


def card_back_and_logo():
    back = fetch("https://cards.scryfall.io/back.png")
    logo = fetch("https://commons.wikimedia.org/wiki/Special:FilePath/"
                 "Magicthegathering-logo.svg?width=1176")
    for name, data in (("card_back.png", back), ("magic_logo.png", logo)):
        save(data, DRAWABLE, name)
        save(data, WINDOWS_ASSETS, name)


def planeswalker_glyph(height):
    """Golden Planeswalker symbol, transparent background."""
    import cairosvg
    svg = fetch("https://svgs.scryfall.io/card-symbols/PW.svg")
    width = round(height * 54 / 100)
    png = cairosvg.svg2png(bytestring=svg, output_width=width,
                           output_height=height)
    glyph = Image.open(io.BytesIO(png)).convert("RGBA")
    gold = Image.new("RGBA", glyph.size, GOLD)
    gold.putalpha(glyph.getchannel("A"))
    return gold


def launcher_icons():
    sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96,
             "xxhdpi": 144, "xxxhdpi": 192}
    for density, size in sizes.items():
        glyph = planeswalker_glyph(round(size * 0.72))
        icon = Image.new("RGBA", (size, size), ICON_BG)
        icon.alpha_composite(glyph, ((size - glyph.width) // 2,
                                     (size - glyph.height) // 2))
        folder = os.path.join(ANDROID_RES, f"mipmap-{density}")
        buf = io.BytesIO(); icon.save(buf, "PNG", optimize=True)
        save(buf.getvalue(), folder, "ic_launcher.png")
        mask = Image.new("L", (size * 4, size * 4), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, size * 4, size * 4), fill=255)
        round_icon = icon.copy()
        round_icon.putalpha(mask.resize((size, size), Image.LANCZOS))
        buf = io.BytesIO(); round_icon.save(buf, "PNG", optimize=True)
        save(buf.getvalue(), folder, "ic_launcher_round.png")
    # Adaptive-icon foreground (432px, glyph in the safe zone).
    glyph = planeswalker_glyph(240)
    fg = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    fg.alpha_composite(glyph, ((432 - glyph.width) // 2,
                               (432 - glyph.height) // 2))
    buf = io.BytesIO(); fg.save(buf, "PNG", optimize=True)
    save(buf.getvalue(), ANDROID_RES, "mipmap-xxxhdpi",
         "ic_launcher_foreground.png")


def gradle_wrapper():
    jar = fetch("https://raw.githubusercontent.com/gradle/gradle/"
                "v8.7.0/gradle/wrapper/gradle-wrapper.jar")
    save(jar, ROOT, "android", "gradle", "wrapper", "gradle-wrapper.jar")


if __name__ == "__main__":
    flags()
    card_back_and_logo()
    launcher_icons()
    gradle_wrapper()
    print("All binary assets fetched.")
