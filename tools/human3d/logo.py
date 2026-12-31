"""v6: the Kinetry mark printed on the tops of both bodies (Rohit: "Add the logo": small on the chest, bigger on the
upper back). Used by bake.py; NumPy only, so every runner writes the same bytes.

The mark is the app's own launcher mark, Rohit's design (app/src/main/res/drawable/ic_launcher_foreground.xml, 108
unit viewport, y down): a head ring, a squatting stick figure, the accent hip-angle arc and a ground line. MARK below
copies its path data; test_logo.py checks that it still matches the XML. On fabric it is printed in the app's dark
theme colours (ink F1EDE4, accent FF6A3D, muted ink ADA799 for the ground line, whose outline grey 7C776C vanished on
the slate tee), so it reads on the dark tops; the ground line is a little wider than the icon's 1.5 units so it holds
at one texel.

Placement is in the rest pose, like every garment rule here, and the print is baked into the albedo, so it moves and
folds with the fabric in every pose. Each print has a centre on the body, a side (front +z or back -z) and a height.
Its logo coordinates come from arc length on the body's own surface: the depth profile of the front-most torso
texels along a horizontal line and a vertical line through the centre, integrated, so the print keeps its
proportions on the curved chest and back instead of stretching where a flat projection meets the surface at a
slant. On the back the logo's x runs to -x, as seen from behind, so it reads the right way round on both sides.
"""
import numpy as np

# path data of ic_launcher_foreground.xml (strokes: centre line + width, viewport units)
MARK = {
    "ring": {"c": (58.0, 30.0), "r": 6.0, "w": 4.0},                                   # head
    "body": {"lines": [[(56, 38), (46, 58), (64, 62), (58, 80)], [(54, 44), (72, 48)]], "w": 5.0},
    "arc": {"p0": (50.0, 50.0), "p1": (55.0, 60.0), "r": 10.0, "large": 0, "sweep": 0, "w": 3.0},   # hip angle
    "ground": {"lines": [[(34, 82), (76, 82)]], "w": 1.5},
}
GROUND_W_PRINT = 2.5     # the ground line printed a little wider than the icon's (holds at one texel)
# the mark's extent with its strokes (viewport units): x 34..76 (the ground line, butt ends), y 22 (head ring top)..
# 83.25 (the printed ground line's lower edge)
BOX = (34.0, 22.0, 76.0, 83.25)
INK = {"figure": (241, 237, 228), "accent": (255, 106, 61), "ground": (173, 167, 153)}   # app dark theme
OPACITY = 0.80           # a print: the knit shows through a little (subtle, not a sticker)
MARGIN_M = 0.008         # every print keeps >= 8 mm from any garment edge, hem, band, binding or seam line

# prints (rest pose, metres): x = centre's x (body's left is +x), y = centre height relative to a joint, h = height
# of the mark's box (its width is 0.69 h); ground False drops the thin ground line (small chest prints, where it
# would be under two texels); accent False drops the hip-angle arc (fix round 1, S2: on the female chest it was 2.4 mm,
# about 1.4 texels, and ETC2 left it as red specks), so the smallest print is the figure alone in one ink. Plan reviews/3d-packs-plan.md "L". Male tee: chest small on the wearer's left, upper back
# centred with its top about 6 cm under the back collar. Female racerback: chest centred between the front scoop and
# the under-bust band, 4.6 cm (the smallest size whose figure strokes are 1.5 texels); back on the panel under the
# strap junction, as big as the panel allows: 8.8 cm, about 1.9x the chest (fix round 1, S4: Rohit asked for "bigger on
# the upper back"; the edge gate in bake.py holds it 8 mm off the binding and the band seam, ~1.2 mm to spare).
PRINTS = {
    "m": [{"name": "chest", "side": 1, "x": 0.085, "joint": "neck", "dy": -0.125, "h": 0.065, "ground": False},
          {"name": "back", "side": -1, "x": 0.0, "joint": "neck", "dy": -0.14, "h": 0.150, "ground": True}],
    "f": [{"name": "chest", "side": 1, "x": 0.0, "joint": "neck", "dy": -0.178, "h": 0.046, "ground": False,
           "accent": False},
          {"name": "back", "side": -1, "x": 0.0, "joint": "spine3", "dy": 0.002, "h": 0.088, "ground": True}],
}


