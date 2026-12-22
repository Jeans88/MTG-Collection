//! MTG Collection – Windows client in Rust (egui), version 1.33.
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

mod model;
mod scryfall;
mod sync;

use model::{merge, CardEntry, CardType, CollectionFile};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::mpsc::{channel, Receiver, Sender};
use std::time::Instant;

const GOLD: egui::Color32 = egui::Color32::from_rgb(232, 190, 96);
const CREAM: egui::Color32 = egui::Color32::from_rgb(243, 238, 225);
const MUTED: egui::Color32 = egui::Color32::from_rgb(168, 182, 205);
const DEEP: egui::Color32 = egui::Color32::from_rgb(7, 20, 48);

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
    fn short_label(self, de: bool) -> &'static str {
        match (self, de) {
            (Sort::Type, false) => "Card type",
            (Sort::Type, true) => "Kartentyp",
            (Sort::Name, _) => "Name A–Z",
            (Sort::PriceDesc, false) => "Price high",
            (Sort::PriceDesc, true) => "Preis hoch",
            (Sort::PriceAsc, false) => "Price low",
            (Sort::PriceAsc, true) => "Preis niedrig",
            (Sort::Rarity, false) => "Rarity",
            (Sort::Rarity, true) => "Seltenheit",
            (Sort::Release, false) => "Release",
            (Sort::Release, true) => "Erscheinung",
            (Sort::Set, _) => "Edition",
            (Sort::Quantity, false) => "Quantity",
            (Sort::Quantity, true) => "Anzahl",
            (Sort::Added, false) => "Recent",
            (Sort::Added, true) => "Zuletzt",
        }
    }
    fn label(self, de: bool) -> &'static str {
        match (self, de) {
            (Sort::Type, false) => "Card type (creature, instant, sorcery …)",
            (Sort::Type, true) => "Kartentyp (Kreatur, Spontanzauber, Hexerei …)",
            (Sort::Name, _) => "Name A–Z",
            (Sort::PriceDesc, false) => "Price high to low",
            (Sort::PriceDesc, true) => "Preis hoch nach niedrig",
            (Sort::PriceAsc, false) => "Price low to high",
            (Sort::PriceAsc, true) => "Preis niedrig nach hoch",
            (Sort::Rarity, false) => "Rarity",
            (Sort::Rarity, true) => "Seltenheit",
            (Sort::Release, false) => "Release date",
            (Sort::Release, true) => "Erscheinungsdatum",
            (Sort::Set, _) => "Edition / set",
            (Sort::Quantity, false) => "Quantity",
            (Sort::Quantity, true) => "Anzahl",
            (Sort::Added, false) => "Recently added",
            (Sort::Added, true) => "Zuletzt hinzugefügt",
        }
    }
}

/// Type-emblem filter row (same order as web/APK, nine emblems
/// incl. other type).
const TYPE_FILTERS: [CardType; 9] = [
    CardType::Creature, CardType::Instant, CardType::Sorcery,
    CardType::Artifact, CardType::Enchantment, CardType::Planeswalker,
    CardType::Land, CardType::Battle, CardType::Other,
];

