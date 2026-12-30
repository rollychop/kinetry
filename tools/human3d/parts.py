"""Eyes and hair cards for a body (v2, M0 review #4), from MakeHuman system assets (CC0 1.0), fitted to our GNM
head. NumPy + Pillow only.

python3 -I parts.py --body work/gnm-f.npz --mh /tmp/src/mh --out work/parts-f [--preview]

- Eyes: MakeHuman's high-poly eyeball (the front cap with its UVs; the separate cornea shell is dropped, the app's
  shader gives the wet highlight), each eye scaled and turned onto the sphere of GNM's own eye interior, 0.4 mm
  behind it so the lids always close over it. Texture: the MakeHuman eye map (brown_eye / brownlight_eye),
  downsampled to 512 px.
- Hair: ponytail01 (F) / short02 (M). MakeHuman's asset files are each in their own frame (the fitting data
  refers to MakeHuman's base mesh, which we don't use), so the cap is fitted to our scalp: a bounding-box start,
  then an anisotropic scale + translation solved by least squares so the inner layer sits HAIR_OFFSET outside the
  scalp (ICP, point-to-plane), then every vertex pushed out of the body (head, neck, torso) and the push smoothed
  over the hair mesh. Our own colour: the texture's luminance re-tinted (HAIR_SRGB), alpha kept.
- Brows (bake.py): MakeHuman eyebrow010's alpha, fitted to our brow line and projected front-on into the albedo.
Rigid to the head bone (the app skins them with weight 255 on the head).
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

HAIR = {"f": "hair/ponytail01/ponytail01", "m": "hair/short02/short02"}
EYE_MAP = {"f": "eyes/materials/brownlight_eye.png", "m": "eyes/materials/brown_eye.png"}
EYE_OBJ = "eyes/high-poly/high-poly.obj"
BROW = "eyebrows/eyebrow010/eyebrow010"
HAIR_SRGB = {"f": (84, 56, 38), "m": (34, 27, 22)}
IRIS_SRGB = {"f": (92, 62, 40), "m": (66, 44, 30)}
HAIR_OFFSET = 0.0025      # inner hair layer above the scalp (m)
PUSH_MIN = 0.0015         # no hair vertex closer than this to the skin (m)
EYE_BACK = 0.0004         # eyeball set back from GNM's eye surface (m)
TEX_HAIR = 512
TEX_EYE = 512


def mh_files(sex):
    """MakeHuman system asset members a body's parts read (for the licence gate)."""
    h = HAIR[sex]
    return [f"{h}.obj", f"{h}_diffuse.png", EYE_OBJ, EYE_MAP[sex], f"{BROW}.obj", f"{BROW}.png"]


def load_obj(path):
    V, VT, F = [], [], []
    for line in open(path, errors="replace"):
        if line.startswith("v "):
            V.append([float(x) for x in line.split()[1:4]])
        elif line.startswith("vt "):
            VT.append([float(x) for x in line.split()[1:3]])
        elif line.startswith("f "):
            F.append([[int(x) - 1 if x else -1 for x in (t.split("/") + ["", ""])[:2]] for t in line.split()[1:]])
    return np.array(V, float), np.array(VT, float), F


def triangulate(F):
    """Polygons -> (T, 3) vertex indices and (T, 3) uv indices (fans)."""
    tv, tt = [], []
    for f in F:
        for k in range(1, len(f) - 1):
            tv.append([f[0][0], f[k][0], f[k + 1][0]])
            tt.append([f[0][1], f[k][1], f[k + 1][1]])
    return np.array(tv), np.array(tt)


def components(n, T):
    par = np.arange(n)

    def find(x):
        while par[x] != x:
            par[x] = par[par[x]]
            x = par[x]
        return x
    for a, b, c in T:
        for u, v in ((a, b), (a, c)):
            ru, rv = find(u), find(v)
            if ru != rv:
                par[max(ru, rv)] = min(ru, rv)
    return np.array([find(i) for i in range(n)])


def sphere_fit(P):
    A = np.c_[2 * P, np.ones(len(P))]
    x = np.linalg.lstsq(A, (P ** 2).sum(1), rcond=None)[0]
    c = x[:3]
    return c, float(np.sqrt(x[3] + c @ c))


