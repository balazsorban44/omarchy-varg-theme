#!/bin/bash
# still.sh <src> <seconds> <w> <h> <out.png> [dither.py args...]
set -euo pipefail
src=$1 t=$2 w=$3 h=$4 out=$5; shift 5
here=$(dirname "$0")
ffmpeg -v error -ss "$t" -i "$src" -frames:v 1 -vf "${CROP:-crop=ih*16/10:ih},scale=$w:$h:flags=area${PRE:+,$PRE}" -f rawvideo -pix_fmt rgb24 - \
  | uv run -q "$here/${DITHER:-dither.py}" --w "$w" --h "$h" "$@" \
  | ffmpeg -v error -y -f rawvideo -pix_fmt rgb24 -s "${w}x${h}" -i - -vf scale=1920:1200:flags=neighbor "$out"
