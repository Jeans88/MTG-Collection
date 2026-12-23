//! MTG Collection – Windows client in Rust (egui), version 1.38.
//! One-to-one the web/Android design, only larger: deep-blue
//! gradient with diagonal shimmer bands (no big circles), centred
//! content column, MAGIC wordmark + COLLECTION, bold gold total
//! (never negative, counts up in ~2.5 s with sparkles, ends exactly
//! at the real value), gear top-right scrolling away, settings tabs
//! Language/Currency/Sync (Drive sync in Settings, no Drive
//! panel on the main view), filter glass panel (search + sort + export, colour
//! symbols only, type emblems with meaning underneath, both
//! three-state), card grid with type groups, floating gold
//! "Scannen" button + gold "+" bottom-centre like the APK, blue
//! glass buttons and blue dialogs everywhere. Same shared file
//! `magic-sammlung.json` in Google Drive as web/Android: found
//! automatically in the usual Drive for Desktop folders on start,
//! merged instead of overwritten, an empty collection never deletes
//! the backup, no credentials in code. Camera scanning is honestly
//! not in the Windows client (the scan button says so).

#![cfg_attr(windows, windows_subsystem = "windows")]

mod i18n;
mod model;
mod scryfall;
mod sync;

use model::{merge, CardEntry, CardType, CollectionFile};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::mpsc::{channel, Receiver, Sender};
use std::time::Instant;

const GOLD: egui::Color32 = egui::Color32::from_rgb(240, 195, 92); // #F0C35C web/APK
const CREAM: egui::Color32 = egui::Color32::from_rgb(234, 240, 250); // #EAF0FA
const MUTED: egui::Color32 = egui::Color32::from_rgb(185, 198, 222); // #B9C6DE
const DEEP: egui::Color32 = egui::Color32::from_rgb(10, 21, 38); // #0A1526

#[derive(Clone, Copy, PartialEq)]
enum Sort {
    Added,
    Name,
    PriceDesc,
    PriceAsc,
    Type,
    Rarity,
    Release,
    Set,
    Quantity,
}

impl Sort {
    fn all() -> [Sort; 9] {
        [Sort::Type, Sort::Name, Sort::PriceDesc, Sort::PriceAsc, Sort::Rarity,
         Sort::Release, Sort::Set, Sort::Quantity, Sort::Added]
    }
    fn key(self) -> &'static str {
        match self {
            Sort::Type => "type", Sort::Name => "name",
            Sort::PriceDesc => "price-desc", Sort::PriceAsc => "price-asc",
            Sort::Rarity => "rarity", Sort::Release => "release",
            Sort::Set => "set", Sort::Quantity => "quantity",
            Sort::Added => "added",
        }
    }
    fn from_key(k: &str) -> Sort {
        Sort::all().into_iter().find(|s| s.key() == k).unwrap_or(Sort::Type)
    }
    fn short_label(self, lang: &str) -> &'static str {
        let (en, de) = match self {
            Sort::Type => ("Card type", "Kartentyp"),
            Sort::Name => ("Name A–Z", "Name A–Z"),
            Sort::PriceDesc => ("Price high", "Preis hoch"),
            Sort::PriceAsc => ("Price low", "Preis niedrig"),
            Sort::Rarity => ("Rarity", "Seltenheit"),
            Sort::Release => ("Release", "Erscheinung"),
            Sort::Set => ("Edition", "Edition"),
            Sort::Quantity => ("Quantity", "Anzahl"),
            Sort::Added => ("Newest", "Neueste"),
        };
        i18n::translate(lang, en, de)
    }
    fn label(self, lang: &str) -> &'static str {
        let (en, de) = match self {
            Sort::Type => ("Card type (creature, instant, sorcery …)",
                           "Kartentyp (Kreatur, Spontanzauber, Hexerei …)"),
            Sort::Name => ("Name A–Z", "Name A–Z"),
            Sort::PriceDesc => ("Price high to low", "Preis hoch nach niedrig"),
            Sort::PriceAsc => ("Price low to high", "Preis niedrig nach hoch"),
            Sort::Rarity => ("Rarity", "Seltenheit"),
            Sort::Release => ("Release date", "Erscheinungsdatum"),
            Sort::Set => ("Edition / set", "Edition / Set"),
            Sort::Quantity => ("Quantity", "Anzahl"),
            Sort::Added => ("Recently added", "Zuletzt hinzugefügt"),
        };
        i18n::translate(lang, en, de)
    }
}

/// Type-emblem filter row (same order as web/APK, nine emblems
/// incl. other type).
const TYPE_FILTERS: [CardType; 9] = [
    CardType::Creature, CardType::Instant, CardType::Sorcery,
    CardType::Artifact, CardType::Enchantment, CardType::Planeswalker,
    CardType::Battle, CardType::Land, CardType::Kindred,
];

/// The real symbols, embedded as PNGs: official Scryfall mana
/// symbols (assets/symbol-sources/, rendered by
/// tools/make_symbols.py) and the web version's coloured Lucide
/// type emblems + settings gear (exact Lucide path data and web
/// colours, rendered by tools/make_type_icons.py). No hand-drawn
/// substitute glyphs, and no longer all-gold type emblems.
struct Symbols {
    mana_w: Option<egui::TextureHandle>,
    mana_u: Option<egui::TextureHandle>,
    mana_b: Option<egui::TextureHandle>,
    mana_r: Option<egui::TextureHandle>,
    mana_g: Option<egui::TextureHandle>,
    mana_c: Option<egui::TextureHandle>,
    mana_m: Option<egui::TextureHandle>,
    creature: Option<egui::TextureHandle>,
    instant: Option<egui::TextureHandle>,
    sorcery: Option<egui::TextureHandle>,
    artifact: Option<egui::TextureHandle>,
    enchantment: Option<egui::TextureHandle>,
    planeswalker: Option<egui::TextureHandle>,
    land: Option<egui::TextureHandle>,
    battle: Option<egui::TextureHandle>,
    kindred: Option<egui::TextureHandle>,
    gear: Option<egui::TextureHandle>,
}

impl Symbols {
    fn load(ctx: &egui::Context) -> Self {
        macro_rules! sym {
            ($name:literal) => {
                load_embedded(ctx, $name,
                    include_bytes!(concat!("../assets/symbols/", $name, ".png")))
            };
        }
        Symbols {
            mana_w: sym!("mana_w"), mana_u: sym!("mana_u"),
            mana_b: sym!("mana_b"), mana_r: sym!("mana_r"),
            mana_g: sym!("mana_g"), mana_c: sym!("mana_c"),
            mana_m: sym!("mana_m"),
            creature: sym!("type_creature"), instant: sym!("type_instant"),
            sorcery: sym!("type_sorcery"), artifact: sym!("type_artifact"),
            enchantment: sym!("type_enchantment"),
            planeswalker: sym!("type_planeswalker"),
            land: sym!("type_land"), battle: sym!("type_battle"),
            kindred: sym!("type_kindred"), gear: sym!("gear"),
        }
    }
    fn mana(&self, code: &str) -> Option<&egui::TextureHandle> {
        match code {
            "W" => self.mana_w.as_ref(), "U" => self.mana_u.as_ref(),
            "B" => self.mana_b.as_ref(), "R" => self.mana_r.as_ref(),
            "G" => self.mana_g.as_ref(), "C" => self.mana_c.as_ref(),
            _ => self.mana_m.as_ref(),
        }
    }
    fn emblem(&self, ty: CardType) -> Option<&egui::TextureHandle> {
        match ty {
            CardType::Creature => self.creature.as_ref(),
            CardType::Instant => self.instant.as_ref(),
            CardType::Sorcery => self.sorcery.as_ref(),
            CardType::Artifact => self.artifact.as_ref(),
            CardType::Enchantment => self.enchantment.as_ref(),
            CardType::Planeswalker => self.planeswalker.as_ref(),
            CardType::Battle => self.battle.as_ref(),
            CardType::Land => self.land.as_ref(),
            CardType::Kindred => self.kindred.as_ref(),
            // Unrecognised type: no emblem rather than a wrong
            // one, exactly like the web version.
            CardType::Other | CardType::Unknown => None,
        }
    }
}

/// Paint a real symbol texture centred in `rect`, keeping aspect
/// (the Planeswalker symbol is tall, the others square).
fn paint_symbol(painter: &egui::Painter, tex: Option<&egui::TextureHandle>,
                center: egui::Pos2, size: f32, tint: egui::Color32) {
    if let Some(tex) = tex {
        let [tw, th] = tex.size();
        let aspect = tw as f32 / th.max(1) as f32;
        let (w, h) = if aspect >= 1.0 {
            (size, size / aspect)
        } else {
            (size * aspect, size)
        };
        let rect = egui::Rect::from_center_size(center, egui::vec2(w, h));
        painter.image(tex.id(), rect,
            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
            tint);
    }
}

/// Three-state type filter, exactly like the web version:
/// 1 = only this type (several combinable), 2 = excluded,
/// absent/0 = neutral. Tap cycles neutral → only → excluded →
/// neutral.
fn type_matches(states: &HashMap<CardType, u8>, card: &CardEntry) -> bool {
    let ty = card.primary_type();
    if states.get(&ty) == Some(&2) {
        return false;
    }
    let any_only = states.values().any(|v| *v == 1);
    !any_only || states.get(&ty) == Some(&1)
}

enum Msg {
    Image(String, egui::ColorImage),
    ImageFailed(String),
    SearchResults(Result<Vec<CardEntry>, String>),
    Status(String),
    DriveConnected(Result<String, String>),
    RemoteCollection(Result<Option<(String, CollectionFile)>, String>),
    CompletedPrices(Vec<CardEntry>),
}

#[derive(Clone, Copy, PartialEq)]
enum DriveAction {
    Connect,
    Save,
    Load,
}

struct App {
    cfg: sync::Config,
    collection: CollectionFile,
    search: String,
    // three-state colour filter: 0 neutral, 1 only this colour, 2 excluded
    color_filter: HashMap<&'static str, u8>,
    // type-emblem filter, three states like the colours:
    // 1 only this type, 2 excluded, absent neutral
    type_filter: HashMap<CardType, u8>,
    sort: Sort,
    textures: HashMap<String, egui::TextureHandle>,
    requested: HashSet<String>,
    failed: HashSet<String>,
    logo: Option<egui::TextureHandle>,
    card_back: Option<egui::TextureHandle>,
    symbols: Symbols,
    bg_texture: Option<(egui::Vec2, egui::TextureHandle)>,
    glass_texture: Option<(egui::Vec2, egui::TextureHandle)>,
    visible_cache: Option<(String, Vec<CardEntry>)>,
    tx: Sender<Msg>,
    rx: Receiver<Msg>,
    status: String,
    show_settings: bool,
    settings_tab: u8, // 0 Language, 1 Currency, 2 Sync
    show_add: bool,
    show_sort: bool,
    show_scan: bool,
    show_export_choice: bool,
    show_drive_help: bool,
    pending_drive: DriveAction,
    export_csv: Option<bool>,
    export_path: String,
    add_query: String,
    add_results: Vec<CardEntry>,
    add_foil: bool,
    detail_key: Option<String>,
    zoom: Option<String>,
    zoom_factor: f32,
    started: Instant,
    skip_intro: bool,
    // Total-value count-up: starts only once the start animation
    // is gone (or skipped), runs ~2.5 s with sparkles.
    count_start: Option<Instant>,
    count_from_total: f64,
    dirty_sync: bool,
    scroll_offset: f32,
    header_h: f32,
    controls_h: f32,
    scroll_to_top: bool,
}

impl App {
    fn new(cc: &eframe::CreationContext<'_>) -> Self {
        let mut cfg = sync::load_config();
        let mut collection = sync::load_local_collection();
        // One-click sync, no extra steps: if no sync file is known
        // yet (or the known one is gone), automatically search the
        // usual Google Drive for Desktop folders for
        // magic-sammlung.json, remember the find and merge it, so
        // the real collection appears on first start.
        let mut status = String::new();
        let known_ok = !cfg.sync_file.is_empty()
            && PathBuf::from(&cfg.sync_file).is_file();
        if !known_ok {
            if let Some(found) = sync::find_drive_sync_file() {
                cfg.sync_file = found.display().to_string();
                sync::save_config(&cfg);
                let lang = if i18n::is_known(&cfg.language) {
                    cfg.language.as_str()
                } else { "de" };
                status = i18n::translate(lang,
                    "Google Drive found automatically",
                    "Google Drive automatisch gefunden").into();
            }
        }
        if !cfg.sync_file.is_empty() {
            if let Ok(Some(remote)) = sync::read_sync_file(&PathBuf::from(&cfg.sync_file)) {
                collection = merge(&collection, &remote);
                sync::save_local_collection(&collection);
            }
        }
        install_fonts(&cc.egui_ctx);
        blue_style(&cc.egui_ctx);
        let (tx, rx) = channel();
        let app = App {
            sort: Sort::from_key(&cfg.sort),
            cfg,
            collection,
            search: String::new(),
            color_filter: HashMap::new(),
            type_filter: HashMap::new(),
            textures: HashMap::new(),
            requested: HashSet::new(),
            failed: HashSet::new(),
            logo: load_embedded(&cc.egui_ctx, "logo", include_bytes!("../assets/magic_logo.png")),
            card_back: load_embedded(&cc.egui_ctx, "card-back", include_bytes!("../assets/card_back.png")),
            symbols: Symbols::load(&cc.egui_ctx),
            bg_texture: None,
            glass_texture: None,
            visible_cache: None,
            tx,
            rx,
            status,
            show_settings: false,
            settings_tab: 0,
            show_add: false,
            show_sort: false,
            show_scan: false,
            show_export_choice: false,
            show_drive_help: false,
            pending_drive: DriveAction::Connect,
            export_csv: None,
            export_path: String::new(),
            add_query: String::new(),
            add_results: Vec::new(),
            add_foil: false,
            detail_key: None,
            zoom: None,
            zoom_factor: 1.0,
            started: Instant::now(),
            skip_intro: false,
            count_start: None,
            count_from_total: 0.0,
            dirty_sync: false,
            scroll_offset: 0.0,
            header_h: 0.0,
            controls_h: 0.0,
            scroll_to_top: false,
        };
        app.complete_prices_async();
        app
    }

    /// Backdrop click closes all windows, except the click
    /// that just opened one in the same frame.
    fn backdrop_click_closes(modal_was_open: bool, clicked: bool) -> bool {
        modal_was_open && clicked
    }

    /// Any modal window open (detail, zoom, settings, dialogs)?
    fn modal_open(&self) -> bool {
        self.show_settings || self.show_add || self.show_sort
            || self.show_scan || self.show_export_choice
            || self.show_drive_help || self.export_csv.is_some()
            || self.detail_key.is_some() || self.zoom.is_some()
    }

    /// Close every window at once (Jens, 23.12.2026: clicking
    /// beside a window closes all windows). Used by the modal
    /// backdrop; the app stays fully usable afterwards.
    fn close_all_windows(&mut self) {
        self.show_settings = false;
        self.show_add = false;
        self.show_sort = false;
        self.show_scan = false;
        self.show_export_choice = false;
        self.show_drive_help = false;
        self.export_csv = None;
        self.detail_key = None;
        self.zoom = None;
    }

    /// Paint the shimmer background texture (cached, regenerated
    /// only when the window size changed notably).
    fn paint_background(&mut self, ctx: &egui::Context,
                        painter: &egui::Painter, rect: egui::Rect) {
        let size = rect.size();
        let stale = match &self.bg_texture {
            Some((old, _)) => (old.x - size.x).abs() > 64.0
                || (old.y - size.y).abs() > 64.0,
            None => true,
        };
        if stale && size.x > 10.0 && size.y > 10.0 {
            // Full resolution (cached): half resolution made
            // the sheen look grainy/pointy (Jens 23.12.2026).
            let img = background_image(
                size.x.max(64.0) as usize,
                size.y.max(64.0) as usize,
                size.x, size.y,
            );
            let tex = ctx.load_texture("shimmer-bg", img,
                egui::TextureOptions::LINEAR);
            self.bg_texture = Some((size, tex));
        }
        if let Some((_, tex)) = &self.bg_texture {
            painter.image(tex.id(), rect,
                egui::Rect::from_min_max(egui::pos2(0.0, 0.0),
                                         egui::pos2(1.0, 1.0)),
                egui::Color32::WHITE);
        } else {
            painter.rect_filled(rect, 0.0, DEEP);
        }
    }

    /// Paint the liquid-glass panel texture into `rect`
    /// (cached, regenerated only when the size changed), plus
    /// its light glass edge. The contents are drawn over it.
    fn paint_glass(&mut self, ctx: &egui::Context,
                   painter: &egui::Painter, rect: egui::Rect) {
        let size = rect.size();
        let stale = match &self.glass_texture {
            Some((old, _)) => (old.x - size.x).abs() > 8.0
                || (old.y - size.y).abs() > 8.0,
            None => true,
        };
        if stale && size.x > 10.0 && size.y > 10.0 {
            let img = glass_panel_image(
                size.x.max(64.0) as usize,
                size.y.max(48.0) as usize,
                size.x, size.y,
            );
            let tex = ctx.load_texture("liquid-glass", img,
                egui::TextureOptions::LINEAR);
            self.glass_texture = Some((size, tex));
        }
        // Soft, wide drop shadow under the glass (web
        // --glass-shadow): many faint steps, no hard halo ring
        // (a few strong steps looked cheap, Jens 23.12.2026).
        for i in 0..32 {
            let f = i as f32 / 31.0;
            let grow = 18.0 * (1.0 - f).powf(1.6) + 0.5;
            let alpha = (2.0 + 34.0 * f * f * (3.0 - 2.0 * f)) as u8;
            painter.rect_filled(
                rect.expand(grow).translate(egui::vec2(0.0, 4.0 + 5.0 * f)),
                24.0 + grow,
                egui::Color32::from_rgba_unmultiplied(2, 6, 16, alpha));
        }
        if let Some((_, tex)) = &self.glass_texture {
            painter.image(tex.id(), rect,
                egui::Rect::from_min_max(egui::pos2(0.0, 0.0),
                                         egui::pos2(1.0, 1.0)),
                egui::Color32::WHITE);
        }
        // Liquid-glass rim: bright outer light edge, a fainter
        // inner edge one pixel in (the glass thickness), and a
        // soft dark line just inside the bottom for depth.
        painter.rect_stroke(rect, 24.0,
            egui::Stroke::new(1.2_f32,
                egui::Color32::from_rgba_unmultiplied(220, 238, 255, 82)),
            egui::StrokeKind::Inside);
        painter.rect_stroke(rect.shrink(1.6), 22.5,
            egui::Stroke::new(1.0_f32,
                egui::Color32::from_rgba_unmultiplied(255, 255, 255, 26)),
            egui::StrokeKind::Inside);
        painter.line_segment(
            [rect.left_bottom() + egui::vec2(26.0, -2.0),
             rect.right_bottom() + egui::vec2(-26.0, -2.0)],
            egui::Stroke::new(1.4_f32,
                egui::Color32::from_rgba_unmultiplied(4, 10, 24, 70)));
        glass_specular(painter, rect);
    }

    fn lang(&self) -> &str {
        if i18n::is_known(&self.cfg.language) { &self.cfg.language } else { "de" }
    }
    fn de(&self) -> bool { self.lang() == "de" }
    fn currency_code(&self) -> &str {
        if CURRENCIES.iter().any(|(c, _, _)| *c == self.cfg.currency) {
            &self.cfg.currency
        } else if self.cfg.currency_usd {
            "USD"
        } else {
            "EUR"
        }
    }
    fn usd(&self) -> bool { self.currency_code() == "USD" }
    /// Real prices exist only in EUR/USD (Scryfall).
    fn has_prices(&self) -> bool {
        matches!(self.currency_code(), "EUR" | "USD")
    }
    fn eff_price(&self, card: &CardEntry) -> Option<f64> {
        match self.currency_code() {
            "EUR" => card.effective_price(false),
            "USD" => card.effective_price(true),
            _ => None,
        }
    }
    fn t<'a>(&self, en: &'a str, de: &'a str) -> &'a str {
        i18n::translate(self.lang(), en, de)
    }
    fn elapsed(&self) -> f32 { self.started.elapsed().as_secs_f32() }
    fn intro_active(&self) -> bool { !self.skip_intro && self.elapsed() < 2.0 }

