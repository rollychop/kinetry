"""M4 anatomy layer: the pinned Écorché muscles and bones (CC BY-SA 4.0), cut to our groups, fitted to each
Kinetry body and bound to its skin, written as .kmus files for the muscles pack. Numpy only (no Blender).

R14 method (reviews/3d-human-critique.md): never warp Écorché's anatomical pose onto our rest pose. Instead
1. pose OUR body into Écorché's pose: limb directions from Écorché's own joint centres (femoral and humeral heads by
   sphere fits, knees and elbows from the condyles, ankles from the talus, wrists from the carpus), forearms turned
   so the palms face forward (the thumb's side from the first metacarpal);
2. warp Écorché onto that posed body by a thin-plate spline on proportions only: the joint centres, then skin-driven
   pairs (every sampled skin point pulls its nearest outer Écorché point of the same body part to a fixed depth under
   the skin), three rounds with less smoothing each;
3. shrink-check: no superficial vertex closer than 2 mm under the posed skin; anything closer, or outside, is pushed
   in along the skin normal to 3 mm;
4. bind in that pose: each muscle vertex takes the skin weights at its nearest skin point (barycentric, top 4), and
   the skin's pose-dependent offsets there (correctives + contact step) as a transfer that fades with depth; its
   rest position is the inverse of that blend, so at runtime
       posed = LBS(rest, weights) + transfer * sum_i bary_i (skin_final_i - skin_lbs_i)
   (runtime_muscles below; the app's MuscleDeformer is the same). Bones are rigid on their bone (patella soft).
The left side is cut, decimated and mirrored, so both sides match; each side is fitted to its own side of the body.
Female and male are fitted separately (male-derived anatomy on the female body: approximate, labelled illustrative).
"""
import argparse
import csv
import hashlib
import json
import os
import struct
import sys
import zipfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ecorche  # noqa: E402
import kmesh  # noqa: E402
import kmus  # noqa: E402
import kskel  # noqa: E402
import qem  # noqa: E402
import rigmath  # noqa: E402
import runtime  # noqa: E402

GROUPS_CSV = os.path.join(HERE, "anatomy", "groups.csv")
SEG_NAMES = kmesh.SEGMENTS  # "", torso, thigh_l, ...

# Body part of each group: the skin segments its outer points may be pulled to (step 2), and the bone a bone group
# is rigid on (step 4). "" = no skin pairs (deep or small).
PART = {
    "thigh": ["rectus_femoris", "vastus_lateralis", "vastus_medialis", "vastus_intermedius", "semitendinosus",
              "semimembranosus", "biceps_femoris", "adductor_longus", "adductor_magnus", "gracilis", "sartorius",
              "tensor_fasciae_latae", "femur", "patella"],
    "shin": ["gastrocnemius", "soleus", "deep_calf", "fibularis", "tibialis_anterior", "toe_extensors", "shin_bones"],
    "upperarm": ["biceps", "brachialis", "coracobrachialis", "triceps", "humerus"],
    "forearm": ["brachioradialis", "forearm_flexors", "forearm_extensors", "pronator_teres", "supinator",
                "forearm_bones"],
    "shoulder": ["deltoid_front", "deltoid_side", "deltoid_back"],
    "hip": ["gluteus_maximus", "gluteus_medius"],
}
PART_SEGS = {"thigh": ["thigh"], "shin": ["shin"], "upperarm": ["upperarm"], "forearm": ["forearm"],
             "shoulder": ["upperarm", "torso"], "hip": ["torso", "thigh"], "torso": ["torso"]}
# Bone groups: the logical joint whose distal segment carries them (rigid), or "soft" (bound like a muscle).
BONE_ON = {"clavicle": "clav", "scapula": "clav", "humerus": "arm", "forearm_bones": "elbow", "pelvis_bone": "pelvis",
           "femur": "hip", "patella": "soft", "shin_bones": "knee", "ribcage": "spine3", "spine": "spine"}
# Budgets (triangles, both sides): LOD0 for the high tier, LOD1 for the low tier (R5/R17: the CPU skins them).
BUDGET = {0: {"m": 28000, "b": 7000, "f": 1600}, 1: {"m": 13000, "b": 3200, "f": 700}}
MIN_TRIS = {"m": 48, "b": 40, "f": 60}
# Soft tissue between muscle and skin the fit aims for (metres), by body.
DEPTH = {"f": 0.0055, "m": 0.0035}
SHRINK_MIN, SHRINK_TO = 0.002, 0.003
# Furthest an outer point is pulled out toward the skin (fat, not muscle, fills more than this)
MAX_OUT = 0.02
LAMBDAS = [3e-3, 1e-3, 2e-4]
# Vertex colour luminance above which Écorché tints tendon/aponeurosis (muscle red is about 0.1-0.2)
PALE = 0.12


def read_groups(path=GROUPS_CSV):
    rows = [r for r in csv.DictReader(line for line in open(path, encoding="utf-8") if not line.startswith("#"))]
    keys = []
    for r in rows:
        if r["group"] not in keys:
            keys.append(r["group"])
    kind = {}
    for r in rows:
        if kind.setdefault(r["group"], r["kind"]) != r["kind"]:
            raise ValueError(f"group {r['group']}: mixed kinds")
    return rows, keys, kind


def part_of(group, kind):
    for p, gs in PART.items():
        if group in gs:
            return p
    return "torso" if kind != "f" else ""


# Skin segments a structure's points may anchor to and are checked against (shrink, bind): its own part's, plus the
# segments it borders. The upper arm never sees the torso's skin: in Écorché's arms-down pose GNM's arm sits partly
# inside the torso, and a chest muscle bound to arm skin would ride on the arm.
NEAR_SEGS = {"thigh": ["thigh", "torso"], "shin": ["shin", ""], "upperarm": ["upperarm"], "forearm": ["forearm", ""],
             "shoulder": ["upperarm", "torso"], "hip": ["torso", "thigh"], "torso": ["torso", ""], "": ["torso", ""]}


def near_segs(part, side):
    out = set()
    for sname in NEAR_SEGS[part]:
        if sname in ("torso", ""):
            out.add(sname)
        elif side == "m":
            out.update({f"{sname}_l", f"{sname}_r"})
        else:
            out.add(f"{sname}_{side}")
    return frozenset(out)


class Surfaces:
    """Surface queries restricted to sets of skin segments (cached)."""

    def __init__(self, V, F, segs):
        self.V, self.F = V, F
        self.segs = np.array(SEG_NAMES, dtype=object)[segs].astype(str)
        self.cache = {}

    def get(self, allowed):
        if allowed not in self.cache:
            self.cache[allowed] = Surface(self.V, self.F, np.isin(self.segs, sorted(allowed)))
        return self.cache[allowed]

    def for_part(self, p):
        return self.get(near_segs(part_of(p["group"], p["kind"]), p["side"]))


def mirror_name(name):
    for a, b in (("Left ", "Right "), (" left ", " right ")):
        if a in name:
            return name.replace(a, b)
    return name


# ---------------------------------------------------------------- geometry helpers

def sphere_fit(P):
    A = np.concatenate([2 * P, np.ones((len(P), 1))], 1)
    b = (P * P).sum(1)
    x = np.linalg.lstsq(A, b, rcond=None)[0]
    c = x[:3]
    return c, float(np.sqrt(max(x[3] + c @ c, 0)))


def nearest(Q, P, chunk=2048):
    """Index of the nearest point of P for each point of Q (brute force, chunked) and the distance."""
    P = np.asarray(P, float)
    pn = (P * P).sum(1)
    idx = np.empty(len(Q), np.int64)
    dist = np.empty(len(Q))
    for s in range(0, len(Q), chunk):
        q = Q[s:s + chunk]
        d2 = (q * q).sum(1)[:, None] - 2 * q @ P.T + pn[None, :]
        i = np.argmin(d2, 1)
        idx[s:s + chunk] = i
        dist[s:s + chunk] = np.sqrt(np.maximum(d2[np.arange(len(q)), i], 0))
    return idx, dist


