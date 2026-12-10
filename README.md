# Varg

A neo-viking Omarchy theme: Ulf's ember-on-black palette, Nothing-OS-style
dot-matrix surfaces, Elder Futhark runes, and dithered live forest wallpapers.
Varg (Old Norse: wolf) is [Ulf](https://github.com/balazsorban44/omarchy-ulf-theme)'s
wilder sibling.

![Varg desktop: the fog drifts through the dithered forest, a Braille equalizer runs beside the slab while Spotify plays on a speaker, and hovering the slab slides the wings out with the track and its card](screenshots/desktop.gif)

<sub>Screencast, 960 px GIF. Full resolution: [desktop.mp4](screenshots/desktop.mp4) · [still](screenshots/desktop.png)</sub>

![The full bar with both wings open: the Spotify track in the left wing, the rune slab with clock and dot meters, and the Braille equalizer running out from both ends](screenshots/bar.png)

<sub>The open bar, at 2× with nearest-neighbor scaling so the dots stay sharp.</sub>

![Varg lock screen: dot-matrix clock, stat columns, weekday runes and a dot password field](screenshots/lockscreen.png)

## What's in it

- **Live wallpapers.** Stock forest-and-fog footage processed into a
  four-color ordered dither (near-black, surface brown, grey, ember) at
  1920×1200, looped seamlessly.
- **The Monolith bar.** One square slab in the middle of the top bar: rune
  workspaces, a Doto clock, dot meters for volume, network and battery, and an
  ember live dot. Hovering it slides out two wings with the rest of the bar's
  widgets, whose panels and hotkeys work as usual.
- **Slab glyphs.** Dashed light strips either side of the slab that chase on
  notifications and fill on volume or brightness changes. While Spotify plays,
  they turn into an equalizer: one line of Braille 6-dot cells in muted ember,
  bass by the slab and treble outward, with faint ghost dots and held peaks.
- **Spotify, on any device.** A wing widget with the track and artist from the
  Spotify Web API, so it follows playback on Connect speakers, Chromecast or the
  phone, not only local players. Left click plays or pauses, middle click skips,
  scroll steps through tracks, and right click opens a card with the cover,
  device and progress.
- **Notifications and OSD** that drop from the slab, with a dot countdown and a
  dot-grid level meter.
- **"Field log" lock screen**: dot-matrix clock, battery, uptime, date and
  week, a weekday rune column, and the password field as a row of dots.
- **Isolation.** A per-theme shell profile hook swaps the bar, plugins and
  lock design in and out, so every other theme looks exactly as before.

## Layout

| Path | Installs to | What |
|---|---|---|
| `theme/` | `~/.config/omarchy/themes/varg/` | colors, borders, shell surfaces, wallpapers, lock still, render tools, hook tests |
| `theme/hooks/theme-set.d/05-shell-profile` | `~/.config/omarchy/hooks/theme-set.d/` | per-theme shell profile swap |
| `shell-profiles/varg.json` | `~/.config/omarchy/shell-profiles/` | Varg's bar layout, plugin set and lock design |
| `plugins/balazsorban44.varg-bar` | `~/.config/omarchy/plugins/` | the full-bar plugin (slab and wings) |
| `plugins/balazsorban44.varg-slab` | `~/.config/omarchy/plugins/` | the slab widget, with the Doto and Space Mono fonts |
| `plugins/balazsorban44.varg-notifications` | `~/.config/omarchy/plugins/` | notifications clone |
| `plugins/balazsorban44.varg-osd` | `~/.config/omarchy/plugins/` | OSD clone |
| `plugins/balazsorban44.spotify-now-playing` | `~/.config/omarchy/plugins/` | Spotify now-playing wing widget and the equalizer's data |
| `plugins/balazsorban44.navbar-wolf` | `~/.config/omarchy/plugins/` | bar wolf (installed, not enabled in the profile) |
| `lock-designs/Varg.qml` | `~/.config/omarchy/lock-designs/` | Lock Explorer design `my-varg` |
| `docs/` | | design, plan, and the Lock Explorer patch and bug report |

## Install

Copy the theme rather than cloning it into `themes/`: Omarchy treats a theme
directory with `.git` as a cloned theme and skips its `hyprland.lua`.

```bash
git clone git@github.com:balazsorban44/omarchy-varg-theme.git
cd omarchy-varg-theme

cp -r theme ~/.config/omarchy/themes/varg
cp -r plugins/balazsorban44.* ~/.config/omarchy/plugins/
mkdir -p ~/.config/omarchy/lock-designs ~/.config/omarchy/shell-profiles
cp lock-designs/Varg.qml ~/.config/omarchy/lock-designs/
cp shell-profiles/varg.json ~/.config/omarchy/shell-profiles/
omarchy hook install theme-set theme/hooks/theme-set.d/05-shell-profile

omarchy theme set varg
```

The first switch saves the current `shell.json` keys as
`shell-profiles/default.json`, which every other theme keeps using.

The Spotify widget needs a Spotify developer app whose redirect URIs include
`http://127.0.0.1:19872/login`. It reads the client ID from
[cliamp](https://github.com/bjarneo/cliamp)'s `~/.config/cliamp/config.toml`
(`[spotify].client_id`), or from `SPOTIFY_NP_CLIENT_ID`. Hover the slab and click
the Spotify icon once to sign in. The widget keeps its own token in
`~/.local/state/spotify-now-playing/`, separate from cliamp's. Controls need
Spotify Premium, and the equalizer is synthesized: the audio plays elsewhere, so
there is nothing local to measure. For a keybinding, the widget answers
`omarchy-shell balazsorban44.spotify-now-playing toggleCard` (also `playPause`,
`next` and `previous`).

Requires [Lock Explorer](https://github.com/SirJul1337/omarchy-lock-explorer) for the lock design.
In Omarchy 4.5.0 it needs the local patch in
[`docs/lock-explorer-user-designs.patch`](docs/lock-explorer-user-designs.patch)
to render any user design ([bug report](docs/lock-explorer-bug-report.md)).

## Updating this repo

The live files are the source of truth. Pull them in with:

```bash
tools/sync-from-live.sh
```

It only reads from `~/.config/omarchy`.

Tests for the profile hook: `bash theme/tests/shell-profile.test.sh`.
Tests for the Spotify helper: `python3 -I -B plugins/balazsorban44.spotify-now-playing/test/test_helper.py`.

## Uninstall

See [theme/README.md](theme/README.md#uninstall): switch away from Varg first,
then remove the hook, then the rest.

## Credits

- Wallpapers: Pixabay 132793 and 317874 (Pixabay Content License); details and
  render commands in [theme/README.md](theme/README.md#wallpapers).
- Fonts: Doto and Space Mono (SIL Open Font License), bundled in
  `plugins/balazsorban44.varg-slab/fonts/`. Runes use Noto Sans Runic.
- Screenshots show [btop](https://github.com/aristocratos/btop) and fastfetch
  in kitty, with Spotify playing on a cast speaker.

## License

[MIT](LICENSE) for the code and configuration here. Bundled third-party content
keeps its own terms:

- `plugins/balazsorban44.varg-bar`, `varg-osd` and `varg-notifications` are
  derived from [Omarchy](https://github.com/basecamp/omarchy) (MIT); see the
  LICENSE in each plugin.
- `plugins/balazsorban44.navbar-wolf` has its own LICENSE; its oneko sprites
  are public domain (see `vendor/oneko/PROVENANCE.md`).
- The fonts are under the SIL Open Font License, and the wallpapers are edits
  of Pixabay footage under the Pixabay Content License (see Credits).
