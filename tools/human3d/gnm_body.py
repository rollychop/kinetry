"""Builds a GNM Body v4 body (Apache 2.0, Google) in the common format (CI only: needs the pinned google-gnm code).

python -I gnm_body.py --gnm-src <GNM checkout> --model gnm_body.npz --sex f --out body-gnm-f.npz [--looks looks.json]

- G2, our own person: identities are drawn from a fixed seed (skeletal z @ skeletal_pca_mapping, body/face
  residuals at reduced spread, neutral hands/eyes/teeth), never fitted to anyone. GNM Body has no sex control, so
  each candidate is scored on build (hip/waist width, chest/waist depth, shoulder/hip width) and the most clearly
  female (or athletic male: shoulders over waist, chest over belly) candidate inside a height band is used; the next two are written for the O2 look choice.
- Skin only (teeth, gums and tongue dropped, mouth closed); eye interiors kept as a separate eye mesh.
- Poses are evaluated by GNM's own forward pass (its 88-joint swing-twist deformation rig) from the same logical
  pose keys as the bake-off used; the per-vertex blended matrices come from GNM's deformation joint transforms, and the
  script checks that they reproduce GNM's output.
"""
import argparse
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import body_io  # noqa: E402
import poses  # noqa: E402
import rigmath  # noqa: E402

SEED = 20261227
N_CANDIDATES = 48
HEIGHT_BAND = {"f": (1.60, 1.74), "m": (1.72, 1.88)}
SPREAD = {"skel": 0.8, "body": 0.8, "face": 0.6}
ASYM_MM = 3.0

LOGICAL_TO_GNM = {
    "pelvis": "hips", "spine1": "spine_1", "spine2": "spine_2", "spine3": "spine_3", "neck": "neck", "head": "head",
    "clav_l": "left_shoulder", "arm_l": "left_arm", "elbow_l": "left_elbow", "wrist_l": "left_hand",
    "clav_r": "right_shoulder", "arm_r": "right_arm", "elbow_r": "right_elbow", "wrist_r": "right_hand",
    "hip_l": "left_leg", "knee_l": "left_knee", "ankle_l": "left_foot", "toe_l": "left_toe_base",
    "hip_r": "right_leg", "knee_r": "right_knee", "ankle_r": "right_foot", "toe_r": "right_toe_base",
}


def segment_of(name):
    s = "_l" if name.startswith("left_") else "_r" if name.startswith("right_") else ""
    base = name.replace("left_", "").replace("right_", "")
    if base.startswith("leg"):
        return "thigh" + s
    if base.startswith("knee"):
        return "shin" + s
    if base.startswith("arm"):
        return "upperarm" + s
    if base.startswith("elbow"):
        return "forearm" + s
    if base.startswith("hand"):
        return "hand" + s
    if base.startswith(("foot", "toe")):
        return "foot" + s
    if base in ("neck", "head", "eye"):
        return "head"
    return "torso"


def load_model(src, model):
    sys.path.insert(0, src)
    from gnm.shape import gnm_numpy  # noqa: E402
    return gnm_numpy.GNM.from_custom_file(model)


def frame_fix(joints, names):
    """Rotation C (model -> ours: +Y up, faces +Z, left +X)."""
    j = {n: joints[i] for i, n in enumerate(names)}
    up = j["head"] - (j["left_foot"] + j["right_foot"]) / 2
    up_axis = np.zeros(3)
    k = int(np.argmax(np.abs(up)))
    up_axis[k] = np.sign(up[k])
    left = j["left_leg"] - j["right_leg"]
    left -= up_axis * np.dot(left, up_axis)
    left /= np.linalg.norm(left)
    fwd = np.cross(left, up_axis)  # x cross y = z
    C = np.stack([left, up_axis, fwd])  # rows: our X, Y, Z expressed in model coords
    toe = j["left_toe_base"] - j["left_foot"]
    if np.dot(C @ toe, [0, 0, 1]) < 0:
        print("WARNING: toes point to -Z after the frame fix; check handedness")
    return C