/// The real symbols, embedded as PNGs rendered from the exact
/// vector sources of web/APK (assets/symbol-sources/, rendered by
/// tools/make_symbols.py): official Scryfall mana symbols and the
/// gold type emblems. No hand-drawn substitute glyphs.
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
    other: Option<egui::TextureHandle>,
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
            other: sym!("type_other"),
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
            CardType::Land => self.land.as_ref(),
            CardType::Battle => self.battle.as_ref(),
            CardType::Other => self.other.as_ref(),
            CardType::Unknown => None,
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
                status = if cfg.language == "en" {
                    "Google Drive found automatically".into()
                } else {
                    "Google Drive automatisch gefunden".into()
                };
            }
        }
        if !cfg.sync_file.is_empty() {
            if let Ok(Some(remote)) = sync::read_sync_file(&PathBuf::from(&cfg.sync_file)) {
                collection = merge(&collection, &remote);
                sync::save_local_collection(&collection);
            }
        }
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
            dirty_sync: false,
            scroll_offset: 0.0,
            header_h: 0.0,
            controls_h: 0.0,
            scroll_to_top: false,
        };
        app.complete_prices_async();
        app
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
            // Half resolution is plenty for a soft gradient and
            // keeps regeneration cheap.
            let img = background_image(
                (size.x / 2.0).max(64.0) as usize,
                (size.y / 2.0).max(64.0) as usize,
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

    fn de(&self) -> bool { self.cfg.language != "en" }
    fn usd(&self) -> bool { self.cfg.currency_usd }
    fn t<'a>(&self, en: &'a str, de: &'a str) -> &'a str { if self.de() { de } else { en } }
    fn elapsed(&self) -> f32 { self.started.elapsed().as_secs_f32() }
    fn intro_active(&self) -> bool { !self.skip_intro && self.elapsed() < 2.0 }

    fn money(&self, v: Option<f64>) -> String {
        format_money(v, self.usd())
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
        let targets: Vec<CardEntry> = self
            .collection
            .cards
            .iter()
            .filter(|c| c.effective_price(self.usd()).is_none() || c.type_line.is_empty())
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
        let usd = self.usd();
        let price = |c: &CardEntry| c.effective_price(usd);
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
                let price = c.effective_price(self.usd()).map(|p| format!("{p:.2}")).unwrap_or_default();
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

fn decode_image(bytes: &[u8]) -> Result<egui::ColorImage, String> {
    let img = image::load_from_memory(bytes).map_err(|e| e.to_string())?.to_rgba8();
    let (w, h) = img.dimensions();
    Ok(egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw()))
}

fn load_embedded(ctx: &egui::Context, name: &str, bytes: &[u8]) -> Option<egui::TextureHandle> {
    decode_image(bytes).ok().map(|img| ctx.load_texture(name, img, egui::TextureOptions::LINEAR))
}

/// Deep-blue shimmer background, exactly the web/APK recipe
/// (magic_background.xml + corner glows): diagonal gradient
/// #1E3D6E -> #0D1E3A -> #060D1A, two strong diagonal sheen bands
/// (blue #6FA8DC, cyan #38BDF8) and four corner glows (gold
/// top-left, mana-blue top-right, cyan bottom-left, violet
/// bottom-right). NOT plain blue. Pre-rendered once into a
/// texture (regenerated only on resize): painting hundreds of
/// translucent slices every frame made scrolling crawl, and the
/// old alpha 7-13 bands were invisible in practice.
fn background_image(w: usize, h: usize) -> egui::ColorImage {
    let mut pixels = Vec::with_capacity(w * h);
    let diag = (w + h) as f32;
    // (cx, cy as fractions, radius fraction of diag, rgb, alpha)
    let glows = [
        (0.02, 0.02, 0.30, (240.0, 195.0, 92.0), 0.26),   // gold TL
        (0.98, 0.02, 0.32, (170.0, 224.0, 250.0), 0.30),  // blue TR
        (0.02, 0.98, 0.30, (56.0, 189.0, 248.0), 0.24),   // cyan BL
        (0.98, 0.98, 0.34, (142.0, 124.0, 240.0), 0.28),  // violet BR
    ];
    for y in 0..h {
        for x in 0..w {
            let fx = x as f32 / w.max(1) as f32;
            let fy = y as f32 / h.max(1) as f32;
            // Diagonal base gradient (315 degrees, like the APK).
            let t = ((fx + fy) / 2.0).clamp(0.0, 1.0);
            let (mut r, mut g, mut b) = if t < 0.5 {
                let k = t * 2.0;
                (30.0 + (13.0 - 30.0) * k,
                 61.0 + (30.0 - 61.0) * k,
                 110.0 + (58.0 - 110.0) * k)
            } else {
                let k = (t - 0.5) * 2.0;
                (13.0 + (6.0 - 13.0) * k,
                 30.0 + (13.0 - 30.0) * k,
                 58.0 + (26.0 - 58.0) * k)
            };
            // Two diagonal sheen bands, clearly visible.
            let d = (x + y) as f32 / diag;
            for (centre, width, rgb, alpha) in [
                (0.36, 0.17, (111.0, 168.0, 220.0), 0.50),
                (0.74, 0.14, (56.0, 189.0, 248.0), 0.32),
                (0.08, 0.10, (232.0, 190.0, 96.0), 0.16),
            ] {
                let k = ((d - centre) / width).powi(2);
                let a = alpha * (-k * 2.4).exp();
                r += (rgb.0 - r) * a;
                g += (rgb.1 - g) * a;
                b += (rgb.2 - b) * a;
            }
            // Corner glows.
            for (cx, cy, radius, rgb, alpha) in glows {
                let dx = (fx - cx) * w as f32;
                let dy = (fy - cy) * h as f32;
                let dist = (dx * dx + dy * dy).sqrt() / (radius * diag);
                let a = alpha * (-dist * dist * 2.2).exp();
                r += (rgb.0 - r) * a;
                g += (rgb.1 - g) * a;
                b += (rgb.2 - b) * a;
            }
            // Keep it deep blue overall: bands/glows add sheen,
            // they must not wash the background out to light blue.
            pixels.push(egui::Color32::from_rgb(
                (r * 0.84).clamp(0.0, 255.0) as u8,
                (g * 0.86).clamp(0.0, 255.0) as u8,
                (b * 0.90).clamp(0.0, 255.0) as u8,
            ));
        }
    }
    egui::ColorImage::new([w, h], pixels)
}

fn sparkles(painter: &egui::Painter, rect: egui::Rect, time: f32) {
    for i in 0..26 {
        let seed = i as f32 * 37.7;
        let x = rect.left() + rect.width() * ((seed.sin() * 0.5) + 0.5);
        let y = rect.center().y + (seed.cos() * rect.height() * 0.9)
            - time * 14.0 * ((i % 5) as f32 * 0.2 + 0.4);
        let alpha = ((time * 2.2 + seed).sin() * 0.5 + 0.5) * 220.0;
        let r = 2.0 + (i % 3) as f32;
        let c = egui::Color32::from_rgba_unmultiplied(255, 225, 150, alpha as u8);
        painter.line_segment([egui::pos2(x - r * 2.0, y), egui::pos2(x + r * 2.0, y)], egui::Stroke::new(1.4_f32, c));
        painter.line_segment([egui::pos2(x, y - r * 2.0), egui::pos2(x, y + r * 2.0)], egui::Stroke::new(1.4_f32, c));
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Flag { De, Gb, Us, Eu }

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
    }
    painter.rect_stroke(rect, 2.0, egui::Stroke::new(1.0_f32, egui::Color32::from_rgba_unmultiplied(255, 255, 255, 90)),
        egui::StrokeKind::Inside);
}

/// Translucent blue glass panel with a light edge and rounded
/// corners, like the web version's panels.
fn glass_frame() -> egui::Frame {
    egui::Frame::new()
        .fill(egui::Color32::from_rgba_unmultiplied(18, 48, 108, 150))
        .stroke(egui::Stroke::new(
            1.0_f32, egui::Color32::from_rgba_unmultiplied(170, 200, 255, 95)))
        .corner_radius(18)
        .inner_margin(egui::Margin::symmetric(16, 13))
}

/// Blue dialogs instead of grey standard windows: every in-app
/// window/popup uses the deep-blue/gold style of the web version.
fn blue_style(ctx: &egui::Context) {
    let mut style = (*ctx.style()).clone();
    let v = &mut style.visuals;
    *v = egui::Visuals::dark();
    v.panel_fill = egui::Color32::TRANSPARENT;
    v.window_fill = egui::Color32::from_rgb(10, 26, 58);
    v.window_stroke = egui::Stroke::new(1.0_f32, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 140));
    v.extreme_bg_color = egui::Color32::from_rgb(6, 16, 40);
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
            1.0_f32, egui::Color32::from_rgba_unmultiplied(170, 200, 255, 110));
        w.corner_radius = egui::CornerRadius::same(18);
    }
    let glass = egui::Color32::from_rgba_unmultiplied(26, 58, 118, 215);
    let glass_hover = egui::Color32::from_rgba_unmultiplied(42, 82, 152, 232);
    let glass_active = egui::Color32::from_rgba_unmultiplied(58, 104, 178, 245);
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
                // Centred content column, max ~1120 px, like the
                // web version only larger.
                let content_w = (panel_rect.width() - 32.0).min(1120.0).max(320.0);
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
        if sticky && !self.intro_active() {
            egui::Area::new(egui::Id::new("sticky-controls"))
                .fixed_pos(panel_rect.min)
                .order(egui::Order::Foreground)
                .show(ctx, |ui| {
                    let content_w = (panel_rect.width() - 32.0).min(1120.0).max(320.0);
                    let side = ((panel_rect.width() - content_w) / 2.0).max(0.0);
                    egui::Frame::new()
                        .fill(egui::Color32::from_rgba_unmultiplied(7, 20, 48, 215))
                        .inner_margin(egui::Margin::symmetric(0, 8))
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
        if self.scroll_offset > 400.0 && !self.intro_active() {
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
        // on phone/web), "+" opens manual add.
        if !self.intro_active() {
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
        } else if self.elapsed() < 5.0 {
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
                let logo_h = logo_w * 344.0 / 1176.0;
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

    fn header(&mut self, ui: &mut egui::Ui) {
        let y0 = ui.cursor().top();
        let width = ui.available_width();
        let gear_rect = egui::Rect::from_min_size(
            egui::pos2(ui.cursor().left() + width - 52.0, y0 + 10.0),
            egui::vec2(44.0, 44.0));
        ui.vertical_centered(|ui| {
            ui.add_space(18.0);
            if let Some(logo) = &self.logo {
                let w = (width * 0.55).min(430.0);
                ui.image((logo.id(), egui::vec2(w, w * 344.0 / 1176.0)));
            } else {
                ui.label(egui::RichText::new("MAGIC").size(40.0).strong().color(CREAM));
            }
            ui.label(egui::RichText::new("C O L L E C T I O N").size(16.0).strong().color(GOLD));
            // Total value: bold, counts up in ~2.5 s after the start
            // animation, with sparkles.
            let total = self.collection.total_value(self.usd()).max(0.0);
            let count_t = if self.skip_intro {
                (self.elapsed() / 2.5).clamp(0.0, 1.0)
            } else {
                ((self.elapsed() - 2.0) / 2.5).clamp(0.0, 1.0)
            };
            let eased = 1.0 - (1.0 - count_t).powi(3);
            // Ends exactly at the real value, never negative.
            let shown = if count_t >= 1.0 {
                total
            } else {
                (total * eased as f64).max(0.0)
            };
            let resp = ui.label(
                egui::RichText::new(self.money(Some(shown))).size(34.0).strong().color(GOLD),
            );
            if count_t > 0.0 && count_t < 1.0 {
                sparkles(ui.painter(), resp.rect.expand(26.0), self.elapsed());
            }
            let no_price = self.collection.cards.iter()
                .filter(|c| c.effective_price(self.usd()).is_none()).count();
            ui.label(
                egui::RichText::new(format!(
                    "{} {} · {} {}{}",
                    self.collection.total_cards(),
                    self.t("cards", "Karten"),
                    self.collection.cards.len(),
                    self.t("different", "verschiedene"),
                    if no_price > 0 {
                        format!(" · {} {}", no_price, self.t("without price", "ohne Preis"))
                    } else { String::new() },
                ))
                .color(MUTED),
            );
            if !self.status.is_empty() {
                ui.label(egui::RichText::new(&self.status).color(MUTED).small());
            }
            ui.add_space(10.0);
        });
        // Gear top-right; it lives inside the scroll area, so it
        // scrolls away with the header like in the web version.
        let resp = ui.interact(gear_rect, ui.id().with("settings-gear"), egui::Sense::click());
        let painter = ui.painter();
        painter.circle_filled(gear_rect.center(), 21.0,
            egui::Color32::from_rgba_unmultiplied(16, 42, 92, 210));
        painter.circle_stroke(gear_rect.center(), 21.0,
            egui::Stroke::new(1.2_f32, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 160)));
        paint_symbol(painter, self.symbols.emblem(CardType::Artifact),
            gear_rect.center(), 24.0, egui::Color32::WHITE);
        if resp.on_hover_text(self.t("Settings", "Einstellungen")).clicked() {
            self.show_settings = true;
        }
        self.header_h = ui.cursor().top() - y0;
    }

    /// Filter glass panel: search + sorting + export, colour
    /// symbols only (three states), type emblems with meaning
    /// underneath (three states). No scan/manual/CSV/text/sync
    /// buttons in this row any more.
    fn controls(&mut self, ui: &mut egui::Ui) {
        let y0 = ui.cursor().top();
        glass_frame().show(ui, |ui| {
            ui.set_width(ui.available_width());
            // Row 1: search, sorting, export (wraps when narrow,
            // so nothing sticks out of the panel).
            ui.horizontal_wrapped(|ui| {
                let search_hint = self.t("Search collection …", "Sammlung suchen …").to_string();
                let search_w = (ui.available_width() - 350.0).max(150.0);
                ui.add(egui::TextEdit::singleline(&mut self.search)
                    .hint_text(search_hint)
                    .desired_width(search_w));
                let sort_label = format!("{}: {}",
                    self.t("Sort", "Sortierung"), self.sort.short_label(self.de()));
                if ui.button(sort_label).clicked() {
                    self.show_sort = true;
                }
                if ui.button("Export").clicked() {
                    self.show_export_choice = true;
                }
            });
            // Rows 2+3 share one pitch (Jens, 23.12.2026): the
            // type emblems sit underneath exactly in the gaps
            // between the colours — straight down from the gap
            // between two colours is the centre of the type
            // emblem. Colour centres at (i+0.5)*pitch, type
            // centres at (j+1)*pitch.
            let panel_w = ui.available_width();
            let pitch = panel_w / 9.5;
            let (row_rect, _) = ui.allocate_exact_size(
                egui::vec2(panel_w, 42.0), egui::Sense::hover());
            {
                let mut color_idx = 0usize;
                for (code, name_en, name_de) in [
                    ("W", "White", "Weiß"), ("U", "Blue", "Blau"),
                    ("R", "Red", "Rot"), ("B", "Black", "Schwarz"),
                    ("G", "Green", "Grün"), ("C", "Colourless", "Farblos"),
                    ("M", "Multicolour", "Mehrfarbig"),
                ] {
                    let state = *self.color_filter.get(code).unwrap_or(&0);
                    let centre = egui::pos2(
                        row_rect.left() + (color_idx as f32 + 0.5) * pitch,
                        row_rect.center().y);
                    color_idx += 1;
                    let rect = egui::Rect::from_center_size(
                        centre, egui::vec2(42.0, 42.0));
                    let resp = ui.interact(rect,
                        ui.id().with(("colour", code)), egui::Sense::click());
                    let painter = ui.painter();
                    if state == 1 {
                        painter.circle_filled(rect.center(), 20.0,
                            egui::Color32::from_rgba_unmultiplied(232, 190, 96, 70));
                        painter.circle_stroke(rect.center(), 20.0, egui::Stroke::new(2.2_f32, GOLD));
                    } else if resp.hovered() {
                        painter.circle_stroke(rect.center(), 20.0,
                            egui::Stroke::new(1.2_f32, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 120)));
                    }
                    paint_symbol(painter, self.symbols.mana(code),
                        rect.center(), 31.0, egui::Color32::WHITE);
                    if state == 1 {
                        // Check badge: only this colour.
                        let c = rect.right_top() + egui::vec2(-7.0, 7.0);
                        painter.circle_filled(c, 8.0, GOLD);
                        painter.line_segment([c + egui::vec2(-4.0, 0.0), c + egui::vec2(-1.0, 3.5)],
                            egui::Stroke::new(2.0_f32, DEEP));
                        painter.line_segment([c + egui::vec2(-1.0, 3.5), c + egui::vec2(4.5, -3.5)],
                            egui::Stroke::new(2.0_f32, DEEP));
                    } else if state == 2 {
                        // Excluded: dimmed with a red cross.
                        painter.circle_filled(rect.center(), 16.0,
                            egui::Color32::from_rgba_unmultiplied(7, 20, 48, 150));
                        let red = egui::Color32::from_rgb(240, 100, 90);
                        painter.line_segment([rect.center() + egui::vec2(-10.0, -10.0),
                                              rect.center() + egui::vec2(10.0, 10.0)],
                            egui::Stroke::new(3.0_f32, red));
                        painter.line_segment([rect.center() + egui::vec2(10.0, -10.0),
                                              rect.center() + egui::vec2(-10.0, 10.0)],
                            egui::Stroke::new(3.0_f32, red));
                    }
                    // Hover shows the colour name only, no tap
                    // explanation text (Jens, 23.12.2026).
                    let hint = if self.de() { name_de } else { name_en };
                    if resp.on_hover_text(hint).clicked() {
                        let next = (state + 1) % 3;
                        if next == 0 { self.color_filter.remove(code); }
                        else { self.color_filter.insert(code, next); }
                    }
                }
                // "All" in the slot after the last colour.
                let all_rect = egui::Rect::from_center_size(
                    egui::pos2(row_rect.left() + 7.5 * pitch,
                               row_rect.center().y),
                    egui::vec2(56.0, 34.0));
                if ui.put(all_rect, egui::Button::new(
                    self.t("All", "Alle"))).clicked() {
                    self.color_filter.clear();
                }
            }
            // Row 3: type-emblem filter under the colours, emblem
            // with its meaning underneath, three states
            // like the web version: 1x only this type (gold ring +
            // check), 2x excluded (red diagonal, dimmed), 3x
            // neutral. Several combinable.
            let cell_w = pitch;
            let (type_row, _) = ui.allocate_exact_size(
                egui::vec2(panel_w, 66.0), egui::Sense::hover());
            {
                let mut type_idx = 0usize;
                for ty in TYPE_FILTERS {
                    let state = *self.type_filter.get(&ty).unwrap_or(&0);
                    // Centre exactly under the gap between two
                    // colours above: (j+1)*pitch.
                    let rect = egui::Rect::from_min_size(
                        egui::pos2(
                            type_row.left()
                                + (type_idx as f32 + 1.0) * pitch
                                - cell_w / 2.0,
                            type_row.top()),
                        egui::vec2(cell_w, 66.0));
                    type_idx += 1;
                    let resp = ui.interact(rect,
                        ui.id().with(("type", ty.label_en())),
                        egui::Sense::click());
                    let painter = ui.painter();
                    let center = egui::pos2(rect.center().x, rect.top() + 22.0);
                    if state == 1 {
                        painter.circle_filled(center, 20.0,
                            egui::Color32::from_rgba_unmultiplied(232, 190, 96, 80));
                        painter.circle_stroke(center, 20.0,
                            egui::Stroke::new(2.2_f32, GOLD));
                    } else {
                        painter.circle_filled(center, 20.0,
                            egui::Color32::from_rgba_unmultiplied(16, 42, 92, 190));
                        painter.circle_stroke(center, 20.0,
                            egui::Stroke::new(1.0_f32,
                                egui::Color32::from_rgba_unmultiplied(168, 182, 205, 110)));
                    }
                    paint_symbol(painter, self.symbols.emblem(ty),
                        center, 26.0, egui::Color32::WHITE);
                    if state == 1 {
                        // Check badge: only this type.
                        let c = center + egui::vec2(15.0, -15.0);
                        painter.circle_filled(c, 7.5, GOLD);
                        painter.line_segment(
                            [c + egui::vec2(-4.5, 0.0), c + egui::vec2(-1.0, 4.0)],
                            egui::Stroke::new(2.2_f32, DEEP));
                        painter.line_segment(
                            [c + egui::vec2(-1.0, 4.0), c + egui::vec2(5.0, -4.0)],
                            egui::Stroke::new(2.2_f32, DEEP));
                    } else if state == 2 {
                        // Excluded: dimmed, red diagonal strike.
                        painter.circle_filled(center, 20.0,
                            egui::Color32::from_rgba_unmultiplied(7, 20, 48, 165));
                        let red = egui::Color32::from_rgb(240, 100, 90);
                        painter.line_segment(
                            [center + egui::vec2(-13.5, 13.5),
                             center + egui::vec2(13.5, -13.5)],
                            egui::Stroke::new(3.0_f32, red));
                        painter.circle_stroke(center, 20.0,
                            egui::Stroke::new(1.5_f32, red));
                    }
                    let label = if self.de() { ty.label_de() } else { ty.label_en() };
                    let font = ((cell_w - 2.0)
                        / (label.chars().count() as f32 * 0.54))
                        .clamp(8.5, 12.0);
                    painter.text(egui::pos2(rect.center().x, rect.top() + 54.0),
                        egui::Align2::CENTER_CENTER, label,
                        egui::FontId::proportional(font),
                        match state {
                            1 => GOLD,
                            2 => egui::Color32::from_rgb(240, 130, 120),
                            _ => MUTED,
                        });
                    let hint = label;
                    if resp.on_hover_text(hint).clicked() {
                        let next = (state + 1) % 3;
                        if next == 0 { self.type_filter.remove(&ty); }
                        else { self.type_filter.insert(ty, next); }
                    }
                }
            }
            if !self.type_filter.is_empty()
                && ui.button(self.t("All types", "Alle Typen")).clicked()
            {
                self.type_filter.clear();
            }
        });
        ui.add_space(14.0);
        self.controls_h = ui.cursor().top() - y0;
    }

    fn grid(&mut self, ui: &mut egui::Ui) {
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
        let cols = ((ui.available_width() / 196.0) as usize).max(1);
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
                        ui.painter().circle_filled(rect.center(), 14.0,
                            egui::Color32::from_rgba_unmultiplied(16, 42, 92, 210));
                        ui.painter().circle_stroke(rect.center(), 14.0, egui::Stroke::new(1.2_f32, GOLD));
                        paint_symbol(ui.painter(), self.symbols.emblem(ty),
                            rect.center(), 19.0, egui::Color32::WHITE);
                        ui.label(egui::RichText::new(format!(
                            "{} · {}",
                            if self.de() { ty.label_de() } else { ty.label_en() }, n
                        )).size(18.0).strong().color(GOLD));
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
            if row_top + 296.0 < clip.top() - 320.0
                || row_top > clip.bottom() + 320.0
            {
                ui.add_space(296.0);
                idx += row_count;
                continue;
            }
            ui.horizontal(|ui| {
                for _ in 0..row_count {
                    let card = cards[idx].clone();
                    self.card_tile(ui, &ctx, &card);
                    idx += 1;
                }
            });
        }
    }

    fn card_tile(&mut self, ui: &mut egui::Ui, ctx: &egui::Context, card: &CardEntry) {
        ui.vertical(|ui| {
            ui.set_width(184.0);
            // Fixed tile height so culled rows reserve exactly the
            // same space as drawn rows.
            ui.set_min_height(296.0);
            let cover = self.cover(ctx, card, false);
            let (rect, resp) = ui.allocate_exact_size(egui::vec2(176.0, 246.0), egui::Sense::click());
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
            // Type emblem top-left on the cover.
            let ty = card.primary_type();
            if ty != CardType::Unknown {
                let center = rect.min + egui::vec2(20.0, 20.0);
                painter.circle_filled(center, 15.0,
                    egui::Color32::from_rgba_unmultiplied(10, 30, 70, 225));
                painter.circle_stroke(center, 15.0, egui::Stroke::new(1.4_f32, GOLD));
                paint_symbol(painter, self.symbols.emblem(ty),
                    center, 20.0, egui::Color32::WHITE);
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
                self.money(card.effective_price(self.usd())),
                if card.foil { " · Foil" } else { "" }
            )).color(MUTED).small());
        });
    }

    fn sort_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_sort;
        egui::Window::new(self.t("Sort", "Sortierung"))
            .anchor(egui::Align2::CENTER_CENTER, [0.0, 0.0])
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_min_width(360.0);
                let de = self.de();
                for s in Sort::all() {
                    let selected = self.sort == s;
                    let btn = egui::Button::new(
                        egui::RichText::new(s.label(de))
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
        egui::Window::new("Export")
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
        egui::Window::new(if csv {
            self.t("Export CSV", "Als CSV exportieren")
        } else {
            self.t("Export text list", "Textliste exportieren")
        })
            .open(&mut open)
            .collapsible(false)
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
        egui::Window::new(self.t("Settings", "Einstellungen"))
            .open(&mut open)
            .collapsible(false)
            .show(ctx, |ui| {
                ui.set_min_width(560.0);
                ui.set_min_height(340.0);
                // Tabs (Jens, 23.12.2026): Language, Currency and
                // Sync with Drive — Drive synchronisation lives
                // here in Settings, not as a panel on the main view.
                ui.horizontal(|ui| {
                    for (tab, label) in [
                        (0u8, "Language"),
                        (1u8, self.t("Currency", "Währung")),
                        (2u8, "Sync"),
                    ] {
                        let selected = self.settings_tab == tab;
                        let btn = egui::Button::new(
                            egui::RichText::new(label).size(16.0)
                                .strong()
                                .color(if selected { DEEP } else { CREAM }))
                            .fill(if selected { GOLD } else {
                                egui::Color32::from_rgba_unmultiplied(26, 58, 118, 215)
                            });
                        if ui.add_sized([150.0, 40.0], btn).clicked() {
                            self.settings_tab = tab;
                        }
                    }
                });
                ui.separator();
                if self.settings_tab == 0 {
                ui.label(egui::RichText::new(self.t("Language", "Sprache")).strong().color(GOLD));
                ui.horizontal(|ui| {
                    if self.flag_choice(ui, Flag::Gb, "English", !self.de()) {
                        self.cfg.language = "en".into(); sync::save_config(&self.cfg);
                    }
                    if self.flag_choice(ui, Flag::De, "Deutsch", self.de()) {
                        self.cfg.language = "de".into(); sync::save_config(&self.cfg);
                    }
                });
                } else if self.settings_tab == 1 {
                ui.label(egui::RichText::new(self.t("Currency", "Währung")).strong().color(GOLD));
                ui.horizontal(|ui| {
                    if self.flag_choice(ui, Flag::Eu, "€ Euro", !self.usd()) {
                        self.cfg.currency_usd = false; sync::save_config(&self.cfg);
                        self.complete_prices_async();
                    }
                    if self.flag_choice(ui, Flag::Us, "$ US Dollar", self.usd()) {
                        self.cfg.currency_usd = true; sync::save_config(&self.cfg);
                        self.complete_prices_async();
                    }
                });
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
                ui.separator();
                ui.label(egui::RichText::new(self.t(
                    "Camera scanning stays on phone/web; here you add cards manually with the gold + button.",
                    "Kamera-Scannen bleibt auf Handy/Web; hier fügst du Karten manuell mit dem goldenen +-Knopf hinzu.",
                )).color(MUTED).small());
                ui.label(egui::RichText::new("MTG Collection 1.33").color(MUTED).small());
            });
        self.show_settings = open;
    }

    fn add_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_add;
        egui::Window::new(self.t("+ Add manually", "+ Manuell hinzufügen"))
            .open(&mut open)
            .default_size([780.0, 580.0])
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
                                        self.money(card.effective_price(self.usd()))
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
        egui::Window::new(card.display_name())
            .open(&mut open)
            .default_size([740.0, 660.0])
            .show(ctx, |ui| {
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
                            ui.label(format!("Mana: {}", card.mana_cost));
                        }
                        ui.label(egui::RichText::new(self.money(card.effective_price(self.usd())))
                            .size(20.0).strong().color(GOLD));
                        ui.label(format!("{}: {} · Foil: {} · {}",
                            self.t("Quantity", "Anzahl"), card.count,
                            if card.foil { "yes" } else { "no" }, card.lang.to_uppercase()));
                        if !card.oracle_text.is_empty() {
                            ui.separator();
                            ui.label(&card.oracle_text);
                        }
                        ui.separator();
                        ui.horizontal(|ui| {
                            if ui.button("−").clicked() { action = Some("minus"); }
                            if ui.button("+").clicked() { action = Some("plus"); }
                            if ui.button("Zoom").clicked() { action = Some("zoom"); }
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
        egui::Window::new(format!("Zoom: {}", card.display_name()))
            .open(&mut open)
            .default_size([760.0, 900.0])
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

fn main() -> eframe::Result<()> {
    let _ = rustls::crypto::ring::default_provider().install_default();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size([1180.0, 860.0])
            .with_min_inner_size([780.0, 580.0])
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
    fn type_filter_labels_are_the_meaning_under_the_emblem() {
        assert_eq!(CardType::Creature.label_de(), "Kreatur");
        assert_eq!(CardType::Instant.label_de(), "Spontanzauber");
        assert_eq!(TYPE_FILTERS.len(), 9);
    }
}
