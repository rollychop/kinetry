"""Corrective shapes (R1): the bake, the pose drivers and the runtime reconstruction the R13 checks measure.

Bake source, every key (in each joint's mid frame, see MID): dual-quaternion skinning of the same joint matrices
with the skin weights diffused over the joint's region (smoothed_weights). DQS keeps the outer side of a bent hinge
at its rest radius (both bones turn about the joint centre, so the blended rotation does too) where LBS and delta
mush collapse it. DQS is only the bake source: the app skins with LBS + these shapes (R1), then the runtime contact
step (runtime_contact) flattens calf/thigh, forearm/upper arm, the hip crease and the armpit per pose.
Each shape is limited to its joint's region (segments next to the joint, smooth falloff with distance), so a shape
never moves the far body.

Drivers, computed from posed control-joint positions only (the app has the same):
- hinge (kind 0): the angle between the parent and child segment (0 = straight); tent ramps between the sorted
  sample angles (the bind pose's own angle, then each key's measured angle); the largest key holds at 1 beyond.
- swing (kind 2, v2): the segment's direction in its parent frame (hip: pelvis frame from hip_l - hip_r and
  spine1 - pelvis; shoulder: chest frame from clav_l - clav_r and neck - spine3), NORMALISED Gaussian RBF over the
  rest direction and the key directions: phi_i = exp(-(a_i^2 - a_min^2) / sigma^2) (a_i = angle to sample i; the
  a_min term cancels in the ratio and keeps the floats in range), weight_k = clamp(sum_i A_ik phi_i / sum_i phi_i,
  0, 1); A solves the normalised system, so it is exact at every sample (0 at rest) and far from every key it
  tends to the nearest sample's value instead of v1's unnormalised kernel sums (M0 review #1: v1 gave the arms-
  forward squat 87 % of the overhead shape). sigma per joint: the largest (0.01 steps, 0.20-0.60) with cond(Phi)
  <= RBF_COND_MAX and max |A| <= RBF_COEF_MAX. kind 1 (v1, unnormalised) is no longer written.
"""
import numpy as np

import poses
import rigmath

DM_ITER = 20
CONTACT_ROUNDS = 20
CONTACT_GAP = 0.06
RBF_COND_MAX = 5.0
RBF_COEF_MAX = 2.5

# key -> (driver, kind, source)
KEYS = {
    "knee90": ("knee", 0, "dqs"), "knee120": ("knee", 0, "dqs"), "knee145": ("knee", 0, "dqs"),
    "hipflex45": ("hip", 2, "dqs"), "hipflex90": ("hip", 2, "dqs"), "hipflex125": ("hip", 2, "dqs"),
    "hipabd45": ("hip", 2, "dqs"),
    "elbow90": ("elbow", 0, "dqs"), "elbow120": ("elbow", 0, "dqs"), "elbow145": ("elbow", 0, "dqs"),
    "shabd90": ("arm", 2, "dqs"), "shabd135": ("arm", 2, "dqs"), "shabd170": ("arm", 2, "dqs"),
    "shflex45": ("arm", 2, "dqs"), "shflex90": ("arm", 2, "dqs"), "shflex135": ("arm", 2, "dqs"),
    "shflex170": ("arm", 2, "dqs"), "shcross": ("arm", 2, "dqs"), "shpush": ("arm", 2, "dqs"),
}
CONTACT = {
    "squat": [("shin", "thigh"), ("thigh", "torso")], "knee145": [("shin", "thigh")], "knee120": [("shin", "thigh")], "knee90": [("shin", "thigh")],
    "hipflex125": [("thigh", "torso")], "hipflex90": [("thigh", "torso")], "armsdown": [("upperarm", "torso")],
    "elbow145": [("forearm", "upperarm")], "elbow120": [("forearm", "upperarm")], "elbow90": [("forearm", "upperarm")],
}
# region of each driver: segments (side-suffixed unless torso) and falloff radii (m) around the joint
REGION = {"knee": (("thigh", "shin", "foot"), 0.20, 0.30), "elbow": (("upperarm", "forearm", "hand"), 0.16, 0.24),
          "hip": (("thigh", "torso", "shin"), 0.20, 0.34), "arm": (("upperarm", "torso", "forearm"), 0.18, 0.30)}
JOINT = {"knee": "knee", "elbow": "elbow", "hip": "hip", "arm": "arm"}


