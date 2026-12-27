"""Builds an MPFB/MakeHuman body from the CC0 data files alone (NumPy; no Blender, no MPFB code).

Reads, from a pinned checkout of the MPFB repo's src/mpfb/data (CC0, LICENSE.ASSETS.md; the licence gate checks
every file it touches): 3dobjs/base.obj, targets/macrodetails/**, targets/breast/**, rigs/standard/rig.game_engine.json
and weights.game_engine.json. The macro-target weighting is a port of MPFB's
TargetService.calculate_target_stack_from_macro_info_dict (same macro.json, same cutoff), so the shape matches what
MPFB builds for the same macro values.

Writes a body file in the common format (body_io.py) with the rest mesh, the 53-bone GameEngine rig, weights and
every pose in poses.ALL_POSES skinned by rigmath.lbs.
"""
import argparse
import gzip
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import body_io  # noqa: E402
import poses  # noqa: E402
import rigmath  # noqa: E402

LOOKS = {
    # Our own person: macro values, not fitted to anyone. Race weights are an even mix.
    "f": {"gender": 0.0, "age": 0.5, "muscle": 0.62, "weight": 0.45, "proportions": 0.8, "height": 0.55,
          "cupsize": 0.5, "firmness": 0.6, "race": {"african": 1 / 3, "asian": 1 / 3, "caucasian": 1 / 3}},
    "m": {"gender": 1.0, "age": 0.5, "muscle": 0.66, "weight": 0.48, "proportions": 0.8, "height": 0.56,
          "cupsize": 0.5, "firmness": 0.5, "race": {"african": 1 / 3, "asian": 1 / 3, "caucasian": 1 / 3}},
}

LOGICAL_TO_BONE = {
    "pelvis": "pelvis", "spine1": "spine_01", "spine2": "spine_02", "spine3": "spine_03", "neck": "neck_01",
    "head": "head",
    "clav_l": "clavicle_l", "arm_l": "upperarm_l", "elbow_l": "lowerarm_l", "wrist_l": "hand_l",
    "clav_r": "clavicle_r", "arm_r": "upperarm_r", "elbow_r": "lowerarm_r", "wrist_r": "hand_r",
    "hip_l": "thigh_l", "knee_l": "calf_l", "ankle_l": "foot_l", "toe_l": "ball_l",
    "hip_r": "thigh_r", "knee_r": "calf_r", "ankle_r": "foot_r", "toe_r": "ball_r",
}


def segment_of_bone(b):
    s = b[-2:] if b.endswith(("_l", "_r")) else ""
    if b.startswith("thigh"):
        return "thigh" + s
    if b.startswith("calf"):
        return "shin" + s
    if b.startswith("upperarm"):
        return "upperarm" + s
    if b.startswith("lowerarm"):
        return "forearm" + s
    if b.startswith(("hand", "thumb", "index", "middle", "ring", "pinky")):
        return "hand" + s
    if b.startswith(("foot", "ball")):
        return "foot" + s
    if b in ("neck_01", "head"):
        return "head"
    return "torso"


def read_obj(path):
    verts, uvs, faces, fuv, groups = [], [], [], [], []
    g = None
    with open(path) as f:
        for line in f:
            if line.startswith("v "):
                verts.append([float(x) for x in line.split()[1:4]])
            elif line.startswith("vt "):
                uvs.append([float(x) for x in line.split()[1:3]])
            elif line.startswith("g "):
                g = line.split(maxsplit=1)[1].strip()
            elif line.startswith("f "):
                vi, ti = [], []
                for tok in line.split()[1:]:
                    p = tok.split("/")
                    vi.append(int(p[0]) - 1)
                    ti.append(int(p[1]) - 1 if len(p) > 1 and p[1] else -1)
                faces.append(vi)
                fuv.append(ti)
                groups.append(g)
    return np.array(verts), np.array(uvs), faces, fuv, groups


def read_target(path):
    idx, d = [], []
    with gzip.open(path, "rt") as f:
        for line in f:
            p = line.split()
            if len(p) >= 4:
                idx.append(int(p[0]))
                d.append([float(p[1]), float(p[2]), float(p[3])])
    return np.array(idx, dtype=np.int64), np.array(d).reshape(-1, 3)


def _interp(macro_cfg, name, value):
    comps = []
    for part in macro_cfg["macrotargets"][name]["parts"]:
        lo, hi = part["lowest"], part["highest"]
        if lo < value < hi:
            pct = (value - lo) / (hi - lo)
            if part["low"]:
                comps.append([part["low"], round(1 - pct, 4)])
            if part["high"]:
                comps.append([part["high"], round(pct, 4)])
    return comps