def knearest(Q, P, k, chunk=1024):
    P = np.asarray(P, float)
    pn = (P * P).sum(1)
    out = np.empty((len(Q), k), np.int64)
    for s in range(0, len(Q), chunk):
        q = Q[s:s + chunk]
        d2 = (q * q).sum(1)[:, None] - 2 * q @ P.T + pn[None, :]
        part = np.argpartition(d2, k, axis=1)[:, :k]
        out[s:s + chunk] = part
    return out


def closest_on_tris(p, A, B, C):
    """Closest points on triangles (A, B, C) to points p (all (N, 3)): point and barycentrics (Ericson 5.1.5)."""
    ab, ac, ap = B - A, C - A, p - A
    d1, d2 = (ab * ap).sum(1), (ac * ap).sum(1)
    bp = p - B
    d3, d4 = (ab * bp).sum(1), (ac * bp).sum(1)
    cp = p - C
    d5, d6 = (ab * cp).sum(1), (ac * cp).sum(1)
    va = d3 * d6 - d5 * d4
    vb = d5 * d2 - d1 * d6
    vc = d1 * d4 - d3 * d2
    den = np.where(np.abs(va + vb + vc) < 1e-30, 1e-30, va + vb + vc)
    v = vb / den
    w = vc / den
    u = 1 - v - w
    bary = np.stack([u, v, w], 1)
    # regions (vertex, edge)
    def setb(m, b):
        bary[m] = b[m] if np.ndim(b) == 2 else b

    m = (d1 <= 0) & (d2 <= 0)
    setb(m, np.array([1.0, 0, 0]))
    m2 = (d3 >= 0) & (d4 <= d3) & ~m
    setb(m2, np.array([0, 1.0, 0]))
    m = m | m2
    m2 = (d6 >= 0) & (d5 <= d6) & ~m
    setb(m2, np.array([0, 0, 1.0]))
    m = m | m2
    t = d1 / np.where(np.abs(d1 - d3) < 1e-30, 1e-30, d1 - d3)
    m2 = (vc <= 0) & (d1 >= 0) & (d3 <= 0) & ~m
    setb(m2, np.stack([1 - t, t, 0 * t], 1))
    m = m | m2
    t = d2 / np.where(np.abs(d2 - d6) < 1e-30, 1e-30, d2 - d6)
    m2 = (vb <= 0) & (d2 >= 0) & (d6 <= 0) & ~m
    setb(m2, np.stack([1 - t, 0 * t, t], 1))
    m = m | m2
    den2 = (d4 - d3) + (d5 - d6)
    t = (d4 - d3) / np.where(np.abs(den2) < 1e-30, 1e-30, den2)
    m2 = (va <= 0) & ((d4 - d3) >= 0) & ((d5 - d6) >= 0) & ~m
    setb(m2, np.stack([0 * t, 1 - t, t], 1))
    pt = bary[:, :1] * A + bary[:, 1:2] * B + bary[:, 2:3] * C
    return pt, bary


class Surface:
    """Nearest-point queries on a triangle mesh: candidates from the k nearest vertices' faces."""

    def __init__(self, V, F, mask=None):
        self.V = np.asarray(V, float)
        self.F = np.asarray(F, np.int64)
        self.vfaces = [[] for _ in range(len(V))]
        for f, t in enumerate(self.F.tolist()):
            for v in t:
                self.vfaces[v].append(f)
        self.fn = np.cross(self.V[self.F[:, 1]] - self.V[self.F[:, 0]], self.V[self.F[:, 2]] - self.V[self.F[:, 0]])
        self.fn /= np.maximum(np.linalg.norm(self.fn, axis=1, keepdims=True), 1e-30)
        self.vn = rigmath.vertex_normals(self.V, self.F)
        self.cand = np.arange(len(V)) if mask is None else np.nonzero(mask)[0]

    def query(self, Q, k=6):
        Q = np.asarray(Q, float)
        kn = self.cand[knearest(Q, self.V[self.cand], min(k, len(self.cand)))]
        best_d = np.full(len(Q), np.inf)
        best_f = np.zeros(len(Q), np.int64)
        best_b = np.zeros((len(Q), 3))
        best_p = np.zeros((len(Q), 3))
        maxf = max(len(f) for f in self.vfaces)
        table = -np.ones((len(self.V), maxf), np.int64)
        for v, fs in enumerate(self.vfaces):
            table[v, :len(fs)] = fs
        for j in range(kn.shape[1]):
            fs = table[kn[:, j]]
            for c in range(maxf):
                f = fs[:, c]
                ok = f >= 0
                if not ok.any():
                    continue
                ff = np.where(ok, f, 0)
                T = self.F[ff]
                pt, b = closest_on_tris(Q, self.V[T[:, 0]], self.V[T[:, 1]], self.V[T[:, 2]])
                d = np.linalg.norm(pt - Q, axis=1)
                better = ok & (d < best_d)
                best_d[better], best_f[better] = d[better], ff[better]
                best_b[better], best_p[better] = b[better], pt[better]
        # signed: + outside along the interpolated vertex normal
        T = self.F[best_f]
        n = (best_b[:, :, None] * self.vn[T]).sum(1)
        n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-30)
        sign = np.sign(((Q - best_p) * n).sum(1) + 1e-12)
        return best_f, best_b, best_p, best_d * sign, n


# ---------------------------------------------------------------- Écorché side

def load_ecorche(glb):
    copyright_line, structs = ecorche.read(glb)
    return copyright_line, {s["name"]: s for s in structs}


def landmarks(S):
    """Écorché joint centres (left side; the right is the mirror), named as our logical joints."""
    def st(n):
        return S[n]["verts"]

    L = {}
    fem = st("Left femur")
    top = fem[fem[:, 1] > fem[:, 1].max() - 0.06]
    head = top[top[:, 0] < np.median(top[:, 0])]  # medial half: the head, not the greater trochanter
    L["hip"] = sphere_fit(head)[0]
    hum = st("Left humerus")
    top = hum[hum[:, 1] > hum[:, 1].max() - 0.05]
    head = top[top[:, 0] < np.percentile(top[:, 0], 60)]
    L["arm"] = sphere_fit(head)[0]
    tib = st("Left tibia")
    kf = fem[fem[:, 1] < fem[:, 1].min() + 0.025].mean(0)
    kt = tib[tib[:, 1] > tib[:, 1].max() - 0.015].mean(0)
    L["knee"] = (kf + kt) / 2
    L["ankle"] = st("Left talus").mean(0)
    mt = [st(f"Left {o} metatarsal bone") for o in ("first", "second", "third", "fourth", "fifth")]
    heads = [m[m[:, 2] > np.percentile(m[:, 2], 85)].mean(0) for m in mt]
    L["toe"] = np.mean(heads, 0)
    L["elbow"] = hum[hum[:, 1] < hum[:, 1].min() + 0.025].mean(0)
    carp = np.concatenate([st("Left lunate"), st("Left scaphoid"), st("Left capitate")])
    L["wrist"] = carp.mean(0)
    # thumb side of the hand, for the forearm's turn: first metacarpal relative to the third
    L["_thumb"] = st("Left first metacarpal bone").mean(0) - st("Left third metacarpal bone").mean(0)
    L["head"] = st("Atlas").mean(0)
    return L


def mirror(p):
    return np.array([-p[0], p[1], p[2]])


def select(S, rows, kind_of):
    """Left/midline structures by group, with the vertex colour (tint, AO) as attributes."""
    out = []
    for r in rows:
        s = S[r["structure"]]
        out.append({"name": r["structure"], "group": r["group"], "kind": r["kind"], "side": s["side"],
                    "verts": s["verts"], "tris": s["tris"], "colour": s["colour"]})
    return out


