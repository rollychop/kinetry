"""Quadric edge-collapse decimation (Garland-Heckbert) in pure Python + numpy, for anatomy.py.

decimate(verts, tris, target, attrs=None) -> (verts, tris, attrs): collapses edges by quadric error until the mesh
has at most `target` triangles (or no collapse is safe). Safe means: the link condition holds (no non-manifold
result), no face around the moved vertex flips or becomes a sliver (normal turn < ~78 deg, area kept above a
floor), and open boundaries are held by penalty planes. The new vertex goes to the quadric's minimum when that is
well conditioned and inside the edge's neighbourhood, otherwise to the best of the two ends and the midpoint.
Per-vertex attributes (colour, AO) are blended by the position's parameter along the edge. Deterministic (ties
broken by vertex ids). Single-threaded and slow-ish (about 20 s per 200k collapses), fine for CI.
"""
import heapq
import collections
REJ = collections.Counter()

import numpy as np


def _face_planes(V, F):
    a, b, c = V[F[:, 0]], V[F[:, 1]], V[F[:, 2]]
    n = np.cross(b - a, c - a)
    area2 = np.linalg.norm(n, axis=1)
    n = n / np.maximum(area2, 1e-30)[:, None]
    d = -np.einsum("ij,ij->i", n, a)
    p = np.concatenate([n, d[:, None]], 1)
    return p, area2


def decimate(verts, tris, target, attrs=None, boundary_weight=1000.0, max_turn_cos=0.2, strict_link=True):
    V = np.asarray(verts, np.float64).copy()
    F = np.asarray(tris, np.int64).copy()
    A = None if attrs is None else np.asarray(attrs, np.float64).copy()
    nv = len(V)
    if len(F) <= target:
        return V, F, A
    planes, area2 = _face_planes(V, F)
    # quadrics weighted by face area (so slivers count little)
    Kf = np.einsum("fi,fj->fij", planes, planes) * (area2 / 2)[:, None, None]
    Q = np.zeros((nv, 4, 4))
    np.add.at(Q, F[:, 0], Kf)
    np.add.at(Q, F[:, 1], Kf)
    np.add.at(Q, F[:, 2], Kf)
    vf = [set() for _ in range(nv)]
    for f, (a, b, c) in enumerate(F.tolist()):
        vf[a].add(f)
        vf[b].add(f)
        vf[c].add(f)
    # boundary edges: one face only -> a penalty plane through the edge, perpendicular to the face
    ecount = {}
    for f, (a, b, c) in enumerate(F.tolist()):
        for u, w in ((a, b), (b, c), (c, a)):
            k = (u, w) if u < w else (w, u)
            ecount[k] = ecount.get(k, (0, f))
            ecount[k] = (ecount[k][0] + 1, f)
    for (u, w), (cnt, f) in ecount.items():
        if cnt != 1:
            continue
        e = V[w] - V[u]
        n = np.cross(e, planes[f, :3])
        ln = np.linalg.norm(n)
        if ln < 1e-15:
            continue
        n /= ln
        p = np.append(n, -n @ V[u])
        K = np.outer(p, p) * boundary_weight * (e @ e)
        Q[u] += K
        Q[w] += K
    alive_f = np.ones(len(F), bool)
    alive_v = np.ones(nv, bool)
    stamp = np.zeros(nv, np.int64)
    nf = len(F)

    def place(a, b):
        Qs = Q[a] + Q[b]
        M = Qs.copy()
        M[3] = (0, 0, 0, 1)
        cands = []
        try:
            if np.linalg.cond(M) < 1e8:
                x = np.linalg.solve(M, (0, 0, 0, 1))[:3]
                # keep the optimum near the edge (it can fly off on flat or thin parts)
                e = V[b] - V[a]
                L = np.linalg.norm(e)
                t = np.clip((x - V[a]) @ e / max(L * L, 1e-30), 0, 1)
                if np.linalg.norm(x - (V[a] + t * e)) < 0.5 * L + 1e-6:
                    cands.append((x, t))
        except np.linalg.LinAlgError:
            pass
        cands += [(V[a], 0.0), (V[b], 1.0), ((V[a] + V[b]) / 2, 0.5)]
        best = None
        for x, t in cands:
            h = np.append(x, 1.0)
            c = float(h @ Qs @ h)
            if best is None or c < best[0] - 1e-18:
                best = (max(c, 0.0), x, t)
        return best

    heap = []

    def push(a, b):
        if a > b:
            a, b = b, a
        c, x, t = place(a, b)
        heapq.heappush(heap, (c, a, b, stamp[a], stamp[b]))

    edges = sorted(ecount)
    for a, b in edges:
        push(a, b)

    def nbrs(v):
        s = set()
        for f in vf[v]:
            s.update(F[f].tolist())
        s.discard(v)
        return s

    while nf > target and heap:
        c, a, b, sa, sb = heapq.heappop(heap)
        if not (alive_v[a] and alive_v[b]) or stamp[a] != sa or stamp[b] != sb:
            continue
        shared = vf[a] & vf[b]
        if not shared:
            continue
        # link condition
        opp = set()
        for f in shared:
            opp.update(F[f].tolist())
        opp -= {a, b}
        if strict_link and (nbrs(a) & nbrs(b)) != opp:
            REJ['link'] += 1
            continue
        c, x, t = place(a, b)
        ok = True
        for v in (a, b):
            for f in vf[v] - shared:
                tri = F[f]
                P = V[tri]
                n0 = np.cross(P[1] - P[0], P[2] - P[0])
                k = int(np.nonzero(tri == v)[0][0])
                P2 = P.copy()
                P2[k] = x
                n1 = np.cross(P2[1] - P2[0], P2[2] - P2[0])
                l0, l1 = np.linalg.norm(n0), np.linalg.norm(n1)
                if l1 < 1e-14 or l1 < 0.02 * l0 or (n0 @ n1) < max_turn_cos * l0 * l1:
                    ok = False
                    break
            if not ok:
                break
        if not ok:
            REJ['flip'] += 1
            continue
        # collapse b into a
        V[a] = x
        if A is not None:
            A[a] = (1 - t) * A[a] + t * A[b]
        Q[a] += Q[b]
        for f in shared:
            alive_f[f] = False
            for v in F[f].tolist():
                vf[v].discard(f)
            nf -= 1
        for f in list(vf[b]):
            F[f][F[f] == b] = a
            vf[a].add(f)
        vf[b] = set()
        alive_v[b] = False
        if not strict_link:
            # a pinch can leave two faces on the same three vertices (a zero-volume fin): drop both
            seen = {}
            for f in sorted(vf[a]):
                k = tuple(sorted(F[f].tolist()))
                if k in seen:
                    for g in (f, seen.pop(k)):
                        alive_f[g] = False
                        for v in F[g].tolist():
                            vf[v].discard(g)
                        nf -= 1
                else:
                    seen[k] = f
        stamp[a] += 1
        for w in nbrs(a):
            stamp[w] += 0  # neighbours keep their stamp; only edges at a are re-queued
            push(a, w)
    keep = np.nonzero(alive_f)[0]
    F2 = F[keep]
    used = np.unique(F2)
    remap = -np.ones(nv, np.int64)
    remap[used] = np.arange(len(used))
    return V[used], remap[F2], (None if A is None else A[used])


