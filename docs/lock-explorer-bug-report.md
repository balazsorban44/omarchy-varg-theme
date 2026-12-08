# Draft issue for SirJul1337/omarchy-lock-explorer

**Title:** Custom designs in `~/.config/omarchy/lock-designs` always render as the default "card" design

**Environment:** Omarchy 4.5.0 (shell 4.0.0.alpha), Lock Explorer at `be4458b`.

**What happens**

- `omarchy-shell lock designs` lists the custom design (for example `my-system`, created with "customize").
- `omarchy-shell lock setDesign my-system` returns `ok`, and `omarchy-shell lock design` prints `my-system`.
- But both the real lock screen and `omarchy-shell lock previewDesign my-system` show the default `card` design. Nothing is logged: no "failed to load design" warning appears.

**Cause**

`Service.qml` fills the user design list with `Designs.setUser(list)`, and `LockHost.qml` resolves its design with `Designs.resolve(designId)`. Both import `Designs.js` (`.pragma library`), but the shell loads the service under a `file://` URL and the lock host under `qs://`. You can see the `qs:///…/lock-explorer/designs/Wallpaper.qml` paths in the warnings. Each URL gets its own copy of the library, so `Designs.USER` is empty inside `LockHost`, and `resolve()` falls back to `DEFAULT_ID` (`card`).

**Fix**

Hand the service's scanned list to every `LockHost` and resolve user designs from it first. This works whichever library copy a component sees. The change is 15 added lines across 4 files: `LockHost.qml`, `Service.qml`, `Explorer.qml` and `Editor.qml`. Patch attached (`lock-explorer-user-designs.patch`):

- `LockHost.qml`: new `property var userDesigns: []`. The `design` binding checks it before `Designs.resolve()`.
- `Service.qml`: keeps `userDesignList` next to `Designs.setUser(list)` and passes it as `userDesigns:` to both `LockHost`s.
- `Explorer.qml` and `Editor.qml`: pass `service.userDesignList` to their `LockHost`s.

Tested: after the change, `previewDesign my-system` and a second custom design both render correctly. Built-in designs are unchanged.

**Related (Omarchy side, not this plugin):** `PluginShellApi` has no `shellConfig` in this shell version, so the `design` saved inline in `shell.json` is never read back. After every shell restart, the design falls back to `card` until `setDesign` is called again.
