"""Ambient occlusion (v4, M2 UI critique #1b, #7): numpy only, deterministic.

Occluders are splatted into a 3 mm voxel shell (points on every triangle, spaced under 0.7 voxel); each receiver point
marches NDIR cosine-weighted directions (a golden-angle hemisphere about its normal, turned by a fixed per-point angle
so neighbours don't band) out to DIST, from an origin 2 voxels off the surface (the shell is up to sqrt(3) voxels
thick). A hit at distance t occludes by 1 - (t / DIST)^2, so near walls (eye sockets, under the nose and chin, ears,
armpits, groin, between fingers and toes) count fully and far ones fade: the map is baked in the rest pose and stays
plausible when the arms or legs move. AO = 1 - mean occlusion. Creases finer than the origin offset are the albedo's
cavity term already.
"""
import numpy as np

VOXEL = 0.003
DIST = 0.10
NDIR = 48
ORIGIN_VOXELS = 2.0
CHUNK = 1024


def _surface_points(V, T, spacing):
    """Points on every triangle on a barycentric grid finer than spacing (deterministic)."""
    A, B, C = V[T[:, 0]], V[T[:, 1]], V[T[:, 2]]
    edge = np.maximum.reduce([np.linalg.norm(B - A, axis=1), np.linalg.norm(C - B, axis=1),
                              np.linalg.norm(A - C, axis=1)])
    k = np.maximum(1, np.ceil(edge / spacing).astype(int))
    out = []
    for kk in np.unique(k):
        sel = k == kk
        i, j = np.meshgrid(np.arange(kk + 1), np.arange(kk + 1), indexing="ij")
        m = (i + j) <= kk
        u, v = (i[m] / kk)[None, :, None], (j[m] / kk)[None, :, None]
        a, b, c = A[sel][:, None], B[sel][:, None], C[sel][:, None]
        out.append((a + u * (b - a) + v * (c - a)).reshape(-1, 3))
    return np.concatenate(out)


def _directions(n=NDIR):
    i = np.arange(n) + 0.5
    u = i / n
    r = np.sqrt(u)
    phi = i * np.pi * (3 - np.sqrt(5))
    return np.stack([r * np.cos(phi), r * np.sin(phi), np.sqrt(1 - u)], 1)  # cosine-weighted, local +z


class Occluders:
    def __init__(self, meshes, voxel=VOXEL, dist=DIST):
        P = np.concatenate([_surface_points(np.asarray(V, np.float64), np.asarray(T, np.int64), 0.7 * voxel)
                            for V, T in meshes])
        self.voxel, self.dist = voxel, dist
        pad = dist + 4 * voxel
        self.lo = P.min(0) - pad
        self.shape = tuple(np.ceil((P.max(0) + pad - self.lo) / voxel).astype(int) + 1)
        self.grid = np.zeros(self.shape, bool)
        ix = np.floor((P - self.lo) / voxel).astype(np.int64)
        self.grid[ix[:, 0], ix[:, 1], ix[:, 2]] = True

    def ao(self, P, N, ndir=NDIR):
        """AO in [0, 1] (1 = open) at points P with unit normals N."""
        P, N = np.asarray(P, np.float64), np.asarray(N, np.float64)
        D = _directions(ndir)
        steps = np.arange(1, int(np.ceil(self.dist / self.voxel)) + 1) * self.voxel
        fall = 1 - (steps / self.dist) ** 2
        out = np.empty(len(P))
        for s in range(0, len(P), CHUNK):
            p, n = P[s:s + CHUNK], N[s:s + CHUNK]
            # tangent frame; a fixed per-point turn about the normal (golden ratio of the index)
            h = np.where(np.abs(n[:, 0:1]) < 0.9, [[1.0, 0, 0]], [[0, 1.0, 0]])
            t = np.cross(n, h)
            t /= np.linalg.norm(t, axis=1, keepdims=True)
            b = np.cross(n, t)
            ang = ((np.arange(s, s + len(p)) * 0.6180339887) % 1.0) * 2 * np.pi
            c, si = np.cos(ang)[:, None], np.sin(ang)[:, None]
            t, b = c * t + si * b, -si * t + c * b
            dirs = D[None, :, 0:1] * t[:, None] + D[None, :, 1:2] * b[:, None] + D[None, :, 2:3] * n[:, None]
            o = p + n * ORIGIN_VOXELS * self.voxel
            hit = np.zeros(dirs.shape[:2])
            free = np.ones(dirs.shape[:2], bool)
            for k, st in enumerate(steps):
                q = np.floor((o[:, None] + dirs * st - self.lo) / self.voxel).astype(np.int64)
                ok = (q >= 0).all(-1) & (q < np.array(self.shape)).all(-1)
                q = np.where(ok[..., None], q, 0)
                g = self.grid[q[..., 0], q[..., 1], q[..., 2]] & ok & free
                hit[g] = fall[k]
                free &= ~g
                if not free.any():
                    break
            out[s:s + CHUNK] = 1 - hit.mean(1)
        return out


def smooth_vertex(values, T, rounds=2):
    """A light average over the mesh's edges (hides the direction set's noise)."""
    e = np.concatenate([T[:, [0, 1]], T[:, [1, 2]], T[:, [2, 0]]])
    v = values.copy()
    for _ in range(rounds):
        acc = np.zeros_like(v)
        deg = np.zeros_like(v)
        np.add.at(acc, e[:, 0], v[e[:, 1]])
        np.add.at(acc, e[:, 1], v[e[:, 0]])
        np.add.at(deg, e[:, 0], 1)
        np.add.at(deg, e[:, 1], 1)
        v = 0.5 * v + 0.5 * acc / np.maximum(deg, 1)
    return v
