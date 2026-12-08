# /// script
# requires-python = ">=3.11"
# dependencies = ["numpy"]
# ///
"""Raw gray frames (w*h each) on stdin -> treeline.npy: per column, the first row that is not sky."""
import sys

import numpy as np

w, h, thr, out = int(sys.argv[1]), int(sys.argv[2]), float(sys.argv[3]), sys.argv[4]
data = np.frombuffer(sys.stdin.buffer.read(), dtype=np.uint8)
frames = data[: (len(data) // (w * h)) * w * h].reshape(-1, h, w).astype(np.float32) / 255
med = np.median(frames, axis=0)
sky = med > thr
line = np.zeros(w, dtype=np.int32)
for x in range(w):
    col = sky[:, x]
    y = 0
    while y < h and col[y]:
        y += 1
    line[x] = y
# light smoothing so single-pixel spikes don't make holes; keep tree tips
k = 3
pad = np.pad(line, k, mode="edge")
line = np.array([np.median(pad[i : i + 2 * k + 1]) for i in range(w)]).astype(np.int32)
np.save(out, line)
print("treeline rows: min", line.min(), "median", int(np.median(line)), "max", line.max(), file=sys.stderr)