def features(V, segs, joints, names):
    j = {n: joints[i] for i, n in enumerate(names)}
    H = V[:, 1].max() - V[:, 1].min()
    y0 = V[:, 1].min()
    noarm = ~np.isin(segs, ["upperarm_l", "upperarm_r", "forearm_l", "forearm_r", "hand_l", "hand_r"])
    torso = segs == "torso"

    def band(lo, hi, m):
        sel = m & (V[:, 1] > y0 + lo * H) & (V[:, 1] < y0 + hi * H)
        P = V[sel]
        return (P[:, 0].max() - P[:, 0].min(), P[:, 2].max() - P[:, 2].min()) if len(P) else (1e-3, 1e-3)

    cw, cd = band(0.70, 0.74, torso)
    ww, wd = band(0.60, 0.63, torso)
    hw, hd = band(0.50, 0.53, noarm)
    sw = np.linalg.norm(j["left_arm"] - j["right_arm"])
    # v2 (M1 finding 2): left/right leg length and sole height; v1's female had a 7 mm shorter left leg and a sole
    # 9.5 mm up, which the motion layer met with a 3-4.5 deg pelvis roll
    leg = lambda s: (np.linalg.norm(j[f"{s}_knee"] - j[f"{s}_leg"]) + np.linalg.norm(j[f"{s}_foot"] - j[f"{s}_knee"]))
    sole = lambda s: V[segs == ("foot_l" if s == "left" else "foot_r"), 1].min()
    asym = max(abs(leg("left") - leg("right")), abs(sole("left") - sole("right")))
    score = hw / ww + 2.0 * cd / wd - sw / hw
    # athletic male: wide shoulders over the waist, chest deeper than the belly (avoids a soft/heavy build)
    male = sw / ww + 1.5 * cd / wd - 0.5 * hw / ww
    return {"height": float(H), "female_score": float(score), "male_score": float(male), "asym_mm": float(asym * 1e3),
            "hip_w": float(hw), "waist_w": float(ww),
            "chest_d": float(cd), "waist_d": float(wd), "shoulder_w": float(sw)}


def sample_identities(gnm):
    from gnm.shape import gnm_utils
    idx = gnm_utils.region_to_component_indices_map(gnm_utils.BasisType.IDENTITY, gnm)
    rng = np.random.default_rng(SEED)
    out = []
    for _ in range(N_CANDIDATES):
        idv = np.zeros(gnm.identity_dim, dtype=np.float32)
        z = rng.standard_normal(len(idx["skel"])).astype(np.float32) * SPREAD["skel"]
        idv[idx["skel"]] = z @ gnm.skeletal_pca_mapping
        for r in ("body", "face"):
            idv[idx[r]] = rng.standard_normal(len(idx[r])) * SPREAD[r]
        out.append(idv)
    return out


