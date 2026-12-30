// The wolf from balazsorban.com (components/varg/wolf.tsx), on the desktop.
// It trots towards the pointer, howls while you hold the button on it, and lies
// down to sleep when nothing has happened for a while.
import QtQuick
import Quickshell
import Quickshell.Hyprland
import Quickshell.Io
import Quickshell.Wayland
import qs.Commons
import "Frames.js" as Frames

Item {
  id: root
  property var shell: null
  property var manifest: null

  readonly property int spriteW: 30
  readonly property int spriteH: 24
  readonly property int headroom: 18
  readonly property bool still: Style.duration(1) === 0
  readonly property bool lightTheme: Color.background.hslLightness > 0.5
  readonly property var palette: lightTheme
    ? { "#": "#231d19", "=": "#5b524c", o: "#ff5a36", z: ["#ff5a36", "#f88c73", "#f3b8a7"] }
    : { "#": "#473d39", "=": "#2f2722", o: "#ff5a36", z: ["#ff5a36", "#aa3e26", "#622719"] }
  onPaletteChanged: canvas.requestPaint()

  readonly property var screen: {
    var name = Hyprland.focusedMonitor ? Hyprland.focusedMonitor.name : ""
    for (var i = 0; i < Quickshell.screens.length; i++)
      if (Quickshell.screens[i].name === name) return Quickshell.screens[i]
    return Quickshell.screens[0] || null
  }

  // The behaviour, as on the site. One sprite pixel is one logical pixel.
  // "state" is taken by Item, so it is "mood" here.
  property string mood: "standing"
  property real age: 0
  property real idle: 0
  property real idleLimit: 10
  property bool pressed: false
  property real target: 400
  property real pointerY: 0
  property var sleptAt: ({ x: 0, y: 0 })
  property real sleepLimit: 30
  property real wolfX: 400
  property real speed: 0
  property real travelled: 0
  property real nextZ: 0
  property real turning: 0
  property int facing: 1
  property string frame: "stand"
  property var zs: []
  property string drawn: ""
  property double last: 0

  readonly property var then: ({
    "sitting down": [0.3, "lying down"],
    "lying down": [0.6, "sleeping"],
    waking: [0.7, "getting up"],
    "getting up": [0.35, "standing"]
  })
  readonly property var frameOf: ({
    howling: "howl", "sitting down": "sit", "lying down": "lie",
    sleeping: "sleep", waking: "lie", "getting up": "sit"
  })

  function enter(next) {
    if (next === mood) return
    mood = next
    age = 0
    if (next === "standing") { idle = 0; idleLimit = 7 + Math.random() * 7 }
    if (next === "walking") travelled = 0
    if (next === "sleeping") {
      nextZ = 0.8
      sleepLimit = 20 + Math.random() * 20
      sleptAt = { x: target, y: pointerY }
    }
  }

  function clampX(value) {
    var width = screen ? screen.width : 1920
    return Math.max(spriteW / 2, Math.min(width - spriteW / 2, value))
  }

  function place(z, now) {
    var life = (now - z.born) / 2600
    return {
      tone: life < 0.55 ? 0 : life < 0.8 ? 1 : 2,
      left: Math.round(23 + 1.5 * Math.sin(z.phase + life * 2.6 * 2 * Math.PI / 1.6)),
      top: Math.round(headroom + 12 - 26 * life)
    }
  }

  function tick() {
    var now = Date.now()
    var dt = Math.min(0.05, (now - last) / 1000)
    last = now
    age += dt
    var goal = clampX(target)
    var distance = Math.abs(goal - wolfX)

    switch (mood) {
    case "howling":
      // Long enough to see, even for a quick click.
      if (!pressed && age > 0.8) enter("standing")
      break
    case "standing":
      idle += dt
      if (pressed) enter("howling")
      else if (distance > 18) enter("walking")
      else if (idle > idleLimit) enter("sitting down")
      break
    case "walking":
      if (pressed) enter("howling")
      else if (distance <= 8) enter("standing")
      break
    case "sleeping":
      if (age > sleepLimit || Math.hypot(target - sleptAt.x, pointerY - sleptAt.y) > 24) enter("waking")
      nextZ -= dt
      if (nextZ <= 0) {
        zs.push({ born: now, phase: Math.random() * 2 * Math.PI })
        nextZ += 1.1
      }
      break
    }
    var after = then[mood]
    if (after && age > after[0]) enter(after[1])

    // A goal behind the wolf makes it brake and stand for a beat before it turns.
    var walking = mood === "walking"
    var side = goal > wolfX ? 1 : -1
    var behind = walking && distance > 1 && side !== facing
    turning = behind ? turning + dt : 0
    if (turning > 0.3) { facing = side; turning = 0 }

    var going = walking && !behind
    var wanted = going ? 38 * Math.min(1, 0.25 + (distance - 8) / 60) : 0
    speed += (wanted - speed) * (1 - Math.exp(-(going ? 6 : 14) * dt))
    wolfX = clampX(wolfX + facing * speed * dt)
    travelled += speed * dt

    frame = going ? ["walkA", "walkB", "walkC", "walkD"][Math.floor(travelled / 4) % 4]
      : (frameOf[mood] || "stand")
    while (zs.length > 0 && now - zs[0].born >= 2600) zs.shift()

    var key = frame + facing + zs.map(function (z) { return JSON.stringify(place(z, now)) }).join()
    if (key !== drawn) { drawn = key; canvas.requestPaint() }
  }

  function press() {
    pressed = true
    if (mood === "standing" || mood === "walking") enter("howling")
    else if (mood === "sleeping") enter("waking")
  }

  // Left clicks anywhere, passed on by a non-consuming bind in
  // ~/.config/hypr/bindings.lua, so the click still reaches what is under it.
  GlobalShortcut {
    appid: "wolf"
    name: "howl"
    onPressed: root.press()
    onReleased: root.pressed = false
  }

  Timer {
    interval: 33
    repeat: true
    running: !root.still
    onRunningChanged: root.last = Date.now()
    onTriggered: root.tick()
  }

  // Hyprland has no pointer-move event, so a tiny helper samples it.
  Process {
    running: !root.still
    command: [Qt.resolvedUrl("bin/cursor").toString().replace(/^file:\/\//, "")]
    stdinEnabled: true
    stdout: SplitParser {
      onRead: function (line) {
        var parts = line.trim().split(" ")
        var x = Number(parts[0]), y = Number(parts[1])
        if (!root.screen || !isFinite(x) || !isFinite(y)) return
        root.target = x - root.screen.x
        root.pointerY = y - root.screen.y
        root.idle = 0
      }
    }
  }

  PanelWindow {
    screen: root.screen
    anchors { bottom: true; left: true; right: true }
    implicitHeight: root.spriteH + root.headroom
    exclusionMode: ExclusionMode.Ignore
    color: "transparent"
    WlrLayershell.namespace: "wolf"
    WlrLayershell.layer: WlrLayer.Top
    WlrLayershell.keyboardFocus: WlrKeyboardFocus.None
    // Clicks pass through.
    mask: Region {}

    Canvas {
      id: canvas
      width: root.spriteW
      height: root.spriteH + root.headroom
      x: Math.round(root.wolfX - root.spriteW / 2)
      smooth: false
      transform: Scale { origin.x: root.spriteW / 2; xScale: root.facing }

      onPaint: {
        var ctx = getContext("2d")
        ctx.clearRect(0, 0, width, height)
        var rows = Frames.FRAMES[root.frame]
        for (var y = 0; y < rows.length; y++) {
          for (var x = 0; x < root.spriteW; x++) {
            var colour = root.palette[rows[y][x]]
            if (!colour) continue
            ctx.fillStyle = colour
            ctx.fillRect(x, root.headroom + y, 1, 1)
          }
        }
        var glyph = ["####", "..#.", ".#..", "####"]
        var now = Date.now()
        for (var i = 0; i < root.zs.length; i++) {
          var z = root.place(root.zs[i], now)
          ctx.fillStyle = root.palette.z[z.tone]
          for (var dy = 0; dy < 4; dy++)
            for (var dx = 0; dx < 4; dx++)
              // Mirrored when facing left, which would turn a z into an s.
              if (glyph[dy][root.facing < 0 ? 3 - dx : dx] === "#") ctx.fillRect(z.left + dx, z.top + dy, 1, 1)
        }
      }

    }
  }
}