    fn money(&self, v: Option<f64>) -> String {
        format_money_cur(v, self.currency_code())
    }

    fn persist(&mut self) {
        self.collection.saved_at = model::now_ms();
        sync::save_local_collection(&self.collection);
        sync::save_config(&self.cfg);
        self.dirty_sync = true;
        self.sync_now(false);
    }

    /// Write the shared file (Drive folder and/or Drive API).
    /// Reads before writing and merges, so a newer shared state from
    /// phone/web is never overwritten blindly.
    fn sync_now(&mut self, pull_first: bool) {
        if !self.cfg.sync_file.is_empty() {
            let path = PathBuf::from(&self.cfg.sync_file);
            match sync::read_sync_file(&path) {
                Ok(Some(remote)) => {
                    let merged = merge(&self.collection, &remote);
                    if merged.cards.len() != self.collection.cards.len()
                        || merged.total_cards() != self.collection.total_cards()
                    {
                        self.collection = merged;
                        sync::save_local_collection(&self.collection);
                    }
                }
                Ok(None) => {}
                Err(e) => {
                    self.status = format!("Sync file: {e}");
                    return;
                }
            }
            if !pull_first || self.dirty_sync {
                match sync::write_sync_file(&path, &self.collection) {
                    Ok(()) => {
                        self.dirty_sync = false;
                        self.status = self.t("Synced (Drive folder)", "Synchronisiert (Drive-Ordner)").into();
                    }
                    Err(e) => self.status = format!("Sync: {e}"),
                }
            }
        }
        if !self.cfg.google_refresh_token.is_empty() {
            let cfg = self.cfg.clone();
            let file = self.collection.clone();
            let tx = self.tx.clone();
            std::thread::spawn(move || {
                let msg = match sync::drive_download(&cfg) {
                    Ok(Some((_id, remote))) => {
                        let merged = merge(&file, &remote);
                        match sync::drive_upload(&cfg, &merged) {
                            Ok(new_id) => Msg::Status(format!("drive-ok:{new_id}")),
                            Err(e) => Msg::Status(format!("Drive: {e}")),
                        }
                    }
                    Ok(None) => match sync::drive_upload(&cfg, &file) {
                        Ok(new_id) => Msg::Status(format!("drive-ok:{new_id}")),
                        Err(e) => Msg::Status(format!("Drive: {e}")),
                    },
                    Err(e) => Msg::Status(format!("Drive: {e}")),
                };
                let _ = tx.send(msg);
            });
        }
    }

    fn drive_connected(&self) -> bool {
        (!self.cfg.sync_file.is_empty() && PathBuf::from(&self.cfg.sync_file).is_file())
            || !self.cfg.google_refresh_token.is_empty()
    }

    /// "Drive verbinden" = one click: first the automatic search in
    /// the usual Google Drive for Desktop folders; only if nothing
    /// is found, a blue guide dialog opens the one-time file pick.
    fn connect_drive(&mut self) {
        self.drive_action(DriveAction::Connect);
    }

    fn drive_action(&mut self, action: DriveAction) {
        if self.drive_connected() {
            self.run_drive_action(action);
            return;
        }
        if let Some(found) = sync::find_drive_sync_file() {
            self.cfg.sync_file = found.display().to_string();
            sync::save_config(&self.cfg);
            self.status = self.t(
                "Google Drive found automatically",
                "Google Drive automatisch gefunden",
            ).into();
            self.run_drive_action(action);
            return;
        }
        // Nothing found: clear blue guide + one-time file pick.
        self.pending_drive = action;
        self.show_drive_help = true;
    }

    fn run_drive_action(&mut self, action: DriveAction) {
        match action {
            DriveAction::Connect => {
                // Merge what is there, then sync (merge-guarded).
                self.sync_now(true);
                if self.status.is_empty() {
                    self.status = self.t(
                        "Google Drive connected",
                        "Google Drive verbunden",
                    ).into();
                }
                self.complete_prices_async();
            }
            DriveAction::Save => {
                self.dirty_sync = true;
                self.sync_now(false);
            }
            DriveAction::Load => {
                if !self.cfg.sync_file.is_empty() {
                    let path = PathBuf::from(&self.cfg.sync_file);
                    match sync::read_sync_file(&path) {
                        Ok(Some(remote)) => {
                            self.collection = merge(&self.collection, &remote);
                            sync::save_local_collection(&self.collection);
                            self.status = self.t(
                                "Loaded from Google Drive",
                                "Aus Google Drive geladen",
                            ).into();
                            self.complete_prices_async();
                        }
                        Ok(None) => {
                            self.status = self.t(
                                "No magic-sammlung.json there yet",
                                "Dort noch keine magic-sammlung.json",
                            ).into();
                        }
                        Err(e) => self.status = format!("Drive: {e}"),
                    }
                } else if !self.cfg.google_refresh_token.is_empty() {
                    let cfg = self.cfg.clone();
                    let tx = self.tx.clone();
                    std::thread::spawn(move || {
                        let _ = tx.send(Msg::RemoteCollection(sync::drive_download(&cfg)));
                    });
                } else {
                    self.drive_action(DriveAction::Load);
                }
            }
        }
    }

    fn complete_prices_async(&self) {
        if !self.has_prices() {
            return;
        }
        let targets: Vec<CardEntry> = self
            .collection
            .cards
            .iter()
            .filter(|c| self.eff_price(c).is_none() || c.type_line.is_empty())
            .cloned()
            .collect();
        if targets.is_empty() {
            return;
        }
        let tx = self.tx.clone();
        std::thread::spawn(move || {
            let mut done = Vec::new();
            for mut c in targets {
                if scryfall::complete_missing(&mut c) {
                    done.push(c);
                }
            }
            if !done.is_empty() {
                let _ = tx.send(Msg::CompletedPrices(done));
            }
        });
    }

    fn request_image(&mut self, ctx: &egui::Context, url: &str) {
        if url.is_empty() || self.textures.contains_key(url) || self.requested.contains(url)
            || self.failed.contains(url)
        {
            return;
        }
        self.requested.insert(url.to_string());
        let tx = self.tx.clone();
        let url = url.to_string();
        let ctx = ctx.clone();
        std::thread::spawn(move || {
            match scryfall::download_bytes(&url).and_then(|b| decode_image(&b)) {
                Ok(img) => { let _ = tx.send(Msg::Image(url, img)); }
                Err(_) => { let _ = tx.send(Msg::ImageFailed(url)); }
            }
            ctx.request_repaint();
        });
    }

    fn cover(&mut self, ctx: &egui::Context, card: &CardEntry, large: bool) -> Option<egui::TextureHandle> {
        let url = if large || card.image_small.is_empty() {
            card.image_url.clone()
        } else {
            card.image_small.clone()
        };
        if url.is_empty() || self.failed.contains(&url) {
            // Genuine Magic card back as replacement only.
            return self.card_back.clone();
        }
        if let Some(t) = self.textures.get(&url) {
            return Some(t.clone());
        }
        self.request_image(ctx, &url);
        self.card_back.clone()
    }

    fn visible_cards(&mut self) -> Vec<CardEntry> {
        // Cached: filtering+sorting+cloning all cards every frame
        // made scrolling crawl. Recompute only when an input changed.
        let key = format!(
            "{}|{:?}|{:?}|{}|{}|{}",
            self.search, self.color_filter, self.type_filter,
            self.sort.key(), self.collection.saved_at,
            self.collection.cards.len(),
        );
        if let Some((k, cards)) = &self.visible_cache {
            if *k == key {
                return cards.clone();
            }
        }
        let cards = self.compute_visible_cards();
        self.visible_cache = Some((key, cards.clone()));
        cards
    }

    fn compute_visible_cards(&self) -> Vec<CardEntry> {
        let q = self.search.trim().to_lowercase();
        let mut cards: Vec<CardEntry> = self
            .collection
            .cards
            .iter()
            .filter(|c| {
                if !type_matches(&self.type_filter, c) {
                    return false;
                }
                if !q.is_empty()
                    && !c.display_name().to_lowercase().contains(&q)
                    && !c.english_name.to_lowercase().contains(&q)
                    && !c.set.to_lowercase().contains(&q)
                {
                    return false;
                }
                // Colour identity (lands count via their identity).
                let identity: HashSet<&str> = if c.color_identity.is_empty() {
                    c.colors.iter().map(|s| s.as_str()).collect()
                } else {
                    c.color_identity.iter().map(|s| s.as_str()).collect()
                };
                for (color, state) in &self.color_filter {
                    let has = if *color == "C" {
                        identity.is_empty()
                    } else if *color == "M" {
                        identity.len() > 1
                    } else {
                        identity.contains(color)
                    };
                    match state {
                        1 if !has => return false,
                        2 if has => return false,
                        _ => {}
                    }
                }
                true
            })
            .cloned()
            .collect();
        let code = self.currency_code().to_string();
        let price = |c: &CardEntry| match code.as_str() {
            "EUR" => c.effective_price(false),
            "USD" => c.effective_price(true),
            _ => None,
        };
        match self.sort {
            Sort::Name => cards.sort_by(|a, b| a.display_name().cmp(b.display_name())),
            Sort::PriceDesc => cards.sort_by(|a, b| {
                price(b).partial_cmp(&price(a)).unwrap_or(std::cmp::Ordering::Equal)
            }),
            Sort::PriceAsc => cards.sort_by(|a, b| {
                match (price(a), price(b)) {
                    (Some(x), Some(y)) => x.partial_cmp(&y).unwrap(),
                    (Some(_), None) => std::cmp::Ordering::Less,
                    (None, Some(_)) => std::cmp::Ordering::Greater,
                    _ => std::cmp::Ordering::Equal,
                }
            }),
            Sort::Type => cards.sort_by(|a, b| {
                a.primary_type().rank().cmp(&b.primary_type().rank())
                    .then(a.type_line.cmp(&b.type_line))
                    .then(a.display_name().cmp(b.display_name()))
            }),
            Sort::Rarity => {
                let rank = |r: &str| match r { "mythic" => 0, "rare" => 1, "uncommon" => 2, "common" => 3, _ => 4 };
                cards.sort_by_key(|c| rank(&c.rarity));
            }
            Sort::Release => cards.sort_by(|a, b| b.released_at.cmp(&a.released_at)),
            Sort::Set => cards.sort_by(|a, b| a.set.cmp(&b.set).then(a.collector.cmp(&b.collector))),
            Sort::Quantity => cards.sort_by_key(|c| std::cmp::Reverse(c.count)),
            Sort::Added => cards.sort_by_key(|c| std::cmp::Reverse(c.added_at)),
        }
        cards
    }

    fn add_card(&mut self, mut card: CardEntry) {
        card.foil = self.add_foil;
        card.count = 1;
        card.added_at = model::now_ms();
        if let Some(existing) = self.collection.cards.iter_mut().find(|c| c.key() == card.key()) {
            existing.count += 1;
        } else {
            self.collection.cards.insert(0, card);
        }
        self.persist();
        self.complete_prices_async();
    }

    fn export_text(&self, csv: bool) -> String {
        let mut out = String::new();
        if csv {
            out.push_str("Count,Name,Edition,Collector Number,Foil,Language,Price\n");
            for c in &self.collection.cards {
                let price = self.eff_price(c).map(|p| format!("{p:.2}")).unwrap_or_default();
                out.push_str(&format!(
                    "{},\"{}\",{},{},{},{},{}\n",
                    c.count,
                    c.display_name().replace('"', "\"\""),
                    c.set, c.collector,
                    if c.foil { "foil" } else { "" },
                    c.lang, price
                ));
            }
        } else {
            out.push_str("MTG Collection\n");
            for c in &self.collection.cards {
                out.push_str(&format!(
                    "{} {} ({}) {}{}\n",
                    c.count, c.display_name(), c.set, c.collector,
                    if c.foil { " *F*" } else { "" }
                ));
            }
        }
        out
    }

    fn open_export(&mut self, csv: bool) {
        let name = if csv { "mtg-collection.csv" } else { "mtg-collection.txt" };
        let dir = std::env::var("USERPROFILE")
            .map(|h| PathBuf::from(h).join("Downloads"))
            .unwrap_or_else(|_| PathBuf::from("."));
        self.export_path = dir.join(name).display().to_string();
        self.export_csv = Some(csv);
    }
}

/// Money display, never negative: -0.0 and any negative/NaN value
/// normalise to "0,00 €" / "$0.00", never "-0,00 €".
fn format_money(v: Option<f64>, usd: bool) -> String {
    match v {
        Some(p) => {
            let p = if p.is_finite() && p > 0.0 { p } else { 0.0 };
            // Round to cents first so e.g. 0.004 cannot print 0,00
            // with a stray sign either.
            let p = (p * 100.0).round() / 100.0;
            if usd {
                format!("${p:.2}")
            } else {
                format!("{p:.2} €").replace('.', ",")
            }
        }
        None if usd => "– $".into(),
        None => "– €".into(),
    }
}

/// Money in any of the eleven currencies. Only EUR/USD ever
/// carry a real value; the others show an honest "– <symbol>".
fn format_money_cur(v: Option<f64>, code: &str) -> String {
    match code {
        "EUR" => format_money(v, false),
        "USD" => format_money(v, true),
        _ => match v {
            Some(p) if p.is_finite() && p > 0.0 => {
                format!("{p:.2} {}", currency_symbol(code)).replace('.', ",")
            }
            _ => format!("– {}", currency_symbol(code)),
        },
    }
}

fn decode_image(bytes: &[u8]) -> Result<egui::ColorImage, String> {
    let img = image::load_from_memory(bytes).map_err(|e| e.to_string())?.to_rgba8();
    let (w, h) = img.dimensions();
    Ok(egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw()))
}

fn load_embedded(ctx: &egui::Context, name: &str, bytes: &[u8]) -> Option<egui::TextureHandle> {
    decode_image(bytes).ok().map(|img| ctx.load_texture(name, img, egui::TextureOptions::LINEAR))
}

/// Deep-blue shimmer background: the web version's exact
/// `--shimmer-bg` recipe (theme.css), layer for layer — dark
/// radial base (#162F57 centre -> #0C1A32 -> #050A14), four
/// strong blue/cyan/indigo corner glows and the two diagonal
/// sheen bands (115deg sky/white, 245deg indigo) that put the
/// bright sheen through the middle. NOT flat blue-grey and not
/// plain blue (Jens, 23.12.2026: the Rust background was flat
/// blue-grey, unlike web/APK). `lw`/`lh` are the logical window
/// size, because the CSS gradient radii are viewport pixels;
/// the texture itself is rendered at half resolution.
/// Pre-rendered once into a texture (regenerated only on
/// resize): painting hundreds of translucent slices every
/// frame made scrolling crawl.
fn background_image(w: usize, h: usize, lw: f32, lh: f32) -> egui::ColorImage {
    // Source-over composite of one translucent layer.
    fn over(base: (f32, f32, f32), rgb: (f32, f32, f32), a: f32)
        -> (f32, f32, f32)
    {
        let a = a.clamp(0.0, 1.0);
        (base.0 + (rgb.0 - base.0) * a,
         base.1 + (rgb.1 - base.1) * a,
         base.2 + (rgb.2 - base.2) * a)
    }
    // CSS linear-gradient position of a point: angle 0deg points
    // up, 90deg right; stops are fractions along that axis.
    fn linear_t(x: f32, y: f32, lw: f32, lh: f32, deg: f32) -> f32 {
        let rad = deg.to_radians();
        let (dx, dy) = (rad.sin(), -rad.cos());
        let len = (lw * dx).abs() + (lh * dy).abs();
        0.5 + ((x - lw / 2.0) * dx + (y - lh / 2.0) * dy) / len.max(1.0)
    }
    // Piecewise-linear colour stops: (position, rgb, alpha).
    fn stops(t: f32, stops: &[(f32, (f32, f32, f32), f32)])
        -> ((f32, f32, f32), f32)
    {
        if t <= stops[0].0 {
            return (stops[0].1, stops[0].2);
        }
        for pair in stops.windows(2) {
            let (p0, c0, a0) = pair[0];
            let (p1, c1, a1) = pair[1];
            if t <= p1 {
                let k0 = if p1 > p0 { (t - p0) / (p1 - p0) } else { 0.0 };
                let k = k0 * k0 * (3.0 - 2.0 * k0); // smoothstep: no kink/banding
                return ((c0.0 + (c1.0 - c0.0) * k,
                         c0.1 + (c1.1 - c0.1) * k,
                         c0.2 + (c1.2 - c0.2) * k),
                        a0 + (a1 - a0) * k);
            }
        }
        let last = stops[stops.len() - 1];
        (last.1, last.2)
    }
    // Corner glows, bottom layer first (CSS lists top first):
    // (cx fraction, cy fraction, rx px, ry px, rgb, alpha),
    // fading to transparent at 70 % of the ellipse.
    let glows = [
        (-0.08, 1.04, 560.0, 460.0, (99.0, 102.0, 241.0), 0.38),
        (1.04, 1.08, 660.0, 520.0, (37.0, 99.0, 235.0), 0.40),
        (1.06, 0.12, 560.0, 440.0, (34.0, 211.0, 238.0), 0.34),
        (0.04, -0.12, 620.0, 480.0, (56.0, 132.0, 255.0), 0.42),
    ];
    let mut pixels = Vec::with_capacity(w * h);
    for yy in 0..h {
        for xx in 0..w {
            let x = (xx as f32 + 0.5) / w.max(1) as f32 * lw;
            let y = (yy as f32 + 0.5) / h.max(1) as f32 * lh;
            // Radial base: 680px circle at 50% 44%.
            let dist = ((x - 0.50 * lw).powi(2)
                + (y - 0.44 * lh).powi(2)).sqrt() / 680.0;
            let (mut rgb, _) = stops(dist, &[
                (0.0, (22.0, 47.0, 87.0), 1.0),    // #162F57
                (0.55, (12.0, 26.0, 50.0), 1.0),   // #0C1A32
                (1.0, (5.0, 10.0, 20.0), 1.0),     // #050A14
            ]);
            for (cx, cy, rx, ry, glow, alpha) in glows {
                let e = (((x - cx * lw) / rx).powi(2)
                    + ((y - cy * lh) / ry).powi(2)).sqrt();
                let q = (1.0 - e / 0.70).clamp(0.0, 1.0);
                let a = alpha * q * q * (3.0 - 2.0 * q);
                rgb = over(rgb, glow, a);
            }
            // 245deg indigo band, then 115deg sky/white band.
            let (c, a) = stops(linear_t(x, y, lw, lh, 245.0), &[
                (0.26, (129.0, 140.0, 248.0), 0.0),
                (0.39, (129.0, 140.0, 248.0), 0.28),
                (0.49, (219.0, 234.0, 254.0), 0.38),
                (0.59, (99.0, 102.0, 241.0), 0.16),
                (0.74, (99.0, 102.0, 241.0), 0.0),
            ]);
            rgb = over(rgb, c, a);
            let (c, a) = stops(linear_t(x, y, lw, lh, 115.0), &[
                (0.20, (125.0, 211.0, 252.0), 0.0),
                (0.33, (125.0, 211.0, 252.0), 0.24),
                (0.43, (255.0, 255.0, 255.0), 0.44),
                (0.52, (186.0, 230.0, 253.0), 0.22),
                (0.66, (186.0, 230.0, 253.0), 0.0),
            ]);
            rgb = over(rgb, c, a);
            pixels.push(egui::Color32::from_rgb(
                rgb.0.clamp(0.0, 255.0) as u8,
                rgb.1.clamp(0.0, 255.0) as u8,
                rgb.2.clamp(0.0, 255.0) as u8,
            ));
        }
    }
    egui::ColorImage::new([w, h], pixels)
}