def macro_stack(macro_cfg, info, cutoff=0.01):
    """Port of MPFB TargetService.calculate_target_stack_from_macro_info_dict."""
    c = {k: _interp(macro_cfg, k, info[k]) for k in
         ["gender", "age", "muscle", "weight", "proportions", "height", "cupsize", "firmness"]}
    out = []
    for race, rw in info["race"].items():
        if rw > 0.0001:
            for a in c["age"]:
                for g in c["gender"]:
                    if g[0] != "universal":
                        w = rw * g[1] * a[1]
                        if w > cutoff:
                            out.append([f"macrodetails/{race}-{g[0]}-{a[0]}", w])
    for g in c["gender"]:
        for a in c["age"]:
            for m in c["muscle"]:
                for wt in c["weight"]:
                    w = g[1] * a[1] * m[1] * wt[1]
                    if w > cutoff:
                        out.append([f"macrodetails/universal-{g[0]}-{a[0]}-{m[0]}-{wt[0]}", w])
                    for h in c["height"]:
                        wh = w * h[1]
                        if wh > cutoff:
                            out.append([f"macrodetails/height/{g[0]}-{a[0]}-{m[0]}-{wt[0]}-{h[0]}", wh])
    for g in c["gender"]:
        if g[0] != "female":
            continue
        for a in c["age"]:
            for m in c["muscle"]:
                for wt in c["weight"]:
                    for cu in c["cupsize"]:
                        for fi in c["firmness"]:
                            w = a[1] * m[1] * wt[1] * cu[1] * fi[1]
                            n = f"breast/{g[0]}-{a[0]}-{m[0]}-{wt[0]}-{cu[0]}-{fi[0]}"
                            if w > cutoff and not ("averagecup-averagefirmness" in n or "-baby-" in n):
                                out.append([n, w])
    for g in c["gender"]:
        for a in c["age"]:
            for m in c["muscle"]:
                for wt in c["weight"]:
                    for p in c["proportions"]:
                        w = g[1] * a[1] * m[1] * wt[1] * p[1]
                        n = f"macrodetails/proportions/{g[0]}-{a[0]}-{m[0]}-{wt[0]}-{p[0]}"
                        if w > cutoff and "-baby-" not in n:
                            out.append([n, w])
    return out


def build(data, sex):
    verts, uvs, faces, fuv, groups = read_obj(os.path.join(data, "3dobjs", "base.obj"))
    cfg = json.load(open(os.path.join(data, "targets", "macrodetails", "macro.json")))
    stack = macro_stack(cfg, LOOKS[sex])
    used = []
    for name, w in stack:
        p = os.path.join(data, "targets", name + ".target.gz")
        idx, d = read_target(p)
        if len(idx):
            verts[idx] += w * d
        used.append(p)

    # Joint positions on the morphed mesh (all GameEngine heads/tails are CUBE: mean of a joint-* group).
    group_verts = {}
    for vi, g in zip(faces, groups):
        if g and g.startswith("joint-"):
            group_verts.setdefault(g, set()).update(vi)
    rig = json.load(open(os.path.join(data, "rigs", "standard", "rig.game_engine.json")))
    wts = json.load(open(os.path.join(data, "rigs", "standard", "weights.game_engine.json")))

    def endpoint(e):
        if e["strategy"] == "CUBE":
            return verts[sorted(group_verts[e["cube_name"]])].mean(axis=0)
        if e["strategy"] == "MEAN":
            return verts[e["vertex_indices"]].mean(axis=0)
        if e["strategy"] == "VERTEX":
            return verts[e["vertex_index"]]
        raise ValueError(e["strategy"])

    # Topological order (parents first)
    names = []
    pending = list(rig.keys())
    while pending:
        for b in list(pending):
            p = rig[b]["parent"]
            if not p or p in names:
                names.append(b)
                pending.remove(b)
    parents = np.array([names.index(rig[b]["parent"]) if rig[b]["parent"] else -1 for b in names])
    heads = np.array([endpoint(rig[b]["head"]) for b in names])
    tails = np.array([endpoint(rig[b]["tail"]) for b in names])

    # Body faces only (drops helper tights and joint cubes), triangulated.
    body_faces = [(f, t) for f, t, g in zip(faces, fuv, groups) if g == "body"]
    vids = sorted({v for f, _ in body_faces for v in f})
    remap = -np.ones(len(verts), dtype=np.int64)
    remap[vids] = np.arange(len(vids))
    tris, tuv = [], []
    for f, t in body_faces:
        for k in range(1, len(f) - 1):
            tris.append([remap[f[0]], remap[f[k]], remap[f[k + 1]]])
            tuv.append([t[0], t[k], t[k + 1]])
    tris = np.array(tris, dtype=np.int32)
    corner_uv = uvs[np.array(tuv)].astype(np.float32)

    # Weights (dense over bones, body vertices only), normalised.
    W = np.zeros((len(verts), len(names)))
    for b, lst in wts["weights"].items():
        j = names.index(b)
        for vi, w in lst:
            W[vi, j] += w
    W = W[vids]
    s = W.sum(axis=1, keepdims=True)
    unweighted = int((s[:, 0] == 0).sum())
    s[s == 0] = 1
    W /= s

    # MakeHuman units are decimetres, +Y up, facing +Z, left at +X: scale and put the feet on y = 0.
    V = verts[vids] * 0.1
    heads *= 0.1
    tails *= 0.1
    floor = V[:, 1].min()
    V[:, 1] -= floor
    heads[:, 1] -= floor
    tails[:, 1] -= floor
    eyes = {}
    for side, g in (("l", "joint-l-eye"), ("r", "joint-r-eye")):
        c = verts[sorted(group_verts[g])].mean(axis=0) * 0.1
        c[1] -= floor
        eyes[side] = c

    ev, et = [], []
    for side in ("l", "r"):
        sv, st = uv_sphere(eyes[side], 0.0118)
        et.append(st + sum(len(x) for x in ev))
        ev.append(sv)
    segs = np.array([segment_of_bone(names[j]) for j in np.argmax(W, axis=1)])
    widx, wval = rigmath.dense_to_sparse(W, k=8)
    logical = {k: names.index(v) for k, v in LOGICAL_TO_BONE.items()}
    body = body_io.Body(
        source="mpfb", sex=sex, verts=V.astype(np.float64), tris=tris, corner_uv=corner_uv,
        joint_names=names, parents=parents, joints=heads, tails=tails, widx=widx, wval=wval, segs=segs,
        logical=logical, extra={"eyes": eyes, "unweighted": unweighted, "stack": stack,
                                "files_read": [os.path.join(data, "3dobjs", "base.obj"),
                                               os.path.join(data, "targets", "macrodetails", "macro.json"),
                                               os.path.join(data, "rigs", "standard", "rig.game_engine.json"),
                                               os.path.join(data, "rigs", "standard", "weights.game_engine.json")]
                                + used},
    )
    body.eyes_verts = np.concatenate(ev)
    body.eyes_tris = np.concatenate(et).astype(np.int32)
    return body


