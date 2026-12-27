"""Look sheets from the Blender renders (Pillow, CI venv): one grid per body and a side-by-side bake-off sheet.

python -I compose_sheet.py --work work --out sheets
"""
import argparse
import json
import os

from PIL import Image, ImageDraw, ImageFont

CELL = 320
LABEL = 26


def font(size=15):
    for p in ("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", "/usr/share/fonts/dejavu/DejaVuSans.ttf"):
        if os.path.exists(p):
            return ImageFont.truetype(p, size)
    return ImageFont.load_default()


def tile(path, label):
    im = Image.open(path).convert("RGB").resize((CELL, CELL), Image.LANCZOS)
    out = Image.new("RGB", (CELL, CELL + LABEL), (250, 250, 250))
    out.paste(im, (0, LABEL))
    ImageDraw.Draw(out).text((6, 5), label, fill=(30, 30, 30), font=font(14))
    return out


def grid(tiles, cols, title):
    rows = (len(tiles) + cols - 1) // cols
    W, H = cols * CELL, rows * (CELL + LABEL) + 40
    out = Image.new("RGB", (W, H), (255, 255, 255))
    ImageDraw.Draw(out).text((8, 10), title, fill=(0, 0, 0), font=font(20))
    for i, t in enumerate(tiles):
        out.paste(t, ((i % cols) * CELL, 40 + (i // cols) * (CELL + LABEL)))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--work", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    bodies = sorted(d for d in os.listdir(a.work) if os.path.exists(os.path.join(a.work, d, "png", "renders.json")))
    reps = {b: json.load(open(os.path.join(a.work, b, "png", "renders.json"))) for b in bodies}
    for b, r in reps.items():
        tiles = [tile(os.path.join(a.work, b, "png", x["file"]), x["label"]) for x in r["renders"]]
        grid(tiles, 6, f"{b}: untextured look sheet (M0a)").save(os.path.join(a.out, f"look-{b}.jpg"), quality=88)
    # side by side, per sex: GNM row over MPFB row for each shot id
    for sex in ("f", "m"):
        g, m = reps.get(f"gnm-{sex}"), reps.get(f"mpfb-{sex}")
        if not g or not m:
            continue
        ids = [x["id"] for x in g["renders"] if any(y["id"] == x["id"] for y in m["renders"])]
        for part in range(0, len(ids), 6):
            chunk = ids[part:part + 6]
            tiles = []
            for src, r in (("gnm", g), ("mpfb", m)):
                for i in chunk:
                    x = next(y for y in r["renders"] if y["id"] == i)
                    tiles.append(tile(os.path.join(a.work, f"{src}-{sex}", "png", x["file"]), f"{src.upper()}: {x['label']}"))
            grid(tiles, len(chunk), f"Bake-off {sex.upper()}: GNM Body v4 (top) vs MPFB (bottom)").save(
                os.path.join(a.out, f"bakeoff-{sex}-{part // 6 + 1}.jpg"), quality=88)
    print("sheets:", sorted(os.listdir(a.out)))


if __name__ == "__main__":
    main()
