#!/usr/bin/env bash
# Fetch the two binary assets the Windows client embeds.
set -e
mkdir -p assets
curl -L "https://cards.scryfall.io/back.png" -o assets/card_back.png
curl -L "https://commons.wikimedia.org/wiki/Special:FilePath/Magicthegathering-logo.svg?width=1176" -o assets/magic_logo.png || \
  echo "Wordmark download failed - copy magic_logo.png from the Android app into windows/assets/"
echo "Assets in ./assets"
