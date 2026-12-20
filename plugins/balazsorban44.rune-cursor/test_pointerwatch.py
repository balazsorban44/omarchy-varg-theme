import os
import struct
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pointerwatch as pw  # noqa: E402

DEVICES = """\
I: Bus=0003 Vendor=17ef Product=6139 Version=0111
N: Name="Lenovo Lenovo USB-A Unified Pairing Receiver"
H: Handlers=event5 mouse0 
B: PROP=0
B: EV=1f
B: KEY=7f0000 0 0 0 0
B: REL=1943
B: ABS=10000000000

I: Bus=0003 Vendor=17ef Product=6139 Version=0111
N: Name="Lenovo Keyboard"
H: Handlers=sysrq kbd leds event4 mouse9
B: KEY=10000 0 0 0 ffffffffffffffff
B: REL=1943

I: Bus=0018 Vendor=04f3 Product=31f9 Version=0100
N: Name="ELAN067C:00 04F3:31F9 Touchpad"
H: Handlers=event13 mouse2 
B: KEY=e520 10000 0 0 0 0
B: ABS=2e0800000000003

I: Bus=0019 Vendor=0000 Product=0001 Version=0000
N: Name="Power Button"
H: Handlers=kbd event0 
B: KEY=10000000000000 0

I: Bus=0003 Vendor=0000 Product=0000 Version=0000
N: Name="no left button"
H: Handlers=event20 mouse4 
B: KEY=60000 0 0 0 0
"""


def ev(t, etype, code, value):
    return (t, etype, code, value)


class ParseDevices(unittest.TestCase):
    def test_finds_pointers_only(self):
        found = pw.parse_devices(DEVICES)
        self.assertEqual(
            [(p, n, tap) for p, n, tap in found],
            [
                ("/dev/input/event5", "Lenovo Lenovo USB-A Unified Pairing Receiver", False),
                ("/dev/input/event13", "ELAN067C:00 04F3:31F9 Touchpad", True),
            ],
        )

    def test_keyboard_with_a_mouse_handler_is_skipped(self):
        paths = [p for p, _, _ in pw.parse_devices(DEVICES)]
        self.assertNotIn("/dev/input/event4", paths)
        self.assertNotIn("/dev/input/event0", paths)

    def test_key_bitmap(self):
        self.assertEqual(pw.key_bitmap("e520 10000 0 0 0 0") >> pw.BTN_LEFT & 1, 1)
        self.assertEqual(pw.key_bitmap("zz"), 0)
        self.assertEqual(pw.key_bitmap(""), 0)


class ParseEvents(unittest.TestCase):
    def test_decode_and_torn_tail(self):
        raw = struct.pack(pw.EVENT_FORMAT, 5, 500000, pw.EV_KEY, pw.BTN_LEFT, 1)
        raw += struct.pack(pw.EVENT_FORMAT, 5, 600000, pw.EV_REL, pw.REL_X, -3)
        events, rest = pw.parse_events(raw + b"abc")
        self.assertEqual(events, [(5.5, 1, 0x110, 1), (5.6, 2, 0, -3)])
        self.assertEqual(rest, b"abc")


class CursorPos(unittest.TestCase):
    def test_parse(self):
        self.assertEqual(pw.parse_cursorpos(b"1432, 861"), (1432, 861))
        self.assertEqual(pw.parse_cursorpos(b"-1920, 12\n"), (-1920, 12))
        self.assertEqual(pw.parse_cursorpos(b"10.4, 20.6"), (10, 21))

    def test_rejects_other_replies(self):
        for bad in (b"", b"unknown request", b"1, 2, 3", b"a, b"):
            self.assertIsNone(pw.parse_cursorpos(bad))


