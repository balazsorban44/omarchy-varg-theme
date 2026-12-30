# Varg

A neo-viking Omarchy theme: ember on black, dot-matrix surfaces, Elder Futhark
runes and dithered live forest wallpapers. The wilder sibling of
[Ulf](https://github.com/balazsorban44/omarchy-ulf-theme).

![Varg desktop](screenshots/desktop.gif)

![The open bar](screenshots/bar.png)

![Varg lock screen](screenshots/lockscreen.png)

## Features

- **Live wallpapers**: forest and fog footage in a four-color ordered dither.
- **Monolith bar**: a single slab with rune workspaces, a dot-matrix clock and
  dot meters. Hover it to slide out the rest of the bar.
- **Slab glyphs**: light strips beside the slab that react to notifications,
  volume and brightness. While Spotify plays they show a Braille-dot equalizer.
- **Spotify on any device**: the current track, including playback on Connect
  speakers, Chromecast or your phone. Click to play or pause, scroll to skip,
  right-click for the cover card.
- **Notifications and OSD** that drop from the slab.
- **Lock screen** with a dot-matrix clock, stats and weekday runes.
- **Rune cursor**: the pointer is the rune ᛒ inside two turning rings of runes.
  Click and the rings close in; hold for a second and it burns.
- **Desktop wolf**: the small wolf of balazsorban.com on the bottom edge of the
  screen. It follows the pointer, howls on a left click and sleeps when left alone.
- **Ember text selection** in terminals, GTK apps and browsers.
- **Isolated**: switching to another theme restores your normal bar and lock.

## Android

[`android/`](android/README.md) carries Varg to a Pixel. It is one small app with:

- the forest as a live wallpaper on the lock and home screens, with tilt parallax;
- a board widget for now playing, an Oura body log and live departures;
- a rune icon pack.

![Varg Android lock and home screens](screenshots/android.png)

![Screen recording: now playing song change](screenshots/android.webp)

## Install

Copy the theme into place; don't clone it there. Omarchy skips `hyprland.lua`
for theme directories that contain `.git`.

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

**Pointer:** the rings come with the plugin, which reads clicks from
`/dev/input`, so your user must be in the `input` group. For the rune in the middle, install
the cursor theme and add `hl.env("XCURSOR_THEME", "varg-runes")` to
`~/.config/hypr/looknfeel.lua`:

```bash
mkdir -p ~/.local/share/icons
cp -r cursors/varg-runes ~/.local/share/icons/
hyprctl setcursor varg-runes 24
```

**Wolf:** run `omarchy plugin enable balazsorban44.wolf`, and for the howl add
this to `~/.config/hypr/bindings.lua`:

```lua
hl.bind("mouse:272", hl.dsp.global("wolf:howl"), { non_consuming = true })
```

**Text selection:** terminals follow the theme. For GTK apps, copy
`theme/gtk.css` to `~/.config/gtk-3.0/` and `~/.config/gtk-4.0/`. For Chromium
browsers, load `browser/ember-selection` as an unpacked extension.

The lock screen needs [Lock Explorer](https://github.com/SirJul1337/omarchy-lock-explorer).
On Omarchy 4.5.0 it also needs [this patch](docs/lock-explorer-user-designs.patch).

**Spotify:** you need a Spotify developer app with the redirect URI
`http://127.0.0.1:19872/login`. The widget reads its client ID from
[cliamp](https://github.com/bjarneo/cliamp)'s config or from
`SPOTIFY_NP_CLIENT_ID`. Hover the bar and click the Spotify icon to sign in.
Playback controls need Premium.

To remove the theme, see [theme/README.md](theme/README.md#uninstall).

## Development

The live files in `~/.config/omarchy` are the source of truth. Run
`tools/sync-from-live.sh` to copy them into this repo.

## Credits and license

[MIT](LICENSE), except:

- `varg-bar`, `varg-osd` and `varg-notifications` are derived from
  [Omarchy](https://github.com/basecamp/omarchy) (MIT). See the LICENSE in each
  plugin.
- `navbar-wolf` has its own LICENSE. Its oneko sprites are public domain.
- Fonts: Doto and Space Mono (SIL Open Font License). Runes use Noto Sans Runic.
- Wallpapers: edits of Pixabay footage 132793 and 317874 (Pixabay Content
  License). [Details](theme/README.md#wallpapers).
