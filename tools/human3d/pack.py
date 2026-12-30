"""Packs one body into the app's data: .kmesh LODs (geometry, rig, 4 weights, correctives), the eye and hair-card
parts (v2), parity fixtures and a deterministic zip with the textures, attribution and licence texts.

python3 -I pack.py --body work/gnm-f.npz --lod0 lod0.obj --lod1 lod1.obj --out dist/pack [--licence-dir dir]
python3 -I pack.py --body work/gnm-f.npz --write-rest-obj rest.obj      (input for blender_lod.py)

- Fingers collapse into the hand bone (the grip morph is an M1 item); unused bones are dropped.
- Correctives (R1, correctives.py): DQS-sourced shapes at the twelve keys in each joint's mid frame, split per side;
  hinges driven by the bend angle (tent ramps), swings by the segment direction (RBF); then the runtime contact
  step. kmesh v2 carries the shapes, their drivers, the contact segments and the contact constants; runtime.py is
  the reference the app's M1 code must match (checked here on LOD0 against the full-resolution result).
- LODs come from Blender's Decimate; weights, segments and correctives move to the new vertices by barycentric
  interpolation on the closest rest-mesh triangle.
- Parity fixtures (R11a): 8 poses, per-bone 3x4 matrices and the posed LOD0 vertices skinned with the unpruned,
  unquantised transferred weights and no correctives ("KFIX" binary, documented in write_fixtures).
"""
import argparse
import hashlib
import json
import os
import struct
import sys
import zipfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import body_io  # noqa: E402
import kmesh  # noqa: E402
import correctives  # noqa: E402
import poses  # noqa: E402
import rig  # noqa: E402
import rigmath  # noqa: E402
import runtime  # noqa: E402

FIXTURE_POSES = ["knee145", "hipflex125", "hipabd45", "elbow145", "shabd170", "shflex170", "pron90", "squat"]
SPARSE_M = 0.0005


def sha256(p):
    return hashlib.sha256(open(p, "rb").read()).hexdigest()


def read_obj_uv(path):
    V, VT, F = [], [], []
    for line in open(path):
        if line.startswith("v "):
            V.append([float(x) for x in line.split()[1:4]])
        elif line.startswith("vt "):
            VT.append([float(x) for x in line.split()[1:3]])
        elif line.startswith("f "):
            F.append([[int(x) - 1 if x else -1 for x in (t.split("/") + [""])[:2]] for t in line.split()[1:]])
    F = np.array(F)
    return np.array(V), np.array(VT), F[:, :, 0], F[:, :, 1]


def write_obj_uv(path, V, tris, corner_uv):
    with open(path, "w") as f:
        f.write("".join(f"v {x:.6f} {y:.6f} {z:.6f}\n" for x, y, z in V))
        uv = corner_uv.reshape(-1, 2)
        f.write("".join(f"vt {u:.6f} {v:.6f}\n" for u, v in uv))
        for t, tri in enumerate(tris):
            f.write("f " + " ".join(f"{tri[k] + 1}/{3 * t + k + 1}" for k in range(3)) + "\n")


def closest_on_tris(P, A, B, C):
    """Closest point barycentrics of points P (n,3) on triangles (n,m,3 each). Returns (dist2 (n,m), bary (n,m,3))."""
    ab, ac, ap = B - A, C - A, P[:, None, :] - A
    d00 = (ab * ab).sum(-1)
    d01 = (ab * ac).sum(-1)
    d11 = (ac * ac).sum(-1)
    d20 = (ap * ab).sum(-1)
    d21 = (ap * ac).sum(-1)
    den = np.maximum(d00 * d11 - d01 * d01, 1e-18)
    v = (d11 * d20 - d01 * d21) / den
    w = (d00 * d21 - d01 * d20) / den
    v, w = np.clip(v, 0, 1), np.clip(w, 0, 1)
    s = v + w
    over = s > 1
    s = np.where(over, s, 1.0)
    v, w = v / s, w / s
    u = 1 - v - w
    Q = u[..., None] * A + v[..., None] * B + w[..., None] * C
    return ((P[:, None, :] - Q) ** 2).sum(-1), np.stack([u, v, w], -1)


