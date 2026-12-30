#!/usr/bin/env python3
"""Write the "varg-runes" Xcursor theme: an ember rune for the arrow and the link hand.

    make_cursor_theme.py <outdir>           writes <outdir>/varg-runes/
    make_cursor_theme.py <outdir> --check   reads the files back, verifies sizes
                                            and hotspots, writes a PNG preview

Everything else (text, resize, grab ...) comes from the theme it inherits.
The Xcursor file format is written by hand; Pillow only draws the rune.
"""

import os
import struct
import sys
import zlib

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

THEME = "varg-runes"
INHERITS = "Adwaita"
SIZES = (24, 32, 36, 48, 64, 72, 96)

EMBER = (0xFF, 0x5A, 0x36)
RUNE = "ᛒ"
FONT = "/usr/share/fonts/noto/NotoSansRunic-Regular.ttf"
SUPERSAMPLE = 8

# name -> (font size at nominal 24: 18 is the size the shell plugin warms it up at, the other names that are the same file)
CURSORS = {
    "left_ptr": (18, ("default", "arrow", "top_left_arrow")),
    "pointer": (20, ("hand1", "hand2", "pointing_hand")),
}

XCUR_MAGIC = b"Xcur"
XCUR_VERSION = 0x10000
IMAGE_TYPE = 0xFFFD0002
FILE_HEADER = 16
IMAGE_HEADER = 36
TOC_ENTRY = 12


def render(size, font_px):
    """Premultiplied ARGB pixels of the rune, its ink centred in the image."""
    n = SUPERSAMPLE
    big = size * n
    mask = Image.new("L", (big, big), 0)
    font = ImageFont.truetype(FONT, round(font_px * size / 24 * n))
    ImageDraw.Draw(mask).text((big / 2, big / 2), RUNE, fill=255, font=font, anchor="mm")
    # The site thins the rune by eating 0.4 px of its edge at 24 px.
    eat = max(1, round(0.4 / 24 * font.size))
    mask = mask.filter(ImageFilter.MinFilter(2 * eat + 1))
    x0, y0, x1, y1 = mask.getbbox()
    mask = ImageChops.offset(mask, round((big - x0 - x1) / 2), round((big - y0 - y1) / 2))
    coverage = mask.resize((size, size), Image.BOX).tobytes()
    return [(a << 24) | sum(round(c * a / 255) << shift for c, shift in zip(EMBER, (16, 8, 0))) for a in coverage]


def tip(pixels, size):
    """The top left tip of the rune's ink, which is the hotspot."""
    inked = [i for i, p in enumerate(pixels) if p >> 24 > 100]
    return min(i % size for i in inked), min(i // size for i in inked)


def encode(font_px):
    """One cursor file: one image per nominal size, hotspot at its top left tip."""
    chunks = []
    for size in SIZES:
        pixels = render(size, font_px)
        header = struct.pack("<9I", IMAGE_HEADER, IMAGE_TYPE, size, 1, size, size, *tip(pixels, size), 0)
        chunks.append((size, header + struct.pack("<%dI" % (size * size), *pixels)))
    position = FILE_HEADER + TOC_ENTRY * len(chunks)
    toc = b""
    body = b""
    for size, chunk in chunks:
        toc += struct.pack("<3I", IMAGE_TYPE, size, position + len(body))
        body += chunk
    return struct.pack("<4s3I", XCUR_MAGIC, FILE_HEADER, XCUR_VERSION, len(chunks)) + toc + body


def decode(data):
    """Parse a cursor file into [(nominal, width, height, xhot, yhot, delay, pixels)]."""
    magic, header, version, count = struct.unpack_from("<4s3I", data, 0)
    if magic != XCUR_MAGIC or header != FILE_HEADER or version != XCUR_VERSION:
        raise ValueError("bad Xcursor header")
    images = []
    for i in range(count):
        kind, subtype, position = struct.unpack_from("<3I", data, FILE_HEADER + TOC_ENTRY * i)
        if kind != IMAGE_TYPE:
            raise ValueError("unexpected chunk type %#x" % kind)
        head, ctype, csub, cversion, w, h, xhot, yhot, delay = struct.unpack_from("<9I", data, position)
        if (head, ctype, csub, cversion) != (IMAGE_HEADER, IMAGE_TYPE, subtype, 1):
            raise ValueError("chunk header does not match its TOC entry")
        pixels = struct.unpack_from("<%dI" % (w * h), data, position + IMAGE_HEADER)
        images.append((subtype, w, h, xhot, yhot, delay, pixels))
    return images


def write_theme(outdir):
    root = os.path.join(outdir, THEME)
    cursors = os.path.join(root, "cursors")
    os.makedirs(cursors, exist_ok=True)
    with open(os.path.join(root, "index.theme"), "w") as handle:
        handle.write(
            "[Icon Theme]\nName=Varg Runes\n"
            "Comment=The rune Berkanan for the arrow and the link hand\n"
            "Inherits=%s\n" % INHERITS
        )
    for name, (font_px, aliases) in CURSORS.items():
        with open(os.path.join(cursors, name), "wb") as handle:
            handle.write(encode(font_px))
        for alias in aliases:
            path = os.path.join(cursors, alias)
            if os.path.lexists(path):
                os.remove(path)
            os.symlink(name, path)  # relative: same directory
    return root


def png(width, height, rgb):
    """A minimal 8-bit RGB PNG from a flat list of (r, g, b)."""
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    rows = b"".join(
        b"\x00" + bytes(c for px in rgb[y * width:(y + 1) * width] for c in px) for y in range(height)
    )
    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">2I5B", width, height, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(rows, 9))
        + chunk(b"IEND", b"")
    )


