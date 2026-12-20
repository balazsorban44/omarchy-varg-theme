#!/usr/bin/env python3
"""Report where the pointer is and whether a button is down, one event per line.

    P <x> <y>   the pointer is at this global layout position (changed)
    D           the first button went down
    U           the last button came up
    T           a tap on a touchpad (the kernel sends no button for it)

The position comes from Hyprland's request socket ("cursorpos"), not from the
devices, so it is the same position the compositor draws and clicks with. The
devices only say *when* to ask. While nothing is moving, nothing is asked,
except every 250 ms, because a keyboard daemon moves the pointer through
hyprctl without any mouse event.

Only pointer devices are opened (a mouse handler and BTN_LEFT, no letter
keys). Nothing is logged or written to disk, and only the motion axes and the
button / touch codes below are ever looked at.

Runs unprivileged: /dev/input/event* is readable by the `input` group.
"""

import fcntl
import glob
import os
import re
import select
import signal
import socket
import struct
import sys
import time

EV_SYN, EV_KEY, EV_REL, EV_ABS = 0x00, 0x01, 0x02, 0x03

BTN_LEFT, BTN_RIGHT, BTN_MIDDLE = 0x110, 0x111, 0x112
BUTTONS = (BTN_LEFT, BTN_RIGHT, BTN_MIDDLE)
BTN_TOUCH = 0x14A
# BTN_TOOL_QUINTTAP, DOUBLETAP, TRIPLETAP, QUADTAP: more than one finger down.
MULTI_FINGER = (0x148, 0x14D, 0x14E, 0x14F)

REL_X, REL_Y = 0x00, 0x01
ABS_X, ABS_Y = 0x00, 0x01
ABS_MT_POSITION_X, ABS_MT_POSITION_Y = 0x35, 0x36
MOTION = {
    EV_REL: (REL_X, REL_Y),
    EV_ABS: (ABS_X, ABS_Y, ABS_MT_POSITION_X, ABS_MT_POSITION_Y),
}

# A device with these keys is a typing keyboard (KEY_Q, KEY_A, KEY_SPACE),
# whatever else it claims to be. Those are never opened.
KEYBOARD_KEYS = (16, 30, 57)

# struct input_event { struct timeval time; __u16 type, code; __s32 value; }
EVENT_FORMAT = "llHHi"
EVENT_SIZE = struct.calcsize(EVENT_FORMAT)

# EVIOCGABS(axis): _IOR('E', 0x40 + axis, struct input_absinfo), 6 x s32.
ABSINFO_FORMAT = "6i"


def eviocgabs(axis):
    return 0x80000000 | (struct.calcsize(ABSINFO_FORMAT) << 16) | (ord("E") << 8) | (0x40 + axis)


TAP_MAX_SECONDS = 0.180
TAP_MAX_TRAVEL = 0.03  # of the axis range

MIN_GAP = 0.008  # at most one query per 8 ms
TRAIL = 0.012  # the last event is followed by a query this much later
FALLBACK = 0.25  # a query every 250 ms with no input at all
QUIET = 0.2  # fast polling ends after this long without movement
RESCAN = 3.0


def key_bitmap(value):
    """Parse a /proc `B:` bitmap: hex words, most significant first."""
    bits = 0
    for word in value.split():
        try:
            bits = (bits << 64) | int(word, 16)
        except ValueError:
            return 0
    return bits


def parse_devices(text):
    """Return (path, name, can_tap) for every pointer device in /proc/bus/input/devices."""
    found = []
    for block in text.split("\n\n"):
        handlers, keys, absolute, name = "", "", "", ""
        for line in block.splitlines():
            if line.startswith("H: Handlers="):
                handlers = line.split("=", 1)[1]
            elif line.startswith("B: KEY="):
                keys = line.split("=", 1)[1]
            elif line.startswith("B: ABS="):
                absolute = line.split("=", 1)[1]
            elif line.startswith("N: Name="):
                name = line.split("=", 1)[1].strip().strip('"')
        words = handlers.split()
        event = next((w for w in words if w.startswith("event")), None)
        if event is None or not any(w.startswith("mouse") for w in words):
            continue
        key_bits = key_bitmap(keys)
        if not key_bits & (1 << BTN_LEFT):
            continue
        if all(key_bits & (1 << code) for code in KEYBOARD_KEYS):
            continue
        abs_bits = key_bitmap(absolute)
        can_tap = bool(
            key_bits & (1 << BTN_TOUCH) and abs_bits & (1 << ABS_X) and abs_bits & (1 << ABS_Y)
        )
        found.append(("/dev/input/" + event, name or event, can_tap))
    return found