def transfer(src_V, src_T, dst_V, k=6, chunk=256):
    """For each dst vertex: the closest src triangle (among those around its k nearest src vertices) + barycentrics."""
    inc = [[] for _ in range(len(src_V))]
    for t, tri in enumerate(src_T):
        for v in tri:
            inc[v].append(t)
    maxdeg = max(len(x) for x in inc)
    incA = np.full((len(src_V), maxdeg), -1)
    for v, l in enumerate(inc):
        incA[v, :len(l)] = l
    tri_out = np.zeros(len(dst_V), int)
    bary_out = np.zeros((len(dst_V), 3))
    for i in range(0, len(dst_V), chunk):
        P = dst_V[i:i + chunk]
        d2 = ((P[:, None, :] - src_V[None, :, :]) ** 2).sum(-1)
        nn = np.argpartition(d2, k, axis=1)[:, :k]
        cand = incA[nn].reshape(len(P), -1)
        valid = cand >= 0
        cand = np.where(valid, cand, 0)
        T = src_T[cand]
        dist, bary = closest_on_tris(P, src_V[T[..., 0]], src_V[T[..., 1]], src_V[T[..., 2]])
        dist = np.where(valid, dist, np.inf)
        j = np.argmin(dist, axis=1)
        tri_out[i:i + chunk] = cand[np.arange(len(P)), j]
        bary_out[i:i + chunk] = bary[np.arange(len(P)), j]
    return tri_out, bary_out


def interp(field, src_T, tri, bary):
    f = field[src_T[tri]]  # (n,3,...)
    return np.einsum("nk,nk...->n...", bary, f)


def surface_dist(P, V, T):
    """Distance (m) of points P to the mesh (V, T): closest point on the triangles around P's nearest vertices."""
    tri, bary = transfer(V, T, P, k=24)  # LOD triangles are large and UV seams duplicate vertices
    Q = np.einsum("nk,nkc->nc", bary, V[T[tri]])
    d = np.linalg.norm(P - Q, axis=1)
    # the local search can miss the closest triangle of a coarse LOD: every point over 1 mm is checked exactly
    A, B, C = V[T[:, 0]][None], V[T[:, 1]][None], V[T[:, 2]][None]
    for i in np.nonzero(d > 0.001)[0]:
        d2, _ = closest_on_tris(P[i:i + 1], A, B, C)
        d[i] = min(d[i], float(np.sqrt(d2.min())))
    return d


def hausdorff(Va, Ta, Vb, Tb):
    """Symmetric surface distance between two meshes, both ways from vertices: {max, p99} in mm."""
    d = np.concatenate([surface_dist(Va, Vb, Tb), surface_dist(Vb, Va, Ta)])
    return {"max": round(float(d.max() * 1e3), 2), "p99": round(float(np.percentile(d, 99) * 1e3), 2)}


def outer_radius(V, T, mask, J, a, b, c, straight):
    """R13 outer radius on a mesh: the median of 9 rays in a 10 deg cone around the outer bisector (as the app's
    DeformationTest.outerRadius; one ray can land in a facet's dent on a decimated mesh)."""
    o = J[b]
    dp, dc = J[b] - J[a], J[c] - J[b]
    dp, dc = dp / np.linalg.norm(dp), dc / np.linalg.norm(dc)
    out = dp - dc
    if np.linalg.norm(out) < 1e-3:
        out = np.asarray(straight, float)
    ref = np.array([0, 1.0, 0]) if abs(out[1]) < 0.9 else np.array([1.0, 0, 0])
    ax1 = np.cross(out, ref)
    ax2 = np.cross(out, ax1)
    hits = []
    for u in (-1, 0, 1):
        for v in (-1, 0, 1):
            d = rigmath.rodrigues(ax2, np.radians(10 * v)) @ (rigmath.rodrigues(ax1, np.radians(10 * u)) @ out)
            hits.append(rigmath.ray_hit(V, T, o, d, mask))
    return float(np.median(hits))