/// Liquid-glass panel texture, the web `.apk-glass-panel` recipe,
/// rendered with real effort (Jens 23.12.2026: the old glass
/// looked cheap/half-finished, single points visible where only
/// a sheen should be, wants much more softening/blur):
/// the panel is computed per pixel at 3x supersampling and then
/// box-blurred down to the target size (a genuine blur of the
/// sheen, rim and corners), with a wide gaussian diagonal sheen,
/// a second fainter counter-sheen, top light, inner rim light
/// fading smoothly inward, bottom depth and a soft corner
/// falloff — no hard stripe, no grain, no visible steps.
/// Translucent (alpha ~.42 top -> .56 bottom) so the background
/// glow and cards scrolling underneath shine through. Honest
/// egui limit: there is no backdrop blur in egui, so what is
/// behind the panel stays sharp instead of blurred like the web
/// version; the glass surface itself is fully softened.
fn glass_panel_image(w: usize, h: usize, lw: f32, lh: f32)
    -> egui::ColorImage
{
    const SS: usize = 3; // supersampling factor, blurred down
    let radius = 24.0;
    // Accumulate premultiplied-ish RGBA at target resolution.
    let mut acc = vec![[0.0f32; 4]; w * h];
    for sy in 0..h * SS {
        for sx in 0..w * SS {
            let x = (sx as f32 + 0.5) / (w * SS) as f32 * lw;
            let y = (sy as f32 + 0.5) / (h * SS) as f32 * lh;
            let cx = x.clamp(radius, lw - radius);
            let cy = y.clamp(radius, lh - radius);
            let corner = ((x - cx).powi(2) + (y - cy).powi(2)).sqrt();
            // Soft corner falloff over ~3 px, smoothstepped.
            let e0 = ((radius + 1.5 - corner) / 3.0).clamp(0.0, 1.0);
            let edge = e0 * e0 * (3.0 - 2.0 * e0);
            if edge <= 0.0 {
                continue;
            }
            // Translucent vertical gradient, smoothstepped.
            let t = (y / lh.max(1.0)).clamp(0.0, 1.0);
            let tt = t * t * (3.0 - 2.0 * t);
            let (mut r, mut g, mut b, mut a) = (
                86.0 + (20.0 - 86.0) * tt,
                118.0 + (38.0 - 118.0) * tt,
                166.0 + (72.0 - 166.0) * tt,
                0.42 + (0.56 - 0.42) * tt,
            );
            // Wide gaussian diagonal sheen + faint counter-sheen:
            // a soft light wash, never a stripe or points.
            let rad = 115.0f32.to_radians();
            let (dx, dy) = (rad.sin(), -rad.cos());
            let len = (lw * dx).abs() + (lh * dy).abs();
            let lt = 0.5 + ((x - lw / 2.0) * dx
                + (y - lh / 2.0) * dy) / len.max(1.0);
            let sheen = 0.17 * (-((lt - 0.40) / 0.24).powi(2)).exp()
                + 0.06 * (-((lt - 0.72) / 0.16).powi(2)).exp();
            let (sr, sg, sb) = (208.0, 234.0, 255.0);
            r += (sr - r) * sheen;
            g += (sg - g) * sheen;
            b += (sb - b) * sheen;
            a += (1.0 - a) * sheen * 0.45;
            // Broad top light fading far down (light through glass).
            let top_glow = 0.12 * (-y / (lh.max(1.0) * 0.55)).exp();
            r += (238.0 - r) * top_glow;
            g += (248.0 - g) * top_glow;
            b += (255.0 - b) * top_glow;
            // Inner rim light, fading smoothly ~14 px inward.
            let rim_d = x.min(lw - x).min(y).min(lh - y).max(0.0);
            let rim = 0.13 * (-rim_d / 11.0).exp();
            r += (232.0 - r) * rim;
            g += (244.0 - g) * rim;
            b += (255.0 - b) * rim;
            a += (1.0 - a) * rim * 0.4;
            // Bottom depth: smooth, slightly darker + more opaque.
            let d0 = ((y - lh * 0.62) / (lh * 0.38).max(1.0))
                .clamp(0.0, 1.0);
            let depth = 0.11 * d0 * d0 * (3.0 - 2.0 * d0);
            r *= 1.0 - depth;
            g *= 1.0 - depth;
            b *= 1.0 - depth;
            a += (1.0 - a) * depth * 0.35;
            let cell = &mut acc[(sy / SS) * w + (sx / SS)];
            let wgt = edge / (SS * SS) as f32;
            cell[0] += r * a * wgt;
            cell[1] += g * a * wgt;
            cell[2] += b * a * wgt;
            cell[3] += a * wgt;
        }
    }
    // One extra 3x3 blur pass over the downsampled texture so
    // even the last gradient step melts away (Weichzeichnung).
    let mut blurred = acc.clone();
    for yy in 0..h {
        for xx in 0..w {
            let mut sum = [0.0f32; 4];
            let mut n = 0.0f32;
            for dy in -1i32..=1 {
                for dx in -1i32..=1 {
                    let (nx, ny) = (xx as i32 + dx, yy as i32 + dy);
                    if nx >= 0 && ny >= 0
                        && (nx as usize) < w && (ny as usize) < h
                    {
                        let c = acc[ny as usize * w + nx as usize];
                        let wgt = if dx == 0 && dy == 0 { 4.0 }
                            else if dx == 0 || dy == 0 { 2.0 }
                            else { 1.0 };
                        for k in 0..4 { sum[k] += c[k] * wgt; }
                        n += wgt;
                    }
                }
            }
            for k in 0..4 { blurred[yy * w + xx][k] = sum[k] / n; }
        }
    }
    let pixels = blurred.iter().map(|c| {
        let a = c[3].clamp(0.0, 1.0);
        let un = |v: f32| if a > 0.001 {
            (v / a).clamp(0.0, 255.0) as u8
        } else { 0 };
        egui::Color32::from_rgba_unmultiplied(
            un(c[0]), un(c[1]), un(c[2]), (a * 255.0) as u8)
    }).collect();
    egui::ColorImage::new([w, h], pixels)
}

/// Card-grid geometry: columns of ~196 px, tiles stretched so
/// the row fills the content width exactly — same left/right
/// edges as the filter panel above, cards centred under it,
/// no leftover gap on the right. Returns (cols, tile width,
/// gap, row height incl. name/price lines).
fn grid_geometry(avail: f32) -> (usize, f32, f32, f32) {
    let gap = 16.0;
    let cols = (((avail + gap) / (184.0 + gap)).floor() as usize).max(1);
    let tile_w = (avail - gap * (cols - 1) as f32) / cols as f32;
    let row_h = tile_w * 246.0 / 176.0 + 50.0;
    (cols, tile_w, gap, row_h)
}

/// Gold sparkles around the total while it counts up: the web
/// version's ten four-point stars at their exact positions
/// (VALUE_SPARKLES in App.tsx), twinkling in place with a soft
/// glow, then fading out with the end of the count. `rect` is
/// the amount itself; the web layer insets -6px/-14px around it.
fn sparkles(painter: &egui::Painter, rect: egui::Rect, time: f32,
            fade: f32) {
    // (left %, top %, size px, delay s) — web VALUE_SPARKLES.
    const STARS: [(f32, f32, f32, f32); 10] = [
        (-4.0, 6.0, 15.0, 0.0), (7.0, -16.0, 11.0, 0.22),
        (18.0, 72.0, 12.0, 0.45), (30.0, -20.0, 16.0, 0.12),
        (44.0, 82.0, 10.0, 0.6), (57.0, -18.0, 12.0, 0.34),
        (69.0, 76.0, 15.0, 0.05), (81.0, -14.0, 11.0, 0.52),
        (92.0, 66.0, 13.0, 0.28), (101.0, 2.0, 16.0, 0.16),
    ];
    let layer = rect.expand2(egui::vec2(14.0, 6.0));
    for (left, top, size, delay) in STARS {
        // Web twinkle: 0.9 s ease-in-out alternate, scale
        // 0.3 -> 1.15, opacity 0 -> 1 -> 0.25.
        let phase = ((time + delay) / 0.9).fract();
        let tri = if phase < 0.45 {
            phase / 0.45
        } else {
            1.0 - (phase - 0.45) / 0.55 * 0.75
        };
        let scale = 0.3 + 0.85 * tri;
        let alpha = (tri * fade).clamp(0.0, 1.0);
        if alpha <= 0.01 {
            continue;
        }
        let c = egui::pos2(
            layer.left() + layer.width() * left / 100.0,
            layer.top() + layer.height() * top / 100.0,
        );
        let r = size * scale / 2.0;
        // Four-point star (web path M12 0 L14.6 9.4 L24 12 ...),
        // drawn as a filled polygon plus a faint glow copy.
        let star = |radius: f32| {
            let inner = radius * 0.217;
            let mut pts = Vec::with_capacity(8);
            for i in 0..8 {
                let ang = i as f32 * std::f32::consts::FRAC_PI_4
                    - std::f32::consts::FRAC_PI_2;
                let rad = if i % 2 == 0 { radius } else { inner * 1.414 };
                pts.push(c + egui::vec2(ang.cos() * rad, ang.sin() * rad));
            }
            pts
        };
        radial_glow(painter, c, r * 2.4, r * 2.4,
            (240, 195, 92), (alpha * 52.0) as u8);
        painter.add(egui::Shape::convex_polygon(
            star(r),
            egui::Color32::from_rgba_unmultiplied(
                246, 212, 124, (alpha * 255.0) as u8),
            egui::Stroke::NONE));
    }
}

/// Count-up easing: slow-fast-slow, so the money visibly counts
/// over the whole ~2.5 s. (The old cubic ease-out reached ~78 %
/// after 0.4 of the time and looked like a jump, not counting.)
fn count_eased(t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    if t < 0.5 {
        4.0 * t * t * t
    } else {
        1.0 - ((-2.0 * t + 2.0).powi(3)) / 2.0
    }
}

/// Shown total during the count-up: never negative, ends exactly
/// at the real value.
fn count_shown(total: f64, t: f32) -> f64 {
    let total = if total.is_finite() && total > 0.0 { total } else { 0.0 };
    if t >= 1.0 {
        total
    } else {
        (total * count_eased(t) as f64).clamp(0.0, total)
    }
}

/// Embedded fallback font (subset of Noto Sans CJK, OFL, see
/// assets/fonts/) so Japanese, Korean, Simplified/Traditional
/// Chinese and Russian render readably on every Windows PC
/// without any extra step. egui's default fonts have no CJK.
fn install_fonts(ctx: &egui::Context) {
    let mut fonts = egui::FontDefinitions::default();
    fonts.font_data.insert(
        "noto-cjk".to_owned(),
        egui::FontData::from_static(include_bytes!(
            "../assets/fonts/NotoSansCJK-subset.ttf")).into(),
    );
    for family in [egui::FontFamily::Proportional, egui::FontFamily::Monospace] {
        fonts.families.entry(family).or_default().push("noto-cjk".to_owned());
    }
    ctx.set_fonts(fonts);
}
#[derive(Clone, Copy, PartialEq)]
enum Flag { De, Gb, Us, Eu, Es, Fr, It, Pt, Jp, Kr, Ru, Cn, Tw, Au, Ca, Ch, Hk, Sg, Se }

/// Real straight flag rectangle (drawn, not an emoji), as in the
/// web version's settings.
fn draw_flag(painter: &egui::Painter, rect: egui::Rect, flag: Flag) {
    let clip = painter.with_clip_rect(rect);
    let (w, h) = (rect.width(), rect.height());
    let stripe = |y0: f32, y1: f32, c: egui::Color32| {
        clip.rect_filled(egui::Rect::from_min_max(
            egui::pos2(rect.left(), rect.top() + h * y0),
            egui::pos2(rect.right(), rect.top() + h * y1)), 0.0, c);
    };
    match flag {
        Flag::De => {
            stripe(0.0, 1.0 / 3.0, egui::Color32::from_rgb(20, 20, 20));
            stripe(1.0 / 3.0, 2.0 / 3.0, egui::Color32::from_rgb(221, 0, 0));
            stripe(2.0 / 3.0, 1.0, egui::Color32::from_rgb(255, 204, 0));
        }
        Flag::Gb => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(1, 33, 105));
            let white = egui::Color32::WHITE;
            let red = egui::Color32::from_rgb(200, 16, 46);
            clip.line_segment([rect.left_top(), rect.right_bottom()], egui::Stroke::new(h * 0.22, white));
            clip.line_segment([rect.left_bottom(), rect.right_top()], egui::Stroke::new(h * 0.22, white));
            clip.line_segment([rect.left_top(), rect.right_bottom()], egui::Stroke::new(h * 0.08, red));
            clip.line_segment([rect.left_bottom(), rect.right_top()], egui::Stroke::new(h * 0.08, red));
            clip.rect_filled(egui::Rect::from_center_size(rect.center(), egui::vec2(w, h * 0.34)), 0.0, white);
            clip.rect_filled(egui::Rect::from_center_size(rect.center(), egui::vec2(w * 0.20, h)), 0.0, white);
            clip.rect_filled(egui::Rect::from_center_size(rect.center(), egui::vec2(w, h * 0.20)), 0.0, red);
            clip.rect_filled(egui::Rect::from_center_size(rect.center(), egui::vec2(w * 0.12, h)), 0.0, red);
        }
        Flag::Us => {
            for i in 0..7 {
                stripe(i as f32 / 7.0, (i + 1) as f32 / 7.0,
                    if i % 2 == 0 { egui::Color32::from_rgb(179, 34, 52) } else { egui::Color32::WHITE });
            }
            let canton = egui::Rect::from_min_size(rect.min, egui::vec2(w * 0.42, h * 4.0 / 7.0));
            clip.rect_filled(canton, 0.0, egui::Color32::from_rgb(10, 49, 97));
            for row in 0..3 {
                for col in 0..4 {
                    clip.circle_filled(
                        canton.min + egui::vec2(canton.width() * (0.14 + col as f32 * 0.24),
                                                canton.height() * (0.2 + row as f32 * 0.3)),
                        h * 0.045, egui::Color32::WHITE);
                }
            }
        }
        Flag::Eu => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(0, 51, 153));
            for i in 0..12 {
                let a = i as f32 * std::f32::consts::TAU / 12.0;
                clip.circle_filled(
                    rect.center() + egui::vec2(a.cos() * w * 0.30, a.sin() * h * 0.32),
                    h * 0.06, egui::Color32::from_rgb(255, 204, 0));
            }
        }
        Flag::Es => {
            stripe(0.0, 0.25, egui::Color32::from_rgb(170, 21, 27));
            stripe(0.25, 0.75, egui::Color32::from_rgb(241, 191, 0));
            stripe(0.75, 1.0, egui::Color32::from_rgb(170, 21, 27));
        }
        Flag::Fr => {
            let v = |x0: f32, x1: f32, c: egui::Color32| {
                clip.rect_filled(egui::Rect::from_min_max(
                    egui::pos2(rect.left() + w * x0, rect.top()),
                    egui::pos2(rect.left() + w * x1, rect.bottom())), 0.0, c);
            };
            v(0.0, 1.0 / 3.0, egui::Color32::from_rgb(0, 85, 164));
            v(1.0 / 3.0, 2.0 / 3.0, egui::Color32::WHITE);
            v(2.0 / 3.0, 1.0, egui::Color32::from_rgb(239, 65, 53));
        }
        Flag::It => {
            let v = |x0: f32, x1: f32, c: egui::Color32| {
                clip.rect_filled(egui::Rect::from_min_max(
                    egui::pos2(rect.left() + w * x0, rect.top()),
                    egui::pos2(rect.left() + w * x1, rect.bottom())), 0.0, c);
            };
            v(0.0, 1.0 / 3.0, egui::Color32::from_rgb(0, 140, 69));
            v(1.0 / 3.0, 2.0 / 3.0, egui::Color32::WHITE);
            v(2.0 / 3.0, 1.0, egui::Color32::from_rgb(205, 33, 42));
        }
        Flag::Pt => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(218, 41, 28));
            clip.rect_filled(egui::Rect::from_min_size(rect.min,
                egui::vec2(w * 0.4, h)), 0.0,
                egui::Color32::from_rgb(4, 106, 56));
            let c = egui::pos2(rect.left() + w * 0.4, rect.center().y);
            clip.circle_filled(c, h * 0.30, egui::Color32::from_rgb(255, 225, 0));
            clip.circle_filled(c, h * 0.19, egui::Color32::from_rgb(218, 41, 28));
            clip.circle_filled(c, h * 0.10, egui::Color32::WHITE);
        }
        Flag::Jp => {
            clip.rect_filled(rect, 0.0, egui::Color32::WHITE);
            clip.circle_filled(rect.center(), h * 0.30,
                egui::Color32::from_rgb(188, 0, 45));
        }
        Flag::Kr => {
            clip.rect_filled(rect, 0.0, egui::Color32::WHITE);
            // Taegeuk: red top half, blue bottom half.
            let c = rect.center();
            let r = h * 0.30;
            clip.circle_filled(c, r, egui::Color32::from_rgb(0, 71, 160));
            clip.rect_filled(egui::Rect::from_min_max(
                egui::pos2(c.x - r, c.y - r), egui::pos2(c.x + r, c.y)),
                0.0, egui::Color32::from_rgb(205, 46, 58));
            clip.circle_filled(egui::pos2(c.x - r * 0.5, c.y), r * 0.5,
                egui::Color32::from_rgb(205, 46, 58));
            clip.circle_filled(egui::pos2(c.x + r * 0.5, c.y), r * 0.5,
                egui::Color32::from_rgb(0, 71, 160));
            // Four trigrams (black bars) in the corners.
            let black = egui::Color32::from_rgb(20, 20, 20);
            for (cx, cy) in [(0.16, 0.20), (0.84, 0.20), (0.16, 0.80), (0.84, 0.80)] {
                for row in 0..3 {
                    clip.rect_filled(egui::Rect::from_center_size(
                        egui::pos2(rect.left() + w * cx,
                                   rect.top() + h * (cy + (row as f32 - 1.0) * 0.11)),
                        egui::vec2(w * 0.16, h * 0.055)), 0.0, black);
                }
            }
        }
        Flag::Ru => {
            stripe(0.0, 1.0 / 3.0, egui::Color32::WHITE);
            stripe(1.0 / 3.0, 2.0 / 3.0, egui::Color32::from_rgb(0, 57, 166));
            stripe(2.0 / 3.0, 1.0, egui::Color32::from_rgb(213, 43, 30));
        }
        Flag::Cn => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(222, 41, 16));
            let yellow = egui::Color32::from_rgb(255, 222, 0);
            clip.circle_filled(egui::pos2(rect.left() + w * 0.20, rect.top() + h * 0.30),
                h * 0.16, yellow);
            for (fx, fy) in [(0.38, 0.12), (0.43, 0.28), (0.43, 0.46), (0.38, 0.62)] {
                clip.circle_filled(
                    egui::pos2(rect.left() + w * fx, rect.top() + h * fy),
                    h * 0.07, yellow);
            }
        }
        Flag::Tw => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(254, 0, 0));
            let canton = egui::Rect::from_min_size(rect.min,
                egui::vec2(w * 0.5, h * 0.5));
            clip.rect_filled(canton, 0.0, egui::Color32::from_rgb(0, 0, 149));
            // White sun: disc with twelve rays.
            let c = canton.center();
            for i in 0..12 {
                let a = i as f32 * std::f32::consts::TAU / 12.0;
                clip.line_segment(
                    [c + egui::vec2(a.cos() * h * 0.10, a.sin() * h * 0.10),
                     c + egui::vec2(a.cos() * h * 0.20, a.sin() * h * 0.20)],
                    egui::Stroke::new(h * 0.045, egui::Color32::WHITE));
            }
            clip.circle_filled(c, h * 0.11, egui::Color32::WHITE);
        }
        Flag::Au => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(0, 36, 125));
            // Union Jack canton (simplified) + white stars.
            let canton = egui::Rect::from_min_size(rect.min, egui::vec2(w * 0.5, h * 0.5));
            clip.rect_filled(canton, 0.0, egui::Color32::from_rgb(1, 33, 105));
            clip.line_segment([canton.left_top(), canton.right_bottom()],
                egui::Stroke::new(h * 0.10, egui::Color32::WHITE));
            clip.line_segment([canton.left_bottom(), canton.right_top()],
                egui::Stroke::new(h * 0.10, egui::Color32::WHITE));
            clip.rect_filled(egui::Rect::from_center_size(canton.center(),
                egui::vec2(canton.width(), h * 0.14)), 0.0, egui::Color32::WHITE);
            clip.rect_filled(egui::Rect::from_center_size(canton.center(),
                egui::vec2(w * 0.09, canton.height())), 0.0, egui::Color32::WHITE);
            clip.rect_filled(egui::Rect::from_center_size(canton.center(),
                egui::vec2(canton.width(), h * 0.08)), 0.0,
                egui::Color32::from_rgb(200, 16, 46));
            clip.rect_filled(egui::Rect::from_center_size(canton.center(),
                egui::vec2(w * 0.05, canton.height())), 0.0,
                egui::Color32::from_rgb(200, 16, 46));
            for (fx, fy) in [(0.25, 0.78), (0.75, 0.25), (0.75, 0.55), (0.68, 0.80), (0.85, 0.68)] {
                clip.circle_filled(egui::pos2(rect.left() + w * fx, rect.top() + h * fy),
                    h * 0.07, egui::Color32::WHITE);
            }
        }
        Flag::Ca => {
            clip.rect_filled(rect, 0.0, egui::Color32::WHITE);
            let red = egui::Color32::from_rgb(255, 0, 0);
            clip.rect_filled(egui::Rect::from_min_size(rect.min, egui::vec2(w * 0.25, h)), 0.0, red);
            clip.rect_filled(egui::Rect::from_min_size(
                egui::pos2(rect.right() - w * 0.25, rect.top()), egui::vec2(w * 0.25, h)), 0.0, red);
            // Maple leaf, simplified as a red star/diamond.
            let c = rect.center();
            clip.circle_filled(c, h * 0.16, red);
            for i in 0..5 {
                let a = -std::f32::consts::FRAC_PI_2 + i as f32 * std::f32::consts::TAU / 5.0;
                clip.line_segment([c, c + egui::vec2(a.cos() * h * 0.30, a.sin() * h * 0.30)],
                    egui::Stroke::new(h * 0.09, red));
            }
        }
        Flag::Ch => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(218, 41, 28));
            clip.rect_filled(egui::Rect::from_center_size(rect.center(),
                egui::vec2(w * 0.52, h * 0.20)), 0.0, egui::Color32::WHITE);
            clip.rect_filled(egui::Rect::from_center_size(rect.center(),
                egui::vec2(w * 0.20, h * 0.62)), 0.0, egui::Color32::WHITE);
        }
        Flag::Hk => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(222, 41, 16));
            // White bauhinia flower, simplified petals.
            let c = rect.center();
            for i in 0..5 {
                let a = -std::f32::consts::FRAC_PI_2 + i as f32 * std::f32::consts::TAU / 5.0;
                clip.circle_filled(c + egui::vec2(a.cos() * h * 0.20, a.sin() * h * 0.20),
                    h * 0.15, egui::Color32::WHITE);
            }
            clip.circle_filled(c, h * 0.08, egui::Color32::from_rgb(222, 41, 16));
        }
        Flag::Sg => {
            stripe(0.0, 0.5, egui::Color32::from_rgb(239, 51, 64));
            stripe(0.5, 1.0, egui::Color32::WHITE);
            let c = egui::pos2(rect.left() + w * 0.20, rect.top() + h * 0.25);
            clip.circle_filled(c, h * 0.17, egui::Color32::WHITE);
            clip.circle_filled(c + egui::vec2(w * 0.05, 0.0), h * 0.15,
                egui::Color32::from_rgb(239, 51, 64));
            for (fx, fy) in [(0.36, 0.14), (0.44, 0.24), (0.36, 0.36), (0.28, 0.24)] {
                clip.circle_filled(egui::pos2(rect.left() + w * fx, rect.top() + h * fy),
                    h * 0.045, egui::Color32::WHITE);
            }
        }
        Flag::Se => {
            clip.rect_filled(rect, 0.0, egui::Color32::from_rgb(0, 106, 167));
            let yellow = egui::Color32::from_rgb(254, 204, 0);
            clip.rect_filled(egui::Rect::from_min_size(
                egui::pos2(rect.left() + w * 0.28, rect.top()), egui::vec2(w * 0.16, h)), 0.0, yellow);
            clip.rect_filled(egui::Rect::from_min_size(
                egui::pos2(rect.left(), rect.top() + h * 0.40), egui::vec2(w, h * 0.20)), 0.0, yellow);
        }
    }
    painter.rect_stroke(rect, 2.0, egui::Stroke::new(1.0_f32, egui::Color32::from_rgba_unmultiplied(255, 255, 255, 90)),
        egui::StrokeKind::Inside);
}