# Each shape lives in the mid frame of its joint: halfway (slerp) between the parent and child segment rotations.
# A bind-space delta (inverse of the vertex's blended LBS matrix) blows up where LBS collapses (at 145 deg a 50/50
# vertex's blended 3x3 has determinant ~0.1, so its inverse scales the delta ~10x) and lands somewhere else at any
# other pose: plates of skin at a squat. The mid frame is a rotation, so the delta turns with the joint and keeps
# its length. The app adds R_mid(pose) * delta after skinning.
MID = {"knee": ("hip", "knee"), "elbow": ("arm", "elbow"), "hip": ("pelvis", "hip"), "arm": ("spine3", "arm")}
GNM_NAME = {"pelvis": "hips", "spine3": "spine_3", "hip": "{s}_leg", "knee": "{s}_knee", "arm": "{s}_arm",
            "elbow": "{s}_elbow"}


def _slerp_half(R0, R1):
    r = rigmath.rotvec(R0.T @ R1)
    return R0 @ rigmath.rodrigues(r, 0.5 * np.linalg.norm(r))


def joint_rotation(body, pose_name, logical, side):
    if pose_name == "rest":
        return np.eye(3)
    nm = GNM_NAME[logical].format(s="left" if side == "l" else "right")
    d = list(body.extra["deformation_joint_names"]).index(nm)
    return body.poses[pose_name]["M"][d, :, :3]


def mid_frame(body, pose_name, stem, side, runtime=False):
    """The shape frame. runtime=True: the app's rule (runtime.py): a hinge's parent frame is the parent segment's
    twist helper nearest the joint (largest twist fraction with the same control); the bake (runtime=False) poses
    have no twist there, so both give the same frame at every key."""
    a, b = MID[stem]
    ra = joint_rotation(body, pose_name, a, side)
    if runtime and stem in ("knee", "elbow") and pose_name != "rest":
        names = list(body.extra["deformation_joint_names"])
        ctrl = list(body.extra.get("deformation_control_index") or range(len(names)))
        frac = list(body.extra.get("twist_fractions") or [0.0] * len(names))
        d0 = names.index(GNM_NAME[a].format(s="left" if side == "l" else "right"))
        best = max((i for i in range(len(names)) if ctrl[i] == ctrl[d0]), key=lambda i: (frac[i], -i))
        ra = body.poses[pose_name]["M"][best, :, :3]
    return _slerp_half(ra, joint_rotation(body, pose_name, b, side))


def seg_idx(body, name, side):
    n = name if name == "torso" else f"{name}_{side}"
    return np.nonzero(body.segs == n)[0]


def contact(body, V, key, smoother, rounds=CONTACT_ROUNDS):
    for a, b in CONTACT.get(key, []):
        for side in ("l", "r"):
            V = rigmath.resolve_contact(V, body.tris, seg_idx(body, a, side), seg_idx(body, b, side), body.verts,
                                        smoother, rounds=rounds, max_gap=CONTACT_GAP)
    return V


def region_weight(body, stem, side):
    segs, r1, r2 = REGION[stem]
    names = [s if s == "torso" else f"{s}_{side}" for s in segs]
    m = np.isin(body.segs, names).astype(float)
    if "torso" in segs:
        sx = body.verts[:, 0] >= 0 if side == "l" else body.verts[:, 0] < 0
        m *= np.where(body.segs == "torso", sx, True)
    c = body.joints[body.logical[f"{JOINT[stem]}_{side}"]]
    d = np.linalg.norm(body.verts - c, axis=1)
    t = np.clip((d - r1) / (r2 - r1), 0, 1)
    return m * (1 - t * t * (3 - 2 * t))


HINGE_JOINTS = {"knee": ("hip_{s}", "knee_{s}", "ankle_{s}"), "elbow": ("arm_{s}", "elbow_{s}", "wrist_{s}"),
                "hip": ("spine1", "hip_{s}", "knee_{s}")}
# runtime hinge contact: (stem, parent segment, child segment)
HINGE_CONTACT = (("knee", "thigh", "shin"), ("elbow", "upperarm", "forearm"), ("hip", "torso", "thigh"))
HIP_TORSO_RADIUS = 0.25  # torso vertices of the hip crease: this side, within 25 cm of the hip joint
HIP_MID0, HIP_MID1, HIP_FADE = -0.01, 0.02, 0.05  # their soft edges (contact_idx)


def bend(J, stem, side):
    a, b, c = (x.format(s=side) for x in HINGE_JOINTS[stem])
    u, v = _unit(J[b] - J[a]), _unit(J[c] - J[b])
    return float(np.degrees(np.arccos(np.clip(np.dot(u, v), -1, 1))))


def hinge_frame(J, stem, side):
    """Joint centre, unit hinge axis n, inner bisector m and contact-plane normal k (child side positive)."""
    a, b, c = (x.format(s=side) for x in HINGE_JOINTS[stem])
    o = J[b]
    dp, dc = _unit(o - J[a]), _unit(J[c] - o)
    n = _unit(np.cross(dp, dc))
    m = _unit(dc - dp)
    return o, n, m, np.cross(m, n)


