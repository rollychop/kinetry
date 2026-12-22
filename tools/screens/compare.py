#!/usr/bin/env python3
"""Compares two folders of screenshots pixel by pixel.

    python3 -I tools/screens/compare.py BASE_DIR NEW_DIR [--strict]

BASE_DIR is usually a checkout of ci-screens-main, NEW_DIR this build's app/build/screens. Files with the
same bytes match. Otherwise both PNGs are decoded (standard library only: zlib, no Pillow) and compared as
RGBA pixels. Prints every PNG that is missing, added, a different size or has changed pixels. With --strict
the exit code is 1 when anything differs; without it, always 0 (report only).
"""
import os
import struct
import sys
import zlib


def decode_png(path):
    """Returns (width, height, rows) with rows as bytes of RGBA, 8 bits per channel."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos, idat, palette, trns = 8, [], None, None
    width = height = depth = ctype = interlace = None
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if kind == b"IHDR":
            width, height, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
        elif kind == b"PLTE":
            palette = body
        elif kind == b"tRNS":
            trns = body
        elif kind == b"IDAT":
            idat.append(body)
        elif kind == b"IEND":
            break
    if depth != 8 or interlace != 0:
        raise ValueError(f"unsupported PNG (depth {depth}, interlace {interlace})")
    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[ctype]
    raw = zlib.decompress(b"".join(idat))
    stride = width * channels
    rows, prev, i = [], bytearray(stride), 0
    for _ in range(height):
        ftype = raw[i]
        line = bytearray(raw[i + 1:i + 1 + stride])
        i += 1 + stride
        bpp = channels
        if ftype == 1:
            for x in range(bpp, stride):
                line[x] = (line[x] + line[x - bpp]) & 255
        elif ftype == 2:
            for x in range(stride):
                line[x] = (line[x] + prev[x]) & 255
        elif ftype == 3:
            for x in range(stride):
                left = line[x - bpp] if x >= bpp else 0
                line[x] = (line[x] + ((left + prev[x]) >> 1)) & 255
        elif ftype == 4:
            for x in range(stride):
                a = line[x - bpp] if x >= bpp else 0
                b = prev[x]
                c = prev[x - bpp] if x >= bpp else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pred = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                line[x] = (line[x] + pred) & 255
        elif ftype != 0:
            raise ValueError(f"bad filter {ftype}")
        rows.append(bytes(_to_rgba(line, ctype, palette, trns)))
        prev = line
    return width, height, rows


def _to_rgba(line, ctype, palette, trns):
    if ctype == 6:
        return line
    out = bytearray()
    if ctype == 2:
        for x in range(0, len(line), 3):
            out += line[x:x + 3] + b"\xff"
    elif ctype == 0:
        for v in line:
            out += bytes((v, v, v, 255))
    elif ctype == 4:
        for x in range(0, len(line), 2):
            out += bytes((line[x], line[x], line[x], line[x + 1]))
    elif ctype == 3:
        for v in line:
            alpha = trns[v] if trns and v < len(trns) else 255
            out += palette[v * 3:v * 3 + 3] + bytes((alpha,))
    return out


def compare(base_path, new_path):
    """Returns None when the pixels match, else a short description of the difference."""
    with open(base_path, "rb") as a, open(new_path, "rb") as b:
        if a.read() == b.read():
            return None
    bw, bh, brows = decode_png(base_path)
    nw, nh, nrows = decode_png(new_path)
    if (bw, bh) != (nw, nh):
        return f"size {bw}x{bh} -> {nw}x{nh}"
    changed, box = 0, None
    for y in range(bh):
        if brows[y] == nrows[y]:
            continue
        for x in range(bw):
            if brows[y][x * 4:x * 4 + 4] != nrows[y][x * 4:x * 4 + 4]:
                changed += 1
                box = (x, y, x, y) if box is None else (min(box[0], x), min(box[1], y), max(box[2], x), max(box[3], y))
    if changed == 0:
        return None
    return f"{changed} pixels changed, box x{box[0]}-{box[2]} y{box[1]}-{box[3]}"


MAX_DECODE = 60


def main(argv):
    strict = "--strict" in argv
    args = [a for a in argv if a != "--strict"]
    if len(args) != 2:
        print(__doc__)
        return 2
    base, new = args
    pngs = lambda d: {f for f in os.listdir(d) if f.endswith(".png")}
    b, n = pngs(base), pngs(new)
    problems = [f"missing  {f}" for f in sorted(b - n)] + [f"added    {f}" for f in sorted(n - b)]
    decoded = 0
    for f in sorted(b & n):
        bp, np_ = os.path.join(base, f), os.path.join(new, f)
        if decoded >= MAX_DECODE:
            # Pure-Python decoding takes about a second a picture; past the cap only the bytes are compared.
            same = open(bp, "rb").read() == open(np_, "rb").read()
            diff = None if same else "bytes differ (not decoded)"
        else:
            diff = compare(bp, np_)
            decoded += diff is not None
        if diff:
            problems.append(f"changed  {f}: {diff}")
    print(f"Compared {len(b & n)} screenshots ({len(b)} base, {len(n)} new): {len(problems)} differences")
    for p in problems:
        print("  " + p)
    return 1 if strict and problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
