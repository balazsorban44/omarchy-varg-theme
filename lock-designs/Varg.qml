// Varg "Field log" lock design (design id: my-varg). Selected only while the
// Varg theme is active, by the theme's shell-profile hook over lock IPC.
import QtQuick
import Quickshell
import Quickshell.Io
import Quickshell.Services.UPower
import qs.Commons
import "../plugins/io.github.sirjul1337.lock-explorer/designs"

DesignBase {
  id: lock
  inputItem: input
  // The theme background is a video; draw the theme's still frame instead.
  loadBackground: false

  readonly property color bg: "#0d0b09"
  readonly property color deepest: "#050403"
  readonly property color line: "#2f2722"
  readonly property color muted: "#827c77"
  readonly property color fg: "#d7d3d0"
  readonly property color ember: "#ff5a36"
  readonly property color deepEmber: "#dc4506"
  readonly property color amber: "#ffb000"

  readonly property string home: Quickshell.env("HOME")
  readonly property string dotFont: dotLoader.status === FontLoader.Ready ? dotLoader.name : "monospace"
  readonly property string monoFont: monoLoader.status === FontLoader.Ready ? monoLoader.name : "monospace"
  FontLoader { id: dotLoader; source: "file://" + lock.home + "/.config/omarchy/plugins/balazsorban44.varg-slab/fonts/Doto.ttf" }
  FontLoader { id: monoLoader; source: "file://" + lock.home + "/.config/omarchy/plugins/balazsorban44.varg-slab/fonts/SpaceMono-Regular.ttf" }

  readonly property var battery: UPower.displayDevice
  readonly property bool hasBattery: battery && battery.isPresent && battery.percentage > 0
  property real uptimeSeconds: 0
  FileView {
    id: uptimeFile
    path: "/proc/uptime"
    printErrors: false
    onLoaded: lock.uptimeSeconds = parseFloat(String(text()).split(" ")[0]) || 0
  }
  Timer { interval: 30000; running: true; repeat: true; onTriggered: uptimeFile.reload() }
  function fmtUptime(s) {
    var d = Math.floor(s / 86400), h = Math.floor((s % 86400) / 3600), m = Math.floor((s % 3600) / 60)
    if (d > 0) return d + "D " + h + "H"
    return h + "H " + m + "M"
  }
  function isoWeek(date) {
    var t = new Date(Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()))
    var day = t.getUTCDay() || 7
    t.setUTCDate(t.getUTCDate() + 4 - day)
    var yearStart = new Date(Date.UTC(t.getUTCFullYear(), 0, 1))
    return Math.ceil(((t - yearStart) / 86400000 + 1) / 7)
  }

  // Background: the theme's dithered still, with a dark fall-off at the bottom.
  Rectangle { anchors.fill: parent; color: lock.deepest }
  Image {
    anchors.fill: parent
    source: "file://" + lock.home + "/.local/state/omarchy/current/theme/still.png"
    fillMode: Image.PreserveAspectCrop
    smooth: false
    cache: false
    asynchronous: true
  }
  Rectangle {
    anchors.fill: parent
    gradient: Gradient {
      GradientStop { position: 0.4; color: "transparent" }
      GradientStop { position: 1.0; color: Qt.rgba(5 / 255, 4 / 255, 3 / 255, 0.75) }
    }
  }

  MouseArea {
    anchors.fill: parent
    hoverEnabled: true
    onClicked: { lock.wakeRequested(); lock.forcePasswordFocus() }
    onPositionChanged: lock.wakeRequested()
  }

  component Caps: Text {
    textFormat: Text.PlainText
    font.family: lock.monoFont
    font.pixelSize: 11
    font.letterSpacing: 2
    color: lock.muted
  }

  // Weekday runes, top right; today's in ember.
  Column {
    anchors.right: parent.right
    anchors.top: parent.top
    anchors.margins: 90
    spacing: 4
    Repeater {
      model: ["ᛗ", "ᛏ", "ᚹ", "ᚦ", "ᚠ", "ᛚ", "ᛊ"]
      Text {
        required property string modelData
        required property int index
        anchors.horizontalCenter: parent.horizontalCenter
        text: modelData
        textFormat: Text.PlainText
        font.family: "Noto Sans Runic"
        font.pixelSize: 64
        color: ((lock.now.getDay() + 6) % 7) === index ? lock.ember : lock.line
      }
    }
  }

  // Clock and field stats, bottom left.
  Column {
    anchors.left: parent.left
    anchors.bottom: parent.bottom
    anchors.margins: 80
    spacing: 22
    Text {
      text: Qt.formatTime(lock.now, "HH:mm")
      textFormat: Text.PlainText
      font.family: lock.dotFont
      font.weight: Font.Black
      font.pixelSize: 230
      font.letterSpacing: 8
      color: lock.fg
      lineHeight: 0.85
    }
    Row {
      spacing: 48
      Column { spacing: 6; visible: !!lock.hasBattery
        Caps { text: "BATTERY" }
        Caps { text: lock.hasBattery ? Math.round(lock.battery.percentage * 100) + "%" : ""; color: lock.fg; font.pixelSize: 20; font.letterSpacing: 1 } }
      Column { spacing: 6
        Caps { text: "UPTIME" }
        Caps { text: lock.fmtUptime(lock.uptimeSeconds); color: lock.fg; font.pixelSize: 20; font.letterSpacing: 1 } }
      Column { spacing: 6
        Caps { text: "DATE" }
        Caps { text: Qt.formatDate(lock.now, "ddd d MMM").toUpperCase(); color: lock.fg; font.pixelSize: 20; font.letterSpacing: 1 } }
      Column { spacing: 6
        Caps { text: "WEEK" }
        Caps { text: String(lock.isoWeek(lock.now)); color: lock.fg; font.pixelSize: 20; font.letterSpacing: 1 } }
    }
  }

  // Password as square dots, bottom right.
  Column {
    anchors.right: parent.right
    anchors.bottom: parent.bottom
    anchors.margins: 90
    spacing: 14
    Caps {
      anchors.right: parent.right
      text: lock.failureMessage.length > 0 ? lock.failureMessage.toUpperCase()
        : lock.authenticatingPassword ? "CHECKING"
        : (lock.userName + " · locked").toUpperCase()
      color: lock.failureMessage.length > 0 ? lock.deepEmber : lock.authenticatingPassword ? lock.amber : lock.muted
    }
    Rectangle {
      anchors.right: parent.right
      readonly property color state: lock.errorState ? lock.deepEmber : lock.authenticatingPassword ? lock.amber : lock.line
      width: dots.implicitWidth + 36
      height: 40
      color: Qt.rgba(13 / 255, 11 / 255, 9 / 255, 0.85)
      border.width: 1
      border.color: state
      Row {
        id: dots
        anchors.centerIn: parent
        spacing: 10
        readonly property int count: Math.max(10, lock.passwordText.length + 1)
        Repeater {
          model: dots.count
          Rectangle {
            required property int index
            readonly property bool filled: index < lock.passwordText.length
            readonly property bool cursor: index === lock.passwordText.length
            width: 10; height: 10
            color: lock.errorState ? lock.deepEmber : filled ? lock.fg : cursor ? lock.ember : lock.line
            opacity: cursor && blink.lit ? 0 : 1
          }
        }
      }
    }
  }
  Timer { id: blink; property bool lit: false; interval: 500; running: true; repeat: true; onTriggered: lit = !lit }

  // The real input: invisible, keeps focus and drives passwordText.
  LockInput {
    id: input
    lock: lock
    width: 1
    height: 1
    opacity: 0
    focus: true
  }
}
