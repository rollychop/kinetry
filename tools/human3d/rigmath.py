"""Pure-NumPy rig maths shared by the 3D human pipeline (no Blender, no SciPy).

Conventions (both bodies are brought into this frame by their exporters):
- metres, +Y up, the body faces +Z, the character's left is +X, feet on y = 0;
- a pose is a dict {segment joint index: 3x3 GLOBAL rotation (rest world -> posed world)};
  joints not named inherit their parent's global rotation (rigid);
- LBS: posed joint position p_j = p_parent + G_parent (rest_j - rest_parent), and the skinning matrix of joint j is
  [G_j | p_j - G_j rest_j]. This is the same "world-aligned" convention GNM uses for its control joints.
"""
import numpy as np


def rodrigues(axis, angle):
    a = np.asarray(axis, dtype=np.float64)
    n = np.linalg.norm(a)
    if n < 1e-12 or abs(angle) < 1e-12:
        return np.eye(3)
    k = a / n
    K = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
    return np.eye(3) + np.sin(angle) * K + (1 - np.cos(angle)) * (K @ K)


def swing(u, v):
    """Smallest rotation taking direction u onto direction v."""
    u = np.asarray(u, float) / np.linalg.norm(u)
    v = np.asarray(v, float) / np.linalg.norm(v)
    c = float(np.clip(np.dot(u, v), -1.0, 1.0))
    axis = np.cross(u, v)
    if np.linalg.norm(axis) < 1e-9:
        if c > 0:
            return np.eye(3)
        # 180 degrees: any axis perpendicular to u
        p = np.array([1.0, 0, 0]) if abs(u[0]) < 0.9 else np.array([0, 1.0, 0])
        return rodrigues(np.cross(u, p), np.pi)
    return rodrigues(axis, np.arccos(c))


def rotvec(R):
    """3x3 rotation -> axis-angle vector."""
    R = np.asarray(R, float)
    c = np.clip((np.trace(R) - 1) / 2, -1.0, 1.0)
    ang = np.arccos(c)
    if ang < 1e-9:
        return np.zeros(3)
    if np.pi - ang < 1e-6:
        # near 180: axis from the symmetric part
        A = (R + np.eye(3)) / 2
        i = int(np.argmax(np.diag(A)))
        axis = A[:, i] / np.sqrt(max(A[i, i], 1e-12))
        return axis * ang
    axis = np.array([R[2, 1] - R[1, 2], R[0, 2] - R[2, 0], R[1, 0] - R[0, 1]]) / (2 * np.sin(ang))
    return axis * ang


def fk_globals(parents, pose):
    """Fill every joint's global rotation: named joints use the pose, others inherit from the parent."""
    J = len(parents)
    G = [None] * J
    for j in range(J):  # parents come before children
        if j in pose:
            G[j] = np.asarray(pose[j], float)
        elif parents[j] < 0:
            G[j] = np.eye(3)
        else:
            G[j] = G[parents[j]]
    return G


def locals_from_globals(parents, G):
    """Local rotations (world-aligned axes) L_j = G_parent^T G_j."""
    out = []
    for j, p in enumerate(parents):
        out.append(G[j] if p < 0 else G[p].T @ G[j])
    return out


def skin_matrices(parents, rest, G, root_offset=None):
    """Per-joint 3x4 skinning matrices for global rotations G (list of 3x3)."""
    J = len(parents)
    pos = np.zeros((J, 3))
    M = np.zeros((J, 3, 4))
    for j in range(J):
        p = parents[j]
        if p < 0:
            pos[j] = rest[j] + (root_offset if root_offset is not None else 0)
        else:
            pos[j] = pos[p] + G[p] @ (rest[j] - rest[p])
        M[j, :, :3] = G[j]
        M[j, :, 3] = pos[j] - G[j] @ rest[j]
    return M, pos