fn flag_for_lang(code: &str) -> Flag {
    match code {
        "de" => Flag::De, "es" => Flag::Es, "fr" => Flag::Fr,
        "it" => Flag::It, "pt" => Flag::Pt, "ja" => Flag::Jp,
        "ko" => Flag::Kr, "ru" => Flag::Ru,
        "zh-Hans" => Flag::Cn, "zh-Hant" => Flag::Tw,
        _ => Flag::Gb,
    }
}

/// The eleven largest standard currencies (same count as the
/// eleven languages, Jens 23.12.2026), each with its real
/// straight flag. Real card prices exist only in EUR and USD
/// (Scryfall); the others honestly show "–" instead of an
/// invented conversion.
const CURRENCIES: [(&str, &str, Flag); 11] = [
    ("EUR", "€ Euro", Flag::Eu),
    ("USD", "$ US Dollar", Flag::Us),
    ("JPY", "¥ Yen", Flag::Jp),
    ("GBP", "£ Pound", Flag::Gb),
    ("CNY", "¥ Yuan", Flag::Cn),
    ("AUD", "A$ Dollar (AU)", Flag::Au),
    ("CAD", "C$ Dollar (CA)", Flag::Ca),
    ("CHF", "CHF Franken", Flag::Ch),
    ("HKD", "HK$ Dollar (HK)", Flag::Hk),
    ("SGD", "S$ Dollar (SG)", Flag::Sg),
    ("SEK", "kr Krona", Flag::Se),
];

fn currency_symbol(code: &str) -> &'static str {
    match code {
        "EUR" => "€", "USD" => "$", "JPY" => "¥", "GBP" => "£",
        "CNY" => "¥", "AUD" => "A$", "CAD" => "C$", "CHF" => "CHF",
        "HKD" => "HK$", "SGD" => "S$", "SEK" => "kr",
        _ => "€",
    }
}


/// Glass strength per disc kind: (gloss, rim, specular) alphas.
/// Colour discs keep the strong, beautiful glass Jens praised;
/// type discs are deliberately much subtler (open note of
/// 23.12.2026: glass at the colours is super, at creature /
/// instant / sorcery etc. it was a bit too krass).
fn glass_strength(kind: u8) -> (u8, u8, u8) {
    match kind {
        0 => (58, 112, 108), // colour discs: strong glass
        _ => (16, 58, 40),    // type/emblem discs: subtle
    }
}

/// Smooth radial glow as a triangle-fan mesh with vertex
/// colours: egui interpolates the colour across every triangle,
/// so the falloff is continuous — no concentric rings, no
/// single points, only a soft sheen (Jens 23.12.2026).
fn radial_glow(painter: &egui::Painter, center: egui::Pos2,
               rx: f32, ry: f32, rgb: (u8, u8, u8), alpha: u8) {
    const SEG: usize = 72;
    // (radius fraction, alpha fraction) — gaussian-ish falloff.
    const RINGS: [(f32, f32); 5] = [
        (0.0, 1.0), (0.35, 0.72), (0.62, 0.38),
        (0.85, 0.13), (1.0, 0.0),
    ];
    let mut mesh = egui::Mesh::default();
    for (rf, af) in RINGS {
        if rf == 0.0 {
            mesh.colored_vertex(center,
                egui::Color32::from_rgba_unmultiplied(
                    rgb.0, rgb.1, rgb.2, alpha));
        } else {
            for i in 0..SEG {
                let ang = i as f32 / SEG as f32
                    * std::f32::consts::TAU;
                mesh.colored_vertex(
                    center + egui::vec2(ang.cos() * rx * rf,
                                        ang.sin() * ry * rf),
                    egui::Color32::from_rgba_unmultiplied(
                        rgb.0, rgb.1, rgb.2,
                        (alpha as f32 * af) as u8));
            }
        }
    }
    // Centre fan, then ring quads.
    for i in 0..SEG {
        mesh.add_triangle(0, 1 + i as u32,
            1 + ((i + 1) % SEG) as u32);
    }
    for ring in 0..RINGS.len() - 2 {
        let a0 = 1 + ring * SEG;
        let b0 = a0 + SEG;
        for i in 0..SEG {
            let j = (i + 1) % SEG;
            mesh.add_triangle((a0 + i) as u32, (b0 + i) as u32,
                (b0 + j) as u32);
            mesh.add_triangle((a0 + i) as u32, (b0 + j) as u32,
                (a0 + j) as u32);
        }
    }
    painter.add(egui::Shape::mesh(mesh));
}

/// Soft specular ribbon along an arc: width and alpha taper to
/// zero at both ends (mesh-interpolated), never a hard line.
fn specular_arc(painter: &egui::Painter, center: egui::Pos2,
                radius: f32, alpha: u8) {
    const SEG: usize = 64;
    let mut mesh = egui::Mesh::default();
    for i in 0..=SEG {
        let f = i as f32 / SEG as f32;
        let ang = std::f32::consts::PI * (1.16 + 0.68 * f);
        let taper = (f * std::f32::consts::PI).sin();
        let half = 1.15 * taper;
        let dir = egui::vec2(ang.cos(), ang.sin());
        let a = (alpha as f32 * taper * taper) as u8;
        let col = egui::Color32::from_rgba_unmultiplied(
            240, 250, 255, a);
        mesh.colored_vertex(center + dir * (radius - half), col);
        mesh.colored_vertex(center + dir * (radius + half),
            egui::Color32::from_rgba_unmultiplied(240, 250, 255, 0));
    }
    for i in 0..SEG {
        let a = (i * 2) as u32;
        mesh.add_triangle(a, a + 1, a + 3);
        mesh.add_triangle(a, a + 3, a + 2);
    }
    painter.add(egui::Shape::mesh(mesh));
}

/// Big dark glass pill button (Sortierung / Export): 64 thin
/// horizontal gradient strips following the pill shape, a broad
/// gaussian gloss wash and a tapered specular top — a smooth
/// liquid-glass surface instead of flat layered rectangles
/// with hard gloss edges.
fn glass_pill(painter: &egui::Painter, rect: egui::Rect,
              hovered: bool) {
    // Soft shadow: radial glow stretched under the pill.
    radial_glow(painter,
        rect.center() + egui::vec2(0.0, rect.height() * 0.30),
        rect.width() * 0.52, rect.height() * 0.62,
        (2, 6, 16), 92);
    let r = rect.height() / 2.0;
    const STRIPS: usize = 64;
    for i in 0..STRIPS {
        let f0 = i as f32 / STRIPS as f32;
        let f1 = (i + 1) as f32 / STRIPS as f32;
        let fm = (f0 + f1) / 2.0;
        let y0 = rect.top() + rect.height() * f0;
        let y1 = rect.top() + rect.height() * f1 + 0.6;
        // Pill half-width at this height.
        let dy = (fm - 0.5).abs() * rect.height();
        let inset = if dy > r - 1.0 {
            r - ((r * r - dy * dy).max(0.0)).sqrt()
        } else { 0.0 };
        let tt = fm * fm * (3.0 - 2.0 * fm);
        let (mut cr, mut cg, mut cb, mut ca) = if hovered {
            (64.0 + (26.0 - 64.0) * tt, 96.0 + (46.0 - 96.0) * tt,
             142.0 + (82.0 - 142.0) * tt, 158.0)
        } else {
            (48.0 + (16.0 - 48.0) * tt, 76.0 + (32.0 - 76.0) * tt,
             122.0 + (64.0 - 122.0) * tt, 146.0)
        };
        // Broad gloss wash in the upper third, gaussian.
        let gloss = 0.30 * (-((fm - 0.26) / 0.20).powi(2)).exp();
        cr += (215.0 - cr) * gloss;
        cg += (238.0 - cg) * gloss;
        cb += (255.0 - cb) * gloss;
        ca += (255.0 - ca) * gloss * 0.35;
        painter.rect_filled(
            egui::Rect::from_min_max(
                egui::pos2(rect.left() + inset, y0),
                egui::pos2(rect.right() - inset, y1)),
            0.0,
            egui::Color32::from_rgba_unmultiplied(
                cr as u8, cg as u8, cb as u8, ca as u8));
    }
    painter.rect_stroke(rect, r,
        egui::Stroke::new(1.0_f32,
            egui::Color32::from_rgba_unmultiplied(228, 242, 255, 84)),
        egui::StrokeKind::Inside);
    // Tapered specular along the top inside edge.
    let (x0, x1) = (rect.left() + r * 0.9, rect.right() - r * 0.9);
    const SEG: usize = 64;
    let mut mesh = egui::Mesh::default();
    for i in 0..=SEG {
        let f = i as f32 / SEG as f32;
        let taper = (f * std::f32::consts::PI).sin();
        let x = x0 + (x1 - x0) * f;
        mesh.colored_vertex(egui::pos2(x, rect.top() + 1.6),
            egui::Color32::from_rgba_unmultiplied(240, 250, 255,
                (104.0 * taper * taper) as u8));
        mesh.colored_vertex(egui::pos2(x, rect.top() + 5.5),
            egui::Color32::from_rgba_unmultiplied(240, 250, 255, 0));
    }
    for i in 0..SEG {
        let a = (i * 2) as u32;
        mesh.add_triangle(a, a + 1, a + 3);
        mesh.add_triangle(a, a + 3, a + 2);
    }
    painter.add(egui::Shape::mesh(mesh));
}

/// Translucent blue glass panel with a light edge and rounded
/// corners, like the web version's panels.
fn glass_frame() -> egui::Frame {
    // Liquid-glass panel, web .glass-bar / APK glass_panel.xml
    // values: surface #10203A at ~80 %, white glass border 20 %,
    // radius 24. Honest egui limit: no true backdrop blur of the
    // cards scrolling underneath (the web app blurs them), so
    // the glass comes from translucency + light edge + specular
    // top line (painted in controls()).
    egui::Frame::new()
        .fill(egui::Color32::from_rgba_unmultiplied(40, 66, 108, 116))
        .stroke(egui::Stroke::new(
            1.1_f32, egui::Color32::from_rgba_unmultiplied(220, 238, 255, 72)))
        .corner_radius(24)
        .inner_margin(egui::Margin::symmetric(16, 13))
}

/// Specular highlight along the top edge of a glass panel
/// (web -glass-highlight / APK glass_panel.xml): white fading
/// in and out, inset by the corner radius.
fn glass_specular(painter: &egui::Painter, rect: egui::Rect) {
    // Tapered mesh ribbon: alpha and thickness fade to zero at
    // both ends and downwards — a soft light line, no segments.
    let (x0, x1) = (rect.left() + 24.0, rect.right() - 24.0);
    const SEG: usize = 96;
    let mut mesh = egui::Mesh::default();
    for i in 0..=SEG {
        let f = i as f32 / SEG as f32;
        let taper = (f * std::f32::consts::PI).sin();
        let x = x0 + (x1 - x0) * f;
        mesh.colored_vertex(egui::pos2(x, rect.top() + 1.4),
            egui::Color32::from_rgba_unmultiplied(245, 252, 255,
                (128.0 * taper * taper) as u8));
        mesh.colored_vertex(egui::pos2(x, rect.top() + 7.0),
            egui::Color32::from_rgba_unmultiplied(245, 252, 255, 0));
    }
    for i in 0..SEG {
        let a = (i * 2) as u32;
        mesh.add_triangle(a, a + 1, a + 3);
        mesh.add_triangle(a, a + 3, a + 2);
    }
    painter.add(egui::Shape::mesh(mesh));
}

