//! Shared collection format: identical to the web app and the Android
//! app (`magic-sammlung.json` in Jens' Google Drive).
//! `{ "app": "Magic-Kartensammlung", "version": 1, "savedAt": <ms>, "cards": [...] }`

use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::time::{SystemTime, UNIX_EPOCH};

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct CardEntry {
    pub id: String,
    pub name: String,
    pub english_name: String,
    pub set: String,
    pub set_name: String,
    pub collector: String,
    pub rarity: String,
    pub mana_cost: String,
    pub type_line: String,
    pub oracle_text: String,
    pub colors: Vec<String>,
    pub color_identity: Vec<String>,
    pub image_url: String,
    pub image_small: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub price_eur: Option<f64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub price_foil: Option<f64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub price_usd: Option<f64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub price_usd_foil: Option<f64>,
    pub released_at: String,
    pub lang: String,
    pub count: i64,
    pub foil: bool,
    pub added_at: i64,
}

impl CardEntry {
    pub fn key(&self) -> String {
        format!("{}|{}", self.id, if self.foil { "foil" } else { "normal" })
    }
    pub fn display_name(&self) -> &str {
        if self.name.is_empty() { &self.english_name } else { &self.name }
    }
    /// Real Scryfall price for the selected currency/variant.
    /// Missing stays missing ("–"), never the other variant/currency.
    pub fn effective_price(&self, usd: bool) -> Option<f64> {
        if usd {
            if self.foil { self.price_usd_foil } else { self.price_usd }
        } else if self.foil {
            self.price_foil
        } else {
            self.price_eur
        }
    }
    pub fn primary_type(&self) -> CardType {
        CardType::from_type_line(&self.type_line)
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct CollectionFile {
    pub app: String,
    pub version: i64,
    #[serde(rename = "savedAt")]
    pub saved_at: i64,
    pub cards: Vec<CardEntry>,
}

impl Default for CollectionFile {
    fn default() -> Self {
        Self { app: "Magic-Kartensammlung".into(), version: 1, saved_at: 0, cards: Vec::new() }
    }
}

impl CollectionFile {
    pub fn new(cards: Vec<CardEntry>) -> Self {
        Self { saved_at: now_ms(), cards, ..Default::default() }
    }
    pub fn total_cards(&self) -> i64 {
        self.cards.iter().map(|c| c.count.max(0)).sum()
    }
    /// Total value, never negative: a missing/odd price can never
    /// drag the displayed total below zero (no "-0,00 €").
    pub fn total_value(&self, usd: bool) -> f64 {
        let total: f64 = self.cards
            .iter()
            .filter_map(|c| {
                c.effective_price(usd)
                    .filter(|p| p.is_finite() && *p > 0.0)
                    .map(|p| p * c.count.max(0) as f64)
            })
            .sum();
        if total.is_finite() && total > 0.0 { total } else { 0.0 }
    }
}

/// Merge two collection states instead of overwriting (same rule as
/// web/Android): union of entries, fields from the newer file,
/// quantity = the larger count so a sync never silently loses cards.
/// An empty side never wipes the other side.
pub fn merge(local: &CollectionFile, remote: &CollectionFile) -> CollectionFile {
    if local.cards.is_empty() {
        return remote.clone();
    }
    if remote.cards.is_empty() {
        return local.clone();
    }
    let (newer, older) = if remote.saved_at >= local.saved_at {
        (remote, local)
    } else {
        (local, remote)
    };
    let mut by_key: HashMap<String, CardEntry> = HashMap::new();
    for c in &older.cards {
        by_key.insert(c.key(), c.clone());
    }
    for c in &newer.cards {
        match by_key.get_mut(&c.key()) {
            Some(existing) => {
                let count = existing.count.max(c.count);
                *existing = c.clone();
                existing.count = count;
            }
            None => {
                by_key.insert(c.key(), c.clone());
            }
        }
    }
    let mut cards: Vec<CardEntry> = by_key.into_values().collect();
    cards.sort_by_key(|c| std::cmp::Reverse(c.added_at));
    CollectionFile::new(cards)
}

pub fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Primary card type from the real Scryfall type line (German or
/// English), same priority as Android `CardTypes`: Planeswalker,
/// Creature, Instant, Sorcery, Battle, Land, Artifact, Enchantment.
/// Empty type line = Unknown (no emblem, sorts last), never guessed.
#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub enum CardType {
    Creature,
    Instant,
    Sorcery,
    Artifact,
    Enchantment,
    Planeswalker,
    Battle,
    Land,
    Kindred,
    Other,
    Unknown,
}

impl CardType {
    pub fn rank(self) -> usize {
        match self {
            CardType::Creature => 0,
            CardType::Instant => 1,
            CardType::Sorcery => 2,
            CardType::Artifact => 3,
            CardType::Enchantment => 4,
            CardType::Planeswalker => 5,
            CardType::Battle => 6,
            CardType::Land => 7,
            CardType::Kindred => 8,
            CardType::Other => 9,
            CardType::Unknown => 10,
        }
    }
    pub fn label_en(self) -> &'static str {
        match self {
            CardType::Creature => "Creature",
            CardType::Instant => "Instant",
            CardType::Sorcery => "Sorcery",
            CardType::Artifact => "Artifact",
            CardType::Enchantment => "Enchantment",
            CardType::Planeswalker => "Planeswalker",
            CardType::Battle => "Battle",
            CardType::Land => "Land",
            CardType::Kindred => "Kindred",
            CardType::Other => "Other type",
            CardType::Unknown => "Unknown type",
        }
    }
    pub fn label_de(self) -> &'static str {
        match self {
            CardType::Creature => "Kreatur",
            CardType::Instant => "Spontanzauber",
            CardType::Sorcery => "Hexerei",
            CardType::Artifact => "Artefakt",
            CardType::Enchantment => "Verzauberung",
            CardType::Planeswalker => "Planeswalker",
            CardType::Battle => "Schlacht",
            CardType::Land => "Land",
            CardType::Kindred => "Kindred",
            CardType::Other => "Anderer Typ",
            CardType::Unknown => "Unbekannter Typ",
        }
    }
    /// Small emblem glyph (kept for parity with Android CardTypes;
    /// the Windows UI draws the emblems as shapes instead).
    #[allow(dead_code)]
    pub fn emblem(self) -> &'static str {
        match self {
            CardType::Creature => "🐾",
            CardType::Instant => "⚡",
            CardType::Sorcery => "🌙",
            CardType::Artifact => "⚙",
            CardType::Enchantment => "✨",
            CardType::Planeswalker => "◉",
            CardType::Battle => "⚔",
            CardType::Land => "⛰",
            CardType::Kindred => "👥",
            CardType::Other => "◆",
            CardType::Unknown => "",
        }
    }
    pub fn from_type_line(type_line: &str) -> CardType {
        let face = type_line.split("//").next().unwrap_or("");
        let head = face
            .split(['—', '–'])
            .next()
            .unwrap_or("")
            .trim()
            .to_lowercase();
        if head.is_empty() {
            return CardType::Unknown;
        }
        if head.contains("planeswalker") {
            CardType::Planeswalker
        } else if head.contains("creature") || head.contains("kreatur") {
            CardType::Creature
        } else if head.contains("instant") || head.contains("spontanzauber") {
            CardType::Instant
        } else if head.contains("sorcery") || head.contains("hexerei") {
            CardType::Sorcery
        } else if head.contains("battle") || head.contains("schlacht") {
            CardType::Battle
        } else if head.split_whitespace().any(|w| w == "land") || head.contains("standardland") {
            CardType::Land
        } else if head.contains("artifact") || head.contains("artefakt") {
            CardType::Artifact
        } else if head.contains("enchantment") || head.contains("verzauberung") {
            CardType::Enchantment
        } else if head.contains("kindred") || head.contains("tribal")
            || head.contains("stammes")
        {
            // Kindred last, like the web priority: a Kindred
            // Instant is an instant, only a pure Kindred card
            // (no other type word) lands here.
            CardType::Kindred
        } else {
            CardType::Other
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn card(id: &str, count: i64) -> CardEntry {
        CardEntry { id: id.into(), count, ..Default::default() }
    }

    #[test]
    fn merge_never_wipes_and_keeps_larger_count() {
        let a = CollectionFile { saved_at: 1, cards: vec![card("a", 2)], ..Default::default() };
        let empty = CollectionFile::default();
        assert_eq!(merge(&a, &empty).cards.len(), 1);
        assert_eq!(merge(&empty, &a).cards.len(), 1);
        let b = CollectionFile { saved_at: 2, cards: vec![card("a", 1), card("b", 1)], ..Default::default() };
        let m = merge(&a, &b);
        assert_eq!(m.cards.len(), 2);
        assert_eq!(m.cards.iter().find(|c| c.id == "a").unwrap().count, 2);
    }

    #[test]
    fn total_value_never_negative() {
        let empty = CollectionFile::default();
        assert_eq!(empty.total_value(false), 0.0);
        let mut weird = card("a", 3);
        weird.price_eur = Some(-0.0);
        let mut neg = card("b", 2);
        neg.price_eur = Some(-5.0);
        let file = CollectionFile { cards: vec![weird, neg], ..Default::default() };
        assert_eq!(file.total_value(false), 0.0);
        assert!(!file.total_value(false).is_sign_negative());
    }

    #[test]
    fn types_german_and_english() {
        assert_eq!(CardType::from_type_line("Kreatur — Mensch"), CardType::Creature);
        assert_eq!(CardType::from_type_line("Artifact Creature — Golem"), CardType::Creature);
        assert_eq!(CardType::from_type_line("Spontanzauber"), CardType::Instant);
        assert_eq!(CardType::from_type_line("Hexerei"), CardType::Sorcery);
        assert_eq!(CardType::from_type_line("Standardland — Ebene"), CardType::Land);
        assert_eq!(CardType::from_type_line("Kindred — Elf"), CardType::Kindred);
        assert_eq!(CardType::from_type_line("Kindred Instant — Elf"), CardType::Instant);
        assert_eq!(CardType::Battle.rank() + 1, CardType::Land.rank());
        assert_eq!(CardType::Land.rank() + 1, CardType::Kindred.rank());
        assert_eq!(CardType::from_type_line(""), CardType::Unknown);
    }
}
