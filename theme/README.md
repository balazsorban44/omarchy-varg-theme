# Varg

A neo-viking Omarchy theme: Ulf's ember-on-black palette, Nothing-OS-style
dot-matrix surfaces, runes, and dithered live forest wallpapers. Varg (Old
Norse: wolf) is Ulf's wilder sibling.

## What it changes, and only while it is active

- Colors (`colors.toml`, Ulf's palette with an ember text selection), window borders (`hyprland.lua`),
  shell surfaces (`shell.toml`), wallpapers (`backgrounds/`).
- The bar, plugins and lock design, through the per-theme shell profile hook
  (`hooks/theme-set.d/05-shell-profile`, installed into
  `~/.config/omarchy/hooks/theme-set.d/`). Profiles live in
  `~/.config/omarchy/shell-profiles/`: `varg.json` for Varg, `default.json`
  for every other theme. Only the `bar`, `plugins`, `disabledPlugins` and
  `cloneSourceRestores` keys of `shell.json` are swapped.
- Plugins used only by the Varg profile: `balazsorban44.varg-bar`,
  `balazsorban44.varg-slab`, `balazsorban44.navbar-wolf`,
  `balazsorban44.varg-notifications`, `balazsorban44.varg-osd`,
  `balazsorban44.rune-cursor`, and the lock
  design `~/.config/omarchy/lock-designs/Varg.qml` (`my-varg`).

Tests: `bash tests/shell-profile.test.sh`.

## Wallpapers

Both are stock footage processed into a four-color ordered dither (near-black,
surface brown, grey, ember) at 1920×1200, with a 3 s crossfade making the loop
seamless. `omarchy theme bg next` switches between them.

| File | Source | Processing |
|---|---|---|
| `01-ember-ridge.mp4` | [Pixabay 132793](https://pixabay.com/videos/forest-fog-coniferous-forest-132793/) | night sky, ember glow behind the treeline |
| `02-ember-larches.mp4` | [Pixabay 317874](https://pixabay.com/videos/fog-mist-fogging-forest-trees-317874/) | larches become ember |

Both clips are under the Pixabay Content License (free, no attribution
required); credited here anyway.

Re-render (from `tools/`, sources downloaded separately; `uv` provides numpy):

```bash
# 01-ember-ridge
CROP="crop=2120:1325:220:0" DITHER=dither_sky.py PRE="unsharp=lx=13:ly=11:la=1.0,unsharp=lx=13:ly=11:la=0.8" FADE=3 CRF=18 \
  ./render_sky.sh 132793_medium.mp4 1920 1200 ridge.mp4 \
  --treeline treeline.npy --gamma 1.45 --lo 0.17 --hi 0.50 --sky-v 0 --glow-haze 0 --glow-strength 0.18 --glow-px 60

# 02-ember-larches
PRE="unsharp=lx=13:ly=11:la=1.0,unsharp=lx=13:ly=11:la=0.8" CRF=18 \
  ./render.sh 317874_medium.mp4 1920 1200 larches.mp4 \
  --gamma 1.45 --lo 0.16 --hi 0.42 --ember-sat 0.5 --ember-boost 1.0
```

Then re-encode to HEVC: `ffmpeg -i in.mp4 -c:v libx265 -preset slow -crf 20 (ridge) or -crf 25 (larches) -pix_fmt yuv420p -tag:v hvc1 -an out.mp4`.

`still.png` (a frame of the ridge loop) is what the lock screen shows; it
lives outside `backgrounds/` so it never joins the wallpaper cycle.

## Fonts

Doto and Space Mono (SIL Open Font License) ship inside the plugins that use
them. Runes use the system's Noto Sans Runic.

## Notes

- The bar pet (`balazsorban44.navbar-wolf`) is installed but not enabled in
  the Varg profile.
- Lock Explorer needed a local patch to render any custom lock design in this
  Omarchy build (`omarchy plugin update` would undo it; the patch and an
  upstream bug report are kept with the design docs).

## Pointer and text selection

These two are installed by hand and stay when you switch themes:

- **Pointer:** the `varg-runes` cursor theme turns the arrow and the link hand
  into the rune ᛒ. Everything else comes from Adwaita. Redraw it with
  `cursors/make_cursor_theme.py cursors` (needs Pillow and Noto Sans Runic).
- **Text selection in browsers:** `browser/ember-selection` is an unpacked
  extension with one user style. Sites that set their own selection keep it.

The rings and the fire are the `balazsorban44.rune-cursor` plugin, which is only
on in the Varg profile. Its entry in `shell.json` takes `scale` (0.4 to 1.5),
`idleFade` (seconds, 0 = never) and `fire` (true or false).

## Uninstall

Order matters: the hook must not run with Varg's profile missing while Varg is
applied.

1. Switch to another theme (`omarchy theme set ulf`).
2. Remove the hook: `~/.config/omarchy/hooks/theme-set.d/05-shell-profile`.
3. Then remove `~/.config/omarchy/shell-profiles/`, the `balazsorban44.varg-*`
   and `balazsorban44.rune-cursor` plugins, `lock-designs/Varg.qml`, and this theme directory.