# ---------------------------------------------------------------------------------------------------------------
# Runtime contact (a per-vertex step after skinning; M1 puts it in the vertex shader with a few uniforms per joint).
# Linear ramps of baked contact shapes cannot follow contact between keys: a 145 deg knee key flattens the calf by
# up to 15 cm (heel to buttock), and 56 % of that at a 134 deg squat crushes a calf that is no longer touching. So
# contact is solved per pose instead, from posed joint positions only:
# - hinge (knee: calf/thigh, elbow: forearm/upper arm, hip: thigh/belly at the hip crease): the soft floor of
#   _soft_floor against the bend's bisector plane (hip: between spine1 -> hip and the thigh), faded in between 40
#   and 70 deg of bend (the bisector of a straight limb is undefined, and nothing touches there);
# - armpit (upper arm vs torso): a plane parallel to the upper arm, ARM_PLANE x the arm's radius from its axis on
#   the torso side; arm vertices past it and torso vertices past it the other way meet on it (soft floor), along
#   the arm from 15 % to 95 % of its length, torso vertices only within 1.5 arm radii of the arm's front-back
#   centre line, faded out as the arm lifts from 15 to 35 deg away from the side.
# Each vertex carries its contact segment (thigh/shin/upperarm/forearm per side, or torso) in the pack.
CONTACT_SOFT = 0.006  # the contact step leaves vertices further than this from its plane alone
CONTACT_MARGIN = 0.001
ARM_PLANE = 0.8
HINGE_IN0, HINGE_IN1 = 0.004, 0.025  # hinge contact fades in from 4 to 25 mm past the joint centre along the inner bisector


def _soft_floor(s, soft=CONTACT_SOFT, margin=CONTACT_MARGIN):
    """s' = s from soft on; below, margin + (soft - margin) exp((s - soft) / (soft - margin)): C1 at soft,
    monotonic (tissue compresses in order instead of folding over itself), always > margin, and vertices further
    than soft from the plane on their own side do not move at all."""
    a = soft - margin
    return np.where(s >= soft, s, margin + a * np.exp(np.minimum(s - soft, 0) / a))


def _smooth(x, a, b):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def arm_radius(body, side):
    J = {k: body.joints[i] for k, i in body.logical.items()}
    a = J[f"elbow_{side}"] - J[f"arm_{side}"]
    ax = a / np.linalg.norm(a)
    P = body.verts[body.segs == f"upperarm_{side}"] - J[f"arm_{side}"]
    t = P @ ax
    r = np.linalg.norm(P - np.outer(t, ax), axis=1)
    L = np.linalg.norm(a)
    return float(np.median(r[(t > 0.3 * L) & (t < 0.75 * L)]))


SEAM0, SEAM1 = 0.0, 0.015  # contact fades in over 1.5 cm away from a segment seam (rest pose)
CONTACT_SEGS = ("torso", "thigh_l", "thigh_r", "shin_l", "shin_r", "upperarm_l", "upperarm_r", "forearm_l",
                "forearm_r")


def seam_weight(verts, segs, chunk=2048):
    """Per-vertex contact weight in [0, 1]: 0 on a seam between two contact segments, 1 from SEAM1 away (rest-pose
    distance to the nearest vertex of another segment). The contact step pushes the two sides of a contact apart,
    and the segment labels split one continuous skin; without this, two neighbours with different labels at the
    groin or behind the knee are pushed ~9 mm apart in opposite directions (a visible tear on the seam)."""
    segs = np.asarray(segs).astype(str)
    w = np.ones(len(verts))
    c = np.isin(segs, CONTACT_SEGS)
    for sg in CONTACT_SEGS:
        a = np.nonzero(segs == sg)[0]
        b = np.nonzero(c & (segs != sg))[0]
        if not len(a) or not len(b):
            continue
        lo, hi = verts[a].min(0) - SEAM1, verts[a].max(0) + SEAM1
        b = b[np.all((verts[b] >= lo) & (verts[b] <= hi), axis=1)]
        if not len(b):
            continue
        d = np.full(len(a), np.inf)
        B = verts[b]
        for i in range(0, len(a), chunk):
            A = verts[a[i:i + chunk]]
            d[i:i + chunk] = np.sqrt(((A[:, None, :] - B[None]) ** 2).sum(-1).min(1))
        w[a] = _smooth(d, SEAM0, SEAM1)
    return w


LATERAL0, LATERAL1 = 0.02, 0.05  # lower torso: hip-crease contact fades out from 2 to 5 cm outside the hip joint


