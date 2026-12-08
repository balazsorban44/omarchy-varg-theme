# Varg Theme Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship the Varg Omarchy theme. It has a dithered live wallpaper, a Monolith slab bar with hover wings and glyph strips, notifications that drop from the slab, the Field-log lock, and a 32 px wolf. Everything is isolated so that switching back to Ulf is pixel-identical to today.

**Architecture:**
- A user-written theme directory carries everything Omarchy already scopes per theme: colors, Hyprland borders, `shell.toml` and wallpapers.
- A theme-set hook swaps four keys of `shell.json` (`bar`, `plugins`, `disabledPlugins`, `cloneSourceRestores`) between per-theme profiles. It also switches the lock design over IPC.
- Varg-only shell code lives in user plugins that only the Varg profile references:
  - a clone of `omarchy.bar`
  - a slab-core bar-widget
  - notifications and OSD clones
  - a wolf fork of Navbar Cat

**Tech Stack:** Bash plus `jq` (hook and tests), Quickshell QML (Omarchy shell 4.0.0.alpha, the API under `/usr/share/omarchy/shell`), Python 3 plus numpy/Pillow via `uv run` (wallpaper and sprite tools), ffmpeg.

**Spec:** `docs/2026-11-29-varg-theme-design.md` (in this session folder). Read it alongside this plan.

## Global Constraints

- Never modify `/usr/share/omarchy/**`, `~/.config/omarchy/themes/ulf*`, `~/.config/omarchy/plugins/io.github.tallsam.navbar-cat/**`, or `~/.config/omarchy/plugins/io.github.sirjul1337.lock-explorer/**`.
- Never read any `.env` file.
- Never use the Claude in-app browser. To show the user something, use `xdg-open`.
- `~/.config/omarchy/themes/varg/` must never contain `.git`. A `.git` folder makes Omarchy treat the theme as cloned and drop its `.lua`.
- Every new plugin id starts with `balazsorban44.`. Manifests use `schemaVersion: 1` and must pass `omarchy plugin validate <dir>`, which rejects symlinks.
- Palette, verbatim:
  - `#050403` deepest
  - `#0d0b09` bg
  - `#2f2722` line
  - `#473d39` dim
  - `#827c77` muted
  - `#a8a3a0` body
  - `#d7d3d0` fg
  - `#ff5a36` ember
  - `#dc4506` deep ember
  - `#ffb000` amber (authenticating only)
  - `#854a00` brown (glow tail)
- Fonts:
  - Doto (OFL) and Space Mono (OFL), bundled inside the plugins that use them and loaded with `FontLoader`
  - Noto Sans Runic from the system
  - No `omarchy font set`
