#!/usr/bin/env python3
"""Dump one oneko character to editable ASCII frames: '.' empty, 'o' fill, '#' ink.

Usage: tools/dump-ascii.py dog > vendor/wolf/wolf32.txt
"""
import importlib.util
import sys
from pathlib import Path

spec = importlib.util.spec_from_file_location("bs", Path(__file__).with_name("build-sprites.py"))
bs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bs)

character = sys.argv[1] if len(sys.argv) > 1 else "dog"
for name in bs.FRAMES:
    mask, ink = bs.load_frame(character, name)
    print(f"== {name}")
    for y in range(bs.SIZE):
        print("".join("#" if ink[y][x] else ("o" if mask[y][x] else ".") for x in range(bs.SIZE)))