def parse_events(buf):
    """Split a read buffer into [(t, type, code, value)] and the torn tail."""
    events = []
    offset = 0
    while offset + EVENT_SIZE <= len(buf):
        sec, usec, etype, code, value = struct.unpack_from(EVENT_FORMAT, buf, offset)
        events.append((sec + usec / 1e6, etype, code, value))
        offset += EVENT_SIZE
    return events, buf[offset:]


_CURSORPOS = re.compile(rb"^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$")


def parse_cursorpos(data):
    """Parse Hyprland's "1432, 861" reply; anything else is None."""
    match = _CURSORPOS.match(data)
    if not match:
        return None
    return round(float(match.group(1))), round(float(match.group(2)))


class ButtonTracker:
    """D when the first button goes down anywhere, U when the last comes up."""

    def __init__(self):
        self.held = set()

    def _edge(self, before):
        after = bool(self.held)
        if after and not before:
            return "D"
        if before and not after:
            return "U"
        return None

    def update(self, device, code, down):
        before = bool(self.held)
        if down:
            self.held.add((device, code))
        else:
            self.held.discard((device, code))
        return self._edge(before)

    def drop(self, device):
        before = bool(self.held)
        self.held = {item for item in self.held if item[0] != device}
        return self._edge(before)


class TapDetector:
    """Spots a one-finger tap in a touchpad's raw event stream.

    A tap is a touch that is short, hardly moves, and has no physical click or
    second finger in it.
    """

    def __init__(self, x_range, y_range):
        self.x_range = max(1, x_range)
        self.y_range = max(1, y_range)
        self.down_at = None
        self.tainted = False
        self.fresh = False
        self.bounds = None
        self.x = self.y = None
        self.multi = set()

    def _extend(self):
        if self.x is None or self.y is None:
            return
        if self.bounds is None:
            self.bounds = [self.x, self.x, self.y, self.y]
        else:
            b = self.bounds
            b[0], b[1] = min(b[0], self.x), max(b[1], self.x)
            b[2], b[3] = min(b[2], self.y), max(b[3], self.y)

    def feed(self, t, etype, code, value):
        """Feed one event; True when it completes a tap."""
        if etype == EV_ABS and code in (ABS_X, ABS_Y):
            if code == ABS_X:
                self.x = value
            else:
                self.y = value
            if self.down_at is not None and not self.fresh:
                self._extend()
        elif etype == EV_SYN:
            # The first frame of a touch carries its start position, whatever
            # order the axes and BTN_TOUCH came in.
            if self.fresh and self.down_at is not None:
                self.fresh = False
                self._extend()
        elif etype == EV_KEY:
            if code == BTN_TOUCH and value == 1:
                self.down_at = t
                self.tainted = bool(self.multi)
                self.fresh = True
                self.bounds = None
            elif code == BTN_TOUCH and value == 0 and self.down_at is not None:
                started, self.down_at = self.down_at, None
                return self._is_tap(t - started)
            elif code in MULTI_FINGER:
                if value:
                    self.multi.add(code)
                    if self.down_at is not None:
                        self.tainted = True
                else:
                    self.multi.discard(code)
            elif code in BUTTONS and self.down_at is not None:
                self.tainted = True
        return False

    def _is_tap(self, duration):
        if self.tainted or duration >= TAP_MAX_SECONDS:
            return False
        if self.bounds is None:
            return True
        x0, x1, y0, y1 = self.bounds
        return max((x1 - x0) / self.x_range, (y1 - y0) / self.y_range) < TAP_MAX_TRAVEL


class Pointer:
    """One open pointer device: turns its events into output lines."""

    def __init__(self, path, name, taps=None):
        self.path = path
        self.name = name
        self.taps = taps
        self.pending = b""

    def process(self, events, buttons):
        """Return (moved, lines) for a batch of events."""
        moved = False
        lines = []
        for t, etype, code, value in events:
            if code in MOTION.get(etype, ()):
                moved = True
            elif etype == EV_KEY and code in BUTTONS and value != 2:
                edge = buttons.update(self.path, code, value == 1)
                if edge:
                    lines.append(edge)
            if self.taps is not None and self.taps.feed(t, etype, code, value):
                lines.append("T")
        return moved, lines


class Pacer:
    """When to ask Hyprland for the position next. Pure; the caller owns the clock."""

    def __init__(self, now):
        self.last = now - 1.0
        self.pending = False  # an event has not been followed by a query yet
        self.trail = None  # a query is owed once this time has passed
        self.fast = False  # something without input (a keyboard daemon) is moving it
        self.moved_at = now

    def event(self, now):
        self.pending = True
        self.trail = now + TRAIL

    def next_due(self):
        gap = self.last + MIN_GAP
        due = self.last + FALLBACK
        if self.pending or self.fast:
            due = min(due, gap)
        if self.trail is not None:
            due = min(due, max(self.trail, gap))
        return due

    def queried(self, now, changed):
        driven = self.pending or (self.trail is not None and now >= self.trail)
        self.last = now
        self.pending = False
        if self.trail is not None and now >= self.trail:
            self.trail = None
        if changed:
            self.moved_at = now
            if not driven:
                self.fast = True
        elif self.fast and now - self.moved_at >= QUIET:
            self.fast = False


