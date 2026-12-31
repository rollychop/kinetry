"""Albedo texture of one body in its own UVs (GNM atlas): skin + our own sportswear, brows, lash lines and the scalp
under the hair cards (v2), plus the R6 skin mask.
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
- Clothes (our design, no source asset): female racerback sports top (v3: straps over the shoulders, round front
  scoop, J armholes, elastic under-bust band, 6 mm binding on every edge) + high-waist leggings, male tee + shorts;
  masks are rules on the rest-pose position and segment, so hems are straight on the body and continuous across
  seams. Knit noise and a darker 4 mm hem band. v6: the Kinetry mark printed on both tops (logo.py), small on the
  wearer's left chest and bigger on the upper back, placed by arc length on the rest-pose surface.
- v2: hair is cards (parts.py); the albedo paints hair colour only on the scalp under them (scalp_alpha), brows from
  MakeHuman eyebrow010's alpha (CC0) projected front-on, soft lash lines from the eye spheres, feathered lips.
- Skin mask (R6, --skin-mask): 1 where the shader may re-tint the skin, 0 on cloth, scalp and brows; the albedo's
  skin is at SKIN_SRGB, so tint = albedo * mix(1, tone / SKIN_SRGB (linear), mask).
Texels outside every triangle are filled by push-pull (every mip level stays inside the islands' colours).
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
HAIR_SRGB = {"f": (84, 56, 38), "m": (34, 27, 22)}   # = parts.HAIR_SRGB
LIP_TINT = {"f": np.array([1.05, 0.80, 0.81]), "m": np.array([1.01, 0.88, 0.87])}  # x skin (v4: less saturated)
MASK_SIZE = 1024        # v5: the albedo's size (was 512): a half-size soft mask fell below 1 on skin texels along
                        # every garment edge, and the viewer kept their compressed colour there (specks on dark tones)
AO_SIZE = 512           # v4: ambient occlusion map (R11 in the pack)
DETAIL_TILE_M = 0.16    # metres covered by one tile of the skin detail block
DETAIL_GAIN = 0.28      # high-pass luminance -> multiplicative skin detail (v4: halved, M2 UI critique #10: it read
                        # as stubble or dirt at 3x; the normal map carries the pores)
SUPERSAMPLE = 2        # bake at 2x and box-filter down (anti-aliased mask edges)
GUTTER_ZONE = 16       # fix round 1 (S1): output texels of gutter next to a logo print filled by dilation (mip 4 = 16)
BLOCK = 256             # skin detail block (pixels of the 2048 source)
BIND_M = 0.006          # v3: binding width along the female top's edges (m)
# v3 normal map heights (m): skin relief per detail std, cloth above the skin, knit, binding, band seam, hem band
HEIGHT_M = {"skin": 0.00003, "cloth": 0.0003, "knit": 0.00006, "binding": 0.0002, "seam": 0.00025, "hem": 0.00015,
            "print": 0.00012}   # v6: the logo print stands a little proud and smooth (no knit under it)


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


def push_pull(img, filled):
    """Fills every empty texel from a pyramid of the filled ones (push: average down; pull: fill each level's holes
    from the next coarser level, smoothly upsampled), so no mip level of an atlas or a card texture bleeds the
    background into its islands (M0 review #8; v1 dilated 8 texels and showed dark seams from mip 4)."""
    img = img.astype(np.float64)
    if filled.all():
        return img
    levels = [(img * filled[..., None], filled.astype(np.float64))]
    while min(levels[-1][1].shape) > 1:
        c, w = levels[-1]
        H, W = w.shape
        H2, W2 = (H + 1) // 2, (W + 1) // 2
        cp = np.zeros((H2 * 2, W2 * 2, c.shape[2]))
        wp = np.zeros((H2 * 2, W2 * 2))
        cp[:H, :W], wp[:H, :W] = c, w
        levels.append((cp.reshape(H2, 2, W2, 2, -1).sum((1, 3)), wp.reshape(H2, 2, W2, 2).sum((1, 3))))
    c, w = levels[-1]
    cur = c / np.maximum(w, 1e-12)[..., None]
    for c, w in reversed(levels[:-1]):
        H, W = w.shape
        up = np.repeat(np.repeat(cur, 2, 0), 2, 1)[:H, :W]
        own = c / np.maximum(w, 1e-12)[..., None]
        cur = np.where((w > 0)[..., None], own, up)
    return np.where(filled[..., None], img, cur)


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


def armpit_y(body):
    """Height of the armpit: the lowest point of the torso/upper-arm label boundary (mean of both sides)."""
    T, sg, V = body.tris, np.asarray(body.segs).astype(str), body.verts
    E = np.concatenate([T[:, [0, 1]], T[:, [1, 2]], T[:, [2, 0]]])
    ys = []
    for s in ("l", "r"):
        m = ((sg[E[:, 0]] == "torso") & (sg[E[:, 1]] == f"upperarm_{s}")) | \
            ((sg[E[:, 1]] == "torso") & (sg[E[:, 0]] == f"upperarm_{s}"))
        ys.append(float((0.5 * (V[E[m, 0], 1] + V[E[m, 1], 1])).min()))
    return float(np.mean(ys))


def torso_mid_z(body, y):
    """Depth (z) half-way between the torso's front and back at heights y (5 mm slices, interpolated)."""
    V = body.verts[np.asarray(body.segs).astype(str) == "torso"]
    hs = np.arange(V[:, 1].min() + 0.0025, V[:, 1].max(), 0.005)
    k = np.clip(np.round((V[:, 1] - hs[0]) / 0.005).astype(int), 0, len(hs) - 1)
    zmax = np.full(len(hs), -np.inf)
    zmin = np.full(len(hs), np.inf)
    np.maximum.at(zmax, k, V[:, 2])
    np.minimum.at(zmin, k, V[:, 2])
    ok = np.isfinite(zmax) & np.isfinite(zmin)
    mid = 0.5 * (zmax[ok] + zmin[ok])
    mid = np.convolve(np.pad(mid, 4, mode="edge"), np.ones(9) / 9, mode="valid")   # 4.5 cm running mean
    return np.interp(y, hs[ok], mid)


# v3 female sports top (our design): a racerback crop with 3.2 cm straps over the shoulders, a round front scoop, a
# deep racerback with a rounded back neckline, J-shaped armholes and an elastic under-bust band. Every edge is a
# smooth curve of the rest-pose position (x is mirrored), so it runs on across UV seams; front and back rules meet at
# the torso's mid depth, where both give the same edge (side seam) or both are out (above the armholes).
TOP_F = {"strap_x": 0.56,        # strap centre, fraction of the shoulder joint's |x|
         "strap_w": 0.015,       # strap half width (m)
         "neck_drop": 0.105,     # front scoop: lowest point under the neck joint (m)
         "neck_join": 0.040,     # front scoop meets the straps' inner edge (under the neck joint, m)
         "arm_join": 0.065,      # front armhole leaves the straps' outer edge (under the neck joint, m)
         "side": 0.055,          # side seam top under the armpit (m)
         "side_x": 0.150,        # |x| where the armholes reach the side seam height
         "rb_top": 0.040,        # racerback straps start to turn in this far above the neck joint (m): the ridge
         "rb_ease": 2.0,         # >1 turns them in soon after the ridge (the skin there stretches when the arms rise)
         "rb_merge": 0.030,      # the straps meet at the spine this far under the armpit (m)
         "band": 0.035}          # under-bust band height (m)


def sports_top(body, P, seg, J, spec=TOP_F):
    y, x, z = P[:, 1], P[:, 0], P[:, 2]
    ax = np.abs(x)
    chest_y, neck_y = J["spine3"][1], J["neck"][1]
    sh_x = 0.5 * (abs(J["arm_l"][0]) + abs(J["arm_r"][0]))
    pit = armpit_y(body)
    y_lo = chest_y - 0.085
    sx, w = spec["strap_x"] * sh_x, spec["strap_w"]
    xi, xo, xs = sx - w, sx + w, spec["side_x"]
    allowed = np.isin(seg, ("torso", "head")) & (y > y_lo) & (y < neck_y + 0.07)
    zm = torso_mid_z(body, y)
    y_side = pit - spec["side"]
    # front: round scoop (flat at the middle, vertical at the strap), straps, J armholes (vertical at the strap,
    # flat at the side seam)
    yn0, yj = neck_y - spec["neck_drop"], neck_y - spec["neck_join"]
    scoop = yn0 + (yj - yn0) * (1 - np.sqrt(np.clip(1 - (ax / xi) ** 2, 0, 1)))
    yc = neck_y - spec["arm_join"]
    u = np.clip((xs - ax) / (xs - xo), 0, 1)
    arm_f = y_side + (yc - y_side) * (1 - np.sqrt(1 - u ** 2))
    front = np.where(ax < xi, y < scoop, np.where(ax <= xo, True, y < arm_f))
    # back: racerback straps turn in from the shoulder and meet at the spine, then the back armholes sweep out to
    # the side seam
    y_s, y_v = neck_y + spec["rb_top"], pit - spec["rb_merge"]
    x_v = 0.7 * w
    t = np.clip((y - y_v) / (y_s - y_v), 0, 1)
    p = spec["rb_ease"]
    tp = t ** p
    xc = x_v + (sx - x_v) * tp * tp * (3 - 2 * tp)
    slope = (sx - x_v) * 6 * tp * (1 - tp) * p * t ** (p - 1) / (y_s - y_v)
    wh = w * np.sqrt(1 + slope ** 2)
    x_top = x_v + w
    u = np.clip((xs - ax) / (xs - x_top), 0, 1)
    arm_b = y_side + (y_v - y_side) * (1 - np.sqrt(1 - u ** 2))
    back = np.where(y >= y_v, np.abs(ax - xc) < wh, (ax <= x_top) | (y < arm_b))
    top = allowed & np.where(z > zm, front, back)
    band = top & (y < y_lo + spec["band"])
    return top, band, y_lo + spec["band"]


def neck_cap(body, nk, ang, margin, win_deg=10):
    """A smooth height around the neck (angle about the neck joint) that stays margin under the head/torso label
    boundary everywhere: the boundary's running minimum over +-win_deg, then its running mean over the same window
    (each mean only takes minima of windows that hold the point, so it never rises above the boundary)."""
    n = 720
    a = (np.arange(n) + 0.5) / n * 2 * np.pi - np.pi
    h = neck_boundary(body, nk, a) - margin
    w = int(round(win_deg / 360 * n))
    ero = np.min(np.stack([np.roll(h, k) for k in range(-w, w + 1)]), 0)
    cap = np.mean(np.stack([np.roll(ero, k) for k in range(-w, w + 1)]), 0)
    return np.interp(ang, a, cap, period=2 * np.pi)


def smin(a, b, k):
    """Smooth minimum (polynomial, C1): min(a, b) where they differ by more than k."""
    h = np.clip(k - np.abs(a - b), 0, None) / k
    return np.minimum(a, b) - h * h * k / 4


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
        top, band, band_y = sports_top(body, P, seg, J)
        edges = [bottom_edge, waist_y + 0.01]
    else:
        bottom_edge = knee_y + 0.09
        bottom = (legs & (y > bottom_edge)) | (torso & (y < waist_y + 0.04))
        # crew neck: one smooth height around the neck (a function of the angle about the neck joint), kept 6 mm
        # under the head/torso label boundary so the per-vertex labels never cut the edge (they gave a staircase
        # up the neck sides); a scoop at the front
        nk = J["neck"]
        ang = np.arctan2(x - nk[0], z - nk[2])
        # v3: the cap is the label boundary - 6 mm made smooth from below (running min, then running mean, 10 deg),
        # met with the crew curve by a smooth minimum: the plain min followed the boundary's dips at the back and
        # made the back neckline wavy
        cut = smin(neck_cap(body, nk, ang, 0.006), nk[1] + 0.045 * np.sin(ang) ** 2, 0.008)
        cut -= 0.042 * np.clip(np.cos(ang), 0, 1) ** 2
        cut += 0.10 * smooth(np.hypot(x - nk[0], z - nk[2]), 0.105, 0.14)   # out on the shoulders: no cut
        top = (torso | is_("head")) & (y >= waist_y + 0.04) & (y < cut)
        for s in ("l", "r"):
            a = J[f"elbow_{s}"] - J[f"arm_{s}"]
            t = (P - J[f"arm_{s}"]) @ (a / np.linalg.norm(a)) / np.linalg.norm(a)
            top |= is_(f"upperarm_{s}") & (t < 0.42)
        edges = [bottom_edge, waist_y + 0.04]
        band, band_y = np.zeros(len(P), bool), None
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
    # lips: a soft ellipse under the nose tip (the face's own shape), feathered
    head = is_("head")
    hv = body.verts[body.segs == "head"]
    nose = hv[np.argmax(hv[:, 2])]
    # v4 (M2 UI critique #8): lips with a natural shape. v3's ellipse sat 5 mm too high (it covered the upper lip
    # and skin above it, and only half the lower lip: a flat salmon band). Now the mouth slit is measured on the
    # face (the deepest point of the midline profile under the nose), the upper lip has a cupid's bow, the lower
    # lip is fuller, the edges are soft (about 1 mm), the corners fade and a darker line runs between the lips.
    ys = mouth_slit_y(body, nose)
    w = 0.0235 if body.sex == "f" else 0.0245
    xn = np.clip(np.abs(P[:, 0] - nose[0]) / w, 0, 1.5)
    yy = P[:, 1] - ys
    base = np.clip(1 - xn ** 2, 0, 1)
    hu = (0.0078 if body.sex == "f" else 0.0068) * base ** 0.65 * (1 - 0.16 * np.exp(-(xn / 0.12) ** 2)) \
        * (1 + 0.10 * np.exp(-((xn - 0.32) / 0.12) ** 2))
    hl = (0.0092 if body.sex == "f" else 0.0080) * base ** 0.5
    inside = np.where(yy >= 0, smooth(hu - yy, -0.0005, 0.0009), smooth(hl + yy, -0.0006, 0.0011))
    front = head * (P[:, 2] > nose[2] - 0.035) * (np.abs(P[:, 0] - nose[0]) < 1.2 * w)
    lips_a = front * inside * (1 - smooth(xn, 0.82, 1.0))
    lip_line = front * (1 - smooth(np.abs(yy), 0.0003, 0.0014)) * (1 - smooth(xn, 0.80, 1.08))
    lip_upper = lips_a * (yy > 0)
    # v3: the female top's under-bust band (a slightly darker elastic) and its seam line
    seam = band & (np.abs(y - band_y) < 0.0012) if band_y is not None else np.zeros(len(P), bool)
    return {"top": top, "bottom": bottom, "hem": hem, "stripe": stripe, "lips_a": lips_a, "lip_line": lip_line,
            "lip_upper": lip_upper, "band": band, "seam": seam}


def mouth_slit_y(body, nose):
    """Height of the mouth slit: the deepest point (smallest z) of the face's front profile in the midplane
    (x = the nose tip's) 2.8-4.2 cm under the nose tip. The profile is the head triangles cut by that plane,
    sampled finely, front-most within 0.5 mm of each height (vertices alone are too sparse there)."""
    T = body.tris[np.asarray(body.segs).astype(str)[body.tris[:, 0]] == "head"]
    V = body.verts
    x0 = nose[0]
    sd = V[T][:, :, 0] - x0
    cross = (sd.min(1) < 0) & (sd.max(1) > 0)
    pts = []
    for t, d in zip(T[cross], sd[cross]):
        e = [(i, j) for i, j in ((0, 1), (1, 2), (2, 0)) if (d[i] < 0) != (d[j] < 0)]
        q = [V[t[i]] + (V[t[j]] - V[t[i]]) * (d[i] / (d[i] - d[j])) for i, j in e]
        if len(q) == 2:
            pts.append(q[0][None] + np.linspace(0, 1, 12)[:, None] * (q[1] - q[0])[None])
    P = np.concatenate(pts)
    P = P[P[:, 2] > nose[2] - 0.04]
    ys = np.arange(nose[1] - 0.042, nose[1] - 0.028, 0.00025)
    prof = np.array([P[np.abs(P[:, 1] - y) < 0.0005, 2].max() if (np.abs(P[:, 1] - y) < 0.0005).any() else np.inf
                     for y in ys])
    return float(ys[int(np.argmin(prof))])


def scalp_alpha(P, seg, hair_V):
    """Hair colour painted on the scalp under the hair cards (v2): head texels within 3 mm of an opaque card vertex
    (parts.py marks them: the card's own alpha there), soft to 6 mm, so gaps between cards show hair and not skin;
    the cards' visible hairline sets its edge."""
    a = np.zeros(len(P))
    hd = np.nonzero(seg == "head")[0]
    if hair_V is None or not len(hd) or not len(hair_V):
        return a
    d = np.full(len(hd), np.inf)
    for i in range(0, len(hd), 1024):
        Q = P[hd[i:i + 1024]]
        d[i:i + 1024] = np.sqrt(((Q[:, None, :] - hair_V[None]) ** 2).sum(-1).min(1))
    # v4 (M2 UI critique #6): a soft hairline. The edge was a razor cut at 3-6 mm with notches at the card vertices;
    # now it fades over 2-8 mm and its distance is broken up by strand-shaped noise (stretched along y), so fine
    # hairs and skin mix at the edge
    Q = P[hd]
    dn = d + 0.0016 * value_noise(Q * np.array([1.0, 0.3, 1.0]), 0.0012, 31) + 0.0010 * value_noise(Q, 0.004, 32)
    a[hd] = 1 - smooth(dn, 0.002, 0.008)
    return a


def scalp_shade(P, seg, hair_V):
    """v4: the skin a little darker under and just past the hair (a scalp-tone underlay, 0..1 over 4-12 mm), so a
    gap between cards or the thinned hairline shows shaded scalp, not bright forehead skin."""
    a = np.zeros(len(P))
    hd = np.nonzero(seg == "head")[0]
    if hair_V is None or not len(hd) or not len(hair_V):
        return a
    d = np.full(len(hd), np.inf)
    for i in range(0, len(hd), 1024):
        Q = P[hd[i:i + 1024]]
        d[i:i + 1024] = np.sqrt(((Q[:, None, :] - hair_V[None]) ** 2).sum(-1).min(1))
    a[hd] = 1 - smooth(d, 0.004, 0.012)
    return a


def brow_alpha(body, P, seg, mh):
    """MakeHuman eyebrow010 (CC0) projected front-on into the albedo (v2): the card's x/y span fitted to our brow
    line (inner ends 9 mm from the midline, outer ends 2.6 cm past the eye centres, 21 mm above the eyes), then
    each face texel takes the card's alpha at its (x, y)."""
    import parts
    V, VT, F = parts.load_obj(os.path.join(mh, parts.BROW + ".obj"))
    T, TT = parts.triangulate(F)
    img = np.asarray(Image.open(os.path.join(mh, parts.BROW + ".png")).convert("RGBA"), np.float64) / 255
    # the strands are 1-2 px wide in a 512 px map: widen them a little and lift the alpha so the brow reads as a
    # brow on a 1024 atlas and at phone distance, not as a pencil line
    img[..., 3] = np.clip(2.2 * box_blur(img[..., 3], 2), 0, 1)
    eyes = parts.eye_spheres(body)
    ex = 0.5 * (abs(eyes["l"][0][0]) + abs(eyes["r"][0][0]))
    ey = 0.5 * (eyes["l"][0][1] + eyes["r"][0][1])
    ez = 0.5 * (eyes["l"][0][2] + eyes["r"][0][2])
    hw = 0.5 * np.ptp(V[:, 0])
    sx = (ex + 0.026) / hw
    sy = sx
    cy = V[:, 1].mean()
    X = V[:, 0] * sx
    Y = (V[:, 1] - cy) * sy + ey + 0.021
    a = np.zeros(len(P))
    face = np.nonzero((seg == "head") & (P[:, 2] > ez - 0.005) & (np.abs(P[:, 1] - ey - 0.021) < 0.02))[0]
    Q = P[face]
    for t in range(len(T)):
        i0, i1, i2 = T[t]
        ax, ay = X[[i0, i1, i2]], Y[[i0, i1, i2]]
        d = (ay[1] - ay[2]) * (ax[0] - ax[2]) + (ax[2] - ax[1]) * (ay[0] - ay[2])
        if abs(d) < 1e-14:
            continue
        l0 = ((ay[1] - ay[2]) * (Q[:, 0] - ax[2]) + (ax[2] - ax[1]) * (Q[:, 1] - ay[2])) / d
        l1 = ((ay[2] - ay[0]) * (Q[:, 0] - ax[2]) + (ax[0] - ax[2]) * (Q[:, 1] - ay[2])) / d
        l2 = 1 - l0 - l1
        ok = (l0 >= 0) & (l1 >= 0) & (l2 >= 0)
        if not ok.any():
            continue
        uv = l0[ok, None] * VT[TT[t, 0]] + l1[ok, None] * VT[TT[t, 1]] + l2[ok, None] * VT[TT[t, 2]]
        H, W = img.shape[:2]
        x = np.clip(uv[:, 0] * W, 0, W - 1).astype(int)
        y = np.clip((1 - uv[:, 1]) * H, 0, H - 1).astype(int)
        a[face[ok]] = np.maximum(a[face[ok]], img[y, x, 3])
    return a


def lid_lines(body, P, seg):
    """A soft lash line along each eye opening (upper lid darker): skin texels within 2.5 mm of the eye sphere."""
    import parts
    a = np.zeros(len(P))
    for c, r, g in parts.eye_spheres(body).values():
        d = np.linalg.norm(P - c, axis=1) - r
        front = (P - c) @ g > 0.3 * r
        up = smooth((P[:, 1] - c[1]) / r, -0.35, 0.15)
        a = np.maximum(a, (seg == "head") * front * (1 - smooth(d, 0.0008, 0.0025)) * (0.35 + 0.5 * up))
    return a


def edge_distance(Pg, inside, filled, reach):
    """Distance on the body (m, 3D, capped at reach) from each texel of the region inside (n, n) to the region's
    edge: the midpoints between neighbouring filled texels on either side of it. Island borders (UV seams) are no
    edge, so a binding runs on across seams at the same width. Cells of size reach hash the edge points."""
    pts = []
    for dy, dx in ((0, 1), (1, 0)):
        a_in = inside[:inside.shape[0] - dy, :inside.shape[1] - dx]
        b_in = inside[dy:, dx:]
        both = filled[:filled.shape[0] - dy, :filled.shape[1] - dx] & filled[dy:, dx:]
        e = both & (a_in != b_in)
        pa = Pg[:Pg.shape[0] - dy, :Pg.shape[1] - dx][e]
        pb = Pg[dy:, dx:][e]
        pts.append(0.5 * (pa + pb))
    E = np.concatenate(pts)
    Q = Pg[inside]
    d = np.full(len(Q), reach)
    if not len(E):
        return d
    cell = lambda X: np.floor(X / reach).astype(np.int64)
    key = lambda c: (c[:, 0] + 4096) * 67108864 + (c[:, 1] + 4096) * 8192 + (c[:, 2] + 4096)
    ke = key(cell(E))
    order = np.argsort(ke, kind="stable")
    ke, E = ke[order], E[order]
    cq = cell(Q)
    for ox in (-1, 0, 1):
        for oy in (-1, 0, 1):
            for oz in (-1, 0, 1):
                k = key(cq + np.array([ox, oy, oz]))
                lo = np.searchsorted(ke, k, "left")
                hi = np.searchsorted(ke, k, "right")
                cnt = hi - lo
                if not cnt.any():
                    continue
                qi = np.repeat(np.arange(len(Q)), cnt)
                ei = np.repeat(lo - np.cumsum(np.r_[0, cnt[:-1]]), cnt) + np.arange(cnt.sum())
                for c0 in range(0, len(qi), 1 << 22):
                    q, e = qi[c0:c0 + (1 << 22)], ei[c0:c0 + (1 << 22)]
                    np.minimum.at(d, q, np.linalg.norm(Q[q] - E[e], axis=1))
    return d


def sample_tile_bilinear(tile, u, v):
    n = tile.shape[0]
    x, y = u * n - 0.5, v * n - 0.5
    x0, y0 = np.floor(x).astype(np.int64), np.floor(y).astype(np.int64)
    fx, fy = x - x0, y - y0
    g = lambda yy, xx: tile[np.mod(yy, n), np.mod(xx, n)]
    return (g(y0, x0) * (1 - fx) + g(y0, x0 + 1) * fx) * (1 - fy) + (g(y0 + 1, x0) * (1 - fx) + g(y0 + 1, x0 + 1) * fx) * fy


def triplanar_smooth(tile, P, N, scale):
    w = np.abs(N) ** 4
    w /= w.sum(1, keepdims=True)
    q = P / scale
    return (w[:, 0] * sample_tile_bilinear(tile, q[:, 1], q[:, 2]) +
            w[:, 1] * sample_tile_bilinear(tile, q[:, 0] + 0.37, q[:, 2]) +
            w[:, 2] * sample_tile_bilinear(tile, q[:, 0] + 0.71, q[:, 1]))


def tangent_normals(body, tri, filled, Hg, Nn):
    """Tangent-space normals (texels of filled, unit) of the height field Hg (n, n, metres over the surface): the
    surface gradient from the texel differences and each triangle's UV->3D map, in the frame T = dP/du (made
    normal to N), B = N x T flipped to the side of dP/dv (OpenGL / MikkTSpace-style: green = +v), so a renderer
    that builds its frame from the UVs (per vertex or from screen derivatives) reads it the same way."""
    n = Hg.shape[0]
    V, T, UV = body.verts, body.tris, body.corner_uv.astype(np.float64)
    e1, e2 = V[T[:, 1]] - V[T[:, 0]], V[T[:, 2]] - V[T[:, 0]]
    d1, d2 = UV[:, 1] - UV[:, 0], UV[:, 2] - UV[:, 0]
    det = d1[:, 0] * d2[:, 1] - d1[:, 1] * d2[:, 0]
    det = np.where(np.abs(det) < 1e-14, 1e-14, det)
    Pu = (e1 * d2[:, 1:2] - e2 * d1[:, 1:2]) / det[:, None]     # dP/du
    Pv = (e2 * d1[:, 0:1] - e1 * d2[:, 0:1]) / det[:, None]     # dP/dv

    def diff(axis):
        f = filled
        a = np.roll(Hg, -1, axis)
        b = np.roll(Hg, 1, axis)
        fa = np.roll(f, -1, axis)
        fb = np.roll(f, 1, axis)
        if axis == 0:
            fa[-1], fb[0] = False, False
        else:
            fa[:, -1], fb[:, 0] = False, False
        return np.where(fa & fb, 0.5 * (a - b), np.where(fa, a - Hg, np.where(fb, Hg - b, 0.0)))
    hu = diff(1)[filled] * n            # dh/du (u runs with the column)
    hv = -diff(0)[filled] * n           # dh/dv (row 0 is v = 1)
    ti = tri[filled]
    A, B = Pu[ti], Pv[ti]
    g11, g12, g22 = (A * A).sum(1), (A * B).sum(1), (B * B).sum(1)
    gd = np.maximum(g11 * g22 - g12 * g12, 1e-20)
    a = (g22 * hu - g12 * hv) / gd
    b = (g11 * hv - g12 * hu) / gd
    grad = A * a[:, None] + B * b[:, None]                      # surface gradient of h
    Tn = A - (A * Nn).sum(1, keepdims=True) * Nn
    Tn /= np.maximum(np.linalg.norm(Tn, axis=1, keepdims=True), 1e-12)
    Bn = np.cross(Nn, Tn)
    Bn *= np.where((Bn * B).sum(1) < 0, -1.0, 1.0)[:, None]
    nt = np.stack([-(grad * Tn).sum(1), -(grad * Bn).sum(1), np.ones(len(ti))], 1)
    return nt / np.linalg.norm(nt, axis=1, keepdims=True)


def print_logo(body, n, filled, P, Nn, seg, J, g, col, knit):
    """v6: prints the Kinetry mark (logo.py) on the top. The texel size (m) is the median spacing of neighbouring top
    texels in the rest pose. Stops the bake when a print would come within logo.MARGIN_M of a garment edge, hem,
    band, binding or the band's seam (it would be cut or pulled over an edge)."""
    import logo
    grid = np.zeros((n, n), bool)
    grid[filled] = g["top"]
    Pg = np.zeros((n, n, 3))
    Pg[filled] = P
    both = grid[:, 1:] & grid[:, :-1]
    texel_m = float(np.median(np.linalg.norm(Pg[:, 1:][both] - Pg[:, :-1][both], axis=1)))
    cov, prints, near = logo.place(P, Nn, seg, J, body.sex, texel_m)
    reach = BIND_M + logo.MARGIN_M + 0.002
    dd = np.full((n, n), 1.0)
    dd[grid] = edge_distance(Pg, grid, filled, reach)
    edge_d = dd[filled]
    keep = BIND_M + logo.MARGIN_M if body.sex == "f" else logo.MARGIN_M
    open_fabric = g["top"] & ~g["band"] & ~g["hem"] & ~g["seam"] & (edge_d > keep)
    bad = int((near & ~open_fabric).sum())
    if bad:
        raise SystemExit(f"logo: {bad} texels of a print within {logo.MARGIN_M * 1000:.0f} mm of a garment edge")
    for k in cov:
        cov[k] = cov[k] * g["top"]
    col = col.copy()
    col[g["top"]] = logo.composite(col[g["top"]], {k: v[g["top"]] for k, v in cov.items()}, knit[g["top"]],
                                   srgb_to_lin)
    ink = cov["figure"] + cov["accent"] + cov["ground"]
    g["logo"] = ink > 0.5
    return col, {"_ink": ink, "texel_mm": round(texel_m * 1000, 3), "margin_mm": logo.MARGIN_M * 1000, "prints": prints,
                 "ink_srgb": logo.INK, "opacity": logo.OPACITY}


def bake(body, skin_png, n, ss=SUPERSAMPLE, mh=None, hair_V=None, ao_meshes=None):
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
    hv = body.verts[body.segs == "head"]
    nose = hv[np.argmax(hv[:, 2])]
    cheeks = (seg == "head") & (P[:, 2] > nose[2] - 0.06) & \
        (((np.abs(P[:, 0]) - 0.042) / 0.018) ** 2 + ((P[:, 1] - nose[1] + 0.005) / 0.016) ** 2 < 1)
    tint = np.array([1.08, 0.94, 0.92])
    skin *= (1 + (tint - 1)[None] * (0.6 * warm + 0.5 * cheeks)[:, None])
    la = g["lips_a"][:, None]
    skin *= 1 + la * (LIP_TINT[body.sex] - 1)[None]
    skin *= (1 - 0.07 * g["lip_upper"] - 0.38 * g["lip_line"])[:, None]   # v4: upper lip faces down; the lip line
    skin *= (1 - 0.18 * cav)[:, None]
    # lash lines, brows (MakeHuman eyebrow010 alpha) and the scalp under the hair cards (v2)
    lid = lid_lines(body, P, seg)
    skin *= (1 - 0.55 * lid)[:, None]
    hair_c = srgb_to_lin(HAIR_SRGB[body.sex])[None]
    strands = 1 + 0.18 * value_noise(P * np.array([1.0, 0.25, 1.0]), 0.0015, 21) + 0.08 * value_noise(P, 0.01, 22)
    brow = brow_alpha(body, P, seg, mh) if mh else np.zeros(len(P))
    scalp = scalp_alpha(P, seg, hair_V)
    skin *= (1 - 0.28 * scalp_shade(P, seg, hair_V))[:, None]
    skin = skin * (1 - 0.9 * brow[:, None]) + 0.9 * brow[:, None] * hair_c * 0.55
    skin = skin * (1 - scalp[:, None]) + scalp[:, None] * hair_c * strands[:, None] * 0.75

    knit = 1 + 0.035 * value_noise(P, 0.0025, 11) + 0.02 * value_noise(P, 0.02, 12)
    col = skin.copy()
    cl = CLOTH[body.sex]
    for name in ("bottom", "top"):
        m = g[name]
        col[m] = srgb_to_lin(cl[name])[None] * knit[m, None] * (1 - 0.12 * cav[m, None])
    col[g["stripe"]] = srgb_to_lin(cl["stripe"])[None] * knit[g["stripe"], None]
    col[g["hem"]] *= 0.78
    if body.sex == "f":
        # v3: a 6 mm binding along every edge of the top (neckline, straps, armholes, hem), the under-bust band a
        # touch darker with a seam line on its upper edge
        grid = np.zeros((n, n), bool)
        grid[filled] = g["top"]
        Pg = np.zeros((n, n, 3))
        Pg[filled] = P
        dd = np.full((n, n), 1.0)
        dd[grid] = edge_distance(Pg, grid, filled, 0.008)
        dist = dd[filled]
        bind = g["top"] * (1 - smooth(dist, BIND_M - 0.0008, BIND_M + 0.0008))
        col *= (1 - 0.22 * bind)[:, None]
        col[g["band"]] *= 0.9
        col[g["seam"]] *= 0.72
        g["bind"] = bind > 0.5
    # v6: the Kinetry mark printed on the top (logo.py): small on the wearer's left chest, bigger on the upper back
    col_plain = col
    col, logo_info = print_logo(body, n, filled, P, Nn, seg, J, g, col, knit)
    # skin mask (R6): where the shader may re-tint the skin tone (not cloth, scalp hair or brows)
    cloth = (g["top"] | g["bottom"] | g["stripe"]).astype(float)
    skin_m = (1 - cloth) * (1 - scalp) * (1 - 0.9 * brow)

    img = np.zeros((n, n, 3))
    img[filled] = col
    raw = img.copy()
    # the gutter is pushed and pulled from the colours before the print (fix round 1, S1): push-pull's coarse block
    # averages took the ink into the gutter far from a print (up to 144/255 lighter than v5), and the mips pulled that
    # into the spine seam as a light line; only the zone next to a print (below) takes the print's colours
    img = np.zeros((n, n, 3))
    img[filled] = col_plain
    img = push_pull(img, filled)
    img[filled] = col
    cg = np.zeros((n, n))
    cg[filled] = (g["top"] | g["bottom"]).astype(float) + 2.0 * g["stripe"]
    # v6: the back print crosses the UV seam at the spine. Near a print the gutter takes its own island's colours by
    # dilation instead of push-pull's coarse block averages (a grey seam line through the print when the viewer
    # filters across the island border), and its garment edge value too, so the edge softening below doesn't take the
    # island border for a garment edge and blur the print there. Elsewhere the gutter is v5's. Fix round 1 (S1): the
    # zone reaches GUTTER_ZONE output texels (was 6), past what mip 4's 16 x 16 blocks average, so no mip down to 4
    # mixes a coarse gutter average into the print at the seam. (np.roll wraps at the atlas border: the wrapped part is
    # gutter of the far side, filled by its own nearest island, harmless.)
    lg = np.zeros((n, n), bool)
    lg[filled] = g["logo"]
    zone = lg.copy()
    reach = GUTTER_ZONE * ss
    for _ in range(reach // 4):   # rounds of a 9 x 9 box: within reach bake texels of a print
        zone = sum(np.roll(np.roll(zone, dy, 0), dx, 1) for dy in range(-4, 5) for dx in range(-4, 5)) > 0
    zone &= ~filled
    if zone.any():
        dimg, dfill = dilate(raw, filled, rounds=reach)
        dcg, _ = dilate(cg[..., None], filled, rounds=reach)
        repl = zone & dfill
        img[repl] = dimg[repl]
        cg[repl] = dcg[repl, 0]
    down = lambda a: a.reshape(n_out, ss, n_out, ss, *a.shape[2:]).mean((1, 3))
    lin = down(img)
    # v4 (M2 UI critique #9): hard cloth/skin colour edges (straps, racerback, waistband, neckline, hems, stripes)
    # softened over about 2 texels before ETC2, whose 4x4 blocks fringed them with pink/blue specks; the normal map
    # keeps the edge sharp
    cm = down(cg)
    k3 = lambda a: sum(np.roll(np.roll(a, dy, 0), dx, 1) for dy in (-1, 0, 1) for dx in (-1, 0, 1)) / 9
    edge = np.clip(4 * np.abs(k3(cm) - cm) + 2 * (k3(cm ** 2) - k3(cm) ** 2), 0, 1)
    edge = np.clip(k3(edge) * 1.5, 0, 1)
    # v5 (M2 UI recheck 1, item 9): the softening only on the cloth side of a cloth/skin edge. Skin texels keep the
    # painted skin colour right up to the edge, so the skin mask (now at this size) and the viewer's skin test agree
    # there; a blend reaching into the skin left texels of no clear hue that ETC2 turned into yellow, purple and
    # dark-red specks, clearest under the Deep tone. Stripes (cloth on cloth) soften on both sides as before.
    edge = (edge * smooth(cm, 0.35, 0.65))[..., None]
    b121 = lambda a: (np.roll(a, -1, 0) + 2 * a + np.roll(a, 1, 0)) / 4
    blur = b121(b121(np.swapaxes(b121(b121(np.swapaxes(lin, 0, 1))), 0, 1)))
    lin = lin * (1 - edge) + blur * edge
    out = np.round(lin_to_srgb(np.clip(lin, 0, 1)) * 255).astype(np.uint8)
    mk = np.zeros((n, n, 1))
    mk[filled, 0] = skin_m
    mk = push_pull(mk, filled)[..., 0]
    k = n // MASK_SIZE
    mask = np.round(np.clip(mk.reshape(MASK_SIZE, k, MASK_SIZE, k).mean((1, 3)), 0, 1) * 255).astype(np.uint8)
    masks = np.zeros((n, n, 3))
    for i, m in enumerate((g["top"], g["bottom"], scalp > 0.5)):
        mm = np.zeros(len(P))
        mm[m] = 255
        masks[..., i][filled] = mm
    masks = np.round(down(masks)).astype(np.uint8)
    # v3: a subtle tangent-space normal map: skin relief from the same MakeHuman CC0 detail block (bilinear), knit
    # on the clothes, the clothes standing a little proud of the skin at every garment edge, the top's binding
    # raised and the band's seam sunk
    hgt = HEIGHT_M["skin"] * triplanar_smooth(tile, P, Nn, DETAIL_TILE_M) / max(float(tile.std()), 1e-6) * skin_m
    # the cloth rises over 2.5 mm from its edge (a hard step was one texel tall and drew a stair-stepped line)
    cg = np.zeros((n, n), bool)
    cg[filled] = cloth > 0.5
    Pg = np.zeros((n, n, 3))
    Pg[filled] = P
    cd = np.full((n, n), 1.0)
    cd[cg] = edge_distance(Pg, cg, filled, 0.004)
    rise = smooth(cd[filled], 0.0, 0.0025)
    ink = np.clip(logo_info.pop("_ink"), 0, 1) if "_ink" in logo_info else np.zeros(len(P))
    hgt = hgt + cloth * rise * (HEIGHT_M["cloth"] + HEIGHT_M["knit"] * value_noise(P, 0.0025, 11) * (1 - ink))
    hgt = hgt + HEIGHT_M["print"] * ink
    if body.sex == "f":
        hgt = hgt + HEIGHT_M["binding"] * bind - HEIGHT_M["seam"] * g["seam"]
    hgt = hgt + HEIGHT_M["hem"] * g["hem"] * cloth
    Hg = np.zeros((n, n))
    Hg[filled] = hgt
    nt = np.zeros((n, n, 3))
    nt[filled] = tangent_normals(body, tri, filled, Hg, Nn)
    nt = down(nt)
    nf = down(filled.astype(float)) > 0
    nt = push_pull(nt / np.maximum(np.linalg.norm(nt, axis=-1, keepdims=True), 1e-9), nf)
    nt /= np.maximum(np.linalg.norm(nt, axis=-1, keepdims=True), 1e-9)
    nmap = np.round((nt * 0.5 + 0.5) * 255).astype(np.uint8)
    tilt = np.degrees(np.arccos(np.clip(nt[nf][:, 2], -1, 1)))
    # v4 (M2 UI critique #1b): ambient occlusion in the rest pose (ao.py), the body, eyes and opaque hair cards as
    # occluders; per vertex, then per texel by barycentrics; AO_SIZE, R11 in the pack (1 = open). The renderer
    # multiplies its ambient (and a little of the key) by it.
    aomap, ao_info = None, None
    if ao_meshes is not None:
        import ao as aomod
        occ = aomod.Occluders([(V, T)] + list(ao_meshes))
        av = aomod.smooth_vertex(occ.ao(V, Nv), np.asarray(T, np.int64))
        at = np.zeros((n, n, 1))
        at[filled, 0] = np.einsum("tk,tk->t", b, av[T[ti]])
        at = push_pull(at, filled)[..., 0]
        k = n // AO_SIZE
        aomap = np.round(np.clip(at.reshape(AO_SIZE, k, AO_SIZE, k).mean((1, 3)), 0, 1) * 255).astype(np.uint8)
        ao_info = {"size": AO_SIZE, "voxel_m": aomod.VOXEL, "dist_m": aomod.DIST, "dirs": aomod.NDIR,
                   "vertex_mean": round(float(av.mean()), 4), "vertex_p05": round(float(np.percentile(av, 5)), 4),
                   "texel_mean": round(float(at[filled].mean()), 4)}
    info = {"size": n_out, "supersample": ss,
            "normal_map": {"tilt_deg_mean": round(float(tilt.mean()), 2), "tilt_deg_p99": round(float(np.percentile(tilt, 99)), 2),
                           "tilt_deg_max": round(float(tilt.max()), 2), "height_m": HEIGHT_M}, "coverage": round(float(down(filled.astype(float)).astype(bool).mean()), 4), "detail": dinfo,
            "skin_srgb": SKIN_SRGB[body.sex], "cloth_srgb": cl, "hair_srgb": HAIR_SRGB[body.sex],
            "skin_mask": {"size": MASK_SIZE, "mean": round(float(mask.mean() / 255), 4)},
            "texels": {k: int(np.asarray(v > 0.5).sum()) for k, v in g.items()},
            "brow_texels": int((brow > 0.5).sum()), "scalp_texels": int((scalp > 0.5).sum()), "logo": logo_info}
    if ao_info:
        info["ao"] = ao_info
    return out, masks, mask, info, nmap, aomap


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--skin", required=True)
    ap.add_argument("--size", type=int, default=1024)
    ap.add_argument("--out", required=True)
    ap.add_argument("--json")
    ap.add_argument("--masks")
    ap.add_argument("--skin-mask", help="R6 skin mask (8-bit grey PNG, MASK_SIZE)")
    ap.add_argument("--normal", help="v3: tangent-space normal map (RGB PNG, linear, the albedo's size)")
    ap.add_argument("--mh", help="MakeHuman system assets folder (brows)")
    ap.add_argument("--parts", help="parts.npz from parts.py (the scalp under the hair cards)")
    ap.add_argument("--ao", help="v4: ambient occlusion map (8-bit grey PNG, AO_SIZE, 1 = open); needs --parts")
    a = ap.parse_args()
    body = body_io.load(a.body)
    hair_V, ao_meshes = None, None
    if a.parts:
        z = np.load(a.parts)
        hair_V = z["hair_V"][z["hair_opaque"]] if "hair_opaque" in z else z["hair_V"]
        if a.ao:
            hT = z["hair_T"]
            if "hair_opaque" in z:
                hT = hT[z["hair_opaque"][hT].all(1)]
            ao_meshes = [(z["eyes_V"], z["eyes_T"]), (z["hair_V"], hT)]
    elif a.ao:
        raise SystemExit("--ao needs --parts")
    img, masks, mask, info, nmap, aomap = bake(body, a.skin, a.size, mh=a.mh, hair_V=hair_V, ao_meshes=ao_meshes)
    if a.ao:
        Image.fromarray(aomap, "L").save(a.ao, optimize=False, compress_level=9)
    if a.normal:
        Image.fromarray(nmap, "RGB").save(a.normal, optimize=False, compress_level=9)
    Image.fromarray(img).save(a.out, optimize=False, compress_level=9)
    if a.masks:
        Image.fromarray(masks).save(a.masks)
    if a.skin_mask:
        Image.fromarray(mask, "L").save(a.skin_mask, optimize=False, compress_level=9)
    if a.json:
        json.dump(info, open(a.json, "w"), indent=1)
    print(f"{os.path.basename(a.out)}: {a.size}^2, coverage {info['coverage']}, detail block {info['detail']}")


if __name__ == "__main__":
    main()