def preview(root):
    """Both cursors at every size, on a light and a dark ground, hotspot marked."""
    grounds = ((236, 232, 228), (22, 20, 18))
    rows = []
    for name in CURSORS:
        with open(os.path.join(root, "cursors", name), "rb") as handle:
            images = decode(handle.read())
        for ground in grounds:
            rows.append((ground, images))
    pad = 12
    width = pad + sum(img[1] + pad for img in rows[0][1])
    cell = max(img[2] for img in rows[0][1]) + 2 * pad
    height = cell * len(rows)
    canvas = [(0, 0, 0)] * (width * height)
    for r, (ground, images) in enumerate(rows):
        for y in range(cell):
            for x in range(width):
                canvas[(r * cell + y) * width + x] = ground
        mark = tuple(255 - c if abs(c - 128) > 60 else 0 for c in ground)
        x0 = pad
        for _, w, h, xhot, yhot, _, pixels in images:
            y0 = r * cell + pad
            for y in range(h):
                for x in range(w):
                    if x == xhot or y == yhot:  # a thin cross through the hotspot
                        canvas[(y0 + y) * width + x0 + x] = tuple((a + 2 * b) // 3 for a, b in zip(ground, mark))
            for y in range(h):
                for x in range(w):
                    argb = pixels[y * w + x]
                    a = argb >> 24
                    if a == 0:
                        continue
                    under = canvas[(y0 + y) * width + x0 + x]
                    src = ((argb >> 16) & 255, (argb >> 8) & 255, argb & 255)  # premultiplied
                    canvas[(y0 + y) * width + x0 + x] = tuple(
                        min(255, s + round(u * (255 - a) / 255)) for s, u in zip(src, under)
                    )
            x0 += w + pad
    return png(width, height, canvas)


def check(outdir):
    root = os.path.join(outdir, THEME)
    problems = []

    with open(os.path.join(root, "index.theme")) as handle:
        theme = handle.read()
    for line in ("Name=Varg Runes", "Inherits=%s" % INHERITS):
        if line not in theme.splitlines():
            problems.append("index.theme lacks %r" % line)

    for name, (font_px, aliases) in CURSORS.items():
        for each in (name,) + aliases:
            path = os.path.join(root, "cursors", each)
            if not os.path.exists(path):
                problems.append("%s is missing" % each)
                continue
            if os.path.islink(path) and os.path.isabs(os.readlink(path)):
                problems.append("%s is an absolute symlink" % each)
        with open(os.path.join(root, "cursors", name), "rb") as handle:
            images = decode(handle.read())
        if tuple(img[0] for img in images) != SIZES:
            problems.append("%s: sizes are %s" % (name, [img[0] for img in images]))
        for nominal, w, h, xhot, yhot, _, pixels in images:
            if (w, h) != (nominal, nominal) or (xhot, yhot) != tip(pixels, nominal):
                problems.append("%s %d: image %dx%d hotspot %d,%d" % (name, nominal, w, h, xhot, yhot))
            if pixels[0] != 0:
                problems.append("%s %d: corner is not transparent" % (name, nominal))
            if any(((p >> 16) & 255) > p >> 24 or ((p >> 8) & 255) > p >> 24 or (p & 255) > p >> 24 for p in pixels):
                problems.append("%s %d: a pixel is not premultiplied" % (name, nominal))
            xs = [i % w for i, p in enumerate(pixels) if p >> 24 > 100]
            ys = [i // w for i, p in enumerate(pixels) if p >> 24 > 100]
            off = max(abs((min(v) + max(v) + 1) / 2 - hot) for v, hot in ((xs, w / 2), (ys, h / 2)))
            if off > 1:
                problems.append("%s %d: rune is %.1f px off the centre" % (name, nominal, off))
    target = os.path.join(outdir, THEME + "-preview.png")
    with open(target, "wb") as handle:
        handle.write(preview(root))
    return problems, target


def main(argv):
    args = [a for a in argv if not a.startswith("--")]
    if len(args) != 1:
        sys.stderr.write(__doc__)
        return 2
    outdir = args[0]
    if "--check" in argv:
        problems, target = check(outdir)
        for problem in problems:
            print("FAIL", problem)
        print("preview:", target)
        print("ok" if not problems else "%d problem(s)" % len(problems))
        return 1 if problems else 0
    print(write_theme(outdir))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