def closest(P, V, T, k=12):
    """Closest points on (V, T) for P: (points, interpolated unit normals)."""
    import pack
    tri, bary = pack.transfer(V, T, P, k=k)
    N = rigmath.vertex_normals(V, T)
    Q = np.einsum("nk,nkc->nc", bary, V[T[tri]])
    n = np.einsum("nk,nkc->nc", bary, N[T[tri]])
    return Q, n / np.linalg.norm(n, axis=1, keepdims=True)


def _unit_rows(D):
    n = np.linalg.norm(D, axis=1, keepdims=True)
    return np.where(n > 1e-12, D / np.maximum(n, 1e-12), 0.0)


def eye_spheres(body):
    out = {}
    for s, sg in (("l", 1), ("r", -1)):
        P = body.eyes_verts[body.eyes_verts[:, 0] * sg > 0]
        c, r = sphere_fit(P)
        g = P.mean(0) - c
        out[s] = (c, r, g / np.linalg.norm(g))
    return out


def fit_eyes(body, mh):
    V, VT, F = load_obj(os.path.join(mh, EYE_OBJ))
    T, TT = triangulate(F)
    lab = components(len(V), T)
    comps = {l: np.nonzero(lab == l)[0] for l in np.unique(lab)}
    gs = eye_spheres(body)
    outV, outT, outUV = [], [], []
    for side, sg in (("l", 1), ("r", -1)):
        # this eye's two shells; the eyeball is the one whose UVs cover the iris image (the larger UV span)
        mine = [ix for ix in comps.values() if np.sign(V[ix, 0].mean()) == sg]
        def uv_span(ix):
            tt = TT[np.isin(T[:, 0], ix)]
            return np.ptp(VT[tt.reshape(-1)], axis=0).prod()
        ball = max(mine, key=uv_span)
        c0, r0 = sphere_fit(V[ball])
        g0 = V[ball].mean(0) - c0
        g0 /= np.linalg.norm(g0)
        c1, r1, g1 = gs[side]
        R = rigmath.swing(g0, g1)
        s = (r1 - EYE_BACK) / r0
        P = c1 + (V[ball] - c0) @ R.T * s
        remap = -np.ones(len(V), int)
        remap[ball] = np.arange(len(ball)) + sum(len(x) for x in outV)
        sel = np.isin(T[:, 0], ball)
        outV.append(P)
        outT.append(remap[T[sel]])
        outUV.append(VT[TT[sel]])
    return np.concatenate(outV), np.concatenate(outT), np.concatenate(outUV)


def head_region(body):
    """Skin vertices the hair may touch (head, neck and upper torso) and the scalp (head above the ears)."""
    J = {k: body.joints[i] for k, i in body.logical.items()}
    up = body.verts[:, 1] > J["spine3"][1] - 0.05
    return up, J


