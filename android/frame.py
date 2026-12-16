"""Put a 1080x2410 Pixel 10 Pro screenshot into a drawn device frame (transparent PNG).

The screen is cut with the real panel outline (display-shape.txt). The body follows the
Pixel 10 Pro's front: 72.0 x 152.8 mm, a 65.7 x 146.5 mm panel with even ~3.2 mm borders
(glass bezel plus the polished rail), a centred punch-hole camera, and the power key
above the volume rocker on the right.

usage: uv run --with numpy --with pillow frame.py SCREENSHOT.png OUT.png
"""
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

src, out = sys.argv[1], sys.argv[2]
SS = 2                      # supersampling
W, H = 1080, 2410           # screenshot size
PX_MM = W / 65.7            # screen pixels per mm
BORDER = round(3.15 * PX_MM)  # panel edge to body edge
RAIL = round(1.45 * PX_MM)    # polished metal visible from the front
KEY = round(0.9 * PX_MM)      # how far the keys stand out of the rail
PAD = 90                      # room for keys and shadow
EXEC = Path(__file__).with_name("edge.py").read_text()
exec(EXEC[EXEC.index("def parse_path"):EXEC.index("    return np.array(pts)") + 25])  # parse_path only

shape = Path(__file__).with_name("display-shape.txt").read_text().strip()
outline = parse_path(shape) * (W / 1280)

CW, CH = W + 2 * (BORDER + PAD), H + 2 * (BORDER + PAD)
ox, oy = PAD + BORDER, PAD + BORDER          # screen origin on the canvas
s = SS


def rrect(draw, box, r, fill):
    draw.rounded_rectangle([v * s for v in box], radius=r * s, fill=fill)


def mask_of(fn):
    m = Image.new("L", (CW * s, CH * s), 0)
    fn(ImageDraw.Draw(m))
    return m


# Screen corner radius from the outline (first point sits where the top-left curve starts).
screen_r = float(outline[0][1])
body = (PAD, PAD, CW - PAD - 1, CH - PAD - 1)
body_r = screen_r + BORDER
glass = (PAD + RAIL, PAD + RAIL, CW - PAD - RAIL - 1, CH - PAD - RAIL - 1)
glass_r = body_r - RAIL

canvas = np.zeros((CH * s, CW * s, 4), np.float32)


def put(rgb, alpha):
    """Composite an RGB array (or colour) with an alpha mask (0..1) over the canvas."""
    a = alpha[..., None]
    canvas[..., :3] = canvas[..., :3] * (1 - a) + np.asarray(rgb, np.float32) * a
    canvas[..., 3:] = canvas[..., 3:] * (1 - a) + a


yy, xx = np.mgrid[0:CH * s, 0:CW * s].astype(np.float32) / s

# Shadow.
sh = mask_of(lambda d: rrect(d, body, body_r, 255)).filter(ImageFilter.GaussianBlur(28 * s))
sh = np.roll(np.asarray(sh, np.float32) / 255, 22 * s, axis=0)
put((0, 0, 0), sh * 0.55)

# Keys on the right rail: power above the volume rocker.
def key(y0, y1):
    return mask_of(lambda d: rrect(d, (CW - PAD - 6, y0, CW - PAD + KEY, y1), 5, 255))
keys = np.maximum(np.asarray(key(oy + 0.215 * H, oy + 0.285 * H), np.float32),
                  np.asarray(key(oy + 0.335 * H, oy + 0.475 * H), np.float32)) / 255
kshade = 70 + 60 * np.clip(1 - np.abs((xx - (CW - PAD + KEY * 0.4)) / (KEY + 4)), 0, 1)
put(np.stack([kshade, kshade, kshade * 1.03], -1), keys)

# Rail: dark polished aluminium, lit from the upper left.
rail = np.asarray(mask_of(lambda d: rrect(d, body, body_r, 255)), np.float32) / 255
cx, cy = CW / 2, CH / 2
edge_l = np.clip(1 - (xx - PAD) / RAIL, 0, 1)
edge_r = np.clip(1 - (CW - PAD - xx) / RAIL, 0, 1)
edge_t = np.clip(1 - (yy - PAD) / RAIL, 0, 1)
band = np.maximum.reduce([edge_l, edge_r, edge_t, np.clip(1 - (CH - PAD - yy) / RAIL, 0, 1)])
light = 0.55 + 0.45 * np.clip((cx - xx) / CW + (cy - yy) / CH + 0.4, 0, 1)
spec = np.exp(-((band - 0.55) / 0.18) ** 2) * light
base = 34 + 70 * spec
put(np.stack([base, base * 1.0, base * 1.04], -1), rail)

# Glass bezel.
gl = np.asarray(mask_of(lambda d: rrect(d, glass, glass_r, 255)), np.float32) / 255
put((6, 6, 7), gl)

# Screen, cut with the real panel outline.
scr = Image.open(src).convert("RGB").resize((W * s, H * s), Image.LANCZOS)
full = np.zeros((CH * s, CW * s, 3), np.float32)
full[oy * s:(oy + H) * s, ox * s:(ox + W) * s] = np.asarray(scr, np.float32)
poly = [((x + ox) * s, (y + oy) * s) for x, y in outline]
sm = np.asarray(mask_of(lambda d: d.polygon(poly, fill=255)), np.float32) / 255
put(full, sm)

# Punch-hole camera.
r, cy0 = 23, oy + 60
cam = np.asarray(mask_of(lambda d: d.ellipse([(ox + W / 2 - r) * s, (cy0 - r) * s, (ox + W / 2 + r) * s, (cy0 + r) * s], fill=255)), np.float32) / 255
put((2, 2, 3), cam)
lens = np.asarray(mask_of(lambda d: d.ellipse([(ox + W / 2 - 9) * s, (cy0 - 9) * s, (ox + W / 2 + 9) * s, (cy0 + 9) * s], fill=255)), np.float32) / 255
put((16, 18, 26), lens)
glint = np.asarray(mask_of(lambda d: d.ellipse([(ox + W / 2 - 5) * s, (cy0 - 6) * s, (ox + W / 2 - 1) * s, (cy0 - 2) * s], fill=255)), np.float32) / 255
put((90, 95, 120), glint * 0.6)

canvas[..., 3] *= 255
img = Image.fromarray(np.clip(canvas, 0, 255).astype(np.uint8), "RGBA")
img = img.resize((CW, CH), Image.LANCZOS)
img.save(out, optimize=True)
print(out, img.size)