def decimate_all(parts, lod, log=print):
    """Each structure to its share of the budget (by surface area within its kind), left/midline only."""
    area = []
    for p in parts:
        V, F = p["verts"], p["tris"]
        a = 0.5 * np.linalg.norm(np.cross(V[F[:, 1]] - V[F[:, 0]], V[F[:, 2]] - V[F[:, 0]]), axis=1).sum()
        area.append(a * (1 if p["side"] == "midline" else 2))
    area = np.array(area)
    out = [None] * len(parts)
    for kd in ("m", "b", "f"):
        idx = [i for i, p in enumerate(parts) if p["kind"] == kd]
        tot = area[idx].sum()
        for i in idx:
            p = parts[i]
            share = BUDGET[lod][kd] * area[i] / tot / (1 if p["side"] == "midline" else 2)
            target = int(max(MIN_TRIS[kd], round(share)))
            V, F, A = qem.split_nonmanifold(p["verts"], p["tris"], p["colour"])
            if len(F) > target:
                V, F, A = qem.decimate(V, F, target, attrs=A, strict_link=False)
            q = dict(p)
            q.update(verts=V, tris=F, colour=A)
            out[i] = q
    log(f"LOD{lod}: " + ", ".join(f"{kd} {sum(len(p['tris']) * (1 if p['side'] == 'midline' else 2) for p in out if p['kind'] == kd)}"
                                   for kd in "mbf"))
    return out


def mirrored(parts):
    """Left + mirrored right (x -> -x, winding flipped); midline parts once."""
    out = []
    for p in parts:
        out.append(dict(p, side=("m" if p["side"] == "midline" else "l")))
        if p["side"] != "midline":
            V = p["verts"] * np.array([-1.0, 1, 1])
            out.append(dict(p, side="r", name=mirror_name(p["name"]), verts=V, tris=p["tris"][:, ::-1].copy()))
    return out


# ---------------------------------------------------------------- body side

def body_pose_to_ecorche(km, L):
    """G (logical joint -> global rotation) taking our rest pose to Écorché's limb directions, palms forward."""
    rest = kskel.rest_joints(km)
    G = {}
    for s, sg in (("l", 1.0), ("r", -1.0)):
        E = {k: (v if s == "l" else mirror(v)) for k, v in L.items() if not k.startswith("_")}
        th = mirror(L["_thumb"]) if s == "r" else L["_thumb"]

        def seg(a, b, ja, jb):
            u = rest[f"{jb}_{s}"] - rest[f"{ja}_{s}"]
            v = E[b] - E[a]
            return rigmath.swing(u, v)

        G[f"hip_{s}"] = seg("hip", "knee", "hip", "knee")
        G[f"knee_{s}"] = seg("knee", "ankle", "knee", "ankle")
        G[f"ankle_{s}"] = seg("ankle", "toe", "ankle", "toe")
        G[f"arm_{s}"] = seg("arm", "elbow", "arm", "elbow")
        Ge = seg("elbow", "wrist", "elbow", "wrist")
        G[f"elbow_{s}"] = Ge
        # forearm turn: our thumb's side (rest) carried by Ge, turned about the forearm onto Écorché's
        fore = E["wrist"] - E["elbow"]
        fore /= np.linalg.norm(fore)
        ours = Ge @ thumb_dir(km, s)
        a = ours - (ours @ fore) * fore
        b = th - (th @ fore) * fore
        ang = np.arctan2(np.cross(a, b) @ fore, a @ b)
        G[f"wrist_{s}"] = rigmath.rodrigues(fore, ang) @ Ge
    return G


def thumb_dir(km, s):
    """Rest direction from the hand's middle toward the thumb, perpendicular to the forearm (ours)."""
    names = [b["name"] for b in km["bones"]]
    hb = names.index("left_hand" if s == "l" else "right_hand")
    w = km["weights"] / 255.0
    m = ((km["joints"] == hb) * w).sum(1) > 0.6
    P = km["verts"][m]
    rest = kskel.rest_joints(km)
    wr, el = rest[f"wrist_{s}"], rest[f"elbow_{s}"]
    ax = (wr - el) / np.linalg.norm(wr - el)
    c = P.mean(0)
    U, S, Vt = np.linalg.svd(P - c)
    main = Vt[0] * np.sign(Vt[0] @ ax)
    d = P - wr
    along = d @ main
    perp = d - np.outer(along, main)
    r = np.linalg.norm(perp, axis=1)
    near = along < np.percentile(along, 55)  # the thumb sits nearer the wrist than the fingertips
    i = np.nonzero(near)[0][np.argmax(r[near])]
    t = perp[i] - (perp[i] @ ax) * ax
    return t / np.linalg.norm(t)


def skin_pair_mask(km, sex, skin):
    """Skin points that may pull muscle out to them: not the female breasts (fat over a flat pectoral), found from
    the posed skin as the front of the chest between the armpits and the lower ribs."""
    keep = np.ones(len(skin), bool)
    if sex != "f":
        return keep
    J = kskel.rest_joints(km)
    segs = np.array(SEG_NAMES, dtype=object)[km["segs"]].astype(str)
    sh_y = (J["arm_l"][1] + J["arm_r"][1]) / 2
    x_out = abs(J["arm_l"][0]) * 0.95
    torso = segs == "torso"
    front = skin[:, 2] > np.percentile(skin[torso, 2], 60)
    band = (skin[:, 1] < sh_y - 0.06) & (skin[:, 1] > sh_y - 0.30) & (np.abs(skin[:, 0]) < x_out)
    keep[torso & front & band] = False
    return keep


def posed_body(km, G):
    M, J = kskel.pose(km, G)
    w = km["weights"].astype(np.float64) / 255
    lbs, Bm = rigmath.lbs(km["verts"], km["joints"].astype(int), w, M)
    final = runtime.pose(km, M)
    return M, J, lbs, final


# ---------------------------------------------------------------- thin-plate spline

def tps_fit(src, dst, lam):
    n = len(src)
    D = np.sqrt(((src[:, None, :] - src[None, :, :]) ** 2).sum(-1))
    K = D + lam * np.eye(n)
    P = np.concatenate([np.ones((n, 1)), src], 1)
    A = np.zeros((n + 4, n + 4))
    A[:n, :n] = K
    A[:n, n:] = P
    A[n:, :n] = P.T
    b = np.zeros((n + 4, 3))
    b[:n] = dst
    x = np.linalg.solve(A, b)
    return src.copy(), x[:n], x[n:]


def tps_apply(model, X, chunk=4096):
    c, w, a = model
    out = np.empty_like(X)
    for s in range(0, len(X), chunk):
        x = X[s:s + chunk]
        D = np.sqrt(np.maximum(((x[:, None, :] - c[None, :, :]) ** 2).sum(-1), 0))
        out[s:s + chunk] = D @ w + a[0] + x @ a[1:]
    return out


# ---------------------------------------------------------------- fit

def joint_pairs(L, J):
    src, dst = [], []
    for k in ("hip", "knee", "ankle", "toe", "arm", "elbow", "wrist"):
        for s in ("l", "r"):
            src.append(L[k] if s == "l" else mirror(L[k]))
            dst.append(J[f"{k}_{s}"])
    src.append(L["head"])
    dst.append(J["head"])
    return np.array(src), np.array(dst)


# Layer order (Écorché's own, in its own pose): how many other structures lie over a point, counted along its outward
# normal within LAYER_REACH. After the fit and the shrink, sheets that were millimetres apart can touch or cross
# (the rectus sheath over rectus abdominis, pectoralis major over minor, fascia over the thigh); the renderer pushes
# each point back along the view ray by its layer x a few mm (Shaders.MUSCLE_VS), so where two sheets meet the
# outer one wins, as in the source, and the screen position never moves.
LAYER_REACH = 0.025
LAYER_MAX = 3
LAYER_DILATE = 0.01
LAYER_CELL = 0.0125


