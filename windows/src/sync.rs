//! Synchronisation of the one shared collection file
//! `magic-sammlung.json` (same file/format as web app + Android).
//!
//! Main route, one click, no extra account: on start (and when
//! "Drive verbinden" is tapped) the app automatically searches the
//! usual Google Drive for Desktop folders for `magic-sammlung.json`
//! and merges it; only if nothing is found does it ask the user to
//! pick that file once. Google Drive itself syncs that folder.
//! Advanced fallback (collapsed in Settings): direct Google Drive
//! API access with the user's own OAuth client ID/secret, stored
//! only locally in the app config, never in the repository. No
//! credentials are baked into this program.

use crate::model::CollectionFile;
use crate::scryfall::urlencode;
use serde::{Deserialize, Serialize};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::{Path, PathBuf};

pub const SYNC_FILE_NAME: &str = "magic-sammlung.json";

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    pub language: String, // "en" (default) or "de"
    pub currency_usd: bool,
    /// Currency code (EUR, USD, JPY, ...); empty = derive from
    /// currency_usd (older configs).
    pub currency: String,
    /// Path to magic-sammlung.json inside a Google Drive folder.
    pub sync_file: String,
    /// User's own Google OAuth client (Drive API route).
    pub google_client_id: String,
    pub google_client_secret: String,
    pub google_refresh_token: String,
    pub drive_file_id: String,
    pub sort: String,
}

pub fn app_data_dir() -> PathBuf {
    if let Ok(appdata) = std::env::var("APPDATA") {
        if !appdata.is_empty() {
            return PathBuf::from(appdata).join("MTG Collection");
        }
    }
    if let Ok(home) = std::env::var("HOME") {
        return PathBuf::from(home).join(".mtg-collection");
    }
    PathBuf::from(".mtg-collection")
}

