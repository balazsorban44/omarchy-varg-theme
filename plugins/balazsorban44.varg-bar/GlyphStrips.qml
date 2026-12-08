import QtQuick
import Quickshell
import Quickshell.Io
import Quickshell.Services.Pipewire
import qs.Commons

// Varg glyph strips: lit segments running out from both sides of the slab.
//   new notification   ember chase outward, twice
//   critical showing   both strips held ember until it leaves
//   volume change      symmetric fill in foreground, fading after 1.2 s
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
