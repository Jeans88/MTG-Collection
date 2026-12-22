//! MTG Collection – Windows client in Rust (egui).
//! Same collection, same blue shimmer/gold design, same shared file
//! `magic-sammlung.json` in Google Drive as the web app and Android.
//! Camera scanning is not part of this Windows client (honest limit:
//! scanning stays on the phone/web app; manual add by name is here).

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
    // three-state colour filter: 0 neutral, 1 only, 2 excluded
    color_filter: HashMap<&'static str, u8>,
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
    add_query: String,
    add_results: Vec<CardEntry>,
    add_foil: bool,
    detail_key: Option<String>,
    zoom: Option<String>,
    zoom_factor: f32,
    started: Instant,
    dirty_sync: bool,
}

impl App {
    fn new(cc: &eframe::CreationContext<'_>) -> Self {
        let cfg = sync::load_config();
        let mut collection = sync::load_local_collection();
        // Shared sync file (Google Drive folder) wins/merges on start.
        if !cfg.sync_file.is_empty() {
            if let Ok(Some(remote)) = sync::read_sync_file(&PathBuf::from(&cfg.sync_file)) {
                collection = merge(&collection, &remote);
            }
        }
        let (tx, rx) = channel();
        let app = App {
            sort: Sort::Type,
            cfg,
            collection,
            search: String::new(),
            color_filter: HashMap::new(),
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
            add_query: String::new(),
            add_results: Vec::new(),
            add_foil: false,
            detail_key: None,
            zoom: None,
            zoom_factor: 1.0,
            started: Instant::now(),
            dirty_sync: false,
        };
        app.complete_prices_async();
        app
    }

    fn de(&self) -> bool { self.cfg.language == "de" }
    fn usd(&self) -> bool { self.cfg.currency_usd }
    fn t<'a>(&self, en: &'a str, de: &'a str) -> &'a str { if self.de() { de } else { en } }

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
                    Ok(Some((id, remote))) => {
                        let merged = merge(&file, &remote);
                        match sync::drive_upload(&cfg, &merged) {
                            Ok(new_id) => Msg::Status(format!("drive-ok:{new_id}")),
                            Err(e) => Msg::Status(format!("Drive: {e}")),
                        }
                        .also(|_| { let _ = id; })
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
                if !q.is_empty()
                    && !c.display_name().to_lowercase().contains(&q)
                    && !c.english_name.to_lowercase().contains(&q)
                    && !c.set.to_lowercase().contains(&q)
                {
                    return false;
                }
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

    fn export(&mut self, csv: bool) {
        let name = if csv { "mtg-collection.csv" } else { "mtg-collection.txt" };
        let Some(path) = rfd::FileDialog::new().set_file_name(name).save_file() else { return };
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
        match std::fs::write(&path, out) {
            Ok(()) => self.status = format!("Export: {}", path.display()),
            Err(e) => self.status = format!("Export: {e}"),
        }
    }
}

trait Also: Sized {
    fn also<F: FnOnce(&Self)>(self, f: F) -> Self { f(&self); self }
}
impl<T> Also for T {}

fn decode_image(bytes: &[u8]) -> Result<egui::ColorImage, String> {
    let img = image::load_from_memory(bytes).map_err(|e| e.to_string())?.to_rgba8();
    let (w, h) = img.dimensions();
    Ok(egui::ColorImage::from_rgba_unmultiplied([w as usize, h as usize], img.as_raw()))
}

fn load_embedded(ctx: &egui::Context, name: &str, bytes: &[u8]) -> Option<egui::TextureHandle> {
    decode_image(bytes).ok().map(|img| ctx.load_texture(name, img, egui::TextureOptions::LINEAR))
}

fn background(ui: &mut egui::Ui) {
    let rect = ui.max_rect();
    let painter = ui.painter();
    // Deep blue with shimmer: vertical gradient bands + soft glows.
    for i in 0..48 {
        let t = i as f32 / 48.0;
        let y0 = rect.top() + rect.height() * t;
        let y1 = rect.top() + rect.height() * (t + 1.0 / 48.0);
        let c = egui::Color32::from_rgb(
            (7.0 + 14.0 * t) as u8,
            (18.0 + 26.0 * (1.0 - t)) as u8,
            (48.0 + 52.0 * (1.0 - t * 0.6)) as u8,
        );
        painter.rect_filled(egui::Rect::from_min_max(egui::pos2(rect.left(), y0), egui::pos2(rect.right(), y1)), 0.0, c);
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

        let mut style = (*ctx.style()).clone();
        style.visuals = egui::Visuals::dark();
        style.visuals.panel_fill = egui::Color32::TRANSPARENT;
        style.visuals.window_fill = egui::Color32::from_rgb(10, 26, 58);
        style.visuals.widgets.noninteractive.fg_stroke.color = CREAM;
        ctx.set_style(style);

        egui::CentralPanel::default().show(ctx, |ui| {
            background(ui);
            self.header(ui);
            self.controls(ui);
            self.grid(ui);
        });

        if self.show_settings { self.settings_window(ctx); }
        if self.show_add { self.add_window(ctx); }
        if self.detail_key.is_some() { self.detail_window(ctx); }
        if self.zoom.is_some() { self.zoom_window(ctx); }
        if self.started.elapsed().as_secs_f32() < 3.0 {
            ctx.request_repaint();
        }
    }
}

impl App {
    fn header(&mut self, ui: &mut egui::Ui) {
        ui.horizontal(|ui| {
            ui.with_layout(egui::Layout::top_down(egui::Align::Center), |ui| {
                if let Some(logo) = &self.logo {
                    ui.image((logo.id(), egui::vec2(300.0, 64.0)));
                } else {
                    ui.label(egui::RichText::new("MAGIC").size(34.0).strong().color(CREAM));
                }
                ui.label(egui::RichText::new("C O L L E C T I O N").size(15.0).color(MUTED));
                // Total value: bold, counts up in ~2.5 s, sparkle effect.
                let total = self.collection.total_value(self.usd());
                let t = (self.started.elapsed().as_secs_f32() / 2.5).clamp(0.0, 1.0);
                let eased = 1.0 - (1.0 - t).powi(3);
                let shown = total * eased as f64;
                let resp = ui.label(
                    egui::RichText::new(self.money(Some(shown))).size(30.0).strong().color(GOLD),
                );
                if t < 1.0 {
                    sparkles(ui, resp.rect, self.started.elapsed().as_secs_f32());
                }
                ui.label(
                    egui::RichText::new(format!(
                        "{} {} · {} {}",
                        self.collection.total_cards(),
                        self.t("cards", "Karten"),
                        self.collection.cards.len(),
                        self.t("different", "verschiedene"),
                    ))
                    .color(MUTED),
                );
            });
            ui.with_layout(egui::Layout::top_down(egui::Align::Max), |ui| {
                if ui.button("⚙").on_hover_text(self.t("Settings", "Einstellungen")).clicked() {
                    self.show_settings = true;
                }
            });
        });
        if !self.status.is_empty() {
            ui.label(egui::RichText::new(&self.status).color(MUTED).small());
        }
    }

