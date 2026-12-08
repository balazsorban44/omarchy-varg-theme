# Varg: a neo-viking Omarchy theme (design)

Status: draft for approval · 2026-11-29 · machine: Omarchy 4.5.0 (Quickshell shell, Hyprland), one 1920×1200 laptop panel (eDP-1, scale 1)

## Intent

A second dark theme next to the user's current **Ulf** theme. It is futuristic Norse: runes, pine and spruce forest, fog. It also borrows **Nothing OS** design language (dot-matrix type, square monochrome surfaces, one red "live" accent, glyph lights), with dithering as the texture. It keeps Ulf's palette: warm near-black with an ember-orange accent.

The overriding constraint: **switching back to Ulf must look exactly like today.** Nothing from Varg leaks into Ulf or any other theme.

The name "Varg" (Old Norse for wolf) is a proposal and easy to rename. Ulf already means wolf, so Varg is its wilder sibling.

## Goals

1. **Live wallpaper.** A realistic forest-and-fog video loop, heavily processed into a 4-color ember dither. Theme-scoped.
2. **Centered bar, "Monolith".** One square black slab in the middle of the top bar holding everything. Two **wings** slide out of the slab on hover with the less-used widgets. Nothing sits at the screen edges.
3. **Wolf.** The Navbar Cat dog becomes a wolf, twice the dog's current on-screen size, with the same behaviours.
4. **Lock screen "Field log" (L2).**
5. **Glyph lights "Slab glyphs" (G2).**
6. **Notifications and OSD "Drop from the slab" (N).**
7. **Isolation.** A per-theme profile mechanism so Varg's bar, plugins and lock design apply only while Varg is active.

## Non-goals