def _ray_tris(o, d, A, E1, E2, reach):
    """Möller-Trumbore: hit distances in (0, reach] of the ray o + t d against triangles (A, A+E1, A+E2)."""
    h = np.cross(d[None, :], E2)
    det = (E1 * h).sum(1)
    ok = np.abs(det) > 1e-14
    inv = np.where(ok, 1.0 / np.where(ok, det, 1.0), 0.0)
    s = o[None, :] - A
    u = inv * (s * h).sum(1)
    q = np.cross(s, E1)
    v = inv * (q * d[None, :]).sum(1)
    t = inv * (q * E2).sum(1)
    return ok & (u >= 0) & (u <= 1) & (v >= 0) & (u + v <= 1) & (t > 0) & (t <= reach)


# The abdominal wall reads as muscle (UI critique M4 #2): the obliques' and transversus' aponeuroses form the rectus
# sheath, a pale sheet over the rectus abdominis. Kept in Écorché's order the sheet covers the rectus (and the lit
# rectus showed through it in blotches), so for the layer order the sheath does not cover the rectus, and where the
# sheath lies over the rectus it goes one layer back (3 mm behind it on screen).
SHEATH = {"external_oblique", "internal_oblique", "transversus_abdominis"}
SHEATH_OVER = "rectus_abdominis"


def layer_ranks(parts, reach=LAYER_REACH, cell=LAYER_CELL):
    """Per part, per vertex: the number (0..LAYER_MAX) of other parts the outward ray meets within reach, dilated
    within the part over LAYER_DILATE among points facing the same way (a point just outside its cover after
    decimation keeps its neighbours' order). The rectus sheath is the one exception (SHEATH)."""
    tri_part, A, B, C = [], [], [], []
    for i, p in enumerate(parts):
        T = p["tris"]
        A.append(p["verts"][T[:, 0]]); B.append(p["verts"][T[:, 1]]); C.append(p["verts"][T[:, 2]])
        tri_part.append(np.full(len(T), i))
    tri_part = np.concatenate(tri_part)
    A, B, C = np.concatenate(A), np.concatenate(B), np.concatenate(C)
    E1, E2 = B - A, C - A
    lo = np.floor(np.minimum(np.minimum(A, B), C) / cell).astype(np.int64)
    hi = np.floor(np.maximum(np.maximum(A, B), C) / cell).astype(np.int64)
    grid = {}
    for t in range(len(A)):
        for x in range(lo[t, 0], hi[t, 0] + 1):
            for y in range(lo[t, 1], hi[t, 1] + 1):
                for z in range(lo[t, 2], hi[t, 2] + 1):
                    grid.setdefault((x, y, z), []).append(t)
    steps = np.linspace(0.0, 1.0, int(np.ceil(reach / (0.5 * cell))) + 1)
    sheath_part = np.array([p.get("group") in SHEATH for p in parts])
    rectus_part = np.array([p.get("group") == SHEATH_OVER for p in parts])

    def hits(o, d, i):
        cells = {tuple(c) for c in np.floor((o[None, :] + steps[:, None] * reach * d[None, :]) / cell).astype(np.int64)}
        cand = set()
        for c in cells:
            cand.update(grid.get(c, ()))
        if not cand:
            return np.zeros(0, np.int64)
        cand = np.fromiter(cand, np.int64)
        cand = cand[tri_part[cand] != i]
        if len(cand) == 0:
            return cand
        return np.unique(tri_part[cand[_ray_tris(o, d, A[cand], E1[cand], E2[cand], reach)]])

    out = []
    for i, p in enumerate(parts):
        P = p["verts"]
        N = rigmath.vertex_normals(P, p["tris"])
        raw = np.zeros(len(P), np.int64)
        rect = rectus_part[i]
        sheath = sheath_part[i]
        for v in range(len(P)):
            over = hits(P[v] + N[v] * 0.0003, N[v], i)
            if rect:
                over = over[~sheath_part[over]]
            n = len(over)
            if sheath and rectus_part[hits(P[v] - N[v] * 0.0003, -N[v], i)].any():
                n = max(n, 1) + 1 if rectus_part[over].sum() == 0 else n
            raw[v] = min(n, LAYER_MAX)
        r = raw.copy()
        if raw.any():
            for s in range(0, len(P), 1024):
                d2 = ((P[s:s + 1024, None, :] - P[None, :, :]) ** 2).sum(-1)
                # the same face of the sheet only: a thin sheet's inner face (rays into the body) keeps its own count
                near = (d2 <= LAYER_DILATE * LAYER_DILATE) & (N[s:s + 1024] @ N.T > 0.7)
                r[s:s + 1024] = np.where(near, raw[None, :], 0).max(1)
        out.append(r.astype(np.uint8))
    return out


def fit(parts, km, sex, L, log=print, rounds=3, samples=4000):
    """Warps parts (posed Écorché, both sides) onto our body posed like Écorché. Returns the warped parts, the
    posed body and fit numbers."""
    G = body_pose_to_ecorche(km, L)
    M, J, lbs, skin = posed_body(km, G)
    src, dst = joint_pairs(L, J)
    model = tps_fit(src, dst, 1e-4)
    allV = np.concatenate([p["verts"] for p in parts])
    owner = np.concatenate([np.full(len(p["verts"]), i) for i, p in enumerate(parts)])
    cur = tps_apply(model, allV)
    segs = np.array(SEG_NAMES, dtype=object)[km["segs"]].astype(str)
    vn = rigmath.vertex_normals(skin, km["tris"])
    # skin samples: every vertex of a contact segment (head, hands, feet have none), spread by a fixed stride
    cand = np.nonzero(segs != "")[0]
    rng = np.random.default_rng(20261230)
    pick = np.sort(rng.choice(cand, size=min(samples, len(cand)), replace=False))
    # Écorché points that may pair with a skin segment: by body part and side (fill sheets never pair)
    allow = []
    for p in parts:
        pr = part_of(p["group"], p["kind"])
        side = p["side"]
        segs_ok = set()
        if p["kind"] != "f" and pr:
            for sname in PART_SEGS[pr]:
                segs_ok.add(sname if sname == "torso" else f"{sname}_{side}")
        allow.append(segs_ok)
    depth = DEPTH[sex]
    stats = {}
    by_seg = {}
    # aponeuroses (pale: the external oblique's sheath over the rectus, the lats' lumbar part) never pair: the muscle
    # beside or under them does, and they follow by the spline, so Écorché's layer order stays
    col = np.concatenate([p["colour"][:, :3] for p in parts])
    pale = (col @ np.array([0.2126, 0.7152, 0.0722])) > PALE
    for sn in sorted(set(segs[pick])):
        ok_parts = [i for i, a in enumerate(allow) if sn in a]
        vi = np.nonzero(np.isin(owner, ok_parts) & ~pale)[0]
        by_seg[sn] = (pick[segs[pick] == sn], vi)
    keep = skin_pair_mask(km, sex, skin)
    for it in range(rounds):
        s_src, s_dst = [list(src)], [list(dst)]
        for sn, (sk, vi) in by_seg.items():
            sk = sk[keep[sk]]
            if len(vi) == 0 or len(sk) == 0:
                continue
            idx, d = nearest(skin[sk], cur[vi])
            # move the nearest outer point along the skin normal until it sits `depth` under the skin (a normal-only
            # displacement: a target on the skin point itself would also slide it sideways and swap thin layers)
            e = vi[idx]
            n = vn[sk]
            gap = ((skin[sk] - cur[e]) * n).sum(1)
            move = np.clip(gap - depth, -0.03, MAX_OUT)
            good = (d < 0.06) & (gap > -0.03)
            for ee, mv, nn in zip(e[good], move[good], n[good]):
                s_src[0].append(allV[ee])
                s_dst[0].append(cur[ee] + mv * nn)
        S_src = np.array(s_src[0])
        S_dst = np.array(s_dst[0])
        # one target per Écorché point (keep the first)
        _, first = np.unique(np.round(S_src * 1e5), axis=0, return_index=True)
        first = np.sort(first)
        lam = LAMBDAS[min(it, len(LAMBDAS) - 1)]
        model = tps_fit(S_src[first], S_dst[first], lam)
        cur = tps_apply(model, allV)
        stats[f"round{it}_pairs"] = int(len(first))
        log(f"  fit {sex} round {it}: {len(first)} pairs, lambda {lam}")
    return model, {"M": M, "J": J, "lbs": lbs, "skin": skin, "G": G}, stats


