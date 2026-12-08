#!/bin/bash
# render.sh <src> <w> <h> <out.mp4> [dither.py args...]
# Seamless loop: the clip's last FADE seconds crossfade into its first FADE.
# Env: PRE (extra ffmpeg filters after downscale), FADE (default 3), PIXFMT (default yuv420p), CRF (default 14)
set -euo pipefail
src=$1 w=$2 h=$3 out=$4; shift 4
here=$(dirname "$0")
fade=${FADE:-3}
dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$src")
offset=$(python3 -c "print(round($dur - 2*$fade, 3))")
fps=$(ffprobe -v error -select_streams v:0 -show_entries stream=r_frame_rate -of csv=p=0 "$src")
ffmpeg -v error -i "$src" -filter_complex \
  "[0:v]${CROP:-crop=ih*16/10:ih},scale=$w:$h:flags=area${PRE:+,$PRE},format=rgb24,split[a][b];[a]trim=start=$fade,setpts=PTS-STARTPTS[A];[b]trim=end=$fade,setpts=PTS-STARTPTS[B];[A][B]xfade=transition=fade:duration=$fade:offset=$offset,format=rgb24[v]" \
  -map "[v]" -f rawvideo -pix_fmt rgb24 - \
  | uv run -q "$here/${DITHER:-dither.py}" --w "$w" --h "$h" "$@" \
  | ffmpeg -v error -y -f rawvideo -pix_fmt rgb24 -s "${w}x${h}" -r "$fps" -i - \
      -vf scale=1920:1200:flags=neighbor -c:v libx264 -preset slow -crf "${CRF:-14}" -tune animation -pix_fmt "${PIXFMT:-yuv420p}" -movflags +faststart -an "$out"
