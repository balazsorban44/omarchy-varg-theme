import QtQuick
import Quickshell.Io
import qs.Ui
import qs.Commons
import qs.Commons as Commons

// Spotify now playing, from the Spotify Web API: shows the track on any
// device of the account (Connect speakers, Chromecast, phone), not only local
// MPRIS players. bin/spotify-np does the network work and caches it, so one
// fetch serves the widget on every monitor. It also writes
// ~/.local/state/spotify-now-playing/now.json, which varg-bar's glyph strips
// read to run their equalizer.
//
// left = play/pause · middle = next · scroll = previous/next · right = card
BarWidget {
  id: root
  moduleName: "balazsorban44.spotify-now-playing"

  Translations { id: strings; directory: Qt.resolvedUrl("i18n") }

  readonly property color fg: bar ? bar.foreground : "white"
  readonly property string fontFamily: bar ? bar.fontFamily : Style.font.family
  readonly property string helper: String(Qt.resolvedUrl("bin/spotify-np")).replace(/^file:\/\//, "")

  // Last good status from the helper.
  property var np: ({})
  property bool signedOut: false
  property bool signingIn: false
  property string lastError: ""
  property real fetchedAt: 0
  property real now: Date.now()

  readonly property bool active: !!np.active && (np.title || "") !== ""
  readonly property bool playing: active && !!np.playing
  readonly property string title: np.title || ""
  readonly property string artist: np.artist || ""
  readonly property real progress: {
    if (!active || !np.duration) return 0
    var ms = (np.progress || 0) + (playing ? Math.max(0, now - fetchedAt) : 0)
    return Math.max(0, Math.min(1, ms / np.duration))
  }
  readonly property string deviceGlyph: {
    switch (np.deviceType) {
    case "speaker": case "avr": case "stb": return "\u{F04C3}"
    case "castvideo": case "castaudio": return "\u{F0118}"
    case "smartphone": case "tablet": return "\u{F011C}"
    case "tv": return "\u{F0502}"
    case "computer": return "\u{F0322}"
    default: return "\u{F0387}"
    }
  }

  property bool popupOpen: false
  readonly property bool acceptsUnderFullscreen: true
  function close() { popupOpen = false }
  property real maxLabelWidth: setting("maxLabelWidth", 200)

  visible: active || signedOut
  implicitWidth: visible ? row.implicitWidth + Style.space(14) : 0
  implicitHeight: barSize

  // --- polling -------------------------------------------------------------

  function apply(text) {
    var r
    try { r = JSON.parse(String(text || "").trim()) } catch (e) { return }
    if (!r || typeof r !== "object") return
    if (r.ok) {
      np = r
      fetchedAt = Date.now()
      now = fetchedAt
      signedOut = false
      lastError = ""
      poll.interval = r.playing ? 3000 : 10000
    } else if (r.error === "auth") {
      np = ({})
      signedOut = true
      poll.interval = 30000
    } else if (r.error === "rate") {
      lastError = "rate"
      poll.interval = Math.max(5, Math.min(600, r.retryAfter || 30)) * 1000
    } else {
      lastError = String(r.error || "")
      poll.interval = 15000
    }
  }

  function refresh() { if (!statusProc.running) statusProc.running = true }

  Process {
    id: statusProc
    command: [root.helper, "status"]
    stdout: StdioCollector { waitForEnd: true; onStreamFinished: root.apply(text) }
  }

  Timer {
    id: poll
    interval: 3000
    repeat: true
    running: !!root.bar && !root.bar.sessionLocked
    triggeredOnStart: true
    onTriggered: root.refresh()
  }

  // Interpolates the progress bar between polls, only while the card shows it.
  Timer {
    interval: 500
    repeat: true
    running: root.popupOpen && root.playing
    onTriggered: root.now = Date.now()
  }

  Process {
    id: controlProc
    property string action: ""
    command: [root.helper, action]
    stdout: StdioCollector {
      waitForEnd: true
      onStreamFinished: {
        var r
        try { r = JSON.parse(String(text || "").trim()) } catch (e) { r = null }
        if (r && !r.ok) root.lastError = String(r.error || "")
        settle.restart()
      }
    }
  }
  // Spotify takes a moment to report the change.
  Timer { id: settle; interval: 600; onTriggered: root.refresh() }

  function control(action) {
    if (controlProc.running || !active) return
    if (action === "toggle") action = playing ? "pause" : "play"
    // Optimistic: flip the glyph now rather than after the next poll.
    if (action === "play" || action === "pause") {
      var copy = Object.assign({}, np)
      copy.playing = action === "play"
      copy.progress = (np.progress || 0) + (playing ? Math.max(0, Date.now() - fetchedAt) : 0)
      np = copy
      fetchedAt = Date.now()
    }
    controlProc.action = action
    controlProc.running = true
  }

  Process {
    id: loginProc
    command: [root.helper, "login"]
    onExited: { root.signingIn = false; root.refresh() }
  }

  function signIn() {
    if (loginProc.running) return
    signingIn = true
    loginProc.running = true
  }

  // omarchy-shell balazsorban44.spotify-now-playing <method>, for keybindings.
  ShellIpc {
    target: "balazsorban44.spotify-now-playing"

    function toggleCard(): void { if (root.active) root.popupOpen = !root.popupOpen }
    function openCard(): void { if (root.active) root.popupOpen = true }
    function closeCard(): void { root.popupOpen = false }
    function playPause(): void { root.control("toggle") }
    function next(): void { root.control("next") }
    function previous(): void { root.control("previous") }
    function refresh(): void { root.broadcast("refresh") }
  }

  // --- bar -----------------------------------------------------------------

  Row {
    id: row
    anchors.centerIn: parent
    spacing: Style.space(6)

    Text {
      id: glyph
      textFormat: Text.PlainText
      anchors.verticalCenter: parent.verticalCenter
      text: "\u{F04C7}"
      property real dim: root.playing ? 1 : 1.6
      color: Qt.darker(root.bar ? root.bar.barForeground : "white", dim)
      font.family: root.bar ? root.fontFamily : Style.font.family
      font.pixelSize: Style.font.body
      Behavior on dim {
        enabled: !root.bar || !!root.bar.foregroundAnimationEnabled
        NumberAnimation { duration: Style.duration(160) }
      }
    }

    Item {
      id: scrollClip
      width: Math.min(root.maxLabelWidth, labelText.implicitWidth)
      height: glyph.height
      clip: true
      anchors.verticalCenter: parent.verticalCenter
      visible: !root.vertical && root.active

      Text {
        id: labelText
        textFormat: Text.PlainText
        text: root.title + (root.artist ? "  ·  " + root.artist : "")
        color: Qt.darker(root.bar ? root.bar.barForeground : "white", root.playing ? 1 : 1.4)
        font.family: root.bar ? root.fontFamily : Style.font.family
        font.pixelSize: Style.font.body
        anchors.verticalCenter: parent.verticalCenter

        property bool needsScroll: implicitWidth > scrollClip.width

        NumberAnimation on x {
          id: scrollAnim
          running: labelText.needsScroll && root.playing && root.visible && !!root.bar && !root.bar.barHidden
            && !root.underFullscreen && !root.bar.sessionLocked && !root.popupOpen && !root.vertical && !Style.reduceMotion
          onRunningChanged: if (!running) labelText.x = 0
          loops: Animation.Infinite
          duration: Style.duration(Math.max(6000, labelText.implicitWidth * 25))
          from: scrollClip.width
          to: -labelText.implicitWidth
          easing.type: Easing.Linear
        }
      }
    }
  }

  MouseArea {
    anchors.fill: parent
    hoverEnabled: true
    cursorShape: Qt.PointingHandCursor
    acceptedButtons: Qt.LeftButton | Qt.RightButton | Qt.MiddleButton

    onClicked: function(mouse) {
      if (root.signedOut) { root.signIn(); return }
      if (mouse.button === Qt.MiddleButton) root.control("next")
      else if (mouse.button === Qt.RightButton) root.popupOpen = !root.popupOpen
      else root.control("toggle")
    }
    onWheel: function(wheel) {
      if (wheel.angleDelta.y > 0) root.control("previous")
      else if (wheel.angleDelta.y < 0) root.control("next")
    }
    onEntered: if (root.bar) root.bar.showTooltip(root, root.tooltip)
    onExited: if (root.bar) root.bar.hideTooltip(root)
  }

  readonly property string tooltip: {
    if (signedOut) return signingIn ? strings.t("signingIn") : strings.t("signIn")
    if (!active) return ""
    var line = title + (artist ? " — " + artist : "")
    return np.device ? strings.t("onDevice").arg(line).arg(np.device) : line
  }

  // --- card ----------------------------------------------------------------

  PopupCard {
    id: popup
    anchorItem: root
    bar: root.bar
    owner: root
    open: root.popupOpen
    contentWidth: popup.fittedContentWidth(Style.space(320))
    contentHeight: popup.fittedContentHeight(column.implicitHeight)

    Column {
      id: column
      anchors.fill: parent
      spacing: Style.space(10)

      Row {
        spacing: Style.space(10)
        width: parent.width

        BorderSurface {
          width: Style.space(64)
          height: Style.space(64)
          radius: Style.spacing.labelGap
          color: Style.normalFillFor(root.fg, Commons.Color.accent)
          borderSpec: Border.controlSpec("normal", root.fg, Commons.Color.accent)

          // Fetched only while the card is visible (one card per monitor).
          SizedImage {
            id: albumArt
            anchors.fill: parent
            anchors.margins: Style.space(2)
            crop: true
            cache: false
            url: popup.visible && root.np.art ? root.np.art : ""
            visible: String(url) !== ""
          }

          Text {
            textFormat: Text.PlainText
            anchors.centerIn: parent
            visible: albumArt.status !== Image.Ready
            text: "\u{F04C7}"
            color: root.fg
            font.family: root.fontFamily
            font.pixelSize: Style.font.displayLarge
          }
        }

        Column {
          spacing: Style.space(4)
          width: parent.width - Style.space(74)

          Text {
            textFormat: Text.PlainText
            text: root.title || strings.t("nothingPlaying")
            color: root.fg
            font.family: root.fontFamily
            font.pixelSize: Style.font.subtitle
            font.bold: true
            elide: Text.ElideRight
            width: parent.width
          }
          Text {
            textFormat: Text.PlainText
            text: root.artist
            color: Qt.darker(root.fg, 1.3)
            font.family: root.fontFamily
            font.pixelSize: Style.font.bodySmall
            elide: Text.ElideRight
            width: parent.width
            visible: text !== ""
          }
          Text {
            textFormat: Text.PlainText
            text: root.np.album || ""
            color: Qt.darker(root.fg, 1.6)
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
            elide: Text.ElideRight
            width: parent.width
            visible: text !== ""
          }
          Text {
            textFormat: Text.PlainText
            text: root.np.device ? root.deviceGlyph + "  " + root.np.device : ""
            color: Commons.Color.accent
            font.family: root.fontFamily
            font.pixelSize: Style.font.caption
            elide: Text.ElideRight
            width: parent.width
            visible: text !== ""
          }
        }
      }

      // Progress.
      Item {
        width: parent.width
        height: Math.max(2, Style.space(3))
        visible: root.active && (root.np.duration || 0) > 0
        Rectangle { anchors.fill: parent; radius: height / 2; color: Qt.darker(root.fg, 3) }
        Rectangle {
          width: parent.width * root.progress
          height: parent.height
          radius: height / 2
          color: Commons.Color.accent
        }
      }

      Row {
        anchors.horizontalCenter: parent.horizontalCenter
        spacing: Style.space(6)
        LayoutMirroring.enabled: false
        LayoutMirroring.childrenInherit: true

        Button {
          iconText: "\u{F04AE}"
          foreground: root.fg
          horizontalPadding: Style.spacing.controlPaddingX
          verticalPadding: Style.spacing.controlPaddingY
          enabled: root.active
          opacity: enabled ? 1.0 : 0.4
          onClicked: root.control("previous")
        }
        Button {
          iconText: root.playing ? "\u{F03E4}" : "\u{F040A}"
          foreground: root.fg
          horizontalPadding: Style.spacing.panelGap
          verticalPadding: Style.spacing.controlPaddingY
          iconSize: Style.font.iconLarge
          enabled: root.active
          opacity: enabled ? 1.0 : 0.4
          onClicked: root.control("toggle")
        }
        Button {
          iconText: "\u{F04AD}"
          foreground: root.fg
          horizontalPadding: Style.spacing.controlPaddingX
          verticalPadding: Style.spacing.controlPaddingY
          enabled: root.active
          opacity: enabled ? 1.0 : 0.4
          onClicked: root.control("next")
        }
      }

      Text {
        textFormat: Text.PlainText
        width: parent.width
        horizontalAlignment: Text.AlignHCenter
        wrapMode: Text.WordWrap
        visible: root.lastError === "premium"
        text: strings.t("premium")
        color: Qt.darker(root.fg, 1.4)
        font.family: root.fontFamily
        font.pixelSize: Style.font.caption
      }
    }
  }
}