def warp(parts, model):
    allV = np.concatenate([p["verts"] for p in parts])
    cur = tps_apply(model, allV)
    out = []
    o = 0
    for p in parts:
        n = len(p["verts"])
        out.append(dict(p, verts=cur[o:o + n]))
        o += n
    return out


# ---------------------------------------------------------------- shrink-check, bind

def mesh_adjacency(F, nv):
    nb = [set() for _ in range(nv)]
    for a, b, c in np.asarray(F).tolist():
        nb[a].update((b, c))
        nb[b].update((a, c))
        nb[c].update((a, b))
    return [np.fromiter(s, np.int64) for s in nb]


def query_parts(parts, surfs, X, sizes):
    f = np.zeros(len(X), np.int64)
    b = np.zeros((len(X), 3))
    pt = np.zeros_like(X)
    sd = np.zeros(len(X))
    n = np.zeros_like(X)
    o = 0
    groups = {}
    for i, (p, k) in enumerate(zip(parts, sizes)):
        groups.setdefault(near_segs(part_of(p["group"], p["kind"]), p["side"]), []).append(np.arange(o, o + k))
        o += k
    for allowed, idx in groups.items():
        idx = np.concatenate(idx)
        r = surfs.get(allowed).query(X[idx])
        f[idx], b[idx], pt[idx], sd[idx], n[idx] = r
    return f, b, pt, sd, n


def shrink(parts, surfs, rounds=4, log=print, sigma=0.012):
    """Pushes points within SHRINK_MIN of the skin, or outside it, in along the skin normal to SHRINK_TO. The push
    is a smooth field over space (Gaussian-weighted average of the pushes nearby, sigma 1.2 cm), applied to every
    point, so the layers under a pushed sheet move with it and keep their order. Returns the parts and the share of
    points that had to move."""
    out = [dict(p, verts=p["verts"].copy()) for p in parts]
    sizes = [len(p["verts"]) for p in parts]
    X = np.concatenate([p["verts"] for p in out])
    moved = 0
    for r in range(rounds):
        _, _, pt, sd, n = query_parts(out, surfs, X, sizes)
        viol = sd > -SHRINK_MIN
        if r == 0:
            moved = int(viol.sum())
        if not viol.any():
            break
        need = (sd[viol] + SHRINK_TO)[:, None] * n[viol]  # inward vectors (subtracted)
        C = X[viol]
        D = np.zeros_like(X)
        for s in range(0, len(X), 2048):
            x = X[s:s + 2048]
            d2 = ((x[:, None, :] - C[None, :, :]) ** 2).sum(-1)
            g = np.exp(-d2 / (sigma * sigma))
            D[s:s + 2048] = (g @ need) / np.maximum(g.sum(1), 1.0)[:, None]
        # a violator itself always moves at least as far as it needs to
        D[viol] = np.where((D[viol] * n[viol]).sum(1, keepdims=True) < (sd[viol] + SHRINK_TO)[:, None],
                           need, D[viol])
        X = X - D
        log(f"  shrink round {r}: {int(viol.sum())} points")
    o = 0
    for p, k in zip(out, sizes):
        p["verts"] = X[o:o + k]
        o += k
    return out, moved / max(len(X), 1)


def bind(parts, km, posed, keys):
    """One vertex buffer for a LOD: rest positions, normals, weights, skin anchors, transfer, group, flags, colour."""
    surfs = posed["surfs"]
    M = posed["M"]
    w_skin = km["weights"].astype(np.float64) / 255
    j_skin = km["joints"].astype(np.int64)
    resid = posed["skin"] - posed["lbs"]
    bone_index = {b["name"]: i for i, b in enumerate(km["bones"])}
    log_bone = dict(km["logical"])
    V, N, F, J4, W4, ANC, BAR, TR, GRP, FLG, COL, DEP, POS = [], [], [], [], [], [], [], [], [], [], [], [], []
    base = 0
    for p in parts:
        P = p["verts"]
        k = len(P)
        f, b, pt, sd, _ = surfs.for_part(p).query(P)
        T = km["tris"][f].astype(np.int64)
        gi = keys.index(p["group"])
        side = {"m": 0, "l": 1, "r": 2}[p["side"]]
        rigid = p["kind"] == "b" and BONE_ON.get(p["group"]) not in (None, "soft")
        if rigid:
            jn = BONE_ON[p["group"]]
            bn = rigid_bone(km, jn, P, side)
            jj = np.zeros((k, 4), np.int64)
            jj[:, 0] = bn
            ww = np.zeros((k, 4))
            ww[:, 0] = 1.0
            tr = np.zeros(k)
        else:
            # skin weights at the anchor: up to 12 influences -> top 4
            cand_j = j_skin[T].reshape(k, 12)
            cand_w = (w_skin[T] * b[:, :, None]).reshape(k, 12)
            nbone = len(km["bones"])
            dense = np.zeros((k, nbone))
            np.add.at(dense, (np.repeat(np.arange(k), 12), cand_j.reshape(-1)), cand_w.reshape(-1))
            order = np.argsort(-dense, axis=1, kind="stable")[:, :4]
            jj = order
            ww = np.take_along_axis(dense, order, 1)
            ww /= ww.sum(1, keepdims=True)
            depth = np.maximum(-sd, 0)
            tr = 1 - np.clip((depth - TRANSFER_FULL) / (TRANSFER_ZERO - TRANSFER_FULL), 0, 1)
        ji, wq = kmesh.quant_weights(jj, ww)
        wf = wq.astype(np.float64) / 255
        # quantise the anchor first, so the rest position inverts exactly what the runtime will add
        bq = quant_bary(b)
        bf = bary_float(bq)
        trq = np.round(tr * 255).astype(np.uint8)
        trf = trq / 255.0
        # the skin guard's plane (runtime_muscles): a bound point sits at least GUARD under its anchor triangle's plane
        # here, so the guard never moves it in this pose; its depth under that plane is what the guard keeps a share of
        sk = posed["skin"]
        a3, b3, c3 = sk[T[:, 0]], sk[T[:, 1]], sk[T[:, 2]]
        pn = np.cross(b3 - a3, c3 - a3) * outward_sign(km)
        pn /= np.maximum(np.linalg.norm(pn, axis=1, keepdims=True), 1e-20)
        po = bf[:, :1] * a3 + bf[:, 1:2] * b3 + bf[:, 2:3] * c3
        dpl = -((P - po) * pn).sum(1)
        lift = (trq > 0) & (dpl < GUARD)
        P = P.copy()
        P[lift] -= (GUARD - dpl[lift])[:, None] * pn[lift]
        dpl[lift] = GUARD
        dq = np.clip(np.floor(np.maximum(dpl, 0) / DEPTH_UNIT + 1e-9), 0, 255).astype(np.uint8)
        add = trf[:, None] * (bf[:, :, None] * resid[T]).sum(1)
        Bm = np.einsum("vk,vkab->vab", wf, M[ji.astype(np.int64)])
        R = Bm[:, :, :3]
        rest = np.linalg.solve(R, (P - add - Bm[:, :, 3])[:, :, None])[:, :, 0]
        nrm = rigmath.vertex_normals(P, p["tris"])
        nrest = np.linalg.solve(R, nrm[:, :, None])[:, :, 0]
        nrest /= np.maximum(np.linalg.norm(nrest, axis=1, keepdims=True), 1e-12)
        V.append(rest)
        N.append(nrest)
        POS.append(P)
        F.append(p["tris"] + base)
        J4.append(ji)
        W4.append(wq)
        ANC.append(T.astype(np.uint16))
        BAR.append(bq)
        TR.append(trq)
        DEP.append(dq)
        GRP.append(np.full(k, gi, np.uint8))
        layer = p.get("layer_rank", np.zeros(k, np.uint8)).astype(np.uint8)
        FLG.append((side | (4 if p["kind"] == "b" else 0) | (8 if p["kind"] == "f" else 0) | (layer << 4)).astype(np.uint8))
        COL.append(srgb8(p["colour"][:, :3]))
        base += k
    return {"verts": np.concatenate(V), "normals": np.concatenate(N), "tris": np.concatenate(F),
            "joints": np.concatenate(J4), "weights": np.concatenate(W4), "anchor": np.concatenate(ANC),
            "bary": np.concatenate(BAR), "transfer": np.concatenate(TR), "depth": np.concatenate(DEP), "group": np.concatenate(GRP),
            "flags": np.concatenate(FLG), "colour": np.concatenate(COL), "posed": np.concatenate(POS)}


