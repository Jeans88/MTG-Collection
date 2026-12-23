# MTG Collection – Windows client (Rust)

Native Windows app in Rust (egui), version 1.38. Same collection
and one-to-one the same look/layout as the web version and the
Android app, only larger. The design values are taken from the
web version itself (theme.css / App.tsx): the exact `--shimmer-bg`
background (dark radial base #162F57 -> #050A14, blue/cyan/indigo
corner glows, the 115deg and 245deg diagonal sheen bands putting
the bright sheen through the middle — not flat blue-grey, no
plain blue), liquid-glass filter panel and dialogs (translucent
gradient + diagonal sheen + light edge + specular top line; egui
has no backdrop blur, so what shines through the glass stays
sharp instead of blurred — that is the one honest difference),
big MAGIC wordmark + letter-spaced COLLECTION, bold gold total
value with the web `.amount-text` drop shadow / subtle 3D
(never negative, counts up visibly in ~2.5 s after the start
animation, with the web version's ten sparkles around it, ends
exactly at the real value), gear top-right that scrolls away,
2 s start animation (wordmark only, shimmer only over the
lettering, no circle).

Layout, top to bottom:

- Header: MAGIC wordmark, COLLECTION, total value, card count.
- No Drive panel on the main view: Drive synchronisation lives
  in Settings (gear), tabs Language / Currency / Sync.
- Filter glass panel, exactly like the web version: six big
  colour discs, symbol only (white, blue, red, black, green,
  colourless; three states, hover shows the colour name), under
  them the nine coloured type emblems of the web version (green
  paw = Creature, yellow bolt = Instant, violet wand = Sorcery,
  sand cog = Artifact, blue moon = Enchantment, gold orbit =
  Planeswalker, red swords = Battle, green mountain = Land,
  pink users = Kindred; exact Lucide icons and web colours,
  rendered by `tools/make_type_icons.py`) with their meaning
  written underneath, also three states; on one line in a wide
  window, in a narrow window 5 + 4 centred exactly in the gaps
  between the colours above. Then the two big dark buttons
  (sorting, e.g. "Newest" / Export; export opens a blue
  CSV/text-list choice). No search field in the panel, like the
  web version. Tap = only this colour/type (gold ring + check
  badge), tap again = excluded (red ring, diagonal strike,
  cross badge), tap again = neutral; several combinable.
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

## v1.38 (Zoom freeze fix + complete MAGIC wordmark)

Jens' real test 23.12.2026: open a card, zoom in, click beside
the zoom window — the app froze, nothing could be pressed, a
restart was needed. Cause: the full-screen modal backdrop shared
`Order::Tooltip` with the windows and only sensed hover, so the
click beside the window brought the backdrop to the front over
everything. Fix: backdrop is `Order::Foreground` (below the
windows) and senses clicks; clicking beside any window (detail,
zoom, settings, dialogs) now closes all windows and the app
stays usable (Escape does the same). The click that opens a
window does not close it again. Zoom/add/export windows are
fixed centred inside the screen, so there is always room beside
them. Floating buttons, pinned filter bar and scroll-to-top
arrow are hidden while a window is open.

Open note included: "M im Magic-Titel beschädigt" — the old
wordmark image had the M's lower right leg cut off. Rust and
Android now use the same complete MAGIC wordmark as the web
version (with transparent padding, nothing clipped).
Open note "Glas-Effekt bei Typ-Symbolen zu krass" stays open:
subtler in Rust since 1.37, not verified in web/APK.

Verified: cargo test 17/17, including a headless egui test that
a click beside a window hits the backdrop and a click inside
does not. Not tested on Jens' PC.