- Motion: `Style.duration(ms)`, ease-out, about 180 ms in and 120 ms out, never scale from 0.
- Untrusted text goes into `Text.PlainText`. This includes notification bodies, app names and tray titles.
- Every Omarchy command that writes `shell.json` as a side effect (`plugin clone`, `plugin enable`) runs inside a "backup → run → restore" bracket (Task 1's `with-shell-json-restore`). The live `shell.json` must stay byte-identical to the baseline until Task 10 switches themes.
- No git commits. `~/.config/omarchy` is not a repo. Each task ends with a verification step instead.

## Review Focus

1. **Two theme switches in quick succession.** Omarchy runs hooks detached, and an older batch can still be running. Expected: profiles never get crossed, and the last theme wins. Covered by a `flock` in the hook (Task 3, test `test_concurrent_switches`).
2. **`shell.json` invalid or missing when the hook runs.** Expected: the hook leaves the file untouched, notifies, and exits 0 (Task 3, `test_invalid_json_untouched`).
3. **A user drags a widget on the Varg bar, then switches to Ulf and back.** Expected: the drag survives on Varg and never appears on Ulf (Task 3, `test_edits_persist_per_theme`, plus the Task 10 live check).
4. **An external monitor is plugged in while on Varg.** Expected: each screen gets its own slab. The wolf stays on one screen. Nothing crashes (Task 6 step "second screen").
5. **Locking while on Varg with a video wallpaper.** Expected: the lock shows `still.png`, not black and not the Ulf wallpaper (Task 5, lock preview check).

---

### Task 1: Baseline snapshot and safety tooling

**Files:**
- Create: `~/.config/omarchy/themes/varg/tools/snapshot.sh`
- Create: `~/.config/omarchy/themes/varg/tools/with-shell-json-restore`
- Create: `~/.local/state/omarchy/varg-baseline/` (snapshot output) and `~/.config/omarchy/shell.json.bak.varg-<epoch>`

**Interfaces:**
- Produces: `snapshot.sh <outdir>` writes these files:
  - `shell.json`
  - `shell.sha256`
  - `hypr.txt`: `hyprctl getoption` for `general:col.active_border`, `general:col.inactive_border`, `decoration:rounding`, `general:gaps_in`, `general:gaps_out`
  - `theme.txt`
  - `background.txt`: `readlink -f ~/.local/state/omarchy/current/background`
  - `lock-design.txt`: `omarchy-shell lock design`
  - `plugins.json`: `omarchy-shell shell listPlugins`, filtered to `id`, `enabled` and `active`
  - `screen.png`: `grim`
- Produces: `with-shell-json-restore <cmd...>` copies `shell.json` aside, runs the command, then restores the copy byte-for-byte and verifies the sha256.

- [ ] **Step 1:** Run `cp ~/.config/omarchy/shell.json ~/.config/omarchy/shell.json.bak.varg-$(date +%s)`.
- [ ] **Step 2:** Write `snapshot.sh` and `with-shell-json-restore` (bash, `set -euo pipefail`).
- [ ] **Step 3:** Verify. Run `tools/snapshot.sh ~/.local/state/omarchy/varg-baseline`. Expected: every file listed above exists, and `lock-design.txt` contains `card`.
- [ ] **Step 4:** Verify. Run `tools/with-shell-json-restore bash -c 'echo "{}" > ~/.config/omarchy/shell.json'`, then `sha256sum -c ~/.local/state/omarchy/varg-baseline/shell.sha256`. Expected: `OK`.

### Task 2: Theme directory with wallpapers

**Files:**
- Create in `~/.config/omarchy/themes/varg/`:
  - `colors.toml` (a copy of Ulf's)
  - `hyprland.lua`
  - `shell.toml`
  - `btop.theme`, `neovim.lua`, `icons.theme`, `chromium.theme`, `mako.ini`, `walker.css`, `swayosd.css`, `vencord.theme.css`, `warp.yaml`, `zellij.kdl`, `gtk.css` (copied from `themes/ulf`)
  - `backgrounds/01-ember-ridge.mp4`, `backgrounds/02-ember-larches.mp4`
  - `still.png`
  - `tools/dither.py`, `tools/dither_sky.py`, `tools/treeline.py`, `tools/render.sh`, `tools/render_sky.sh`, `tools/still.sh`, `tools/still_sky.sh`, and `tools/treeline.npy` (from the scratchpad `tools/` and `work/`)
  - `README.md`

**Interfaces:**
- Produces: theme slug `varg`, and `still.png` at the theme root, staged by Omarchy to `~/.local/state/omarchy/current/theme/still.png`. Task 5 consumes it.

- [ ] **Step 1:** Write `hyprland.lua` with active border `#ff5a36` and inactive `#2f2722`. Copy the shape of `/usr/share/omarchy/themes/lumon/hyprland.lua` and change only the colors.
- [ ] **Step 2:** Generate `shell.toml`. Render Omarchy's template (`/usr/share/omarchy/default/themed/shell.toml.tpl`) by hand with the Ulf colors, then apply these overrides:
  - `[bar] background-alpha = 0.0`
  - `[bar] size-horizontal = 40`
  - every `border` set to `"#2f2722"`
  - `[notifications] border = "#2f2722"`
  - `[lock] border-active = "#ffb000"`
  - `[lock] border-error = "#dc4506"`
- [ ] **Step 3:** Re-encode the wallpapers.
  - Inputs: `work/forest-1920.mp4` and `work/ember-1920.mp4`, from the scratchpad.
  - Encode with `-c:v libx265 -preset slow -crf 20 -pix_fmt yuv420p -tag:v hvc1`.
  - Target: each file 120 MB or less.
  - If one is over, raise the CRF in steps of 2 up to 26. Never go below the 1:1 dither resolution.
  - Write the results to `backgrounds/01-ember-ridge.mp4` and `backgrounds/02-ember-larches.mp4`.
- [ ] **Step 4:** Write `still.png`: frame 8 s of `01-ember-ridge.mp4` (`ffmpeg -ss 8 -frames:v 1`).
- [ ] **Step 5:** Write `README.md` with these credits:
  - Pixabay 132793 and 317874, under the Pixabay Content License
  - Doto and Space Mono, under OFL
  - the dither pipeline, with each clip's exact command (from spec §7 and the fork's report: the ridge clip uses `CROP="crop=2120:1325:220:0" … --treeline tools/treeline.npy --gamma 1.45 --lo 0.17 --hi 0.50 --sky-v 0 --glow-haze 0 --glow-strength 0.18 --glow-px 60`)
- [ ] **Step 6:** Verify. Run `omarchy theme set varg`, then:
  - `owe status` shows a playing video
  - `owe render-status` reports no decode error
  - `hyprctl getoption general:col.active_border` contains `ff5a36`
  - `hyprctl configerrors` is empty

  If HEVC fails to decode, re-encode as H.264 (`libx264 -crf 18 -tune animation`) and repeat.
- [ ] **Step 7:** Verify. Run `omarchy theme set ulf`, then `tools/snapshot.sh /tmp/varg-t2 && diff -r <(cd ~/.local/state/omarchy/varg-baseline; cat shell.sha256 hypr.txt theme.txt background.txt lock-design.txt plugins.json) <(cd /tmp/varg-t2; cat shell.sha256 hypr.txt theme.txt background.txt lock-design.txt plugins.json)`. Expected: no diff.

### Task 3: Per-theme shell profile hook

**Files:**
- Create: `~/.config/omarchy/themes/varg/hooks/theme-set.d/05-shell-profile`
- Create: `~/.config/omarchy/themes/varg/tests/shell-profile.test.sh`
- Create: `~/.config/omarchy/shell-profiles/default.json` (later Task 9 adds `varg.json`)
- Install: `omarchy hook install theme-set ~/.config/omarchy/themes/varg/hooks/theme-set.d/05-shell-profile`

**Interfaces:**
- Produces:
  - the hook, invoked as `bash 05-shell-profile <theme-slug>`
  - environment overrides for tests: `VARG_SHELL_JSON` (default `~/.config/omarchy/shell.json`), `VARG_PROFILES_DIR` (default `~/.config/omarchy/shell-profiles`), `VARG_STATE_FILE` (default `~/.local/state/omarchy/shell-profile`), `VARG_LOCK_CMD` (default `omarchy-shell -q lock`), `VARG_NOTIFY_CMD` (default `omarchy-notification-send`)
  - profile keys: exactly `bar`, `plugins`, `disabledPlugins` and `cloneSourceRestores`. A key absent from a profile is deleted from `shell.json`.
- Produces: the lock state file `~/.local/state/omarchy/shell-profile.lock-design`, which holds the runtime design saved on entering a profile that sets `x-lockDesign`.

**Algorithm:**
- Profile selection: `<slug>.json` if it exists, otherwise `default.json`.
- The extra key `x-lockDesign` in a profile file is not written to `shell.json`.

```
flock 9 on "$VARG_STATE_FILE.flock"
valid_json(shell.json) or { notify; exit 0 }
prev=$(cat state || echo default); next=<slug>.json exists ? slug : default
extract 4 keys from shell.json -> write into $prev.json (preserve its x-lockDesign)
[ prev == next ] && exit 0
if next has x-lockDesign:  if prev has none: save $(lock design) to state.lock-design; lock setDesign <x-lockDesign>
elif prev has x-lockDesign: lock setDesign $(cat state.lock-design)
sleep 0.5   # let the lock plugin's inline write land before ours
merged = shell.json minus 4 keys, plus next's 4 keys (jq), key order preserved as in next profile
write merged to shell.json.tmp; mv -f; echo next > state
```

- [ ] **Step 1: Write the failing tests** in `shell-profile.test.sh`. It is plain bash with fixtures in `mktemp -d`, and `VARG_LOCK_CMD` / `VARG_NOTIFY_CMD` point at stub scripts that log their arguments.
  - `test_default_to_default_noop`: switching between `tokyo-night` and `ulf` (both use default) leaves the `shell.json` sha unchanged.
  - `test_roundtrip_byte_identical`:
    1. Write the fixture `shell.json` (a copy of the real one) and `default.json` = its 4 keys.
    2. Write `varg.json` with a different `bar` and `x-lockDesign: "my-varg"`.
    3. Run hook `varg`, then hook `ulf`.
    4. Expected: the sha equals the original.
  - `test_varg_applies_keys`: after hook `varg`, `jq .bar` equals the varg profile's `.bar`, `idle` is unchanged, and `x-lockDesign` is absent from `shell.json`.
  - `test_lock_design_switch`: the stub's current design prints `card`.
    - On `varg`, the stub log contains `setDesign my-varg`.
    - On `ulf` afterwards, the log contains `setDesign card`.
  - `test_edits_persist_per_theme`:
    1. On ulf, edit `shell.json` `.bar.position="bottom"`.
    2. Run hook `varg`, then hook `ulf`.
    3. Expected: `.bar.position == "bottom"` and `default.json` has it.
    4. Do the same edit on varg and check it lands in `varg.json` only.
  - `test_invalid_json_untouched`: with `shell.json` = `{bad`, run hook `varg`. Expected: the file is still `{bad`, notify was called, and the exit code is 0.
  - `test_concurrent_switches`: start hook `varg` and hook `ulf` in the background together, then `wait`. Expected: `shell.json` equals exactly one profile's keys, and the state file names that profile.
- [ ] **Step 2:** Run `bash tests/shell-profile.test.sh`. Expected: every test FAILS (the hook doesn't exist yet).
- [ ] **Step 3:** Implement the hook per the algorithm (`jq`, `flock`, atomic `mv`).
- [ ] **Step 4:** Run the tests. Expected: all PASS.
- [ ] **Step 5:** Create the real `default.json`: `jq '{bar,plugins,disabledPlugins,cloneSourceRestores} | with_entries(select(.value!=null))' ~/.config/omarchy/shell.json`. Then install the hook.
- [ ] **Step 6:** Verify live, with no `varg.json` yet:
  1. Run `omarchy theme set varg`, then `omarchy theme set ulf`.
  2. `sha256sum -c baseline/shell.sha256` → OK.
  3. `cat ~/.local/state/omarchy/shell-profile` → `default`.

### Task 4: Slab-core bar-widget (`balazsorban44.varg-slab`)

**Files:**
- Create: `~/.config/omarchy/plugins/balazsorban44.varg-slab/{manifest.json, Slab.qml, RuneWorkspaces.qml, DotMeter.qml, fonts/Doto-Black.ttf, fonts/SpaceMono-Regular.ttf, fonts/OFL.txt}`

**Interfaces:**
- Consumes: the widget props `bar`, `moduleName`, `settings`, `fixedEdge` (injected by the bar, per Bar.qml `WidgetHost.injectProps` 2830-2840).
- Produces:
  - manifest: `kinds: ["bar-widget"]`, `entryPoints.barWidget: "Slab.qml"`, `barWidget.defaultSection: "center"`
  - the root `Item` exposes `property bool live` (true when there are unread notifications, updates are available, the screen is recording, or battery is at most 10%)
  - the root also exposes `property rect slabRect` in window coordinates. Task 6 reads both.
- Content and behaviour per spec §3 "Slab":
  - `ᛟ` → `bar.shell.toggle("omarchy.menu")`; right click → `bar.run("omarchy-launch-terminal")`
  - workspace runes `ᚠ ᚢ ᚦ ᚨ ᚱ ᚲ ᚷ ᚹ ᚺ ᚾ` for workspaces 1–10:
    - data source: `Hyprland.workspaces.values` / `monitor.activeWorkspace.id`, with the same monitor lookup and `rawEvent` refresh as `plugins/bar/widgets/Workspaces.qml:19-23, 196-213`
    - a click runs the same dispatch expression as `Workspaces.qml:102-111`
    - show only workspaces that are occupied or active, plus 1–5 always
  - Doto clock `HH:mm`, updated each minute. Click → `bar.shell.summon("omarchy.clock")`.
  - meters, 3 px squares with a 2 px gap; summon panels with `bar.shell.summon(...)`:
    - VOL, 8 dots: `Pipewire.defaultAudioSink.audio.volume` (with a `PwObjectTracker`); scroll ±5% via `bar.run("omarchy-audio-output-volume raise|lower")`; click summons `omarchy.audio`
    - NET, 4 dots: `Networking` wifi `signalStrength` (0..1, rounded up to 4); click summons `omarchy.network`
    - BAT, 10 dots: `UPower.displayDevice.percentage`; click summons `omarchy.power`
  - live dot (5 px ember circle) sources:
    - FileView watching `~/.local/state/omarchy/notifications/live.json` (non-empty array)
    - `omarchy-update-available` every 6 h, plus a refresh on the `omarchy.system-update` IPC
    - `omarchy-capture-screenrecording --status` polled every 2 s only while the slab is visible
    - battery at 10% or below and discharging
- Sizes: slab height 30 px; groups separated by a 1×14 px `#2f2722` rule with 16 px gaps; runes 14 px; clock 22 px.

- [ ] **Step 1:** Download Doto and Space Mono from the google/fonts GitHub repo (`ofl/doto`, `ofl/spacemono`). Before downloading, tell the user the file names, the source and the approximate size, and wait for their OK.
- [ ] **Step 2:** Write the plugin. Run `omarchy plugin validate ~/.config/omarchy/plugins/balazsorban44.varg-slab`. Expected: valid.
- [ ] **Step 3:** Verify in isolation without touching the live config:
  1. `omarchy-shell shell rescanPlugins`.
  2. `with-shell-json-restore omarchy bar move balazsorban44.varg-slab --section center`. This puts the widget on the live Ulf bar temporarily. Take a screenshot (`grim -g "0,0 1920 60"`) while it's there.
  3. When the restore runs, `sha256sum -c baseline` → OK.
  4. Check the screenshot shows the runes, the clock and three meters.
- [ ] **Step 4:** Check the journal. Run `journalctl --user --since "-5 min" | grep -iE "varg-slab|qml.*error"`. Expected: no errors.

### Task 5: Field-log lock design

**Files:**
- Create: `~/.config/omarchy/lock-designs/Varg.qml`

**Interfaces:**
- Consumes:
  - `DesignBase` from `../plugins/io.github.sirjul1337.lock-explorer/designs`: `inputItem`, `passwordText`, `authenticatingPassword`, `errorState`, `failedAttempts`, `now`, `submitPassword`, `passwordTextEdited`
  - the `PasswordField`/`LockInput` pattern from `System.qml:159-166` and `LockInput.qml:39-51`
- Produces: design id `my-varg`.

- [ ] **Step 1:** Write `Varg.qml` per spec §6, covering every element:
  - background `Image` from `$HOME/.local/state/omarchy/current/theme/still.png`, with `loadBackground: false` on the base so it doesn't draw the mp4 symlink
  - bottom gradient to `#050403` at 75%
  - clock, Doto 230 px, at bottom-left with an 80 px margin
  - four stats: battery via UPower, uptime from `/proc/uptime` (as in `System.qml`), weather from `~/.local/state/omarchy/weather.json` if present (else hidden), and ISO week
  - rune column `ᛗ ᛏ ᚹ ᚦ ᚠ ᛚ ᛊ` (Mon..Sun), 64 px `#2f2722`, today `#ff5a36`
  - password dots, 10 px squares: count = `max(10, passwordText.length + 1)`, filled = length, plus an ember cursor blinking at 1 s. While authenticating the border is `#ffb000`. On error the dots and border are `#dc4506`.

  The hidden `LockInput` keeps `inputItem` focusable.
- [ ] **Step 2:** Verify:
  1. `omarchy-shell lock designs` lists `my-varg`.
  2. `omarchy-shell lock previewDesign my-varg`, with Varg as the current theme from Task 2: screenshot, then `omarchy-shell lock hidePreview`.
  3. Expected: the still wallpaper is shown, not black.
  4. Afterwards, `omarchy-shell lock design` still prints `card`.

### Task 6: Varg bar (clone of `omarchy.bar` → `balazsorban44.varg-bar`)

**Files:**
- Create (via clone, then rename): `~/.config/omarchy/plugins/balazsorban44.varg-bar/` (`Bar.qml` and the rest of the clone)
- Create: `~/.config/omarchy/plugins/balazsorban44.varg-bar/GlyphStrips.qml`
- Create: `~/.local/state/omarchy/varg/slab.json`, written at runtime

**Interfaces:**
- Consumes: the `balazsorban44.varg-slab` widget's `slabRect` and `live` (Task 4).
- Produces:
  - manifest id `balazsorban44.varg-bar`, keeping `omarchy.clonedFrom: "omarchy.bar"`, kind `bar`
  - slab geometry file `~/.local/state/omarchy/varg/slab.json` = `{"screen":"eDP-1","x":<int>,"width":<int>,"wingsOpenX":<int>,"wingsOpenWidth":<int>,"barSize":<int>}`, rewritten whenever the geometry changes (debounced to 100 ms). Task 7 reads it.
  - Keep, unchanged:
    - all facade members listed in spec/report §1: `summonBarWidget`, `hideBarWidget`, `isBarWidgetOpen`, `panelWidgetIdAt`, `requestPopout`, `releasePopout`, `registerClickTarget` and the rest
    - their behaviour when a widget lives in `centerBegin`/`centerEnd`
- Changes to the clone:
  - **Background:** draw no full-width bar. Draw the slab surface (`#0d0b09`, 1 px `#2f2722`, square) only behind the `center` box. Draw wing surfaces behind `centerBegin` and `centerEnd`, joined to the slab with no inner border.
  - **Wings:**
    - `centerBegin`/`centerEnd` start collapsed (width 0, opacity 0).
    - On hover over the slab or a wing, they expand (`Style.duration(180)` ease-out).
    - They collapse 400 ms after the pointer leaves (`Style.duration(120)`), unless a popout is open from a wing widget (`activePopout` non-null) or `summonBarWidget` targets a wing widget. In that case reveal first, then open.
    - Each wing slot is wrapped in a 1 px `#2f2722` frame with 3×7 px padding. Use `bar.urgent` to turn a frame ember when the widget signals attention, if the widget exposes it. Otherwise leave it.
  - **Glyph strips** (`GlyphStrips.qml`, spec §4):
    - 16 segments per side, 12×2 px with a 3 px gap, starting 8 px beyond the outer wing edge (the collapsed or open edge, whichever is current), along the bar centerline. Hidden when idle.
    - Notification: a `FileView` on `live.json`, triggered when the array length grows. Plays an ember outward chase twice (segment delay 50 ms).
    - Critical: an entry with `urgency == 2` keeps the strips lit ember until it leaves `live.json`.
    - Volume: a Pipewire volume change fills both sides symmetrically to `round(volume*16)` in `#d7d3d0`, fading 1200 ms after the last change.
    - Brightness is skipped. It has no observable signal in the shell, so leave a note in the README.
  - **Bar thickness:** keep `exclusiveZone` = 40 (matching `shell.toml` `size-horizontal = 40`), so windows start below the slab and the wolf's 32 px fits.

- [ ] **Step 1:** Clone: `with-shell-json-restore omarchy plugin clone omarchy.bar`. Then move `~/.config/omarchy/plugins/balazs.bar` → `balazsorban44.varg-bar`, and set the manifest `id` and `name` to `"Varg Bar"`. Verify the baseline sha is OK.
- [ ] **Step 2:** Implement the changes above. Run `omarchy plugin validate`.
- [ ] **Step 3:** Verify on Varg only, using a temporary `varg.json` = `default.json` with `bar.id = "balazsorban44.varg-bar"`.
  1. Layout:
     - `center`: `[{"id":"balazsorban44.varg-slab"}]`
     - `centerBegin`: agents, tailscale, `io.github.fabean.herdr`, flux, `balazsorban44.keyboard-minimap`
     - `centerEnd`: tray, bluetooth, keyboard-layout, weather, elsewhen (with today's `cities`), system-update, indicators, monitor, audio, network, power, clock
     - The audio, network, power and clock built-ins live at the end of the right wing so their hotkeys and panels exist.
  2. Run `omarchy theme set varg`. Check:
     - Super+Ctrl+A opens audio.
     - Super+Ctrl+1 opens the first right-section panel.
     - Clicking a slab meter opens its panel, anchored under the slab, with the wing auto-revealed.
     - Hover opens the wings; leaving closes them.
     - `notify-send test` → chase. `notify-send -u critical x` → lit until dismissed.
     - Volume keys → fill.
     - `slab.json` exists with sane numbers.
- [ ] **Step 4: Second screen.** If an external monitor is available, plug it in. Expected: a slab on each screen and no journal errors. If none is available, say so in the report.
- [ ] **Step 5:** Run `omarchy theme set ulf`, then `sha256sum -c baseline` → OK, and `grim` the top 60 px, which looks like the baseline `screen.png` crop.

### Task 7: Wolf (`balazsorban44.navbar-wolf`)

**Files:**
- Create: `~/.config/omarchy/plugins/balazsorban44.navbar-wolf/`, copied from navbar-cat with `rsync -a --exclude .git`
- Create: `.../vendor/wolf/wolf32.txt` (ASCII source of the frames) and `.../tools/ascii-to-xbm.py`, or extend `tools/build-sprites.py` to read `wolf32.txt`
- Generate: `.../assets/wolf32-fill.png`, `wolf32-ink.png`, `wolf16-fill.png`, `wolf16-ink.png`
- Modify: `manifest.json`, `Cat.qml`, `CatSprite.qml` (the character list), `CatMenu.qml` (add Wolf)

**Interfaces:**
- Consumes: `~/.local/state/omarchy/varg/slab.json` (Task 6).
- Produces: a panel plugin, id `balazsorban44.navbar-wolf`.

- [ ] **Step 1: Defaults.** The shell can't deliver plugin settings in this version (`PluginShellApi` has no `shellConfig`). In `Cat.qml`, make the fallbacks when `config` is empty: `character "wolf"`, `catSize 32`, `pounce false`. Keep reading `config` when present, for future Omarchy versions.
- [ ] **Step 2: Sprite source.**
  1. Write `tools/dump-ascii.py`. It turns `dog32-fill.png` and `dog32-ink.png` into 32 frames of 32×32 text: `.` empty, `o` fill, `#` ink, separated by `== <frame-name>` headers in `Frames.INDEX` order.
  2. Run it into `vendor/wolf/wolf32.txt`.
  3. Edit every frame by hand to a wolf. Compared with the dog:
     - ears: tall, pointed, upright (2–3 px taller)
     - snout: longer by 2 px
     - tail: thick and bushy, hanging low (not curled up)
     - legs: leaner
     - ruff: a 1 px fuller outline at the neck
  4. Mirrored pairs (`left`/`right`, `upleft`/`upright`, `dwleft`/`dwright`, `ltogi`/`rtogi`) are authored once and mirrored in the build script.
- [ ] **Step 3:** Run `uv run --with pillow tools/build-sprites.py` (extended for `wolf`). Expected: 1024×32 and 512×16 sheets for `wolf`.
- [ ] **Step 4:** Verify with `tools/build-preview.py` or a contact sheet (`ffmpeg`/Pillow upscaled 4× nearest). Read the image and check that every frame reads as a wolf, with no stray pixels. Iterate until it does.
- [ ] **Step 5: Leap over the slab.** In `Cat.qml`, read `slab.json` with a `FileView` (watchChanges).
  - The no-stop zone is `[x - 8, x + width + 8]`, using `wingsOpen*` when the wings are open (`wingsOpenWidth > width` means open).
  - Wander and settle targets inside the zone are clamped to the nearer edge.
  - While the sprite overlaps the zone, apply `yOffset = -sin(pi * t) * 14` px, where `t` is the progress across the zone. Use the running frames, and keep the input mask empty.
  - If `slab.json` is missing, behave exactly like the cat.
- [ ] **Step 6:** Run `omarchy plugin validate`. Then add the wolf to the temporary `varg.json` `plugins[]`, remove `io.github.tallsam.navbar-cat`, and run `omarchy theme set varg`. Check:
  - the wolf is 32 px
  - it crosses the slab with a leap and never settles on it
  - the slab stays clickable while the wolf is anywhere
  - there is no cat
- [ ] **Step 7:** Run `omarchy theme set ulf`. Expected: the cat is back, the wolf is gone, and the baseline sha is OK.

### Task 8: Notifications and OSD clones

**Files:**
- Create (clone, then rename): `~/.config/omarchy/plugins/balazsorban44.varg-notifications/` (from `omarchy.notifications`) and `~/.config/omarchy/plugins/balazsorban44.varg-osd/` (from `omarchy.osd`)

**Interfaces:**
- Consumes: the slab geometry file (Task 6), for the deck's x-centre.
- Produces: services that the Varg profile enables while listing `omarchy.notifications` and `omarchy.osd` in `disabledPlugins`, and the clone ids in `cloneSourceRestores`.

- [ ] **Step 1:** Run `with-shell-json-restore omarchy plugin clone omarchy.notifications`, then the same for `omarchy.osd`. Rename the directories and ids, keeping `omarchy.clonedFrom`. Verify the baseline sha is OK.
- [ ] **Step 2: Notifications.**
  - Window anchors: `top` only, centred horizontally under the slab, with the top margin = bar thickness + 6 px.
  - Width `Style.space(420)`. Stack downward.
  - Toast: square, `#0d0b09` with a 1 px `#2f2722` border.
  - Header: app name and age in uppercase, 11 px, muted. Title in bold `#d7d3d0`, body in `#a8a3a0`.
  - New countdown row: 10 segments, filled = `ceil(remaining/total*10)`, colours `#473d39` and `#1c1714`, driven by the existing `remaining` timer (`Toast.qml:153-173`).
  - Critical: border and title `#ff5a36`.
  - Enter: translateY −14 → 0 with opacity, `Style.duration(180)`.
- [ ] **Step 3: OSD.** Keep the anchor at bottom-centre. Replace the track with a 20×3 grid of 5 px squares (2 px gap) filled to `value/max`, plus a muted label (`VOL`/`BRT` from the icon kind) and a Doto number. Square, with a `#2f2722` border.
- [ ] **Step 4:** Validate both. Add them to the temporary `varg.json`, then run `omarchy theme set varg`. Check:
  - `notify-send -a Slack "#omarchy" "body"` → a card under the slab, with a countdown
  - `-u critical` → an ember card
  - volume keys → the dot OSD
- [ ] **Step 5: D-Bus handover.** Run `omarchy theme set ulf`, then `notify-send after-switch`, and confirm it appears in Omarchy's stock style. Switch to Varg and repeat with Varg styling. Then run `busctl --user status org.freedesktop.Notifications`. Expected: one owner. Then check the baseline sha is OK.

### Task 9: Final Varg profile

**Files:**
- Create: `~/.config/omarchy/shell-profiles/varg.json`

**Interfaces:**
- Consumes: every plugin id above.

- [ ] **Step 1:** Write `varg.json`:
  - `bar`: Task 6's layout, `id: "balazsorban44.varg-bar"`, `position: "top"`, `transparent: false`
  - `plugins`: the wolf, `io.github.marko-builds.borealis`, `{"id":"io.github.sirjul1337.lock-explorer","design":"my-varg"}`, `balazsorban44.varg-notifications`, `balazsorban44.varg-osd`
  - `disabledPlugins`: `["omarchy.lock","omarchy.notifications","omarchy.osd"]`
  - `cloneSourceRestores`: today's entries, plus the two clone ids as `omarchy plugin enable` would write them (check the format against `PluginRegistry.qml:580-583`)
  - `x-lockDesign: "my-varg"`
- [ ] **Step 2:** Verify. `jq empty varg.json` passes, and the hook tests still pass.

### Task 10: End-to-end verification (spec "Verification")

- [ ] **Step 1:** Run `omarchy theme set ulf`, then `tools/snapshot.sh /tmp/v-ulf-1`.
- [ ] **Step 2:** Run `omarchy theme set varg`, wait 3 s, then `tools/snapshot.sh /tmp/v-varg`. Expected:
  - `lock-design.txt` = `my-varg`
  - `plugins.json` shows the wolf, varg-bar and the clones active, and the cat and the stock notifications inactive
  - the screenshot shows the slab, the wallpaper and the wolf
- [ ] **Step 3:** Run `omarchy theme set ulf`, wait 3 s, then `tools/snapshot.sh /tmp/v-ulf-2`. Then `diff` the `shell.sha256`, `hypr.txt`, `theme.txt`, `background.txt`, `lock-design.txt` and `plugins.json` from `varg-baseline` against `/tmp/v-ulf-2`. Expected: no diff.
- [ ] **Step 4: Per-theme edits.** Run `omarchy bar move omarchy.weather --section left` on Ulf, then switch to Varg and back. The weather widget is still on the left on Ulf, and it never appears outside the wing on Varg. Move it back afterwards with `omarchy bar move omarchy.weather --section centerEnd`, and confirm the sha matches the baseline.
- [ ] **Step 5: Another theme.** Run `omarchy theme set tokyo-night`. Expected: the default profile, the same bar as Ulf, and lock `card`. Then return to Ulf.
- [ ] **Step 6:** Check `hyprctl configerrors` is empty, and `journalctl --user --since "-15 min" | grep -iE "qml|shader|varg|wolf" | grep -iE "error|warn"` shows nothing new.
- [ ] **Step 7:** Show the user. Put a final side-by-side page (Ulf `screen.png` vs Varg `screen.png`) on the mockup server, and open it with `xdg-open`.