pub fn load_config() -> Config {
    let path = app_data_dir().join("config.json");
    std::fs::read_to_string(path)
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

pub fn save_config(cfg: &Config) {
    let dir = app_data_dir();
    let _ = std::fs::create_dir_all(&dir);
    if let Ok(text) = serde_json::to_string_pretty(cfg) {
        let _ = std::fs::write(dir.join("config.json"), text);
    }
}

pub fn load_local_collection() -> CollectionFile {
    let path = app_data_dir().join("collection.json");
    std::fs::read_to_string(path)
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

pub fn save_local_collection(file: &CollectionFile) {
    let dir = app_data_dir();
    let _ = std::fs::create_dir_all(&dir);
    if let Ok(text) = serde_json::to_string(file) {
        let tmp = dir.join("collection.json.tmp");
        if std::fs::write(&tmp, text).is_ok() {
            let _ = std::fs::rename(&tmp, dir.join("collection.json"));
        }
    }
}

/// Usual Google Drive for Desktop locations, in preference order.
/// `%USERPROFILE%\Google Drive` (with "Meine Ablage"/"My Drive"
/// underneath) is the classic install; `G:` is the virtual drive
/// letter Drive for Desktop commonly mounts.
pub fn drive_search_roots() -> Vec<PathBuf> {
    let mut roots = Vec::new();
    for var in ["USERPROFILE", "HOME"] {
        if let Ok(home) = std::env::var(var) {
            if home.is_empty() {
                continue;
            }
            let home = PathBuf::from(home);
            for sub in [
                "Google Drive",
                "GoogleDrive",
                "My Drive",
                "Meine Ablage",
            ] {
                roots.push(home.join(sub));
            }
            break;
        }
    }
    for drive in ["G:\\", "H:\\"] {
        for sub in ["Meine Ablage", "My Drive", "Google Drive"] {
            roots.push(PathBuf::from(drive).join(sub));
        }
    }
    roots
}

/// Automatically find `magic-sammlung.json` in the usual Google
/// Drive for Desktop folders (bounded depth, bounded work, no
/// symlink following). The shallowest hit wins, newest first among
/// equally shallow hits, so a stray backup copy deeper down never
/// shadows the real shared file. Returns None honestly when there
/// is no Drive folder / file yet.
pub fn find_drive_sync_file() -> Option<PathBuf> {
    find_sync_file_in(&drive_search_roots())
}

pub fn find_sync_file_in(roots: &[PathBuf]) -> Option<PathBuf> {
    const MAX_DEPTH: usize = 4;
    const MAX_DIRS: usize = 4000;
    let mut best: Option<(usize, std::time::SystemTime, PathBuf)> = None;
    let mut visited = 0usize;
    for root in roots {
        if !root.is_dir() {
            continue;
        }
        // Breadth-first so shallow hits are seen first.
        let mut queue: Vec<(PathBuf, usize)> = vec![(root.clone(), 0)];
        let mut head = 0;
        while head < queue.len() {
            let (dir, depth) = queue[head].clone();
            head += 1;
            visited += 1;
            if visited > MAX_DIRS {
                break;
            }
            let Ok(entries) = std::fs::read_dir(&dir) else { continue };
            for entry in entries.flatten() {
                let Ok(kind) = entry.file_type() else { continue };
                if kind.is_symlink() {
                    continue;
                }
                let path = entry.path();
                if kind.is_file()
                    && entry.file_name().to_string_lossy().eq_ignore_ascii_case(SYNC_FILE_NAME)
                {
                    let modified = entry
                        .metadata()
                        .and_then(|m| m.modified())
                        .unwrap_or(std::time::UNIX_EPOCH);
                    let better = match &best {
                        None => true,
                        Some((d, t, _)) => depth < *d || (depth == *d && modified > *t),
                    };
                    if better {
                        best = Some((depth, modified, path));
                    }
                } else if kind.is_dir() && depth < MAX_DEPTH {
                    queue.push((path, depth + 1));
                }
            }
        }
        // A hit directly in a preferred root needs no wider search
        // of later roots at greater depth, but a shallower hit in a
        // later root would still win, so keep scanning roots.
        if matches!(&best, Some((0, _, _))) {
            break;
        }
    }
    best.map(|(_, _, path)| path)
}

pub fn read_sync_file(path: &Path) -> Result<Option<CollectionFile>, String> {
    if !path.exists() {
        return Ok(None);
    }
    let text = std::fs::read_to_string(path).map_err(|e| e.to_string())?;
    if text.trim().is_empty() {
        return Ok(None);
    }
    serde_json::from_str(&text).map(Some).map_err(|e| e.to_string())
}

/// Write the shared file. Guard: an empty collection never overwrites
/// a non-empty shared file.
pub fn write_sync_file(path: &Path, file: &CollectionFile) -> Result<(), String> {
    if file.cards.is_empty() {
        if let Ok(Some(existing)) = read_sync_file(path) {
            if !existing.cards.is_empty() {
                return Err("empty collection would overwrite the shared file".into());
            }
        }
    }
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let text = serde_json::to_string(file).map_err(|e| e.to_string())?;
    let tmp = path.with_extension("json.tmp");
    std::fs::write(&tmp, text).map_err(|e| e.to_string())?;
    std::fs::rename(&tmp, path).map_err(|e| e.to_string())
}

// ---------------- Google Drive API (OAuth, user's own client) ----------------

const DRIVE_SCOPE: &str = "https://www.googleapis.com/auth/drive.file https://www.googleapis.com/auth/drive.readonly";

/// Browser OAuth with loopback redirect. Returns the refresh token.
/// The user signs in with their own Google account; no extra account,
/// no credentials in code or repository.
pub fn oauth_connect(client_id: &str, client_secret: &str) -> Result<String, String> {
    if client_id.trim().is_empty() || client_secret.trim().is_empty() {
        return Err("Google client ID/secret missing (Settings)".into());
    }
    let listener = TcpListener::bind("127.0.0.1:0").map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let redirect = format!("http://127.0.0.1:{port}/");
    let auth_url = format!(
        "https://accounts.google.com/o/oauth2/v2/auth?client_id={}&redirect_uri={}&response_type=code&scope={}&access_type=offline&prompt=consent",
        urlencode(client_id.trim()),
        urlencode(&redirect),
        urlencode(DRIVE_SCOPE),
    );
    webbrowser::open(&auth_url).map_err(|e| e.to_string())?;

    listener.set_nonblocking(false).ok();
    let (mut stream, _) = listener.accept().map_err(|e| e.to_string())?;
    let mut buf = [0u8; 8192];
    let n = stream.read(&mut buf).map_err(|e| e.to_string())?;
    let request = String::from_utf8_lossy(&buf[..n]).to_string();
    let code = request
        .split_whitespace()
        .nth(1)
        .and_then(|path| path.split('?').nth(1))
        .and_then(|q| {
            q.split('&').find_map(|kv| {
                let (k, v) = kv.split_once('=')?;
                if k == "code" { Some(urldecode(v)) } else { None }
            })
        })
        .ok_or("no authorization code received")?;
    let _ = stream.write_all(
        b"HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n\r\n<h1>MTG Collection</h1><p>Connected. You can close this tab.</p>",
    );

    let token = token_request(&[
        ("code", &code),
        ("client_id", client_id.trim()),
        ("client_secret", client_secret.trim()),
        ("redirect_uri", &redirect),
        ("grant_type", "authorization_code"),
    ])?;
    token
        .get("refresh_token")
        .and_then(|v| v.as_str())
        .map(|s| s.to_string())
        .ok_or_else(|| "Google returned no refresh token".to_string())
}

fn token_request(params: &[(&str, &str)]) -> Result<serde_json::Value, String> {
    let body: Vec<String> = params
        .iter()
        .map(|(k, v)| format!("{}={}", urlencode(k), urlencode(v)))
        .collect();
    let mut resp = ureq::post("https://oauth2.googleapis.com/token")
        .header("Content-Type", "application/x-www-form-urlencoded")
        .send(body.join("&"))
        .map_err(|e| e.to_string())?;
    resp.body_mut().read_json::<serde_json::Value>().map_err(|e| e.to_string())
}

fn access_token(cfg: &Config) -> Result<String, String> {
    if cfg.google_refresh_token.is_empty() {
        return Err("not connected to Google Drive".into());
    }
    let token = token_request(&[
        ("client_id", cfg.google_client_id.trim()),
        ("client_secret", cfg.google_client_secret.trim()),
        ("refresh_token", &cfg.google_refresh_token),
        ("grant_type", "refresh_token"),
    ])?;
    token
        .get("access_token")
        .and_then(|v| v.as_str())
        .map(|s| s.to_string())
        .ok_or_else(|| "no access token".to_string())
}

/// Find magic-sammlung.json in Drive, download and parse it.
/// Returns (file_id, collection) or None when the file does not exist.
pub fn drive_download(cfg: &Config) -> Result<Option<(String, CollectionFile)>, String> {
    let token = access_token(cfg)?;
    let q = urlencode(&format!("name = '{SYNC_FILE_NAME}' and trashed = false"));
    let url = format!(
        "https://www.googleapis.com/drive/v3/files?q={q}&fields=files(id,name,modifiedTime)&orderBy=modifiedTime desc"
    );
    let mut resp = ureq::get(&url)
        .header("Authorization", &format!("Bearer {token}"))
        .call()
        .map_err(|e| e.to_string())?;
    let list: serde_json::Value =
        resp.body_mut().read_json().map_err(|e| e.to_string())?;
    let Some(file) = list.get("files").and_then(|f| f.get(0)) else {
        return Ok(None);
    };
    let id = file.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
    if id.is_empty() {
        return Ok(None);
    }
    let mut resp = ureq::get(&format!(
        "https://www.googleapis.com/drive/v3/files/{id}?alt=media"
    ))
    .header("Authorization", &format!("Bearer {token}"))
    .call()
    .map_err(|e| e.to_string())?;
    let text = resp.body_mut().read_to_string().map_err(|e| e.to_string())?;
    let collection: CollectionFile =
        serde_json::from_str(&text).map_err(|e| e.to_string())?;
    Ok(Some((id, collection)))
}

/// Upload the shared file (update in place, or create it once).
/// Guard: an empty collection never overwrites a non-empty file.
pub fn drive_upload(cfg: &Config, file: &CollectionFile) -> Result<String, String> {
    if file.cards.is_empty() {
        if let Ok(Some((_, existing))) = drive_download(cfg) {
            if !existing.cards.is_empty() {
                return Err("empty collection would overwrite the shared file".into());
            }
        }
    }
    let token = access_token(cfg)?;
    let body = serde_json::to_string(file).map_err(|e| e.to_string())?;
    let known_id = if cfg.drive_file_id.is_empty() {
        drive_download(cfg)?.map(|(id, _)| id).unwrap_or_default()
    } else {
        cfg.drive_file_id.clone()
    };
    if known_id.is_empty() {
        // Multipart create.
        let boundary = "mtg-collection-boundary";
        let payload = format!(
            "--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{{\"name\":\"{SYNC_FILE_NAME}\",\"mimeType\":\"application/json\"}}\r\n--{boundary}\r\nContent-Type: application/json\r\n\r\n{body}\r\n--{boundary}--"
        );
        let mut resp = ureq::post(
            "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id",
        )
        .header("Authorization", &format!("Bearer {token}"))
        .header("Content-Type", &format!("multipart/related; boundary={boundary}"))
        .send(payload)
        .map_err(|e| e.to_string())?;
        let v: serde_json::Value =
            resp.body_mut().read_json().map_err(|e| e.to_string())?;
        v.get("id")
            .and_then(|x| x.as_str())
            .map(|s| s.to_string())
            .ok_or_else(|| "Drive create returned no file id".to_string())
    } else {
        ureq::patch(&format!(
            "https://www.googleapis.com/upload/drive/v3/files/{known_id}?uploadType=media"
        ))
        .header("Authorization", &format!("Bearer {token}"))
        .header("Content-Type", "application/json")
        .send(body)
        .map_err(|e| e.to_string())?;
        Ok(known_id)
    }
}

fn urldecode(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::new();
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'%' if i + 2 < bytes.len() => {
                let hex = std::str::from_utf8(&bytes[i + 1..i + 3]).unwrap_or("");
                if let Ok(v) = u8::from_str_radix(hex, 16) {
                    out.push(v);
                    i += 3;
                } else {
                    out.push(bytes[i]);
                    i += 1;
                }
            }
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_root(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "mtg-sync-test-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn auto_search_finds_file_under_meine_ablage() {
        let root = temp_root("find");
        let nested = root.join("Meine Ablage").join("Magic");
        std::fs::create_dir_all(&nested).unwrap();
        std::fs::write(nested.join("other.json"), "{}").unwrap();
        std::fs::write(nested.join(SYNC_FILE_NAME), "{}").unwrap();
        assert_eq!(
            find_sync_file_in(&[root.clone()]),
            Some(nested.join(SYNC_FILE_NAME)));
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn auto_search_prefers_shallow_and_respects_depth() {
        let root = temp_root("depth");
        let deep = root.join("a").join("b").join("c").join("d").join("e");
        std::fs::create_dir_all(&deep).unwrap();
        std::fs::write(deep.join(SYNC_FILE_NAME), "{}").unwrap();
        // Deeper than the bound: honestly not found.
        assert_eq!(find_sync_file_in(&[root.clone()]), None);
        std::fs::write(root.join(SYNC_FILE_NAME), "{}").unwrap();
        assert_eq!(find_sync_file_in(&[root.clone()]),
                   Some(root.join(SYNC_FILE_NAME)));
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn auto_search_missing_root_is_none() {
        assert_eq!(find_sync_file_in(&[PathBuf::from("/definitely/not/here")]), None);
    }
}