def uv_sphere(c, r, nu=16, nv=10):
    """Plain eyeball for the look sheet (the MakeHuman base mesh has eye sockets; its eye proxies are a later
    G4 step)."""
    V = [c + [0, r, 0]]
    for i in range(1, nv):
        th = np.pi * i / nv
        for j in range(nu):
            ph = 2 * np.pi * j / nu
            V.append(c + r * np.array([np.sin(th) * np.sin(ph), np.cos(th), np.sin(th) * np.cos(ph)]))
    V.append(c - [0, r, 0])
    T = []
    for j in range(nu):
        T.append([0, 1 + (j + 1) % nu, 1 + j])
    for i in range(nv - 2):
        for j in range(nu):
            a, b = 1 + i * nu + j, 1 + i * nu + (j + 1) % nu
            T += [[a, b, b + nu], [a, b + nu, a + nu]]
    last = len(V) - 1
    base = 1 + (nv - 2) * nu
    for j in range(nu):
        T.append([last, base + j, base + (j + 1) % nu])
    return np.array(V), np.array(T)


def pose_body(body):
    """Skins every pose with rigmath (MPFB has no twist bones)."""
    rest = {k: body.joints[j] for k, j in body.logical.items()}
    err = 0.0
    for name in poses.ALL_POSES:
        Gl = poses.pose(name, rest)
        spec = {body.logical[k]: R for k, R in Gl.items()}
        G = rigmath.fk_globals(body.parents, spec)
        M, pos = rigmath.skin_matrices(body.parents, body.joints, G)
        posed, Bm = rigmath.lbs(body.verts, body.widx, body.wval, M)
        h = M[body.logical["head"]]
        eyes = body.eyes_verts @ h[:, :3].T + h[:, 3]
        body.poses[name] = {"lbs": posed, "Bm": Bm, "joints": {k: pos[j] for k, j in body.logical.items()},
                            "eyes": eyes, "M": M}
        pi, pv = rigmath.prune_weights(body.widx, body.wval, 4)
        p4, _ = rigmath.lbs(body.verts, pi, pv, M)
        err = max(err, float(np.linalg.norm(p4 - posed, axis=1).max()))
    body.extra["prune_err_mm"] = round(err * 1e3, 3)
    body.extra["max_influences"] = int((body.wval > 1e-6).sum(axis=1).max())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", required=True, help="MPFB src/mpfb/data directory (pinned checkout)")
    ap.add_argument("--sex", choices=["f", "m"], required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--files-out", help="append every data file read (for gate.py)")
    a = ap.parse_args()
    b = build(a.data, a.sex)
    if a.files_out:
        with open(a.files_out, "a") as f:
            f.write("".join(os.path.abspath(p) + "\n" for p in b.extra["files_read"]))
    pose_body(b)
    body_io.save(b, a.out)
    print(f"mpfb-{a.sex}: {len(b.verts)} verts, {len(b.tris)} tris, {len(b.joint_names)} bones, "
          f"{b.extra['unweighted']} unweighted, height {b.verts[:, 1].max():.3f} m")


if __name__ == "__main__":
    main()
