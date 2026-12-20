#!/usr/bin/env bash
# Portrait (1080x2410, Pixel 10 Pro) crops of the desktop Varg wallpapers, 2x nearest
# neighbour so each dither pixel stays a crisp 2x2 block. Pads 4px top / 6px bottom so
# the blocks stay aligned with the 4:2:0 chroma grid.
set -euo pipefail
cd "$(dirname "$0")"
T=${VARG_THEME:-$HOME/.config/omarchy/themes/varg}
# The ember edge line (see edge.py) is drawn by the wallpaper over the clips.
mkdir -p assets
OUT=${OUT:-assets} # clips and posters; render elsewhere while a build reads assets/
mkdir -p "$OUT"
uv run -q --with numpy --with pillow --with scipy python -I edge.py assets/edge.png assets/edge-field.png
# 12 source px (24 screen px) of margin each side for the tilt parallax; the edge line is
# drawn by the wallpaper on top, so it stays put while the forest moves.
VF="scale=1128:2400:flags=neighbor,pad=1128:2410:0:4:color=0x050403,format=yuv420p"
X265=(-c:v libx265 -preset slow -tag:v hvc1 -an -x265-params log-level=error)
# grade.py darkens the crop for the phone (and blacks out the ridge's dotted sky) and
# streams raw frames into the encoder.
enc() { # src crop_x mode crf out
  local fps; fps=$(ffprobe -v error -select_streams v:0 -show_entries stream=r_frame_rate -of csv=p=0 "$1")
  uv run -q --with numpy python -I grade.py "$1" "$2" 564 1200 "$3" |
    ffmpeg -v error -y -f rawvideo -pix_fmt rgb24 -s 564x1200 -r "$fps" -i - \
      -vf "$VF" "${X265[@]}" -crf "$4" "$5"
}
enc "$T/backgrounds/01-ember-ridge.mp4" 628 sky 22 "$OUT/ridge.mp4"
[ "${ONLY:-}" = ridge ] || enc "$T/backgrounds/02-ember-larches.mp4" 748 plain 26 "$OUT/larches.mp4"
magick "$T/still.png" -crop 540x1200+640+0 +repage -filter point -resize 200% -background '#050403' \
  -gravity north -splice 0x4 -gravity south -splice 0x6 assets/lockstill.png
# First frames, shown by the wallpaper until the decoder is up (no black flash on rebind).
for c in ridge larches; do
  ffmpeg -v error -y -i "$OUT/$c.mp4" -frames:v 1 -update 1 "$OUT/$c-poster.png"
done
