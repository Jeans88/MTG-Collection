#!/usr/bin/env python3
"""Regenerate assets/fonts/NotoSansCJK-subset.ttf.

Subset of Noto Sans CJK Regular (SIL OFL 1.1, see
assets/fonts/LICENSE-NotoSansCJK.txt) covering every character
used in src/ plus Latin, Cyrillic, kana and all Hangul
syllables, so Japanese/Korean/Chinese/Russian UI text renders
readably on any Windows PC without extra steps. Run after
changing UI texts:

    python3 tools/make_font_subset.py /path/to/NotoSansCJK-Regular.ttc

Needs fontTools (pip install fonttools).
"""
import os
import subprocess
import sys
import tempfile

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    chars = set()
    for name in os.listdir(os.path.join(BASE, "src")):
        if name.endswith(".rs"):
            with open(os.path.join(BASE, "src", name), encoding="utf-8") as f:
                chars.update(f.read())
    for lo, hi in [(0x20, 0x7E), (0xA0, 0x24F), (0x370, 0x4FF),
                   (0x2010, 0x2027), (0x3000, 0x30FF),
                   (0xAC00, 0xD7A3), (0xFF00, 0xFF65)]:
        chars.update(chr(c) for c in range(lo, hi + 1))
    chars.add("€")
    out = os.path.join(BASE, "assets", "fonts", "NotoSansCJK-subset.ttf")
    with tempfile.NamedTemporaryFile("w", encoding="utf-8", delete=False) as f:
        f.write("".join(sorted(chars)))
        text_file = f.name
    subprocess.run(
        [sys.executable, "-m", "fontTools.subset", sys.argv[1],
         "--font-number=0", f"--text-file={text_file}",
         f"--output-file={out}", "--layout-features=*"],
        check=True)
    print(out, os.path.getsize(out), "bytes,", len(chars), "chars")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