def arc_centre(p0, p1, r, large, sweep):
    """Centre of an SVG elliptical arc with rx = ry = r and no rotation (SVG 1.1 implementation notes F.6.5)."""
    x1, y1 = (p0[0] - p1[0]) / 2, (p0[1] - p1[1]) / 2
    rad = max((r * r * r * r - r * r * y1 * y1 - r * r * x1 * x1) / (r * r * y1 * y1 + r * r * x1 * x1), 0.0)
    k = (-1 if large == sweep else 1) * np.sqrt(rad)
    cx, cy = k * y1, -k * x1
    return cx + (p0[0] + p1[0]) / 2, cy + (p0[1] + p1[1]) / 2


def _seg_dist(X, Y, a, b):
    ax, ay = a
    dx, dy = b[0] - ax, b[1] - ay
    t = np.clip(((X - ax) * dx + (Y - ay) * dy) / (dx * dx + dy * dy), 0, 1)
    return np.hypot(X - ax - t * dx, Y - ay - t * dy)


def _butt_sdf(X, Y, a, b, w):
    """Signed distance to a straight stroke with butt ends (the icon's ground line has no line cap)."""
    dx, dy = b[0] - a[0], b[1] - a[1]
    L = np.hypot(dx, dy)
    t = ((X - a[0]) * dx + (Y - a[1]) * dy) / L
    perp = np.abs((X - a[0]) * dy - (Y - a[1]) * dx) / L - w / 2
    along = np.maximum(-t, t - L)
    return np.where((perp > 0) & (along > 0), np.hypot(perp, along), np.maximum(perp, along))


def _lines_dist(X, Y, lines):
    d = np.full(np.shape(X), np.inf)
    for pl in lines:
        for a, b in zip(pl[:-1], pl[1:]):
            d = np.minimum(d, _seg_dist(X, Y, a, b))
    return d


def _arc_dist(X, Y, spec):
    cx, cy = arc_centre(spec["p0"], spec["p1"], spec["r"], spec["large"], spec["sweep"])
    a0 = np.arctan2(spec["p0"][1] - cy, spec["p0"][0] - cx)
    a1 = np.arctan2(spec["p1"][1] - cy, spec["p1"][0] - cx)
    # sweep 0 = decreasing angle (SVG, y down); the span from a0 towards a1 in that direction
    span = (a0 - a1) % (2 * np.pi) if spec["sweep"] == 0 else (a1 - a0) % (2 * np.pi)
    a = np.arctan2(Y - cy, X - cx)
    off = (a0 - a) % (2 * np.pi) if spec["sweep"] == 0 else (a - a0) % (2 * np.pi)
    on = off <= span
    d_ring = np.abs(np.hypot(X - cx, Y - cy) - spec["r"])
    d_end = np.minimum(np.hypot(X - spec["p0"][0], Y - spec["p0"][1]), np.hypot(X - spec["p1"][0], Y - spec["p1"][1]))
    return np.where(on, d_ring, d_end)


def mark_sdf(X, Y):
    """Signed distance (viewport units, < 0 inside) to each layer of the mark: figure (ring + body), accent, ground."""
    rg = MARK["ring"]
    ring = np.abs(np.hypot(X - rg["c"][0], Y - rg["c"][1]) - rg["r"]) - rg["w"] / 2
    body = _lines_dist(X, Y, MARK["body"]["lines"]) - MARK["body"]["w"] / 2
    accent = _arc_dist(X, Y, MARK["arc"]) - MARK["arc"]["w"] / 2
    (a, b), = [pl for pl in MARK["ground"]["lines"]]
    ground = _butt_sdf(X, Y, a, b, GROUND_W_PRINT)
    return {"figure": np.minimum(ring, body), "accent": accent, "ground": ground}


def coverage(X, Y, px, ground=True, accent=True):
    """Per-layer coverage in [0, 1] of logo points (X, Y), anti-aliased over px units (one texel); the accent is
    drawn over the figure (the icon draws the arc after the body), the ground under both (or not at all)."""
    d = mark_sdf(X, Y)
    if not ground:
        d["ground"] = np.full(np.shape(X), np.inf)
    if not accent:
        d["accent"] = np.full(np.shape(X), np.inf)
    cov = {k: np.clip(0.5 - v / np.maximum(px, 1e-9), 0, 1) for k, v in d.items()}
    cov["figure"] = cov["figure"] * (1 - cov["accent"])
    cov["ground"] = cov["ground"] * (1 - cov["accent"]) * (1 - cov["figure"])
    near = np.minimum(np.minimum(d["figure"], d["accent"]), d["ground"])
    return cov, near