def r13(km, body, keep):
    """Knee and elbow 145 outer radius ratios on a packed LOD (runtime.py), per side."""
    segs = np.array(kmesh.SEGMENTS, dtype=object)[km["segs"]].astype(str)
    out = {}
    for side in ("l", "r"):
        for hinge, (a, b, c), straight, segn in (("knee", ("hip", "knee", "ankle"), (0, 0, 1.0), ("thigh", "shin")),
                                                 ("elbow", ("arm", "elbow", "wrist"), (0, 0, -1.0),
                                                  ("upperarm", "forearm"))):
            mask = np.isin(segs, [f"{x}_{side}" for x in segn])
            r = []
            for pn in (f"{hinge}0", f"{hinge}145"):
                V = runtime.pose(km, body.poses[pn]["M"][keep])
                J = body.poses[pn]["joints"]
                r.append(outer_radius(V, km["tris"], mask, J, f"{a}_{side}", f"{b}_{side}", f"{c}_{side}", straight))
            out[f"{hinge}145_{side}"] = round(r[1] / r[0], 4) if r[0] > 0 else 0.0
    return out


def uv_seam_vertices(body):
    """Vertices on a UV seam: an edge whose two triangles give its ends different UVs."""
    T, UV = body.tris, body.corner_uv
    a, b = T.reshape(-1), T[:, [1, 2, 0]].reshape(-1)
    ua, ub = UV.reshape(-1, 2), UV[:, [1, 2, 0]].reshape(-1, 2)
    sw = a > b
    lo, hi = np.where(sw, b, a), np.where(sw, a, b)
    u0, u1 = np.where(sw[:, None], ub, ua), np.where(sw[:, None], ua, ub)
    key = lo.astype(np.int64) * (len(body.verts) + 1) + hi
    o = np.argsort(key, kind="stable")
    key, lo, hi, uv = key[o], lo[o], hi[o], np.c_[u0, u1][o]
    pair = (key[1:] == key[:-1]) & (np.abs(uv[1:] - uv[:-1]).max(1) > 1e-7)
    i = np.nonzero(pair)[0]
    return np.unique(np.r_[lo[i], hi[i]])


def protect_spheres(body):
    """blender_lod.py --protect: full resolution kept around the elbows (M1 finding 3); v3: on the female, every UV
    seam vertex in and within 3 rings of the sports top. A decimated seam edge maps a straight UV chord on each side,
    and the two chords don't land on the same body points, so the strap edges stepped where they cross the
    head/torso seam on the shoulders (and the band's lines at the spine seam) on the LODs; kept seams match."""
    import bake
    out = [[*map(float, body.joints[body.logical[f"elbow_{s}"]]), 0.035, 0.05] for s in ("l", "r")]
    J = {k: body.joints[i] for k, i in body.logical.items()}
    # v5 (M2 UI recheck 1, item 4): the back of the knee and lower thigh (straight segments in the outline at the
    # double-tap knee view) and the deltoid caps (faceted from behind at the squat bottom) keep more of the full mesh
    # on LOD0 (6th value 0: LOD1's 8000 triangles keep their v4 spread)
    for s in ("l", "r"):
        sx = 1.0 if J[f"arm_{s}"][0] > 0 else -1.0
        out.append([*map(float, J[f"knee_{s}"] + np.array([0.0, 0.03, -0.035])), 0.06, 0.10, 0])
        out.append([*map(float, J[f"arm_{s}"] + np.array([0.02 * sx, 0.02, 0.0])), 0.06, 0.09, 0])
    seg = np.asarray(body.segs).astype(str)
    e = rigmath.edges_of(body.tris)
    # v4 (M2 UI critique #3): every garment edge, both bodies. The male crew neck runs just under the head/torso UV
    # seam, and the decimated seam drew it as a ragged V with a notch at the sternum (the albedo itself was smooth:
    # the shipped KTX decodes to the bake PNG at 43.6 dB); hems and sleeves cross seams too.
    g = bake.garments(body, body.verts, seg, J)
    lab = np.where(g["top"], 1, np.where(g["bottom"], 2, 0))
    d = lab[e[:, 0]] != lab[e[:, 1]]
    near = np.zeros(len(body.verts), bool)
    near[e[d, 0]] = True
    near[e[d, 1]] = True
    if body.sex == "f":
        near |= bake.sports_top(body, body.verts, seg, J)[0]
    for _ in range(3):
        gg = near.copy()
        gg[e[near[e[:, 0]], 1]] = True
        gg[e[near[e[:, 1]], 0]] = True
        near = gg
    sv = uv_seam_vertices(body)
    out += [[*map(float, body.verts[v]), 0.002, 0.006] for v in sv[near[sv]]]
    if body.sex == "f":
        # those spheres move the collapse order: the crotch's label seam (thigh/torso inside the squat crease) then
        # kept a vertex that the runtime puts 14.7 mm off the full mesh in the squat; keep the crotch at full
        # resolution (the LOD error there was the largest on v2 too, 9 mm)
        V, sg = body.verts, np.asarray(body.segs).astype(str)
        mid = np.nonzero((sg == "torso") & (np.abs(V[:, 0]) < 0.01))[0]
        c = V[mid[np.argmin(V[mid, 1])]]
        # x = 0: the decimation is mirrored; LOD0 only (6th value: the last LOD it applies to): on LOD1's 8000
        # triangles it cost the squat surface distance elsewhere (28 mm, gate 25), and LOD1 passed without it
        out.append([0.0, float(c[1]) + 0.008, float(c[2]) + 0.055, 0.05, 0.075, 0])
    return out


