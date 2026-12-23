//! Embed the genuine Planeswalker symbol as the Windows .exe
//! icon (assets/app.ico, gold symbol on deep blue, rendered from
//! the same vector source as the in-app Planeswalker emblem), so
//! Explorer/taskbar show the original Magic symbol, not a
//! default placeholder. No-op on other platforms.
//!
//! Cross-building from Linux (cargo xwin): winresource needs a
//! resource compiler; llvm-rc is used when present (it accepts
//! the rc.exe command line).

use std::path::PathBuf;

fn find_llvm_rc() -> Option<PathBuf> {
    if let Ok(p) = std::env::var("LLVM_RC") {
        let p = PathBuf::from(p);
        if p.is_file() {
            return Some(p);
        }
    }
    for cand in [
        "/usr/lib/llvm-23/bin/llvm-rc",
        "/usr/bin/llvm-rc-23",
        "/usr/bin/llvm-rc",
        "/usr/lib/llvm/bin/llvm-rc",
    ] {
        let p = PathBuf::from(cand);
        if p.is_file() {
            return Some(p);
        }
    }
    if let Ok(path) = std::env::var("PATH") {
        for dir in path.split(':') {
            let p = PathBuf::from(dir).join("llvm-rc");
            if p.is_file() {
                return Some(p);
            }
        }
    }
    None
}

fn main() {
    println!("cargo:rerun-if-changed=assets/app.ico");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("windows") {
        return;
    }
    let mut res = winresource::WindowsResource::new();
    res.set_icon("assets/app.ico");
    res.set("ProductName", "MTG Collection");
    res.set("FileDescription", "MTG Collection");
    // On a Linux host winresource runs `llvm-rc` (from PATH or
    // RC_PATH); point it at the installed one.
    if cfg!(not(windows)) && std::env::var_os("RC_PATH").is_none() {
        if let Some(rc) = find_llvm_rc() {
            std::env::set_var("RC_PATH", rc);
        }
    }
    if let Err(e) = res.compile() {
        // Never fail the whole build over the icon; the
        // window/taskbar icon is set in code either way.
        println!("cargo:warning=exe icon not embedded: {e}");
    }
}