class Buttons(unittest.TestCase):
    def test_first_down_last_up(self):
        b = pw.ButtonTracker()
        self.assertEqual(b.update("a", pw.BTN_LEFT, True), "D")
        self.assertIsNone(b.update("b", pw.BTN_RIGHT, True))
        self.assertIsNone(b.update("a", pw.BTN_LEFT, False))
        self.assertEqual(b.update("b", pw.BTN_RIGHT, False), "U")

    def test_stray_release_is_silent(self):
        self.assertIsNone(pw.ButtonTracker().update("a", pw.BTN_LEFT, False))

    def test_vanished_device_releases(self):
        b = pw.ButtonTracker()
        b.update("a", pw.BTN_LEFT, True)
        self.assertEqual(b.drop("a"), "U")
        self.assertIsNone(b.drop("a"))

    def test_vanished_device_keeps_other_held(self):
        b = pw.ButtonTracker()
        b.update("a", pw.BTN_LEFT, True)
        b.update("b", pw.BTN_LEFT, True)
        self.assertIsNone(b.drop("a"))
        self.assertEqual(b.update("b", pw.BTN_LEFT, False), "U")


def touch(detector, start, end, x=(1000, 1000), y=(500, 500), extra=()):
    """Feed one touch; returns whether it ended as a tap."""
    t0 = start
    detector.feed(t0, pw.EV_ABS, pw.ABS_X, x[0])
    detector.feed(t0, pw.EV_ABS, pw.ABS_Y, y[0])
    detector.feed(t0, pw.EV_KEY, pw.BTN_TOUCH, 1)
    detector.feed(t0, pw.EV_SYN, 0, 0)
    for etype, code, value in extra:
        detector.feed((start + end) / 2, etype, code, value)
    detector.feed(end, pw.EV_ABS, pw.ABS_X, x[1])
    detector.feed(end, pw.EV_ABS, pw.ABS_Y, y[1])
    return detector.feed(end, pw.EV_KEY, pw.BTN_TOUCH, 0)


class Taps(unittest.TestCase):
    def setUp(self):
        self.d = pw.TapDetector(3000, 2000)

    def test_short_still_touch_is_a_tap(self):
        self.assertTrue(touch(self.d, 10.0, 10.1))

    def test_small_wobble_is_still_a_tap(self):
        self.assertTrue(touch(self.d, 10.0, 10.1, x=(1000, 1050)))  # 1.7 %

    def test_travel_is_not_a_tap(self):
        self.assertFalse(touch(self.d, 10.0, 10.1, x=(1000, 1100)))  # 3.3 %
        self.assertFalse(touch(self.d, 11.0, 11.1, y=(500, 570)))  # 3.5 %

    def test_long_touch_is_not_a_tap(self):
        self.assertFalse(touch(self.d, 10.0, 10.2))

    def test_second_finger_is_not_a_tap(self):
        extra = [(pw.EV_KEY, 0x14D, 1)]
        self.assertFalse(touch(self.d, 10.0, 10.1, extra=extra))

    def test_three_fingers_is_not_a_tap(self):
        self.assertFalse(touch(self.d, 10.0, 10.1, extra=[(pw.EV_KEY, 0x14E, 1)]))

    def test_fingers_already_down_before_touch_is_not_a_tap(self):
        self.d.feed(9.0, pw.EV_KEY, 0x14D, 1)
        self.assertFalse(touch(self.d, 10.0, 10.1))

    def test_physical_click_is_not_a_tap(self):
        extra = [(pw.EV_KEY, pw.BTN_LEFT, 1)]
        self.assertFalse(touch(self.d, 10.0, 10.1, extra=extra))

    def test_lifted_extra_fingers_allow_next_tap(self):
        touch(self.d, 10.0, 10.1, extra=[(pw.EV_KEY, 0x14D, 1)])
        self.d.feed(10.2, pw.EV_KEY, 0x14D, 0)
        self.assertTrue(touch(self.d, 11.0, 11.1))

    def test_release_without_touch_is_nothing(self):
        self.assertFalse(self.d.feed(1.0, pw.EV_KEY, pw.BTN_TOUCH, 0))


