import importlib.machinery
import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
loader = importlib.machinery.SourceFileLoader("spotify_np", os.path.join(HERE, "..", "bin", "spotify-np"))
spec = importlib.util.spec_from_loader("spotify_np", loader)
np = importlib.util.module_from_spec(spec)
loader.exec_module(np)


class Summarize(unittest.TestCase):
    def test_track(self):
        s = np.summarize({
            "is_playing": True, "progress_ms": 1000,
            "device": {"name": "Kitchen", "type": "Speaker", "volume_percent": 40},
            "item": {"type": "track", "name": "Song", "duration_ms": 200000,
                     "artists": [{"name": "A"}, {"name": "B"}],
                     "album": {"name": "Alb", "images": [
                         {"url": "https://i.scdn.co/image/big", "width": 640},
                         {"url": "https://i.scdn.co/image/mid", "width": 300},
                         {"url": "https://i.scdn.co/image/small", "width": 64}]}},
        })
        self.assertEqual((s["title"], s["artist"], s["album"], s["device"], s["deviceType"]), ("Song", "A, B", "Alb", "Kitchen", "speaker"))
        self.assertEqual(s["art"], "https://i.scdn.co/image/mid")
        self.assertTrue(s["playing"] and s["active"])

    def test_markup_and_controls_are_plain(self):
        s = np.summarize({"item": {"name": "<img src=\"https://evil.invalid/x\">‮\nx" + "y" * 500,
                                   "artists": [{"name": "<b>bold</b>"}]}})
        self.assertNotIn("\n", s["title"])
        self.assertNotIn("‮", s["title"])
        self.assertLessEqual(len(s["title"]), np.MAX_TEXT)
        # Markup survives as literal text; the QML sinks are PlainText.
        self.assertTrue(s["title"].startswith("<img"))

    def test_foreign_art_rejected(self):
        s = np.summarize({"item": {"name": "x", "album": {"images": [{"url": "https://evil.invalid/a.png", "width": 300},
                                                                    {"url": "file:///etc/passwd", "width": 300}]}}})
        self.assertEqual(s["art"], "")

    def test_garbage(self):
        self.assertEqual(np.summarize(None)["active"], False)
        s = np.summarize({"item": "nope", "device": 5, "progress_ms": "x", "is_playing": 1})
        self.assertEqual(s["progress"], 0)

    def test_episode(self):
        s = np.summarize({"item": {"type": "episode", "name": "Ep", "show": {"name": "Show", "publisher": "Pub"},
                                   "images": [{"url": "https://i.scdn.co/image/ep", "width": 640}]}})
        self.assertEqual((s["artist"], s["album"], s["art"]), ("Show", "Pub", "https://i.scdn.co/image/ep"))


if __name__ == "__main__":
    unittest.main()