- No light variant.
- No global font change. `omarchy font set` stays untouched, and theme fonts load inside the plugins.
- No changes to the Ulf or Ulf Light theme directories, the existing Navbar Cat plugin, or anything under `/usr/share/omarchy/`.
- No app-level restyling beyond what the palette already drives (terminals, btop, neovim and so on reuse Ulf's colors).

## Anti-goals (would count as failure even if it "works")

- Any visible difference on Ulf after a round trip Ulf → Varg → Ulf: bar layout, widgets, dog, Borealis, lock design, borders, wallpaper.
- Bar edits made while on Ulf getting lost or overwritten by Varg, or the reverse.
- A wallpaper that shimmers or flickers (temporal dither noise), or a visible loop seam.
- Ember used everywhere. It is reserved for the one thing that is live or needs attention.
- Rounded "bubble" widgets. Everything is square-cornered.

## Constraints and findings

- **Theme-scoped already:** `colors.toml`, the theme's `hyprland.lua` (borders and decoration; Omarchy reloads Hyprland on every switch, so nothing persists), `shell.toml` (bar, popup, notification, lock and menu surface tokens), and `backgrounds/`. The wallpaper engine (OWE) plays video backgrounds natively.
- **Not theme-scoped:** `~/.config/omarchy/shell.json` holds the bar layout, the plugin list (Navbar Cat, Borealis, Lock Explorer with its `design`) and `disabledPlugins`. It hot-reloads on save, with no deep-merge. This is the leak risk the profile mechanism solves.
- Ulf is a git-cloned theme (it has `.git`), so `.lua` and terminal configs from it are not staged. Varg is user-written (no `.git`), so it may ship `hyprland.lua` freely.
- Theme-set hooks run from `~/.config/omarchy/hooks/theme-set.d/` with the new theme slug as `$1`. Two exist (`10-owe-sync`, `10-vicinae`) and must keep working.
- Fonts: Noto Sans Runic is installed. **Doto** (OFL, dot-matrix) and **Space Mono** (OFL) get bundled in the plugins that use them. Ndot isn't redistributable, so it isn't used.

## Palette

Ulf's `colors.toml` is copied unchanged as the base. Key values:

| Role | Color |
|---|---|
| Background | `#0d0b09` |
| Deepest | `#050403` |
| Surface line / border | `#2f2722` |
| Muted text | `#827c77` |
| Foreground | `#d7d3d0` |
| Accent | ember `#ff5a36` |
| Deep ember | `#dc4506` |
| Amber | `#ffb000` (reserved for "checking", e.g. lock auth) |

## Approaches considered

### Isolation

1. **Per-theme shell profiles swapped by a theme-set hook (chosen).** On every switch, save the live `shell.json` into the outgoing theme's profile, then load the incoming theme's profile. Themes without their own profile share a `default` profile, which is today's `shell.json` byte-for-byte. This works for every shell-level difference (layout, plugins, lock design) and is easy to reason about.
2. Make Varg's plugins check the active theme and hide themselves elsewhere. Rejected: the Ulf bar layout still couldn't differ, and every plugin would carry theme logic.
3. Fork everything into the theme directory. Not possible: the bar layout lives only in `shell.json`.

### Wallpaper

1. **Realistic stock footage, ember-dithered offline into a video file (chosen).** The user wanted "highly realistic", then a heavy treatment: near-black, grey and orange, dithered.
2. A procedural GPU shader (dithered pines and fog drawn live). Rejected: not realistic, and it would add an always-on plugin that needs disabling on other themes.
3. A plain 4K video with only a color grade. Rejected by the user in favor of the heavy dither treatment.

### Bar

Directions explored in mockups: A Monolith slab, B Glyph rail, C Longship hull. **The user chose A.** For the drawer, wings and a drop-down tablet were explored. **The user chose wings.**

## Design

### 1. Theme directory `~/.config/omarchy/themes/varg/`

- `colors.toml`: Ulf's values.
- `hyprland.lua`: active border solid ember `#ff5a36`, inactive `#2f2722`, `rounding = 0`. Gaps and other values are left at Ulf/Omarchy defaults unless they clash with the square look (builder's call).
- `shell.toml`, generated from Omarchy's template with these changes:
  - every popup, menu, notification and lock border uses the solid `#2f2722` border
  - ember only for critical and selected states
  - bar `background-alpha = 0`, so the full-width bar is invisible and only the slab shows
  - `[bar] size-horizontal` sized to fit the slab and the 2× wolf (builder measures)
- Other app color files (btop, neovim, terminals, mako, walker, swayosd and so on) are copied from Ulf, because the palette is the same. For terminals and `.lua` files in a git-cloned theme, Omarchy regenerates them from `colors.toml`; Varg may ship its own.
- `backgrounds/`: the dithered videos only (section 7).
- `still.png`: one dithered frame, kept **outside** `backgrounds/` so it never joins the `bg next` cycle or gets picked as the default wallpaper. The lock design uses it.
- Note: `rounding` is already 0 in the user's `~/.config/hypr/looknfeel.lua`, so Varg only needs the border colors.
- `tools/`: the dither scripts, for reproducibility.
- `README.md` lists the footage credits (Pixabay licence, no attribution required) and the fonts (OFL).

### 2. Per-theme shell profiles

- **What a profile covers (my call):** only the theme-shaped keys of `shell.json`: `bar`, `plugins`, `disabledPlugins` and `cloneSourceRestores`. Everything else (`idle`, `version`, and any keys future Omarchy migrations add) stays shared and is never touched by the hook, so changing the idle timeout on Ulf also applies on Varg, and a stale profile can't bring back an old schema. The hook therefore merges those four keys with `jq` instead of copying whole files.
- Profiles live in `~/.config/omarchy/shell-profiles/`:
  - `default.json` is created once from today's `shell.json` (those four keys, exactly as they are today).
  - `varg.json` is the Varg layout.
  - A theme gets its own profile only if `<slug>.json` exists. Every other theme uses `default.json`.
- The hook is `~/.config/omarchy/hooks/theme-set.d/05-shell-profile`. It runs before the others so the bar is right first.
  - The last applied profile is tracked in `~/.local/state/omarchy/shell-profile`.
  - On switch: copy the live `shell.json` over the last applied profile, which preserves edits made in that theme. Then, if the incoming profile differs, write it to `shell.json` atomically (temp file, then rename) and record it as applied.
  - Switching between two themes that both use `default` is a no-op.
- **Plugin set:** the `default` profile keeps Navbar Cat (dog), Borealis and Lock Explorer `design: weather`. The `varg` profile drops the dog, adds the wolf plugin, selects the Varg bar with `bar.id`, and sets Lock Explorer to `my-varg`. Whether Borealis stays in Varg is the builder's call (it is an on-demand overlay, harmless).
- **Verified from the shell source:** removing a plugin from `shell.json` unloads it live, `keepLoaded` included (`shell.qml:1021-1034`, `:1345-1353`). No shell restart is needed.
- **Timing:** theme-set hooks run last, after the wallpaper, palette and Hyprland have switched, so the old theme's bar shows over the new wallpaper for about a second before the profile swaps. This is accepted (see "Decisions from review").
- **Safety:**
  - Before the first run, back up `shell.json` with a timestamp.
  - If a profile file is unreadable or not valid JSON, leave `shell.json` alone and notify.
  - Never delete a profile.

### 3. Bar: the Monolith slab (new plugin `balazsorban44.varg-bar`, a full bar)

**Architecture (my call, from the review):** a full-bar plugin (`kinds: ["bar"]`, selected with `bar.id` in the Varg profile), not a bar-widget. The shell hands a full-bar plugin the built-in widget components (`PluginBarWidgetRegistryApi.qml:3-5`), so the wings can mount the real built-in widgets (agents, Tailscale, Bluetooth, tray and so on) and restyle around them. Their panels then open exactly as they do today. The plugin also implements `summonBarWidget` and `panelWidgetIdAt`, so the panel hotkeys (Super+Ctrl+A/B/D/N/P, Super+Ctrl+Alt+D/E, Super+Ctrl+1..9) keep working on Varg. A plain bar-widget in an otherwise empty layout would break all of those hotkeys (`shell.qml:1196-1201`, `Bar.qml:938-961`).

**Slab (always visible),** left to right:
- `ᛟ` opens the Omarchy menu (left click) or a terminal (right click), mirroring `omarchy.menu`.
- **Workspaces as Elder Futhark runes,** one rune per workspace number: ᚠ ᚢ ᚦ ᚨ ᚱ ᚲ ᚷ ᚹ ᚺ ᚾ. Inactive ones are muted. The active one is ember, with a 3 px ember square below it. Occupied but inactive ones are foreground color. Clicking focuses that workspace.
- A thin separator.
- **Clock** in Doto, `HH:mm`. Left click opens the existing clock/calendar popup.
- A thin separator.
- **Meters** made of 3 px square dots:
  - `VOL`: 8 dots, scroll to change volume, click opens the audio panel
  - `NET`: 4 dots for signal strength, click opens the network panel
  - `BAT`: 10 dots, click opens the power panel
- **Live dot:** a 5 px ember circle, shown only when something needs attention: unread notifications, available updates, screen recording, or a low battery. Click opens the matching panel, or notifications.

**Wings:** hovering the slab slides out a left and a right wing from its edges. They retract shortly after the pointer leaves. Wings use the same slab surface with no border between slab and wing. Each item is a small framed label in uppercase Space Mono, like `AGT 42%`, `TS ON`, `UPD 12`. Clicking an item opens the same panel that widget opens today. Items that need attention (updates, recording) get an ember frame and text, and those show the live dot even when the wings are closed.
- **Left wing:** agents, Tailscale, herdr, flux, keyboard minimap.
- **Right wing:** tray apps (icons tinted to one tone), Bluetooth, keyboard layout, weather, elsewhen (world clocks), system update, indicators (DND, night light and so on), monitor/brightness.

The slab's own items (menu, workspaces, clock, meters) are also wired to the built-in widgets' panels through the same mechanism. If restyling a built-in widget to the framed-label look turns out to be impossible without cloning it, clone it (`omarchy plugin clone`) and list the clone only in the Varg profile. If the full-bar approach fails outright, check back with the user before falling back to always-visible wings.

**Style:**
- `#0d0b09` fill, 1 px `#2f2722` border, square corners.
- About 30 px tall at font base-size 12.
- 14–16 px gaps between groups.
- No shadows or blur.
- Motion follows Omarchy's plugin rules (`Style.duration`, ease-out, about 180 ms in, 120 ms out).

### 4. Glyph lights "Slab glyphs" (G2, part of the slab plugin)

- Two rows of 2 px dashed segments run out horizontally from both sides of the slab, along the bar's centerline. Each side has about 16 segments of 12 px with 3 px gaps. When idle they are dark (`#2f2722`) or hidden (builder's call; prefer hidden when idle so the top edge stays clean).
- Events:
  - **Notification:** an ember chase outward from the slab, played twice.
  - **Critical notification:** the strips stay lit ember until it is dismissed.
  - **Volume or brightness change:** both sides fill symmetrically from the slab outward, in foreground color, proportional to the level. They fade about 1.2 s after the last change.
  - **Progress** (screen recording elapsed time, or a running system update if it can be detected): a slow fill. This is optional and the builder may cut it.
- While the wings are open they cover the inner segments. The glyphs start beyond the wing edge.

### 5. Notifications and OSD "Drop from the slab" (N)

- **Notification cards:**
  - Appear top-center, directly under the slab, stacking downward.
  - About 330 px wide, `#0d0b09`, 1 px `#2f2722` border, square.
  - Header line: app name, plus summary/channel if available, in small uppercase muted text; age at the right.
  - Title in bold foreground; body in `#a8a3a0`.
  - A row of dots at the bottom counts down the timeout.
  - Critical cards get an ember border and ember title.
  - Enter animation: slide down about 14 px with a fade.
- **OSD** (volume and brightness): a small square box at bottom-center with a muted label (`VOL` / `BRT`), a 20×3 grid of 5 px squares filled to the level, and a large Doto number.
- **Implementation:** first, how far `shell.toml` (`[notifications]`, popups) and existing notification settings get. Whatever needs code (position, dot countdown, OSD dot grid) uses **cloned** plugins (`omarchy plugin clone` → `balazsorban44.notifications` / `.osd`). The clones are enabled only in the Varg profile, and the default profile keeps the built-ins.
  - Verified from source: the swap works per profile. `varg.json` lists `omarchy.notifications` and `omarchy.osd` in `disabledPlugins`, and callers of the built-in ids are routed to the clones (`PluginRegistry.qml:171-182`, `:580-583`).
  - Live-test the D-Bus name handover on switch (the new service starts before the old one stops).
  - Notification history doesn't carry across a theme switch. That is acceptable.
  - If the handover misbehaves, keep notifications at `shell.toml` styling and say what was lost.

### 6. Lock screen "Field log" (L2)

New Lock Explorer design file `~/.config/omarchy/lock-designs/Varg.qml` (same mechanism as the existing `System.qml`), selected in the Varg profile only with `design: "my-varg"` (user designs get a `my-` prefix, `Designs.js:78-82`). The lock normally draws the background symlink as an `Image`, which can't show an `.mp4` (`Service.qml:790-800`). So `Varg.qml` loads the theme's `still.png` itself, or plays the video if a QML video element works in the lock (builder's call). Layout:
- **Bottom-left:**
  - a huge Doto clock (about 128 px)
  - below it, four small stat columns with uppercase muted labels and foreground values: battery %, uptime, weather (Oslo), ISO week
- **Top-right:** a faint vertical column of seven runes, one per weekday, in `#2f2722`. Today's rune is ember.
- **Bottom-right:**
  - `user · LOCKED` in small uppercase
  - the password field as a row of square dots that fill foreground as you type, with a blinking ember cursor square
  - wrong password turns the border and dots `#dc4506`
  - authenticating uses amber
- Light darkening behind the text so it stays readable over the wallpaper.

### 7. Wallpaper

**Pipeline** (built and proven during design; lives in `themes/varg/tools/`):
1. ffmpeg crops to 16:10 and scales to 1920×1200 (area filter). It applies local-contrast unsharp twice (`lx=13:ly=11:la=1.0`, then `la=0.8`).
2. A seamless loop is made by crossfading the last 3 s into the first 3 s (`xfade`).
3. `dither.py` (numpy, via `uv run`) applies fixed levels per clip (no per-frame auto-levels, which would flicker). Then:
   - a 3-step neutral ramp (`#050403`, `#2f2722`, `#827c77`)
   - orange-hue detection: larches become ember `#ff5a36`, weaker matches become `#dc4506`
   - a 1×1 Bayer 8×8 ordered dither, which is temporally stable on static footage
4. Encode H.264 at CRF 18 (builder checks the yuv420 vs yuv444 chroma trade-off against what OWE decodes, and file size).

**Clips:**
- **Primary: Pixabay 317874** "Fog, Mist, Fogging". Spruce slope with orange larches, 56 s source. Parameters: `--gamma 1.45 --lo 0.16 --hi 0.42 --ember-sat 0.5 --ember-boost 1.0`. The user approved finer pixels, darker overall and less ember on this one.
- **Second: Pixabay 132793** "Coniferous forest". The bottom field is cropped out. The sky is turned to night, with an ember glow dithered behind the treeline, using a static treeline mask and a sky mode in the dither script. In progress.
- Both go in `backgrounds/`, so `omarchy theme bg next` cycles them. Optional extras from the wider search can be added later the same way (top candidates: Pixabay 142695 fir treeline at sunset, Pixabay 40034 night rain fog, Pexels 10550175 layered blue-hour ridges).

### 8. Wolf (new plugin `balazsorban44.navbar-wolf`, forked from Navbar Cat 1.2.0, MIT)

- A copy of the plugin with a new id and name. All behaviours are kept: wander, pounce at the pointer, react to notifications, workspace switches, theme change, charging and music, sleep rhythm, petting, and the right-click menu.
- **New sprite set `wolf`:** all 32 oneko frames redrawn as a wolf. Compared with the dog: pointed upright ears, a longer snout, a bushy low tail, leaner legs, and a fuller ruff. The ink and fill layers match the existing `*-ink.png` / `*-fill.png` scheme, so theme colors apply. The builder may start from `dog32` frames and edit them.
- **Size:** the dog renders at 16 px today (the default at `Cat.qml:71`; no `size` is set in `shell.json`), so the wolf renders at **32 px**. Sprites are authored at 32 px cells, the same as the existing `dog32-*` sheets, so they are pixel-exact.
- **Where it walks:** both sides of the slab, leaping over it when crossing (see "Decisions from review"). Navbar Cat walks the full bar width on an overlay layer, so the leap and input-mask handling are new code in the fork.
- `pounce` stays off, as the dog has it today.
- **Isolation:** enabled only in the Varg profile. The original Navbar Cat with the dog stays in the default profile.

## Verification (definition of done)

1. **Ulf round trip is byte-identical.** Snapshot `shell.json`, the outputs of `hyprctl getoption` for borders/rounding/gaps, `omarchy theme current`, the background symlink target, and a screenshot of the Ulf desktop. Switch to Varg, then back to Ulf, and diff: everything identical, and the screenshot matches apart from the clock and the dog's position.
2. **Edits persist per theme.** Move a widget on Ulf, switch to Varg and back, and the move is still there. Same for Varg.
3. **Varg shows:**
   - the slab centered with wings working
   - the wolf at 2× and no dog
   - the live dithered wallpaper looping with no visible seam
   - the Varg lock design
   - the glyph and notification behaviours (trigger with `notify-send`, including `-u critical`, and with volume keys)
4. `hyprctl configerrors` is clean, and there are no shader or QML errors in `journalctl --user` after the shell reloads.
5. **Other themes** (for example Tokyo Night) use the default profile: same bar as Ulf.

## Left to the builder

- Exact pixel sizes, spacing and gaps, within the look described.
- Which built-in panel-opening mechanism the slab uses (see section 3; check back only if forced to the fallback).
- Encoding settings and file size of the wallpaper videos.
- Whether the glyph strips idle dark or hidden, and whether progress glyphs make the cut.
- Wolf sprite technique (redraw vs edit dog frames).

## Decisions from review

- **Wolf path (user):** the wolf roams the empty bar on both sides and **leaps over the slab** in a short pixel arc when it crosses. When the wings are open it leaps over the whole slab-plus-wings span. It never stands on or blocks the slab's or wings' input regions; its own input mask covers only the sprite.
- **Bar swap lag (my call, unless the user objects):** accept the ~1 s moment where the old bar shows over the new wallpaper during a switch. There is no wrapper command, so the Omarchy theme picker keeps working normally.

## Implementation findings (from the interface map, 2026-11-29)

- **Plugins can't read their `shell.json` settings in this Omarchy build.** `PluginShellApi` has no `shellConfig`. Consequences:
  - Today's lock actually runs the `card` design (not `weather`), and the bar animal runs on its built-in defaults.
  - Ulf must keep exactly that behaviour.
  - The Varg lock design is therefore switched at runtime over IPC (`omarchy-shell lock setDesign`). The hook restores whatever design was running before on leaving Varg.
  - The wolf's defaults (wolf sprite, 32 px, pounce off) are hard-coded in the fork.
- **The Varg bar is a clone of `omarchy.bar`,** restyled, rather than written from scratch. The clone keeps all of the shell's bar contract (panels, popouts, hotkeys). The slab contents are a separate bar-widget in `center`. The wings are the bar's `centerBegin` / `centerEnd` sections.
- **Wing items show the built-in widgets' own icons (and their labels, such as battery %) inside small square frames,** rather than custom text labels like `AGT 42%`. Rewriting every built-in widget as text labels would mean cloning about ten widgets.
- **Glyph strips react to notifications (chase), critical notifications (lit) and volume (fill).** Brightness has no signal the bar can observe, so it only shows in the OSD.
- **The wolf reads the slab's position from `~/.local/state/omarchy/varg/slab.json`,** which the Varg bar writes.