def lbs(verts, weights_idx, weights_val, M):
    """Sparse LBS. weights_idx/val: (V, K). Returns posed verts and per-vertex blended 3x4."""
    Bm = np.einsum("vk,vkab->vab", weights_val, M[weights_idx])
    posed = np.einsum("vab,vb->va", Bm[:, :, :3], verts) + Bm[:, :, 3]
    return posed, Bm


def dense_to_sparse(W, k=8, eps=1e-6):
    """Dense (V, J) weights -> top-k index/value arrays, renormalised."""
    idx = np.argsort(-W, axis=1)[:, :k]
    val = np.take_along_axis(W, idx, axis=1)
    val = np.where(val > eps, val, 0.0)
    s = val.sum(axis=1, keepdims=True)
    s[s == 0] = 1
    return idx.astype(np.int32), (val / s).astype(np.float64)


def prune_weights(idx, val, k=4):
    order = np.argsort(-val, axis=1)[:, :k]
    i = np.take_along_axis(idx, order, axis=1)
    v = np.take_along_axis(val, order, axis=1)
    s = v.sum(axis=1, keepdims=True)
    s[s == 0] = 1
    return i, v / s


# ---------------------------------------------------------------------------------------------------------------
# Mesh helpers


def edges_of(tris):
    e = np.concatenate([tris[:, [0, 1]], tris[:, [1, 2]], tris[:, [2, 0]]])
    e = np.sort(e, axis=1)
    return np.unique(e, axis=0)


def vertex_normals(verts, tris):
    v0, v1, v2 = verts[tris[:, 0]], verts[tris[:, 1]], verts[tris[:, 2]]
    fn = np.cross(v1 - v0, v2 - v0)
    n = np.zeros_like(verts)
    for c in range(3):
        np.add.at(n, tris[:, c], fn)
    ln = np.linalg.norm(n, axis=1, keepdims=True)
    ln[ln == 0] = 1
    return n / ln


class Smoother:
    """Uniform Laplacian smoothing (the 'Simple' mode of Blender's Corrective Smooth)."""

    def __init__(self, n_verts, tris, iterations=20, factor=0.5):
        self.e = edges_of(tris)
        self.n = n_verts
        deg = np.zeros(n_verts)
        np.add.at(deg, self.e[:, 0], 1)
        np.add.at(deg, self.e[:, 1], 1)
        deg[deg == 0] = 1
        self.deg = deg[:, None]
        self.it = iterations
        self.f = factor
        # first neighbour of every vertex, for a stable tangent
        first = np.full(n_verts, -1)
        for a, b in self.e[::-1]:
            first[a] = b
            first[b] = a
        self.first = first

    def smooth(self, P):
        P = P.copy()
        a, b = self.e[:, 0], self.e[:, 1]
        for _ in range(self.it):
            s = np.zeros_like(P)
            np.add.at(s, a, P[b])
            np.add.at(s, b, P[a])
            P += self.f * (s / self.deg - P)
        return P

    def frames(self, P, tris):
        n = vertex_normals(P, tris)
        nb = self.first.copy()
        nb[nb < 0] = 0
        t = P[nb] - P
        t -= n * np.sum(t * n, axis=1, keepdims=True)
        lt = np.linalg.norm(t, axis=1, keepdims=True)
        lt[lt == 0] = 1
        t /= lt
        b = np.cross(n, t)
        return np.stack([t, b, n], axis=1)  # (V, 3, 3) rows = axes


class DeltaMush:
    """Delta mush (Mancewicz et al. 2014): smooth the skinned mesh, then add back the rest-pose detail in local frames."""

    def __init__(self, rest, tris, iterations=20, factor=0.5):
        self.tris = tris
        self.sm = Smoother(len(rest), tris, iterations, factor)
        s0 = self.sm.smooth(rest)
        F0 = self.sm.frames(s0, tris)
        self.delta = np.einsum("vab,vb->va", F0, rest - s0)  # local coordinates

    def apply(self, posed):
        s = self.sm.smooth(posed)
        F = self.sm.frames(s, self.tris)
        return s + np.einsum("vab,va->vb", F, self.delta)