def collapse_fingers(body):
    """Bone index map: fingers -> their hand; returns kept deformation joints (with ancestors) and the remap."""
    dnames = list(body.extra.get("deformation_joint_names") or body.joint_names)
    D = len(dnames)
    ctrl = body.extra.get("deformation_control_index") or list(range(D))
    cnames = body.joint_names

    def hand_of(n):
        side = "l" if ("left" in n or n.endswith("_l")) else "r"
        return body.logical[f"wrist_{side}"]

    finger = [any(f in n for f in ("thumb", "index", "middle", "ring", "pinky")) for n in dnames]
    target = [hand_of(dnames[d]) if finger[d] else d for d in range(D)]
    used = set(target[i] for i in np.unique(body.widx[body.wval > 0]))
    # keep control ancestors of every used joint (helpers keep their control joint)
    parents = body.parents
    keep = set()
    for d in used:
        keep.add(d)
        c = ctrl[d]
        while c >= 0:
            keep.add(c)
            c = parents[c]
    keep = sorted(keep)
    newidx = {d: i for i, d in enumerate(keep)}
    remap = np.array([newidx.get(target[d], -1) for d in range(D)])
    return keep, remap, dnames, ctrl


def build_correctives(body):
    """Shapes (dense, full resolution) with their kmesh driver records."""
    targets, _ = correctives.bake_targets(body)
    shapes, drivers = correctives.build(body, targets)
    out = []
    for sh in shapes:
        d = drivers[(sh["stem"], sh["side"])]
        rec = {"name": sh["name"], "driver": f"{correctives.JOINT[sh['stem']]}_{sh['side']}", "kind": d["kind"],
               "stem": sh["stem"], "side": sh["side"], "key_pose": sh["key"], "delta_dense": sh["delta"]}
        if d["kind"] == 0:
            smp = d["samples"]
            order = list(np.argsort(smp[1:]) + 1)
            ang = [smp[0]] + [smp[i] for i in order]
            i = 1 + order.index(1 + d["keys"].index(sh["key"]))
            rec.update(lo=float(ang[i - 1]), key=float(ang[i]),
                       hi=float(ang[i + 1]) if i + 1 < len(ang) else float(ang[i]), hold=i + 1 == len(ang))
        else:
            rec.update(sigma=float(d["sigma"]), samples=np.asarray(d["samples"]),
                       coef=np.asarray(d["A"])[:, d["keys"].index(sh["key"])])
        out.append(rec)
    return out, shapes, drivers


def write_fixtures(path, bone_M, posed_list):
    """KFIX: 'KFIX' u16 poses u32 V u16 B | per pose: u8 len, name, f32 M[B][3][4], f32 pos[V][3] | 'KEND'."""
    V = posed_list[0][1].shape[0]
    B = bone_M[0].shape[0]
    b = bytearray(b"KFIX" + struct.pack("<HIH", len(posed_list), V, B))
    for (name, P), M in zip(posed_list, bone_M):
        t = name.encode()
        b += struct.pack("<B", len(t)) + t
        b += M.astype("<f4").tobytes() + P.astype("<f4").tobytes()
    b += b"KEND"
    open(path, "wb").write(bytes(b))


