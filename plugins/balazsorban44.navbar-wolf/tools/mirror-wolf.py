#!/usr/bin/env python3
"""Fill the left-facing wolf frames by mirroring their right-facing twins.

vendor/wolf/wolf32.txt is the hand-drawn source for the wolf. Only one side of
each mirrored pair is authored; this rewrites the other side in place so the
file always lists all 32 frames explicitly (build-sprites.py reads it as is).

  left1/2   = mirror(right1/2)
  upleft1/2 = mirror(upright1/2)
  dwleft1/2 = mirror(dwright1/2)
  ltogi1/2  = mirror(rtogi1/2)

Usage: tools/mirror-wolf.py   (run after editing any right-facing frame)
"""

import importlib.util
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "vendor" / "wolf" / "wolf32.txt"

spec = importlib.util.spec_from_file_location("build_sprites", HERE / "build-sprites.py")
bs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bs)

MIRRORS = {
    "left1": "right1", "left2": "right2",
    "upleft1": "upright1", "upleft2": "upright2",
    "dwleft1": "dwright1", "dwleft2": "dwright2",
    "ltogi1": "rtogi1", "ltogi2": "rtogi2",
}


def main():
    frames = bs.read_ascii(SOURCE)
    missing = [n for n in set(bs.FRAMES) - set(MIRRORS) if n not in frames]
    if missing:
        sys.exit(f"{SOURCE.name}: missing authored frames: {', '.join(sorted(missing))}")
    for target, source in MIRRORS.items():
        frames[target] = [row[::-1] for row in frames[source]]

    out = []
    for name in bs.FRAMES:
        out.append(f"== {name}")
        out += frames[name]
    SOURCE.write_text("\n".join(out) + "\n")
    print(f"mirrored {len(MIRRORS)} frames into {SOURCE.relative_to(HERE.parent)}")


if __name__ == "__main__":
    main()