/// Blue dialogs instead of grey standard windows: every in-app
/// window/popup uses the deep-blue/gold style of the web version.
fn blue_style(ctx: &egui::Context) {
    let mut style = (*ctx.style()).clone();
    let v = &mut style.visuals;
    *v = egui::Visuals::dark();
    v.panel_fill = egui::Color32::TRANSPARENT;
    // Material 3 dark tokens of web/APK (colors.xml):
    // surface #10203A, surface2 #1A2F52, bg #0A1526, gold
    // #F0C35C, cream #EAF0FA, muted #B9C6DE. Dialogs are liquid
    // glass: translucent surface, white glass border, radius 28.
    v.window_fill = egui::Color32::from_rgba_unmultiplied(24, 44, 80, 206);
    v.window_stroke = egui::Stroke::new(1.0_f32, egui::Color32::from_rgba_unmultiplied(226, 242, 255, 72));
    v.window_shadow = egui::Shadow {
        offset: [0, 10],
        blur: 44,
        spread: 0,
        color: egui::Color32::from_rgba_unmultiplied(2, 6, 16, 96),
    };
    v.popup_shadow = v.window_shadow;
    v.window_corner_radius = egui::CornerRadius::same(28);
    v.menu_corner_radius = egui::CornerRadius::same(24);
    v.extreme_bg_color = egui::Color32::from_rgba_unmultiplied(10, 21, 38, 220);
    v.faint_bg_color = egui::Color32::from_rgba_unmultiplied(30, 58, 112, 120);
    v.code_bg_color = egui::Color32::from_rgb(6, 16, 40);
    v.hyperlink_color = GOLD;
    v.selection.bg_fill = egui::Color32::from_rgba_unmultiplied(232, 190, 96, 90);
    v.selection.stroke = egui::Stroke::new(1.0_f32, GOLD);
    v.widgets.noninteractive.bg_fill = egui::Color32::TRANSPARENT;
    v.widgets.noninteractive.fg_stroke = egui::Stroke::new(1.0_f32, CREAM);
    // Buttons are blue glass pills. egui paints normal buttons
    // from weak_bg_fill (not bg_fill) — setting only bg_fill left
    // the grey-brown standard buttons in 1.31, so set both.
    for w in [&mut v.widgets.inactive, &mut v.widgets.hovered,
              &mut v.widgets.active, &mut v.widgets.open] {
        w.fg_stroke = egui::Stroke::new(1.0_f32, CREAM);
        w.bg_stroke = egui::Stroke::new(
            1.0_f32, egui::Color32::from_rgba_unmultiplied(255, 255, 255, 77));
        w.corner_radius = egui::CornerRadius::same(28); // Material 3 pill
    }
    // Glass buttons: surface #10203A at 74 % (APK #BD10203A),
    // white glass border, brighter surface2 on hover.
    let glass = egui::Color32::from_rgba_unmultiplied(30, 54, 96, 142);
    let glass_hover = egui::Color32::from_rgba_unmultiplied(46, 78, 126, 176);
    let glass_active = egui::Color32::from_rgba_unmultiplied(36, 58, 99, 235);
    v.widgets.inactive.bg_fill = glass;
    v.widgets.inactive.weak_bg_fill = glass;
    v.widgets.hovered.bg_fill = glass_hover;
    v.widgets.hovered.weak_bg_fill = glass_hover;
    v.widgets.active.bg_fill = glass_active;
    v.widgets.active.weak_bg_fill = glass_active;
    v.widgets.open.bg_fill = glass;
    v.widgets.open.weak_bg_fill = glass;
    v.widgets.noninteractive.weak_bg_fill =
        egui::Color32::from_rgba_unmultiplied(18, 44, 96, 160);
    v.widgets.noninteractive.bg_stroke = egui::Stroke::new(
        1.0_f32, egui::Color32::from_rgba_unmultiplied(170, 200, 255, 80));
    style.spacing.item_spacing = egui::vec2(8.0, 8.0);
    style.spacing.button_padding = egui::vec2(12.0, 7.0);
    ctx.set_style(style);
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        // Was a window already open before this frame's clicks?
        // The backdrop must not swallow the very click that opens
        // a window (e.g. tapping a card opens the detail).
        let modal_was_open = self.modal_open();
        while let Ok(msg) = self.rx.try_recv() {
            match msg {
                Msg::Image(url, img) => {
                    let tex = ctx.load_texture(&url, img, egui::TextureOptions::LINEAR);
                    self.textures.insert(url, tex);
                }
                Msg::ImageFailed(url) => { self.failed.insert(url); }
                Msg::SearchResults(Ok(results)) => self.add_results = results,
                Msg::SearchResults(Err(e)) => self.status = format!("Scryfall: {e}"),
                Msg::Status(s) => {
                    if let Some(id) = s.strip_prefix("drive-ok:") {
                        self.cfg.drive_file_id = id.to_string();
                        sync::save_config(&self.cfg);
                        self.status = self.t("Synced (Google Drive)", "Synchronisiert (Google Drive)").into();
                    } else {
                        self.status = s;
                    }
                }
                Msg::DriveConnected(Ok(refresh)) => {
                    self.cfg.google_refresh_token = refresh;
                    sync::save_config(&self.cfg);
                    self.status = self.t("Google Drive connected", "Google Drive verbunden").into();
                    self.sync_now(true);
                }
                Msg::DriveConnected(Err(e)) => self.status = format!("Google: {e}"),
                Msg::RemoteCollection(Ok(Some((id, remote)))) => {
                    self.cfg.drive_file_id = id;
                    self.collection = merge(&self.collection, &remote);
                    sync::save_local_collection(&self.collection);
                    sync::save_config(&self.cfg);
                    self.status = self.t("Loaded from Google Drive", "Aus Google Drive geladen").into();
                }
                Msg::RemoteCollection(Ok(None)) => {
                    self.status = self.t("No magic-sammlung.json in Drive yet", "Noch keine magic-sammlung.json in Drive").into();
                }
                Msg::RemoteCollection(Err(e)) => self.status = format!("Drive: {e}"),
                Msg::CompletedPrices(done) => {
                    for updated in done {
                        if let Some(c) = self.collection.cards.iter_mut().find(|c| c.key() == updated.key()) {
                            *c = updated;
                        }
                    }
                    self.persist();
                }
            }
        }

        let mut panel_rect = egui::Rect::NOTHING;
        egui::CentralPanel::default()
            .frame(egui::Frame::new().inner_margin(egui::Margin::same(0)))
            .show(ctx, |ui| {
                panel_rect = ui.max_rect();
                self.paint_background(ctx, ui.painter(), panel_rect);
                // One scroll area for everything: header (with the
                // gear top-right) scrolls away like the web version,
                // the filter bar then stays pinned on top.
                let sticky = self.header_h > 0.0 && self.scroll_offset > self.header_h + 4.0;
                let mut area = egui::ScrollArea::vertical()
                    .id_salt("main-scroll")
                    // Browser-like wheel step: egui's default is
                    // 40pt per notch, the web version scrolls
                    // ~100px; 2.5x matches it (Jens: too slow).
                    .wheel_scroll_multiplier(egui::vec2(1.0, 2.5))
                    .auto_shrink([false, false]);
                if self.scroll_to_top {
                    area = area.vertical_scroll_offset(0.0);
                }
                // Centred content column, max 1024 px with a
                // 10 px edge, exactly the web version's max-w-5xl.
                let content_w = (panel_rect.width() - 20.0).min(1024.0).max(320.0);
                let side = ((panel_rect.width() - content_w) / 2.0).max(0.0);
                let output = area.show(ui, |ui| {
                    ui.set_min_width(panel_rect.width());
                    ui.horizontal(|ui| {
                        ui.add_space(side);
                        ui.vertical(|ui| {
                            ui.set_width(content_w);
                            self.header(ui);
                            if sticky {
                                ui.add_space(self.controls_h);
                            } else {
                                self.controls(ui);
                            }
                            self.grid(ui);
                            // Room for the floating gold buttons.
                            ui.add_space(120.0);
                        });
                    });
                });
                if self.scroll_to_top {
                    self.scroll_to_top = false;
                    self.scroll_offset = 0.0;
                } else {
                    self.scroll_offset = output.state.offset.y;
                }
            });

        // Pinned translucent filter bar once the header scrolled away.
        let sticky = self.header_h > 0.0 && self.scroll_offset > self.header_h + 4.0;
        if sticky && !self.intro_active() && !self.modal_open() {
            egui::Area::new(egui::Id::new("sticky-controls"))
                .fixed_pos(panel_rect.min)
                .order(egui::Order::Foreground)
                .show(ctx, |ui| {
                    let content_w = (panel_rect.width() - 20.0).min(1024.0).max(320.0);
                    let side = ((panel_rect.width() - content_w) / 2.0).max(0.0);
                    // No extra margin: the pinned bar is exactly
                    // controls_h tall, the same height reserved
                    // in the scroll area, so the filter frame
                    // ends cleanly above the cards and nothing
                    // jumps or overlaps when it pins.
                    // No solid backdrop: the liquid-glass panel
                    // is translucent, so the cards scrolling
                    // underneath shine through it like the web
                    // version (only the backdrop blur is missing
                    // in egui, see glass_panel_image).
                    egui::Frame::new()
                        .inner_margin(egui::Margin::same(0))
                        .show(ui, |ui| {
                            ui.set_width(panel_rect.width());
                            ui.horizontal(|ui| {
                                ui.add_space(side);
                                ui.vertical(|ui| {
                                    ui.set_width(content_w);
                                    self.controls(ui);
                                });
                            });
                        });
                });
        }

        // Scroll-to-top arrow, bottom right.
        if self.scroll_offset > 400.0 && !self.intro_active() && !self.modal_open() {
            egui::Area::new(egui::Id::new("scroll-top"))
                .fixed_pos(panel_rect.right_bottom() - egui::vec2(68.0, 68.0))
                .order(egui::Order::Foreground)
                .show(ctx, |ui| {
                    let (rect, resp) = ui.allocate_exact_size(egui::vec2(52.0, 52.0), egui::Sense::click());
                    let painter = ui.painter();
                    painter.circle_filled(rect.center(), 25.0,
                        egui::Color32::from_rgba_unmultiplied(16, 42, 92, 235));
                    painter.circle_stroke(rect.center(), 25.0, egui::Stroke::new(1.6_f32, GOLD));
                    let c = rect.center();
                    painter.line_segment([c + egui::vec2(0.0, 12.0), c + egui::vec2(0.0, -12.0)],
                        egui::Stroke::new(3.0_f32, GOLD));
                    painter.line_segment([c + egui::vec2(-9.0, -3.0), c + egui::vec2(0.0, -13.0)],
                        egui::Stroke::new(3.0_f32, GOLD));
                    painter.line_segment([c + egui::vec2(9.0, -3.0), c + egui::vec2(0.0, -13.0)],
                        egui::Stroke::new(3.0_f32, GOLD));
                    if resp.clicked() {
                        self.scroll_to_top = true;
                    }
                });
        }

        // Floating gold "Scannen" + gold "+" bottom-centre, like
        // the APK. Scannen opens the honest blue note (camera stays
        // on phone/web), "+" opens manual add. Hidden while a
        // window is open, so nothing can be clicked through the
        // modal backdrop.
        if !self.intro_active() && !self.modal_open() {
            let total_w = 252.0;
            egui::Area::new(egui::Id::new("floating-actions"))
                .fixed_pos(egui::pos2(
                    panel_rect.center().x - total_w / 2.0,
                    panel_rect.bottom() - 84.0,
                ))
                .order(egui::Order::Foreground)
                .show(ctx, |ui| {
                    ui.horizontal(|ui| {
                        let scan_label = self.t("Scan", "Scannen").to_string();
                        let (rect, resp) = ui.allocate_exact_size(
                            egui::vec2(178.0, 56.0), egui::Sense::click());
                        let painter = ui.painter();
                        painter.rect_filled(rect, 28.0, GOLD);
                        painter.rect_stroke(rect, 28.0,
                            egui::Stroke::new(1.4_f32,
                                egui::Color32::from_rgb(255, 230, 170)),
                            egui::StrokeKind::Inside);
                        // Camera glyph left of the label.
                        let cam = egui::Rect::from_center_size(
                            rect.min + egui::vec2(38.0, 28.0), egui::vec2(30.0, 22.0));
                        painter.rect_stroke(cam, 5.0,
                            egui::Stroke::new(2.6_f32, DEEP), egui::StrokeKind::Inside);
                        painter.circle_stroke(cam.center(), 6.0,
                            egui::Stroke::new(2.6_f32, DEEP));
                        for dx in [0.0, 0.7] {
                            painter.text(
                                rect.center() + egui::vec2(16.0 + dx, 0.0),
                                egui::Align2::CENTER_CENTER, &scan_label,
                                egui::FontId::proportional(21.0), DEEP);
                        }
                        if resp.on_hover_text(self.t(
                            "Scan (camera stays on phone/web)",
                            "Scannen (Kamera bleibt Handy/Web)",
                        )).clicked() {
                            self.show_scan = true;
                        }
                        let (rect, resp) = ui.allocate_exact_size(
                            egui::vec2(56.0, 56.0), egui::Sense::click());
                        let painter = ui.painter();
                        painter.circle_filled(rect.center(), 28.0, GOLD);
                        painter.circle_stroke(rect.center(), 28.0,
                            egui::Stroke::new(1.4_f32,
                                egui::Color32::from_rgb(255, 230, 170)));
                        let c = rect.center();
                        painter.line_segment(
                            [c + egui::vec2(-11.0, 0.0), c + egui::vec2(11.0, 0.0)],
                            egui::Stroke::new(4.0_f32, DEEP));
                        painter.line_segment(
                            [c + egui::vec2(0.0, -11.0), c + egui::vec2(0.0, 11.0)],
                            egui::Stroke::new(4.0_f32, DEEP));
                        if resp.on_hover_text(self.t(
                            "Add manually", "Manuell hinzufügen",
                        )).clicked() {
                            self.show_add = true;
                        }
                    });
                });
        }

        // Modal backdrop above the main view and the pinned
        // filter bar, but BELOW the windows: windows use
        // Order::Tooltip, the backdrop Order::Foreground.
        // Before 1.38 the backdrop shared Order::Tooltip with
        // the windows and only sensed hover, so clicking beside
        // the zoom window brought the full-screen backdrop to
        // the front and nothing could be pressed any more
        // (Jens' real test, 23.12.2026: app frozen, restart
        // needed). Now a click beside any window (detail, zoom,
        // settings, dialogs) closes all windows and the app
        // stays usable.
        if self.modal_open() {
            let mut backdrop_clicked = false;
            egui::Area::new(egui::Id::new("modal-backdrop"))
                .fixed_pos(panel_rect.min)
                .order(egui::Order::Foreground)
                .movable(false)
                .show(ctx, |ui| {
                    let (rect, resp) = ui.allocate_exact_size(
                        panel_rect.size(), egui::Sense::click());
                    ui.painter().rect_filled(rect, 0.0,
                        egui::Color32::from_rgba_unmultiplied(4, 10, 28, 165));
                    backdrop_clicked = resp.clicked();
                });
            if Self::backdrop_click_closes(modal_was_open, backdrop_clicked)
                || (modal_was_open
                    && ctx.input(|i| i.key_pressed(egui::Key::Escape)))
            {
                self.close_all_windows();
            }
        }
        if self.show_settings { self.settings_window(ctx); }
        if self.show_export_choice { self.export_choice_window(ctx); }
        if self.show_drive_help { self.drive_help_window(ctx); }
        if self.show_add { self.add_window(ctx); }
        if self.show_sort { self.sort_window(ctx); }
        if self.show_scan { self.scan_window(ctx); }
        if self.export_csv.is_some() { self.export_window(ctx); }
        if self.detail_key.is_some() { self.detail_window(ctx); }
        if self.zoom.is_some() { self.zoom_window(ctx); }
        if self.intro_active() {
            self.start_animation(ctx, panel_rect);
            ctx.request_repaint();
        } else if self.count_start
            .map_or(true, |start| start.elapsed().as_secs_f32() < 2.7)
        {
            // Keep repainting for the whole count-up + sparkles.
            ctx.request_repaint();
        }
    }
}

