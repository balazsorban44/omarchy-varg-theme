# /// script
# requires-python = ">=3.11"
# dependencies = ["numpy"]
# ///
"""Ember dither: raw rgb24 frames on stdin -> dithered rgb24 frames on stdout.

Neutral tones go through a 3-step ramp (near-black, dark brown, grey); orange
pixels (the larches) go to ember. Ordered (Bayer 8x8) dither keeps a static
scene from shimmering frame to frame.
"""
import argparse
import sys

import numpy as np

p = argparse.ArgumentParser()
p.add_argument("--w", type=int, required=True)
p.add_argument("--h", type=int, required=True)
p.add_argument("--gamma", type=float, default=1.35, help=">1 crushes shadows")
p.add_argument("--lift", type=float, default=0.0, help="added to luma before ramp")
p.add_argument("--lo", type=float, default=0.14, help="luma mapped to black (fixed for the clip)")
p.add_argument("--hi", type=float, default=0.45, help="luma mapped to the top of the ramp")
p.add_argument("--ember-hue", type=float, nargs=2, default=(12.0, 48.0))
p.add_argument("--ember-sat", type=float, default=0.38)
p.add_argument("--ember-boost", type=float, default=1.6)
p.add_argument("--fog-ember", type=float, default=0.0, help="tint brightest fog toward ember (0-1)")
a = p.parse_args()

RAMP = np.array([[5, 4, 3], [47, 39, 34], [130, 124, 119]], dtype=np.uint8)
DEEP = np.array([220, 69, 6], dtype=np.uint8)   # ulf red, for weak ember
EMBER = np.array([255, 90, 54], dtype=np.uint8)

b8 = np.array([0,32,8,40,2,34,10,42,48,16,56,24,50,18,58,26,12,44,4,36,14,46,6,38,60,28,52,20,62,30,54,22,
               3,35,11,43,1,33,9,41,51,19,59,27,49,17,57,25,15,47,7,39,13,45,5,37,63,31,55,23,61,29,53,21],
              dtype=np.float32).reshape(8, 8)
B = (b8 + 0.5) / 64.0
thr = np.tile(B, (a.h // 8 + 1, a.w // 8 + 1))[: a.h, : a.w]

n = a.w * a.h * 3
out = sys.stdout.buffer
inp = sys.stdin.buffer
while True:
    buf = inp.read(n)
    if len(buf) < n:
        break
    f = np.frombuffer(buf, dtype=np.uint8).reshape(a.h, a.w, 3).astype(np.float32) / 255.0
    r, g, bl = f[..., 0], f[..., 1], f[..., 2]
    mx, mn = f.max(-1), f.min(-1)
    sat = np.where(mx > 1e-4, (mx - mn) / np.maximum(mx, 1e-4), 0)
    # hue in degrees
    d = np.maximum(mx - mn, 1e-6)
    hue = np.where(mx == r, ((g - bl) / d) % 6, np.where(mx == g, (bl - r) / d + 2, (r - g) / d + 4)) * 60.0
    luma = 0.2126 * r + 0.7152 * g + 0.0722 * bl

    # ember mask: orange hue, saturated, not too dark
    h0, h1 = a.ember_hue
    hue_w = np.clip(1 - np.maximum(h0 - hue, hue - h1) / 8.0, 0, 1)
    em = hue_w * np.clip((sat - a.ember_sat) / 0.25, 0, 1) * np.clip((mx - 0.18) / 0.2, 0, 1)
    em = np.clip(em * a.ember_boost, 0, 1)

    # neutral ramp
    v = np.clip((luma - a.lo) / (a.hi - a.lo) + a.lift, 0, 1) ** a.gamma
    q = v * (len(RAMP) - 1)
    idx = np.clip(np.floor(q + thr), 0, len(RAMP) - 1).astype(np.int64)
    rgb = RAMP[idx]

    # ember overrides: strong -> EMBER, medium -> DEEP, dithered
    strong = em > thr
    medium = (em * 1.8 > thr) & ~strong & (idx > 0)
    rgb[medium] = DEEP
    rgb[strong] = EMBER
    if a.fog_ember > 0:
        hot = (v > 0.85) & (np.clip((v - 0.85) / 0.15, 0, 1) * a.fog_ember > thr)
        rgb[hot] = EMBER
    out.write(np.ascontiguousarray(rgb).tobytes())
