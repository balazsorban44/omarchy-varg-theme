#!/usr/bin/env bash
# Copy the live Varg files from ~/.config/omarchy into this repo.
# Read-only on the live side: it never writes under ~/.config.
set -euo pipefail

repo="$(cd "$(dirname "$0")/.." && pwd)"
live="${OMARCHY_CONFIG:-$HOME/.config/omarchy}"

rsync -a --delete --exclude '.git' "$live/themes/varg/" "$repo/theme/"

mkdir -p "$repo/plugins"
for p in varg-bar varg-slab varg-notifications varg-osd navbar-wolf spotify-now-playing rune-cursor wolf; do
  # P /LICENSE: the repo keeps a LICENSE in some plugins that the live copy
  # lacks; --delete must not remove it.
  rsync -a --delete --filter 'P /LICENSE' --exclude '__pycache__' --exclude '.pytest_cache' \
    "$live/plugins/balazsorban44.$p/" "$repo/plugins/balazsorban44.$p/"
done

mkdir -p "$repo/lock-designs" "$repo/shell-profiles"
cp "$live/lock-designs/Varg.qml" "$repo/lock-designs/Varg.qml"
cp "$live/shell-profiles/varg.json" "$repo/shell-profiles/varg.json"
chmod 644 "$repo/shell-profiles/varg.json"

mkdir -p "$repo/cursors" "$repo/browser"
rsync -a --delete "$HOME/.local/share/icons/varg-runes/" "$repo/cursors/varg-runes/"
rsync -a --delete "$HOME/.local/share/omarchy-extras/ember-selection/" "$repo/browser/ember-selection/"

echo "synced from $live"
