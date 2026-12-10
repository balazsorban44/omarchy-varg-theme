import QtQuick
import Quickshell
import Quickshell.Io
import Quickshell.Services.Pipewire
import qs.Commons

// Varg glyph strips: lit segments running out from both sides of the slab.
//   new notification   ember chase outward, twice
//   critical showing   both strips held ember until it leaves
//   volume change      symmetric fill in foreground, fading after 1.2 s
//   spotify playing    dithered spectrum in muted Varg oranges
//                      (any device; state from spotify-now-playing's now.json)
// Idle, nothing shows. Positioned by the bar: leftEdge is where the left strip
// ends (it grows leftward from there), rightEdge where the right one starts.
Item {
  id: glyphs

  property real leftEdge: 0
  property real rightEdge: 0
  property real centerY: 0

  readonly property int count: 16
  readonly property int segment: Style.space(12)
  readonly property int gap: Style.space(3)
  readonly property int thick: Math.max(2, Style.space(2))
  readonly property color ember: "#ff5a36"
  readonly property color fg: "#d7d3d0"

  property int chaseStep: -1
  property int chaseRuns: 0
  property bool critical: false
  property real level: 0
  property bool levelShown: false

  function chase() {
    chaseRuns = 2
    chaseStep = 0
    chaseTimer.restart()
  }

  Timer {
    id: chaseTimer
    interval: 50
    repeat: true
    onTriggered: {
      glyphs.chaseStep += 1
      if (glyphs.chaseStep > glyphs.count + 4) {
        glyphs.chaseRuns -= 1
        if (glyphs.chaseRuns > 0) glyphs.chaseStep = 0
        else { glyphs.chaseStep = -1; stop() }
      }
    }
  }

  // Notifications: the shell keeps the toasts on screen in live.json.
  property int liveCount: -1
  FileView {
    id: liveFile
    path: Quickshell.env("HOME") + "/.local/state/omarchy/notifications/live.json"
    watchChanges: true
    printErrors: false
    onFileChanged: reload()
    onLoaded: {
      var rows = []
      try { rows = JSON.parse(text()) } catch (e) { rows = [] }
      if (!Array.isArray(rows)) rows = []
      if (glyphs.liveCount >= 0 && rows.length > glyphs.liveCount) glyphs.chase()
      glyphs.liveCount = rows.length
      glyphs.critical = rows.some(function(r) { return r && r.urgency === 2 })
    }
  }

  // Volume.
  readonly property var sink: Pipewire.defaultAudioSink
  PwObjectTracker { objects: glyphs.sink ? [glyphs.sink] : [] }
  readonly property real volume: sink && sink.audio ? (sink.audio.muted ? 0 : sink.audio.volume) : 0
  property bool volumeArmed: false
  Timer { interval: 1500; running: true; onTriggered: glyphs.volumeArmed = true }
  onVolumeChanged: {
    if (!volumeArmed) return
    level = Math.max(0, Math.min(1, volume))
    levelShown = true
    levelFade.restart()
  }
  Timer { id: levelFade; interval: 1200; onTriggered: glyphs.levelShown = false }

  // Spotify equalizer: a spectrum drawn as Braille cells (two columns by
  // three rows of dots, one band per column) in a single line centered on the
  // strip, filling bottom-up, bass by the slab and treble outward. Unlit dots stay as faint ghosts so the
  // cells read as Braille. The audio plays on another device, so there is no
  // signal to measure: the bands are synthesized (a kick on a steady beat that
  // hits the low bands, per-band drift, fast attack, slow release, held peaks).
  // It runs only while Spotify reports playing and nothing else owns the strips.
  property bool musicOn: false
  property real musicUpdated: 0
  property int eqTicks: 0
  readonly property bool eqShown: musicOn && !critical && chaseStep < 0 && !levelShown
  readonly property int dot: Math.max(2, Style.space(2))
  readonly property int dotPitch: dot * 2
  readonly property int cellGap: dot * 3
  readonly property int cellPitch: dotPitch * 2 + cellGap - dot
  readonly property int stripWidth: count * (segment + gap) - gap
  readonly property int cells: Math.min(32, Math.floor((stripWidth + cellGap) / cellPitch))
  readonly property int bands: cells * 2
  readonly property int rows: 3
  // Muted Varg oranges, from the line out to the tip; ember marks the peaks.
  readonly property var eqPalette: ["#a8430f", "#dc4506", "#f06400"]
  readonly property color peakColor: "#ff5a36"
  readonly property color ghostColor: "#2f2722"
  readonly property real eqStrength: 0.75
  property var chL: newChannel()
  property var chR: newChannel()

  function newChannel() {
    var c = { level: [], drift: [], peak: [], hold: [] }
    for (var i = 0; i < 64; i++) { c.level.push(0); c.drift.push(Math.random()); c.peak.push(0); c.hold.push(0) }
    return c
  }

  FileView {
    id: musicFile
    path: Quickshell.env("HOME") + "/.local/state/spotify-now-playing/now.json"
    watchChanges: true
    printErrors: false
    onFileChanged: reload()
    onLoaded: {
      var r = null
      try { r = JSON.parse(text()) } catch (e) { r = null }
      glyphs.musicUpdated = r && typeof r.updated === "number" ? r.updated : 0
      glyphs.musicOn = !!(r && r.ok && r.playing) && Date.now() - glyphs.musicUpdated < 20000
    }
  }

  // A watch set before the file exists (or across an atomic replace) can miss
  // it, so idle the file is also re-read every few seconds.
  Timer { interval: 4000; repeat: true; running: !glyphs.musicOn && glyphs.visible; onTriggered: musicFile.reload() }

  function stepChannel(c, phaseShift) {
    var t = Date.now() / 1000
    var kick = Math.exp(-((t * 118 / 60 + phaseShift) % 1) * 5)
    var hat = Math.exp(-((t * 236 / 60 + phaseShift + 0.5) % 1) * 9)
    var n = bands
    for (var i = 0; i < n; i++) {
      var f = n > 1 ? i / (n - 1) : 0
      var low = Math.pow(1 - f, 1.6)
      c.drift[i] = Math.max(0, Math.min(1, c.drift[i] + (Math.random() - 0.5) * 0.25))
      var target = (1 - 0.45 * f) * (0.1 + 0.95 * kick * low + 0.45 * hat * f * f + 0.55 * c.drift[i] * c.drift[i] * (0.4 + 0.6 * Math.random()))
      target = Math.max(0, Math.min(1, target))
      var lv = c.level[i]
      lv = target > lv ? lv + (target - lv) * 0.8 : Math.max(target, lv - 0.08)
      c.level[i] = lv
      if (lv >= c.peak[i]) { c.peak[i] = lv; c.hold[i] = 8 }
      else if (c.hold[i] > 0) c.hold[i] -= 1
      else c.peak[i] = Math.max(lv, c.peak[i] - 0.04)
    }
  }

  Timer {
    interval: 70
    repeat: true
    running: glyphs.eqShown && glyphs.visible && !Style.reduceMotion
    onTriggered: {
      // Stale state (the widget is gone or stopped polling) ends the meter;
      // the file is re-read now and then in case a pause slipped the watch.
      if (Date.now() - glyphs.musicUpdated > 20000) { glyphs.musicOn = false; return }
      if (++glyphs.eqTicks % 40 === 0) musicFile.reload()
      glyphs.stepChannel(glyphs.chL, 0)
      glyphs.stepChannel(glyphs.chR, 0.04)
      eqLeft.requestPaint()
      eqRight.requestPaint()
    }
  }
  onMusicOnChanged: if (!musicOn) { chL = newChannel(); chR = newChannel() }

  component EqCanvas: Canvas {
    id: eqCanvas
    property bool outwardLeft: false
    property var channel: null
    width: glyphs.stripWidth
    height: (glyphs.rows - 1) * glyphs.dotPitch + glyphs.dot
    y: Math.round(glyphs.centerY - height / 2)
    visible: glyphs.eqShown
    opacity: glyphs.eqShown ? glyphs.eqStrength : 0
    Behavior on opacity { NumberAnimation { duration: Style.duration(180); easing.type: Easing.OutCubic } }
    renderStrategy: Canvas.Cooperative

    function dotAt(ctx, x, y) {
      var r = glyphs.dot / 2
      ctx.beginPath()
      ctx.arc(x + r, y + r, r, 0, 2 * Math.PI)
      ctx.fill()
    }

    onPaint: {
      var ctx = getContext("2d")
      ctx.clearRect(0, 0, width, height)
      if (!channel) return
      var d = glyphs.dot, p = glyphs.dotPitch, rows = glyphs.rows
      for (var b = 0; b < glyphs.bands; b++) {
        var cellIndex = Math.floor(b / 2), col = b % 2
        var off = cellIndex * glyphs.cellPitch + col * p
        var x = outwardLeft ? width - off - d : off
        var lit = Math.round(channel.level[b] * rows)
        var pk = Math.min(rows, Math.round(channel.peak[b] * rows))
        for (var r = 0; r < rows; r++) {
          var on = r < lit
          var isPeak = !on && r === pk - 1 && channel.peak[b] > 0.4
          ctx.fillStyle = isPeak ? glyphs.peakColor : (on ? glyphs.eqPalette[r] : glyphs.ghostColor)
          // Row r counts up from the bottom of the cell.
          dotAt(ctx, x, height - d - r * p)
        }
      }
    }
  }

  EqCanvas { id: eqLeft; outwardLeft: true; channel: glyphs.chL; x: glyphs.leftEdge - width }
  EqCanvas { id: eqRight; channel: glyphs.chR; x: glyphs.rightEdge }

  component Segment: Rectangle {
    required property int index
    readonly property bool chaseLit: glyphs.chaseStep >= index && glyphs.chaseStep < index + 4
    readonly property bool levelLit: glyphs.levelShown && index < Math.round(glyphs.level * glyphs.count)
    readonly property bool lit: glyphs.critical || chaseLit || levelLit
    width: glyphs.segment
    height: glyphs.thick
    color: glyphs.critical || chaseLit ? glyphs.ember : glyphs.fg
    opacity: lit ? 1 : 0
    Behavior on opacity { NumberAnimation { duration: Style.duration(lit ? 60 : 160); easing.type: Easing.OutCubic } }
  }

  Repeater {
    model: glyphs.count
    Segment { x: glyphs.leftEdge - (index + 1) * (glyphs.segment + glyphs.gap) + glyphs.gap; y: glyphs.centerY - glyphs.thick / 2 }
  }
  Repeater {
    model: glyphs.count
    Segment { x: glyphs.rightEdge + index * (glyphs.segment + glyphs.gap); y: glyphs.centerY - glyphs.thick / 2 }
  }
}
