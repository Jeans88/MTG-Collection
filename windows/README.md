# MTG Collection – Windows client (Rust)

Native Windows app in Rust (egui), same collection and same blue
shimmer/gold design as the web app and the Android app.

## What it does

- Shows the collection with real card covers, quantity, foil shimmer,
  real Scryfall prices (Euro or US Dollar, never converted) and the
  bold total value that counts up in ~2.5 s with a sparkle effect.
- Three-state colour filter (only / excluded / neutral, colour
  identity), search, sorting incl. card type
  (creature, instant, sorcery, …) with a small type emblem at the
  top-left of every card.
- Detail view, tap the card again for zoom in highest Scryfall
  resolution (PNG of exactly that printing).
- Add manually by name: search printings, tap the preview to add
  exactly that printing. Missing prices are completed from the
  English printing of the same edition; a price that does not exist
  stays "–", never another variant's price. A cover that cannot be
  loaded shows the genuine Magic card back, never another printing.
- Export as CSV or text list.
- Settings (⚙): language English/German, currency Euro/US Dollar.
- Camera scanning is **not** in the Windows client; scanning stays
  on the phone/web app. This is stated in the app settings too.

## Synchronisation (same file as web/Android)

All versions share one file: `magic-sammlung.json` in your Google
Drive, format `{app, version, savedAt, cards}`. Two routes, no extra
account:

1. **Google Drive folder (easiest):** Install Google Drive for
   Desktop, then in Settings ⚙ choose the `magic-sammlung.json`
   inside your Drive folder. The app merges before writing (newer
   state wins, union of cards, larger quantity kept) and an empty
   collection never overwrites the shared file.
2. **Direct Google Drive API:** Create your own Google OAuth client
   (Google Cloud Console → OAuth client, type "Desktop app"), paste
   client ID/secret in Settings ⚙ and click "Connect Google Drive".
   Sign-in happens in your browser with your own Google account.
   Credentials are stored only locally in
   `%APPDATA%\MTG Collection\config.json`, never in this repository.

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
(or the `windows-gnu` path). The exe is unsigned; Windows SmartScreen
may ask once ("More info" → "Run anyway").
