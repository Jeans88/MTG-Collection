# MTG Collection

Personal Magic: The Gathering collection app — scan cards, see the
collection with real covers and prices, export it. One shared
collection file (`magic-sammlung.json` in the owner's Google Drive)
keeps every version in sync; appearance and features are kept equal
across versions.

| Version | Folder | Tech |
|---|---|---|
| Android app | [`android/`](android/) | Java, Material 3, ML Kit OCR on device + Scryfall |
| Windows client | [`windows/`](windows/) | Rust (egui), native `.exe` |
| Web app | hosted separately | same design, same shared file |

## Features (all versions)

- Collection grid with real card covers, quantity, foil shimmer,
  real Scryfall prices in Euro or US Dollar (never converted;
  missing price stays "–"), bold total value counting up with a
  sparkle effect.
- Three-state colour filter (only / excluded / neutral, colour
  identity), sorting incl. card type (creature, instant, sorcery, …)
  with a small type emblem at the top-left of every card.
- Detail view with zoom in highest Scryfall resolution.
- Add manually by name with printing previews; Android/web also scan
  with the camera (no two identical cards in a row; an English card
  is logged as English).
- Settings: language with flags, currency Euro/US Dollar.
- Export as CSV or text list.
- Sync: the same `magic-sammlung.json` in Google Drive, merged
  instead of overwritten; an empty collection never wipes the
  shared file. No extra account, no credentials in this repository.

## Build

- Android: see [`android/README.md`](android/README.md)
  (Gradle in a normal environment, or `python3 tools/build_apk.py`).
- Windows: see [`windows/README.md`](windows/README.md)
  (`cargo build --release` on Windows, or cross-build from Linux).

## Download (release)

Just download the latest release and it works, nothing extra to do:
[Releases](https://github.com/Jeans88/mtg-collection/releases) —
Android `.apk` and Windows `.exe`, built by GitHub Actions
(`.github/workflows/release.yml`).

## Assets

All binary assets (launcher and Windows app icons, MAGIC
wordmark, genuine card back, flag images, symbol images, the
embedded Noto Sans CJK font subset, gradle wrapper) are part of
this repository — download and it works, nothing extra to fetch.
They were fetched/generated from their original sources by
`tools/fetch_binary_assets.py` (flagcdn.com, Scryfall, Wikimedia),
`windows/tools/make_symbols.py` and
`windows/tools/make_font_subset.py`, which the release workflow
also runs before building.

Card data, prices and images come from the
[Scryfall API](https://scryfall.com/docs/api). Magic: The Gathering
is a trademark of Wizards of the Coast; this is a personal,
unofficial fan project, not affiliated with Wizards of the Coast.
No collection data and no credentials are stored in this repository.