def deterministic_zip(path, files):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for arc, src in sorted(files.items()):
            zi = zipfile.ZipInfo(arc, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            z.writestr(zi, open(src, "rb").read() if isinstance(src, str) else src)


def pack_lod(body, lod_obj, keep, remap, cors, name, outdir, fixtures=False, ref=None):
    if lod_obj:
        V, VT, FV, FT = read_obj_uv(lod_obj)
        tri, bary = transfer(body.verts, body.tris, V)
        corner_uv = VT[FT]
    else:
        V, FV, corner_uv = body.verts, body.tris, body.corner_uv
        tri = None
    # weights: dense over kept bones, then transferred
    Wd = np.zeros((len(body.verts), len(keep)))
    for k in range(body.widx.shape[1]):
        r = remap[body.widx[:, k]]
        ok = r >= 0
        np.add.at(Wd, (np.nonzero(ok)[0], r[ok]), body.wval[ok, k])
    W = interp(Wd, body.tris, tri, bary) if tri is not None else Wd
    W /= W.sum(1, keepdims=True)
    cor_fields = [interp(c["delta_dense"], body.tris, tri, bary) if tri is not None else c["delta_dense"]
                  for c in cors]
    # split vertices on UV seams: one output vertex per (vertex, uv)
    corner_v = FV.reshape(-1).astype(np.int64)
    uvq = np.round(corner_uv.reshape(-1, 2) * 65535).astype(np.int64)
    keyv = corner_v * (1 << 34) + uvq[:, 0] * (1 << 17) + uvq[:, 1]
    uniq, first, inv = np.unique(keyv, return_index=True, return_inverse=True)
    src_v = corner_v[first]
    out_uv = corner_uv.reshape(-1, 2)[first]
    out_tris = inv.reshape(-1, 3)
    Vo = V[src_v]
    N = rigmath.vertex_normals(V, FV)[src_v]
    widx, wval = rigmath.prune_weights(*rigmath.dense_to_sparse(W[src_v], k=8), 4)
    jidx, jw = kmesh.quant_weights(widx, wval)
    jidx_full, wval_full = rigmath.dense_to_sparse(W[src_v], k=8)
    bones = []
    dnames = body.extra.get("deformation_joint_names") or body.joint_names
    ctrl = body.extra.get("deformation_control_index") or list(range(len(dnames)))
    tdi = body.extra.get("twist_driver_indices") or [-1] * len(dnames)
    tfr = body.extra.get("twist_fractions") or [0.0] * len(dnames)
    keep_pos = {d: i for i, d in enumerate(keep)}
    for d in keep:
        c = ctrl[d]
        par = body.parents[c] if d == c else c
        while par >= 0 and par not in keep_pos:
            par = body.parents[par]
        bones.append({"name": dnames[d], "parent": keep_pos.get(par, -1) if par >= 0 else -1,
                      "control": keep_pos.get(c, -1), "twist_driver": keep_pos.get(tdi[d], -1) if tdi[d] >= 0 else -1,
                      "twist_fraction": float(tfr[d]), "bind": [float(x) for x in body.joints[c]]})
    dn_kept = [dnames[d] for d in keep]
    gname = lambda logical, side: correctives.GNM_NAME[logical].format(s="left" if side == "l" else "right")
    out_c = []
    for c, F in zip(cors, cor_fields):
        Fo = F[src_v]
        nz = np.nonzero(np.linalg.norm(Fo, axis=1) > SPARSE_M)[0]
        if not len(nz):
            continue
        scale = max(float(np.abs(Fo[nz]).max()) / 32767, 1e-7)
        # v3 (M0 review #2): the normal of this LOD's corrected mesh at the key pose (LBS + the shape alone),
        # turned into the shape's frame, so R_mid(pose) * n is the corrected normal near the key
        Mk = body.poses[c["key_pose"]]["M"][keep]
        Pk, _ = rigmath.lbs(Vo, jidx_full, wval_full, Mk)
        Rk = correctives.mid_frame(body, c["key_pose"], c["stem"], c["side"])
        nrm = rigmath.vertex_normals(Pk + Fo @ Rk.T, out_tris)[nz] @ Rk
        fa, fb = (dn_kept.index(gname(x, c["side"])) for x in correctives.MID[c["stem"]])
        rec = {k: c[k] for k in ("name", "driver", "kind", "lo", "key", "hi", "hold", "sigma", "samples", "coef")
               if k in c}
        rec.update(frame=(fa, fb), scale=scale, verts=nz, delta=np.round(Fo[nz] / scale).astype(np.int16),
                   normal=kmesh.oct_encode(nrm))
        out_c.append(rec)
    seg_rest = np.array([kmesh.SEGMENTS.index(x) if x in kmesh.SEGMENTS else 0 for x in body.segs], np.uint8)
    if tri is not None:
        corner = body.tris[tri][np.arange(len(tri)), np.argmax(bary, axis=1)]
        seg_lod = seg_rest[corner]
    else:
        seg_lod = seg_rest
    cn = list(body.joint_names)
    logical = [(k, dn_kept.index(cn[body.logical[k]])) for k in poses.NAMES]
    params = correctives.contact_params(body)
    contact = correctives.contact_constants(params)
    if tri is not None:
        # from the corners that carry this vertex's own contact segment only, and not renormalised: the weight
        # jumps across a label boundary (a lateral-hip torso vertex 0, its thigh neighbour 1), so a blend of the
        # two would push a torso vertex by part of the thigh's contact; and inside a full-resolution triangle that
        # spans the seam, the other label's corners move the opposite way, so their share counts as no push
        # (renormalising gave the full push and a 10.4 mm LOD0 error at the groin; this gives 5.4 mm)
        cs = seg_rest[body.tris[tri]]
        same = (cs == seg_lod[:, None]).astype(float) * bary
        seam = np.einsum("nk,nk->n", same, params["contact_w"][body.tris[tri]])
    else:
        seam = params["contact_w"]
    path = os.path.join(outdir, f"{name}.kmesh")
    size = kmesh.write(path, Vo, N, out_uv, jidx, jw, out_tris, bones, out_c, seg_lod[src_v], logical, contact,
                       seam[src_v])
    info = {"file": f"{name}.kmesh", "bytes": size, "verts": int(len(Vo)), "tris": int(len(out_tris)),
            "bones": len(bones), "twist_bones": [b["name"] for b in bones if b["twist_driver"] >= 0],
            "correctives": [c["name"] for c in out_c],
            "corrective_verts": int(sum(len(c["verts"]) for c in out_c)), "sha256": sha256(path)}
    if fixtures:
        Mlist, plist = [], []
        for pn in FIXTURE_POSES:
            M = body.poses[pn]["M"][keep]
            Bm_full = np.einsum("vj,jab->vab", W[src_v], M)
            P = np.einsum("vab,vb->va", Bm_full[:, :, :3], Vo) + Bm_full[:, :, 3]
            Mlist.append(M)
            plist.append((pn, P))
        fx = os.path.join(outdir, f"{name}.kfix")
        write_fixtures(fx, Mlist, plist)
        # 4-weight quantised skin vs fixture (what the app's CPU skinning will see)
        q = jw.astype(np.float64) / 255
        err = 0.0
        for M, (pn, P) in zip(Mlist, plist):
            P4, _ = rigmath.lbs(Vo, jidx.astype(int), q, M)
            err = max(err, float(np.linalg.norm(P4 - P, axis=1).max()))
        info["fixtures"] = {"file": f"{name}.kfix", "sha256": sha256(fx), "bytes": os.path.getsize(fx),
                            "poses": FIXTURE_POSES, "prune_quant_err_mm": round(err * 1e3, 3)}
    rt = kmesh.read(path)
    if ref is not None:
        # the reference runtime on this LOD (u8 weights, i16 shapes, contact) vs the full-resolution result
        errs = {}
        for pn in FIXTURE_POSES:
            full, _ = correctives.reconstruct(body, ref[0], ref[1], pn)
            want = (interp(full, body.tris, tri, bary) if tri is not None else full)[src_v]
            got = runtime.pose(rt, body.poses[pn]["M"][keep])
            e = np.linalg.norm(got - want, axis=1)
            errs[pn] = {"max_mm": round(float(e.max() * 1e3), 2), "p99_mm": round(float(np.percentile(e, 99) * 1e3), 2)}
            if pn in ("squat",):
                info["hausdorff_mm"] = info.get("hausdorff_mm", {})
                info["hausdorff_mm"][pn] = hausdorff(got, out_tris, full, body.tris)
        info["runtime_vs_full"] = errs
        info["hausdorff_mm"]["rest"] = hausdorff(Vo, out_tris, body.verts, body.tris)
        info["r13"] = r13(rt, body, keep)
    info["roundtrip_pos_err_mm"] = round(float(np.abs(rt["verts"] - Vo).max() * 1e3), 4)
    assert (rt["weights"].astype(int).sum(1) == 255).all()
    return info


def pack_part(body, keep, V, T, corner_uv, name, outdir, two_sided=False):
    """A rigid part (eyes, hair cards) as a .kmesh v3: the body's skeleton, logical joints and contact constants,
    every vertex weighted 255 on the head bone, contact segment 0 and weight 0, no shapes."""
    dnames = body.extra.get("deformation_joint_names") or body.joint_names
    ctrl = body.extra.get("deformation_control_index") or list(range(len(dnames)))
    tdi = body.extra.get("twist_driver_indices") or [-1] * len(dnames)
    tfr = body.extra.get("twist_fractions") or [0.0] * len(dnames)
    keep_pos = {d: i for i, d in enumerate(keep)}
    bones = []
    for d in keep:
        c = ctrl[d]
        par = body.parents[c] if d == c else c
        while par >= 0 and par not in keep_pos:
            par = body.parents[par]
        bones.append({"name": dnames[d], "parent": keep_pos.get(par, -1) if par >= 0 else -1,
                      "control": keep_pos.get(c, -1), "twist_driver": keep_pos.get(tdi[d], -1) if tdi[d] >= 0 else -1,
                      "twist_fraction": float(tfr[d]), "bind": [float(x) for x in body.joints[c]]})
    dn_kept = [dnames[d] for d in keep]
    cn = list(body.joint_names)
    logical = [(k, dn_kept.index(cn[body.logical[k]])) for k in poses.NAMES]
    head = dict(logical)["head"]
    corner_v = T.reshape(-1).astype(np.int64)
    uvq = np.round(np.clip(corner_uv.reshape(-1, 2) % 1.0, 0, 1) * 65535).astype(np.int64)
    keyv = corner_v * (1 << 34) + uvq[:, 0] * (1 << 17) + uvq[:, 1]
    _, first, inv = np.unique(keyv, return_index=True, return_inverse=True)
    src_v = corner_v[first]
    out_uv = np.clip(corner_uv.reshape(-1, 2) % 1.0, 0, 1)[first]
    out_tris = inv.reshape(-1, 3)
    Vo = V[src_v]
    N = rigmath.vertex_normals(V, T)[src_v]
    n = len(Vo)
    jidx = np.zeros((n, 4), np.uint8)
    jidx[:, 0] = head
    jw = np.zeros((n, 4), np.uint8)
    jw[:, 0] = 255
    params = correctives.contact_params(body)
    path = os.path.join(outdir, f"{name}.kmesh")
    size = kmesh.write(path, Vo, N, out_uv, jidx, jw, out_tris, bones, [], np.zeros(n, np.uint8), logical,
                       correctives.contact_constants(params), np.zeros(n))
    kmesh.read(path)
    return {"file": f"{name}.kmesh", "bytes": size, "verts": int(n), "tris": int(len(out_tris)), "bone": "head",
            "two_sided": two_sided, "sha256": sha256(path)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--write-rest-obj")
    ap.add_argument("--write-protect", help="blender_lod.py --protect spheres (json), with --write-rest-obj")
    ap.add_argument("--lod0")
    ap.add_argument("--lod1")
    ap.add_argument("--out")
    ap.add_argument("--attribution", help="ATTRIBUTION.md to put in the zip")
    ap.add_argument("--licence", action="append", default=[], help="name=path of a licence text for the zip")
    ap.add_argument("--texture", action="append", default=[], help="name=path of a texture (.ktx) for the zip")
    ap.add_argument("--parts", help="parts.npz from parts.py (eyes, hair cards)")
    ap.add_argument("--parts-json", help="parts.json from parts.py")
    ap.add_argument("--bake-json", help="bake.json from bake.py (skin tone, mask)")
    a = ap.parse_args()
    body = body_io.load(a.body)
    rig.ensure_poses(body, poses.ALL_POSES)
    if a.write_rest_obj:
        write_obj_uv(a.write_rest_obj, body.verts, body.tris, body.corner_uv)
        if a.write_protect:
            json.dump(protect_spheres(body), open(a.write_protect, "w"))
        return
    os.makedirs(a.out, exist_ok=True)
    cors, shapes, drivers = build_correctives(body)
    keep, remap, _, _ = collapse_fingers(body)
    name = f"body-{body.sex}"
    man = {"body": f"{body.source}-{body.sex}", "sex": body.sex, "source": body.source,
           "height_m": round(float(body.verts[:, 1].max()), 3), "lods": []}
    for i, lod in enumerate((a.lod0, a.lod1)):
        if i == 1 and not lod:
            continue
        man["lods"].append(pack_lod(body, lod, keep, remap, cors, f"{name}-lod{i}", a.out, fixtures=(i == 0),
                                    ref=(shapes, drivers)))
    man["drivers"] = {f"{k[0]}_{k[1]}": {"kind": v["kind"], "keys": v["keys"], **{q: round(v[q], 4) for q in
                      ("sigma", "cond", "coef_max") if q in v}} for k, v in drivers.items()}
    man["identity"] = {k: body.extra[k] for k in ("identity_seed", "candidate") if k in body.extra}
    files = {os.path.basename(l["file"]): os.path.join(a.out, l["file"]) for l in man["lods"]}
    if a.parts:
        z = np.load(a.parts)
        man["parts"] = {}
        for part, two in (("eyes", False), ("hair", True)):
            info = pack_part(body, keep, z[f"{part}_V"], z[f"{part}_T"], z[f"{part}_UV"], f"{name}-{part}", a.out, two)
            info["texture"] = f"{part}.ktx"
            info["material"] = {"eyes": "eye: glossy (roughness ~0.1), opaque",
                                "hair": "hair cards: alpha (test 0.5 or blend, depth-sorted), two-sided, roughness ~0.7, low specular (flat cards show plates under a sharp highlight)"}[part]
            man["parts"][part] = info
            files[info["file"]] = os.path.join(a.out, info["file"])
        if a.parts_json:
            man["parts"]["fit"] = json.load(open(a.parts_json))
    if a.bake_json:
        bj = json.load(open(a.bake_json))
        man["skin"] = {"albedo_skin_srgb": bj["skin_srgb"], "mask": "skinmask.ktx",
                       "tint": "albedo_lin * mix(1, tone_lin / albedo_skin_lin, mask) (R6)",
                       "mask_mean": bj.get("skin_mask", {}).get("mean")}
        if "normal_map" in bj:
            # v3: subtle tangent-space normal map in the albedo's UVs (linear RGB, green = +v; build the frame from
            # the UVs per vertex or from screen derivatives); optional for a renderer, flat where it is not read
            man["skin"]["normal"] = {"file": "normal.ktx", "space": "tangent, x = +u, y = +v, z = out",
                                     **{k: bj["normal_map"][k] for k in ("tilt_deg_mean", "tilt_deg_p99")}}
        if "ao" in bj:
            # v4: rest-pose ambient occlusion in the albedo's UVs (R11, linear, 1 = open); optional for a renderer
            man["skin"]["ao"] = {"file": "ao.ktx", "use": "multiply the ambient (diffuse and specular) by it, and the "
                                 "key light by mix(1, ao, 0.5)", **bj["ao"]}
    man["textures"] = []
    for spec in a.texture:
        n, p = spec.split("=", 1)
        files[n] = p
        man["textures"].append({"file": n, "bytes": os.path.getsize(p), "sha256": sha256(p)})
    if a.attribution:
        files["ATTRIBUTION.md"] = a.attribution
    for spec in a.licence:
        n, p = spec.split("=", 1)
        files[n] = p
    files["body.json"] = json.dumps(man, indent=1, sort_keys=True).encode()
    zp = os.path.join(a.out, f"{name}.zip")
    deterministic_zip(zp, files)
    man["zip"] = {"file": f"{name}.zip", "bytes": os.path.getsize(zp), "sha256": sha256(zp)}
    json.dump(man, open(os.path.join(a.out, f"{name}.json"), "w"), indent=1, sort_keys=True)
    print(json.dumps(man, indent=1))


if __name__ == "__main__":
    main()
