"""Deformation checks (R13) on a body file, plus the look-sheet meshes.

python3 -I bakeoff.py --body work/gnm-f.npz --out work/gnm-f   ->  metrics.json, shots/*.obj, shots.json

Meshes measured:
- lbs: plain linear blend skinning;
- dmc: the M0a bake source on every pose (delta mush + contact flattening), kept for the record;
- rt: what the app will show: LBS of (rest + the corrective shapes weighted by their pose drivers), the shapes
  baked by correctives.py (hinges from smoothed-weight DQS + hinge-plane contact, swings from delta mush +
  contact). The gate reads rt.
Checks:
- knee 145 / elbow 145: outer radius = distance from the joint centre to the skin along the outer bisector of
  the bend, posed / straight limb, >= 0.85. It replaced the M0a bisector-plane cross-section, which cuts the
  bent limb obliquely and so grows with the bend (LBS read 1.5-3.0x) and could not see the collapse that shows in
  the renders; the plane section and a cone volume around the joint are kept in metrics.json for the record;
- forearm 90 pronation: sections perpendicular to the forearm at the wrist and at 80 % along it, >= 0.85;
- penetration (mm): calf into thigh at squat bottom (<= 5), thigh into torso at hip flexion 125 (hip crease,
  <= 3), upper arm into torso with the arms 12 deg from the side (armpit, <= 3). Nearest-vertex test against the
  other part's posed normals, pairs closer than 8 cm at rest skipped, only surfaces that face each other
  (rigmath.penetration), and for the hinge checks only vertices on the inner side of the bend (1 cm past the joint
  centre along the inner bisector); the M0a value without the facing rule is kept as nn_max_mm. For rt, where the
  runtime contact step has a plane (knee, elbow, armpit), vertices that sit on their own side of it inside its
  full-weight zone are cleared (a separating plane), the rest go through the test, and the plane's own worst
  violation (plane_mm) counts too.
"""
import argparse
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import body_io  # noqa: E402
import correctives  # noqa: E402
import poses  # noqa: E402
import rigmath  # noqa: E402

LIMITS = {"section": 0.85, "calf_thigh_mm": 5.0, "hip_crease_mm": 3.0, "armpit_mm": 3.0, "hinge145_mm": 5.0,
          "volume": 0.80, "sweep_worse_mm": 3.5, "sweep_key_mm": 1.0, "sweep_speed_x": 2.5,
          "back_bulge_arm_p95_mm": 22.0, "back_bulge_hip_p95_mm": 40.0}
DM_ITER = correctives.DM_ITER
CONTACT_ROUNDS = correctives.CONTACT_ROUNDS
CONTACT_GAP = correctives.CONTACT_GAP  # also the penetration metric's search radius (3 cm saturated at ~29 mm)
SPARSE_MM = 0.5
INNER_MIN = 0.01  # hinge penetration checks: vertices at least 1 cm inside the joint centre along the inner bisector


def _unit(v):
    return v / np.linalg.norm(v)


KINDS = ("lbs", "dmc", "rt")
GATE = "rt"
CONTACT = correctives.CONTACT


def _seg_idx(body, name, side):
    n = name if name == "torso" else f"{name}_{side}"
    return np.nonzero(body.segs == n)[0]