def build(gnm, sex, looks_path=None):
    names = list(gnm.joint_names)
    parents = np.array(gnm.joint_parent_indices)
    parents = np.array([-1 if p == i or p < 0 else p for i, p in enumerate(parents)])
    rig = gnm.deformation_rig
    W_full = np.asarray(rig.skinning_weights).T  # (V, D)
    ctrl = np.asarray(rig.control_joint_indices)
    D = W_full.shape[1]
    dnames = list(getattr(rig, "joint_names", None) or [f"{names[c]}#{d}" for d, c in enumerate(ctrl)])
    print(f"GNM: {gnm.num_vertices} verts, {len(gnm.triangles)} tris, {len(names)} control joints, {D} deformation "
          f"joints; rig fields: {[f for f in dir(rig) if not f.startswith('_')][:40]}")

    skin = np.asarray(gnm.vertex_group("skin")) > 0.5
    eye_in = (np.asarray(gnm.vertex_group("eye_interiors")) > 0.5)
    tris_all = np.asarray(gnm.triangles)
    skin_tris = tris_all[skin[tris_all].all(axis=1)]
    eye_tris = tris_all[eye_in[tris_all].all(axis=1)]
    uv_all = np.asarray(gnm.triangle_uvs_udim)
    skin_uv = uv_all[skin[tris_all].all(axis=1)]

    vids = np.nonzero(skin)[0]
    remap = -np.ones(gnm.num_vertices, dtype=np.int64)
    remap[vids] = np.arange(len(vids))
    eids = np.nonzero(eye_in)[0]
    eremap = -np.ones(gnm.num_vertices, dtype=np.int64)
    eremap[eids] = np.arange(len(eids))

    dom = np.argmax(W_full, axis=1)
    seg_all = np.array([segment_of(names[ctrl[d]] if "#" in dnames[d] else dnames[d]) for d in dom])

    # Frame fix from the template skeleton
    j0 = np.asarray(gnm.joint_positions_bind_pose(np.zeros(gnm.identity_dim, np.float32)))
    C = frame_fix(j0, names)

    # G2: candidates
    cands = []
    for i, idv in enumerate(sample_identities(gnm)):
        V = np.asarray(gnm.vertex_positions_bind_pose(idv, np.zeros(gnm.expression_dim, np.float32))) @ C.T
        J = np.asarray(gnm.joint_positions_bind_pose(idv)) @ C.T
        f = features(V[vids], seg_all[vids], J, names)
        f["index"] = i
        cands.append((f, idv))
    lo, hi = HEIGHT_BAND[sex]
    inband = [c for c in cands if lo <= c[0]["height"] <= hi] or cands
    inband.sort(key=lambda c: -c[0]["female_score"] if sex == "f" else -c[0]["male_score"])
    for c in inband[:8]:
        print(f"candidate {c[0]['index']:2d}: score f {c[0]['female_score']:.3f} m {c[0]['male_score']:.3f} "
              f"leg/sole asymmetry {c[0]['asym_mm']:.1f} mm, height {c[0]['height']:.3f}")
    # v2: of the eight best by build, the first with symmetric legs (<= ASYM_MM), else the most symmetric
    top = inband[:8]
    sym = [c for c in top if c[0]["asym_mm"] <= ASYM_MM]
    first = sym[0] if sym else min(top, key=lambda c: c[0]["asym_mm"])
    inband = [first] + [c for c in inband if c is not first]
    picks = inband[:3]
    feat, identity = picks[0]
    print(f"picked candidate {feat['index']} for {sex}: {feat}")

    expr = np.zeros(gnm.expression_dim, np.float32)
    Vb = np.asarray(gnm.vertex_positions_bind_pose(identity, expr))
    Jb = np.asarray(gnm.joint_positions_bind_pose(identity))
    V = Vb @ C.T
    J = Jb @ C.T
    floor = V[vids, 1].min()
    V[:, 1] -= floor
    J[:, 1] -= floor

    logical = {k: names.index(v) for k, v in LOGICAL_TO_GNM.items()}
    widx, wval = rigmath.dense_to_sparse(W_full[vids], k=8)
    body = body_io.Body(
        source="gnm", sex=sex, verts=V[vids], tris=remap[skin_tris].astype(np.int32),
        corner_uv=skin_uv.astype(np.float32), joint_names=names, parents=parents, joints=J, tails=None,
        widx=widx, wval=wval, segs=seg_all[vids], logical=logical,
        extra={"control_joint_names": names, "deformation_joint_names": dnames, "deformation_control_index": ctrl.tolist(), "identity_seed": SEED,
               "candidate": feat, "looks": [p[0] for p in picks], "frame_fix": C.tolist(), "floor": float(floor),
               "max_influences": int((W_full[vids] > 1e-6).sum(axis=1).max()),
               "twist_driver_indices": np.asarray(rig.twist_driver_indices).tolist(),
               "twist_fractions": np.asarray(rig.twist_fractions).tolist()},
    )
    body.eyes_verts = V[eids]
    body.eyes_tris = eremap[eye_tris].astype(np.int32)
    body.extra["identity"] = identity.tolist()
    if looks_path:
        json.dump({"sex": sex, "seed": SEED, "looks": [{"features": p[0], "identity": p[1].tolist()} for p in picks]},
                  open(looks_path, "w"))
    return body, identity, expr, C, floor, vids, eids