TRANSFER_FULL, TRANSFER_ZERO = 0.015, 0.06


def quant_bary(b):
    """Barycentrics as two u8 (the third is 255 minus both), largest remainder so they sum to 255."""
    b = np.clip(b, 0, 1)
    b = b / b.sum(1, keepdims=True)
    q = np.floor(b * 255).astype(np.int64)
    rem = 255 - q.sum(1)
    frac = b * 255 - q
    order = np.argsort(-frac, axis=1)
    for k in range(3):
        add = rem > k
        q[np.arange(len(q))[add], order[add, k]] += 1
    return q[:, :2].astype(np.uint8)


def bary_float(bq):
    a = bq.astype(np.float64) / 255
    return np.stack([a[:, 0], a[:, 1], 1 - a[:, 0] - a[:, 1]], 1)


def srgb8(c):
    c = np.clip(c, 0, 1)
    s = np.where(c <= 0.0031308, 12.92 * c, 1.055 * np.power(c, 1 / 2.4) - 0.055)
    return np.round(s * 255).astype(np.uint8)


def rigid_bone(km, joint, P, side):
    """The deformation bone a rigid bone group rides on: the control bone of its logical joint (by side); the spine's
    vertebrae and ribs by height (pelvis/spine1/spine2/spine3/neck/head)."""
    log_bone = dict(km["logical"])
    sfx = {0: "", 1: "_l", 2: "_r"}[side]
    if joint == "spine":
        c = P.mean(0)
        J = kskel.rest_joints(km)
        return np.full(len(P), log_bone[spine_joint_at(J, c[1])], np.int64)
    if joint in ("pelvis", "spine3"):
        return np.full(len(P), log_bone[joint], np.int64)
    b = log_bone[joint + sfx]
    # the humerus and femur turn whole with the limb: the twist helper with the largest share (twist_3, 0.75),
    # not the swing-only control bone
    best = b
    for i, bn in enumerate(km["bones"]):
        if bn["control"] == b and bn["twist_fraction"] > km["bones"][best]["twist_fraction"]:
            best = i
    return np.full(len(P), best, np.int64)


def spine_joint_at(J, y):
    order = ["pelvis", "spine1", "spine2", "spine3", "neck", "head"]
    best = order[0]
    for n in order:
        if J[n][1] <= y:
            best = n
    return best


# ---------------------------------------------------------------- runtime (the app's MuscleDeformer)

GUARD = 0.0015
# A bound point also keeps KEEP of its bind-pose depth under the anchor plane, so a deep layer can't rise through
# the ones above it where a pose squeezes the limb (layers move by LBS each, not as one)
KEEP = 0.6
DEPTH_UNIT = 0.00025


def outward_sign(km):
    """+1 if the body's triangles wind counter-clockwise seen from outside (positive signed volume), else -1."""
    V = km["verts"]
    T = km["tris"].astype(np.int64)
    vol = np.einsum("ij,ij->i", V[T[:, 0]], np.cross(V[T[:, 1]], V[T[:, 2]])).sum() / 6
    return 1.0 if vol > 0 else -1.0

def runtime_muscles(mu, km, M, skin_lbs=None, skin_final=None):
    """Posed muscle vertices and normals for bone matrices M (see kmus.py)."""
    import kmesh as _k  # noqa: F401
    M = np.asarray(M, float)
    if skin_lbs is None:
        skin_lbs, _ = rigmath.lbs(km["verts"], km["joints"].astype(int), km["weights"].astype(np.float64) / 255, M)
    if skin_final is None:
        skin_final = runtime.pose(km, M)
    w = mu["weights"].astype(np.float64) / 255
    P, Bm = rigmath.lbs(mu["verts"], mu["joints"].astype(int), w, M)
    bf = bary_float(mu["bary"])
    res = skin_final - skin_lbs
    A = mu["anchor"].astype(np.int64)
    tr = mu["transfer"].astype(np.float64) / 255
    P = P + tr[:, None] * (bf[:, :, None] * res[A]).sum(1)
    # skin guard: a bound point never sits less than GUARD under its anchor triangle's plane (posed skin), scaled by
    # its transfer, so a pose the skin's correctives and contact step shape differently can't push it out
    a, b, c = skin_final[A[:, 0]], skin_final[A[:, 1]], skin_final[A[:, 2]]
    n = np.cross(b - a, c - a) * outward_sign(km)
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-20)
    o = bf[:, :1] * a + bf[:, 1:2] * b + bf[:, 2:3] * c
    keep = np.maximum(GUARD, KEEP * mu["depth"].astype(np.float64) * DEPTH_UNIT)
    d = ((P - o) * n).sum(1) + keep
    P = P - (np.maximum(d, 0) * tr)[:, None] * n
    N = np.einsum("vab,vb->va", Bm[:, :, :3], mu["normals"])
    N /= np.maximum(np.linalg.norm(N, axis=1, keepdims=True), 1e-12)
    return P, N


# ---------------------------------------------------------------- pack build

# Écorché's own suggested credit line (its LICENSE.md, verbatim) and BodyParts3D's required credit (verbatim)
ECORCHE_CREDIT = ("Écorché (github.com/Charleeh/ecorche), CC BY-SA 4.0. Based on BodyParts3D, © The Database Center for "
                  "Life Science, CC BY 4.0, and Z-Anatomy by Gauthier Kervyn, CC BY-SA 4.0.")
BP3D_CREDIT = "BodyParts3D, © The Database Center for Life Science licensed under CC Attribution 4.0 International."

ATTRIBUTION = """# Kinetry muscles pack ({tag}, {sex_name} body)

The muscle and bone meshes in this pack (`*.kmus`) are adaptations of Écorché under the Creative Commons
Attribution-ShareAlike 4.0 International licence (CC BY-SA 4.0, full text in `LICENSE-CC-BY-SA-4.0.txt`,
https://creativecommons.org/licenses/by-sa/4.0/). You may copy, adapt and share them under the same licence.
No other terms and no technical measures apply to them, whatever the terms of the app that downloads them.

## Credits

{ecorche_credit}

{bp3d_credit}

Écorché: github.com/Charleeh/ecorche, commit {commit}. Its own credits, licence notices and list of changes are kept
unchanged in `ecorche-ATTRIBUTION.md` in this pack. Z-Anatomy, the libre 3D atlas of anatomy, by Gauthier Kervyn,
CC BY-SA 4.0 (https://www.z-anatomy.com/). BodyParts3D licence page:
https://dbarchive.biosciencedbc.jp/en/bodyparts3d/lic.html

## Modifications (by Kitewise, for Kinetry)

Reduced, regrouped, fitted to the Kinetry {sex_name} body and rigged:
- {n_struct} of Écorché's structures kept (muscles of the trunk and limbs, the major bones; head, face, hand and
  foot structures, fascia sheets, teeth and cartilages of the head dropped) and grouped into {n_groups} named groups;
- the left side decimated (quadric edge collapse) to two levels of detail and mirrored to the right;
- warped onto the Kinetry body (thin-plate spline on joint centres and skin depth) after posing that body into
  Écorché's anatomical pose, then pushed at least 3 mm under its skin, and pushed further in where any of the 19
  corrective poses or the squat's bottom would bring a point within 1.5 mm of the skin;
- bound to the body's skeleton (skin weights and skin offsets at the nearest skin point; bones rigid), positions
  stored in the body's rest pose;
- each point tagged with how many structures lie over it in Écorché's own pose (0 to 3), so the viewer keeps
  Écorché's layer order where sheets touch after the fit; the abdominal muscles' sheath is drawn behind the rectus
  abdominis instead of over it.

## Where the files are

- The modified meshes: the `*.kmus` files in this pack (format: tools/human3d/kmus.py in the repository below).
- The unmodified Écorché files used, with Écorché's licence and attribution:
  https://github.com/rollychop/kinetry/releases/tag/anatomy-inputs
- The scripts that made the changes and the group table:
  https://github.com/rollychop/kinetry/tree/{source}/tools/human3d (anatomy.py, anatomy/groups.csv).

## No warranty

As the licence says (section 5), the material is offered as-is, with no warranties of any kind.
Illustrative only: not measured, not for diagnosis or treatment.
"""