def corrective_bind_space(dm, lbs_posed, Bm):
    """World delta (DM - LBS) back into bind space through the vertex's blended 3x3."""
    d = dm - lbs_posed
    inv = np.linalg.inv(Bm[:, :, :3])
    return np.einsum("vab,vb->va", inv, d)


# ---------------------------------------------------------------------------------------------------------------
# Metrics


def section_area(verts, tris, center, normal, vmask=None, radius=0.2):
    """Area enclosed by the mesh's cut with the plane (center, normal), around center.

    Uses oriented segments (outward winding), so loops sum to signed area; only triangles with all vertices in
    vmask and within radius of center are cut. Returns |area| in m^2."""
    n = np.asarray(normal, float)
    n = n / np.linalg.norm(n)
    c = np.asarray(center, float)
    sel = np.ones(len(tris), bool)
    if vmask is not None:
        sel &= vmask[tris].all(axis=1)
    near = np.linalg.norm(verts - c, axis=1) < radius
    sel &= near[tris].all(axis=1)
    T = tris[sel]
    if len(T) == 0:
        return 0.0
    s = (verts - c) @ n
    area = 0.0
    P = verts[T]
    S = s[T]
    for t in range(len(T)):
        st = S[t]
        if (st > 0).all() or (st <= 0).all():
            continue
        enter = leave = None
        for k in range(3):
            a, b = k, (k + 1) % 3
            if st[a] > 0 and st[b] <= 0:
                u = st[a] / (st[a] - st[b])
                enter = P[t, a] + u * (P[t, b] - P[t, a])
            elif st[a] <= 0 and st[b] > 0:
                u = st[a] / (st[a] - st[b])
                leave = P[t, a] + u * (P[t, b] - P[t, a])
        if enter is None or leave is None:
            continue
        area += 0.5 * np.dot(np.cross(enter - c, leave - c), n)
    return abs(area)


def penetration(verts, tris, a_idx, b_idx, rest, min_rest_gap=0.08, max_gap=0.03, chunk=512, facing=True, k=4):
    """How deep vertices of set A sit inside the surface of set B (nearest-vertex test, B's posed normals).

    Pairs that were within min_rest_gap at rest are ignored (they are neighbours across the joint, not a clash).
    facing: only pairs whose surfaces face each other (n_A . n_B < 0) count. Two skins that press into each other
    always face each other; without this, a vertex beside the other part (e.g. the front of the knee next to a
    flattened hamstring patch 6 cm away) reads as "inside" from the far vertex's normal; and A must sit within a
    30 deg cone behind B's normal (+ 4 mm).
    k (v2): the depth is the smallest over A's k nearest B vertices (a vertex is inside only if every nearby patch
    of B agrees): one far crease wall can no longer report a vertex 6 cm away at the side of the knee as 5 cm deep.
    Returns (max depth, 99th percentile depth) in metres."""
    if len(a_idx) == 0 or len(b_idx) == 0:
        return 0.0, 0.0
    nrm = vertex_normals(verts, tris)
    B = verts[b_idx]
    Br = rest[b_idx]
    k = max(1, min(k, len(b_idx)))
    depths = []
    for i in range(0, len(a_idx), chunk):
        ai = a_idx[i:i + chunk]
        A = verts[ai]
        d2 = ((A[:, None, :] - B[None, :, :]) ** 2).sum(-1)
        rest_d = np.sqrt(((rest[ai][:, None, :] - Br[None, :, :]) ** 2).sum(-1))
        d2 = np.where(rest_d < min_rest_gap, np.inf, d2)
        J = np.argsort(d2, axis=1)[:, :k]
        dep = np.full(len(ai), np.inf)
        for q in range(k):
            j = J[:, q]
            dist = np.sqrt(d2[np.arange(len(ai)), j])
            ok = dist < max_gap
            dvec = A - B[j]
            dot = np.sum(dvec * nrm[b_idx[j]], axis=1)
            if facing:
                ok &= np.sum(nrm[ai] * nrm[b_idx[j]], axis=1) < 0
                # behind B within a 30 deg cone of its normal (+ 4 mm, about one edge): further sideways, B's tangent
                # plane says nothing about whether A is inside (the armpit hollow, a crease's far wall)
                lat = np.linalg.norm(dvec - dot[:, None] * nrm[b_idx[j]], axis=1)
                ok &= lat <= 0.58 * np.abs(dot) + 0.004
            # a neighbour out of range (no k-th B within max_gap) doesn't vote
            valid = np.isfinite(d2[np.arange(len(ai)), j]) & (dist < max_gap)
            dq = np.where(ok & (dot < 0), -dot, 0.0)
            dep = np.where(valid, np.minimum(dep, dq), dep)
        depths.append(np.where(np.isfinite(dep), dep, 0.0))
    d = np.concatenate(depths)
    return float(d.max()), float(np.percentile(d, 99))


