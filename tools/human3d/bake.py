"""Albedo texture of one body in its own UVs (GNM atlas): skin + our own sportswear + a painted short-hair cap.
NumPy + Pillow only, no BLAS, so every runner writes the same bytes.

python3 -I bake.py --body work/gnm-f.npz --skin <MakeHuman CC0 skin diffuse .png> --size 1024 --out albedo.png
        [--json bake.json] [--masks masks.png]

What comes from where:
- Skin: our own base tone per body (sRGB below), modulated by the fine detail of a MakeHuman CC0 skin texture
  (young_lightskinned_*_diffuse, MakeHuman system assets, CC0): its high-pass luminance (pores, mottling) of the
  calmest skin block, laid on the body with triplanar mapping from the rest-pose position, so it runs on across UV
  seams. A full correspondence transfer of the MakeHuman face (Plan v2 G3) is not done: the face uses the plan's
  fallback (neutral albedo, lips and cheeks tinted from the face's own shape).
- Tints from the rest mesh: warmer at knees, elbows, knuckles, cheeks and lips; a soft cavity term (concave
  creases slightly darker; the app's contact AO does the rest).
- Clothes (our design, no source asset): female crop top + high-waist leggings, male tee + shorts; masks are
  rules on the rest-pose position and segment, so hems are straight on the body and continuous across seams.
  Knit noise and a darker 4 mm hem band. Hair: a painted close crop on the scalp (hair cards come later).
Texels outside every triangle are filled from their neighbours (8 rounds) so mips do not bleed the background.
"""
import argparse
import json
import os
import sys

import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import body_io  # noqa: E402
import rigmath  # noqa: E402

SKIN_SRGB = {"f": (196, 148, 120), "m": (182, 134, 106)}
CLOTH = {"f": {"top": (34, 104, 112), "bottom": (44, 47, 54), "stripe": (34, 104, 112)},
         "m": {"top": (58, 74, 92), "bottom": (44, 47, 54), "stripe": (210, 214, 218)}}
HAIR_SRGB = {"f": (52, 38, 30), "m": (40, 32, 27)}
DETAIL_TILE_M = 0.16    # metres covered by one tile of the skin detail block
DETAIL_GAIN = 0.55      # high-pass luminance -> multiplicative skin detail
SUPERSAMPLE = 2        # bake at 2x and box-filter down (anti-aliased mask edges)
BLOCK = 256             # skin detail block (pixels of the 2048 source)