def split_nonmanifold(verts, tris, attrs=None):
    """Makes a mesh edge-manifold: faces are grouped into pieces joined only across edges with exactly two faces,
    and a vertex shared by two pieces is duplicated. Écorché's rebuilt sheets (external oblique, serratus anterior)
    pinch along some edges; the collapse's link condition blocks every edge near such a pinch otherwise."""
    F = np.asarray(tris, np.int64)
    parent = list(range(len(F)))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    em = {}
    for f, (a, b, c) in enumerate(F.tolist()):
        for u, w in ((a, b), (b, c), (c, a)):
            em.setdefault((u, w) if u < w else (w, u), []).append(f)
    for fs in em.values():
        if len(fs) == 2:
            ra, rb = find(fs[0]), find(fs[1])
            if ra != rb:
                parent[max(ra, rb)] = min(ra, rb)
    comp = np.array([find(f) for f in range(len(F))])
    key = {}
    F2 = np.empty_like(F)
    src = []
    for f in range(len(F)):
        for k in range(3):
            kk = (int(F[f, k]), int(comp[f]))
            if kk not in key:
                key[kk] = len(src)
                src.append(kk[0])
            F2[f, k] = key[kk]
    src = np.array(src)
    V = np.asarray(verts)[src]
    return V, F2, (None if attrs is None else np.asarray(attrs)[src])


def weld(verts, tris, attrs=None, tol=1e-7):
    """Merges vertices closer than tol (exact duplicates after quantisation)."""
    q = np.round(np.asarray(verts) / tol).astype(np.int64)
    _, first, inv = np.unique(q, axis=0, return_index=True, return_inverse=True)
    inv = inv.reshape(-1)
    order = np.argsort(first)
    rank = np.empty_like(order)
    rank[order] = np.arange(len(order))
    newidx = rank[inv]
    V = np.asarray(verts)[first[order]]
    F = newidx[np.asarray(tris)]
    F = F[(F[:, 0] != F[:, 1]) & (F[:, 1] != F[:, 2]) & (F[:, 0] != F[:, 2])]
    A = None if attrs is None else np.asarray(attrs)[first[order]]
    return V, F, A
