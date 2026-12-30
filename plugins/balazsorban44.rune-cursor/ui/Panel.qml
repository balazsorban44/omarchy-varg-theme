// Rune Cursor: the pointer of balazsorban.com on the desktop. Two rings of runes
// turn against each other and trail the pointer; a click focuses them in, and a
// held press warms the rune in the middle.
//
// The look and the motion follow components/varg/rune-cursor.tsx. The window is
// a small square that follows the pointer (a full-screen one would make Hyprland
// re-blur everything behind it every frame); the trailing of the rings is drawn
// inside it as offsets. pointerwatch.py says where the pointer is and when a
// button is down; nothing else here listens to input.

pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Effects
import Quickshell
import Quickshell.Io
import Quickshell.Wayland
import qs.Commons

Item {
  id: root

  // Injected by the shell host.
  property var shell: null
  property var manifest: null
  property string omarchyPath: ""

  readonly property string pluginId: manifest && manifest.id ? String(manifest.id) : "balazsorban44.rune-cursor"
  readonly property string helperPath: Qt.resolvedUrl("../pointerwatch.py").toString().replace(/^file:\/\//, "")

  // ---------------------------------------------------------------- settings

  // Inline on this plugin's entry in shell.json's `plugins[]`, like the wolf's.
  readonly property var config: {
    var entries = shell && shell.shellConfig ? shell.shellConfig.plugins : null
    if (Array.isArray(entries)) {
      for (let i = 0; i < entries.length; i++) {
        if (entries[i] && String(entries[i].id || "") === root.pluginId) return entries[i]
      }
    }
    return ({})
  }

  function setting(value, low, high, fallback) {
    if (value === undefined || value === null || value === "") return fallback
    var n = Number(value)
    return isFinite(n) ? Math.max(low, Math.min(high, n)) : fallback
  }

  // `scale` is an Item property, hence the name.
  readonly property real runeScale: setting(config.scale, 0.4, 1.5, 0.75)
  // Seconds without movement before the rings fade out; 0 keeps them.
  readonly property real idleFade: setting(config.idleFade, 0, 3600, 3)
  // Hold a button for a second and a fire burns at the pointer.
  readonly property bool fireEnabled: config.fire !== false

  // ---------------------------------------------------------------- geometry

  // All in the site's pixels, times runeScale. The window has to hold the outer
  // ring (about 58 out) at the furthest it can trail behind the pointer.
  readonly property real outerLeash: 22 * runeScale
  readonly property real innerLeash: 14 * runeScale
  readonly property int half: Math.ceil((58 + 22 + 9) * runeScale) + 2
  // The pointer is the top left tip of the B, so its middle, which the rings
  // and the fire surround, is this far down and to the right. Half the ink of
  // the 24 px rune; the cursor theme matches at cursor size 24 and scale 0.75.
  readonly property real tipX: 4.1 * runeScale
  readonly property real tipY: 8.25 * runeScale

  // The fire's window, in the same pixels: fire.frag is drawn for 140 x 230 at a
  // rune scale of 0.75, with the bed 30 up from the bottom.
  readonly property int fireW: Math.round(140 * runeScale / 0.75)
  readonly property int fireH: Math.round(230 * runeScale / 0.75)

  // The site's rings. Berkanan, the rune in the middle, is thinned there by
  // masking its edge; Qt has no such thing, so it is drawn whole.
  readonly property var futhark: "ᚠᚢᚦᚨᚱᚲᚷᚹᚺᚾᛁᛃᛇᛈᛉᛊᛏᛒᛖᛗᛚᛜᛞᛟ".split("")
  readonly property var runeName: "ᛒᚨᛚᚨᛉᛊ᛫ᛟᚱᛒᚨᚾ᛫".split("")

  // The site draws its own; the title is only ever compared, never shown.
  readonly property var activeWindow: ToplevelManager.activeToplevel
  readonly property bool suppressed: {
    var title = activeWindow ? String(activeWindow.title || "") : ""
    return title.indexOf("Balázs Orbán - Software Engineer") !== -1
  }

  readonly property bool animated: Style.duration(1) !== 0

  // ------------------------------------------------------------------- state

  property bool shown: false
  property bool havePosition: false
  property var pointerScreen: null
  property int marginX: 0
  property int marginY: 0
  property int windowX: 0
  property int windowY: 0

  property real pointerX: 0
  property real pointerY: 0
  property real lastX: 0
  property real lastY: 0
  property real speed: 0

  property real innerX: 0
  property real innerY: 0
  property real innerAngle: 0
  property real innerScale: 1
  property real outerX: 0
  property real outerY: 0
  property real outerAngle: 0
  property real outerScale: 1
  property real alpha: 0

  property bool down: false
  property real downAt: 0
  // A press shows for at least this long, so a short click is a whole motion.
  property real pressUntil: 0
  property real lastActivity: 0
  property real heat: 0
  property real shownHeat: -1

  // The fire has a life of its own, apart from the rings: fireAlive from the
  // moment it is lit until it has cooled away.
  property bool fireAlive: false
  property real fireHeld: 0
  // Seconds since it stopped being fed; -1 while it still is.
  property real fireReleased: -1
  property real fireSeed: 0
  property var fireScreen: null
  property int fireMarginX: 0
  property int fireMarginY: 0

  // ------------------------------------------------------------------ events

  function lineIn(line) {
    var parts = String(line).split(" ")
    if (parts[0] === "P") {
      const x = Number(parts[1]), y = Number(parts[2])
      if (!isFinite(x) || !isFinite(y)) return
      backoff = 500
      pointerAt(x, y)
    } else if (parts[0] === "D") {
      press(true)
    } else if (parts[0] === "U") {
      press(false)
    } else if (parts[0] === "T") {
      const now = Date.now()
      down = false
      pressUntil = now + 110
      lastActivity = now
      wake()
    }
  }

  function pointerAt(x, y) {
    var first = !havePosition
    havePosition = true
    pointerX = x
    pointerY = y
    // The helper reports where the pointer already is when it starts; that is
    // not a reason to show anything.
    if (first) {
      lastX = x
      lastY = y
      return
    }
    // A fire that is still fed is dragged along.
    if (down && fireAlive && fireReleased < 0) moveFire()
    lastActivity = Date.now()
    wake()
  }

  function press(isDown) {
    var now = Date.now()
    down = isDown
    if (isDown) {
      downAt = now
      pressUntil = now + 110
      fireTimer.restart()
    } else {
      fireTimer.stop()
      stopFeeding()
    }
    lastActivity = now
    wake()
  }

  function wake() {
    if (suppressed || !havePosition) return
    fadeTimer.stop()
    chooseScreen()
    // Appear at the pointer rather than flying in from where it last was.
    if (!shown || alpha < 0.3) {
      innerX = outerX = lastX = pointerX
      innerY = outerY = lastY = pointerY
      speed = 0
    }
    if (!shown) {
      alpha = 0
      shown = true
    }
    place()
    frames.running = true
  }

  // The screen whose part of the global layout holds this point, if any.
  function screenAt(x, y) {
    var screens = Quickshell.screens
    for (let i = 0; i < screens.length; i++) {
      const s = screens[i]
      if (x >= s.x && x < s.x + s.width && y >= s.y && y < s.y + s.height) return s
    }
    return null
  }

  function chooseScreen() {
    var current = pointerScreen
    if (current && pointerX >= current.x && pointerX < current.x + current.width
        && pointerY >= current.y && pointerY < current.y + current.height) return
    var found = screenAt(pointerX, pointerY)
    if (found) pointerScreen = found
    else if (!current && Quickshell.screens.length > 0) pointerScreen = Quickshell.screens[0]
  }

  // The pointer's position is in the compositor's global layout; the window is
  // placed by margins from its own screen.
  function place() {
    var s = pointerScreen
    if (!s) return
    windowX = Math.round(pointerX)
    windowY = Math.round(pointerY)
    marginX = windowX - s.x - half
    marginY = windowY - s.y - half
  }

  function hide() {
    frames.running = false
    fadeTimer.stop()
    shown = false
    alpha = 0
    heat = 0
    shownHeat = -1
  }

  onSuppressedChanged: {
    if (suppressed) {
      down = false
      havePosition = false
      fireTimer.stop()
      douseFire()
      hide()
    }
    syncHelper()
  }

  // -------------------------------------------------------------- frame loop

  function ease(rate, dt) {
    return animated ? 1 - Math.exp(-rate * dt) : 1
  }

  function settle(value, target, rate, dt) {
    var next = value + (target - value) * ease(rate, dt)
    return Math.abs(next - target) < 0.002 ? target : next
  }

  // Keep a ring within `leash` of the pointer: the window only holds that much.
  function leashed(x, y, leash) {
    var dx = x - pointerX, dy = y - pointerY
    var d = Math.hypot(dx, dy)
    if (d > leash) return [pointerX + dx * leash / d, pointerY + dy * leash / d]
    return Math.hypot(dx, dy) < 0.05 ? [pointerX, pointerY] : [x, y]
  }

  function tick(frameTime) {
    var dt = Math.max(0, Math.min(0.05, frameTime))
    var now = Date.now()
    var idle = down ? 0 : now - lastActivity

    place()

    var velocity = Math.hypot(pointerX - lastX, pointerY - lastY) / Math.max(dt, 0.001)
    lastX = pointerX
    lastY = pointerY
    speed += (Math.min(velocity, 3000) - speed) * ease(6, dt)
    if (speed < 0.5 && velocity === 0) speed = 0

    var p = leashed(innerX + (pointerX - innerX) * ease(24, dt), innerY + (pointerY - innerY) * ease(24, dt), innerLeash)
    innerX = p[0]
    innerY = p[1]
    p = leashed(outerX + (pointerX - outerX) * ease(11, dt), outerY + (pointerY - outerY) * ease(11, dt), outerLeash)
    outerX = p[0]
    outerY = p[1]

    // The spin runs down smoothly once the pointer has been still for a moment.
    var gain = idle <= 400 ? 1 : Math.max(0, 1 - (idle - 400) / 1000)
    gain *= gain
    var spinning = animated && gain > 0
    if (spinning) {
      innerAngle = (innerAngle + (22 + speed * 0.14) * dt * gain) % 360
      outerAngle = (outerAngle - (13 + speed * 0.08) * dt * gain) % 360
    }

    // Pressed: the rings close in on the pointer and nest, the outer to 0.5 and
    // the inner to 0.55, then ease back out more slowly.
    var pressing = down || now < pressUntil
    innerScale = settle(innerScale, pressing ? 0.55 : 1, pressing ? 22 : 10, dt)
    outerScale = settle(outerScale, pressing ? 0.5 : 1, pressing ? 22 : 10, dt)

    var heating = down && now - downAt > 350
    if (heating) heat = Math.min(1, heat + dt / 2.2)
    else heat = Math.max(0, heat - dt / 0.9)

    var target = idleFade > 0 && idle >= idleFade * 1000 ? 0 : 1
    var fadeIn = Style.duration(120) / 1000, fadeOut = Style.duration(500) / 1000
    if (alpha < target) alpha = fadeIn > 0 ? Math.min(1, alpha + dt / fadeIn) : 1
    else if (alpha > target) alpha = fadeOut > 0 ? Math.max(0, alpha - dt / fadeOut) : 0

    if (alpha === 0 && target === 0) {
      hide()
      return
    }

    draw()

    var settled = alpha === target && heat === 0 && !pressing && speed === 0 && !spinning
      && innerX === pointerX && innerY === pointerY && outerX === pointerX && outerY === pointerY
      && innerScale === (pressing ? 0.55 : 1) && outerScale === (pressing ? 0.5 : 1)
    if (settled) {
      frames.running = false
      // Nothing moves until the pointer does, but the fade is still owed.
      if (target === 1 && idleFade > 0) {
        fadeTimer.interval = Math.max(1, Math.ceil(idleFade * 1000 - idle))
        fadeTimer.restart()
      }
    }
  }

  function draw() {
    stage.opacity = alpha
    innerRing.x = half + innerX - windowX
    innerRing.y = half + innerY - windowY
    innerRing.rotation = innerAngle
    innerRing.scale = runeScale * innerScale
    outerRing.x = half + outerX - windowX
    outerRing.y = half + outerY - windowY
    outerRing.rotation = outerAngle
    outerRing.scale = runeScale * outerScale
    if (heat !== shownHeat) {
      shownHeat = heat
      centre.opacity = Math.min(1, heat * 3)
      glow.shadowOpacity = 0.35 + 0.65 * heat
      glow.shadowBlur = Math.min(1, (1 + 7 * heat) / 12)
    }
  }

  // -------------------------------------------------------------------- fire

  function lightFire() {
    if (!fireEnabled || !animated || suppressed || !havePosition) return
    if (!moveFire()) return
    fireSeed = Math.random()
    fireHeld = 0
    fireReleased = -1
    fireAlive = true
    fireFrames.running = true
  }

  // Under the pointer while fed; left where it was once let go.
  function moveFire() {
    var s = screenAt(pointerX, pointerY)
    if (!s) return false
    fireScreen = s
    fireMarginX = Math.round(pointerX + tipX) - s.x - Math.round(fireW / 2)
    fireMarginY = Math.round(pointerY + tipY) - s.y - Math.round(fireH - 30 * fireW / 140)
    return true
  }

  // The flames break off the bed, keep rising and cool away.
  function stopFeeding() {
    if (fireAlive && fireReleased < 0) fireReleased = 0
  }

  function douseFire() {
    fireAlive = false
    fireFrames.running = false
  }

  function fireTick(frameTime) {
    fireHeld += Math.max(0, Math.min(0.1, frameTime))
    if (fireReleased >= 0) {
      fireReleased += Math.max(0, Math.min(0.1, frameTime))
      if (fireReleased > 1.2) douseFire()
    }
  }

  onFireEnabledChanged: if (!fireEnabled) douseFire()

  FrameAnimation {
    id: fireFrames
    onTriggered: root.fireTick(frameTime)
  }

  Timer {
    id: fireTimer
    interval: 1000
    onTriggered: if (root.down) root.lightFire()
  }

  FrameAnimation {
    id: frames
    onTriggered: root.tick(frameTime)
  }

  Timer {
    id: fadeTimer
    onTriggered: frames.running = true
  }

  // ------------------------------------------------------------------ helper

  property int backoff: 500

  function syncHelper() {
    if (suppressed) {
      startTimer.stop()
      helper.running = false
    } else if (!helper.running) {
      startTimer.interval = 50
      startTimer.restart()
    }
  }

  Timer {
    id: startTimer
    onTriggered: if (!root.suppressed && !helper.running) helper.running = true
  }

  Process {
    id: helper
    command: ["python3", root.helperPath]
    stdout: SplitParser {
      onRead: function (line) { root.lineIn(line) }
    }
    onExited: function (exitCode, exitStatus) {
      root.down = false
      fireTimer.stop()
      root.stopFeeding()
      if (root.suppressed) return
      startTimer.interval = root.backoff
      root.backoff = Math.min(root.backoff * 2, 10000)
      startTimer.restart()
    }
  }

  Component.onCompleted: syncHelper()
  Component.onDestruction: {
    startTimer.stop()
    helper.running = false
  }

  // ------------------------------------------------------------------ window

  component Ring: Item {
    id: ring
    property var runes: []
    property real radius: 0
    property real fontSize: 12

    // No size: its x and y are the centre of the ring, and it turns and scales
    // about that point. The runes are placed once; only this is changed per frame.
    width: 0
    height: 0
    transformOrigin: Item.TopLeft

    Repeater {
      model: ring.runes
      delegate: Item {
        id: slot
        required property int index
        required property string modelData
        width: 0
        height: 0
        transformOrigin: Item.TopLeft
        rotation: slot.index * 360 / ring.runes.length

        Text {
          id: label
          x: -label.width / 2
          y: -ring.radius - label.height / 2
          text: slot.modelData
          textFormat: Text.PlainText
          color: Color.accent
          font.family: "Noto Sans Runic"
          font.pixelSize: ring.fontSize
        }
      }
    }
  }

  // The fire is drawn by one procedural shader into a window of its own, which
  // exists only while a fire does and stays where the fire was lit.
  PanelWindow {
    id: fireWindow

    screen: root.fireScreen
    visible: root.fireAlive && root.fireScreen !== null && !root.suppressed
    color: "transparent"

    exclusionMode: ExclusionMode.Ignore
    WlrLayershell.namespace: "rune-cursor-fire"
    WlrLayershell.layer: WlrLayer.Overlay
    WlrLayershell.keyboardFocus: WlrKeyboardFocus.None

    anchors {
      top: true
      left: true
    }
    margins {
      left: root.fireMarginX
      top: root.fireMarginY
    }
    implicitWidth: root.fireW
    implicitHeight: root.fireH

    mask: Region { x: 0; y: 0; width: 0; height: 0 }

    ShaderEffect {
      anchors.fill: parent
      property vector2d fireSize: Qt.vector2d(width, height)
      property real held: root.fireHeld
      property real released: root.fireReleased
      property real cell: 2
      property real seed: root.fireSeed
      fragmentShader: Qt.resolvedUrl("fire.frag.qsb")
    }
  }

  PanelWindow {
    id: window

    screen: root.pointerScreen
    visible: root.shown && root.pointerScreen !== null && !root.suppressed
    color: "transparent"

    exclusionMode: ExclusionMode.Ignore
    WlrLayershell.namespace: "rune-cursor"
    WlrLayershell.layer: WlrLayer.Overlay
    WlrLayershell.keyboardFocus: WlrKeyboardFocus.None

    anchors {
      top: true
      left: true
    }
    margins {
      left: root.marginX
      top: root.marginY
    }
    implicitWidth: root.half * 2
    implicitHeight: root.half * 2

    // Nothing in it takes input.
    mask: Region { x: 0; y: 0; width: 0; height: 0 }

    Item {
      id: stage
      x: root.tipX
      y: root.tipY
      width: parent.width
      height: parent.height
      opacity: 0

      Ring {
        id: outerRing
        runes: root.futhark
        radius: 50
        fontSize: 12
      }

      Ring {
        id: innerRing
        runes: root.runeName
        radius: 29
        fontSize: 13
      }

      // The rune in the middle, only there while a press is warm.
      Item {
        id: centre
        x: root.half
        y: root.half
        opacity: 0
        visible: opacity > 0
        scale: root.runeScale
        transformOrigin: Item.TopLeft

        FontMetrics {
          id: metrics
          font: glyph.font
        }

        Text {
          id: glyph
          visible: false
          // The site's offsets: the ink of the rune is centred on the pointer.
          x: -glyph.width / 2 - 0.65
          y: 8.57 - metrics.ascent
          text: "ᛒ"
          textFormat: Text.PlainText
          color: Color.accent
          font.family: "Noto Sans Runic"
          font.pixelSize: 24
        }

        MultiEffect {
          id: glow
          source: glyph
          x: glyph.x
          y: glyph.y
          width: glyph.width
          height: glyph.height
          autoPaddingEnabled: true
          blurMax: 16
          shadowEnabled: true
          shadowColor: Color.accent
          shadowOpacity: 0.35
          shadowBlur: 0.1
          shadowHorizontalOffset: 0
          shadowVerticalOffset: 0
        }
      }
    }
  }
}
