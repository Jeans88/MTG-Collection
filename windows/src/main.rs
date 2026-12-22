//! MTG Collection – Windows client in Rust (egui), version 1.31.
//! One-to-one with the web version: deep-blue shimmer background,
//! MAGIC wordmark + COLLECTION, bold total counting up in ~2.5 s
//! with sparkles, gear top-right that scrolls away, three-state
//! colour filter (symbols only), type-emblem filter under the
//! colours (larger emblem, meaning written underneath it), search /
//! sorting (incl. card-type groups) / CSV+text export, card grid
//! with cover, quantity, foil shimmer, price and type emblem
//! top-left, detail view with zoom in highest Scryfall resolution,
//! manual add next to the scan button, settings with real straight
//! flag rectangles, scroll-to-top arrow, blue dialogs, and the 2 s
//! start animation (MAGIC wordmark, shimmer only over the lettering,
//! no circle). Same shared file `magic-sammlung.json` in Google
//! Drive as web/Android; merge instead of overwrite; an empty
//! collection never deletes the backup; no credentials in code.
//! Camera scanning is honestly not in the Windows client (the scan
//! button says so); scanning stays on the phone/web app.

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
const PANEL_BLUE: egui::Color32 = egui::Color32::from_rgb(13, 34, 74);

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
    fn label(self, de: bool) -> &'static str {
        match (self, de) {
            (Sort::Type, false) => "Card type (creature, instant, sorcery …)",
            (Sort::Type, true) => "Kartentyp (Kreatur, Spontanzauber, Hexerei …)",
            (Sort::Name, _) => "Name A–Z",
            (Sort::PriceDesc, false) => "Price high → low",
            (Sort::PriceDesc, true) => "Preis hoch → niedrig",
            (Sort::PriceAsc, false) => "Price low → high",
            (Sort::PriceAsc, true) => "Preis niedrig → hoch",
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

/// Type-emblem filter row (same order as the web version).
const TYPE_FILTERS: [CardType; 8] = [
    CardType::Creature, CardType::Instant, CardType::Sorcery,
    CardType::Artifact, CardType::Enchantment, CardType::Planeswalker,
    CardType::Land, CardType::Battle,
];

/// Empty selection = all types; otherwise only the selected types
/// (several combinable, tapping again removes the type).
fn type_matches(selected: &HashSet<CardType>, card: &CardEntry) -> bool {
    selected.is_empty() || selected.contains(&card.primary_type())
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

struct App {
    cfg: sync::Config,
    collection: CollectionFile,
    search: String,
    // three-state colour filter: 0 neutral, 1 only this colour, 2 excluded
    color_filter: HashMap<&'static str, u8>,
    // type-emblem filter: selected types only, combinable
    type_filter: HashSet<CardType>,
    sort: Sort,
    textures: HashMap<String, egui::TextureHandle>,
    requested: HashSet<String>,
    failed: HashSet<String>,
    logo: Option<egui::TextureHandle>,
    card_back: Option<egui::TextureHandle>,
    tx: Sender<Msg>,
    rx: Receiver<Msg>,
    status: String,
    show_settings: bool,
    show_add: bool,
    show_sort: bool,
    show_scan: bool,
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
        let cfg = sync::load_config();
        let mut collection = sync::load_local_collection();
        // Shared sync file (Google Drive folder) merges on start.
        if !cfg.sync_file.is_empty() {
            if let Ok(Some(remote)) = sync::read_sync_file(&PathBuf::from(&cfg.sync_file)) {
                collection = merge(&collection, &remote);
            }
        }
        let (tx, rx) = channel();
        let app = App {
            sort: Sort::from_key(&cfg.sort),
            cfg,
            collection,
            search: String::new(),
            color_filter: HashMap::new(),
            type_filter: HashSet::new(),
            textures: HashMap::new(),
            requested: HashSet::new(),
            failed: HashSet::new(),
            logo: load_embedded(&cc.egui_ctx, "logo", include_bytes!("../assets/magic_logo.png")),
            card_back: load_embedded(&cc.egui_ctx, "card-back", include_bytes!("../assets/card_back.png")),
            tx,
            rx,
            status: String::new(),
            show_settings: false,
            show_add: false,
            show_sort: false,
            show_scan: false,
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

    fn de(&self) -> bool { self.cfg.language != "en" }
    fn usd(&self) -> bool { self.cfg.currency_usd }
    fn t<'a>(&self, en: &'a str, de: &'a str) -> &'a str { if self.de() { de } else { en } }
    fn elapsed(&self) -> f32 { self.started.elapsed().as_secs_f32() }
    fn intro_active(&self) -> bool { !self.skip_intro && self.elapsed() < 2.0 }

    fn money(&self, v: Option<f64>) -> String {
        match v {
            Some(p) if self.usd() => format!("${p:.2}"),
            Some(p) => format!("{p:.2} €").replace('.', ","),
            None if self.usd() => "– $".into(),
            None => "– €".into(),
        }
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

    fn visible_cards(&self) -> Vec<CardEntry> {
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

fn decode_image(bytes: &[u8]) -> Result<egui::ColorImage, String> {
    let img = image::load_from_memory(bytes).map_err(|e| e.to_string())?.to_rgba8();
    let (w, h) = img.dimensions();
    Ok(egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw()))
}

fn load_embedded(ctx: &egui::Context, name: &str, bytes: &[u8]) -> Option<egui::TextureHandle> {
    decode_image(bytes).ok().map(|img| ctx.load_texture(name, img, egui::TextureOptions::LINEAR))
}

/// Deep blue with shimmer, like the web version (no plain blue):
/// vertical gradient plus soft coloured glows.
fn background(painter: &egui::Painter, rect: egui::Rect) {
    for i in 0..48 {
        let t = i as f32 / 48.0;
        let y0 = rect.top() + rect.height() * t;
        let y1 = rect.top() + rect.height() * (t + 1.0 / 48.0);
        let c = egui::Color32::from_rgb(
            (7.0 + 14.0 * t) as u8,
            (18.0 + 26.0 * (1.0 - t)) as u8,
            (48.0 + 52.0 * (1.0 - t * 0.6)) as u8,
        );
        painter.rect_filled(
            egui::Rect::from_min_max(egui::pos2(rect.left(), y0), egui::pos2(rect.right(), y1)),
            0.0, c,
        );
    }
    for (fx, fy, r, color) in [
        (0.15, 0.05, 340.0, egui::Color32::from_rgba_unmultiplied(46, 110, 220, 42)),
        (0.9, 0.2, 300.0, egui::Color32::from_rgba_unmultiplied(70, 60, 200, 38)),
        (0.5, 1.0, 380.0, egui::Color32::from_rgba_unmultiplied(20, 160, 190, 30)),
        (0.85, 0.02, 180.0, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 26)),
    ] {
        painter.circle_filled(
            egui::pos2(rect.left() + rect.width() * fx, rect.top() + rect.height() * fy),
            r, color,
        );
    }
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

/// Drawn type emblem (paw, bolt, moon, gear, sparkle, planeswalker
/// fork, mountain, shield) so it renders identically on Windows
/// without depending on emoji fonts. `bg` is the badge background
/// (used to cut out the moon crescent / gear hole).
fn draw_emblem(painter: &egui::Painter, center: egui::Pos2, r: f32, ty: CardType, color: egui::Color32, bg: egui::Color32) {
    let p = |dx: f32, dy: f32| center + egui::vec2(dx * r, dy * r);
    match ty {
        CardType::Creature => {
            // Paw: main pad + four toes.
            painter.circle_filled(p(0.0, 0.38), r * 0.46, color);
            for (dx, dy, tr) in [(-0.72, -0.28, 0.26), (-0.26, -0.62, 0.28), (0.26, -0.62, 0.28), (0.72, -0.28, 0.26)] {
                painter.circle_filled(p(dx, dy), r * tr, color);
            }
        }
        CardType::Instant => {
            let pts = vec![p(0.25, -1.0), p(-0.55, 0.15), p(-0.05, 0.15), p(-0.25, 1.0), p(0.55, -0.15), p(0.05, -0.15)];
            painter.add(egui::Shape::convex_polygon(pts, color, egui::Stroke::NONE));
        }
        CardType::Sorcery => {
            painter.circle_filled(center, r * 0.85, color);
            painter.circle_filled(p(0.42, -0.28), r * 0.72, bg);
        }
        CardType::Artifact => {
            for i in 0..8 {
                let a = i as f32 * std::f32::consts::TAU / 8.0;
                let dir = egui::vec2(a.cos(), a.sin());
                painter.line_segment(
                    [center + dir * r * 0.45, center + dir * r * 0.95],
                    egui::Stroke::new(r * 0.34, color),
                );
            }
            painter.circle_filled(center, r * 0.62, color);
            painter.circle_filled(center, r * 0.30, bg);
        }
        CardType::Enchantment => {
            let pts = vec![p(0.0, -1.0), p(0.22, -0.22), p(1.0, 0.0), p(0.22, 0.22),
                           p(0.0, 1.0), p(-0.22, 0.22), p(-1.0, 0.0), p(-0.22, -0.22)];
            painter.add(egui::Shape::convex_polygon(pts, color, egui::Stroke::NONE));
        }
        CardType::Planeswalker => {
            let w = r * 0.30;
            painter.line_segment([p(0.0, -0.15), p(0.0, 1.0)], egui::Stroke::new(w, color));
            painter.line_segment([p(0.0, -0.15), p(-0.75, -1.0)], egui::Stroke::new(w, color));
            painter.line_segment([p(0.0, -0.15), p(0.75, -1.0)], egui::Stroke::new(w, color));
        }
        CardType::Land => {
            let pts = vec![p(-1.0, 0.85), p(-0.15, -0.75), p(0.35, 0.05), p(0.62, -0.35), p(1.0, 0.85)];
            painter.add(egui::Shape::convex_polygon(pts, color, egui::Stroke::NONE));
        }
        CardType::Battle => {
            let pts = vec![p(-0.75, -0.85), p(0.75, -0.85), p(0.75, 0.1), p(0.0, 1.0), p(-0.75, 0.1)];
            painter.add(egui::Shape::convex_polygon(pts, color, egui::Stroke::NONE));
            painter.line_segment([p(0.0, -0.6), p(0.0, 0.55)], egui::Stroke::new(r * 0.22, bg));
        }
        CardType::Other => {
            let pts = vec![p(0.0, -0.9), p(0.7, 0.0), p(0.0, 0.9), p(-0.7, 0.0)];
            painter.add(egui::Shape::convex_polygon(pts, color, egui::Stroke::NONE));
        }
        CardType::Unknown => {}
    }
}

/// Mana colour symbol, symbols only (no words), like the web
/// version: coloured disc with the colour's glyph drawn inside.
fn draw_mana(painter: &egui::Painter, center: egui::Pos2, r: f32, code: &str) {
    let (bg, fg) = match code {
        "W" => (egui::Color32::from_rgb(248, 246, 216), egui::Color32::from_rgb(150, 120, 40)),
        "U" => (egui::Color32::from_rgb(64, 128, 220), egui::Color32::from_rgb(225, 240, 255)),
        "R" => (egui::Color32::from_rgb(216, 72, 52), egui::Color32::from_rgb(255, 214, 120)),
        "B" => (egui::Color32::from_rgb(52, 46, 64), egui::Color32::from_rgb(205, 198, 215)),
        "G" => (egui::Color32::from_rgb(52, 150, 82), egui::Color32::from_rgb(215, 245, 220)),
        "C" => (egui::Color32::from_rgb(190, 192, 200), egui::Color32::from_rgb(70, 74, 88)),
        _ => (GOLD, egui::Color32::from_rgb(60, 44, 8)), // M = multicolour
    };
    painter.circle_filled(center, r, bg);
    painter.circle_stroke(center, r, egui::Stroke::new(1.2_f32, egui::Color32::from_rgba_unmultiplied(0, 0, 0, 90)));
    let p = |dx: f32, dy: f32| center + egui::vec2(dx * r, dy * r);
    match code {
        "W" => {
            painter.circle_filled(center, r * 0.34, fg);
            for i in 0..8 {
                let a = i as f32 * std::f32::consts::TAU / 8.0;
                let dir = egui::vec2(a.cos(), a.sin());
                painter.line_segment([center + dir * r * 0.45, center + dir * r * 0.78],
                    egui::Stroke::new(r * 0.14, fg));
            }
        }
        "U" => {
            let pts = vec![p(0.0, -0.8), p(0.5, 0.15), p(0.38, 0.62), p(0.0, 0.8), p(-0.38, 0.62), p(-0.5, 0.15)];
            painter.add(egui::Shape::convex_polygon(pts, fg, egui::Stroke::NONE));
        }
        "R" => {
            let pts = vec![p(0.05, -0.85), p(0.55, -0.1), p(0.3, 0.05), p(0.55, 0.45),
                           p(0.2, 0.8), p(-0.35, 0.8), p(-0.55, 0.3), p(-0.25, -0.15), p(-0.4, 0.1)];
            painter.add(egui::Shape::convex_polygon(pts, fg, egui::Stroke::NONE));
        }
        "B" => {
            painter.circle_filled(p(0.0, -0.12), r * 0.52, fg);
            painter.rect_filled(egui::Rect::from_min_max(p(-0.3, 0.25), p(0.3, 0.68)), 2.0, fg);
            painter.circle_filled(p(-0.2, -0.15), r * 0.15, bg);
            painter.circle_filled(p(0.2, -0.15), r * 0.15, bg);
        }
        "G" => {
            let pts = vec![p(0.0, -0.85), p(0.55, 0.1), p(0.25, 0.1), p(0.6, 0.55), p(-0.6, 0.55), p(-0.25, 0.1), p(-0.55, 0.1)];
            painter.add(egui::Shape::convex_polygon(pts, fg, egui::Stroke::NONE));
            painter.rect_filled(egui::Rect::from_min_max(p(-0.1, 0.55), p(0.1, 0.85)), 1.0, fg);
        }
        "C" => {
            let pts = vec![p(0.0, -0.75), p(0.55, 0.0), p(0.0, 0.75), p(-0.55, 0.0)];
            painter.add(egui::Shape::convex_polygon(pts, egui::Color32::TRANSPARENT,
                egui::Stroke::new(r * 0.16, fg)));
        }
        _ => {
            // Multicolour: five colour dots in a ring.
            for (i, c) in [
                egui::Color32::from_rgb(248, 246, 216), egui::Color32::from_rgb(64, 128, 220),
                egui::Color32::from_rgb(52, 46, 64), egui::Color32::from_rgb(216, 72, 52),
                egui::Color32::from_rgb(52, 150, 82),
            ].iter().enumerate() {
                let a = -std::f32::consts::FRAC_PI_2 + i as f32 * std::f32::consts::TAU / 5.0;
                painter.circle_filled(center + egui::vec2(a.cos(), a.sin()) * r * 0.5, r * 0.24, *c);
            }
        }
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
    for w in [&mut v.widgets.inactive, &mut v.widgets.hovered,
              &mut v.widgets.active, &mut v.widgets.open] {
        w.fg_stroke = egui::Stroke::new(1.0_f32, CREAM);
        w.corner_radius = egui::CornerRadius::same(10);
    }
    v.widgets.inactive.bg_fill = egui::Color32::from_rgba_unmultiplied(24, 52, 104, 220);
    v.widgets.hovered.bg_fill = egui::Color32::from_rgba_unmultiplied(38, 74, 140, 235);
    v.widgets.active.bg_fill = egui::Color32::from_rgba_unmultiplied(52, 96, 168, 245);
    v.widgets.open.bg_fill = egui::Color32::from_rgba_unmultiplied(24, 52, 104, 235);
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

        blue_style(ctx);
        let mut panel_rect = egui::Rect::NOTHING;
        egui::CentralPanel::default()
            .frame(egui::Frame::new().inner_margin(egui::Margin::same(0)))
            .show(ctx, |ui| {
                panel_rect = ui.max_rect();
                background(ui.painter(), panel_rect);
                // One scroll area for everything: header (with the
                // gear top-right) scrolls away like the web version,
                // the filter bar then stays pinned on top.
                let sticky = self.header_h > 0.0 && self.scroll_offset > self.header_h + 4.0;
                let mut area = egui::ScrollArea::vertical()
                    .id_salt("main-scroll")
                    .auto_shrink([false, false]);
                if self.scroll_to_top {
                    area = area.vertical_scroll_offset(0.0);
                }
                let output = area.show(ui, |ui| {
                    ui.set_min_width(panel_rect.width() - 24.0);
                    ui.horizontal(|ui| {
                        ui.add_space(12.0);
                        ui.vertical(|ui| {
                            ui.set_width(panel_rect.width() - 24.0);
                            self.header(ui);
                            if sticky {
                                ui.add_space(self.controls_h);
                            } else {
                                self.controls(ui);
                            }
                            self.grid(ui);
                            ui.add_space(24.0);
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
                    egui::Frame::new()
                        .fill(egui::Color32::from_rgba_unmultiplied(7, 20, 48, 222))
                        .inner_margin(egui::Margin::symmetric(12, 8))
                        .show(ui, |ui| {
                            ui.set_width(panel_rect.width() - 24.0);
                            self.controls(ui);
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

        if self.show_settings { self.settings_window(ctx); }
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
                background(ui.painter(), rect);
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
            let total = self.collection.total_value(self.usd());
            let count_t = ((self.elapsed() - 2.0) / 2.5).clamp(0.0, 1.0);
            let eased = 1.0 - (1.0 - count_t).powi(3);
            let shown = if self.skip_intro && self.elapsed() < 2.0 {
                total * ((self.elapsed() / 2.5).clamp(0.0, 1.0)) as f64
            } else {
                total * eased as f64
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
        draw_emblem(painter, gear_rect.center(), 12.0, CardType::Artifact, GOLD, PANEL_BLUE);
        if resp.on_hover_text(self.t("Settings", "Einstellungen")).clicked() {
            self.show_settings = true;
        }
        self.header_h = ui.cursor().top() - y0;
    }

    fn controls(&mut self, ui: &mut egui::Ui) {
        let y0 = ui.cursor().top();
        // Row 1: search, sorting, scan + manual add, export, sync.
        ui.horizontal_wrapped(|ui| {
            let search_hint = self.t("Search collection …", "Sammlung suchen …").to_string();
            ui.add(egui::TextEdit::singleline(&mut self.search)
                .hint_text(search_hint)
                .desired_width(230.0));
            let sort_label = format!("{}: {}",
                self.t("Sort", "Sortierung"), self.sort.label(self.de()));
            if ui.button(sort_label).clicked() {
                self.show_sort = true;
            }
            if ui.button(self.t("Scan", "Scannen")).clicked() {
                self.show_scan = true;
            }
            if ui.button(self.t("+ Add manually", "+ Manuell hinzufügen")).clicked() {
                self.show_add = true;
            }
            if ui.button("CSV").on_hover_text(self.t("Export CSV", "Als CSV exportieren")).clicked() {
                self.open_export(true);
            }
            if ui.button(self.t("Text list", "Textliste")).clicked() {
                self.open_export(false);
            }
            if ui.button("Sync").clicked() {
                self.sync_now(true);
            }
        });
        // Row 2: colour filter, symbols only, three states
        // (only this colour / excluded / neutral).
        ui.horizontal_wrapped(|ui| {
            for (code, name_en, name_de) in [
                ("W", "White", "Weiß"), ("U", "Blue", "Blau"),
                ("R", "Red", "Rot"), ("B", "Black", "Schwarz"),
                ("G", "Green", "Grün"), ("C", "Colourless", "Farblos"),
                ("M", "Multicolour", "Mehrfarbig"),
            ] {
                let state = *self.color_filter.get(code).unwrap_or(&0);
                let (rect, resp) = ui.allocate_exact_size(egui::vec2(42.0, 42.0), egui::Sense::click());
                let painter = ui.painter();
                if state == 1 {
                    painter.circle_filled(rect.center(), 20.0,
                        egui::Color32::from_rgba_unmultiplied(232, 190, 96, 70));
                    painter.circle_stroke(rect.center(), 20.0, egui::Stroke::new(2.2_f32, GOLD));
                } else if resp.hovered() {
                    painter.circle_stroke(rect.center(), 20.0,
                        egui::Stroke::new(1.2_f32, egui::Color32::from_rgba_unmultiplied(232, 190, 96, 120)));
                }
                draw_mana(painter, rect.center(), 15.0, code);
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
                let hint = format!("{} · {}",
                    if self.de() { name_de } else { name_en },
                    match state {
                        1 => self.t("only this colour", "nur diese Farbe"),
                        2 => self.t("excluded", "ausgeschlossen"),
                        _ => self.t("tap: only this colour", "antippen: nur diese Farbe"),
                    });
                if resp.on_hover_text(hint).clicked() {
                    let next = (state + 1) % 3;
                    if next == 0 { self.color_filter.remove(code); }
                    else { self.color_filter.insert(code, next); }
                }
            }
            if ui.button(self.t("All", "Alle")).clicked() {
                self.color_filter.clear();
            }
        });
        // Row 3: type-emblem filter under the colours. The emblem
        // is larger and its meaning is written underneath it
        // (paw = "Kreatur" etc.). Tap = only this type, tap again
        // removes it, several types combinable.
        ui.horizontal_wrapped(|ui| {
            for ty in TYPE_FILTERS {
                let selected = self.type_filter.contains(&ty);
                let (rect, resp) = ui.allocate_exact_size(egui::vec2(84.0, 68.0), egui::Sense::click());
                let painter = ui.painter();
                let center = egui::pos2(rect.center().x, rect.top() + 24.0);
                if selected {
                    painter.circle_filled(center, 23.0,
                        egui::Color32::from_rgba_unmultiplied(232, 190, 96, 80));
                    painter.circle_stroke(center, 23.0, egui::Stroke::new(2.2_f32, GOLD));
                } else {
                    painter.circle_filled(center, 23.0,
                        egui::Color32::from_rgba_unmultiplied(16, 42, 92, 190));
                    painter.circle_stroke(center, 23.0,
                        egui::Stroke::new(1.0_f32, egui::Color32::from_rgba_unmultiplied(168, 182, 205, 110)));
                }
                draw_emblem(painter, center, 15.0, ty,
                    if selected { GOLD } else { CREAM }, PANEL_BLUE);
                let label = if self.de() { ty.label_de() } else { ty.label_en() };
                painter.text(egui::pos2(rect.center().x, rect.top() + 56.0),
                    egui::Align2::CENTER_CENTER, label,
                    egui::FontId::proportional(12.0),
                    if selected { GOLD } else { MUTED });
                if resp.clicked() {
                    if selected { self.type_filter.remove(&ty); }
                    else { self.type_filter.insert(ty); }
                }
            }
            if !self.type_filter.is_empty()
                && ui.button(self.t("All types", "Alle Typen")).clicked()
            {
                self.type_filter.clear();
            }
        });
        ui.separator();
        self.controls_h = ui.cursor().top() - y0;
    }

    fn grid(&mut self, ui: &mut egui::Ui) {
        let cards = self.visible_cards();
        if cards.is_empty() {
            ui.vertical_centered(|ui| {
                ui.add_space(50.0);
                if self.collection.cards.is_empty() {
                    ui.label(egui::RichText::new(self.t(
                        "No cards yet. Add cards with “+ Add manually” or connect Google Drive in Settings.",
                        "Noch keine Karten. Mit „+ Manuell hinzufügen“ hinzufügen oder in den Einstellungen Google Drive verbinden.",
                    )).color(CREAM).size(16.0));
                } else {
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
                        draw_emblem(ui.painter(), rect.center(), 9.0, ty, GOLD, PANEL_BLUE);
                        ui.label(egui::RichText::new(format!(
                            "{} · {}",
                            if self.de() { ty.label_de() } else { ty.label_en() }, n
                        )).size(18.0).strong().color(GOLD));
                    });
                }
            }
            ui.horizontal(|ui| {
                for _ in 0..cols {
                    if idx >= cards.len() { break; }
                    if self.sort == Sort::Type && last_type != Some(cards[idx].primary_type()) {
                        break;
                    }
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
                draw_emblem(painter, center, 9.5, ty, GOLD, PANEL_BLUE);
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
            .open(&mut open)
            .collapsible(false)
            .resizable(false)
            .show(ctx, |ui| {
                ui.set_max_width(420.0);
                ui.label(self.t(
                    "Camera scanning is not part of the Windows version. Scanning stays on your phone / in the web app; the collection then syncs here via Google Drive. Here you add cards with “+ Add manually”.",
                    "Kamera-Scannen ist in der Windows-Version nicht enthalten. Scannen bleibt auf deinem Handy / in der Web-App; die Sammlung synchronisiert sich dann über Google Drive hierher. Hier fügst du Karten mit „+ Manuell hinzufügen“ hinzu.",
                ));
                if ui.button(self.t("+ Add manually", "+ Manuell hinzufügen")).clicked() {
                    self.show_scan = false;
                    self.show_add = true;
                }
            });
        self.show_scan = open && self.show_scan;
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
                ui.label(egui::RichText::new(self.t("Language", "Sprache")).strong().color(GOLD));
                ui.horizontal(|ui| {
                    if self.flag_choice(ui, Flag::Gb, "English", !self.de()) {
                        self.cfg.language = "en".into(); sync::save_config(&self.cfg);
                    }
                    if self.flag_choice(ui, Flag::De, "Deutsch", self.de()) {
                        self.cfg.language = "de".into(); sync::save_config(&self.cfg);
                    }
                });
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
                ui.separator();
                ui.label(egui::RichText::new("Google Drive Sync").strong().color(GOLD));
                ui.label(self.t(
                    "Same shared file magic-sammlung.json as web/Android. Either pick that file inside your Google Drive folder, or connect Drive directly with your own Google OAuth client.",
                    "Dieselbe gemeinsame Datei magic-sammlung.json wie Web/Android. Entweder diese Datei in deinem Google-Drive-Ordner wählen oder Drive direkt mit deinem eigenen Google-OAuth-Client verbinden.",
                ));
                ui.horizontal(|ui| {
                    ui.label(self.t("Sync file:", "Sync-Datei:"));
                    ui.add(egui::TextEdit::singleline(&mut self.cfg.sync_file).desired_width(340.0));
                    if ui.button(self.t("Choose …", "Wählen …")).clicked() {
                        if let Some(p) = rfd::FileDialog::new()
                            .set_file_name(sync::SYNC_FILE_NAME)
                            .add_filter("JSON", &["json"])
                            .pick_file()
                        {
                            self.cfg.sync_file = p.display().to_string();
                            sync::save_config(&self.cfg);
                            self.sync_now(true);
                        }
                    }
                });
                ui.horizontal(|ui| {
                    ui.label("Google Client ID:");
                    ui.add(egui::TextEdit::singleline(&mut self.cfg.google_client_id).desired_width(300.0));
                });
                ui.horizontal(|ui| {
                    ui.label("Google Client Secret:");
                    ui.add(egui::TextEdit::singleline(&mut self.cfg.google_client_secret)
                        .password(true).desired_width(300.0));
                });
                ui.horizontal(|ui| {
                    let connected = !self.cfg.google_refresh_token.is_empty();
                    if ui.button(if connected {
                        self.t("Reconnect Google Drive", "Google Drive neu verbinden")
                    } else {
                        self.t("Connect Google Drive", "Google Drive verbinden")
                    }).clicked() {
                        sync::save_config(&self.cfg);
                        let (id, secret) = (self.cfg.google_client_id.clone(), self.cfg.google_client_secret.clone());
                        let tx = self.tx.clone();
                        std::thread::spawn(move || {
                            let _ = tx.send(Msg::DriveConnected(sync::oauth_connect(&id, &secret)));
                        });
                        self.status = self.t("Browser sign-in opened …", "Browser-Anmeldung geöffnet …").into();
                    }
                    if ui.button(self.t("Load from Drive", "Aus Drive laden")).clicked() {
                        let cfg = self.cfg.clone();
                        let tx = self.tx.clone();
                        std::thread::spawn(move || {
                            let _ = tx.send(Msg::RemoteCollection(sync::drive_download(&cfg)));
                        });
                    }
                    if ui.button(self.t("Save to Drive", "In Drive sichern")).clicked() {
                        self.dirty_sync = true;
                        self.sync_now(false);
                    }
                });
                ui.label(egui::RichText::new(self.t(
                    "Camera scanning stays on phone/web; here you add cards manually with “+ Add manually”.",
                    "Kamera-Scannen bleibt auf Handy/Web; hier fügst du Karten manuell mit „+ Manuell hinzufügen“ hinzu.",
                )).color(MUTED).small());
                ui.label(egui::RichText::new("MTG Collection 1.31").color(MUTED).small());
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
                        draw_emblem(ui.painter(), center, 11.5, ty, GOLD, PANEL_BLUE);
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
    fn type_filter_only_selected_and_combinable() {
        let creature = card("Kreatur — Mensch");
        let instant = card("Spontanzauber");
        let land = card("Standardland — Ebene");
        let none: HashSet<CardType> = HashSet::new();
        assert!(type_matches(&none, &creature));
        let only_creature: HashSet<CardType> = [CardType::Creature].into_iter().collect();
        assert!(type_matches(&only_creature, &creature));
        assert!(!type_matches(&only_creature, &instant));
        let both: HashSet<CardType> =
            [CardType::Creature, CardType::Instant].into_iter().collect();
        assert!(type_matches(&both, &creature));
        assert!(type_matches(&both, &instant));
        assert!(!type_matches(&both, &land));
    }

    #[test]
    fn type_filter_labels_are_the_meaning_under_the_emblem() {
        assert_eq!(CardType::Creature.label_de(), "Kreatur");
        assert_eq!(CardType::Instant.label_de(), "Spontanzauber");
        assert_eq!(TYPE_FILTERS.len(), 8);
    }
}
