"""Reference runtime for a .kmesh v3 (and v2) body: what the app's M1 skinning must reproduce (parity tests read this).

pose(km, M) -> posed vertices, for km = kmesh.read(...) and M = (bones, 3, 4) per-bone skinning matrices
(posed = M[b] @ [rest; 1], the same matrices as the .kfix fixtures):
1. LBS with the file's 4 u8 weights;
2. logical joints = each logical bone's matrix applied to its bind position;
3. each corrective shape: weight from its driver (hinge tent or swing RBF, kmesh.py), delta turned by the half-way
   rotation of its two frame bones, added. M1 rule: a hinge shape's parent frame is the deformation bone with the same
   control as frame A and the largest twist fraction (the parent segment's twist helper nearest the joint, e.g.
   left_leg_twist_3), so the shape turns with the skin it corrects when that segment is twisted (a squat's toe-out
   lost up to 18 % of the knee's outer radius with the control bone's frame); at the bake poses the helper has no
   twist, so nothing changes there;
4. the contact step (correctives.runtime_contact) on the contact segments, scaled by each vertex's contact weight, with
   the constants stored in the file; v3: the push is smoothed over the mesh's edges (smooth_rounds) and the step runs
   again (v2 files: one pass).
"""
import types

import numpy as np

import correctives
import kmesh
import rigmath


def _logical(km, M):
    J = {}
    for name, b in km["logical"]:
        p = np.asarray(km["bones"][b]["bind"], float)
        J[name] = M[b, :, :3] @ p + M[b, :, 3]
    return J


def hinge_parent_frame(km, c):
    """The runtime parent frame bone of a shape (see the module docstring)."""
    a = c["frame"][0]
    if c["kind"] != 0:
        return a
    ctl = km["bones"][a]["control"]
    best = a
    for i, b in enumerate(km["bones"]):
        if b["control"] == ctl and b["twist_fraction"] > km["bones"][best]["twist_fraction"]:
            best = i
    return best


def shape_weight(c, J):
    stem_side = c["driver"]
    stem, side = stem_side.rsplit("_", 1)
    stem = {v: k for k, v in correctives.JOINT.items()}[stem]
    v = correctives.driver_value(J, stem, side)
    if c["kind"] == 0:
        lo, key, hi = c["lo"], c["key"], c["hi"]
        if v <= key:
            x = (v - lo) / (key - lo) if key > lo else 1.0
        elif c["hold"]:
            x = 1.0
        else:
            x = 1 - (v - key) / (hi - key)
        return float(np.clip(x, 0, 1))
    ang = np.arccos(np.clip(c["samples"] @ v, -1, 1))
    if c["kind"] == 1:  # v2 file (human3d-v1)
        return float(np.clip(np.exp(-(ang / c["sigma"]) ** 2) @ c["coef"], 0, 1))
    a2 = ang * ang
    ph = np.exp(-(a2 - a2.min()) / (c["sigma"] ** 2))
    return float(np.clip((ph @ c["coef"]) / ph.sum(), 0, 1))


def check_constants(km, params):
    want = correctives.contact_constants(params)
    for k, v in km["contact"].items():
        if abs(v - want[k]) > 1e-5 * max(1.0, abs(want[k])):
            raise ValueError(f"contact constant {k}: file {v}, code {want[k]}")


def pose(km, M):
    M = np.asarray(M, float)
    w = km["weights"].astype(np.float64) / 255
    V, _ = rigmath.lbs(km["verts"], km["joints"].astype(int), w, M)
    J = _logical(km, M)
    for c in km["correctives"]:
        wt = shape_weight(c, J)
        if wt <= 0:
            continue
        a, b = hinge_parent_frame(km, c), c["frame"][1]
        R = correctives._slerp_half(M[a, :, :3], M[b, :, :3])
        V[c["verts"]] += wt * (c["delta"].astype(np.float64) * c["scale"]) @ R.T
    params = {"arm_radius": {"l": km["contact"]["arm_radius_l"], "r": km["contact"]["arm_radius_r"]},
              "contact_w": km["cweight"].astype(np.float64) / 255,
              "smooth_rounds": int(round(km["contact"]["smooth_rounds"])), "smooth_lambda": km["contact"]["smooth_lambda"]}
    if km["version"] >= 3:
        check_constants(km, params)
    body = types.SimpleNamespace(segs=np.array(kmesh.SEGMENTS, dtype=object)[km["segs"]].astype(str),
                                 tris=km["tris"].astype(np.int64))
    return correctives.runtime_contact(body, V, J, params)