impl App {
    /// 2 s start animation: only the MAGIC wordmark, starts small,
    /// grows fast and settles softly (no bounce, no circle), a
    /// shimmer sweeps over the lettering only. Click skips.
    fn start_animation(&mut self, ctx: &egui::Context, panel: egui::Rect) {
        let t = self.elapsed();
        egui::Area::new(egui::Id::new("start-animation"))
            .fixed_pos(panel.min)
            .order(egui::Order::Foreground)
            .show(ctx, |ui| {
                let (rect, resp) = ui.allocate_exact_size(panel.size(), egui::Sense::click());
                if resp.clicked() {
                    self.skip_intro = true;
                }
                let fade = if t > 1.7 { ((t - 1.7) / 0.3).clamp(0.0, 1.0) } else { 0.0 };
                let alpha = (255.0 * (1.0 - fade)) as u8;
                self.paint_background(ctx, ui.painter(), rect);
                if fade > 0.0 {
                    ui.painter().rect_filled(rect, 0.0,
                        egui::Color32::from_rgba_unmultiplied(7, 20, 48, (fade * 120.0) as u8));
                }
                let grow = (t / 1.1).clamp(0.0, 1.0);
                let eased = 1.0 - (1.0 - grow).powi(3);
                let factor = 0.12 + 0.88 * eased;
                let logo_w = (panel.width() * 0.72).min(640.0) * factor;
                let logo_h = logo_w * 302.0 / 992.0;
                let logo_rect = egui::Rect::from_center_size(rect.center(), egui::vec2(logo_w, logo_h));
                if let Some(logo) = &self.logo {
                    let uv = egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0));
                    ui.painter().image(logo.id(), logo_rect, uv,
                        egui::Color32::from_rgba_unmultiplied(255, 255, 255, alpha));
                    // Shimmer band, masked to the lettering: the logo
                    // is redrawn bright inside diagonal slices, so
                    // transparent pixels never brighten.
                    let sweep = ((t - 0.65) / 1.0).clamp(0.0, 1.0);
                    if sweep > 0.0 && sweep < 1.0 {
                        let band_w = logo_w * 0.34;
                        let band_x = logo_rect.left() - band_w + sweep * (logo_w + band_w * 2.0);
                        let slices = 28;
                        for i in 0..slices {
                            let fx = i as f32 / slices as f32;
                            let x0 = band_x + band_w * fx;
                            let x1 = band_x + band_w * (fx + 1.0 / slices as f32);
                            let slant = (fx - 0.5) * logo_h * 0.55;
                            let clip = egui::Rect::from_min_max(
                                egui::pos2(x0, logo_rect.top() + slant),
                                egui::pos2(x1, logo_rect.bottom() + slant));
                            let strength = (1.0 - (fx - 0.5).abs() * 2.0).max(0.0);
                            let a = (strength * 190.0 * (1.0 - fade)) as u8;
                            ui.painter().with_clip_rect(clip.intersect(logo_rect))
                                .image(logo.id(), logo_rect, uv,
                                    egui::Color32::from_rgba_unmultiplied(255, 246, 214, a));
                        }
                    }
                } else {
                    ui.painter().text(rect.center(), egui::Align2::CENTER_CENTER, "MAGIC",
                        egui::FontId::proportional(64.0 * factor), CREAM);
                }
            });
    }

    /// Header exactly like the web version: big MAGIC wordmark,
    /// COLLECTION letter-spaced underneath, bold gold total with
    /// the small drop shadow / subtle 3D of the web `.amount-text`
    /// (Jens, 23.12.2026: the shadow did not work in Rust),
    /// counting up in ~2.5 s with sparkles, card count below,
    /// settings gear top-right scrolling away. No Planeswalker
    /// symbol between wordmark and COLLECTION (that was Rust-only;
    /// the web header has none there).
    fn header(&mut self, ui: &mut egui::Ui) {
        let y0 = ui.cursor().top();
        let width = ui.available_width();
        let gear_rect = egui::Rect::from_min_size(
            egui::pos2(ui.cursor().left() + width - 44.0, y0 + 14.0),
            egui::vec2(44.0, 44.0));
        ui.vertical_centered(|ui| {
            ui.spacing_mut().item_spacing.y = 0.0;
            // Web: pt-6 on wide screens, logo h-28 (112px) at lg,
            // h-24 at sm, 72px narrow.
            ui.add_space(if width >= 640.0 { 24.0 } else { 14.0 });
            let logo_h = if width >= 1024.0 {
                112.0
            } else if width >= 640.0 {
                96.0
            } else {
                72.0
            };
            if let Some(logo) = &self.logo {
                ui.image((logo.id(),
                    egui::vec2(logo_h * 992.0 / 302.0, logo_h)));
            } else {
                ui.label(egui::RichText::new("MAGIC").size(40.0)
                    .strong().color(CREAM));
            }
            // COLLECTION, letter-spaced like the web serif line
            // (tracking 0.42em, dim colour). egui has no serif
            // face here, so the spacing carries the look.
            ui.add_space(2.0);
            let collection = self.t("COLLECTION", "SAMMLUNG");
            let spaced: Vec<String> = collection.chars()
                .map(|c| c.to_string()).collect();
            ui.label(egui::RichText::new(spaced.join("\u{2009}"))
                .size(if width >= 640.0 { 16.0 } else { 14.0 })
                .color(MUTED));
            // Total value: bold gold, counts up in ~2.5 s with
            // sparkles, starting only once the start animation is
            // gone (or skipped) so the counting is actually seen.
            // Ends exactly at the real value, never negative. If
            // the collection arrives late (Drive load) after a
            // count from 0, count again to the real value.
            let total = if self.has_prices() {
                self.collection.total_value(self.usd()).max(0.0)
            } else { 0.0 };
            if self.count_start.is_none() && !self.intro_active() {
                self.count_start = Some(Instant::now());
                self.count_from_total = total;
            }
            if let Some(start) = self.count_start {
                if start.elapsed().as_secs_f32() > 2.5
                    && self.count_from_total <= 0.0 && total > 0.0
                {
                    self.count_start = Some(Instant::now());
                    self.count_from_total = total;
                }
            }
            let count_elapsed = match self.count_start {
                Some(start) => start.elapsed().as_secs_f32(),
                None => 0.0,
            };
            let count_t = (count_elapsed / 2.5).clamp(0.0, 1.0);
            let shown = count_shown(total, count_t);
            // No real prices in this currency: honest "–", no
            // invented total, no count-up to a fake 0.
            let money_text = if self.has_prices() {
                self.money(Some(shown))
            } else {
                self.money(None)
            };
            // Amount with the web `.amount-text` shadow, sized in
            // em of the font: faint light rim on top, short dark
            // edge below (the depth), then the soft cast shadow.
            // egui text has no blur, so the soft shadow is a few
            // low-alpha copies stepping down; the face is drawn
            // twice slightly offset for bold (no true bold face).
            let font_size = if width >= 1024.0 {
                48.0
            } else if width >= 640.0 {
                36.0
            } else {
                30.0
            };
            let font = egui::FontId::proportional(font_size);
            // PLACEHOLDER colour: painter.galley()'s colour
            // argument only overrides a placeholder galley.
            // Laying out in GOLD made every shadow/edge copy
            // gold too, so the shadow was invisible (Jens:
            // shadow still wrong, 23.12.2026).
            let galley = ui.painter().layout_no_wrap(
                money_text.clone(), font.clone(),
                egui::Color32::PLACEHOLDER);
            ui.add_space(4.0);
            let (resp_rect, _resp) = ui.allocate_exact_size(
                galley.size() + egui::vec2(2.0, font_size * 0.16),
                egui::Sense::hover());
            let pos = resp_rect.left_top() + egui::vec2(1.0, 0.0);
            let painter = ui.painter();
            let em = font_size;
            // Cast shadow, clearly visible even on the bright
            // centre glow (the old faint copies vanished there —
            // Jens: shadow still wrong). Many soft steps down
            // and slightly right, darkest close to the letters.
            for i in 0..9 {
                let f = i as f32 / 8.0;
                let dy = em * (0.045 + 0.16 * f);
                let dx = em * (0.012 + 0.03 * f);
                let alpha = (118.0 * (1.0 - f) + 22.0) as u8;
                painter.galley(pos + egui::vec2(dx, dy),
                    galley.clone(),
                    egui::Color32::from_rgba_unmultiplied(10, 8, 2, alpha));
            }
            // Dark depth edge below (the 3D thickness), two steps.
            painter.galley(pos + egui::vec2(0.0, em * 0.052),
                galley.clone(),
                egui::Color32::from_rgba_unmultiplied(92, 58, 4, 235));
            painter.galley(pos + egui::vec2(0.0, em * 0.030),
                galley.clone(),
                egui::Color32::from_rgba_unmultiplied(122, 80, 8, 235));
            // Light rim on top.
            painter.galley(pos + egui::vec2(0.0, -em * 0.022),
                galley.clone(),
                egui::Color32::from_rgba_unmultiplied(255, 248, 220, 110));
            // Gold face as a vertical gradient (light top, deep
            // gold bottom) painted in clipped horizontal bands,
            // doubled slightly for bold. That gradient plus the
            // edge/shadow above is the subtle 3D of the web
            // amount; a flat single colour looked wrong.
            let bands = 14;
            for i in 0..bands {
                let f0 = i as f32 / bands as f32;
                let f1 = (i + 1) as f32 / bands as f32;
                let clip = egui::Rect::from_min_max(
                    egui::pos2(resp_rect.left() - 2.0,
                               pos.y + galley.size().y * f0 - 1.0),
                    egui::pos2(resp_rect.right() + 2.0,
                               pos.y + galley.size().y * f1 + 1.0));
                let fm = (f0 + f1) / 2.0;
                let col = egui::Color32::from_rgb(
                    (255.0 + (232.0 - 255.0) * fm) as u8,
                    (224.0 + (168.0 - 224.0) * fm) as u8,
                    (130.0 + (52.0 - 130.0) * fm) as u8);
                let bp = painter.with_clip_rect(clip);
                bp.galley(pos, galley.clone(), col);
                bp.galley(pos + egui::vec2(0.5, 0.0), galley.clone(), col);
            }
            if self.count_start.is_some() && self.has_prices()
                && count_elapsed < 3.15
            {
                // Sparkles while counting, fading 0.65 s after.
                let fade = if count_elapsed <= 2.5 {
                    1.0
                } else {
                    1.0 - (count_elapsed - 2.5) / 0.65
                };
                sparkles(ui.painter(), resp_rect, self.elapsed(),
                    fade.clamp(0.0, 1.0));
            }
            ui.label(
                egui::RichText::new(format!(
                    "{} {} · {} {}",
                    self.collection.total_cards(),
                    self.t("cards", "Karten"),
                    self.collection.cards.len(),
                    self.t("different", "verschiedene"),
                ))
                .size(if width >= 640.0 { 14.0 } else { 13.0 })
                .color(MUTED),
            );
            if !self.status.is_empty() {
                ui.label(egui::RichText::new(&self.status)
                    .color(MUTED).small());
            }
            ui.add_space(8.0);
        });
        // Gear top-right; it lives inside the scroll area, so it
        // scrolls away with the header like in the web version.
        // Round glass button with the web Settings gear icon.
        let resp = ui.interact(gear_rect, ui.id().with("settings-gear"),
            egui::Sense::click());
        let painter = ui.painter();
        Self::glass_disc(painter, gear_rect.center(), 22.0, 1);
        paint_symbol(painter, self.symbols.gear.as_ref(),
            gear_rect.center(), 20.0, egui::Color32::WHITE);
        if resp.on_hover_text(self.t("Settings", "Einstellungen")).clicked() {
            self.show_settings = true;
        }
        self.header_h = ui.cursor().top() - y0;
    }

    /// Glass disc behind a filter symbol, rebuilt with real
    /// effort (Jens 23.12.2026: cheap/half-finished, single
    /// points where only a sheen should be, much more
    /// softening): the disc body is a vertex-coloured mesh —
    /// egui interpolates every triangle, so light, depth and
    /// rim melt continuously with no concentric rings and no
    /// grain. `kind` 0 = colour discs (strong beautiful glass,
    /// as praised), 1 = type discs and 2 = card emblems (much
    /// subtler glass, open note of 23.12.2026: at creature /
    /// instant / sorcery etc. the glass was too krass).
    fn glass_disc(painter: &egui::Painter, center: egui::Pos2,
                  radius: f32, kind: u8) {
        let (gloss_a, rim_a, spec_a) = glass_strength(kind);
        // Soft shadow: radial glow, no hard offset circle.
        radial_glow(painter,
            center + egui::vec2(0.0, radius * 0.16),
            radius * 1.08, radius * 1.02, (2, 6, 16),
            if kind == 0 { 96 } else { 62 });
        // Disc body as interpolated mesh. Ring colours depend on
        // the angle (light from upper-left) and the radius
        // (bright heart, deeper rim), all smooth.
        const SEG: usize = 96;
        const RINGS: [f32; 6] = [0.0, 0.38, 0.66, 0.85, 0.96, 1.0];
        let mut mesh = egui::Mesh::default();
        for (ri, rf) in RINGS.iter().enumerate() {
            let count = if ri == 0 { 1 } else { SEG };
            for i in 0..count {
                let ang = i as f32 / SEG as f32
                    * std::f32::consts::TAU;
                let dir = egui::vec2(ang.cos(), ang.sin());
                // 1 at upper-left, 0 at lower-right.
                let light = (0.5 - 0.36 * dir.x - 0.42 * dir.y)
                    .clamp(0.0, 1.0);
                let pos = if ri == 0 {
                    center + egui::vec2(-radius * 0.14,
                                        -radius * 0.18)
                } else {
                    center + dir * radius * *rf
                };
                let col = if kind == 0 {
                    // Light liquid glass (colours): bright heart
                    // towards the light, translucent blue rim.
                    let heart = (1.0 - rf).powf(1.6);
                    let r = 118.0 + 92.0 * heart + 34.0 * light * rf;
                    let g = 158.0 + 76.0 * heart + 30.0 * light * rf;
                    let b = 214.0 + 40.0 * heart + 24.0 * light * rf;
                    let a = 44.0 + 52.0 * heart + 16.0 * light;
                    egui::Color32::from_rgba_unmultiplied(
                        r as u8, g as u8, b as u8, a as u8)
                } else {
                    // Dark calm glass (types/emblems): deep blue
                    // heart, near-black rim, only a whisper of
                    // light — deliberately not krass.
                    let heart = (1.0 - rf).powf(1.8);
                    let r = 7.0 + 26.0 * heart + 10.0 * light * rf;
                    let g = 12.0 + 34.0 * heart + 13.0 * light * rf;
                    let b = 24.0 + 48.0 * heart + 18.0 * light * rf;
                    let a = 168.0 + 14.0 * heart;
                    egui::Color32::from_rgba_unmultiplied(
                        r as u8, g as u8, b as u8, a as u8)
                };
                mesh.colored_vertex(pos, col);
            }
        }
        for i in 0..SEG {
            mesh.add_triangle(0, 1 + i as u32,
                1 + ((i + 1) % SEG) as u32);
        }
        for ring in 0..RINGS.len() - 2 {
            let a0 = 1 + ring * SEG;
            let b0 = a0 + SEG;
            for i in 0..SEG {
                let j = (i + 1) % SEG;
                mesh.add_triangle((a0 + i) as u32, (b0 + i) as u32,
                    (b0 + j) as u32);
                mesh.add_triangle((a0 + i) as u32, (b0 + j) as u32,
                    (a0 + j) as u32);
            }
        }
        painter.add(egui::Shape::mesh(mesh));
        // Broad soft gloss wash upper-left (radial glow, fades
        // to nothing — no hard gloss spot any more).
        radial_glow(painter,
            center + egui::vec2(-radius * 0.34, -radius * 0.42),
            radius * 0.58, radius * 0.40, (245, 252, 255), gloss_a);
        // Gentle depth at the bottom inside the glass.
        radial_glow(painter,
            center + egui::vec2(radius * 0.10, radius * 0.62),
            radius * 0.78, radius * 0.48, (4, 10, 26),
            if kind == 0 { 42 } else { 30 });
        // Light glass edge + tapered specular arc on top.
        painter.circle_stroke(center, radius - 0.5,
            egui::Stroke::new(1.0_f32,
                egui::Color32::from_rgba_unmultiplied(
                    228, 242, 255, rim_a)));
        specular_arc(painter, center, radius * 0.84, spec_a);
    }

    /// Included/excluded dressing of a filter disc, web style:
    /// included = 3px gold ring + gold check badge bottom-right,
    /// excluded = red ring, diagonal strike, red cross badge.
    fn disc_state(painter: &egui::Painter, center: egui::Pos2,
                  radius: f32, state: u8, hovered: bool) {
        if state == 1 {
            painter.circle_stroke(center, radius - 1.5,
                egui::Stroke::new(3.0_f32, GOLD));
            let badge_r = (radius * 0.42).min(15.0);
            let c = center + egui::vec2(radius - badge_r * 0.9,
                                        radius - badge_r * 0.9);
            painter.circle_filled(c, badge_r, GOLD);
            let k = badge_r / 11.0;
            painter.line_segment(
                [c + egui::vec2(-4.5 * k, 0.0),
                 c + egui::vec2(-1.2 * k, 3.6 * k)],
                egui::Stroke::new(2.4_f32,
                    egui::Color32::from_rgb(64, 45, 0)));
            painter.line_segment(
                [c + egui::vec2(-1.2 * k, 3.6 * k),
                 c + egui::vec2(4.8 * k, -3.8 * k)],
                egui::Stroke::new(2.4_f32,
                    egui::Color32::from_rgb(64, 45, 0)));
        } else if state == 2 {
            painter.circle_stroke(center, radius - 1.5,
                egui::Stroke::new(3.0_f32,
                    egui::Color32::from_rgb(255, 180, 171)));
            let d = radius * 0.62;
            painter.line_segment(
                [center + egui::vec2(-d, d), center + egui::vec2(d, -d)],
                egui::Stroke::new(4.0_f32,
                    egui::Color32::from_rgb(255, 180, 171)));
            let badge_r = (radius * 0.42).min(15.0);
            let c = center + egui::vec2(radius - badge_r * 0.9,
                                        radius - badge_r * 0.9);
            painter.circle_filled(c, badge_r,
                egui::Color32::from_rgb(229, 57, 53));
            let k = badge_r / 11.0;
            for (a, b) in [((-3.6, -3.6), (3.6, 3.6)),
                           ((-3.6, 3.6), (3.6, -3.6))] {
                painter.line_segment(
                    [c + egui::vec2(a.0 * k, a.1 * k),
                     c + egui::vec2(b.0 * k, b.1 * k)],
                    egui::Stroke::new(2.4_f32, egui::Color32::WHITE));
            }
        } else if hovered {
            painter.circle_stroke(center, radius - 0.5,
                egui::Stroke::new(1.4_f32,
                    egui::Color32::from_rgba_unmultiplied(
                        240, 195, 92, 150)));
        }
    }

    /// One round colour-filter disc: real mana symbol only, big
    /// and kringelig in its glass circle like the web version
    /// (72px disc, symbol 81 % of it), three states
    /// (only / excluded / neutral).
    fn colour_cell(&mut self, ui: &mut egui::Ui, code: &'static str,
                   name_en: &'static str, name_de: &'static str,
                   centre: egui::Pos2, disc: f32) {
        let state = *self.color_filter.get(code).unwrap_or(&0);
        let rect = egui::Rect::from_center_size(
            centre, egui::vec2(disc, disc));
        let resp = ui.interact(rect, ui.id().with(("colour", code)),
            egui::Sense::click());
        let painter = ui.painter();
        Self::glass_disc(painter, centre, disc / 2.0, 0);
        if state == 1 {
            painter.circle_filled(centre, disc / 2.0,
                egui::Color32::from_rgba_unmultiplied(240, 195, 92, 64));
        } else if state == 2 {
            painter.circle_filled(centre, disc / 2.0,
                egui::Color32::from_rgba_unmultiplied(147, 0, 10, 110));
        }
        // Symbol opacity like the web: .75 neutral, 1 included,
        // .35 excluded.
        let alpha = match state { 1 => 255, 2 => 90, _ => 191 };
        paint_symbol(painter, self.symbols.mana(code), centre,
            disc * 0.81,
            egui::Color32::from_rgba_unmultiplied(255, 255, 255, alpha));
        Self::disc_state(painter, centre, disc / 2.0, state,
            resp.hovered());
        let hint = i18n::translate(self.lang(), name_en, name_de);
        if resp.on_hover_text(hint).clicked() {
            let next = (state + 1) % 3;
            if next == 0 { self.color_filter.remove(code); }
            else { self.color_filter.insert(code, next); }
        }
    }

    /// One round type-emblem disc with its meaning underneath:
    /// the web version's coloured Lucide symbol (green paw,
    /// yellow bolt, violet wand, sand cog, blue moon, gold
    /// orbit, red swords, green mountain, pink kindred) on dark
    /// glass, three states like the colours.
    fn type_cell(&mut self, ui: &mut egui::Ui, ty: CardType,
                 rect: egui::Rect, disc: f32, label_size: f32) {
        let state = *self.type_filter.get(&ty).unwrap_or(&0);
        let resp = ui.interact(rect, ui.id().with(("type", ty.label_en())),
            egui::Sense::click());
        let painter = ui.painter();
        let center = egui::pos2(rect.center().x, rect.top() + disc / 2.0);
        Self::glass_disc(painter, center, disc / 2.0, 1);
        if state == 1 {
            painter.circle_filled(center, disc / 2.0,
                egui::Color32::from_rgba_unmultiplied(240, 195, 92, 64));
        } else if state == 2 {
            painter.circle_filled(center, disc / 2.0,
                egui::Color32::from_rgba_unmultiplied(147, 0, 10, 110));
        }
        let alpha = match state { 1 => 255, 2 => 90, _ => 230 };
        paint_symbol(painter, self.symbols.emblem(ty), center,
            disc * 0.66,
            egui::Color32::from_rgba_unmultiplied(255, 255, 255, alpha));
        Self::disc_state(painter, center, disc / 2.0, state,
            resp.hovered());
        let label = i18n::translate(self.lang(), ty.label_en(), ty.label_de());
        // Shrink long words (Enchantment, Planeswalker,
        // Spontanzauber) so they stay on one line in their cell.
        let units: f32 = label.chars().map(|c| {
            if (c as u32) >= 0x2E80 { 1.0 } else { 0.54 }
        }).sum();
        let font = ((rect.width() + 6.0) / units.max(1.0))
            .clamp(8.5, label_size);
        painter.text(
            egui::pos2(rect.center().x, rect.top() + disc + 11.0),
            egui::Align2::CENTER_CENTER, label,
            egui::FontId::proportional(font),
            match state {
                1 => GOLD,
                2 => egui::Color32::from_rgba_unmultiplied(255, 180, 171, 204),
                _ => MUTED,
            });
        if resp.on_hover_text(label).clicked() {
            let next = (state + 1) % 3;
            if next == 0 { self.type_filter.remove(&ty); }
            else { self.type_filter.insert(ty, next); }
        }
    }

    /// Filter glass panel exactly like the web version: six big
    /// colour discs (white, blue, red, black, green, colourless
    /// — symbol only), under them the nine coloured type discs
    /// with their names (one line when wide, 5 + 4 in the colour
    /// gaps when narrow), then the two big dark buttons
    /// Sortierung / Export. No search field and no All button in
    /// the panel, like the web version. Liquid glass behind it
    /// all; pinned, the cards shine through the glass.
    fn controls(&mut self, ui: &mut egui::Ui) {
        let y0 = ui.cursor().top();
        // Top margin is part of controls_h in both modes
        // (normal + pinned), keeping heights identical.
        ui.add_space(8.0);
        let panel_w = ui.available_width();
        // Web breakpoints/sizes: padding 14 (10 narrow), colour
        // discs 72/64/52, type discs 48/44/38, buttons 64/60/56.
        let pad = if panel_w >= 640.0 { 14.0 } else { 10.0 };
        let inner_w = panel_w - pad * 2.0;
        let colour_disc = (if panel_w >= 1024.0 {
            72.0
        } else if panel_w >= 640.0 {
            64.0
        } else {
            52.0
        } as f32).min(inner_w / 6.0);
        let type_disc = if panel_w >= 1024.0 {
            48.0
        } else if panel_w >= 640.0 {
            44.0
        } else {
            38.0
        };
        let label_size = if panel_w >= 1024.0 {
            13.0
        } else if panel_w >= 640.0 {
            12.0
        } else {
            10.0
        };
        let wide = panel_w >= 768.0;
        let type_row_h = type_disc + 22.0;
        let types_h = if wide {
            type_row_h
        } else {
            type_row_h * 2.0 + 6.0
        };
        let button_h = if panel_w >= 1024.0 {
            64.0
        } else if panel_w >= 640.0 {
            60.0
        } else {
            56.0
        };
        let panel_h = pad * 2.0 + colour_disc + 10.0 + types_h
            + 8.0 + button_h;
        let panel_rect = egui::Rect::from_min_size(
            egui::pos2(ui.cursor().left(), ui.cursor().top()),
            egui::vec2(panel_w, panel_h));
        let ctx = ui.ctx().clone();
        self.paint_glass(&ctx, ui.painter(), panel_rect);
        egui::Frame::new()
            .inner_margin(egui::Margin::same(pad as i8))
            .show(ui, |ui| {
                ui.set_width(inner_w);
                ui.spacing_mut().item_spacing = egui::vec2(0.0, 0.0);
                const COLOURS: [(&str, &str, &str); 6] = [
                    ("W", "White", "Weiß"), ("U", "Blue", "Blau"),
                    ("R", "Red", "Rot"), ("B", "Black", "Schwarz"),
                    ("G", "Green", "Grün"), ("C", "Colourless", "Farblos"),
                ];
                // Colour discs spread over the whole inner width
                // (justify-between), first/last flush with the
                // panel padding like the web version.
                let (row, _) = ui.allocate_exact_size(
                    egui::vec2(inner_w, colour_disc), egui::Sense::hover());
                let step = if inner_w > colour_disc {
                    (inner_w - colour_disc) / 5.0
                } else {
                    colour_disc
                };
                for (i, (code, en, de)) in COLOURS.iter().enumerate() {
                    let centre = egui::pos2(
                        row.left() + colour_disc / 2.0 + i as f32 * step,
                        row.center().y);
                    self.colour_cell(ui, code, en, de, centre, colour_disc);
                }
                ui.add_space(10.0);
                if wide {
                    // All nine type symbols on one line.
                    let (type_row, _) = ui.allocate_exact_size(
                        egui::vec2(inner_w, type_row_h), egui::Sense::hover());
                    let cell_w = inner_w / 9.0;
                    for (j, ty) in TYPE_FILTERS.iter().enumerate() {
                        let rect = egui::Rect::from_min_size(
                            egui::pos2(type_row.left() + j as f32 * cell_w,
                                       type_row.top()),
                            egui::vec2(cell_w, type_row_h));
                        self.type_cell(ui, *ty, rect, type_disc, label_size);
                    }
                } else {
                    // Narrow: first five centred exactly in the
                    // gaps between the six colours, second row of
                    // four offset by half a step between them
                    // (web geometry in theme.css).
                    let gap_step = step;
                    let first_gap = colour_disc / 2.0 + gap_step / 2.0;
                    let (type_rows, _) = ui.allocate_exact_size(
                        egui::vec2(inner_w, types_h), egui::Sense::hover());
                    for (j, ty) in TYPE_FILTERS.iter().enumerate() {
                        let (cx, top) = if j < 5 {
                            (type_rows.left() + first_gap
                                + j as f32 * gap_step, type_rows.top())
                        } else {
                            (type_rows.left() + first_gap + gap_step / 2.0
                                + (j - 5) as f32 * gap_step,
                             type_rows.top() + type_row_h + 6.0)
                        };
                        let rect = egui::Rect::from_min_size(
                            egui::pos2(cx - gap_step / 2.0, top),
                            egui::vec2(gap_step, type_row_h));
                        self.type_cell(ui, *ty, rect, type_disc, label_size);
                    }
                }
                ui.add_space(8.0);
                // Two big dark glass buttons, equal halves, gold
                // text (web m3-btn-outlined + apk-button-56).
                let gap = 6.0;
                let btn_w = (inner_w - gap) / 2.0;
                let (btn_row, _) = ui.allocate_exact_size(
                    egui::vec2(inner_w, button_h), egui::Sense::hover());
                let sort_label = self.sort.short_label(self.lang()).to_string();
                let export_label = self.t("Export", "Export").to_string();
                for (i, label) in [sort_label, export_label].iter().enumerate() {
                    let rect = egui::Rect::from_min_size(
                        egui::pos2(btn_row.left()
                            + i as f32 * (btn_w + gap), btn_row.top()),
                        egui::vec2(btn_w, button_h));
                    let resp = ui.interact(rect,
                        ui.id().with(("panel-button", i)),
                        egui::Sense::click());
                    let painter = ui.painter();
                    glass_pill(painter, rect, resp.hovered());
                    painter.text(rect.center(),
                        egui::Align2::CENTER_CENTER, label,
                        egui::FontId::proportional(
                            if panel_w >= 1024.0 { 15.0 } else { 14.0 }),
                        GOLD);
                    if resp.clicked() {
                        if i == 0 {
                            self.show_sort = true;
                        } else {
                            self.show_export_choice = true;
                        }
                    }
                }
            });
        ui.add_space(8.0);
        self.controls_h = ui.cursor().top() - y0;
    }

    fn grid(&mut self, ui: &mut egui::Ui) {
        // Cards centred exactly under the filter panel: the
        // grid spans the same content width, tiles stretch to
        // fill it, equal margins left/right (Jens 23.12.2026:
        // cards were left-shifted with a gap on the right).
        let cards = self.visible_cards();
        if cards.is_empty() {
            if self.collection.cards.is_empty() {
                // Blue guide panel with a real button, not just text.
                ui.add_space(36.0);
                glass_frame().show(ui, |ui| {
                    ui.set_width(ui.available_width());
                    ui.vertical_centered(|ui| {
                        ui.label(egui::RichText::new(self.t(
                            "No cards yet",
                            "Noch keine Karten",
                        )).size(22.0).strong().color(GOLD));
                        ui.label(egui::RichText::new(self.t(
                            "Connect Google Drive and your collection appears here. One click: the app first searches the usual Google Drive folder for magic-sammlung.json automatically; only if it finds nothing do you pick that file once.",
                            "Google Drive verbinden, dann erscheint deine Sammlung hier. Ein Klick: Die App sucht zuerst automatisch im üblichen Google-Drive-Ordner nach magic-sammlung.json; nur wenn sie nichts findet, wählst du diese Datei einmal aus.",
                        )).color(CREAM).size(16.0));
                        ui.add_space(8.0);
                        if ui.add_sized([280.0, 48.0], egui::Button::new(
                            egui::RichText::new(self.t(
                                "Connect Google Drive",
                                "Google Drive verbinden",
                            )).size(17.0).strong().color(GOLD),
                        )).clicked() {
                            // Sync lives in Settings > Sync tab.
                            self.settings_tab = 2;
                            self.show_settings = true;
                        }
                        if ui.button(self.t(
                            "Or add manually with +",
                            "Oder mit + manuell hinzufügen",
                        )).clicked() {
                            self.show_add = true;
                        }
                    });
                });
                return;
            }
            ui.vertical_centered(|ui| {
                ui.add_space(50.0);
                {
                    ui.label(egui::RichText::new(self.t(
                        "No cards match the current filter.",
                        "Keine Karten für den aktuellen Filter.",
                    )).color(CREAM).size(16.0));
                    if ui.button(self.t("Reset filters", "Filter zurücksetzen")).clicked() {
                        self.color_filter.clear();
                        self.type_filter.clear();
                        self.search.clear();
                    }
                }
            });
            return;
        }
        let ctx = ui.ctx().clone();
        let mut last_type: Option<CardType> = None;
        let (cols, tile_w, gap, row_h) = grid_geometry(ui.available_width());
        let mut idx = 0;
        while idx < cards.len() {
            if self.sort == Sort::Type {
                let ty = cards[idx].primary_type();
                if last_type != Some(ty) {
                    last_type = Some(ty);
                    let n: i64 = cards.iter()
                        .filter(|c| c.primary_type() == ty)
                        .map(|c| c.count.max(0)).sum();
                    ui.horizontal(|ui| {
                        let (rect, _) = ui.allocate_exact_size(egui::vec2(30.0, 30.0), egui::Sense::hover());
                        Self::glass_disc(ui.painter(), rect.center(), 15.0, 2);
                        paint_symbol(ui.painter(), self.symbols.emblem(ty),
                            rect.center(), 17.0, egui::Color32::WHITE);
                        ui.label(egui::RichText::new(
                            i18n::translate(self.lang(), ty.label_en(), ty.label_de())
                        ).size(18.0).strong().color(CREAM));
                        ui.label(egui::RichText::new(format!("· {n}"))
                            .size(14.0).color(MUTED));
                    });
                }
            }
            // Row culling: rows far outside the viewport only
            // reserve their fixed height instead of laying out and
            // painting every tile every frame (scrolling crawled).
            let mut row_count = 0;
            while row_count < cols && idx + row_count < cards.len() {
                if self.sort == Sort::Type
                    && last_type != Some(cards[idx + row_count].primary_type())
                {
                    break;
                }
                row_count += 1;
            }
            let clip = ui.clip_rect();
            let row_top = ui.cursor().top();
            if row_top + row_h < clip.top() - 320.0
                || row_top > clip.bottom() + 320.0
            {
                ui.add_space(row_h);
                idx += row_count;
                continue;
            }
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = gap;
                for _ in 0..row_count {
                    let card = cards[idx].clone();
                    self.card_tile(ui, &ctx, &card, tile_w, row_h);
                    idx += 1;
                }
            });
        }
    }

    fn card_tile(&mut self, ui: &mut egui::Ui, ctx: &egui::Context,
                 card: &CardEntry, tile_w: f32, row_h: f32) {
        ui.vertical(|ui| {
            ui.set_width(tile_w);
            // Fixed tile height so culled rows reserve exactly the
            // same space as drawn rows.
            ui.set_min_height(row_h);
            let cover = self.cover(ctx, card, false);
            let cover_h = tile_w * 246.0 / 176.0;
            let (rect, resp) = ui.allocate_exact_size(
                egui::vec2(tile_w, cover_h), egui::Sense::click());
            let painter = ui.painter();
            if let Some(tex) = cover {
                painter.image(tex.id(), rect,
                    egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                    egui::Color32::WHITE);
            }
            painter.rect_stroke(rect, 10.0,
                egui::Stroke::new(1.2_f32, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 130)),
                egui::StrokeKind::Inside);
            if card.foil {
                // Foil shimmer sweeping over the cover.
                let t = (self.elapsed() * 0.22).fract();
                let x = rect.left() - 30.0 + (rect.width() + 60.0) * t;
                let clip = painter.with_clip_rect(rect);
                clip.line_segment(
                    [egui::pos2(x, rect.top()), egui::pos2(x - 46.0, rect.bottom())],
                    egui::Stroke::new(26.0_f32, egui::Color32::from_rgba_unmultiplied(255, 240, 200, 42)),
                );
                clip.line_segment(
                    [egui::pos2(x + 22.0, rect.top()), egui::pos2(x - 24.0, rect.bottom())],
                    egui::Stroke::new(10.0_f32, egui::Color32::from_rgba_unmultiplied(190, 220, 255, 42)),
                );
                ui.ctx().request_repaint_after(std::time::Duration::from_millis(50));
            }
            // Type emblem top-left on the cover: the web
            // version's coloured symbol on a dark glass disc;
            // an unrecognised type gets none, never a wrong one.
            let ty = card.primary_type();
            if self.symbols.emblem(ty).is_some() {
                let center = rect.min + egui::vec2(20.0, 20.0);
                Self::glass_disc(painter, center, 15.0, 2);
                paint_symbol(painter, self.symbols.emblem(ty),
                    center, 17.0, egui::Color32::WHITE);
            }
            if card.count > 1 {
                let center = rect.right_top() + egui::vec2(-20.0, 20.0);
                painter.circle_filled(center, 15.0,
                    egui::Color32::from_rgba_unmultiplied(10, 30, 70, 225));
                painter.circle_stroke(center, 15.0, egui::Stroke::new(1.4_f32, GOLD));
                painter.text(center, egui::Align2::CENTER_CENTER,
                    format!("×{}", card.count), egui::FontId::proportional(14.0), GOLD);
            }
            if resp.clicked() {
                self.detail_key = Some(card.key());
            }
            ui.label(egui::RichText::new(card.display_name()).strong().color(CREAM));
            ui.label(egui::RichText::new(format!(
                "{} {} · {}{}",
                card.set, card.collector,
                self.money(self.eff_price(card)),
                if card.foil { " · Foil" } else { "" }
            )).color(MUTED).small());
        });
    }

    fn sort_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_sort;
        egui::Window::new(self.t("Sort", "Sortierung"))
            .order(egui::Order::Tooltip)
            .anchor(egui::Align2::CENTER_CENTER, [0.0, 0.0])
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_min_width(360.0);
                let lang = self.lang().to_string();
                for s in Sort::all() {
                    let selected = self.sort == s;
                    let btn = egui::Button::new(
                        egui::RichText::new(s.label(&lang))
                            .color(if selected { GOLD } else { CREAM })
                            .strong(),
                    ).fill(if selected {
                        egui::Color32::from_rgba_unmultiplied(232, 190, 96, 60)
                    } else {
                        egui::Color32::from_rgba_unmultiplied(24, 52, 104, 200)
                    });
                    if ui.add_sized([360.0, 36.0], btn).clicked() {
                        self.sort = s;
                        self.cfg.sort = s.key().into();
                        sync::save_config(&self.cfg);
                        self.show_sort = false;
                    }
                }
            });
        self.show_sort = open && self.show_sort;
    }

    fn scan_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_scan;
        egui::Window::new(self.t("Scan", "Scannen"))
            .order(egui::Order::Tooltip)
            .anchor(egui::Align2::CENTER_CENTER, [0.0, 0.0])
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_max_width(420.0);
                ui.label(self.t(
                    "Camera scanning is not part of the Windows version. Scanning stays on your phone / in the web app; the collection then syncs here via Google Drive. Here you add cards with the gold + button.",
                    "Kamera-Scannen ist in der Windows-Version nicht enthalten. Scannen bleibt auf deinem Handy / in der Web-App; die Sammlung synchronisiert sich dann über Google Drive hierher. Hier fügst du Karten mit dem goldenen +-Knopf hinzu.",
                ));
                if ui.button(self.t("Add manually", "Manuell hinzufügen")).clicked() {
                    self.show_scan = false;
                    self.show_add = true;
                }
            });
        self.show_scan = open && self.show_scan;
    }

    /// Blue export choice: CSV or text list, then save.
    fn export_choice_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_export_choice;
        egui::Window::new(self.t("Export", "Export"))
            .order(egui::Order::Tooltip)
            .anchor(egui::Align2::CENTER_CENTER, [0.0, 0.0])
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_min_width(320.0);
                if ui.add_sized([320.0, 44.0], egui::Button::new(
                    egui::RichText::new(self.t("Export CSV", "Als CSV exportieren"))
                        .size(16.0).color(CREAM),
                )).clicked() {
                    self.show_export_choice = false;
                    self.open_export(true);
                }
                if ui.add_sized([320.0, 44.0], egui::Button::new(
                    egui::RichText::new(self.t("Export text list", "Textliste exportieren"))
                        .size(16.0).color(CREAM),
                )).clicked() {
                    self.show_export_choice = false;
                    self.open_export(false);
                }
            });
        self.show_export_choice = open && self.show_export_choice;
    }

    /// Clear blue guide when the automatic Drive search found
    /// nothing: pick magic-sammlung.json once in the Drive folder.
    fn drive_help_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_drive_help;
        egui::Window::new(self.t("Connect Google Drive", "Google Drive verbinden"))
            .order(egui::Order::Tooltip)
            .anchor(egui::Align2::CENTER_CENTER, [0.0, 0.0])
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_max_width(460.0);
                ui.label(egui::RichText::new(self.t(
                    "No magic-sammlung.json found in the usual Google Drive folders yet.",
                    "In den üblichen Google-Drive-Ordnern wurde noch keine magic-sammlung.json gefunden.",
                )).strong().color(GOLD).size(16.0));
                ui.label(self.t(
                    "If Google Drive for Desktop is installed, pick the file magic-sammlung.json inside your Drive folder (e.g. Google Drive, Meine Ablage / My Drive) once. The app remembers it, merges your collection and never overwrites it with an empty one. If Drive for Desktop is not installed yet, install it first and sign in with your Google account, then tap \u{201c}Drive verbinden\u{201d} again — the file is then found automatically.",
                    "Wenn Google Drive für Desktop installiert ist, wähle einmal die Datei magic-sammlung.json in deinem Drive-Ordner (z. B. Google Drive, Meine Ablage). Die App merkt sie sich, führt deine Sammlung zusammen und überschreibt sie nie mit einer leeren. Falls Drive für Desktop noch nicht installiert ist, installiere es zuerst und melde dich mit deinem Google-Konto an, dann tippe erneut auf „Drive verbinden“ — die Datei wird dann automatisch gefunden.",
                ));
                ui.horizontal(|ui| {
                    if ui.add_sized([240.0, 44.0], egui::Button::new(
                        egui::RichText::new(self.t(
                            "Choose file …", "Datei wählen …",
                        )).size(16.0).strong().color(GOLD),
                    )).clicked() {
                        if let Some(path) = rfd::FileDialog::new()
                            .set_file_name(sync::SYNC_FILE_NAME)
                            .add_filter("JSON", &["json"])
                            .pick_file()
                        {
                            self.cfg.sync_file = path.display().to_string();
                            sync::save_config(&self.cfg);
                            self.show_drive_help = false;
                            let action = self.pending_drive;
                            self.run_drive_action(action);
                        }
                    }
                    if ui.button(self.t("Search again", "Erneut suchen")).clicked() {
                        self.show_drive_help = false;
                        let action = self.pending_drive;
                        self.drive_action(action);
                    }
                });
            });
        self.show_drive_help = open && self.show_drive_help;
    }

    fn export_window(&mut self, ctx: &egui::Context) {
        let Some(csv) = self.export_csv else { return };
        let mut open = true;
        let mut save = false;
        let screen = ctx.screen_rect();
        let size = egui::vec2(
            640.0_f32.min(screen.width() - 24.0),
            220.0_f32.min(screen.height() - 24.0));
        egui::Window::new(if csv {
            self.t("Export CSV", "Als CSV exportieren")
        } else {
            self.t("Export text list", "Textliste exportieren")
        })
            .order(egui::Order::Tooltip)
            .fixed_pos(screen.center() - size / 2.0)
            .fixed_size(size)
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.label(self.t("Save to:", "Speichern unter:"));
                ui.add(egui::TextEdit::singleline(&mut self.export_path).desired_width(520.0));
                ui.horizontal(|ui| {
                    if ui.button(self.t("Choose folder …", "Ordner wählen …")).clicked() {
                        if let Some(dir) = rfd::FileDialog::new().pick_folder() {
                            let name = if csv { "mtg-collection.csv" } else { "mtg-collection.txt" };
                            self.export_path = dir.join(name).display().to_string();
                        }
                    }
                    if ui.button(self.t("Save", "Speichern")).clicked() {
                        save = true;
                    }
                });
            });
        if save {
            let path = PathBuf::from(self.export_path.trim());
            match std::fs::write(&path, self.export_text(csv)) {
                Ok(()) => self.status = format!("Export: {}", path.display()),
                Err(e) => self.status = format!("Export: {e}"),
            }
            self.export_csv = None;
        } else if !open {
            self.export_csv = None;
        }
    }

    fn flag_choice(&mut self, ui: &mut egui::Ui, flag: Flag, label: &str, selected: bool) -> bool {
        let (rect, resp) = ui.allocate_exact_size(egui::vec2(190.0, 46.0), egui::Sense::click());
        let painter = ui.painter();
        painter.rect_filled(rect, 10.0, if selected {
            egui::Color32::from_rgba_unmultiplied(232, 190, 96, 55)
        } else {
            egui::Color32::from_rgba_unmultiplied(24, 52, 104, 200)
        });
        painter.rect_stroke(rect, 10.0,
            egui::Stroke::new(if selected { 2.0_f32 } else { 1.0_f32 },
                if selected { GOLD } else { egui::Color32::from_rgba_unmultiplied(168, 182, 205, 90) }),
            egui::StrokeKind::Inside);
        // Real straight flag rectangle.
        let flag_rect = egui::Rect::from_min_size(
            rect.min + egui::vec2(10.0, 9.0), egui::vec2(42.0, 28.0));
        draw_flag(painter, flag_rect, flag);
        painter.text(rect.min + egui::vec2(62.0, 23.0), egui::Align2::LEFT_CENTER,
            label, egui::FontId::proportional(15.0),
            if selected { GOLD } else { CREAM });
        resp.clicked()
    }

    fn settings_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_settings;
        // Fixed position and fixed size (Jens, 23.12.2026: the
        // window shifted when tapping a language). The size never
        // depends on the chosen language or tab, so nothing moves.
        let screen = ctx.screen_rect();
        let size = egui::vec2(
            700.0_f32.min(screen.width() - 24.0),
            580.0_f32.min(screen.height() - 24.0));
        egui::Window::new(self.t("Settings", "Einstellungen"))
            .order(egui::Order::Tooltip)
            .fixed_pos(screen.center() - size / 2.0)
            .fixed_size(size)
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_width(size.x - 24.0);
                // Tabs: Language, Currency and Sync with Drive.
                ui.horizontal(|ui| {
                    for (tab, label) in [
                        (0u8, self.t("Language", "Sprache")),
                        (1u8, self.t("Currency", "Währung")),
                        (2u8, self.t("Sync", "Sync")),
                    ] {
                        let selected = self.settings_tab == tab;
                        let btn = egui::Button::new(
                            egui::RichText::new(label).size(16.0)
                                .strong()
                                .color(if selected { DEEP } else { CREAM }))
                            .fill(if selected { GOLD } else {
                                egui::Color32::from_rgba_unmultiplied(26, 58, 118, 215)
                            });
                        if ui.add_sized([180.0, 40.0], btn).clicked() {
                            self.settings_tab = tab;
                        }
                    }
                });
                ui.separator();
                egui::ScrollArea::vertical()
                    .max_height(size.y - 190.0)
                    .auto_shrink([false, false])
                    .show(ui, |ui| {
                if self.settings_tab == 0 {
                ui.label(egui::RichText::new(self.t("Language", "Sprache")).strong().color(GOLD));
                // All eleven languages of the web version, each
                // with its real straight flag.
                for chunk in i18n::LANGUAGES.chunks(3) {
                    ui.horizontal(|ui| {
                        for (code, name) in chunk {
                            let selected = self.lang() == *code;
                            if self.flag_choice(ui, flag_for_lang(code), name, selected) {
                                self.cfg.language = code.to_string();
                                sync::save_config(&self.cfg);
                            }
                        }
                    });
                }
                } else if self.settings_tab == 1 {
                ui.label(egui::RichText::new(self.t("Currency", "Währung")).strong().color(GOLD));
                // Eleven currencies, same count as the languages.
                for chunk in CURRENCIES.chunks(3) {
                    ui.horizontal(|ui| {
                        for (code, label, flag) in chunk {
                            let selected = self.currency_code() == *code;
                            if self.flag_choice(ui, *flag, label, selected) {
                                self.cfg.currency = code.to_string();
                                self.cfg.currency_usd = *code == "USD";
                                sync::save_config(&self.cfg);
                                self.complete_prices_async();
                            }
                        }
                    });
                }
                ui.label(egui::RichText::new(self.t(
                    "Real card prices exist only in Euro and US Dollar (Scryfall). The other currencies honestly show – instead of an invented conversion.",
                    "Echte Kartenpreise gibt es nur in Euro und US-Dollar (Scryfall). Die anderen Währungen zeigen ehrlich – statt einer erfundenen Umrechnung.",
                )).color(MUTED).small());
                } else {
                ui.label(egui::RichText::new(self.t(
                    "Sync with Google Drive", "Sync mit Google Drive",
                )).strong().color(GOLD));
                ui.label(format!(
                    "Google Drive: {}",
                    if self.drive_connected() {
                        self.t("connected", "verbunden")
                    } else {
                        self.t("not connected", "nicht verbunden")
                    },
                ));
                ui.label(self.t(
                    "Same shared file magic-sammlung.json as web/Android. One click: the app searches the usual Google Drive folder automatically; only if it finds nothing do you pick the file once.",
                    "Dieselbe gemeinsame Datei magic-sammlung.json wie Web/Android. Ein Klick: Die App sucht automatisch im üblichen Google-Drive-Ordner; nur wenn sie nichts findet, wählst du die Datei einmal aus.",
                ));
                ui.horizontal(|ui| {
                    if ui.button(self.t("Connect Drive", "Drive verbinden")).clicked() {
                        self.connect_drive();
                    }
                    if ui.button(self.t("Save to Drive", "In Drive sichern")).clicked() {
                        self.drive_action(DriveAction::Save);
                    }
                    if ui.button(self.t("Load from Drive", "Aus Drive laden")).clicked() {
                        self.drive_action(DriveAction::Load);
                    }
                });
                // Advanced fallback only, collapsed: manual sync
                // file path and the user's own OAuth client. The
                // main route above needs neither.
                egui::CollapsingHeader::new(self.t(
                    "Advanced: manual file / own Google OAuth client",
                    "Erweitert: Datei manuell / eigener Google-OAuth-Client",
                )).show(ui, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(self.t("Sync file:", "Sync-Datei:"));
                        ui.add(egui::TextEdit::singleline(&mut self.cfg.sync_file)
                            .desired_width(320.0));
                        if ui.button(self.t("Choose …", "Wählen …")).clicked() {
                            if let Some(path) = rfd::FileDialog::new()
                                .set_file_name(sync::SYNC_FILE_NAME)
                                .add_filter("JSON", &["json"])
                                .pick_file()
                            {
                                self.cfg.sync_file = path.display().to_string();
                                sync::save_config(&self.cfg);
                                self.sync_now(true);
                            }
                        }
                    });
                    ui.horizontal(|ui| {
                        ui.label("Google Client ID:");
                        ui.add(egui::TextEdit::singleline(&mut self.cfg.google_client_id)
                            .desired_width(300.0));
                    });
                    ui.horizontal(|ui| {
                        ui.label("Google Client Secret:");
                        ui.add(egui::TextEdit::singleline(&mut self.cfg.google_client_secret)
                            .password(true).desired_width(300.0));
                    });
                    if ui.button(self.t(
                        "Connect Drive API (browser sign-in)",
                        "Drive-API verbinden (Browser-Anmeldung)",
                    )).clicked() {
                        sync::save_config(&self.cfg);
                        let (id, secret) = (
                            self.cfg.google_client_id.clone(),
                            self.cfg.google_client_secret.clone(),
                        );
                        let tx = self.tx.clone();
                        std::thread::spawn(move || {
                            let _ = tx.send(Msg::DriveConnected(
                                sync::oauth_connect(&id, &secret)));
                        });
                        self.status = self.t(
                            "Browser sign-in opened …",
                            "Browser-Anmeldung geöffnet …",
                        ).into();
                    }
                });
                }
                    });
                ui.separator();
                ui.label(egui::RichText::new(self.t(
                    "Camera scanning stays on phone/web; here you add cards manually with the gold + button.",
                    "Kamera-Scannen bleibt auf Handy/Web; hier fügst du Karten manuell mit dem goldenen +-Knopf hinzu.",
                )).color(MUTED).small());
                ui.label(egui::RichText::new("MTG Collection 1.38").color(MUTED).small());
            });
        self.show_settings = open;
    }

    fn add_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_add;
        let screen = ctx.screen_rect();
        let size = egui::vec2(
            780.0_f32.min(screen.width() - 24.0),
            580.0_f32.min(screen.height() - 24.0));
        egui::Window::new(self.t("+ Add manually", "+ Manuell hinzufügen"))
            .order(egui::Order::Tooltip)
            .fixed_pos(screen.center() - size / 2.0)
            .fixed_size(size)
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                let mut do_search = false;
                ui.horizontal(|ui| {
                    let name_hint = self.t("Card name …", "Kartenname …").to_string();
                    let resp = ui.add(egui::TextEdit::singleline(&mut self.add_query)
                        .hint_text(name_hint)
                        .desired_width(380.0));
                    if resp.lost_focus() && ui.input(|i| i.key_pressed(egui::Key::Enter)) {
                        do_search = true;
                    }
                    ui.checkbox(&mut self.add_foil, "Foil");
                    if ui.button(self.t("Search", "Suchen")).clicked() {
                        do_search = true;
                    }
                });
                if do_search && !self.add_query.trim().is_empty() {
                    let q = self.add_query.clone();
                    let tx = self.tx.clone();
                    std::thread::spawn(move || {
                        let _ = tx.send(Msg::SearchResults(scryfall::search_printings(&q)));
                    });
                }
                ui.label(self.t(
                    "Tap a preview to add exactly that printing.",
                    "Vorschau antippen, um genau diesen Druck hinzuzufügen."));
                let results = self.add_results.clone();
                let ctx2 = ui.ctx().clone();
                egui::ScrollArea::vertical().show(ui, |ui| {
                    let cols = ((ui.available_width() / 164.0) as usize).max(1);
                    for chunk in results.chunks(cols) {
                        ui.horizontal(|ui| {
                            for card in chunk {
                                ui.vertical(|ui| {
                                    ui.set_width(154.0);
                                    let cover = self.cover(&ctx2, card, false);
                                    let (rect, resp) = ui.allocate_exact_size(
                                        egui::vec2(146.0, 204.0), egui::Sense::click());
                                    if let Some(tex) = cover {
                                        ui.painter().image(tex.id(), rect,
                                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                                            egui::Color32::WHITE);
                                    }
                                    if resp.clicked() {
                                        self.add_card(card.clone());
                                        self.status = format!("{}: {}",
                                            self.t("Added", "Hinzugefügt"), card.display_name());
                                    }
                                    ui.label(egui::RichText::new(card.display_name()).small().color(CREAM));
                                    ui.label(egui::RichText::new(format!(
                                        "{} {} · {} · {}",
                                        card.set, card.collector, card.lang.to_uppercase(),
                                        self.money(self.eff_price(card))
                                    )).small().color(MUTED));
                                });
                            }
                        });
                    }
                });
            });
        self.show_add = open;
    }

    fn detail_window(&mut self, ctx: &egui::Context) {
        let Some(key) = self.detail_key.clone() else { return };
        let Some(card) = self.collection.cards.iter().find(|c| c.key() == key).cloned() else {
            self.detail_key = None;
            return;
        };
        let mut open = true;
        let mut action: Option<&str> = None;
        // Fixed centred size, Order::Tooltip: always over the
        // pinned filter bar, like the web version.
        let screen = ctx.screen_rect();
        let size = egui::vec2(
            760.0_f32.min(screen.width() - 24.0),
            680.0_f32.min(screen.height() - 24.0));
        egui::Window::new(card.display_name())
            .order(egui::Order::Tooltip)
            .fixed_pos(screen.center() - size / 2.0)
            .fixed_size(size)
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
              egui::ScrollArea::vertical()
                .auto_shrink([false, false])
                .show(ui, |ui| {
                ui.horizontal(|ui| {
                    let cover = self.cover(ctx, &card, true);
                    let (rect, resp) = ui.allocate_exact_size(egui::vec2(306.0, 428.0), egui::Sense::click());
                    if let Some(tex) = cover {
                        ui.painter().image(tex.id(), rect,
                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                            egui::Color32::WHITE);
                    }
                    let ty = card.primary_type();
                    if ty != CardType::Unknown {
                        let center = rect.min + egui::vec2(24.0, 24.0);
                        ui.painter().circle_filled(center, 18.0,
                            egui::Color32::from_rgba_unmultiplied(10, 30, 70, 225));
                        ui.painter().circle_stroke(center, 18.0, egui::Stroke::new(1.5_f32, GOLD));
                        paint_symbol(ui.painter(), self.symbols.emblem(ty),
                            center, 24.0, egui::Color32::WHITE);
                    }
                    if resp.clicked() {
                        self.zoom = Some(card.key());
                        self.zoom_factor = 1.0;
                    }
                    ui.vertical(|ui| {
                        ui.label(egui::RichText::new(card.display_name()).size(22.0).strong().color(CREAM));
                        ui.label(format!("{} · {} {}", card.set_name, card.set, card.collector));
                        ui.label(format!("{} · {}", card.type_line, card.rarity));
                        if !card.mana_cost.is_empty() {
                            ui.label(format!("{}: {}", self.t("Mana", "Mana"), card.mana_cost));
                        }
                        ui.label(egui::RichText::new(self.money(self.eff_price(&card)))
                            .size(20.0).strong().color(GOLD));
                        ui.label(format!("{}: {} · Foil: {} · {}",
                            self.t("Quantity", "Anzahl"), card.count,
                            if card.foil { self.t("yes", "ja") } else { self.t("no", "nein") }, card.lang.to_uppercase()));
                        if !card.oracle_text.is_empty() {
                            ui.separator();
                            ui.label(&card.oracle_text);
                        }
                        ui.separator();
                        ui.horizontal(|ui| {
                            if ui.button("−").clicked() { action = Some("minus"); }
                            if ui.button("+").clicked() { action = Some("plus"); }
                            if ui.button(self.t("Zoom", "Zoom")).clicked() { action = Some("zoom"); }
                            if ui.button(egui::RichText::new(self.t("Delete card", "Karte löschen"))
                                .color(egui::Color32::from_rgb(240, 120, 110))).clicked() {
                                action = Some("delete");
                            }
                        });
                        ui.label(egui::RichText::new(self.t(
                            "Tap the card again for zoom in highest resolution.",
                            "Karte nochmal antippen für Zoom in höchster Auflösung.",
                        )).color(MUTED).small());
                    });
                });
                });
            });
        match action {
            Some("plus") => {
                if let Some(c) = self.collection.cards.iter_mut().find(|c| c.key() == key) { c.count += 1; }
                self.persist();
            }
            Some("minus") => {
                if let Some(c) = self.collection.cards.iter_mut().find(|c| c.key() == key) {
                    c.count -= 1;
                    if c.count <= 0 {
                        self.collection.cards.retain(|c| c.key() != key);
                        self.detail_key = None;
                    }
                }
                self.persist();
            }
            Some("delete") => {
                self.collection.cards.retain(|c| c.key() != key);
                self.detail_key = None;
                self.persist();
            }
            Some("zoom") => {
                self.zoom = Some(key);
                self.zoom_factor = 1.0;
            }
            _ => {}
        }
        if !open {
            self.detail_key = None;
        }
    }

    fn zoom_window(&mut self, ctx: &egui::Context) {
        let Some(key) = self.zoom.clone() else { return };
        let Some(card) = self.collection.cards.iter().find(|c| c.key() == key).cloned() else {
            self.zoom = None;
            return;
        };
        // Highest Scryfall resolution (PNG of exactly this printing).
        let png_url = card.image_url.replace("/normal/", "/png/").replace(".jpg", ".png");
        let mut zoom_card = card.clone();
        if png_url != card.image_url {
            zoom_card.image_url = png_url;
            zoom_card.image_small.clear();
        }
        let mut open = true;
        // Fixed centred size inside the screen, so there is
        // always room beside the window to click and close
        // everything (before, 760x900 could reach past the
        // screen edge).
        let screen = ctx.screen_rect();
        let size = egui::vec2(
            760.0_f32.min(screen.width() - 24.0),
            900.0_f32.min(screen.height() - 24.0));
        egui::Window::new(format!("{}: {}", self.t("Zoom", "Zoom"), card.display_name()))
            .order(egui::Order::Tooltip)
            .fixed_pos(screen.center() - size / 2.0)
            .fixed_size(size)
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    ui.label("Zoom:");
                    ui.add(egui::Slider::new(&mut self.zoom_factor, 0.5..=3.0));
                });
                let cover = self.cover(ctx, &zoom_card, true);
                egui::ScrollArea::both().show(ui, |ui| {
                    let size = egui::vec2(680.0 * self.zoom_factor, 952.0 * self.zoom_factor);
                    let (rect, resp) = ui.allocate_exact_size(size, egui::Sense::click());
                    if let Some(tex) = cover {
                        ui.painter().image(tex.id(), rect,
                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                            egui::Color32::WHITE);
                    }
                    if resp.clicked() {
                        self.zoom = None;
                    }
                });
            });
        if !open {
            self.zoom = None;
        }
    }
}