def hypr_socket():
    runtime = os.environ.get("XDG_RUNTIME_DIR", "")
    signature = os.environ.get("HYPRLAND_INSTANCE_SIGNATURE", "")
    if runtime and signature:
        return "%s/hypr/%s/.socket.sock" % (runtime, signature)
    # No signature (started outside the session): take the newest instance.
    found = glob.glob("%s/hypr/*/.socket.sock" % runtime)
    return max(found, key=os.path.getmtime) if found else None


def query_cursor(path):
    if not path:
        return None
    data = b""
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
            sock.settimeout(0.05)
            sock.connect(path)
            sock.sendall(b"cursorpos")
            while len(data) < 256:
                chunk = sock.recv(64)
                if not chunk:
                    break
                data += chunk
    except OSError:
        return None
    return parse_cursorpos(data)


def abs_range(fd, axis):
    try:
        buf = bytearray(struct.calcsize(ABSINFO_FORMAT))
        fcntl.ioctl(fd, eviocgabs(axis), buf)
        _, low, high, _, _, _ = struct.unpack(ABSINFO_FORMAT, buf)
        return high - low
    except OSError:
        return 0


def discover():
    try:
        with open("/proc/bus/input/devices") as handle:
            return parse_devices(handle.read())
    except OSError:
        return []


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    parent = os.getppid()
    sock_path = hypr_socket()

    poller = select.poll()
    poller.register(sys.stdout.fileno(), 0)  # still reports POLLERR/POLLHUP when the reader is gone
    devices = {}  # fd -> Pointer
    buttons = ButtonTracker()
    pacer = Pacer(time.monotonic())
    position = None
    out = []

    def close(fd):
        pointer = devices.pop(fd)
        try:
            poller.unregister(fd)
            os.close(fd)
        except (OSError, KeyError):
            pass
        edge = buttons.drop(pointer.path)
        if edge:
            out.append(edge)

    def rescan():
        wanted = {path: (name, tap) for path, name, tap in discover()}
        open_paths = {p.path: fd for fd, p in devices.items()}
        for path, fd in open_paths.items():
            if path not in wanted:
                close(fd)
        for path in set(wanted) - set(open_paths):
            try:
                fd = os.open(path, os.O_RDONLY | os.O_NONBLOCK)
            except OSError:
                continue
            name, can_tap = wanted[path]
            taps = None
            if can_tap:
                x_range, y_range = abs_range(fd, ABS_X), abs_range(fd, ABS_Y)
                if x_range > 0 and y_range > 0:
                    taps = TapDetector(x_range, y_range)
            devices[fd] = Pointer(path, name, taps)
            poller.register(fd, select.POLLIN)

    def ask():
        nonlocal position
        found = query_cursor(sock_path)
        changed = found is not None and found != position
        if changed:
            position = found
            out.append("P %d %d" % found)
        pacer.queried(time.monotonic(), changed)

    rescan_due = 0.0
    ask()
    while True:
        now = time.monotonic()
        if now >= rescan_due:
            rescan()
            rescan_due = now + RESCAN
        timeout = max(0.0, min(pacer.next_due(), rescan_due) - now)
        for fd, mask in poller.poll(timeout * 1000):
            if fd == sys.stdout.fileno():
                return 0
            if fd not in devices:
                continue
            try:
                chunk = os.read(fd, EVENT_SIZE * 64)
            except BlockingIOError:
                continue
            except OSError:
                close(fd)
                continue
            if not chunk:
                close(fd)
                continue
            pointer = devices[fd]
            events, pointer.pending = parse_events(pointer.pending + chunk)
            moved, lines = pointer.process(events, buttons)
            out.extend(lines)
            if moved or lines:
                pacer.event(time.monotonic())
        now = time.monotonic()
        if os.getppid() != parent:
            return 0
        if now >= pacer.next_due():
            ask()
        if out:
            sys.stdout.write("\n".join(out) + "\n")
            sys.stdout.flush()
            out.clear()


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (KeyboardInterrupt, BrokenPipeError):
        # The shell closed our stdout or stopped us. Normal shutdown; point
        # stdout at /dev/null so the interpreter's own flush stays quiet.
        os.dup2(os.open(os.devnull, os.O_WRONLY), sys.stdout.fileno())
        sys.exit(0)