def contact_weight(body):
    """Per-vertex weight of the contact step: the seam fade times, for the lower torso (below spine1), a fade-out
    to the side of each hip joint. At hip flexion the lateral hip skin is one continuous surface that crosses the
    hip's bisector plane; without the fade the plane pulls those torso vertices 3 cm off their thigh neighbours.
    The belly and groin in front of the thigh, where the crease really presses, keep full weight."""
    w = seam_weight(body.verts, body.segs)
    J = {k: body.joints[i] for k, i in body.logical.items()}
    t = (body.segs == "torso") & (body.verts[:, 1] < J["spine1"][1])
    hx = 0.5 * (abs(J["hip_l"][0]) + abs(J["hip_r"][0]))
    lat = np.abs(body.verts[:, 0]) - hx
    w[t] *= 1 - _smooth(lat[t], LATERAL0, LATERAL1)
    return w


def contact_params(body):
    return {"arm_radius": {s: arm_radius(body, s) for s in ("l", "r")},
            "contact_w": contact_weight(body)}


def contact_constants(params):
    """The runtime contact step's numbers, in kmesh.CONTACT_FIELDS names (written into every .kmesh)."""
    return {"soft": CONTACT_SOFT, "margin": CONTACT_MARGIN, "arm_plane": ARM_PLANE,
            "hip_torso_radius": HIP_TORSO_RADIUS, "hinge_in0": HINGE_IN0, "hinge_in1": HINGE_IN1,
            "hinge_fade0_deg": 40.0, "hinge_fade1_deg": 70.0, "armpit_fade0_deg": 15.0, "armpit_fade1_deg": 35.0,
            "armpit_along0": 0.10, "armpit_along1": 0.20, "armpit_along2": 0.90, "armpit_along3": 1.0,
            "armpit_across0": 1.0, "armpit_across1": 1.5, "hip_mid0": HIP_MID0, "hip_mid1": HIP_MID1,
            "hip_fade": HIP_FADE, "seam0": SEAM0, "seam1": SEAM1, "lateral0": LATERAL0, "lateral1": LATERAL1,
            "arm_radius_l": params["arm_radius"]["l"], "arm_radius_r": params["arm_radius"]["r"],
            "smooth_rounds": float(CONTACT_SMOOTH_ROUNDS), "smooth_lambda": CONTACT_SMOOTH_LAMBDA}


def contact_idx(body, V, J, seg, side, o):
    """Vertices of a contact segment and a weight; the torso (hip crease) fades in across the body's midline (from
    1 cm on the other side to 2 cm on this side) and fades out from 20 to 25 cm from the hip joint. Soft edges: a
    hard cut moves two neighbouring vertices by very different amounts, which a decimated mesh cannot follow."""
    i = seg_idx(body, seg, side)
    if seg != "torso":
        return i, np.ones(len(i))
    x = _unit(J["hip_l"] - J["hip_r"]) * (1.0 if side == "l" else -1.0)
    P = V[i] - J["pelvis"]
    w = _smooth(P @ x, HIP_MID0, HIP_MID1) * (1 - _smooth(np.linalg.norm(V[i] - o, axis=1),
                                                            HIP_TORSO_RADIUS - HIP_FADE, HIP_TORSO_RADIUS))
    keep = w > 0
    return i[keep], w[keep]


CONTACT_SMOOTH_ROUNDS = 3   # v2: the contact push is smoothed over the mesh, then the step runs once more
CONTACT_SMOOTH_LAMBDA = 0.5


def smooth_push(D, tris, mask, rounds=CONTACT_SMOOTH_ROUNDS, lam=CONTACT_SMOOTH_LAMBDA):
    """Jacobi smoothing of a per-vertex displacement over the mesh's edges (uniform weights), on the vertices of
    mask only (their neighbours outside the mask count as 0 push). M0 review #3: the push jumps from 0 to ~2 cm
    across one edge where a thigh vertex sits on its own side of the plane and its shin neighbour is pushed (the
    label line behind the knee), which left a notch at the crease end."""
    e = rigmath.edges_of(tris)
    deg = np.zeros(len(D))
    np.add.at(deg, e[:, 0], 1)
    np.add.at(deg, e[:, 1], 1)
    deg = np.maximum(deg, 1)[:, None]
    m = mask[:, None]
    for _ in range(int(rounds)):
        acc = np.zeros_like(D)
        np.add.at(acc, e[:, 0], D[e[:, 1]])
        np.add.at(acc, e[:, 1], D[e[:, 0]])
        D = np.where(m, D + lam * (acc / deg - D), D)
    return D