    fn controls(&mut self, ui: &mut egui::Ui) {
        ui.horizontal_wrapped(|ui| {
            let search_hint = self.t("Search collection …", "Sammlung suchen …").to_string();
            ui.add(egui::TextEdit::singleline(&mut self.search)
                .hint_text(search_hint)
                .desired_width(220.0));
            for (code, label, color) in [
                ("W", "W", egui::Color32::from_rgb(248, 246, 216)),
                ("U", "U", egui::Color32::from_rgb(80, 140, 230)),
                ("R", "R", egui::Color32::from_rgb(220, 80, 60)),
                ("B", "B", egui::Color32::from_rgb(70, 60, 80)),
                ("G", "G", egui::Color32::from_rgb(60, 160, 90)),
                ("C", "◇", egui::Color32::from_rgb(190, 190, 200)),
                ("M", "✦", GOLD),
            ] {
                let state = *self.color_filter.get(code).unwrap_or(&0);
                let text = match state {
                    1 => format!("✓{label}"),
                    2 => format!("✕{label}"),
                    _ => label.to_string(),
                };
                let btn = egui::Button::new(egui::RichText::new(text).color(color).strong())
                    .fill(egui::Color32::from_rgba_unmultiplied(20, 44, 92, 200));
                if ui.add(btn).clicked() {
                    let next = (state + 1) % 3;
                    if next == 0 { self.color_filter.remove(code); }
                    else { self.color_filter.insert(code, next); }
                }
            }
            if ui.button(self.t("All", "Alle")).clicked() {
                self.color_filter.clear();
            }
            egui::ComboBox::from_label(self.t("Sort", "Sortierung"))
                .selected_text(self.sort.label(self.de()))
                .show_ui(ui, |ui| {
                    let de = self.de();
                    for s in Sort::all() {
                        ui.selectable_value(&mut self.sort, s, s.label(de));
                    }
                });
            if ui.button("＋").on_hover_text(self.t("Add manually", "Manuell hinzufügen")).clicked() {
                self.show_add = true;
            }
            if ui.button("CSV").clicked() { self.export(true); }
            if ui.button(self.t("Text list", "Textliste")).clicked() { self.export(false); }
            if ui.button("↻ Sync").clicked() { self.sync_now(true); }
        });
        ui.separator();
    }