def sections(body, meshes):
    """Knee/elbow: joint-region volume ratio (bisector-plane section kept for the record); pronation: sections
    perpendicular to the forearm at the wrist and at 80 % along it. Ratio = posed / straight limb."""
    out = {}
    rest_joints = {k: body.joints[i] for k, i in body.logical.items()}
    for mid, pname, rname, j, pj, cj, segnames in poses.section_specs():
        side = j[-1]
        mask = np.isin(body.segs, [f"{s}_{side}" for s in segnames])
        res = {}
        for kind in KINDS:
            vals, sec, vol = [], [], []
            for pn in (pname, rname):
                V = meshes[kind][pn]
                J = body.poses[pn]["joints"] if pn != "rest" else rest_joints
                c, a, b = J[j], J[pj], J[cj]
                if mid.startswith("pron"):
                    n = _unit(J[j] - J[pj])
                    c2 = J[pj] + 0.8 * (J[j] - J[pj])
                    vals.append((rigmath.section_area(V, body.tris, c, n, mask, 0.12),
                                 rigmath.section_area(V, body.tris, c2, n, mask, 0.12)))
                else:
                    # outer side of the joint (kneecap / point of the elbow): distance from the joint centre to the
                    # skin along the outer bisector; LBS collapse pulls it in. Straight limb: the same side.
                    dp, dc = _unit(c - a), _unit(b - c)
                    outer = dp - dc
                    if np.linalg.norm(outer) < 1e-3:
                        outer = np.array([0, 0, 1.0]) if j.startswith("knee") else np.array([0, 0, -1.0])
                    vals.append((rigmath.ray_hit(V, body.tris, c, outer, mask),))
                    vol.append(rigmath.joint_volume(V, body.tris, c, body.verts, rest_joints[j], mask))
                    sec.append(rigmath.section_area(V, body.tris, c, dp + dc, mask, 0.15))
            ratios = [p / r if r > 0 else 0.0 for p, r in zip(vals[0], vals[1])]
            res[kind] = {"ratio": round(min(ratios), 4),
                         "measure": "section" if mid.startswith("pron") else "outer radius"}
            if sec:
                res[kind]["bisector_section_ratio"] = round(sec[0] / sec[1], 4) if sec[1] else 0.0
                res[kind]["volume_ratio"] = round(vol[0] / vol[1], 4) if vol[1] else 0.0
        out[mid] = res
    return out


def penetrations(body, meshes, params=None):
    params = params or correctives.contact_params(body)
    checks = []
    for s in ("l", "r"):
        checks += [(f"calf_thigh_{s}", "squat", f"shin_{s}", f"thigh_{s}", "calf_thigh_mm"),
                   (f"hip_crease_{s}", "hipflex125", f"thigh_{s}", "torso", "hip_crease_mm"),
                   (f"armpit_{s}", "armsdown", f"upperarm_{s}", "torso", "armpit_mm"),
                   (f"calf_thigh_knee145_{s}", "knee145", f"shin_{s}", f"thigh_{s}", "hinge145_mm"),
                   (f"forearm_upperarm_elbow145_{s}", "elbow145", f"forearm_{s}", f"upperarm_{s}", "hinge145_mm")]
    out = {}
    for mid, pn, a, b, lim in checks:
        ai = np.nonzero(body.segs == a)[0]
        bi = np.nonzero(body.segs == b)[0]
        r = {}
        hinge = "knee" if a.startswith("shin") else "elbow" if a.startswith("forearm") else None
        for kind in KINDS:
            if hinge:
                # hinge checks look at the inner side only: around the joint centre and on its outer side the two
                # segments are one continuous limb (their labels split it), so a "shin" vertex at the front of the
                # knee next to the hamstrings is not a clash
                o, _, m, _ = correctives.hinge_frame(body.poses[pn]["joints"], hinge, a[-1])
                V = meshes[kind][pn]
                aa, bb = ai[(V[ai] - o) @ m > INNER_MIN], bi[(V[bi] - o) @ m > INNER_MIN]
            else:
                aa, bb = ai, bi
            V = meshes[kind][pn]
            J = body.poses[pn]["joints"]
            cert = correctives.certified(body, V, J, params)
            viol = correctives.contact_violation(body, V, J, params)
            plane_mm = round(max([v for k2, v in viol.items() if k2.endswith("_" + a[-1]) and
                                  k2.startswith({"knee": "knee", "elbow": "elbow"}.get(hinge, "armpit"))] or [0.0])
                             * 1e3, 2)
            if kind == "rt":
                aa = aa[~cert[aa]]
            mx, p99 = rigmath.penetration(meshes[kind][pn], body.tris, aa, bb, body.verts, max_gap=CONTACT_GAP)
            nn, _ = rigmath.penetration(meshes[kind][pn], body.tris, aa, bb, body.verts, max_gap=CONTACT_GAP,
                                        facing=False)
            r[kind] = {"max_mm": round(max(mx * 1e3, plane_mm if kind == "rt" else 0.0), 2),
                       "p99_mm": round(p99 * 1e3, 2), "nn_max_mm": round(nn * 1e3, 2), "plane_mm": plane_mm,
                       "certified_skipped": int(cert[ai].sum()) if kind == "rt" else 0}
        r["limit"] = lim
        out[mid] = r
    return out