def joint_volume(verts, tris, center, rest_verts, rest_center, vmask=None, radius=0.12):
    """Volume of the limb near a joint: cones from the joint centre to every surface triangle that lay within radius
    of the joint at rest. The cut boundary moves rigidly with its segment, and the joint centre is fixed in both
    segments' frames, so the cones over it keep their volume; what changes is the joint's own collapse/bulge."""
    sel = (np.linalg.norm(rest_verts - rest_center, axis=1) < radius)[tris].all(axis=1)
    if vmask is not None:
        sel &= vmask[tris].all(axis=1)
    P = verts[tris[sel]] - np.asarray(center, float)
    return float(abs(np.einsum("ij,ij->i", P[:, 0], np.cross(P[:, 1], P[:, 2])).sum()) / 6.0)


def resolve_contact(verts, tris, a_idx, b_idx, rest, smoother, min_rest_gap=0.08, max_gap=0.03, chunk=512,
                    margin=0.0005, rounds=3):
    """Contact flattening for the corrective bake: vertices of A (and of B) that sit inside the other part are
    pushed half the depth each onto the contact surface, then the push is smoothed over the mesh so no crease
    appears. Returns the corrected vertices."""
    V = verts.copy()
    for _ in range(rounds):
        disp = np.zeros_like(V)
        nrm = vertex_normals(V, tris)
        for src, dst in ((a_idx, b_idx), (b_idx, a_idx)):
            D = V[dst]
            Dr = rest[dst]
            for i in range(0, len(src), chunk):
                si = src[i:i + chunk]
                S = V[si]
                d2 = ((S[:, None, :] - D[None, :, :]) ** 2).sum(-1)
                rd = np.sqrt(((rest[si][:, None, :] - Dr[None, :, :]) ** 2).sum(-1))
                d2 = np.where(rd < min_rest_gap, np.inf, d2)
                j = np.argmin(d2, axis=1)
                dist = np.sqrt(d2[np.arange(len(si)), j])
                n = nrm[dst[j]]
                dot = np.sum((S - D[j]) * n, axis=1)
                push = np.where((dist < max_gap) & (dot < 0), -dot * 0.5 + margin, 0.0)
                disp[si] += push[:, None] * n
        if not disp.any():
            break
        # spread the push a little so the flattened patch blends into the surface
        a, b = smoother.e[:, 0], smoother.e[:, 1]
        for _ in range(4):
            s = np.zeros_like(disp)
            np.add.at(s, a, disp[b])
            np.add.at(s, b, disp[a])
            disp = np.where(np.linalg.norm(disp, axis=1, keepdims=True) > 0, disp, 0.5 * s / smoother.deg)
        V += disp
    return V