    fn grid(&mut self, ui: &mut egui::Ui) {
        let cards = self.visible_cards();
        if cards.is_empty() {
            ui.vertical_centered(|ui| {
                ui.add_space(60.0);
                ui.label(egui::RichText::new(self.t(
                    "No cards yet. Add cards with ＋ or connect Google Drive in Settings ⚙.",
                    "Noch keine Karten. Mit ＋ hinzufügen oder in den Einstellungen ⚙ Google Drive verbinden.",
                )).color(CREAM).size(16.0));
            });
            return;
        }
        let ctx = ui.ctx().clone();
        let mut last_type: Option<CardType> = None;
        egui::ScrollArea::vertical().show(ui, |ui| {
            let cols = ((ui.available_width() / 190.0) as usize).max(1);
            let mut idx = 0;
            while idx < cards.len() {
                if self.sort == Sort::Type {
                    let ty = cards[idx].primary_type();
                    if last_type != Some(ty) {
                        last_type = Some(ty);
                        let n = cards.iter().filter(|c| c.primary_type() == ty).count();
                        ui.label(egui::RichText::new(format!(
                            "{} {} · {}",
                            ty.emblem(),
                            if self.de() { ty.label_de() } else { ty.label_en() },
                            n
                        )).size(17.0).strong().color(GOLD));
                    }
                }
                ui.horizontal(|ui| {
                    for _ in 0..cols {
                        if idx >= cards.len() { break; }
                        if self.sort == Sort::Type
                            && last_type != Some(cards[idx].primary_type())
                        {
                            break;
                        }
                        let card = cards[idx].clone();
                        self.card_tile(ui, &ctx, &card);
                        idx += 1;
                    }
                });
            }
        });
    }

