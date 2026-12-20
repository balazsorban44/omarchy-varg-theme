"""Render the Varg ember edge line as an RGBA overlay (assets/edge.png).

The line hugs the right screen edge at full width, then thins out through the
rounded corners and a little way along the top and bottom edges until it fades.
The still lock wallpaper draws it as a bitmap. The live wallpaper moves the line with the
tilt, so it draws its own from a second file, FIELD.png: each pixel's signed distance to
the panel outline, as gray = 32 + 16 * px. Its shader (FRAG_EDGE in HomeWallpaper) repeats
WIDTH, EXTEND, TAPER and the corner extent: change them in both.

The corner is not a circle: it follows the panel outline from
`cmd overlay lookup android android:string/config_mainDisplayShape`, saved in
display-shape.txt (an SVG-like path in panel pixels, 1280 wide on the Pixel 10 Pro).

usage: uv run --with numpy --with pillow --with scipy edge.py OUT.png [FIELD.png]
"""
import re
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import distance_transform_edt

out = sys.argv[1]
W, H = 1080, 2410
PANEL_W = 1280
WIDTH = 6.0      # px, along the straight edge
EXTEND = 170.0   # px past the corner along the top/bottom edge, where the line ends
TAPER = 300.0    # px over which it thins from full width to nothing
EMBER = (0xFF, 0x5A, 0x36)
SS = 4           # supersampling for anti-aliasing
STRIP = 420      # only the right-hand strip carries the line


def parse_path(d):
    """Relative m/c/v/h/l/z path -> list of absolute points (cubics flattened)."""
    toks = re.findall(r"[a-zA-Z]|-?\d*\.?\d+(?:e-?\d+)?", d)
    pts, cur, cmd, i = [], np.zeros(2), None, 0
    nums = lambda n: [float(t) for t in toks[i:i + n]]
    while i < len(toks):
        if toks[i].isalpha():
            cmd = toks[i]
            i += 1
            if cmd in "zZ":
                continue
        if cmd == "m":
            cur = cur + nums(2); i += 2; pts.append(cur.copy()); cmd = "l"
        elif cmd == "l":
            cur = cur + nums(2); i += 2; pts.append(cur.copy())
        elif cmd == "v":
            cur = cur + [0, nums(1)[0]]; i += 1; pts.append(cur.copy())
        elif cmd == "h":
            cur = cur + [nums(1)[0], 0]; i += 1; pts.append(cur.copy())
        elif cmd == "c":
            x1, y1, x2, y2, x, y = nums(6); i += 6
            p0, p1, p2, p3 = cur, cur + [x1, y1], cur + [x2, y2], cur + [x, y]
            for t in np.linspace(0, 1, 9)[1:]:
                pts.append((1 - t) ** 3 * p0 + 3 * (1 - t) ** 2 * t * p1 + 3 * (1 - t) * t ** 2 * p2 + t ** 3 * p3)
            cur = p3
        else:
            raise ValueError(f"unsupported path command {cmd!r}")
    return np.array(pts)


shape = Path(__file__).with_name("display-shape.txt").read_text().strip()
pts = parse_path(shape) * (W / PANEL_W)

# Screen mask of the right strip, supersampled.
x0 = W - STRIP
img = Image.new("L", (STRIP * SS, H * SS), 0)
ImageDraw.Draw(img).polygon([((x - x0) * SS, y * SS) for x, y in pts], fill=255)
inside = np.asarray(img) > 127
# Pad with off-screen pixels above, below and to the right so the distance
# transform sees the physical edges (the strip's left side stays open).
padded = np.pad(inside, ((1, 1), (0, 1)), constant_values=False)
dist = distance_transform_edt(padded)[1:-1, :-1] / SS   # px to the screen edge

# How far the corner reaches: first row where the right-most column is on screen.
C = float(np.argmax(inside[:, -1])) / SS
print(f"corner extent {C:.0f}px")

ys, xs = np.mgrid[0:H * SS, 0:STRIP * SS].astype(np.float64)
ys = (ys + 0.5) / SS
xs = (xs + 0.5) / SS + x0

# Position along the edge, measured from where the corner meets the top (or
# bottom) edge: negative along the top, 0..C*pi/2 round the corner, then down.
yy = np.where(ys < H / 2, ys, H - ys)
cx, cy = W - C, C
theta = np.arctan2(xs - cx, cy - yy)
s = np.where(xs < cx, xs - cx,
     np.where(yy < cy, C * np.clip(theta, 0, np.pi / 2), C * np.pi / 2 + (yy - cy)))

t = np.clip((s + EXTEND) / TAPER, 0, 1)
width = WIDTH * t * t * (3 - 2 * t)

band = inside & (dist <= width)
alpha_ss = band * np.clip(width, 0, 1)              # sub-pixel widths fade out
alpha = alpha_ss.reshape(H, SS, STRIP, SS).mean(axis=(1, 3))

rgba = np.zeros((H, W, 4), np.uint8)
rgba[..., 0], rgba[..., 1], rgba[..., 2] = EMBER
rgba[:, x0:, 3] = np.round(alpha * 255).astype(np.uint8)
Image.fromarray(rgba, "RGBA").save(out, optimize=True)
print(f"{out}: {W}x{H}")

if len(sys.argv) > 2:
    img = Image.new("L", ((W + 2) * SS, (H + 2) * SS), 0)   # 1 px of off-screen all round
    ImageDraw.Draw(img).polygon([((x + 1) * SS, (y + 1) * SS) for x, y in pts], fill=255)
    inside = np.asarray(img) > 127
    inside = inside & np.pad(np.ones((H * SS, W * SS), bool), SS)
    signed = np.where(inside, distance_transform_edt(inside) - 0.5, 0.5 - distance_transform_edt(~inside)) / SS
    signed = signed.reshape(H + 2, SS, W + 2, SS).mean(axis=(1, 3))[1:-1, 1:-1]
    # The path's rounding errors add up to 1.5 px by the left side; the panel is symmetric.
    signed[:, :W // 2] = signed[:, :W // 2 - 1:-1]
    Image.fromarray(np.clip(np.round(32 + 16 * signed), 0, 255).astype(np.uint8), "L").save(sys.argv[2], optimize=True)