def ray_hit(verts, tris, origin, direction, vmask=None):
    """Nearest positive hit distance of a ray with the mesh (Moller-Trumbore), or 0 when it misses."""
    T = tris if vmask is None else tris[vmask[tris].all(axis=1)]
    o = np.asarray(origin, float)
    d = np.asarray(direction, float) / np.linalg.norm(direction)
    v0, v1, v2 = verts[T[:, 0]], verts[T[:, 1]], verts[T[:, 2]]
    e1, e2 = v1 - v0, v2 - v0
    p = np.cross(d, e2)
    det = np.einsum("ij,ij->i", e1, p)
    ok = np.abs(det) > 1e-12
    inv = np.where(ok, 1.0 / np.where(ok, det, 1), 0)
    s = o - v0
    u = np.einsum("ij,ij->i", s, p) * inv
    q = np.cross(s, e1)
    v = (q @ d) * inv
    t = np.einsum("ij,ij->i", e2, q) * inv
    hit = ok & (u >= 0) & (v >= 0) & (u + v <= 1) & (t > 1e-6)
    return float(t[hit].min()) if hit.any() else 0.0


# ---------------------------------------------------------------------------------------------------------------
# Dual-quaternion skinning, used ONLY as a bake source for the hinge correctives (R1: the runtime stays LBS + shapes)


def quat_from_matrix(R):
    """(J,3,3) rotations -> (J,4) unit quaternions (w, x, y, z), w >= 0 where possible."""
    R = np.asarray(R, float)
    q = np.zeros((len(R), 4))
    tr = np.trace(R, axis1=1, axis2=2)
    for i, m in enumerate(R):
        if tr[i] > 0:
            s = np.sqrt(tr[i] + 1.0) * 2
            q[i] = [0.25 * s, (m[2, 1] - m[1, 2]) / s, (m[0, 2] - m[2, 0]) / s, (m[1, 0] - m[0, 1]) / s]
        elif m[0, 0] > m[1, 1] and m[0, 0] > m[2, 2]:
            s = np.sqrt(1.0 + m[0, 0] - m[1, 1] - m[2, 2]) * 2
            q[i] = [(m[2, 1] - m[1, 2]) / s, 0.25 * s, (m[0, 1] + m[1, 0]) / s, (m[0, 2] + m[2, 0]) / s]
        elif m[1, 1] > m[2, 2]:
            s = np.sqrt(1.0 + m[1, 1] - m[0, 0] - m[2, 2]) * 2
            q[i] = [(m[0, 2] - m[2, 0]) / s, (m[0, 1] + m[1, 0]) / s, 0.25 * s, (m[1, 2] + m[2, 1]) / s]
        else:
            s = np.sqrt(1.0 + m[2, 2] - m[0, 0] - m[1, 1]) * 2
            q[i] = [(m[1, 0] - m[0, 1]) / s, (m[0, 2] + m[2, 0]) / s, (m[1, 2] + m[2, 1]) / s, 0.25 * s]
    q /= np.linalg.norm(q, axis=1, keepdims=True)
    return q


def _qmul(a, b):
    w1, x1, y1, z1 = np.moveaxis(a, -1, 0)
    w2, x2, y2, z2 = np.moveaxis(b, -1, 0)
    return np.stack([w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2, w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
                     w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2, w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2], -1)


def dqs(verts, weights_idx, weights_val, M):
    """Dual-quaternion skinning (Kavan et al. 2007) with the same per-joint 3x4 matrices as lbs()."""
    q0 = quat_from_matrix(M[:, :, :3])
    t = np.concatenate([np.zeros((len(M), 1)), M[:, :, 3]], axis=1)
    qe = 0.5 * _qmul(t, q0)
    Q0 = q0[weights_idx]                      # (V,K,4)
    QE = qe[weights_idx]
    ref = Q0[np.arange(len(verts)), np.argmax(weights_val, axis=1)]
    sgn = np.sign(np.einsum("vkc,vc->vk", Q0, ref))
    sgn[sgn == 0] = 1
    w = weights_val * sgn
    b0 = np.einsum("vk,vkc->vc", w, Q0)
    be = np.einsum("vk,vkc->vc", w, QE)
    n = np.linalg.norm(b0, axis=1, keepdims=True)
    b0, be = b0 / n, be / n
    r, v = b0[:, :1], b0[:, 1:]
    er, ev = be[:, :1], be[:, 1:]
    p = verts + 2 * np.cross(v, np.cross(v, verts) + r * verts)
    trans = 2 * (r * ev - er * v + np.cross(v, ev))
    return p + trans