def fit_hair(body, mh, sex):
    V, VT, F = load_obj(os.path.join(mh, HAIR[sex] + ".obj"))
    T, TT = triangulate(F)
    V = V * 0.1   # MakeHuman decimetres -> metres
    up, J = head_region(body)
    eyes = eye_spheres(body)
    eye_y = 0.5 * (eyes["l"][0][1] + eyes["r"][0][1])
    head = body.verts[(body.segs == "head")]
    top = head[:, 1].max()
    band = head[head[:, 1] > eye_y + 0.02]
    # start: the hair's top 6 cm (the cap) onto our skull's top 6 cm, a few mm out
    htop = V[:, 1].max()
    cap = V[V[:, 1] > htop - 0.06]
    sk = head[head[:, 1] > top - 0.06]
    s0 = np.array([np.ptp(sk[:, 0]) + 0.012, 1.0, np.ptp(sk[:, 2]) + 0.012]) / \
        np.array([np.ptp(cap[:, 0]), 1.0, np.ptp(cap[:, 2])])
    s0[1] = 0.5 * (s0[0] + s0[2])
    ctr_h = np.array([cap[:, 0].mean(), htop, 0.5 * (cap[:, 2].min() + cap[:, 2].max())])
    ctr_g = np.array([sk[:, 0].mean(), top + 0.006, 0.5 * (sk[:, 2].min() + sk[:, 2].max())])
    s, t = s0.copy(), ctr_g - s0 * ctr_h
    # ICP: the scalp-side layer of the cap at HAIR_OFFSET outside the skull (point-to-plane, scale + translation)
    scalp_idx = np.nonzero(up)[0]
    SV = body.verts
    capmask = V[:, 1] > htop - 0.11
    for it in range(20):
        P = V * s + t
        Q, n = closest(P[capmask], SV, body.tris)
        d = ((P[capmask] - Q) * n).sum(1)
        inner = d < np.percentile(d, 35)
        Pi, Qi, ni = V[capmask][inner], Q[inner], n[inner]
        # n . (k s0 p + t) = n . q + offset: one scale factor on the start's per-axis scale, and a translation
        # (a free per-axis scale collapses the cap onto the skull's curvature)
        A = np.c_[(ni * Pi * s0).sum(1), ni]
        b = (ni * Qi).sum(1) + HAIR_OFFSET
        lam = 0.5 * np.sqrt(len(b))
        A = np.vstack([A, [lam, 0, 0, 0]])
        b = np.concatenate([b, [lam]])
        x = np.linalg.lstsq(A, b, rcond=None)[0]
        s, t = x[0] * s0, x[1:]
    P = V * s + t
    # push every hair vertex out of the head, neck and upper torso; smooth the push over the hair mesh
    sub = np.nonzero(up)[0]
    remap = -np.ones(len(SV), int)
    remap[sub] = np.arange(len(sub))
    keep_t = body.tris[up[body.tris].all(1)]
    Vs, Ts = SV[sub], remap[keep_t]
    e = rigmath.edges_of(T)
    deg = np.zeros(len(P))
    np.add.at(deg, e[:, 0], 1)
    np.add.at(deg, e[:, 1], 1)
    deg = np.maximum(deg, 1)[:, None]
    for it in range(6):
        Q, n = closest(P, Vs, Ts)
        d = ((P - Q) * n).sum(1)
        D = np.where((d < PUSH_MIN)[:, None], n * (PUSH_MIN - d)[:, None], 0.0)
        if it < 5:   # smoothed pushes first (cards move together), the last round exact
            for _ in range(3):
                acc = np.zeros_like(D)
                np.add.at(acc, e[:, 0], D[e[:, 1]])
                np.add.at(acc, e[:, 1], D[e[:, 0]])
                D = np.maximum(np.linalg.norm(D, axis=1), np.linalg.norm(acc / deg, axis=1))[:, None] * \
                    _unit_rows(D + acc / deg)
        P = P + D
    Q, n = closest(P, Vs, Ts)
    d = ((P - Q) * n).sum(1)
    info = {"scale": s.tolist(), "translate": t.tolist(), "min_skin_gap_mm": round(float(d.min() * 1e3), 2),
            "verts": int(len(P)), "tris": int(len(T))}
    return P, T, VT[TT], info


def retint(img, rgb, size, card_uv=None):
    """Hair texture in our colour: luminance (normalised to its mean over opaque texels) times HAIR_SRGB in linear
    light; alpha kept. v3: colour and alpha are resized apart (a premultiplied RGBA resize left every clear texel
    black, so filtered card edges drew dark outlines that read as grey layers up close), texels no card maps (the
    source's watermark, stray specks) turn clear, and colour is pushed into every clear texel at the final size."""
    import bake
    a = np.asarray(img.convert("RGBA"), np.float64) / 255
    lum = np.einsum("hwc,c->hw", bake.srgb_to_lin(a[..., :3] * 255), [0.2126, 0.7152, 0.0722])
    op = a[..., 3] > 0.5
    lum = lum / max(float(lum[op].mean()), 1e-6)
    col = bake.srgb_to_lin(rgb)[None, None] * np.clip(lum, 0, 3)[..., None]
    col = bake.push_pull(col, a[..., 3] > 0.02)
    rs = lambda ch: np.asarray(Image.fromarray(ch.astype(np.float32), "F").resize((size, size), Image.LANCZOS), np.float64)
    col = np.stack([rs(col[..., c]) for c in range(3)], -1)
    al = np.clip(rs(a[..., 3]), 0, 1)
    info = {"cleared_texels": 0}
    if card_uv is not None:
        tri, _ = bake.rasterize(np.asarray(card_uv, np.float64), size)
        _, cov = bake.dilate(np.zeros((size, size, 1)), tri >= 0, rounds=3)
        keep = (al <= 0.02) | cov
        # only trust the cover when it holds nearly all of the opaque texels (cards with wrapped UVs would not)
        if (cov & (al > 0.5)).sum() >= 0.98 * max((al > 0.5).sum(), 1):
            info["cleared_texels"] = int((~keep).sum())
            al = np.where(cov, al, 0.0)
        info["cover"] = round(float((cov & (al > 0.5)).sum() / max((al > 0.5).sum(), 1)), 4)
    col = bake.push_pull(np.clip(col, 0, None), al > 0.02)
    out = np.concatenate([bake.lin_to_srgb(col), al[..., None]], -1)
    return Image.fromarray(np.round(np.clip(out, 0, 1) * 255).astype(np.uint8), "RGBA"), info