def srgb_to_lin(c):
    c = np.asarray(c, np.float64) / 255
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def lin_to_srgb(c):
    c = np.clip(c, 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def rasterize(corner_uv, n):
    """(T,3,2) UVs -> per texel triangle id (-1 empty) and barycentrics. Texel centres, v up (row 0 = v 1)."""
    tri = -np.ones((n, n), np.int64)
    bar = np.zeros((n, n, 3))
    P = corner_uv * n - 0.5
    lo = np.floor(P.min(1)).astype(np.int64) + 1
    hi = np.floor(P.max(1)).astype(np.int64)
    size = np.maximum(hi - lo + 1, 0)
    order = np.argsort(size.max(1), kind="stable")
    for s in np.unique(size.max(1)):
        ids = order[size.max(1)[order] == s]
        if s == 0:
            continue
        gx, gy = np.meshgrid(np.arange(s), np.arange(s))
        for c0 in range(0, len(ids), 4096):
            t = ids[c0:c0 + 4096]
            x = lo[t, 0][:, None] + gx.reshape(-1)[None]
            y = lo[t, 1][:, None] + gy.reshape(-1)[None]
            a, b, c = P[t, 0], P[t, 1], P[t, 2]
            d = (b[:, 1] - c[:, 1]) * (a[:, 0] - c[:, 0]) + (c[:, 0] - b[:, 0]) * (a[:, 1] - c[:, 1])
            ok_t = np.abs(d) > 1e-12
            d = np.where(ok_t, d, 1.0)[:, None]
            l0 = ((b[:, 1] - c[:, 1])[:, None] * (x - c[:, 0][:, None]) +
                  (c[:, 0] - b[:, 0])[:, None] * (y - c[:, 1][:, None])) / d
            l1 = ((c[:, 1] - a[:, 1])[:, None] * (x - c[:, 0][:, None]) +
                  (a[:, 0] - c[:, 0])[:, None] * (y - c[:, 1][:, None])) / d
            l2 = 1 - l0 - l1
            ok = (l0 >= -1e-9) & (l1 >= -1e-9) & (l2 >= -1e-9) & ok_t[:, None] & (x >= 0) & (x < n) & (y >= 0) & (y < n)
            ti, k = np.nonzero(ok)
            row = n - 1 - y[ti, k]
            tri[row, x[ti, k]] = t[ti]
            bar[row, x[ti, k]] = np.stack([l0[ti, k], l1[ti, k], l2[ti, k]], 1)
    return tri, bar


def dilate(img, filled, rounds=8):
    img, filled = img.copy(), filled.copy()
    for _ in range(rounds):
        acc = np.zeros_like(img)
        cnt = np.zeros(filled.shape)
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                if dx == 0 and dy == 0:
                    continue
                f = np.roll(np.roll(filled, dy, 0), dx, 1)
                acc += np.roll(np.roll(img, dy, 0), dx, 1) * f[..., None]
                cnt += f
        new = (~filled) & (cnt > 0)
        img[new] = acc[new] / cnt[new][:, None]
        filled |= new
    return img, filled


def box_blur(a, r):
    """Separable box blur, wrap-around (the block is used as a tile)."""
    for ax in (0, 1):
        c = np.cumsum(np.concatenate([a.take(range(-r - 1, 0), ax), a, a.take(range(0, r), ax)], ax), ax)
        n = a.shape[ax]
        a = (c.take(range(2 * r + 1, 2 * r + 1 + n), ax) - c.take(range(0, n), ax)) / (2 * r + 1)
    return a


def skin_detail(path):
    """High-pass luminance of the calmest skin block of a MakeHuman diffuse map, made tileable, mean 0."""
    im = np.asarray(Image.open(path).convert("RGB"), np.float64) / 255
    H, W, _ = im.shape
    lum = np.einsum("hwc,c->hw", im, np.array([0.2126, 0.7152, 0.0722]))
    best, pick = None, None
    for y in range(0, H - BLOCK + 1, BLOCK // 2):
        for x in range(0, W - BLOCK + 1, BLOCK // 2):
            # the front torso and thighs of the MakeHuman layout (head, hands, feet, the flat fill and the
            # watermark corner are elsewhere)
            if not (0.12 * W <= x <= 0.50 * W - BLOCK and 0.25 * H <= y <= 0.62 * H - BLOCK):
                continue
            b = lum[y:y + BLOCK, x:x + BLOCK]
            hp = b - box_blur(b, 6)
            e = float(hp.std())
            lowstd = float(box_blur(b, 24).std())
            if e < 0.004:  # flat fill around the islands
                continue
            score = lowstd - 0.5 * e
            if best is None or score < best:
                best, pick = score, (y, x)
    y, x = pick
    b = lum[y:y + BLOCK, x:x + BLOCK]
    hp = b - box_blur(b, 6)
    # tileable: cross-fade the block with itself shifted by half
    w = np.sin(np.linspace(0, np.pi, BLOCK, endpoint=False)) ** 2
    w2 = np.outer(w, w)
    sh = np.roll(np.roll(hp, BLOCK // 2, 0), BLOCK // 2, 1)
    t = w2 * hp + (1 - w2) * sh
    t = t / max(float(t.std()), 1e-6) * float(hp.std())
    return t - t.mean(), {"block_xy": [int(x), int(y)], "highpass_std": round(float(hp.std()), 5)}


def sample_tile(tile, u, v):
    n = tile.shape[0]
    x = np.mod(np.floor(u * n).astype(np.int64), n)
    y = np.mod(np.floor(v * n).astype(np.int64), n)
    return tile[y, x]


def triplanar(tile, P, N, scale):
    w = np.abs(N) ** 4
    w /= w.sum(1, keepdims=True)
    q = P / scale
    return (w[:, 0] * sample_tile(tile, q[:, 1], q[:, 2]) + w[:, 1] * sample_tile(tile, q[:, 0] + 0.37, q[:, 2]) +
            w[:, 2] * sample_tile(tile, q[:, 0] + 0.71, q[:, 1]))


def value_noise(P, scale, seed):
    """Smooth 3D value noise in [-1, 1] (hash lattice, trilinear, smoothstep)."""
    q = P / scale
    i = np.floor(q).astype(np.int64)
    f = q - i
    f = f * f * (3 - 2 * f)

    def h(ix, iy, iz):
        x = (ix * 73856093) ^ (iy * 19349663) ^ (iz * 83492791) ^ seed
        x = (x ^ (x >> 13)) * 1274126177
        return ((x ^ (x >> 16)) & 0xFFFF) / 32767.5 - 1.0

    out = 0
    for dx in (0, 1):
        for dy in (0, 1):
            for dz in (0, 1):
                w = (f[:, 0] if dx else 1 - f[:, 0]) * (f[:, 1] if dy else 1 - f[:, 1]) * (f[:, 2] if dz else 1 - f[:, 2])
                out = out + w * h(i[:, 0] + dx, i[:, 1] + dy, i[:, 2] + dz)
    return out


def smooth(x, a, b):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def cavity(body):
    """Per-vertex concavity in [0, 1] (1 = crease): Laplacian along the normal, smoothed."""
    V, T = body.verts, body.tris
    N = rigmath.vertex_normals(V, T)
    e = rigmath.edges_of(T)
    acc = np.zeros_like(V)
    deg = np.zeros(len(V))
    np.add.at(acc, e[:, 0], V[e[:, 1]])
    np.add.at(acc, e[:, 1], V[e[:, 0]])
    np.add.at(deg, e[:, 0], 1)
    np.add.at(deg, e[:, 1], 1)
    lap = acc / np.maximum(deg, 1)[:, None] - V
    c = np.einsum("vc,vc->v", lap, N)  # > 0: neighbours stand out along the normal = concave
    for _ in range(6):
        a = np.zeros(len(V))
        np.add.at(a, e[:, 0], c[e[:, 1]])
        np.add.at(a, e[:, 1], c[e[:, 0]])
        c = 0.5 * c + 0.5 * a / np.maximum(deg, 1)
    return smooth(c, 0.0002, 0.0015)


def neck_boundary(body, nk, ang, bins=36):
    """Height of the head/torso label boundary around the neck at angles ang (about the neck joint, 0 = front):
    the lowest boundary-edge midpoint per 10-degree bin, smoothed around the circle, linearly interpolated."""
    T, sg = body.tris, np.asarray(body.segs).astype(str)
    E = np.concatenate([T[:, [0, 1]], T[:, [1, 2]], T[:, [2, 0]]])
    m = ((sg[E[:, 0]] == "head") & (sg[E[:, 1]] == "torso")) | ((sg[E[:, 0]] == "torso") & (sg[E[:, 1]] == "head"))
    M = 0.5 * (body.verts[E[m, 0]] + body.verts[E[m, 1]])
    a = np.arctan2(M[:, 0] - nk[0], M[:, 2] - nk[2])
    k = np.floor((a + np.pi) / (2 * np.pi) * bins).astype(int) % bins
    h = np.full(bins, np.inf)
    np.minimum.at(h, k, M[:, 1])
    ok = np.isfinite(h)
    c = (np.arange(bins) + 0.5) / bins * 2 * np.pi - np.pi
    h = np.interp(c, c[ok], h[ok], period=2 * np.pi)
    h = np.minimum(h, (np.roll(h, 1) + 2 * h + np.roll(h, -1)) / 4)   # never above a bin's own lowest edge
    return np.interp(ang, c, h, period=2 * np.pi)


def garments(body, P, seg, J):
    """Masks (texels,) for top, bottom, hem band, side stripe and the hair cap, from rest-pose rules."""
    y, x, z = P[:, 1], P[:, 0], P[:, 2]
    is_ = lambda *names: np.isin(seg, names)
    hip_y = 0.5 * (J["hip_l"][1] + J["hip_r"][1])
    waist_y = J["spine1"][1] + 0.02
    chest_y = J["spine3"][1]
    neck_y = J["neck"][1]
    knee_y = 0.5 * (J["knee_l"][1] + J["knee_r"][1])
    ankle_y = 0.5 * (J["ankle_l"][1] + J["ankle_r"][1])
    legs = is_("thigh_l", "thigh_r", "shin_l", "shin_r")
    torso = is_("torso")
    if body.sex == "f":
        under_bust = chest_y - 0.085
        bottom_edge = ankle_y + 0.07
        bottom = (legs & (y > bottom_edge)) | (torso & (y < waist_y + 0.01))
        neckline = neck_y - 0.10 - 0.25 * np.abs(x)   # scoop at the front
        backline = neck_y - 0.12
        top_y = np.where(z > 0, neckline, backline)
        top = torso & (y > under_bust) & (y < top_y)
        # armholes: the side edge falls in one sloped line from the neckline to 2 cm under the chest joint at the
        # torso's side wall (a box notch here read as a torn corner in the renders)
        sh_x = abs(J["arm_l"][0])
        top &= y < chest_y - 0.02 + 0.9 * np.clip(sh_x - 0.045 - np.abs(x), 0, None)
        edges = [bottom_edge, waist_y + 0.01, under_bust]
    else:
        bottom_edge = knee_y + 0.09
        bottom = (legs & (y > bottom_edge)) | (torso & (y < waist_y + 0.04))
        # crew neck: one smooth height around the neck (a function of the angle about the neck joint), kept 6 mm
        # under the head/torso label boundary so the per-vertex labels never cut the edge (they gave a staircase
        # up the neck sides); a scoop at the front
        nk = J["neck"]
        ang = np.arctan2(x - nk[0], z - nk[2])
        cut = np.minimum(neck_boundary(body, nk, ang) - 0.006, nk[1] + 0.045 * np.sin(ang) ** 2)
        cut -= 0.042 * np.clip(np.cos(ang), 0, 1) ** 2
        cut += 0.10 * smooth(np.hypot(x - nk[0], z - nk[2]), 0.105, 0.14)   # out on the shoulders: no cut
        top = (torso | is_("head")) & (y >= waist_y + 0.04) & (y < cut)
        for s in ("l", "r"):
            a = J[f"elbow_{s}"] - J[f"arm_{s}"]
            t = (P - J[f"arm_{s}"]) @ (a / np.linalg.norm(a)) / np.linalg.norm(a)
            top |= is_(f"upperarm_{s}") & (t < 0.42)
        edges = [bottom_edge, waist_y + 0.04]
    # hem band: within 4 mm of a horizontal hem (height rule) on the garment
    hem = np.zeros(len(P), bool)
    for e in edges:
        hem |= np.abs(y - e) < 0.004
    hem &= top | bottom
    # side stripe on the bottom: on the outer side of each leg (x far from the body centre), 1 cm wide
    side = np.zeros(len(P), bool)
    for s, sg in (("l", 1), ("r", -1)):
        hj = J[f"hip_{s}"]
        lg = is_(f"thigh_{s}", f"shin_{s}")
        # outer side of this leg: direction +x (left) / -x (right) from the leg's own axis
        kj, aj = J[f"knee_{s}"], J[f"ankle_{s}"]
        t = np.clip((hj[1] - y) / max(hj[1] - aj[1], 1e-6), 0, 1)
        cx = np.where(y > kj[1], hj[0] + (kj[0] - hj[0]) * (hj[1] - y) / max(hj[1] - kj[1], 1e-6),
                      kj[0] + (aj[0] - kj[0]) * (kj[1] - y) / max(kj[1] - aj[1], 1e-6))
        cz = np.where(y > kj[1], hj[2] + (kj[2] - hj[2]) * (hj[1] - y) / max(hj[1] - kj[1], 1e-6),
                      kj[2] + (aj[2] - kj[2]) * (kj[1] - y) / max(kj[1] - aj[1], 1e-6))
        ang = np.arctan2(z - cz, (x - cx) * sg)
        side |= lg & bottom & (np.abs(ang) < 0.12) & (t >= 0)
    stripe = side & ~hem
    # hair cap and brows, placed from the eyes and the nose tip (the head joint sits at the skull base)
    head = is_("head")
    eye = body.eyes_verts.mean(0) if body.eyes_verts is not None else J["head"] + [0, 0.07, 0.084]
    hv = body.verts[body.segs == "head"]
    nose = hv[np.argmax(hv[:, 2])]
    rel = P - np.array([0.0, eye[1], 0.0])
    front = smooth(P[:, 2] - J["head"][2], -0.03, 0.06)
    temple = smooth(np.abs(rel[:, 0]), 0.035, 0.055) * front
    hairline = (1 - front) * (J["head"][1] - 0.01 - eye[1]) + front * 0.062 - 0.035 * temple
    ears = (np.abs(rel[:, 0]) > 0.066) & (rel[:, 1] < 0.03) & (rel[:, 1] > -0.04)
    hair_a = head * smooth(rel[:, 1] - hairline, -0.003, 0.004) * (1 - smooth(np.abs(rel[:, 0]), 0.064, 0.070) *
                                                                  (1 - smooth(rel[:, 1], 0.026, 0.034)))
    hair = hair_a > 0.5
    brow_y = 0.021 + 0.006 * np.cos((np.abs(rel[:, 0]) - 0.030) / 0.020 * 1.4)
    brows = head & (np.abs(rel[:, 0]) > 0.010) & (np.abs(rel[:, 0]) < 0.050) & (np.abs(rel[:, 1] - brow_y) <
            0.0045 - 0.0025 * smooth(np.abs(rel[:, 0]), 0.03, 0.05)) & (P[:, 2] > eye[2] - 0.01)
    mouth = nose + np.array([0.0, -0.030, -0.012])
    m = P - mouth
    lips = head & (P[:, 2] > nose[2] - 0.035) & ((m[:, 0] / 0.024) ** 2 + (m[:, 1] / 0.009) ** 2 < 1)
    return {"top": top, "bottom": bottom, "hem": hem, "stripe": stripe, "hair": hair, "brows": brows,
            "lips": lips, "hair_a": hair_a}


def bake(body, skin_png, n, ss=SUPERSAMPLE):
    """Bakes at ss x the size and box-filters down in linear light: every mask edge (hems, stripes, neckline, hair
    line) is anti-aliased instead of a texel staircase."""
    n_out, n = n, n * ss
    tri, bar = rasterize(body.corner_uv.astype(np.float64), n)
    filled = tri >= 0
    ti = tri[filled]
    b = bar[filled]
    T = body.tris
    V = body.verts
    Nv = rigmath.vertex_normals(V, T)
    P = np.einsum("tk,tkc->tc", b, V[T[ti]])
    Nn = np.einsum("tk,tkc->tc", b, Nv[T[ti]])
    Nn /= np.linalg.norm(Nn, axis=1, keepdims=True)
    corner = T[ti, np.argmax(b, axis=1)]
    seg = body.segs[corner].astype(str)
    cav = np.einsum("tk,tk->t", b, cavity(body)[T[ti]])
    J = {k: body.joints[i] for k, i in body.logical.items()}

    tile, dinfo = skin_detail(skin_png)
    det = triplanar(tile, P, Nn, DETAIL_TILE_M)
    skin = srgb_to_lin(SKIN_SRGB[body.sex])[None] * (1 + DETAIL_GAIN * det / max(float(tile.std()), 1e-6) * 0.05)[:, None]
    # warm tints: knees, elbows, knuckles; cheeks and lips from the face's shape
    warm = np.zeros(len(P))
    for j, r in (("knee_l", 0.06), ("knee_r", 0.06), ("elbow_l", 0.045), ("elbow_r", 0.045)):
        warm = np.maximum(warm, 1 - smooth(np.linalg.norm(P - J[j], axis=1), 0.3 * r, r))
    g = garments(body, P, seg, J)
    lips = g["lips"]
    hv = body.verts[body.segs == "head"]
    nose = hv[np.argmax(hv[:, 2])]
    cheeks = (seg == "head") & (P[:, 2] > nose[2] - 0.06) & \
        (((np.abs(P[:, 0]) - 0.042) / 0.018) ** 2 + ((P[:, 1] - nose[1] + 0.005) / 0.016) ** 2 < 1)
    tint = np.array([1.08, 0.94, 0.92])
    skin *= (1 + (tint - 1)[None] * (0.6 * warm + 0.5 * cheeks)[:, None])
    skin *= np.where(lips[:, None], np.array([[1.05, 0.72, 0.72]]), 1.0)
    skin *= (1 - 0.18 * cav)[:, None]

    knit = 1 + 0.035 * value_noise(P, 0.0025, 11) + 0.02 * value_noise(P, 0.02, 12)
    col = skin.copy()
    cl = CLOTH[body.sex]
    for name in ("bottom", "top"):
        m = g[name]
        col[m] = srgb_to_lin(cl[name])[None] * knit[m, None] * (1 - 0.12 * cav[m, None])
    col[g["stripe"]] = srgb_to_lin(cl["stripe"])[None] * knit[g["stripe"], None]
    col[g["hem"]] *= 0.78
    hair = g["hair"]
    ha = g["hair_a"]
    strands = 1 + 0.18 * value_noise(P * np.array([1.0, 0.25, 1.0]), 0.0015, 21) + 0.08 * value_noise(P, 0.01, 22)
    hc = srgb_to_lin(HAIR_SRGB[body.sex])[None] * strands[:, None]
    col = col * (1 - ha[:, None]) + hc * ha[:, None]
    br = g["brows"] & ~hair
    col[br] = 0.35 * col[br] + 0.65 * srgb_to_lin(HAIR_SRGB[body.sex])[None] * strands[br, None]

    img = np.zeros((n, n, 3))
    img[filled] = col
    img, _ = dilate(img, filled, rounds=8 * ss)
    down = lambda a: a.reshape(n_out, ss, n_out, ss, *a.shape[2:]).mean((1, 3))
    out = np.round(lin_to_srgb(down(img)) * 255).astype(np.uint8)
    masks = np.zeros((n, n, 3))
    for i, k in enumerate(("top", "bottom", "hair")):
        mm = np.zeros(len(P))
        mm[g[k]] = 255
        masks[..., i][filled] = mm
    masks = np.round(down(masks)).astype(np.uint8)
    info = {"size": n_out, "supersample": ss, "coverage": round(float(down(filled.astype(float)).astype(bool).mean()), 4), "detail": dinfo,
            "skin_srgb": SKIN_SRGB[body.sex], "cloth_srgb": cl, "hair_srgb": HAIR_SRGB[body.sex],
            "texels": {k: int(v.sum()) for k, v in g.items()}}
    return out, masks, info


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--skin", required=True)
    ap.add_argument("--size", type=int, default=1024)
    ap.add_argument("--out", required=True)
    ap.add_argument("--json")
    ap.add_argument("--masks")
    a = ap.parse_args()
    body = body_io.load(a.body)
    img, masks, info = bake(body, a.skin, a.size)
    Image.fromarray(img).save(a.out, optimize=False, compress_level=9)
    if a.masks:
        Image.fromarray(masks).save(a.masks)
    if a.json:
        json.dump(info, open(a.json, "w"), indent=1)
    print(f"{os.path.basename(a.out)}: {a.size}^2, coverage {info['coverage']}, detail block {info['detail']}")


if __name__ == "__main__":
    main()