def HIP_REACH(az, el):
    """Thigh directions a body reaches (sweep grid): flexion to 130 deg, abduction to 70, between them less, a
    little extension and adduction."""
    if az < 0:
        return el <= -40
    return el <= (40 if az >= 60 else 10 if az >= 30 else -20)


def _dir(az, el):
    a, e = np.radians(az), np.radians(el)
    return np.array([np.cos(e) * np.cos(a), np.sin(e), np.cos(e) * np.sin(a)])  # (out, up, forward)


def swing_sweep(body, shapes, drivers):
    """Off-key check of the swing correctives (M0 review #1), left side (the right is its mirror): every arm
    direction in 10/15 deg steps (and the thigh's), the runtime (LBS + weighted shapes, before contact) against the
    bake source (DQS of the diffused weights) over the joint's region. Gates: exact at every key (<= sweep_key_mm),
    never worse than plain LBS by more than sweep_worse_mm, and the shapes' speed along raises in 1 deg steps at
    most sweep_speed_x times the source's own (no pops). Reported, not gated: the max/p90 error left, which is the
    part of the DQS-LBS difference that a few keys can't hold (it was the same for v1)."""
    import poses as P
    import rig as R
    rest = {k: body.joints[i] for k, i in body.logical.items()}
    names = list(body.extra["deformation_joint_names"])
    out = {}
    for stem, mk, grid, raises in (
            ("arm", lambda d: P.arm_pose(rest, d, sides=("l",)),
             [(az, el) for el in range(-80, 91, 10) for az in range(-60, 181, 15) if not (az > 120 and el < -30)],
             (0, 45, 90, 135)),
            ("hip", lambda d: P.leg_pose(rest, d, sides=("l",)),
             [(az, el) for el in range(-90, 41, 10) for az in range(-30, 91, 15) if HIP_REACH(az, el)],
             (0, 90))):
        sw = correctives.smoothed_weights(body, stem)
        rw = correctives.region_weight(body, stem, "l")
        reg = rw > 0.01
        mine = [s for s in shapes if s["stem"] == stem and s["side"] == "l"]
        a_name, b_name = (correctives.GNM_NAME[x].format(s="left") for x in correctives.MID[stem])
        ia, ib = names.index(a_name), names.index(b_name)

        def at(G):
            M, J = R.deform_matrices(body, G)
            w = correctives.weights_at(drivers, J)
            Rm = correctives._slerp_half(M[ia, :, :3], M[ib, :, :3])
            lbs, Bm = rigmath.lbs(body.verts, body.widx, body.wval, M)
            S = sum(w[s["name"]] * (s["delta"] @ Rm.T) for s in mine if w.get(s["name"], 0) > 0)
            # the source as the shapes hold it: the DQS-LBS difference limited to the joint's region
            src = correctives.outer_relief(body, stem, "l", lbs, rigmath.dqs(body.verts, *sw, M), Bm)
            tgt = lbs + rw[:, None] * (src - lbs)
            return lbs, lbs + S, tgt, Rm

        err, worse = [], -1e9
        for az, el in grid:
            lbs, rt, tgt, _ = at(mk(_dir(az, el)))
            e = float(np.linalg.norm(rt - tgt, axis=1)[reg].max())
            e0 = float(np.linalg.norm(lbs - tgt, axis=1)[reg].max())
            err.append(e)
            worse = max(worse, e - e0)
        key_err = 0.0
        for s in mine:
            p = body.poses[s["key"]]
            G = {k: v for k, v in P.pose(s["key"], rest).items() if not k.endswith("_r")}
            lbs, rt, tgt, _ = at(G)
            key_err = max(key_err, float(np.linalg.norm(rt - tgt, axis=1)[reg].max()))
        speed, truth = 0.0, 0.0
        for az in raises:
            prev = None
            top = 80 if stem == "arm" else (40 if az >= 60 else -20)
            for el in np.arange(-80 if stem == "arm" else -90, top + 1, 1.0):
                lbs, rt, tgt, Rm = at(mk(_dir(az, el)))
                cur = ((rt - lbs) @ Rm)[reg], ((tgt - lbs) @ Rm)[reg]
                if prev is not None:
                    speed = max(speed, float(np.linalg.norm(cur[0] - prev[0], axis=1).max()))
                    truth = max(truth, float(np.linalg.norm(cur[1] - prev[1], axis=1).max()))
                prev = cur
        r = {"directions": len(grid), "max_mm": round(max(err) * 1e3, 2),
             "p90_mm": round(float(np.percentile(err, 90)) * 1e3, 2), "worse_than_lbs_mm": round(worse * 1e3, 2),
             "at_keys_mm": round(key_err * 1e3, 3), "speed_mm_per_deg": round(speed * 1e3, 3),
             "source_speed_mm_per_deg": round(truth * 1e3, 3)}
        r["ok"] = bool(r["worse_than_lbs_mm"] <= LIMITS["sweep_worse_mm"] and r["at_keys_mm"] <= LIMITS["sweep_key_mm"]
                       and speed <= LIMITS["sweep_speed_x"] * max(truth, 1e-4))
        out[stem] = r
    return out


