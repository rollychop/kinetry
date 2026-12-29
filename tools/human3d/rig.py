"""GNM's deformation rig for any pose, from a body file alone (no GNM code): the same rule as the app's
Skeleton.kt (M1), checked here against GNM's own matrices on every stored pose (check_body).

deform_matrices(body, G_logical) -> (M (D, 3, 4) per deformation joint, posed logical joint positions)
G_logical: {logical joint: 3x3 global rotation} as poses.pose() gives; joints it doesn't name inherit their
parent's rotation. Twist rule (GNM's swing-twist helpers):
- no driver: the control joint's global rotation;
- driver = its own control (upper arm, thigh): G_parent * swing(L) * twist(L)^f, L = G_parent^T G;
- driver = another joint (elbow helpers <- hand, knee helpers <- foot): G_control * twist(L_driver)^f;
the twist about the control joint's rest axis toward its only child, quaternion w >= 0.
"""
import numpy as np

import rigmath


def _twist_angle(L, axis):
    r = rigmath.rotvec(L)
    ang = np.linalg.norm(r)
    if ang < 1e-12:
        return 0.0
    p = np.dot(r / ang, axis) * np.sin(ang / 2)
    return 2 * np.arctan2(p, np.cos(ang / 2))


def deform_matrices(body, G_logical, root=None):
    parents = np.asarray(body.parents)
    spec = {body.logical[k]: R for k, R in G_logical.items()}
    G = rigmath.fk_globals(parents, spec)
    M_ctrl, pos = rigmath.skin_matrices(parents, body.joints, G, root_offset=root)
    ex = body.extra
    D = len(ex["deformation_joint_names"])
    ctrl = ex["deformation_control_index"]
    tdi = ex["twist_driver_indices"]
    tfr = ex["twist_fractions"]
    M = np.zeros((D, 3, 4))
    axis_cache = {}

    def axis_of(c):
        if c not in axis_cache:
            kids = [j for j in range(len(parents)) if parents[j] == c]
            if len(kids) != 1:
                raise ValueError(f"twist joint {c} has {len(kids)} children")
            a = body.joints[kids[0]] - body.joints[c]
            axis_cache[c] = a / np.linalg.norm(a)
        return axis_cache[c]

    for d in range(D):
        c, drv, f = ctrl[d], tdi[d], tfr[d]
        if drv < 0:
            R = G[c]
        elif ctrl[drv] == c:
            p = parents[c]
            Gp = G[p] if p >= 0 else np.eye(3)
            L = Gp.T @ G[c]
            ax = axis_of(c)
            ta = _twist_angle(L, ax)
            R = Gp @ L @ rigmath.rodrigues(ax, (f - 1) * ta)
        else:
            cd = ctrl[drv]
            p = parents[cd]
            Gp = G[p] if p >= 0 else np.eye(3)
            ax = axis_of(c)
            ta = _twist_angle(Gp.T @ G[cd], ax)
            R = G[c] @ rigmath.rodrigues(ax, f * ta)
        M[d, :, :3] = R
        M[d, :, 3] = pos[c] - R @ body.joints[c]
    J = {k: pos[i] for k, i in body.logical.items()}
    return M, J


def check_body(body):
    """Max |M - GNM's M| over the stored poses (rotation, translation in m)."""
    import poses
    rest = {k: body.joints[i] for k, i in body.logical.items()}
    er, et = 0.0, 0.0
    for n, p in body.poses.items():
        if "M" not in p:
            continue
        M, _ = deform_matrices(body, poses.pose(n, rest))
        er = max(er, float(np.abs(M[:, :, :3] - p["M"][:, :, :3]).max()))
        et = max(et, float(np.abs(M[:, :, 3] - p["M"][:, :, 3]).max()))
    return er, et


def add_pose(body, name, G_logical):
    """Stores a pose computed by this rig (M, LBS mesh, logical joints) on the body, like gnm_body.py does
    with GNM's own forward pass; returns it."""
    M, J = deform_matrices(body, G_logical)
    lbs, Bm = rigmath.lbs(body.verts, body.widx, body.wval, M)
    p = {"lbs": lbs, "Bm": Bm, "M": M, "joints": J}
    if body.eyes_verts is not None and "head" in body.logical:
        h = body.logical["head"]
        d = list(body.extra["deformation_joint_names"]).index(body.joint_names[h]) \
            if body.joint_names[h] in body.extra["deformation_joint_names"] else h
        p["eyes"] = body.eyes_verts @ M[d, :, :3].T + M[d, :, 3]
    body.poses[name] = p
    return p


def ensure_poses(body, names):
    """Adds any of the named poses.pose() poses the body file lacks (an older body file)."""
    import poses
    rest = {k: body.joints[i] for k, i in body.logical.items()}
    for n in names:
        if n not in body.poses:
            add_pose(body, n, poses.pose(n, rest))