def runtime_contact(body, V, J, params, rounds=None):
    """The runtime contact step on posed vertices V for posed logical joints J (v2): one pass, the push smoothed
    over the contact segments (smooth_push), then a second pass from the smoothed result, which takes back any
    vertex the smoothing left past a plane."""
    rounds = params.get("smooth_rounds", CONTACT_SMOOTH_ROUNDS) if rounds is None else rounds
    V1 = _contact_pass(body, V, J, params)
    if not rounds:
        return V1
    mask = np.isin(np.asarray(body.segs).astype(str), CONTACT_SEGS)
    D = smooth_push(V1 - V, body.tris, mask, rounds, params.get("smooth_lambda", CONTACT_SMOOTH_LAMBDA))
    return _contact_pass(body, V + D, J, params)


def _contact_pass(body, V, J, params):
    V = V.copy()
    for side in ("l", "r"):
        for stem, parent, child in HINGE_CONTACT:
            g = _smooth(bend(J, stem, side), 40, 70)
            if g <= 0:
                continue
            o, n, m, k = hinge_frame(J, stem, side)
            for seg, sign in ((child, 1.0), (parent, -1.0)):
                i, cw = contact_idx(body, V, J, seg, side, o)
                P = V[i] - o
                inner = _smooth(P @ m, HINGE_IN0, HINGE_IN1) * params["contact_w"][i] * cw
                s = (P @ k) * sign
                V[i] += ((_soft_floor(s) - s) * inner * g * sign)[:, None] * k
        # armpit
        sh, el = J[f"arm_{side}"], J[f"elbow_{side}"]
        L = np.linalg.norm(el - sh)
        ax = (el - sh) / L
        F = frame(J, "arm")                       # chest frame rows x, y, z
        down = -F[1]
        lift = np.degrees(np.arccos(np.clip(ax @ down, -1, 1)))
        g = 1 - _smooth(lift, 15, 35)
        if g <= 0:
            continue
        out = (1.0 if side == "l" else -1.0) * F[0]
        u = out - ax * (out @ ax)                 # from the torso toward the arm, perpendicular to the arm
        u /= np.linalg.norm(u)
        w_axis = np.cross(ax, u)                  # front-back across the arm
        R = params["arm_radius"][side]
        p0 = sh - u * ARM_PLANE * R
        for seg, sign in ((f"upperarm_{side}", 1.0), ("torso", -1.0)):
            i = np.nonzero(body.segs == seg)[0]
            P = V[i] - p0
            t = (V[i] - sh) @ ax
            along = _smooth(t, 0.10 * L, 0.20 * L) * (1 - _smooth(t, 0.90 * L, 1.0 * L))
            across = 1 - _smooth(np.abs(P @ w_axis), 1.0 * R, 1.5 * R) if sign < 0 else 1.0
            s = (P @ u) * sign
            V[i] += ((_soft_floor(s) - s) * along * across * g * params["contact_w"][i] * sign)[:, None] * u
    return V


def contact_zones(body, V, J, params):
    """Per contact zone (where the runtime step applies in full): {name: (vertex indices, signed distance to the
    zone's plane, positive on the vertex's own side)}."""
    out = {}
    for side in ("l", "r"):
        for stem, parent, child in HINGE_CONTACT:
            if _smooth(bend(J, stem, side), 40, 70) < 1:
                continue
            o, n, m, k = hinge_frame(J, stem, side)
            idx, sd = [], []
            for seg, sign in ((child, 1.0), (parent, -1.0)):
                i, cw = contact_idx(body, V, J, seg, side, o)
                P = V[i] - o
                z = (_smooth(P @ m, HINGE_IN0, HINGE_IN1) >= 0.999) & (params["contact_w"][i] >= 0.999) & (cw >= 0.999)
                idx.append(i[z])
                sd.append((P[z] @ k) * sign)
            out[f"{stem}_{side}"] = (np.concatenate(idx), np.concatenate(sd))
        sh, el = J[f"arm_{side}"], J[f"elbow_{side}"]
        L = np.linalg.norm(el - sh)
        ax = (el - sh) / L
        F = frame(J, "arm")
        if 1 - _smooth(np.degrees(np.arccos(np.clip(ax @ -F[1], -1, 1))), 15, 35) < 1:
            continue
        out_dir = (1.0 if side == "l" else -1.0) * F[0]
        u = out_dir - ax * (out_dir @ ax)
        u /= np.linalg.norm(u)
        w_axis = np.cross(ax, u)
        R = params["arm_radius"][side]
        p0 = sh - u * ARM_PLANE * R
        idx, sd = [], []
        for seg, sign in ((f"upperarm_{side}", 1.0), ("torso", -1.0)):
            i = np.nonzero(body.segs == seg)[0]
            P = V[i] - p0
            t = (V[i] - sh) @ ax
            z = (t >= 0.20 * L) & (t <= 0.90 * L) & (params["contact_w"][i] >= 0.999)
            if sign < 0:
                z &= np.abs(P @ w_axis) <= 1.0 * R
            idx.append(i[z])
            sd.append((P[z] @ u) * sign)
        out[f"armpit_{side}"] = (np.concatenate(idx), np.concatenate(sd))
    return out