def pose_all(gnm, body, identity, expr, C, floor, vids, eids):
    from gnm.shape import gnm_common, gnm_deformation_rig
    names = body.extra["control_joint_names"]
    parents = body.parents
    rest = {k: body.joints[j] for k, j in body.logical.items()}
    Jb = np.asarray(gnm.joint_positions_bind_pose(identity))
    Vb = np.asarray(gnm.vertex_positions_bind_pose(identity, expr))
    rig = gnm.deformation_rig
    W_full = np.asarray(rig.skinning_weights)  # (D, V)
    ctrl = np.asarray(rig.control_joint_indices)
    err_prune = 0.0
    convention = None
    for name in poses.ALL_POSES:
        Gl = poses.pose(name, rest)
        spec = {body.logical[k]: C.T @ R @ C for k, R in Gl.items()}  # ours -> model frame
        G = rigmath.fk_globals(parents, spec)
        L = rigmath.locals_from_globals(parents, G)
        rot_world = np.stack([rigmath.rotvec(x) for x in L]).astype(np.float32)
        # Which composition GNM uses (parent * local is the usual); check against our FK once.
        rot_in = gnm.world_aligned_to_bone_aligned_rotations(rot_world) if \
            gnm.rotation_frame.name == "BONE_ALIGNED" else rot_world
        posed = np.asarray(gnm(identity=identity, expression=expr, rotations=rot_in))
        # Deformation transforms -> per-vertex blended 3x4 (same maths as apply_linear_blend_skinning_with_transforms)
        ct = gnm_common.joint_transforms_world(joints=Jb, rotations=rot_world,
                                               translation=np.zeros(3, np.float32),
                                               joint_parent_indices=gnm.joint_parent_indices)
        dt = np.asarray(gnm_deformation_rig.deformation_joint_transforms_world(
            joint_transforms=ct, rotations=rot_world,
            bone_aligned_template_joint_orientations=gnm.bone_aligned_template_joint_orientations,
            deformation_rig=rig))
        dj = Jb[ctrl]
        Rw = dt[:, :3, :3]
        tb = dt[:, :3, 3] - np.einsum("jab,jb->ja", Rw, dj)
        Wv = W_full.T
        Bm_model = np.concatenate([np.einsum("vj,jab->vab", Wv, Rw), np.einsum("vj,ja->va", Wv, tb)[:, :, None]],
                                  axis=2)
        mine = np.einsum("vab,vb->va", Bm_model[:, :, :3], Vb) + Bm_model[:, :, 3]
        gap = float(np.abs(mine - posed).max())
        if gap > 1e-4:
            raise SystemExit(f"{name}: blended matrices miss GNM's output by {gap:.6f} m")
        # our FK joint positions vs GNM's control transforms
        _, mypos = rigmath.skin_matrices(parents, Jb, G)
        pos = np.asarray(ct)[:, :3, 3]  # GNM's own posed joint positions
        fk_gap = float(np.abs(mypos - pos).max())
        convention = fk_gap if convention is None else max(convention, fk_gap)
        # back to our frame
        Pw = posed @ C.T
        Pw[:, 1] -= floor
        Bm = np.einsum("ab,vbc->vac", C, Bm_model)
        Bm[:, :, :3] = Bm[:, :, :3] @ C.T
        Bm[:, 1, 3] -= floor
        Bm[:, :, 3] += Bm[:, :, :3] @ np.array([0, floor, 0])
        pos_o = pos @ C.T
        pos_o[:, 1] -= floor
        Mo = np.concatenate([Rw, tb[:, :, None]], axis=2)  # per deformation joint, model frame
        Mo = np.einsum("ab,jbc->jac", C, Mo)
        Mo[:, :, :3] = Mo[:, :, :3] @ C.T
        Mo[:, 1, 3] -= floor
        Mo[:, :, 3] += Mo[:, :, :3] @ np.array([0, floor, 0])  # t' = C t - f y + R' f y
        chk, _ = rigmath.lbs(body.verts, body.widx, body.wval, Mo)
        mgap = float(np.abs(chk - Pw[vids]).max())
        if mgap > 1e-3:
            raise SystemExit(f"{name}: per-joint matrices in our frame miss GNM's output by {mgap * 1e3:.3f} mm")
        body.poses[name] = {"lbs": Pw[vids], "Bm": Bm[vids], "M": Mo,
                            "joints": {k: pos_o[j] for k, j in body.logical.items()}, "eyes": Pw[eids]}
        # pruning to 4 influences (R1) against GNM's own result
        pi, pv = rigmath.prune_weights(*rigmath.dense_to_sparse(Wv, k=8), 4)
        M = np.concatenate([Rw, tb[:, :, None]], axis=2)
        p4, _ = rigmath.lbs(Vb, pi, pv, M)
        err_prune = max(err_prune, float(np.linalg.norm(p4 - posed, axis=1)[vids].max()))
    body.extra["prune_err_mm"] = round(err_prune * 1e3, 3)
    body.extra["fk_gap_mm"] = round(convention * 1e3, 4)
    print(f"FK check (rigmath parent*local vs GNM control transforms): max joint gap {convention * 1e3:.3f} mm")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--gnm-src", required=True)
    ap.add_argument("--model", required=True)
    ap.add_argument("--sex", choices=["f", "m"], required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--looks")
    a = ap.parse_args()
    gnm = load_model(a.gnm_src, a.model)
    body, identity, expr, C, floor, vids, eids = build(gnm, a.sex, a.looks)
    pose_all(gnm, body, identity, expr, C, floor, vids, eids)
    body_io.save(body, a.out)
    print(f"gnm-{a.sex}: {len(body.verts)} verts, {len(body.tris)} tris, {len(body.joint_names)} deformation joints, "
          f"height {body.verts[:, 1].max():.3f} m, prune error {body.extra['prune_err_mm']} mm")


if __name__ == "__main__":
    main()
