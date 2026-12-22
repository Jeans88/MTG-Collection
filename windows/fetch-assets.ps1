# Fetch the two binary assets the Windows client embeds:
# - genuine Magic card back from Scryfall
# - MAGIC wordmark (same file the Android app ships; if the download
#   fails, copy magic_logo.png from the Android app into assets\)
New-Item -ItemType Directory -Force assets | Out-Null
Invoke-WebRequest "https://cards.scryfall.io/back.png" -OutFile "assets\card_back.png"
try {
    Invoke-WebRequest "https://commons.wikimedia.org/wiki/Special:FilePath/Magicthegathering-logo.svg?width=1176" -OutFile "assets\magic_logo.png"
} catch {
    Write-Host "Wordmark download failed - copy magic_logo.png from android\app\src\main\res\drawable-nodpi\ into windows\assets\"
}
Write-Host "Assets in .\assets - now: cargo build --release"