# v5 (M2 UI recheck 1, item 6): the cards' own front edge drew a hard, notched hairline at face zoom (the viewer
# sharpens alpha to about one pixel for alpha-to-coverage, so a soft alpha ramp would come out as a smooth hard line
# again). The front band now thins out strand by strand: over HAIRLINE_M from the hairline a strand texture (noise
# smeared along the hair's flow, line integral convolution) decides which texels stay, fewer toward the edge, so the
# hairline ends in single hairs with scalp between them. The male cap also gets strand direction: its source map is
# a photo with blotches (it read mottled), so its broad shading is calmed and the same flow strands are laid in.
HAIRLINE_M = {"f": 0.006, "m": 0.007}   # width of the thinning band (m)
LIC_STEPS = 12                          # texels each way along the flow
STRAND_GAIN = {"f": 0.0, "m": 0.45}     # strand contrast laid into the colour (luminance, x std)
MOTTLE_KEEP = {"f": 1.0, "m": 0.45}     # power on the source's broad shading (1 = unchanged)
TIP_LIGHT = 0.18                        # tips in the band a little lighter


def _hair_frame(body, sex):
    """Head centre and the flow source: the crown (short male cut: hair grows out from it) or the ponytail's tie
    (female: hair pulled back toward it)."""
    eyes = eye_spheres(body)
    em = 0.5 * (eyes["l"][0] + eyes["r"][0])
    c = em + np.array([0.0, 0.02, -0.085])
    top = body.verts[body.segs == "head"][:, 1].max()
    if sex == "m":
        return c, np.array([0.0, top - 0.015, c[2] - 0.06]), 1.0
    return c, c + np.array([0.0, 0.035, -0.095]), -1.0


def _lic(noise, dirs, filled, steps=LIC_STEPS):
    """Line integral convolution: each texel averages the noise along its flow line (both ways), stopping where the
    line leaves the cards' texels; dirs are unit (row, col) steps."""
    n = noise.shape[0]
    rr, cc = np.nonzero(filled)
    acc = noise[rr, cc].copy()
    cnt = np.ones(len(rr))
    for sgn in (1.0, -1.0):
        r, c = rr.astype(float), cc.astype(float)
        alive = np.ones(len(rr), bool)
        for k in range(steps):
            ir = np.clip(np.round(r).astype(int), 0, n - 1)
            ic = np.clip(np.round(c).astype(int), 0, n - 1)
            alive &= filled[ir, ic]
            d = dirs[ir, ic]
            r = r + sgn * d[:, 0]
            c = c + sgn * d[:, 1]
            ir = np.clip(np.round(r).astype(int), 0, n - 1)
            ic = np.clip(np.round(c).astype(int), 0, n - 1)
            alive &= filled[ir, ic] & (r >= 0) & (r < n) & (c >= 0) & (c < n)
            w = alive * (1 - k / (steps + 1))
            acc += w * noise[ir, ic]
            cnt += w
    out = np.zeros_like(noise)
    out[rr, cc] = acc / cnt
    return out


