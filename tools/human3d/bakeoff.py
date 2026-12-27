"""M0a bake-off: corrective bake (delta mush) + the R13 deformation metrics on a body file, plus the look-sheet meshes.

python3 -I bakeoff.py --body body-gnm-f.npz --out work/gnm-f   ->  metrics.json, shots/*.obj, shots.json

Metrics (R13), each for plain LBS and for LBS + baked correctives (delta mush, the R1 bake):
- section ratios: knee 145, elbow 145 (bisector plane through the joint) and forearm 90 pronation (planes at the
  wrist and at 80 % along the forearm) vs the straight limb; limit >= 0.85;
- penetration: calf into thigh at squat bottom (<= 5 mm), thigh into torso at hip flexion 125 (hip crease,
  <= 3 mm), upper arm into torso with arms down (armpit, <= 3 mm). Nearest-vertex test against the other part's
  posed normals; pairs closer than 8 cm at rest are neighbours across the joint and are skipped.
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

LIMITS = {"section": 0.85, "calf_thigh_mm": 5.0, "hip_crease_mm": 3.0, "armpit_mm": 3.0}
DM_ITER = 20
CONTACT_ROUNDS = 20
CONTACT_GAP = 0.06  # also the penetration metric's search radius (a 3 cm radius saturated at ~29 mm)
SPARSE_MM = 0.5


def _unit(v):
    return v / np.linalg.norm(v)


KINDS = ("lbs", "dm", "dmc")
CONTACT = {
    "squat": [("shin", "thigh"), ("thigh", "torso")], "knee145": [("shin", "thigh")], "knee90": [("shin", "thigh")],
    "hipflex125": [("thigh", "torso")], "hipflex90": [("thigh", "torso")], "armsdown": [("upperarm", "torso")],
    "elbow145": [("forearm", "upperarm")], "elbow90": [("forearm", "upperarm")],
}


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


def penetrations(body, meshes):
    checks = []
    for s in ("l", "r"):
        checks += [(f"calf_thigh_{s}", "squat", f"shin_{s}", f"thigh_{s}", "calf_thigh_mm"),
                   (f"hip_crease_{s}", "hipflex125", f"thigh_{s}", "torso", "hip_crease_mm"),
                   (f"armpit_{s}", "armsdown", f"upperarm_{s}", "torso", "armpit_mm")]
    out = {}
    for mid, pn, a, b, lim in checks:
        ai = np.nonzero(body.segs == a)[0]
        bi = np.nonzero(body.segs == b)[0]
        r = {}
        for kind in KINDS:
            mx, p99 = rigmath.penetration(meshes[kind][pn], body.tris, ai, bi, body.verts, max_gap=CONTACT_GAP)
            r[kind] = {"max_mm": round(mx * 1e3, 2), "p99_mm": round(p99 * 1e3, 2)}
        r["limit"] = lim
        out[mid] = r
    return out


def run(body, outdir):
    os.makedirs(outdir, exist_ok=True)
    dm = rigmath.DeltaMush(body.verts, body.tris, iterations=DM_ITER)
    meshes = {k: {"rest": body.verts} for k in KINDS}
    correctives = {}
    for n, p in body.poses.items():
        meshes["lbs"][n] = p["lbs"]
        d = dm.apply(p["lbs"])
        meshes["dm"][n] = d
        dc = d
        for a, b in CONTACT.get(n, []):
            for side in ("l", "r"):
                dc = rigmath.resolve_contact(dc, body.tris, _seg_idx(body, a, side), _seg_idx(body, b, side),
                                             body.verts, dm.sm, rounds=CONTACT_ROUNDS, max_gap=CONTACT_GAP)
        meshes["dmc"][n] = dc
        if n in poses.CORRECTIVE_KEYS:
            c = rigmath.corrective_bind_space(dc, p["lbs"], p["Bm"])
            nz = int((np.linalg.norm(c, axis=1) > SPARSE_MM / 1e3).sum())
            correctives[n] = {"verts": nz, "max_mm": round(float(np.linalg.norm(c, axis=1).max() * 1e3), 2),
                              "bytes_est": nz * 10}
    sec = sections(body, meshes)
    pen = penetrations(body, meshes)

    def passes(kind):
        ok = all(v[kind]["ratio"] >= LIMITS["section"] for v in sec.values())
        ok &= all(v[kind]["max_mm"] <= LIMITS[v["limit"]] for v in pen.values())
        return bool(ok)

    joints_dm = list(body.extra.get("deformation_joint_names") or body.joint_names)
    m = {
        "body": f"{body.source}-{body.sex}", "verts": int(len(body.verts)), "tris": int(len(body.tris)),
        "bones": len(joints_dm), "control_joints": len(body.joint_names),
        "twist_bones": [j for j in joints_dm if "twist" in j],
        "height_m": round(float(body.verts[:, 1].max() - body.verts[:, 1].min()), 3),
        "sections": sec, "penetration": pen, "correctives": correctives,
        "corrective_bytes_est": int(sum(c["bytes_est"] for c in correctives.values())),
        "pass_lbs": passes("lbs"), "pass_dm": passes("dm"), "pass_dmc": passes("dmc"), "limits": LIMITS,
        "prune_err_mm": body.extra.get("prune_err_mm"), "delta_mush_iterations": DM_ITER,
        "max_influences": body.extra.get("max_influences"), "fk_gap_mm": body.extra.get("fk_gap_mm"),
        "candidate": body.extra.get("candidate"),
    }
    json.dump(m, open(os.path.join(outdir, "metrics.json"), "w"), indent=1)
    write_shots(body, meshes, outdir)
    return m


def write_obj(path, V, T):
    with open(path, "w") as f:
        f.write("".join(f"v {x:.5f} {y:.5f} {z:.5f}\n" for x, y, z in V))
        f.write("".join(f"f {a + 1} {b + 1} {c + 1}\n" for a, b, c in T))


def write_shots(body, meshes, outdir):
    """Meshes and cameras for the Blender look sheet (blender_sheet.py)."""
    sd = os.path.join(outdir, "shots")
    os.makedirs(sd, exist_ok=True)
    name = f"{body.source}-{body.sex}"
    J0 = {k: body.joints[i] for k, i in body.logical.items()}
    H = float(body.verts[:, 1].max())

    def mesh(kind, pn):
        V = meshes[kind][pn].copy()
        V[:, 1] -= V[:, 1].min()  # stand on the floor
        f = f"{name}-{pn}-{kind}.obj"
        p = os.path.join(sd, f)
        if not os.path.exists(p):
            write_obj(p, V, body.tris)
            if body.eyes_verts is not None:
                E = (np.asarray(body.poses[pn]["eyes"]) if pn != "rest" else body.eyes_verts).copy()
                E[:, 1] -= meshes[kind][pn][:, 1].min()
                write_obj(p.replace(".obj", "-eyes.obj"), E, body.eyes_tris)
        return f, V

    shots = []

    def shot(sid, kind, pn, yaw, target, dist, lens=50, elev=0.0, label=""):
        f, V = mesh(kind, pn)
        shots.append({"id": sid, "mesh": f, "eyes": f.replace(".obj", "-eyes.obj") if body.eyes_verts is not None
                      else None, "yaw": yaw, "target": [float(x) for x in target], "dist": dist, "lens": lens,
                      "elev": elev, "label": label or sid})

    full = [0, H * 0.5, 0]
    for sid, yaw in (("front", 0), ("side", 90), ("back", 180), ("three_quarter", 35)):
        shot(sid, "lbs", "rest", yaw, full, 4.2, label=f"{sid} (rest)")
    # squat: whole body and knee close-ups, LBS vs baked correctives
    _, Vs = mesh("dmc", "squat")
    knee = body.poses["squat"]["joints"]["knee_l"] - [0, meshes["dmc"]["squat"][:, 1].min(), 0]
    shot("squat_3q", "dmc", "squat", 35, [0, Vs[:, 1].max() * 0.45, 0.1], 3.6, label="squat bottom, correctives")
    shot("squat_side", "dmc", "squat", 90, [0, Vs[:, 1].max() * 0.45, 0.1], 3.6, label="squat side, correctives")
    shot("knee_lbs", "lbs", "squat", 90, knee, 1.0, lens=60, label="knee, squat, plain LBS")
    shot("knee_dm", "dmc", "squat", 90, knee, 1.0, lens=60, label="knee, squat, correctives")
    _, Vo = mesh("dmc", "shflex170")
    sh = body.poses["shflex170"]["joints"]["arm_l"]
    shot("overhead", "dmc", "shflex170", 20, [0, Vo[:, 1].max() * 0.5, 0], 4.6, label="overhead reach, correctives")
    shot("shoulder_lbs", "lbs", "shflex170", 60, sh, 0.9, lens=60, label="shoulder 170, plain LBS")
    shot("shoulder_dm", "dmc", "shflex170", 60, sh, 0.9, lens=60, label="shoulder 170, correctives")
    shot("elbow_dm", "dmc", "elbow145", 90, body.poses["elbow145"]["joints"]["elbow_l"], 0.8, lens=60,
         label="elbow 145, correctives")
    shot("pron_lbs", "lbs", "pron90", 0, body.poses["pron90"]["joints"]["wrist_l"], 0.7, lens=60,
         label="forearm 90 pronation, plain LBS")
    # close-ups at rest
    head = J0["head"] + np.array([0, 0.08, 0])
    shot("face", "lbs", "rest", 30, head, 0.75, lens=70, label="face 3/4")
    shot("face_front", "lbs", "rest", 0, head, 0.75, lens=70, label="face front")
    shot("hand", "lbs", "rest", 60, J0["wrist_l"] + (J0["wrist_l"] - J0["elbow_l"]) * 0.6, 0.6, lens=60,
         label="left hand")
    shot("feet", "lbs", "rest", 25, [0, 0.06, J0["toe_l"][2]], 1.0, lens=50, elev=20, label="feet")
    json.dump({"body": name, "shots": shots}, open(os.path.join(outdir, "shots.json"), "w"), indent=1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--body", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    m = run(body_io.load(a.body), a.out)
    print(json.dumps({k: m[k] for k in ("body", "verts", "tris", "bones", "pass_lbs", "pass_dm", "pass_dmc",
                                        "corrective_bytes_est", "prune_err_mm")}))
    for k, v in m["sections"].items():
        print(f"  {k:14s} " + "  ".join(f"{q} {v[q]['ratio']:.3f}" for q in KINDS))
    for k, v in m["penetration"].items():
        print(f"  {k:14s} " + "  ".join(f"{q} {v[q]['max_mm']:6.2f}" for q in KINDS) + " mm")


if __name__ == "__main__":
    main()