def back_bulge(body, meshes, kind="rt"):
    """v4 (M2 UI critique #2, #5): how far the squat bottom's runtime surface stands out of plain LBS (along the LBS
    normal) behind the shoulders (within 15 cm of the shoulder joint, behind its frontal plane) and the hips (20 cm):
    v3 ballooned there (p95 arm 26-29 mm, hip 53-61 mm). {stem: {max_mm, p95_mm}}."""
    L = meshes["lbs"]["squat"]
    n = rigmath.vertex_normals(L, body.tris)
    d = ((meshes[kind]["squat"] - L) * n).sum(1)
    out = {}
    for stem, r in (("arm", 0.15), ("hip", 0.20)):
        m = np.zeros(len(L), bool)
        for sd in ("l", "r"):
            j = body.joints[body.logical[f"{stem}_{sd}"]]
            m |= (np.linalg.norm(body.verts - j, axis=1) < r) & (body.verts[:, 2] < j[2] - 0.01)
        out[stem] = {"max_mm": round(float(d[m].max()) * 1e3, 2), "p95_mm": round(float(np.percentile(d[m], 95)) * 1e3, 2)}
    return out


def run(body, outdir, parts=None):
    os.makedirs(outdir, exist_ok=True)
    targets, dm = correctives.bake_targets(body)
    shapes, drivers = correctives.build(body, targets)
    meshes = {k: {"rest": body.verts} for k in KINDS}
    weights = {}
    for n, p in body.poses.items():
        meshes["lbs"][n] = p["lbs"]
        meshes["dmc"][n] = correctives.contact(body, dm.apply(p["lbs"]), n, dm.sm)
        meshes["rt"][n], w = correctives.reconstruct(body, shapes, drivers, n)
        weights[n] = {k: round(v, 3) for k, v in w.items() if v > 0.001}
    cors = {}
    for s in shapes:
        d = np.linalg.norm(s["delta"], axis=1)
        nz = int((d > SPARSE_MM / 1e3).sum())
        cors[s["name"]] = {"verts": nz, "max_mm": round(float(d.max() * 1e3), 2), "bytes_est": nz * 10,
                           "source": correctives.KEYS[s["key"]][2]}
    correctives_info = cors
    sec = sections(body, meshes)
    pen = penetrations(body, meshes)

    sweep = swing_sweep(body, shapes, drivers)
    bulge = back_bulge(body, meshes)

    def passes(kind):
        ok = all(v[kind]["ratio"] >= LIMITS["section"] for v in sec.values())
        # v2 (M0 review #6): a collapse off the outer ray can't hide behind the outer radius
        ok &= all(v[kind].get("volume_ratio", 1.0) >= LIMITS["volume"] for v in sec.values())
        ok &= all(v[kind]["max_mm"] <= LIMITS[v["limit"]] for v in pen.values() if v["limit"])
        if kind == "rt":
            ok &= all(v["ok"] for v in sweep.values())
            ok &= all(bulge[k]["p95_mm"] <= LIMITS[f"back_bulge_{k}_p95_mm"] for k in bulge)
        return bool(ok)

    joints_dm = list(body.extra.get("deformation_joint_names") or body.joint_names)
    m = {
        "body": f"{body.source}-{body.sex}", "verts": int(len(body.verts)), "tris": int(len(body.tris)),
        "bones": len(joints_dm), "control_joints": len(body.joint_names),
        "twist_bones": [j for j in joints_dm if "twist" in j],
        "height_m": round(float(body.verts[:, 1].max() - body.verts[:, 1].min()), 3),
        "sections": sec, "penetration": pen, "swing_sweep": sweep, "squat_back_bulge": bulge, "correctives": correctives_info, "driver_weights": weights,
        "drivers": {f"{k[0]}_{k[1]}": v for k, v in drivers.items()},
        "corrective_bytes_est": int(sum(c["bytes_est"] for c in correctives_info.values())),
        "pass_lbs": passes("lbs"), "pass_dmc": passes("dmc"), "pass_rt": passes("rt"), "pass": passes(GATE),
        "gate_kind": GATE, "limits": LIMITS, "armsdown_deg": poses.ARMSDOWN_DEG,
        "prune_err_mm": body.extra.get("prune_err_mm"), "delta_mush_iterations": DM_ITER,
        "max_influences": body.extra.get("max_influences"), "fk_gap_mm": body.extra.get("fk_gap_mm"),
        "candidate": body.extra.get("candidate"),
    }
    json.dump(m, open(os.path.join(outdir, "metrics.json"), "w"), indent=1)
    write_shots(body, meshes, outdir, parts)
    return m