def zip_files(path, files):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for arc, src in files:
            zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            z.writestr(zi, open(src, "rb").read() if isinstance(src, str) else src, compresslevel=9)


def sha256(path):
    return hashlib.sha256(open(path, "rb").read()).hexdigest()


def check_poses():
    import poses
    return poses.CORRECTIVE_KEYS + ["squat"]


# a point the segment-restricted check puts more than this outside its own skin is checked against the whole skin
DEEP_CHECK = 0.004


def winding(Q, V, T, chunk=64):
    """Generalized winding number of the closed-ish triangle mesh (V, T) at points Q (Jacobson et al. 2013): about +-1
    inside, 0 outside, robust to the skin's small holes and to where folds pass through each other."""
    A, B, C = V[T[:, 0]], V[T[:, 1]], V[T[:, 2]]
    w = np.zeros(len(Q))
    for s in range(0, len(Q), chunk):
        q = Q[s:s + chunk, None, :]
        a, b, c = A[None] - q, B[None] - q, C[None] - q
        la, lb, lc = (np.linalg.norm(x, axis=2) for x in (a, b, c))
        det = (a * np.cross(b, c)).sum(2)
        den = la * lb * lc + (a * b).sum(2) * lc + (b * c).sum(2) * la + (c * a).sum(2) * lb
        w[s:s + chunk] = 2 * np.arctan2(det, den).sum(1) / (4 * np.pi)
    return w


def posed_depths(mu, km, parts_lod, pn):
    """Signed distance of every muscle-pack point to the nearest posed skin (segment-restricted, + outside), the skin
    normal there, whether that skin is see-through (not the opaque head, hands or feet) and the pose's bone matrices,
    in named pose pn.

    The segment-restricted nearest skin keeps a torso muscle from reading the arm's inner skin as its own, but it also
    calls a point outside when it sits inside the body under another segment's skin (the humeral head inside the
    shoulder with the arm overhead, the pubis inside the groin at hip flexion: 3-9 cm "outside" its own limb's skin).
    So every point it calls outside is checked against the whole posed skin by its winding number: only a point
    outside the closed skin is outside (sd kept), the rest count as deep (sd set to -1 m)."""
    sizes = [len(p["verts"]) for p in parts_lod]
    M, _ = kskel.named_pose(km, pn)
    sk = runtime.pose(km, M)
    P, _ = runtime_muscles(mu, km, M, skin_final=sk)
    f, _, _, sd, n = query_parts(parts_lod, Surfaces(sk, km["tris"], km["segs"]), P, sizes)
    vis = km["segs"][km["tris"][f]].min(1) > 0
    cand = np.nonzero(sd > DEEP_CHECK)[0]
    if len(cand):
        w = np.abs(winding(P[cand], sk, km["tris"].astype(np.int64)))
        deep = cand[w > 0.5]
        sd = sd.copy()
        sd[deep] = -1.0
    return sd, n, vis, M


def pose_checks(mu, km, parts_lod):
    """Shrink-check in every corrective key and the squat bottom: share of muscle points and, separately, of bone
    points (not under the opaque head, hands or feet) outside the posed skin, by segment-restricted nearest skin."""
    mus = (mu["flags"] & 12) == 0
    bone = (mu["flags"] & 4) != 0
    out, outb = {}, {}
    for pn in check_poses():
        sd, _, vis, _ = posed_depths(mu, km, parts_lod, pn)
        m, b = mus & vis, bone & vis
        out[pn] = round(float((sd[m] > 0).mean() * 100), 3)
        outb[pn] = round(float((sd[b] > 0).mean() * 100), 3) if b.any() else 0.0
    return out, outb


# R16/M4 acceptance (reviews/3d-human-critique.md M4, research/3d-human-v2.md): in every pose the shrink-check measures
# (the 19 corrective keys and the squat bottom), both LODs, both bodies, under 0.5 % of the muscle points and under
# 0.5 % of the bone points sit outside the posed skin.
GATE_OUTSIDE = 0.5
# Pose-aware refine: points that a checked pose puts outside the skin, or closer than REFINE_MARGIN under it, are moved
# in (in the bind pose, by the inverse of the pose's own LBS rotation, smoothly with their neighbours so the layers
# keep their order) until every checked pose clears the gate; then the bind is redone.
REFINE_MARGIN = 0.0015
REFINE_ROUNDS = 8
REFINE_SIGMA = 0.008


def blend_rot(mu, M):
    w = mu["weights"].astype(np.float64) / 255
    return np.einsum("vk,vkab->vab", w, np.asarray(M, float)[mu["joints"].astype(np.int64)])[:, :, :3]


