"""The app's Skeleton.kt in numpy: bone matrices of a .kmesh body for a pose of the 22 logical joints.

pose(km, G) -> (M (bones, 3, 4), logical joint positions {name: (3,)}) for G = {logical joint: 3x3 global rotation}
as poses.pose() gives (joints it doesn't name turn with their parent), and an optional root translation. Same twist
rule as rig.deform_matrices and Skeleton.kt (checked against the packs' .kfix matrices in the tests).
"""
import numpy as np

import poses
import rigmath


def _twist_angle(L, axis):
    r = rigmath.rotvec(L)
    a = np.linalg.norm(r)
    if a < 1e-12:
        return 0.0
    p = np.dot(r / a, axis) * np.sin(a / 2)
    return 2 * np.arctan2(p, np.cos(a / 2))


def pose(km, G, root=None):
    bones = km["bones"]
    nb = len(bones)
    log_bone = dict(km["logical"])
    bone_log = {b: n for n, b in km["logical"]}
    bind = np.array([b["bind"] for b in bones], float)
    is_ctl = [b["control"] == i for i, b in enumerate(bones)]
    g = [None] * nb
    p = np.zeros((nb, 3))
    for b in range(nb):
        if not is_ctl[b]:
            continue
        par = bones[b]["parent"]
        n = bone_log.get(b)
        if n is not None and n in G:
            g[b] = np.asarray(G[n], float)
        elif par < 0:
            g[b] = np.eye(3)
        else:
            g[b] = g[bones[par]["control"]]
        if par < 0:
            p[b] = bind[b] + (np.zeros(3) if root is None else root)
        else:
            pc = bones[par]["control"]
            p[b] = p[pc] + g[pc] @ (bind[b] - bind[pc])
    axis = {}
    for b, bone in enumerate(bones):
        if bone["twist_driver"] < 0:
            continue
        c = bone["control"]
        kids = [k for k in range(nb) if is_ctl[k] and bones[k]["parent"] == c]
        if len(kids) != 1:
            raise ValueError(f"twist bone {bone['name']}: {len(kids)} child joints")
        a = bind[kids[0]] - bind[c]
        axis[c] = a / np.linalg.norm(a)
    M = np.zeros((nb, 3, 4))
    for b, bone in enumerate(bones):
        c, d, f = bone["control"], bone["twist_driver"], bone["twist_fraction"]
        if d < 0:
            R = g[c]
        elif d == c:
            par = bones[c]["parent"]
            Gp = g[bones[par]["control"]] if par >= 0 else np.eye(3)
            L = Gp.T @ g[c]
            ta = _twist_angle(L, axis[c])
            R = Gp @ L @ rigmath.rodrigues(axis[c], (f - 1) * ta)
        else:
            dp = bones[d]["parent"]
            Gp = g[bones[dp]["control"]] if dp >= 0 else np.eye(3)
            ta = _twist_angle(Gp.T @ g[d], axis[c])
            R = g[c] @ rigmath.rodrigues(axis[c], f * ta)
        M[b, :, :3] = R
        M[b, :, 3] = p[c] - R @ bind[c]
    J = {n: p[b] for n, b in log_bone.items()}
    return M, J


def rest_joints(km):
    return {n: np.array(km["bones"][b]["bind"], float) for n, b in km["logical"]}


def named_pose(km, name):
    """poses.pose(name) on this body (the bake keys and metric poses)."""
    return pose(km, poses.pose(name, rest_joints(km)))