def write_obj(path, V, T, corner_uv=None):
    with open(path, "w") as f:
        f.write("".join(f"v {x:.5f} {y:.5f} {z:.5f}\n" for x, y, z in V))
        if corner_uv is not None and len(corner_uv):
            f.write("".join(f"vt {u:.6f} {v:.6f}\n" for u, v in corner_uv.reshape(-1, 2)))
            f.write("".join(f"f {a + 1}/{3 * t + 1} {b + 1}/{3 * t + 2} {c + 1}/{3 * t + 3}\n"
                            for t, (a, b, c) in enumerate(T)))
        else:
            f.write("".join(f"f {a + 1} {b + 1} {c + 1}\n" for a, b, c in T))


def write_shots(body, meshes, outdir, parts=None):
    """Meshes and cameras for the Blender look sheet (blender_sheet.py); v2: with the eyes and hair cards (parts.py),
    turned with the head bone like the app does."""
    sd = os.path.join(outdir, "shots")
    os.makedirs(sd, exist_ok=True)
    name = f"{body.source}-{body.sex}"
    dn = list(body.extra.get("deformation_joint_names") or body.joint_names)
    hd = dn.index(body.joint_names[body.logical["head"]])
    J0 = {k: body.joints[i] for k, i in body.logical.items()}
    H = float(body.verts[:, 1].max())

    def mesh(kind, pn):
        V = meshes[kind][pn].copy()
        V[:, 1] -= V[:, 1].min()  # stand on the floor
        f = f"{name}-{pn}-{kind}.obj"
        p = os.path.join(sd, f)
        if not os.path.exists(p):
            write_obj(p, V, body.tris, body.corner_uv)
            M = body.poses[pn]["M"][hd] if pn != "rest" else np.c_[np.eye(3), np.zeros(3)]
            floor = meshes[kind][pn][:, 1].min()
            if parts is not None:
                for part in ("eyes", "hair"):
                    P = parts[f"{part}_V"] @ M[:, :3].T + M[:, 3]
                    P[:, 1] -= floor
                    write_obj(p.replace(".obj", f"-{part}.obj"), P, parts[f"{part}_T"], parts[f"{part}_UV"])
            elif body.eyes_verts is not None:
                E = (np.asarray(body.poses[pn]["eyes"]) if pn != "rest" else body.eyes_verts).copy()
                E[:, 1] -= floor
                write_obj(p.replace(".obj", "-eyes.obj"), E, body.eyes_tris)
        return f, V

    shots = []

    def shot(sid, kind, pn, yaw, target, dist, lens=50, elev=0.0, label=""):
        f, V = mesh(kind, pn)
        shots.append({"id": sid, "mesh": f, "eyes": f.replace(".obj", "-eyes.obj") if body.eyes_verts is not None
                      else None, "hair": f.replace(".obj", "-hair.obj") if parts is not None else None, "yaw": yaw, "target": [float(x) for x in target], "dist": dist, "lens": lens,
                      "elev": elev, "label": label or sid})

    full = [0, H * 0.5, 0]
    for sid, yaw in (("front", 0), ("side", 90), ("back", 180), ("three_quarter", 35)):
        shot(sid, "lbs", "rest", yaw, full, 4.2, label=f"{sid} (rest)")
    # squat: whole body and knee close-ups, LBS vs baked correctives
    _, Vs = mesh("rt", "squat")
    knee = body.poses["squat"]["joints"]["knee_l"] - [0, meshes["rt"]["squat"][:, 1].min(), 0]
    shot("squat_3q", "rt", "squat", 35, [0, Vs[:, 1].max() * 0.45, 0.1], 3.6, label="squat bottom, correctives")
    shot("squat_side", "rt", "squat", 90, [0, Vs[:, 1].max() * 0.45, 0.1], 3.6, label="squat side, correctives")
    shot("knee_lbs", "lbs", "squat", 90, knee, 1.0, lens=60, label="knee, squat, plain LBS")
    shot("knee_dm", "rt", "squat", 90, knee, 1.0, lens=60, label="knee, squat, correctives")
    _, Vo = mesh("rt", "shflex170")
    sh = body.poses["shflex170"]["joints"]["arm_l"]
    shot("overhead", "rt", "shflex170", 20, [0, Vo[:, 1].max() * 0.5, 0], 4.6, label="overhead reach, correctives")
    shot("shoulder_lbs", "lbs", "shflex170", 60, sh, 0.9, lens=60, label="shoulder 170, plain LBS")
    shot("shoulder_dm", "rt", "shflex170", 60, sh, 0.9, lens=60, label="shoulder 170, correctives")
    shot("elbow_dm", "rt", "elbow145", 90, body.poses["elbow145"]["joints"]["elbow_l"], 0.8, lens=60,
         label="elbow 145, correctives")
    shot("pron_lbs", "lbs", "pron90", 0, body.poses["pron90"]["joints"]["wrist_l"], 0.7, lens=60,
         label="forearm 90 pronation, plain LBS")
    # close-ups at rest
    head = J0["head"] + np.array([0, 0.08, 0])
    shot("squat_front", "rt", "squat", 0, [0, Vs[:, 1].max() * 0.55, 0.1], 3.2, label="squat front, correctives")
    shot("face", "lbs", "rest", 30, head, 0.75, lens=70, label="face 3/4")
    shot("face_close", "lbs", "rest", 15, head + np.array([0, -0.02, 0.05]), 0.45, lens=70, label="face close")
    shot("head_side", "lbs", "rest", 90, head, 0.75, lens=70, label="head side")
    shot("head_back", "lbs", "rest", 160, head, 0.75, lens=70, label="head back 3/4")
    shot("face_front", "lbs", "rest", 0, head, 0.75, lens=70, label="face front")
    shot("hand", "lbs", "rest", 60, J0["wrist_l"] + (J0["wrist_l"] - J0["elbow_l"]) * 0.6, 0.6, lens=60,
         label="left hand")
    shot("feet", "lbs", "rest", 25, [0, 0.06, J0["toe_l"][2]], 1.0, lens=50, elev=20, label="feet")
    # v3: the clothes up close (about 3x the full-body framing), at rest and in the reach and squat poses
    chest = J0["spine3"] + np.array([0, 0.07, 0])
    shot("top_front", "lbs", "rest", 0, chest + [0, 0, 0.05], 1.2, lens=50, label="top front, close")
    shot("top_back", "lbs", "rest", 180, chest - [0, 0, 0.05], 1.2, lens=50, label="top back, close")
    shot("top_3q_back", "lbs", "rest", 135, chest, 1.2, lens=50, label="top back 3/4, close")
    shot("top_strap", "lbs", "rest", 30, J0["arm_l"] + [-0.06, 0.02, 0.02], 0.55, lens=60, label="shoulder strap, close")
    co = body.poses["shflex170"]["joints"]["spine3"] + np.array([0, 0.07, 0])
    shot("overhead_back", "rt", "shflex170", 160, co, 1.6, lens=50, label="overhead reach back, correctives")
    cs = body.poses["squat"]["joints"]["spine3"] - [0, meshes["rt"]["squat"][:, 1].min(), 0]
    shot("squat_back", "rt", "squat", 200, cs, 1.6, lens=50, label="squat back, correctives")
    # v4: the squat bottom from straight behind (shoulders, hips), and the face up close (eyes, lips, hairline)
    Js = {k: v - [0, meshes["rt"]["squat"][:, 1].min(), 0] for k, v in body.poses["squat"]["joints"].items()}
    shot("squat_back_sh", "rt", "squat", 180, 0.5 * (Js["arm_l"] + Js["arm_r"]) - [0, 0.04, 0], 0.95, lens=50,
         elev=10, label="squat back, shoulders, correctives")
    shot("squat_back_hip", "rt", "squat", 150, 0.5 * (Js["hip_l"] + Js["knee_l"]), 1.1, lens=50, elev=8,
         label="squat back 3/4, hips, correctives")
    hv = body.verts[body.segs == "head"]
    nose = hv[np.argmax(hv[:, 2])]
    shot("eyes_close", "lbs", "rest", 10, nose + [0, 0.035, -0.02], 0.22, lens=70, label="eyes, close")
    shot("lips_close", "lbs", "rest", 15, nose + [0, -0.035, -0.005], 0.2, lens=70, label="lips, close")
    shot("hairline", "lbs", "rest", 25, nose + [0, 0.085, -0.04], 0.3, lens=70, elev=-5, label="hairline, close")
    json.dump({"body": name, "shots": shots}, open(os.path.join(outdir, "shots.json"), "w"), indent=1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--parts", help="parts.npz (parts.py): eyes and hair cards in the look-sheet meshes")
    a = ap.parse_args()
    import rig
    body = body_io.load(a.body)
    rig.ensure_poses(body, poses.ALL_POSES)
    m = run(body, a.out, np.load(a.parts) if a.parts else None)
    print(json.dumps({k: m[k] for k in ("body", "verts", "tris", "bones", "pass_lbs", "pass_dmc", "pass_rt",
                                        "corrective_bytes_est", "prune_err_mm")}))
    for k, v in m["sections"].items():
        print(f"  {k:14s} " + "  ".join(f"{q} {v[q]['ratio']:.3f}" for q in KINDS))
    for k, v in m["penetration"].items():
        print(f"  {k:14s} " + "  ".join(f"{q} {v[q]['max_mm']:6.2f}" for q in KINDS) + " mm")


if __name__ == "__main__":
    main()
