"""Darken a Varg wallpaper crop for the phone, frame by frame (raw RGB in -> raw RGB out).

- gamma on luminance: mids darker, blacks unchanged, so grey UI text reads on it
- sky (above the treeline, found from the clip's mean frame): dither dots mostly gone
- tree tips: the bright fringe along the treeline softened

usage: grade.py SRC CROP_X W H MODE(sky|plain) [--preview OUT.png --at SECONDS]
       without --preview it streams graded rgb24 frames to stdout.
"""
import subprocess
import sys

import numpy as np

src, cx, W, H, mode = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), sys.argv[5]
preview = sys.argv[sys.argv.index("--preview") + 1] if "--preview" in sys.argv else None
at = sys.argv[sys.argv.index("--at") + 1] if "--at" in sys.argv else "5"

GAMMA = 1.35        # >1 darkens mid-tones
FOG = 0.25          # highlight roll-off: the fog comes down, the dark trees do not
SKY_KEEP = 0.12     # what is left of the sky dots
EDGE_BAND = (-12, 46)  # px around the treeline where highlights are softened
EDGE_KEEP = 0.75

crop = f"crop={W}:{H}:{cx}:0"


def frames(extra=""):
    cmd = ["ffmpeg", "-v", "error", "-i", src, "-vf", crop + extra, "-f", "rawvideo", "-pix_fmt", "rgb24", "-"]
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE)
    n = W * H * 3
    while True:
        b = p.stdout.read(n)
        if len(b) < n:
            break
        yield np.frombuffer(b, np.uint8).reshape(H, W, 3)


def treeline():
    """Per-column y of the highest tree tips.

    Sky dots are isolated single pixels (ordered dither); tree texture has bright
    pixels that touch. Count touching bright pixels over sampled frames and take
    the first row per column where they become common.
    """
    acc, k = np.zeros((H, W), np.float32), 0
    for f in frames(",fps=2"):
        b = f.astype(np.int16).mean(axis=2) > 24
        touch = np.zeros_like(b)
        touch[1:] |= b[:-1]; touch[:-1] |= b[1:]
        touch[:, 1:] |= b[:, :-1]; touch[:, :-1] |= b[:, 1:]
        acc += b & touch
        k += 1
    dens = acc / k
    r = 4
    cs = np.cumsum(np.pad(dens, ((r, r), (0, 0)), mode="edge"), axis=0)
    sm = (cs[2 * r:] - cs[:-2 * r])[:H] / (2 * r)
    tl = np.argmax(sm > 0.12, axis=0).astype(np.float32)
    pad = 10
    tp = np.pad(tl, pad, mode="edge")
    tl = np.array([tp[i:i + 2 * pad + 1].min() for i in range(W)])
    tl = np.convolve(np.pad(tl, 6, mode="edge"), np.ones(13) / 13, mode="valid")
    return tl


def build_masks():
    """Weights by distance to the treeline: where isolated dots go, and where tips soften."""
    if mode != "sky":
        return None, None
    tl = treeline()
    y = np.arange(H, dtype=np.float32)[:, None]
    d = y - tl[None, :]                          # <0 above the treeline
    # Isolated dots fade out from 40 px into the trees up to the sky; clusters stay.
    sky = np.clip((40 - d) / 50, 0, 1)
    # Tip highlights soften most just under the line, easing out over ~90 px.
    soft = np.clip(1 - np.abs(d - 12) / 90, 0, 1) ** 1.5
    return sky, soft


sky_w, soft_w = build_masks()


def grade(f):
    x = f.astype(np.float32)
    l = x.mean(axis=2) / 255
    x *= np.power(np.maximum(l, 1e-4), GAMMA - 1)[..., None]
    t = np.clip((l - 0.2) / 0.45, 0, 1)
    x *= (1 - FOG * t * t * (3 - 2 * t))[..., None]
    if sky_w is not None:
        b = l > 24 / 255
        nb = np.zeros_like(b)
        nb[1:] |= b[:-1]; nb[:-1] |= b[1:]
        nb[:, 1:] |= b[:, :-1]; nb[:, :-1] |= b[:, 1:]
        isolated = b & ~nb
        g = np.ones((H, W), np.float32)
        g[isolated] = 1 - sky_w[isolated] * (1 - SKY_KEEP)
        bright = np.clip((l - 0.22) / 0.3, 0, 1)
        g *= 1 - soft_w * bright * (1 - EDGE_KEEP)
        x *= g[..., None]
    return np.clip(x + 0.5, 0, 255).astype(np.uint8)


if preview:
    from PIL import Image
    cmd = ["ffmpeg", "-v", "error", "-ss", at, "-i", src, "-vf", crop, "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"]
    f = np.frombuffer(subprocess.run(cmd, capture_output=True).stdout, np.uint8).reshape(H, W, 3)
    Image.fromarray(np.hstack([f, grade(f)])).save(preview)
else:
    out = sys.stdout.buffer
    for f in frames():
        out.write(grade(f).tobytes())
