import QtQuick
import Quickshell
import Quickshell.Hyprland
import Quickshell.Io
import Quickshell.Networking
import Quickshell.Services.Pipewire
import Quickshell.Services.UPower
import qs.Commons

// Varg slab contents: ᛟ menu · rune workspaces · dot-matrix clock · VOL/NET/BAT
// dot meters · one ember live dot. The slab surface itself is drawn by the
// Varg bar behind the center box; this widget is transparent.
Item {
  id: root

  property var bar
  property string moduleName
  property var settings
  property string fixedEdge: "center"

  readonly property color fg: "#d7d3d0"
  readonly property color muted: "#827c77"
  readonly property color dim: "#473d39"
  readonly property color line: "#2f2722"
  readonly property color ember: "#ff5a36"
  readonly property string runeFont: "Noto Sans Runic"
  readonly property string dotFont: dotLoader.status === FontLoader.Ready ? dotLoader.name : "monospace"
  readonly property string monoFont: monoLoader.status === FontLoader.Ready ? monoLoader.name : "monospace"

  FontLoader { id: dotLoader; source: Qt.resolvedUrl("fonts/Doto.ttf") }
  FontLoader { id: monoLoader; source: Qt.resolvedUrl("fonts/SpaceMono-Regular.ttf") }

  implicitWidth: row.implicitWidth
  implicitHeight: bar ? bar.barSize : 30

  function run(cmd) { if (root.bar) root.bar.run(cmd) }
  function toggle(id) { root.run("omarchy-shell shell toggle " + id) }

  // ---- live dot sources
  property bool hasNotifications: false
  property bool updatesAvailable: false
  readonly property var battery: UPower.displayDevice
  readonly property bool hasBattery: !!battery && battery.isPresent
  readonly property real batteryLevel: hasBattery ? battery.percentage : 0
  readonly property bool batteryLow: hasBattery && UPower.onBattery && batteryLevel <= 0.10
  readonly property bool live: hasNotifications || updatesAvailable || batteryLow

  FileView {
    path: Quickshell.env("HOME") + "/.local/state/omarchy/notifications/live.json"
    watchChanges: true
    printErrors: false
    onFileChanged: reload()
    onLoaded: {
      var rows = []
      try { rows = JSON.parse(text()) } catch (e) { rows = [] }
      root.hasNotifications = Array.isArray(rows) && rows.length > 0
    }
  }
  Process {
    id: updateCheck
    command: ["omarchy-update-available"]
    onExited: (code) => root.updatesAvailable = code === 0
  }
  Timer { interval: 6 * 3600 * 1000; running: true; repeat: true; triggeredOnStart: true; onTriggered: updateCheck.running = true }

  // ---- data
  readonly property var sink: Pipewire.defaultAudioSink
  PwObjectTracker { objects: root.sink ? [root.sink] : [] }
  readonly property real volume: sink && sink.audio ? (sink.audio.muted ? 0 : sink.audio.volume) : 0

  readonly property var wifiDevice: {
    var devices = Networking.devices ? Networking.devices.values : []
    var fallback = null
    for (var i = 0; i < devices.length; i++) {
      if (!devices[i] || devices[i].type !== DeviceType.Wifi) continue
      if (devices[i].connected) return devices[i]
      if (!fallback) fallback = devices[i]
    }
    return fallback
  }
  readonly property real signal: {
    var nets = wifiDevice && wifiDevice.networks ? wifiDevice.networks.values : []
    for (var i = 0; i < nets.length; i++) {
      if (nets[i] && nets[i].connected) {
        var s = Number(nets[i].signalStrength) || 0
        return s > 1 ? s / 100 : s
      }
    }
    return wifiDevice && wifiDevice.connected ? 0.5 : 0
  }

  property date now: new Date()
  Timer { interval: 1000; running: true; repeat: true; onTriggered: root.now = new Date() }

  // ---- workspaces (same monitor and dispatch rules as omarchy.workspaces)
  readonly property var runes: ["ᚠ", "ᚢ", "ᚦ", "ᚨ", "ᚱ", "ᚲ", "ᚷ", "ᚹ", "ᚺ", "ᚾ"]
  readonly property var monitor: {
    var window = root.QsWindow.window
    var screen = window ? window.screen : null
    return screen ? Hyprland.monitorFor(screen) : Hyprland.focusedMonitor
  }
  readonly property string monitorName: monitor ? monitor.name : ""
  readonly property int activeId: monitor && monitor.activeWorkspace ? monitor.activeWorkspace.id : -1
  readonly property int block: activeId > 0 ? Math.floor((activeId - 1) / 10) : 0
  readonly property var shownIds: {
    var base = block * 10
    var ids = [base + 1, base + 2, base + 3, base + 4, base + 5]
    var values = Hyprland.workspaces.values
    for (var i = 0; i < values.length; i++) {
      var id = values[i].id
      if (id > base && id <= base + 10 && ids.indexOf(id) === -1) ids.push(id)
    }
    return ids.sort(function(a, b) { return a - b })
  }
  function occupied(id) {
    var values = Hyprland.workspaces.values
    for (var i = 0; i < values.length; i++)
      if (values[i].id === id) return values[i].toplevels && values[i].toplevels.values.length > 0
    return false
  }
  function focusWorkspace(id) {
    root.run("hyprctl dispatch " + Util.shellQuote("o.workspaces.focus(" + ((id - 1) % 10 + 1) + ", \"" + root.monitorName + "\")"))
  }
  Connections {
    target: Hyprland
    function onRawEvent(event) {
      var name = event ? String(event.name) : ""
      if (name === "workspacev2" || name === "moveworkspacev2" || name === "changeworkspaceid" || name === "openwindow" || name === "closewindow") {
        Hyprland.refreshMonitors()
        Hyprland.refreshWorkspaces()
      }
    }
  }

  // ---- pieces
  component Rule: Rectangle { width: 1; height: Style.space(14); color: root.line; anchors.verticalCenter: parent ? parent.verticalCenter : undefined }

  component Label: Text {
    textFormat: Text.PlainText
    font.family: root.monoFont
    font.pixelSize: Style.space(9)
    font.letterSpacing: 1.5
    color: root.muted
    anchors.verticalCenter: parent ? parent.verticalCenter : undefined
  }

  component Meter: Item {
    id: meter
    property string label: ""
    property int dots: 8
    property real value: 0
    property string panel: ""
    signal scrolled(int direction)
    readonly property int lit: Math.round(Math.max(0, Math.min(1, value)) * dots)
    implicitWidth: meterRow.implicitWidth
    implicitHeight: Style.space(20)
    anchors.verticalCenter: parent ? parent.verticalCenter : undefined
    Row {
      id: meterRow
      spacing: Style.space(5)
      anchors.verticalCenter: parent.verticalCenter
      Label { text: meter.label }
      Row {
        spacing: Style.space(2)
        anchors.verticalCenter: parent.verticalCenter
        Repeater {
          model: meter.dots
          Rectangle {
            required property int index
            width: Style.space(3); height: Style.space(3)
            color: index < meter.lit ? root.fg : root.line
          }
        }
      }
    }
    MouseArea {
      anchors.fill: parent
      cursorShape: Qt.PointingHandCursor
      onClicked: if (meter.panel) root.toggle(meter.panel)
      onWheel: (wheel) => meter.scrolled(wheel.angleDelta.y > 0 ? 1 : -1)
    }
  }

  Row {
    id: row
    anchors.verticalCenter: parent.verticalCenter
    spacing: Style.space(16)

    Text {
      text: "ᛟ"
      textFormat: Text.PlainText
      font.family: root.runeFont
      font.pixelSize: Style.space(15)
      color: menuArea.containsMouse ? root.ember : root.fg
      anchors.verticalCenter: parent.verticalCenter
      MouseArea {
        id: menuArea
        anchors.fill: parent
        anchors.margins: -Style.space(4)
        hoverEnabled: true
        cursorShape: Qt.PointingHandCursor
        acceptedButtons: Qt.LeftButton | Qt.RightButton
        onClicked: (mouse) => mouse.button === Qt.RightButton
          ? root.run("xdg-terminal-exec")
          : root.run("omarchy-shell shell toggle omarchy.menu '{\"menu\":\"root\"}'")
      }
    }

    Row {
      spacing: Style.space(8)
      anchors.verticalCenter: parent.verticalCenter
      Repeater {
        model: root.shownIds
        Item {
          required property int modelData
          readonly property bool active: modelData === root.activeId
          width: runeText.implicitWidth
          height: Style.space(24)
          Text {
            id: runeText
            anchors.centerIn: parent
            text: root.runes[(modelData - 1) % 10]
            textFormat: Text.PlainText
            font.family: root.runeFont
            font.pixelSize: Style.space(14)
            color: parent.active ? root.ember : (root.occupied(parent.modelData) ? root.fg : root.dim)
          }
          Rectangle {
            visible: parent.active
            width: Style.space(3); height: Style.space(3)
            color: root.ember
            anchors.horizontalCenter: parent.horizontalCenter
            anchors.bottom: parent.bottom
          }
          MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: root.focusWorkspace(parent.modelData) }
        }
      }
    }

    Rule {}

    Text {
      text: Qt.formatTime(root.now, "HH:mm")
      textFormat: Text.PlainText
      font.family: root.dotFont
      font.weight: Font.Black
      font.pixelSize: Style.space(22)
      font.letterSpacing: 2
      color: root.fg
      anchors.verticalCenter: parent.verticalCenter
      MouseArea { anchors.fill: parent; cursorShape: Qt.PointingHandCursor; onClicked: root.toggle("omarchy.clock") }
    }

    Rule {}

    Meter {
      label: "VOL"; dots: 8; value: root.volume; panel: "omarchy.audio"
      onScrolled: (d) => root.run("omarchy-audio-output-volume " + (d > 0 ? "raise" : "lower"))
    }
    Meter { label: "NET"; dots: 4; value: root.signal; panel: "omarchy.network" }
    Meter { visible: root.hasBattery; label: "BAT"; dots: 10; value: root.batteryLevel; panel: "omarchy.power" }

    Rectangle {
      visible: root.live
      width: Style.space(5); height: width; radius: width / 2
      color: root.ember
      anchors.verticalCenter: parent.verticalCenter
      MouseArea {
        anchors.fill: parent
        anchors.margins: -Style.space(5)
        cursorShape: Qt.PointingHandCursor
        onClicked: {
          if (root.updatesAvailable) root.toggle("omarchy.system-update")
          else if (root.batteryLow) root.toggle("omarchy.power")
          else root.run("omarchy-shell notifications showHistory")
        }
      }
    }
  }
}