/// Window/taskbar icon: the genuine Planeswalker symbol (the
/// original Magic: The Gathering symbol, gold on deep blue,
/// assets/app_icon.png rendered from the same vector source as
/// the Planeswalker emblem). No substitute glyph.
fn app_icon() -> egui::IconData {
    match decode_image(include_bytes!("../assets/app_icon.png")) {
        Ok(img) => egui::IconData {
            rgba: img.pixels.iter()
                .flat_map(|c| c.to_array()).collect(),
            width: img.width() as u32,
            height: img.height() as u32,
        },
        Err(_) => egui::IconData::default(),
    }
}

fn main() -> eframe::Result<()> {
    let _ = rustls::crypto::ring::default_provider().install_default();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size([1180.0, 860.0])
            .with_min_inner_size([780.0, 580.0])
            .with_icon(std::sync::Arc::new(app_icon()))
            .with_title("MTG Collection"),
        ..Default::default()
    };
    eframe::run_native(
        "MTG Collection",
        options,
        Box::new(|cc| Ok(Box::new(App::new(cc)))),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(type_line: &str) -> CardEntry {
        CardEntry { type_line: type_line.into(), ..Default::default() }
    }

    #[test]
    fn type_filter_three_states_like_web() {
        let creature = card("Kreatur — Mensch");
        let instant = card("Spontanzauber");
        let land = card("Standardland — Ebene");
        let none: HashMap<CardType, u8> = HashMap::new();
        assert!(type_matches(&none, &creature));
        // 1x: only this type; several "only" types combinable.
        let only_creature: HashMap<CardType, u8> =
            [(CardType::Creature, 1)].into_iter().collect();
        assert!(type_matches(&only_creature, &creature));
        assert!(!type_matches(&only_creature, &instant));
        let both: HashMap<CardType, u8> =
            [(CardType::Creature, 1), (CardType::Instant, 1)].into_iter().collect();
        assert!(type_matches(&both, &creature));
        assert!(type_matches(&both, &instant));
        assert!(!type_matches(&both, &land));
        // 2x: excluded, everything else stays.
        let no_land: HashMap<CardType, u8> =
            [(CardType::Land, 2)].into_iter().collect();
        assert!(type_matches(&no_land, &creature));
        assert!(!type_matches(&no_land, &land));
        // Only + excluded combined.
        let mixed: HashMap<CardType, u8> =
            [(CardType::Creature, 1), (CardType::Instant, 2)].into_iter().collect();
        assert!(type_matches(&mixed, &creature));
        assert!(!type_matches(&mixed, &instant));
        assert!(!type_matches(&mixed, &land));
    }

    #[test]
    fn money_never_negative() {
        assert_eq!(format_money(Some(0.0), false), "0,00 €");
        assert_eq!(format_money(Some(-0.0), false), "0,00 €");
        assert_eq!(format_money(Some(-3.5), false), "0,00 €");
        assert_eq!(format_money(Some(f64::NAN), false), "0,00 €");
        assert_eq!(format_money(Some(46.33), false), "46,33 €");
        assert_eq!(format_money(Some(-0.0), true), "$0.00");
        assert_eq!(format_money(None, false), "– €");
    }

    #[test]
    fn count_up_ends_exactly_and_never_negative() {
        assert_eq!(count_shown(46.33, 0.0), 0.0);
        assert_eq!(count_shown(46.33, 1.0), 46.33);
        assert_eq!(count_shown(46.33, 2.0), 46.33);
        assert_eq!(count_shown(-5.0, 0.5), 0.0);
        assert_eq!(count_shown(f64::NAN, 0.5), 0.0);
        // Visibly counting through the whole 2.5 s: strictly
        // increasing, and not nearly done after 40 % of the time.
        let mut prev = -1.0;
        for i in 0..=10 {
            let v = count_shown(46.33, i as f32 / 10.0);
            assert!(v > prev, "{i}: {v} <= {prev}");
            prev = v;
        }
        assert!(count_shown(46.33, 0.4) < 46.33 * 0.45);
        assert!(count_shown(46.33, 0.8) > 46.33 * 0.85);
    }

    #[test]
    fn grid_fills_filter_width_centred() {
        for avail in [320.0, 640.0, 768.0, 1024.0, 1234.0] {
            let (cols, tile_w, gap, row_h) = grid_geometry(avail);
            let filled = tile_w * cols as f32 + gap * (cols - 1) as f32;
            assert!((filled - avail).abs() < 0.01,
                "avail {avail}: filled {filled}");
            assert!(tile_w > 120.0 && row_h > tile_w);
        }
        assert_eq!(grid_geometry(1024.0).0, 5);
    }

    #[test]
    fn eleven_currencies_honest_prices() {
        assert_eq!(CURRENCIES.len(), 11);
        assert_eq!(format_money_cur(Some(46.33), "EUR"), "46,33 €");
        assert_eq!(format_money_cur(Some(46.33), "USD"), "$46.33");
        // No invented conversion: no value -> honest dash.
        assert_eq!(format_money_cur(None, "JPY"), "– ¥");
        assert_eq!(format_money_cur(None, "SEK"), "– kr");
        assert_eq!(format_money_cur(None, "CHF"), "– CHF");
    }

    #[test]
    fn type_filter_labels_are_the_meaning_under_the_emblem() {
        assert_eq!(CardType::Creature.label_de(), "Kreatur");
        assert_eq!(CardType::Instant.label_de(), "Spontanzauber");
        assert_eq!(TYPE_FILTERS.len(), 9);
    }

    #[test]
    fn type_glass_is_much_subtler_than_colour_glass() {
        // Open note 23.12.2026: colours super, types too krass.
        let (cg, cr, cs) = glass_strength(0);
        for kind in [1u8, 2] {
            let (g, r, sp) = glass_strength(kind);
            assert!(g < cg / 2 && r < cr && sp < cs / 2,
                "kind {kind} not subtle: {g}/{r}/{sp}");
        }
    }

    #[test]
    fn backdrop_click_beside_window_closes_all() {
        // Jens 23.12.2026: click beside zoom/detail/settings
        // closes all windows, no freeze, no restart.
        assert!(App::backdrop_click_closes(true, true));
        // The click that opens a window must not close it again.
        assert!(!App::backdrop_click_closes(false, true));
        assert!(!App::backdrop_click_closes(true, false));
        assert!(!App::backdrop_click_closes(false, false));
    }

    #[test]
    fn egui_backdrop_click_beside_window_not_inside() {
        // Headless egui frames replicating the real layering:
        // full-screen backdrop Area (Order::Foreground, click)
        // under a centred Window (Order::Tooltip). A click
        // beside the window must hit the backdrop (close all),
        // a click inside the window must not.
        use std::cell::Cell;
        use std::rc::Rc;
        fn run_click(pos: egui::Pos2) -> bool {
            let ctx = egui::Context::default();
            let clicked = Rc::new(Cell::new(false));
            let frame = |ctx: &egui::Context, events: Vec<egui::Event>| {
                let clicked = clicked.clone();
                let _ = ctx.run(
                    egui::RawInput {
                        screen_rect: Some(egui::Rect::from_min_size(
                            egui::pos2(0.0, 0.0), egui::vec2(800.0, 600.0))),
                        events,
                        ..Default::default()
                    },
                    |ctx| {
                        egui::Area::new(egui::Id::new("modal-backdrop"))
                            .fixed_pos(egui::pos2(0.0, 0.0))
                            .order(egui::Order::Foreground)
                            .movable(false)
                            .show(ctx, |ui| {
                                let (_rect, resp) = ui.allocate_exact_size(
                                    egui::vec2(800.0, 600.0),
                                    egui::Sense::click());
                                if resp.clicked() {
                                    clicked.set(true);
                                }
                            });
                        egui::Window::new("Detail")
                            .order(egui::Order::Tooltip)
                            .fixed_pos(egui::pos2(300.0, 200.0))
                            .fixed_size(egui::vec2(200.0, 200.0))
                            .collapsible(false)
                            .resizable(false)
                            .show(ctx, |ui| {
                                let _ = ui.allocate_exact_size(
                                    egui::vec2(180.0, 160.0),
                                    egui::Sense::click());
                            });
                    },
                );
            };
            frame(&ctx, vec![]);
            frame(&ctx, vec![egui::Event::PointerMoved(pos)]);
            frame(&ctx, vec![egui::Event::PointerButton {
                pos,
                button: egui::PointerButton::Primary,
                pressed: true,
                modifiers: egui::Modifiers::default(),
            }]);
            frame(&ctx, vec![egui::Event::PointerButton {
                pos,
                button: egui::PointerButton::Primary,
                pressed: false,
                modifiers: egui::Modifiers::default(),
            }]);
            clicked.get()
        }
        assert!(run_click(egui::pos2(50.0, 50.0)),
            "click beside window must hit backdrop");
        assert!(!run_click(egui::pos2(400.0, 300.0)),
            "click inside window must not hit backdrop");
    }

    #[test]
    fn glass_panel_gradient_has_no_visible_steps() {
        // Jens 23.12.2026: no single points/steps in the sheen.
        let img = glass_panel_image(480, 220, 960.0, 440.0);
        let mut max_step = 0i32;
        for y in 12..208 {
            for x in 13..468 {
                let a = img.pixels[y * 480 + x].a() as i32;
                let b = img.pixels[y * 480 + x - 1].a() as i32;
                max_step = max_step.max((a - b).abs());
            }
        }
        assert!(max_step <= 3, "alpha step {max_step} too hard");
        // Translucent, not opaque: background shines through.
        let mid = img.pixels[110 * 480 + 240].a();
        assert!((70..190).contains(&mid), "mid alpha {mid}");
    }
}