    fn card_tile(&mut self, ui: &mut egui::Ui, ctx: &egui::Context, card: &CardEntry) {
        ui.vertical(|ui| {
            ui.set_width(180.0);
            let cover = self.cover(ctx, card, false);
            let (rect, resp) = ui.allocate_exact_size(egui::vec2(170.0, 238.0), egui::Sense::click());
            if let Some(tex) = cover {
                ui.painter().image(tex.id(), rect, egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)), egui::Color32::WHITE);
            }
            if card.foil {
                // Foil shimmer stripe.
                let t = (self.started.elapsed().as_secs_f32() * 0.35).fract();
                let x = rect.left() + rect.width() * t;
                ui.painter().line_segment(
                    [egui::pos2(x, rect.top()), egui::pos2(x - 40.0, rect.bottom())],
                    egui::Stroke::new(18.0, egui::Color32::from_rgba_unmultiplied(255, 240, 200, 36)),
                );
                ui.ctx().request_repaint();
            }
            // Type emblem top-left.
            let ty = card.primary_type();
            if ty != CardType::Unknown {
                let badge = egui::Rect::from_min_size(rect.min + egui::vec2(6.0, 6.0), egui::vec2(28.0, 28.0));
                ui.painter().circle_filled(badge.center(), 14.0, egui::Color32::from_rgb(10, 30, 70));
                ui.painter().circle_stroke(badge.center(), 14.0, egui::Stroke::new(1.5, GOLD));
                ui.painter().text(badge.center(), egui::Align2::CENTER_CENTER, ty.emblem(),
                    egui::FontId::proportional(15.0), GOLD);
            }
            if card.count > 1 {
                ui.painter().text(rect.right_top() + egui::vec2(-8.0, 8.0),
                    egui::Align2::RIGHT_TOP, format!("×{}", card.count),
                    egui::FontId::proportional(16.0), GOLD);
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

    fn settings_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_settings;
        egui::Window::new(self.t("⚙ Settings", "⚙ Einstellungen"))
            .open(&mut open)
            .collapsible(false)
            .show(ctx, |ui| {
                ui.label(egui::RichText::new(self.t("Language", "Sprache")).strong().color(GOLD));
                ui.horizontal(|ui| {
                    if ui.selectable_label(!self.de(), "🇬🇧 English").clicked() {
                        self.cfg.language = "en".into(); sync::save_config(&self.cfg);
                    }
                    if ui.selectable_label(self.de(), "🇩🇪 Deutsch").clicked() {
                        self.cfg.language = "de".into(); sync::save_config(&self.cfg);
                    }
                });
                ui.label(egui::RichText::new(self.t("Currency", "Währung")).strong().color(GOLD));
                ui.horizontal(|ui| {
                    if ui.selectable_label(!self.usd(), "€ Euro").clicked() {
                        self.cfg.currency_usd = false; sync::save_config(&self.cfg);
                        self.complete_prices_async();
                    }
                    if ui.selectable_label(self.usd(), "$ US Dollar").clicked() {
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
                    "Camera scanning stays on phone/web; here you add cards manually with ＋.",
                    "Kamera-Scannen bleibt auf Handy/Web; hier fügst du Karten manuell mit ＋ hinzu.",
                )).color(MUTED).small());
            });
        self.show_settings = open;
    }

    fn add_window(&mut self, ctx: &egui::Context) {
        let mut open = self.show_add;
        egui::Window::new(self.t("＋ Add manually", "＋ Manuell hinzufügen"))
            .open(&mut open)
            .default_size([760.0, 560.0])
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    let name_hint = self.t("Card name …", "Kartenname …").to_string();
                    ui.add(egui::TextEdit::singleline(&mut self.add_query)
                        .hint_text(name_hint)
                        .desired_width(360.0));
                    ui.checkbox(&mut self.add_foil, "Foil");
                    if ui.button(self.t("Search", "Suchen")).clicked() && !self.add_query.trim().is_empty() {
                        let q = self.add_query.clone();
                        let tx = self.tx.clone();
                        std::thread::spawn(move || {
                            let _ = tx.send(Msg::SearchResults(scryfall::search_printings(&q)));
                        });
                    }
                });
                ui.label(self.t("Tap a preview to add that printing.", "Vorschau antippen, um genau diesen Druck hinzuzufügen."));
                let results = self.add_results.clone();
                let ctx2 = ui.ctx().clone();
                egui::ScrollArea::vertical().show(ui, |ui| {
                    let cols = ((ui.available_width() / 160.0) as usize).max(1);
                    for chunk in results.chunks(cols) {
                        ui.horizontal(|ui| {
                            for card in chunk {
                                ui.vertical(|ui| {
                                    ui.set_width(150.0);
                                    let cover = self.cover(&ctx2, card, false);
                                    let (rect, resp) = ui.allocate_exact_size(
                                        egui::vec2(140.0, 196.0), egui::Sense::click());
                                    if let Some(tex) = cover {
                                        ui.painter().image(tex.id(), rect,
                                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                                            egui::Color32::WHITE);
                                    }
                                    if resp.clicked() {
                                        self.add_card(card.clone());
                                        self.status = format!("{}: {}", self.t("Added", "Hinzugefügt"), card.display_name());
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
            .default_size([720.0, 640.0])
            .show(ctx, |ui| {
                ui.horizontal(|ui| {
                    let cover = self.cover(ctx, &card, true);
                    let (rect, resp) = ui.allocate_exact_size(egui::vec2(300.0, 420.0), egui::Sense::click());
                    if let Some(tex) = cover {
                        ui.painter().image(tex.id(), rect,
                            egui::Rect::from_min_max(egui::pos2(0.0, 0.0), egui::pos2(1.0, 1.0)),
                            egui::Color32::WHITE);
                    }
                    let ty = card.primary_type();
                    if ty != CardType::Unknown {
                        let badge = egui::Rect::from_min_size(rect.min + egui::vec2(8.0, 8.0), egui::vec2(34.0, 34.0));
                        ui.painter().circle_filled(badge.center(), 17.0, egui::Color32::from_rgb(10, 30, 70));
                        ui.painter().circle_stroke(badge.center(), 17.0, egui::Stroke::new(1.5, GOLD));
                        ui.painter().text(badge.center(), egui::Align2::CENTER_CENTER, ty.emblem(),
                            egui::FontId::proportional(18.0), GOLD);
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
                            if ui.button("＋").clicked() { action = Some("plus"); }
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
        egui::Window::new(format!("🔍 {}", card.display_name()))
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

fn sparkles(ui: &mut egui::Ui, rect: egui::Rect, time: f32) {
    let painter = ui.painter();
    for i in 0..26 {
        let seed = i as f32 * 37.7;
        let x = rect.left() + rect.width() * ((seed.sin() * 0.5) + 0.5);
        let y = rect.center().y + (seed.cos() * rect.height() * 0.9) - time * 14.0 * ((i % 5) as f32 * 0.2 + 0.4);
        let alpha = ((time * 2.2 + seed).sin() * 0.5 + 0.5) * 220.0;
        let r = 2.0 + (i % 3) as f32;
        let c = egui::Color32::from_rgba_unmultiplied(255, 225, 150, alpha as u8);
        painter.line_segment([egui::pos2(x - r * 2.0, y), egui::pos2(x + r * 2.0, y)], egui::Stroke::new(1.4, c));
        painter.line_segment([egui::pos2(x, y - r * 2.0), egui::pos2(x, y + r * 2.0)], egui::Stroke::new(1.4, c));
    }
}

fn main() -> eframe::Result<()> {
    let _ = rustls::crypto::ring::default_provider().install_default();
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_inner_size([1180.0, 820.0])
            .with_min_inner_size([760.0, 560.0])
            .with_title("MTG Collection"),
        ..Default::default()
    };
    eframe::run_native(
        "MTG Collection",
        options,
        Box::new(|cc| Ok(Box::new(App::new(cc)))),
    )
}