class PointerProcess(unittest.TestCase):
    def test_motion_buttons_and_tap_lines(self):
        buttons = pw.ButtonTracker()
        pointer = pw.Pointer("/dev/input/event13", "pad", pw.TapDetector(3000, 2000))
        moved, lines = pointer.process(
            [ev(1.0, pw.EV_ABS, pw.ABS_X, 1000), ev(1.0, pw.EV_ABS, pw.ABS_Y, 500),
             ev(1.0, pw.EV_KEY, pw.BTN_TOUCH, 1), ev(1.0, pw.EV_SYN, 0, 0),
             ev(1.05, pw.EV_KEY, pw.BTN_TOUCH, 0)],
            buttons,
        )
        self.assertTrue(moved)
        self.assertEqual(lines, ["T"])

    def test_button_press_and_release(self):
        buttons = pw.ButtonTracker()
        pointer = pw.Pointer("/dev/input/event5", "mouse")
        moved, lines = pointer.process(
            [ev(1.0, pw.EV_KEY, pw.BTN_LEFT, 1), ev(1.0, pw.EV_KEY, pw.BTN_LEFT, 2),
             ev(1.2, pw.EV_KEY, pw.BTN_LEFT, 0)],
            buttons,
        )
        self.assertFalse(moved)
        self.assertEqual(lines, ["D", "U"])

    def test_wheel_and_other_axes_are_not_motion(self):
        pointer = pw.Pointer("p", "mouse")
        moved, _ = pointer.process(
            [ev(1.0, pw.EV_REL, 0x08, 1), ev(1.0, pw.EV_ABS, 0x28, 1)], pw.ButtonTracker()
        )
        self.assertFalse(moved)

    def test_key_codes_are_ignored(self):
        pointer = pw.Pointer("p", "mouse")
        moved, lines = pointer.process([ev(1.0, pw.EV_KEY, 30, 1)], pw.ButtonTracker())
        self.assertEqual((moved, lines), (False, []))


class Pacing(unittest.TestCase):
    def test_idle_waits_for_the_fallback_only(self):
        p = pw.Pacer(100.0)
        p.queried(100.0, False)
        self.assertAlmostEqual(p.next_due(), 100.25)

    def test_event_queries_at_once_then_trails(self):
        p = pw.Pacer(100.0)
        p.queried(100.0, False)
        p.event(101.0)
        self.assertLessEqual(p.next_due(), 101.0)  # leading query, no wait
        p.queried(101.0, True)
        self.assertAlmostEqual(p.next_due(), 101.012)  # the trailing one
        p.queried(101.012, False)
        self.assertAlmostEqual(p.next_due(), 101.262)

    def test_burst_is_limited_to_one_query_per_8ms(self):
        p = pw.Pacer(100.0)
        p.queried(100.0, False)
        p.event(101.0)
        p.queried(101.0, True)
        p.event(101.002)
        self.assertAlmostEqual(p.next_due(), 101.008)

    def test_fallback_movement_starts_fast_polling_until_still(self):
        p = pw.Pacer(100.0)
        p.queried(100.0, False)
        p.queried(100.25, True)  # nobody sent an event, yet it moved
        self.assertTrue(p.fast)
        self.assertAlmostEqual(p.next_due(), 100.258)
        p.queried(100.258, True)
        p.queried(100.30, False)
        self.assertTrue(p.fast)  # still within 200 ms of the last movement
        p.queried(100.44, False)
        self.assertTrue(p.fast)
        p.queried(100.47, False)
        self.assertFalse(p.fast)
        self.assertAlmostEqual(p.next_due(), 100.72)

    def test_movement_with_input_does_not_start_fast_polling(self):
        p = pw.Pacer(100.0)
        p.queried(100.0, False)
        p.event(101.0)
        p.queried(101.0, True)
        self.assertFalse(p.fast)


if __name__ == "__main__":
    unittest.main()