def contact_violation(body, V, J, params):
    """Separating-plane check (metres): in each full-weight contact zone, how far a vertex sits past the plane onto
    the other part's side. Vertices of both parts on their own sides cannot overlap there."""
    return {k: float(np.maximum(0, -sd).max()) if len(sd) else 0.0
            for k, (_, sd) in contact_zones(body, V, J, params).items()}


def certified(body, V, J, params):
    """Vertices the separating plane clears (in a full-weight zone, on their own side): the nearest-vertex
    penetration test skips them, since a vertex on its own side of the plane cannot be inside the other part."""
    ok = np.zeros(len(V), bool)
    for i, sd in contact_zones(body, V, J, params).values():
        ok[i[sd >= 0]] = True
    return ok


def smoothed_weights(body, stem, iters=40):
    """Skin weights diffused over the joint's region (bake source only): a wider, rounder blend for DQS."""
    D = body.widx.max() + 1
    W = np.zeros((len(body.verts), D))
    np.add.at(W, (np.repeat(np.arange(len(W)), body.widx.shape[1]), body.widx.reshape(-1)), body.wval.reshape(-1))
    reg = np.maximum(region_weight(body, stem, "l"), region_weight(body, stem, "r"))[:, None]
    e = rigmath.edges_of(body.tris)
    deg = np.zeros(len(W))
    np.add.at(deg, e[:, 0], 1)
    np.add.at(deg, e[:, 1], 1)
    deg = np.maximum(deg, 1)[:, None]
    for _ in range(iters):
        t = np.zeros_like(W)
        np.add.at(t, e[:, 0], W[e[:, 1]])
        np.add.at(t, e[:, 1], W[e[:, 0]])
        W = W + 0.5 * reg * (t / deg - W)
    return rigmath.dense_to_sparse(W, k=8)


# v4 (M2 UI critique #2, #5): DQS keeps a bent joint's volume by pushing the outer side of the bend out, so at the
# squat bottom the swing keys (arms forward 135 deg, hips flexed 125 deg) ballooned the back of the shoulders into a
# "bat" outline from behind and merged glute, hamstring and calf into one ball. Behind the joint (the posterior
# shoulder and upper back; glute and back of the thigh) the swing bake source keeps only OUTER_KEEP of DQS's outward
# push along the surface normal; its inward and tangential parts, and everything in front of the joint (armpit, chest,
# groin, belly) are DQS as before. The side is fixed per vertex (rest position), not per pose: a per-direction
# "outer side of the bend" made the source itself jumpy between directions (sweep source speed 1.9 -> 3.8 mm/deg).
# The sweep gate compares the runtime with this same source.
OUTER_KEEP = {"arm": 0.15, "hip": 0.25}
OUTER_BAND = 0.04  # m: vertices this far behind the joint's frontal plane count fully as posterior


def outer_relief(body, stem, side, lbs, src, Bm):
    """The swing bake source with its outward push behind the joint cut to OUTER_KEEP (see above). lbs, src: posed
    LBS and DQS meshes; Bm: LBS's blended per-vertex 3x4 (rigmath.lbs)."""
    keep = OUTER_KEEP.get(stem)
    if keep is None:
        return src
    j0 = body.joints[body.logical[f"{stem}_{side}"]]
    back = _smooth(j0[2] - body.verts[:, 2], 0.0, OUTER_BAND)
    # the rest normals turned by the blended skin matrix: continuous in the pose (the posed surfaces' own normals flip
    # where a fold forms: on the female upper arm at 17 deg a vertex's cut jumped 25 mm in one degree)
    n = np.einsum("vab,vb->va", Bm[:, :, :3], rigmath.vertex_normals(body.verts, body.tris))
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
    dn = np.maximum(((src - lbs) * n).sum(1), 0.0)
    out = src - ((1 - keep) * back * dn)[:, None] * n
    if stem == "arm":
        out = top_relief(body, side, lbs, out)
    return out


