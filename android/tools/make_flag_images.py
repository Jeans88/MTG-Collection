#!/usr/bin/env python3
"""Fetch the real flag mini-images for the language picker.

v1.24 used flag emojis, which showed as two letters (GB, DE, ...) on
Jens' POCO. v1.25 shipped flag images rendered from Noto Color Emoji,
but those flags are wavy. Jens (v1.26): the flags must be straight
rectangles, not curved/wavy. So the images now come from flagcdn.com
(straight rectangular national flags, real designs incl. coats of
arms), downscaled to 228px wide keeping each flag's real ratio, and
written to app/src/main/res/drawable-nodpi/flag_<code>.png.
"""
import io
import os
import urllib.request

from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main",
                   "res", "drawable-nodpi")

# App language code -> ISO country code of its flag.
FLAGS = {
    "en": "gb",  # United Kingdom
    "de": "de",  # Germany
    "es": "es",  # Spain
    "fr": "fr",  # France
    "it": "it",  # Italy
    "pt": "pt",  # Portugal
    "ko": "kr",  # South Korea
    "ru": "ru",  # Russia
    "zhs": "cn",  # China (Simplified Chinese)
    "zht": "tw",  # Taiwan (Traditional Chinese)
    "ja": "jp",  # Japan
}


def main():
    os.makedirs(OUT, exist_ok=True)
    for code, country in FLAGS.items():
        url = f"https://flagcdn.com/w640/{country}.png"
        data = urllib.request.urlopen(url, timeout=30).read()
        img = Image.open(io.BytesIO(data)).convert("RGB")
        height = round(img.height * 228 / img.width)
        img = img.resize((228, height), Image.LANCZOS)
        path = os.path.join(OUT, f"flag_{code}.png")
        img.save(path, optimize=True)
        print(path, img.size)


if __name__ == "__main__":
    main()
