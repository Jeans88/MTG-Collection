# MTG Collection – Windows client (Rust)

Native Windows app in Rust (egui), version 1.34. Same collection
and one-to-one the same look/layout as the web version and the
Android app, only larger: deep-blue shimmer background (diagonal
gradient, two strong diagonal sheen bands, gold/blue/cyan/violet
corner glows — not plain blue, no big circles), the real symbols
(official Scryfall mana symbols and the gold type emblems of
web/APK, embedded as PNGs rendered from the exact vector sources
in `assets/symbol-sources/` by `tools/make_symbols.py`; the
multicolour symbol is composed from the five real mana symbols),
browser-like mouse-wheel scrolling, centred content column, MAGIC
wordmark + COLLECTION, bold gold total value (never negative,
counts up visibly in ~2.5 s after the start animation, with
sparkles around it, and ends exactly at the real value), the
genuine Planeswalker symbol in the header, as window/taskbar
icon and embedded as the .exe icon, gear top-right that scrolls away, 2 s start animation
(wordmark only, shimmer only over the lettering, no circle).

Layout, top to bottom:

- Header: MAGIC wordmark, COLLECTION, total value, card count.
- No Drive panel on the main view: Drive synchronisation lives
  in Settings (gear), tabs Language / Currency / Sync.
- Filter glass panel: search + sorting button + export button
  (export opens a blue CSV/text-list choice), then the colour
  symbols only (white, blue, red, black, green, colourless,
  multicolour, All; three states, hover shows the colour name
  only, no tap-explanation text), then the nine type emblems, centred exactly
  in the gaps between the colours above (straight down from a
  colour gap is the emblem centre), with
  their meaning written underneath (paw = Kreatur, bolt =
  Spontanzauber, …, gem = Anderer Typ), also three states like
  the web version; in a narrow window the cells shrink so all
  nine stay inside the panel:
  tap = only this type (gold ring + check), tap again =
  excluded (red diagonal, dimmed), tap again = neutral;
  several types combinable.
- Card grid with real covers, type emblem top-left, quantity,
  foil shimmer, name, set/price; type groups when sorting by
  card type. The filter panel stays pinned once the header has
  scrolled away; the pinned bar is exactly as tall as the
  space reserved for it, so its frame ends cleanly above the
  card grid and never overlaps it or jumps when pinning; scroll-to-top arrow bottom-right.
- Floating gold "Scannen" button + gold "+" bottom-centre like
  the APK. Scannen honestly states that camera scanning is not
  in the Windows client (it stays on the phone/web app); "+"
  opens manual add (search printings, tap the preview to add
  exactly that printing).
- All buttons are blue glass pills, all dialogs blue — no
  grey-brown standard buttons/windows.
- Detail view always over the pinned filter bar (modal, like
  the web version), tap the card again for zoom in highest Scryfall
  resolution (PNG of exactly that printing). Missing prices are
  completed from the English printing of the same edition; a
  price that does not exist stays "–", never another variant's
  price. A cover that cannot be loaded shows the genuine Magic
  card back, never another printing.
- Settings (gear) with tabs: Language (eleven languages like the
  web version: English, Deutsch, Español, Français, Italiano,
  Português, 日本語, 한국어, Русский, 简体中文, 繁體中文, each
  with its real straight flag; an embedded Noto Sans CJK subset
  font makes Japanese/Korean/Chinese/Russian readable on any
  Windows PC), Currency (eleven largest standard currencies
  with real straight flags; real card prices exist only in
  Euro and US Dollar from Scryfall, the other nine honestly
  show "–" instead of an invented conversion) and
  Sync with Google Drive (status, connect/save/load, advanced
  manual file / own OAuth client collapsed).

## Synchronisation (same file as web/Android, one click)

All versions share one file: `magic-sammlung.json` in your
Google Drive, format `{app, version, savedAt, cards}`. No extra
account, no extra steps:

- On start the app automatically searches the usual Google
  Drive for Desktop folders (`%USERPROFILE%\Google Drive`,
  "Meine Ablage"/"My Drive" underneath, bounded depth) for
  `magic-sammlung.json`, remembers the find and merges it, so
  the collection simply appears.
- "Drive verbinden" is one click: automatic search first; only
  if nothing is found does a blue guide ask you to pick that
  file once inside your Drive folder (or to install Google
  Drive for Desktop first). The app merges before writing
  (newer state wins, union of cards, larger quantity kept) and
  an empty collection never overwrites the shared file.
- Advanced fallback, collapsed in Settings ("Erweitert"):
  manual sync-file path, or direct Google Drive API access
  with your own Google OAuth client (Google Cloud Console →
  OAuth client, type "Desktop app"; client ID/secret entered
  there, sign-in in your browser with your own Google account).
  Credentials are stored only locally in
  `%APPDATA%\MTG Collection\config.json`, never in this
  repository.

Local data lives in `%APPDATA%\MTG Collection\collection.json`.

## Build on Windows

Install Rust from <https://rustup.rs>, then:

```powershell
cargo build --release
.\target\release\MTG-Collection.exe
```

## Cross-build the .exe from Linux

```bash
rustup target add x86_64-pc-windows-msvc
cargo install cargo-xwin
cargo xwin build --release --target x86_64-pc-windows-msvc
# or with MinGW:
rustup target add x86_64-pc-windows-gnu
cargo build --release --target x86_64-pc-windows-gnu
```

Result: `target/x86_64-pc-windows-msvc/release/MTG-Collection.exe`
(or the `windows-gnu` path). The exe is unsigned; Windows
SmartScreen may ask once ("More info" → "Run anyway").