# v5 (M2 UI recheck 1, item 2): from behind at the squat bottom (arms forward, chest leaning 40 deg: about 130 deg of
# flexion against the chest) the diffused-weight DQS still lifted the top of the shoulder as a whole: a trapezius
# hump with the neck sunk between the two, and high deltoid caps. Above the shoulder joint the arm keys' bake source
# now keeps only TOP_KEEP of DQS's offset from LBS (every component, not just the outward push): the trapezius side
# (medial of the joint, torso) and the deltoid cap (lateral, torso and upper arm). Below the joint and in front it is
# as v4.
TOP_KEEP = {"trap": 0.2, "cap": 0.25}
TOP_FROM = 0.03   # m below the joint where the cut starts ...
TOP_BAND = 0.05   # ... and over how far up it reaches fully


def top_relief(body, side, lbs, src):
    j0 = body.joints[body.logical[f"arm_{side}"]]
    V = body.verts
    up = _smooth(V[:, 1] - (j0[1] - TOP_FROM), 0.0, TOP_BAND)
    med = _smooth((j0[0] - V[:, 0]) * np.sign(j0[0]), -0.02, 0.03)   # 1 toward the neck, 0 out on the cap
    seg = np.asarray(body.segs).astype(str)
    cut_t, cut_c = 1 - TOP_KEEP["trap"], 1 - TOP_KEEP["cap"]
    w = up * np.where(seg == "torso", cut_t * med + cut_c * (1 - med), np.where(np.char.startswith(seg, "upperarm"), cut_c, 0.0))
    return src - w[:, None] * (src - lbs)


def bake_targets(body, dm=None):
    """{key: baked posed mesh} for the hinge keys (both sides posed; their regions never meet) and {(key, side):
    (baked mesh, LBS mesh)} for the swing keys, posed one side at a time (v2): the hip's region reaches the torso
    at the midline, where a both-legs pose mixes the other leg's diffused weights into this side's shape (36 mm at
    the groin for one leg raised)."""
    import poses as P
    import rig as R
    dm = dm or rigmath.DeltaMush(body.verts, body.tris, iterations=DM_ITER)
    rest = {k: body.joints[i] for k, i in body.logical.items()}
    out, sw = {}, {}
    for key, (stem, kind, src) in KEYS.items():
        if stem not in sw:
            sw[stem] = smoothed_weights(body, stem)
        if kind == 0:
            out[key] = rigmath.dqs(body.verts, *sw[stem], body.poses[key]["M"])
            continue
        for side in ("l", "r"):
            G = {k: v for k, v in P.pose(key, rest).items() if k.endswith("_" + side)}
            M, _ = R.deform_matrices(body, G)
            lbs, Bm = rigmath.lbs(body.verts, body.widx, body.wval, M)
            src = outer_relief(body, stem, side, lbs, rigmath.dqs(body.verts, *sw[stem], M), Bm)
            out[(key, side)] = (src, lbs)
    return out, dm


def _unit(v):
    return v / np.linalg.norm(v)


def frame(J, stem):
    if stem == "hip":
        x, y = J["hip_l"] - J["hip_r"], J["spine1"] - J["pelvis"]
    else:
        x, y = J["clav_l"] - J["clav_r"], J["neck"] - J["spine3"]
    x = _unit(x)
    z = _unit(np.cross(x, y))
    return np.stack([x, np.cross(z, x), z])  # rows: frame axes in world


def driver_value(J, stem, side):
    """Hinge angle (rad) or swing direction (3,) in the parent frame, from posed logical joint positions J."""
    if stem in ("knee", "elbow"):
        a, b, c = (("hip", "knee", "ankle") if stem == "knee" else ("arm", "elbow", "wrist"))
        u, v = _unit(J[f"{b}_{side}"] - J[f"{a}_{side}"]), _unit(J[f"{c}_{side}"] - J[f"{b}_{side}"])
        return float(np.arccos(np.clip(np.dot(u, v), -1, 1)))
    child = "knee" if stem == "hip" else "elbow"
    return frame(J, stem) @ _unit(J[f"{child}_{side}"] - J[f"{stem}_{side}"])


def _ang(a, b):
    return float(np.arccos(np.clip(np.dot(a, b), -1, 1)))


def rbf_system(S, sigma):
    """Normalised RBF matrix (rows sum to 1) over samples S at sigma."""
    n = len(S)
    Phi = np.array([[np.exp(-(_ang(S[i], S[j]) / sigma) ** 2) for j in range(n)] for i in range(n)])
    return Phi / Phi.sum(1, keepdims=True)