def refine(parts, km, posed, keys, surfs, log=print, rounds=REFINE_ROUNDS):
    """Moves points that any checked pose pushes out of the skin deeper in the bind pose (see REFINE_MARGIN). Returns
    the parts and the share of points moved in the last round (0 once every pose clears)."""
    out = [dict(p, verts=p["verts"].copy()) for p in parts]
    sizes = [len(p["verts"]) for p in out]
    share = 0.0
    for r in range(rounds):
        B = bind(out, km, posed, keys)
        mu = dict(B)
        X = B["posed"].copy()  # the bind-pose points as bound (guard lift included)
        Rb = blend_rot(mu, posed["M"])
        check = (mu["flags"] & 8) == 0
        need = np.zeros(len(X))
        vec = np.zeros_like(X)
        worst = {}
        for pn in check_poses():
            sd, n, vis, M = posed_depths(mu, km, out, pn)
            d = sd + REFINE_MARGIN
            bad = check & vis & (d > 0)
            worst[pn] = round(float((check & vis & (sd > 0)).sum()), 0)
            if not bad.any():
                continue
            Rp = blend_rot(mu, M)
            v = -d[:, None] * n
            vb = np.einsum("vab,vb->va", Rb, np.linalg.solve(Rp, v[:, :, None])[:, :, 0])
            upd = bad & (d > need)
            need[upd], vec[upd] = d[upd], vb[upd]
        viol = need > 0
        share = float(viol.mean())
        log(f"  refine round {r}: {int(viol.sum())} points too close in a pose; outside per pose {worst}")
        if not viol.any():
            break
        C, need_v = X[viol], vec[viol]
        D = np.zeros_like(X)
        s2 = REFINE_SIGMA * REFINE_SIGMA
        for s in range(0, len(X), 2048):
            x = X[s:s + 2048]
            g = np.exp(-((x[:, None, :] - C[None, :, :]) ** 2).sum(-1) / s2)
            D[s:s + 2048] = (g @ need_v) / np.maximum(g.sum(1), 1.0)[:, None]
        nv = np.linalg.norm(need_v, axis=1)
        short = (D[viol] * need_v).sum(1) < nv * nv
        Dv = D[viol]
        Dv[short] = need_v[short]
        D[viol] = Dv
        X = X + D
        o = 0
        for p, k in zip(out, sizes):
            p["verts"] = X[o:o + k]
            o += k
        # the bind pose keeps its own clearance
        out, _ = shrink(out, surfs, rounds=2, log=lambda *_: None)
    return out, share


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--glb", required=True, help="pinned model/ecorche.glb")
    ap.add_argument("--licence", required=True, help="pinned LICENSES/CC-BY-SA-4.0.txt")
    ap.add_argument("--ecorche-attribution", default="", help="pinned ATTRIBUTION.md (default: next to the licence's folder)")
    ap.add_argument("--lock", default=os.path.join(HERE, "anatomy", "inputs.lock.json"))
    ap.add_argument("--bodies", required=True, help="dir with body-f/ and body-m/ (the unzipped pinned body packs)")
    ap.add_argument("--body-manifest", default=os.path.join(HERE, "human3d-manifest.json"))
    ap.add_argument("--source", default="main", help="commit of the pipeline source, for ATTRIBUTION.md")
    ap.add_argument("--cache", default="", help="optional dir to keep the decimated LODs between local runs")
    ap.add_argument("--out", required=True)
    ap.add_argument("--sexes", default="f,m")
    a = ap.parse_args()
    lock = json.load(open(a.lock))
    if not a.ecorche_attribution:
        a.ecorche_attribution = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(a.licence))), "ATTRIBUTION.md")
    for rel, want in lock["ecorche"]["files"].items():
        src = a.glb if rel.endswith(".glb") else (a.licence if rel.endswith("CC-BY-SA-4.0.txt") else
                                                  (a.ecorche_attribution if rel == "ATTRIBUTION.md" else None))
        if src and sha256(src) != want:
            raise SystemExit(f"{rel}: SHA-256 differs from the pin")
    os.makedirs(a.out, exist_ok=True)
    tag = f"muscles3d-v{lock['musclesVersion']}"
    copyright_line, S = load_ecorche(a.glb)
    rows, keys, kinds = read_groups()
    for r in rows:
        if r["structure"] not in S:
            raise SystemExit(f"groups.csv: {r['structure']} is not in the model")
    L = landmarks(S)
    sel = select(S, rows, kinds)
    lods = {}
    for lod in (0, 1):
        cp = os.path.join(a.cache, f"dec{lod}.npz") if a.cache else ""
        if cp and os.path.exists(cp):
            lods[lod] = load_parts(cp, sel)
        else:
            lods[lod] = decimate_all(sel, lod)
            if cp:
                save_parts(cp, lods[lod])
        lods[lod] = mirrored(lods[lod])
        for p, r in zip(lods[lod], layer_ranks(lods[lod])):
            p["layer_rank"] = r
    bm = json.load(open(a.body_manifest))
    report = {"release": tag, "ecorche": {k: lock["ecorche"][k] for k in ("repo", "commit", "files")},
              "bodies_release": bm["release"], "groups": keys, "kinds": kinds, "bodies": {}}
    sex_name = {"f": "female", "m": "male"}
    problems = []
    # the app's muscles shader holds MAX_GROUPS highlight slots (Shaders.MUSCLE_SLOTS x 4); KMuscles refuses more
    if len(keys) > MAX_GROUPS:
        problems.append(f"{len(keys)} groups, the app's shader holds {MAX_GROUPS}")
    for sex in a.sexes.split(","):
        files = []
        body_r = {"lods": []}
        model = None
        for lod in (0, 1):
            kpath = os.path.join(a.bodies, f"body-{sex}", f"body-{sex}-lod{lod}.kmesh")
            km = kmesh.read(kpath)
            if model is None:
                model, posed, st = fit(lods[0], km, sex, L)
                body_r["fit"] = st
            G = posed["G"]
            M, J, lbs, skin = posed_body(km, G)
            surfs = Surfaces(skin, km["tris"], km["segs"])
            w = warp(lods[lod], model)
            w, moved = shrink(w, surfs)
            pz = {"M": M, "lbs": lbs, "skin": skin, "surfs": surfs}
            w, _ = refine(w, km, pz, keys, surfs)
            B = bind(w, km, pz, keys)
            name = f"muscles-{sex}-lod{lod}.kmus"
            out = os.path.join(a.out, name)
            n = kmus.write(out, B, keys, kinds, sha256(kpath), len(km["verts"]), len(km["bones"]))
            mu = kmus.read(out)
            Pa, _ = runtime_muscles(mu, km, M, skin_lbs=lbs, skin_final=skin)
            X = B["posed"]
            checks, checks_b = pose_checks(mu, km, w)
            lr = {"file": name, "bytes": n, "sha256": sha256(out), "vertices": int(len(mu["verts"])),
                  "triangles": int(len(mu["tris"])), "skin": os.path.basename(kpath), "skin_sha256": sha256(kpath),
                  "shrink_moved": round(moved, 4), "reproduce_mm": round(float(np.abs(Pa - X).max() * 1000), 4),
                  "outside_pct": checks, "outside_bones_pct": checks_b}
            body_r["lods"].append(lr)
            print(f"{sex} LOD{lod}: {lr['vertices']} verts, {lr['triangles']} tris, {n} B, outside {checks}, bones {checks_b}")
            for pn in check_poses():
                if checks[pn] >= GATE_OUTSIDE:
                    problems.append(f"{sex} LOD{lod} {pn}: {checks[pn]} % of the muscle points outside the skin")
                if checks_b[pn] >= GATE_OUTSIDE:
                    problems.append(f"{sex} LOD{lod} {pn}: {checks_b[pn]} % of the bone points outside the skin")
            if lr["reproduce_mm"] > 0.1:
                problems.append(f"{sex} LOD{lod}: the bind pose is reproduced to {lr['reproduce_mm']} mm")
            files.append((name, out))
        att = ATTRIBUTION.format(tag=tag, sex_name=sex_name[sex], commit=lock["ecorche"]["commit"],
                                 n_struct=len(rows), n_groups=len(keys), source=a.source,
                                 ecorche_credit=ECORCHE_CREDIT, bp3d_credit=BP3D_CREDIT)
        files += [("ATTRIBUTION.md", att.encode()), ("LICENSE-CC-BY-SA-4.0.txt", a.licence),
                  ("ecorche-ATTRIBUTION.md", a.ecorche_attribution)]
        zp = os.path.join(a.out, f"muscles-{sex}.zip")
        zip_files(zp, files)
        body_r["zip"] = {"file": os.path.basename(zp), "bytes": os.path.getsize(zp), "sha256": sha256(zp),
                         "urls": [f"https://github.com/rollychop/kinetry/releases/download/{tag}/{os.path.basename(zp)}"]}
        if body_r["zip"]["bytes"] > ZIP_BUDGET:
            problems.append(f"{zp}: {body_r['zip']['bytes']} B over {ZIP_BUDGET}")
        report["bodies"][sex] = body_r
    report["problems"] = problems
    report["gate_ok"] = not problems
    with open(os.path.join(a.out, "muscles3d-manifest.json"), "w") as f:
        json.dump(report, f, indent=1, sort_keys=True)
        f.write("\n")
    print(json.dumps({"problems": problems}, indent=1))
    if problems:
        raise SystemExit(1)


ZIP_BUDGET = 1_600_000
MAX_GROUPS = 80


def save_parts(path, parts):
    arr = {}
    for i, p in enumerate(parts):
        arr[f"v{i}"], arr[f"t{i}"], arr[f"c{i}"] = p["verts"], p["tris"], p["colour"]
    np.savez_compressed(path, **arr)


def load_parts(path, sel):
    z = np.load(path)
    return [dict(p, verts=z[f"v{i}"], tris=z[f"t{i}"], colour=z[f"c{i}"]) for i, p in enumerate(sel)]


if __name__ == "__main__":
    main()