def hair_look(img, hV, hT, hUV, body, sex, seed=7):
    """The v5 hairline and strand pass on the re-tinted card texture (see HAIRLINE_M)."""
    import bake
    rgba = np.asarray(img.convert("RGBA"), np.float64) / 255
    n = rgba.shape[0]
    al = rgba[..., 3].copy()
    lin = bake.srgb_to_lin(rgba[..., :3] * 255)
    tri, bar = bake.rasterize(np.asarray(hUV, np.float64), n)
    filled = tri >= 0
    ti, b = tri[filled], bar[filled]
    T = np.asarray(hT, np.int64)
    P = np.einsum("tk,tkc->tc", b, hV[T[ti]])
    Nv = rigmath.vertex_normals(hV, T)
    Nn = _unit_rows(np.einsum("tk,tkc->tc", b, Nv[T[ti]]))
    # flow in 3D: out from the crown (m) or back toward the tie (f), along the card
    c, src, sgn = _hair_frame(body, sex)
    g = sgn * (P - src)
    g = _unit_rows(g - (g * Nn).sum(1, keepdims=True) * Nn)
    # 3D -> texel (row, col) direction per triangle: pix = [D1 D2] pinv([E1 E2]) t
    uv = np.asarray(hUV, np.float64)
    pc = np.stack([uv[..., 0] * n - 0.5, n - 0.5 - uv[..., 1] * n], -1)
    E = np.stack([hV[T[:, 1]] - hV[T[:, 0]], hV[T[:, 2]] - hV[T[:, 0]]], -1)          # (T, 3, 2)
    D = np.stack([pc[:, 1] - pc[:, 0], pc[:, 2] - pc[:, 0]], -1)                      # (T, 2, 2)
    G = np.einsum("tki,tkj->tij", E, E)
    det = G[:, 0, 0] * G[:, 1, 1] - G[:, 0, 1] ** 2
    ok = np.abs(det) > 1e-18
    Gi = np.stack([np.stack([G[:, 1, 1], -G[:, 0, 1]], -1), np.stack([-G[:, 1, 0], G[:, 0, 0]], -1)], -2) / \
        np.where(ok, det, 1.0)[:, None, None]
    M = np.einsum("tij,tjk,tlk->til", D, Gi, E)                                       # (T, 2, 3)
    pd = np.einsum("tij,tj->ti", M[ti], g)
    pd = np.where(ok[ti][:, None], pd, 0.0)
    pd = pd[:, ::-1]   # (col, row) -> (row, col)
    dirs = np.zeros((n, n, 2))
    dirs[filled] = _unit_rows(pd)
    rng = np.random.default_rng(seed)
    noise = rng.random((n, n))
    s = _lic(noise, dirs, filled)
    s2 = _lic(_lic(noise, dirs, filled, 4), dirs, filled)   # a little smoother, for the colour
    # strand value as a rank in [0, 1] over the card texels (uniform, so a threshold is a density)
    sv = np.zeros((n, n))
    order = np.argsort(s[filled], kind="stable")
    rank = np.empty(len(order))
    rank[order] = (np.arange(len(order)) + 0.5) / len(order)
    sv[filled] = rank
    # the hairline: opaque texels on the face side of the head next to clear space that is outside every card or
    # joined to it (holes between strands inside a card don't count): either the map's own alpha edge inside a card,
    # or the mesh's open boundary where it lies on the skin (the female cap is many layered cards, each with an open
    # edge over the others; only the bottom layer's edges are the hairline). The band's distance then grows across
    # the cards' texels from those seeds, in 3D (it never jumps across a UV seam).
    Pg = np.zeros((n, n, 3))
    Pg[filled] = P
    clear = (al < 0.5) | ~filled
    sh8 = ((1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (1, -1), (-1, 1), (-1, -1))
    roll = lambda m, dy, dx: np.roll(np.roll(m, dy, 0), dx, 1)
    any4 = lambda m: np.logical_or.reduce([roll(m, dy, dx) for dy, dx in sh8[:4]])
    outside = ~filled
    for _ in range(4 * n):
        grown = outside | (clear & any4(outside))
        if (grown == outside).all():
            break
        outside = grown
    e = np.sort(np.concatenate([T[:, [0, 1]], T[:, [1, 2]], T[:, [2, 0]]]), 1)
    ue, cnt = np.unique(e, axis=0, return_counts=True)
    be = ue[cnt == 1]
    tt = np.linspace(0, 1, 6)[:, None, None]
    bpts = (hV[be[:, 0]][None] * (1 - tt) + hV[be[:, 1]][None] * tt).reshape(-1, 3)
    cand = filled & ~clear & any4(outside) & (Pg[..., 2] > c[2] - 0.02)
    cr, cc_ = np.nonzero(cand)
    Pc = Pg[cr, cc_]
    alpha_edge = any4(outside & filled)[cr, cc_]
    near_b = np.zeros(len(Pc), bool)
    for i in range(0, len(Pc), 2048):
        near_b[i:i + 2048] = np.sqrt(((Pc[i:i + 2048, None] - bpts[None]) ** 2).sum(-1).min(1)) < 0.002
    # only where the skin just past it is bare: head vertices on the face side that no opaque hair covers (none
    # straight out from them within 3 mm sideways, measured as arcs about the head centre; the male fringe stands
    # 10-20 mm off the forehead, the female cap's cards lie in layers)
    hd = np.nonzero((body.segs == "head") & (body.verts[:, 2] > c[2] - 0.04))[0]
    Hu, Hr = _unit_rows(body.verts[hd] - c), np.linalg.norm(body.verts[hd] - c, axis=1)
    opp = Pg[filled & (al > 0.6)][::2]
    Ou, Or = _unit_rows(opp - c), np.linalg.norm(opp - c, axis=1)
    covered = np.zeros(len(hd), bool)
    for i in range(0, len(hd), 256):
        cosm = np.clip(Hu[i:i + 256] @ Ou.T, -1, 1)
        arc = Hr[i:i + 256, None] * np.arccos(cosm)
        covered[i:i + 256] = ((arc < 0.003) & (Or[None] > Hr[i:i + 256, None])).any(1)
    bu = Hu[~covered]
    db = np.full(len(Pc), np.inf)
    if len(bu):
        Cu, Cr = _unit_rows(Pc - c), np.linalg.norm(Pc - c, axis=1)
        for i in range(0, len(Pc), 2048):
            db[i:i + 2048] = Cr[i:i + 2048] * np.arccos(np.clip(Cu[i:i + 2048] @ bu.T, -1, 1).max(1))
    ok = (alpha_edge | near_b) & (db < 0.008)
    seed = np.zeros((n, n), bool)
    seed[cr[ok], cc_[ok]] = True
    seeds = Pc[ok]
    W = HAIRLINE_M[sex]
    near = np.where(seed[..., None], Pg, np.inf)
    dist = np.where(seed, 0.0, np.inf)
    for _ in range(int(np.ceil(1.5 * W / 0.0004))):
        for dy, dx in sh8:
            cn = roll(near, dy, dx)
            dd = np.linalg.norm(Pg - cn, axis=-1)
            dd = np.where(np.isfinite(dd) & filled & roll(filled, dy, dx), dd, np.inf)
            better = dd < dist
            dist = np.where(better, dd, dist)
            near = np.where(better[..., None], cn, near)
    rho = np.where(np.isfinite(dist), smooth01(dist / W), 1.0)
    keep = smooth01((sv + 1.15 * rho - 1.0) / 0.1 + 0.5)
    band = filled & (rho < 1)
    al_new = np.where(band, al * keep, al)
    # colour: the male cap's broad shading calmed, strands laid in along the flow; tips in the band lighter
    lum = np.einsum("hwc,c->hw", lin, [0.2126, 0.7152, 0.0722])
    op = filled & (al > 0.5)
    mean = max(float(lum[op].mean()), 1e-6) if op.any() else 1.0
    low = bake.push_pull(np.where(op, lum, 0.0)[..., None], op)[..., 0]
    low = bake.box_blur(bake.box_blur(low, 6), 6)
    low = np.maximum(low, 1e-6)
    detail = np.clip(lum / low, 0.2, 5.0)
    k = MOTTLE_KEEP[sex]
    gain = STRAND_GAIN[sex]
    sn = np.zeros((n, n))
    if op.any():
        sn[filled] = (s2[filled] - s2[op].mean()) / max(float(s2[op].std()), 1e-6)
    lum_new = mean * (low / mean) ** k * detail ** (0.4 if gain else 1.0) * np.clip(1 + gain * 0.5 * sn, 0.4, 1.8)
    lum_new *= 1 + TIP_LIGHT * (1 - rho) * band
    ratio = np.where(filled, lum_new / np.maximum(lum, 1e-6), 1.0)
    col = np.clip(lin * ratio[..., None], 0, 1)
    col = bake.push_pull(col, al_new > 0.02)
    out = np.concatenate([bake.lin_to_srgb(col), al_new[..., None]], -1)
    info = {"hairline_m": W, "seeds": int(len(seeds)), "band_texels": int(band.sum()),
            "thinned_texels": int(((al > 0.5) & (al_new < 0.5)).sum()), "strand_gain": gain, "mottle_keep": k}
    return Image.fromarray(np.round(np.clip(out, 0, 1) * 255).astype(np.uint8), "RGBA"), info


def smooth01(t):
    t = np.clip(t, 0, 1)
    return t * t * (3 - 2 * t)


def eye_tint(img, rgb, size):
    """Our own iris colour: texels that are clearly coloured (the iris; the sclera and its veins are pale) take
    IRIS_SRGB times their luminance relative to the iris mean, faded by saturation; pupil and sclera kept."""
    import bake
    a = np.asarray(img.convert("RGB"), np.float64) / 255
    mx, mn = a.max(-1), a.min(-1)
    sat = (mx - mn) / np.maximum(mx, 1e-6)
    lin = bake.srgb_to_lin(a * 255)
    lum = np.einsum("hwc,c->hw", lin, [0.2126, 0.7152, 0.0722])
    w = bake.smooth(sat, 0.25, 0.5) * (1 - bake.smooth(mx, 0.75, 0.9))
    ref = float((lum * w).sum() / max(w.sum(), 1e-6))
    col = bake.srgb_to_lin(rgb)[None, None] * np.clip(lum / max(ref, 1e-6), 0, 2.5)[..., None]
    out = lin * (1 - w[..., None]) + col * w[..., None]
    im = Image.fromarray(np.round(bake.lin_to_srgb(out) * 255).astype(np.uint8), "RGB")
    return im.resize((size, size), Image.LANCZOS)


SCLERA_MUL = (0.84, 0.80, 0.74)   # v4: a warmer, darker sclera (it read bright blue-grey and "stuck on")
IRIS_SCALE = 1.08                 # v4: iris and pupil 8 % larger in the eye (less white around it: less staring)
LID_AO = 0.70                     # v4: share of the eyeball's own AO (lids, socket) multiplied into its texture


def eye_look(body, img, eV, eT, eUV):
    """v4 (M2 UI critique #7): the eye texture made less staring: sclera warmer and darker (SCLERA_MUL, in linear
    light, faded out over the iris), a soft limbal ring, iris and pupil scaled up about each iris centre
    (IRIS_SCALE), and the eyeball's own ambient occlusion from the lids and socket (ao.py, the body and both eyes as
    occluders, normalised to the open iris) multiplied in: the upper lid's shadow on the eye, not a painted one."""
    import ao
    import bake
    a = np.asarray(img.convert("RGB"), np.float64) / 255
    n = a.shape[0]
    mx, mn = a.max(-1), a.min(-1)
    sat = (mx - mn) / np.maximum(mx, 1e-6)
    iris = bake.smooth(sat, 0.25, 0.5) * (1 - bake.smooth(mx, 0.75, 0.9))
    yy, xx = np.mgrid[0:n, 0:n].astype(np.float64)
    # iris centres: the two blobs (MakeHuman puts one eyeball above, one below the main diagonal)
    lin = bake.srgb_to_lin(a * 255)
    out = lin.copy()
    rad_all = np.zeros((n, n))
    for half in (xx > yy, xx <= yy):
        w = iris * half
        cx, cy = (w * xx).sum() / max(w.sum(), 1e-9), (w * yy).sum() / max(w.sum(), 1e-9)
        r_iris = float(np.percentile(np.hypot(xx - cx, yy - cy)[w > 0.5], 97))   # the iris ring's outer radius
        d = np.hypot(xx - cx, yy - cy)
        # scale up: inside 1.6 iris radii sample the source closer to the centre, blended back to 1 by 2.2 radii
        t = bake.smooth(d, 1.6 * r_iris, 2.2 * r_iris)
        sc = (1 / IRIS_SCALE) * (1 - t) + t
        sx, sy = cx + (xx - cx) * sc, cy + (yy - cy) * sc
        x0, y0 = np.clip(np.floor(sx).astype(int), 0, n - 2), np.clip(np.floor(sy).astype(int), 0, n - 2)
        fx, fy = (sx - x0)[..., None], (sy - y0)[..., None]
        samp = (lin[y0, x0] * (1 - fx) + lin[y0, x0 + 1] * fx) * (1 - fy) + (lin[y0 + 1, x0] * (1 - fx) + lin[y0 + 1, x0 + 1] * fx) * fy
        sel = half & (d < 2.3 * r_iris)
        out[sel] = samp[sel]
        rad_all = np.where(half, d / max(r_iris * IRIS_SCALE, 1e-6), rad_all)
    sclera = bake.smooth(rad_all, 1.0, 1.15)
    out *= (1 + sclera[..., None] * (np.asarray(SCLERA_MUL) - 1)[None, None])
    out *= (1 - 0.35 * np.exp(-((rad_all - 1.03) / 0.07) ** 2))[..., None]   # limbal ring
    # the eyeball's own AO
    occ = ao.Occluders([(body.verts, body.tris), (eV, eT)])
    N = rigmath.vertex_normals(eV, eT)
    av = ao.smooth_vertex(occ.ao(eV, N), eT)
    tri, bar = bake.rasterize(np.asarray(eUV, np.float64), n)
    f = tri >= 0
    tex_ao = np.ones((n, n))
    tex_ao[f] = np.einsum("tk,tk->t", bar[f], av[eT[tri[f]]])
    ref = np.percentile(tex_ao[f & (rad_all < 0.8)], 90) if (f & (rad_all < 0.8)).any() else 1.0
    tex_ao = np.clip(tex_ao / max(ref, 1e-6), 0, 1)
    tex_ao = bake.push_pull(tex_ao[..., None], f)[..., 0]
    out *= (1 - LID_AO * (1 - tex_ao))[..., None]
    info = {"iris_scale": IRIS_SCALE, "sclera_mul": SCLERA_MUL, "lid_ao": LID_AO,
            "ao_iris_ref": round(float(ref), 4), "ao_texel_mean": round(float(tex_ao[f].mean()), 4)}
    return Image.fromarray(np.round(np.clip(bake.lin_to_srgb(np.clip(out, 0, 1)), 0, 1) * 255).astype(np.uint8), "RGB"), info


def build(body, mh, outdir):
    os.makedirs(outdir, exist_ok=True)
    sex = body.sex
    eV, eT, eUV = fit_eyes(body, mh)
    hV, hT, hUV, hinfo = fit_hair(body, mh, sex)
    eye_img = eye_tint(Image.open(os.path.join(mh, EYE_MAP[sex])), IRIS_SRGB[sex], TEX_EYE)
    eye_img, einfo = eye_look(body, eye_img, eV, eT, eUV)
    eye_img.save(os.path.join(outdir, "eyes.png"))
    hair_img, tinfo = retint(Image.open(os.path.join(mh, HAIR[sex] + "_diffuse.png")), HAIR_SRGB[sex], TEX_HAIR,
                             card_uv=hUV)
    hair_img, linfo = hair_look(hair_img, hV, hT, hUV, body, sex)
    tinfo["look"] = linfo
    hair_img.save(os.path.join(outdir, "hair.png"))
    hinfo["texture"] = tinfo
    # card vertices whose texture is opaque around them (the scalp paint follows these only)
    ha = np.asarray(Image.open(os.path.join(outdir, "hair.png")).convert("RGBA"), np.float64)[..., 3] / 255
    H, W = ha.shape
    cu = hUV.reshape(-1, 2)
    av = ha[np.clip(((1 - cu[:, 1] % 1) * H).astype(int), 0, H - 1), np.clip(((cu[:, 0] % 1) * W).astype(int), 0, W - 1)]
    acc = np.zeros(len(hV))
    cnt = np.zeros(len(hV))
    np.add.at(acc, hT.reshape(-1), av)
    np.add.at(cnt, hT.reshape(-1), 1)
    opaque = acc / np.maximum(cnt, 1) > 0.6
    np.savez_compressed(os.path.join(outdir, "parts.npz"), eyes_V=eV, eyes_T=eT, eyes_UV=eUV, hair_V=hV, hair_T=hT,
                        hair_UV=hUV, hair_opaque=opaque)
    info = {"sex": sex, "hair": HAIR[sex], "hair_fit": hinfo, "eyes": {"verts": int(len(eV)), "tris": int(len(eT)),
            "map": EYE_MAP[sex], "look": einfo}, "mh_files": mh_files(sex)}
    json.dump(info, open(os.path.join(outdir, "parts.json"), "w"), indent=1)
    return info


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--mh", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    print(json.dumps(build(body_io.load(a.body), a.mh, a.out)))


if __name__ == "__main__":
    main()
