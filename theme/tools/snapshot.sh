#!/bin/bash
# snapshot.sh <outdir> — capture everything a theme switch could leak into,
# so two snapshots can be diffed. Used to prove Ulf is untouched by Varg.
set -euo pipefail
out=${1:?usage: snapshot.sh <outdir>}
mkdir -p "$out"
sj="$HOME/.config/omarchy/shell.json"

cp "$sj" "$out/shell.json"
(cd "$(dirname "$sj")" && sha256sum "$(basename "$sj")") | sed "s|  |  $(dirname "$sj")/|" >"$out/shell.sha256"

: >"$out/hypr.txt"
for opt in general:col.active_border general:col.inactive_border decoration:rounding general:gaps_in general:gaps_out; do
  printf '%s: %s\n' "$opt" "$(hyprctl getoption "$opt" -j | jq -c 'del(.set)')" >>"$out/hypr.txt"
done

omarchy theme current >"$out/theme.txt"
readlink -f "$HOME/.local/state/omarchy/current/background" >"$out/background.txt"
omarchy-shell lock design >"$out/lock-design.txt" 2>&1 || echo "unavailable" >"$out/lock-design.txt"
omarchy-shell shell listPlugins | jq -S '[.[] | {id, enabled, active}] | sort_by(.id)' >"$out/plugins.json"
grim "$out/screen.png"
echo "snapshot written to $out"