def pick_sigma(S, nkeys):
    """The largest sigma (radians, 0.01 steps from 0.60 down to 0.20) whose normalised system has cond <= RBF_COND_MAX
    and coefficients |A| <= RBF_COEF_MAX: as smooth as the samples allow without ringing."""
    T = np.vstack([np.zeros(nkeys), np.eye(nkeys)])
    for sig in np.round(np.arange(0.60, 0.199, -0.01), 2):
        Ph = rbf_system(S, sig)
        A = np.linalg.solve(Ph, T)
        if np.linalg.cond(Ph) <= RBF_COND_MAX and np.abs(A).max() <= RBF_COEF_MAX:
            return float(sig), A, float(np.linalg.cond(Ph))
    raise ValueError("no sigma meets the RBF limits")


def build_drivers(body):
    """Per (stem, side): samples and interpolation data. Samples are the rest value then the keys in KEYS order."""
    rest = {k: body.joints[i] for k, i in body.logical.items()}
    drv = {}
    for stem in ("knee", "elbow", "hip", "arm"):
        keys = [k for k, v in KEYS.items() if v[0] == stem]
        for side in ("l", "r"):
            if stem in ("knee", "elbow"):
                samples = [driver_value(rest, stem, side)] + [driver_value(body.poses[k]["joints"], stem, side)
                                                              for k in keys]
                drv[(stem, side)] = {"kind": 0, "keys": keys, "samples": samples}
            else:
                S = [driver_value(rest, stem, side)] + [driver_value(body.poses[k]["joints"], stem, side) for k in keys]
                sig, A, cond = pick_sigma(S, len(keys))
                drv[(stem, side)] = {"kind": 2, "keys": keys, "samples": [s.tolist() for s in S], "A": A.tolist(),
                                     "sigma": sig, "cond": cond, "coef_max": float(np.abs(A).max())}
    return drv


def rbf_phi(samples, sigma, value):
    """Normalised kernel values (sum 1) at a direction: exp(-(a_i^2 - a_min^2)/sigma^2) / sum."""
    a = np.arccos(np.clip(np.asarray(samples) @ value, -1, 1))
    ph = np.exp(-(a * a - (a * a).min()) / (sigma * sigma))
    return ph / ph.sum()


def driver_weights(d, value):
    """{key: weight} for one driver at a driver value."""
    if d["kind"] == 0:
        s = d["samples"]
        order = np.argsort(s[1:]) + 1
        ang = [s[0]] + [s[i] for i in order]
        names = [d["keys"][i - 1] for i in order]
        w = {}
        for i, k in enumerate(names, start=1):
            lo, key = ang[i - 1], ang[i]
            hi = ang[i + 1] if i + 1 < len(ang) else None
            if value <= key:
                x = (value - lo) / (key - lo) if key > lo else 1.0
            elif hi is None:
                x = 1.0
            else:
                x = 1 - (value - key) / (hi - key)
            w[k] = float(np.clip(x, 0, 1))
        return w
    ww = rbf_phi(d["samples"], d["sigma"], value) @ np.asarray(d["A"])
    return {k: float(np.clip(x, 0, 1)) for k, x in zip(d["keys"], ww)}


def build(body, targets):
    """Shapes [{name, stem, side, key, delta (V,3) bind space}] and the drivers."""
    shapes = []
    for key, (stem, kind, _) in KEYS.items():
        p = body.poses[key]
        for side in ("l", "r"):
            if kind == 0:
                d = targets[key] - p["lbs"]
            else:
                tgt, lbs = targets[(key, side)]
                d = tgt - lbs
            R = mid_frame(body, key, stem, side)
            shapes.append({"name": f"{key}_{side}", "stem": stem, "side": side, "key": key, "kind": kind,
                           "delta": (d @ R) * region_weight(body, stem, side)[:, None]})  # R^T d, row-wise
    return shapes, build_drivers(body)


def weights_at(drivers, J):
    out = {}
    for (stem, side), d in drivers.items():
        for k, w in driver_weights(d, driver_value(J, stem, side)).items():
            out[f"{k}_{side}"] = w
    return out


def reconstruct(body, shapes, drivers, pose_name, params=None):
    """What the app shows: LBS, plus each weighted shape turned by its joint's mid frame, then the runtime contact
    step."""
    J = body.poses[pose_name]["joints"] if pose_name != "rest" else \
        {k: body.joints[i] for k, i in body.logical.items()}
    w = weights_at(drivers, J)
    V = (body.poses[pose_name]["lbs"] if pose_name != "rest" else body.verts).copy()
    frames = {}
    for s in shapes:
        if w.get(s["name"], 0) > 0:
            f = (s["stem"], s["side"])
            if f not in frames:
                frames[f] = mid_frame(body, pose_name, *f, runtime=True)
            V += w[s["name"]] * (s["delta"] @ frames[f].T)
    return runtime_contact(body, V, J, params or contact_params(body)), w