def _profile(coord, depth, centre, step=0.002, reach=0.12):
    """Front-most depth along one axis (bins of step m, centre +- reach) and its arc length from the centre."""
    bins = np.arange(centre - reach, centre + reach + step / 2, step)
    k = np.round((coord - bins[0]) / step).astype(np.int64)
    ok = (k >= 0) & (k < len(bins))
    h = np.full(len(bins), -np.inf)
    np.maximum.at(h, k[ok], depth[ok])
    good = np.isfinite(h)
    h = np.interp(bins, bins[good], h[good])
    h = np.convolve(np.pad(h, 2, mode="edge"), np.ones(5) / 5, mode="valid")          # 1 cm running mean
    ds = np.sqrt(step * step + np.diff(h) ** 2)
    s = np.concatenate([[0.0], np.cumsum(ds)])
    s -= np.interp(centre, bins, s)
    return bins, h, s


def place(P, N, seg, J, sex, texel_m):
    """Coverage of every print over the texels (P, N, seg: rest-pose position, normal, segment per texel).
    Returns ({layer: (texels,) coverage}, [print info], near) where near (texels,) is True within MARGIN_M of a
    stroke of any print (bake.py checks that those texels are all on the open fabric of the top)."""
    out = {k: np.zeros(len(P)) for k in INK}
    near_all = np.zeros(len(P), bool)
    info = []
    torso = seg == "torso"
    for pr in PRINTS[sex]:
        side = pr["side"]
        h_m = pr["h"]
        s = (BOX[3] - BOX[1]) / h_m                       # viewport units per metre
        x0, y0 = pr["x"], J[pr["joint"]][1] + pr["dy"]
        depth = side * P[:, 2]
        half = 0.75 * h_m + MARGIN_M
        cand = torso & (np.abs(P[:, 0] - x0) < half + 0.02) & (np.abs(P[:, 1] - y0) < half + 0.02) & (side * N[:, 2] > 0.1)
        idx = np.nonzero(cand)[0]
        Q, dq = P[idx], depth[idx]
        rowband = np.abs(Q[:, 1] - y0) < 0.003
        colband = np.abs(Q[:, 0] - x0) < 0.003
        bx, hx, sx = _profile(Q[rowband, 0], dq[rowband], x0)
        by, hy, sy = _profile(Q[colband, 1], dq[colband], y0)
        h0 = np.interp(x0, bx, hx)
        # the front-most layer only (never through to an arm or the far side): within 2.5 cm of the surface the two
        # profiles predict
        expect = np.interp(Q[:, 0], bx, hx) + np.interp(Q[:, 1], by, hy) - h0
        front = dq > expect - 0.025
        idx, Q = idx[front], Q[front]
        u = np.interp(Q[:, 0], bx, sx)                    # arc length along +x from the centre (m)
        v = np.interp(Q[:, 1], by, sy)                    # arc length along +y
        cxl, cyl = (BOX[0] + BOX[2]) / 2, (BOX[1] + BOX[3]) / 2
        X = cxl + side * u * s                            # front: logo x with +x (seen from the front); back: -x
        Y = cyl - v * s                                   # logo y runs down
        cov, near = coverage(X, Y, texel_m * s, pr["ground"], pr.get("accent", True))
        for k in out:
            out[k][idx] = np.maximum(out[k][idx], cov[k])
        near_all[idx] |= near < MARGIN_M * s
        # stretch check: the surface arc length across the box vs its width in logo units (1 = no stretch)
        w_m = (BOX[2] - BOX[0]) / s
        info.append({"name": pr["name"], "centre_m": [round(float(x0), 4), round(float(y0), 4)],
                     "height_m": h_m, "width_m": round(float(w_m), 4), "ground": pr["ground"],
                     "accent": pr.get("accent", True),
                     "depth_span_mm": round(float(1000 * (np.ptp(np.interp([x0 - w_m / 2, x0 + w_m / 2], bx, hx)))), 1),
                     "texels": int((cov["figure"] + cov["accent"] + cov["ground"] > 0.5).sum())})
    return out, info, near_all


def composite(col, cov, knit, lin):
    """Prints the layers over the fabric colour col (texels, 3, linear): ink at OPACITY x coverage, the knit's
    variation kept. lin: sRGB -> linear."""
    for k in ("ground", "figure", "accent"):
        a = (OPACITY * cov[k])[:, None]
        col = col * (1 - a) + a * lin(INK[k])[None] * knit[:, None]
    return col
