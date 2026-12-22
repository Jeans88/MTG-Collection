//! Scryfall lookups (real card data/prices/covers only, nothing invented).

use crate::model::{now_ms, CardEntry};
use serde_json::Value;

const UA: &str = "MTG-Collection-Windows/1.27 (personal collection app)";

fn get_json(url: &str) -> Result<Value, String> {
    let mut resp = ureq::get(url)
        .header("User-Agent", UA)
        .header("Accept", "application/json")
        .call()
        .map_err(|e| e.to_string())?;
    resp.body_mut().read_json::<Value>().map_err(|e| e.to_string())
}

fn s(v: &Value, key: &str) -> String {
    v.get(key).and_then(|x| x.as_str()).unwrap_or("").to_string()
}
fn price(v: &Value, key: &str) -> Option<f64> {
    v.get("prices")?.get(key)?.as_str()?.parse().ok()
}
fn str_list(v: &Value, key: &str) -> Vec<String> {
    v.get(key)
        .and_then(|x| x.as_array())
        .map(|a| a.iter().filter_map(|x| x.as_str().map(|s| s.to_string())).collect())
        .unwrap_or_default()
}

/// Map one Scryfall card object to a collection entry. The real cover
/// of exactly this printing is used whenever Scryfall provides one;
/// a missing cover stays empty and the UI shows the genuine Magic
/// card back as replacement — never another printing's image.
pub fn entry_from_scryfall(v: &Value) -> CardEntry {
    let face = v.get("card_faces").and_then(|f| f.get(0));
    let img = |key: &str| -> String {
        v.get("image_uris")
            .and_then(|u| u.get(key))
            .and_then(|x| x.as_str())
            .map(|s| s.to_string())
            .or_else(|| {
                face.and_then(|f| f.get("image_uris"))
                    .and_then(|u| u.get(key))
                    .and_then(|x| x.as_str())
                    .map(|s| s.to_string())
            })
            .unwrap_or_default()
    };
    let printed = s(v, "printed_name");
    let english = s(v, "name");
    let type_line = {
        let p = s(v, "printed_type_line");
        if p.is_empty() { s(v, "type_line") } else { p }
    };
    CardEntry {
        id: s(v, "id"),
        name: if printed.is_empty() { english.clone() } else { printed },
        english_name: english,
        set: s(v, "set").to_uppercase(),
        set_name: s(v, "set_name"),
        collector: s(v, "collector_number"),
        rarity: s(v, "rarity"),
        mana_cost: {
            let m = s(v, "mana_cost");
            if m.is_empty() { face.map(|f| s(f, "mana_cost")).unwrap_or_default() } else { m }
        },
        type_line,
        oracle_text: {
            let o = s(v, "oracle_text");
            if o.is_empty() { face.map(|f| s(f, "oracle_text")).unwrap_or_default() } else { o }
        },
        colors: str_list(v, "colors"),
        color_identity: str_list(v, "color_identity"),
        image_url: img("normal"),
        image_small: img("small"),
        price_eur: price(v, "eur"),
        price_foil: price(v, "eur_foil"),
        price_usd: price(v, "usd"),
        price_usd_foil: price(v, "usd_foil"),
        released_at: s(v, "released_at"),
        lang: s(v, "lang"),
        count: 1,
        foil: false,
        added_at: now_ms(),
    }
}

/// Manual add: search printings by card name (all languages the
/// Scryfall search returns for the query, unique printings).
pub fn search_printings(query: &str) -> Result<Vec<CardEntry>, String> {
    let q = urlencode(&format!("{} unique:prints", query.trim()));
    let url = format!("https://api.scryfall.com/cards/search?q={q}&order=released&dir=desc");
    let v = get_json(&url)?;
    let data = v.get("data").and_then(|d| d.as_array()).cloned().unwrap_or_default();
    Ok(data.iter().take(60).map(entry_from_scryfall).collect())
}

/// Fill missing prices/type/release date from the English printing of
/// the same edition (same set + collector number), like web/Android.
/// Known prices are never overwritten; a price that does not exist
/// stays missing.
pub fn complete_missing(entry: &mut CardEntry) -> bool {
    if entry.set.is_empty() || entry.collector.is_empty() {
        return false;
    }
    let url = format!(
        "https://api.scryfall.com/cards/{}/{}/en",
        entry.set.to_lowercase(),
        urlencode(&entry.collector)
    );
    let Ok(v) = get_json(&url) else { return false };
    let en = entry_from_scryfall(&v);
    let mut changed = false;
    for (dst, src) in [
        (&mut entry.price_eur, en.price_eur),
        (&mut entry.price_foil, en.price_foil),
        (&mut entry.price_usd, en.price_usd),
        (&mut entry.price_usd_foil, en.price_usd_foil),
    ] {
        if dst.is_none() && src.is_some() {
            *dst = src;
            changed = true;
        }
    }
    if entry.type_line.is_empty() && !en.type_line.is_empty() {
        entry.type_line = en.type_line;
        changed = true;
    }
    if entry.released_at.is_empty() && !en.released_at.is_empty() {
        entry.released_at = en.released_at;
        changed = true;
    }
    if entry.image_url.is_empty() && !en.image_url.is_empty() && entry.lang == "en" {
        entry.image_url = en.image_url;
        entry.image_small = en.image_small;
        changed = true;
    }
    changed
}

pub fn download_bytes(url: &str) -> Result<Vec<u8>, String> {
    let mut resp = ureq::get(url)
        .header("User-Agent", UA)
        .call()
        .map_err(|e| e.to_string())?;
    resp.body_mut().read_to_vec().map_err(|e| e.to_string())
}

pub fn urlencode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char)
            }
            _ => out.push_str(&format!("%{b:02X}")),
        }
    }
    out
}
