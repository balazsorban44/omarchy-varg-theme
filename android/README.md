# Varg for Android

The Varg theme on a Pixel 10 Pro (1080x2410, Android 17), as one small app:

- **Varg forest** (`HomeWallpaper`): one live wallpaper for lock and home. The dithered
  ember forest loop is drawn with GLES. While the keyguard is up, it adds the field-log overlay
  (a port of `lock-designs/Varg.qml`: Doto clock, battery / weather / week / uptime and the
  weekday runes). The same engine runs on both screens, so the video carries on through unlock
  and only the overlay fades. Tilt parallax moves the clip in whole pixels. The ember edge
  line (`edge.py`, traced from the panel outline in `display-shape.txt`) gathers along the
  highest edge of the screen. It is an even frame when the phone lies flat, and held at 45
  degrees it runs from the top down to a third of the height.
  Touch the launcher and it burns under the finger, following it, with the fire of the
  desktop's rune cursor (`assets/fire.frag`).
- **Varg board** (`DeparturesWidget`): one widget, because Niagara has one widget slot.
  - Now playing for Spotify / YouTube Music, with a traced cover, rune controls, and a swirl
    on song change. Swipe it off either way to pause and hide it until the next play. This
    needs the Varg wallpaper on the home screen, which is where the touches come from
    (`PlayerSwipe`).
  - The Oura body log.
  - Live Entur departures from the three closest stops, two rows each, without airport buses.
    The location goes to Entur with four decimals (~10 m). Without a fix: Torshovparken,
    Københavngata and Nybrua.
  - Tapping a section opens its app.
- **Icon pack**: rune icons (`icons-src/*.svg`, rendered into `res/drawable-nodpi`), mapped
  in `res/xml/appfilter.xml`. Unmapped apps get a dark disc backplate.
- `LockWallpaper` is the same overlay on the still frame, for a static lock (`-e which lock`).

No Gradle: `build.sh` uses aapt2, javac, d8 and apksigner from `~/Android/Sdk`
(platforms;android-36, build-tools;36.0.0), with JDK 21 from mise.

```bash
./render-assets.sh   # graded clips (grade.py), posters and edge*.png from ~/.config/omarchy/themes/varg
                     # OUT=dir renders the clips elsewhere, so a build never packs a half-written one
./build.sh           # -> varg.apk, signed with varg.keystore (gitignored; keep it,
                     #    updates must be signed with the same key)
adb -s <pixel> install -r varg.apk
```

## First-time setup over adb

```bash
P=dev.varg.wallpaper
# Wallpaper on lock + home without the picker (uses the shell's SET_WALLPAPER_COMPONENT):
adb shell am instrument -w --no-hidden-api-checks -e which shared $P/.Apply
# Weather (Open-Meteo, location rounded to 0.1 degrees) and the closest stops (Entur):
adb shell pm grant $P android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant $P android.permission.ACCESS_FINE_LOCATION
adb shell pm grant $P android.permission.ACCESS_BACKGROUND_LOCATION
# Now playing reads media sessions, which needs notification access:
adb shell cmd notification allow_listener $P/$P.MediaListener
# Oura: OAuth app with redirect http://localhost:8765/callback (scopes daily, heartrate,
# personal). The script hands the tokens to the phone over adb and prints none of them.
./oura-auth.py
```

Screen recordings: the `Demo` receiver scripts the tilt and swaps in central Oslo stops, so a
recording shows parallax without moving the phone and leaves out the home area.
`screenshots/android.mp4` was made this way. `frame.py` puts a screenshot into a drawn
Pixel 10 Pro frame, cut with the real panel outline.

```bash
adb shell am broadcast -n $P/.Demo --es stops demo   # back with: --es stops real
adb shell am broadcast -n $P/.Demo --ei tilt 7       # 7 s of scripted parallax
```

System look:
- Monet `VIBRANT` with seed `FF6A1A`, `color_index -1`, `contrast_level 0.0`, dark mode.
- The lock clock is hidden with `seedColor` 328707 (alpha 0).
- `smartspace 0` and `status_bar_show_battery_percent 0`.

## Limits

These can't be done without root:
- a custom AOD (AMBIENT_WALLPAPER is signature|preinstalled);
- hiding the status bar only on the lock screen;
- the A17 battery icon.

Widgets cannot load app fonts, so all Doto text in the board is drawn into a bitmap.

Fonts: Doto and Space Mono (SIL OFL, see OFL-*.txt), Noto Sans Runic (SIL OFL).
