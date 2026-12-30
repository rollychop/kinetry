"""Tests of the M4 anatomy pipeline pieces that need no input data (numpy only): decimation, nearest points, the
thin-plate spline, the .kmus format and the muscles' runtime, and the group table against the app's MuscleMap."""
import os
import re
import sys
import tempfile
import unittest

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import anatomy  # noqa: E402
import kmesh  # noqa: E402
import kmus  # noqa: E402
import qem  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))


def icosphere(n=3):
    t = (1 + 5 ** 0.5) / 2
    V = [(-1, t, 0), (1, t, 0), (-1, -t, 0), (1, -t, 0), (0, -1, t), (0, 1, t), (0, -1, -t), (0, 1, -t),
         (t, 0, -1), (t, 0, 1), (-t, 0, -1), (-t, 0, 1)]
    F = [(0, 11, 5), (0, 5, 1), (0, 1, 7), (0, 7, 10), (0, 10, 11), (1, 5, 9), (5, 11, 4), (11, 10, 2), (10, 7, 6),
         (7, 1, 8), (3, 9, 4), (3, 4, 2), (3, 2, 6), (3, 6, 8), (3, 8, 9), (4, 9, 5), (2, 4, 11), (6, 2, 10),
         (8, 6, 7), (9, 8, 1)]
    V = [np.array(v, float) / np.linalg.norm(v) for v in V]
    for _ in range(n):
        cache, F2 = {}, []

        def mid(a, b):
            k = (min(a, b), max(a, b))
            if k not in cache:
                m = V[a] + V[b]
                V.append(m / np.linalg.norm(m))
                cache[k] = len(V) - 1
            return cache[k]

        for a, b, c in F:
            ab, bc, ca = mid(a, b), mid(b, c), mid(c, a)
            F2 += [(a, ab, ca), (b, bc, ab), (c, ca, bc), (ab, bc, ca)]
        F = F2
    return np.array(V), np.array(F)


class Decimate(unittest.TestCase):
    def test_sphere_keeps_shape_and_budget(self):
        V, F = icosphere(3)
        V2, F2, _ = qem.decimate(V, F, 200)
        self.assertLessEqual(len(F2), 200)
        self.assertGreater(len(F2), 150)
        r = np.linalg.norm(V2, axis=1)
        self.assertLess(np.abs(r - 1).max(), 0.05)
        # still closed: every edge has two faces
        e = {}
        for a, b, c in F2.tolist():
            for u, w in ((a, b), (b, c), (c, a)):
                e[(min(u, w), max(u, w))] = e.get((min(u, w), max(u, w)), 0) + 1
        self.assertEqual(set(e.values()), {2})
        # outward winding kept
        vol = np.einsum("ij,ij->i", V2[F2[:, 0]], np.cross(V2[F2[:, 1]], V2[F2[:, 2]])).sum() / 6
        self.assertGreater(vol, 3.5)

    def test_attributes_follow_and_run_is_deterministic(self):
        V, F = icosphere(2)
        A = V[:, :1].copy()
        a = qem.decimate(V, F, 80, attrs=A, strict_link=False)
        b = qem.decimate(V, F, 80, attrs=A, strict_link=False)
        self.assertTrue(np.array_equal(a[0], b[0]) and np.array_equal(a[1], b[1]))
        self.assertLess(np.abs(a[2][:, 0] - a[0][:, 0]).max(), 0.35)

    def test_split_nonmanifold_duplicates_pinched_vertices(self):
        # two tetrahedra sharing one edge: that edge has four faces
        V = np.array([[0, 0, 0], [1, 0, 0], [0, 1, 0], [0, 0, 1], [0, -1, 0], [0, 0, -1]], float)
        F = np.array([[0, 2, 1], [0, 1, 3], [0, 3, 2], [1, 2, 3], [0, 1, 4], [0, 5, 1], [0, 4, 5], [1, 5, 4]])
        V2, F2, _ = qem.split_nonmanifold(V, F)
        self.assertEqual(len(V2), 8)
        self.assertEqual(len(F2), 8)


class Geometry(unittest.TestCase):
    def test_closest_on_triangle_matches_dense_sampling(self):
        rng = np.random.default_rng(1)
        A, B, C = rng.normal(size=(3, 3))
        P = rng.normal(size=(200, 3)) * 2
        pt, bary = anatomy.closest_on_tris(P, np.tile(A, (200, 1)), np.tile(B, (200, 1)), np.tile(C, (200, 1)))
        u = np.linspace(0, 1, 120)
        uu, vv = np.meshgrid(u, u)
        m = uu + vv <= 1
        S = A + uu[m, None] * (B - A) + vv[m, None] * (C - A)
        brute = np.sqrt(((P[:, None, :] - S[None]) ** 2).sum(-1)).min(1)
        got = np.linalg.norm(pt - P, axis=1)
        self.assertTrue(np.all(got <= brute + 1e-9))
        self.assertLess(np.abs(got - brute).max(), 0.02)
        self.assertLess(np.abs(bary.sum(1) - 1).max(), 1e-9)

    def test_tps_interpolates_and_keeps_affine(self):
        rng = np.random.default_rng(2)
        src = rng.normal(size=(30, 3))
        A = np.array([[1.1, 0.1, 0], [0, 0.9, 0.2], [0.1, 0, 1.2]])
        dst = src @ A.T + [0.1, 0.2, 0.3]
        model = anatomy.tps_fit(src, dst, 0.0)
        X = rng.normal(size=(50, 3))
        self.assertLess(np.abs(anatomy.tps_apply(model, src) - dst).max(), 1e-8)
        self.assertLess(np.abs(anatomy.tps_apply(model, X) - (X @ A.T + [0.1, 0.2, 0.3])).max(), 1e-8)

    def test_surface_signed_distance_on_a_sphere(self):
        V, F = icosphere(3)
        s = anatomy.Surface(V, F)
        Q = np.array([[0, 0, 1.2], [0, 0.5, 0], [0.9, 0, 0]])
        _, _, _, sd, _ = s.query(Q)
        self.assertAlmostEqual(sd[0], 0.2, delta=0.01)
        self.assertAlmostEqual(sd[1], -0.5, delta=0.01)
        self.assertLess(sd[2], 0)


class Layers(unittest.TestCase):
    def test_outer_sheet_is_layer_0_and_the_ones_under_it_count_up(self):
        # three closed boxes stacked like skin layers: outer over middle over inner, 4 mm apart, all facing +z
        def box(z0, z1, half):
            V = np.array([[x, y, z] for z in (z0, z1) for y in (-half, half) for x in (-half, half)], float)
            F = np.array([[0, 2, 1], [1, 2, 3], [4, 5, 6], [5, 7, 6], [0, 1, 4], [1, 5, 4], [2, 6, 3], [3, 6, 7],
                          [0, 4, 2], [2, 4, 6], [1, 3, 5], [3, 7, 5]])
            return V, F
        parts = []
        for name, (z0, z1, half) in {"inner": (0.0, 0.004, 0.02), "middle": (0.004, 0.008, 0.03),
                                     "outer": (0.008, 0.012, 0.04)}.items():
            V, F = box(z0, z1, half)
            parts.append({"name": name, "verts": V, "tris": F})
        R = anatomy.layer_ranks(parts)
        top = [P["verts"][:, 2] == P["verts"][:, 2].max() for P in parts]
        self.assertEqual(int(R[2][top[2]].max()), 0)   # the outer box's top face: nothing over it
        self.assertEqual(int(R[1][top[1]].min()), 1)   # the middle top: the outer box over it
        self.assertEqual(int(R[0][top[0]].min()), 2)   # the inner top: middle and outer
        self.assertTrue(all(r.dtype == np.uint8 and r.max() <= anatomy.LAYER_MAX for r in R))

    def test_the_rectus_sheath_goes_behind_the_rectus(self):
        # UI critique M4 #2: the oblique's aponeurosis over the rectus abdominis does not cover it; it goes back
        def box(z0, z1, half):
            V = np.array([[x, y, z] for z in (z0, z1) for y in (-half, half) for x in (-half, half)], float)
            F = np.array([[0, 2, 1], [1, 2, 3], [4, 5, 6], [5, 7, 6], [0, 1, 4], [1, 5, 4], [2, 6, 3], [3, 6, 7],
                          [0, 4, 2], [2, 4, 6], [1, 3, 5], [3, 7, 5]])
            return V, F
        rv, rf = box(0.0, 0.008, 0.03)
        sv, sf = box(0.009, 0.010, 0.025)
        parts = [{"group": "rectus_abdominis", "verts": rv, "tris": rf}, {"group": "external_oblique", "verts": sv, "tris": sf}]
        R = anatomy.layer_ranks(parts)
        self.assertEqual(int(R[0][rv[:, 2] == rv[:, 2].max()].max()), 0)  # the rectus' front: nothing over it
        self.assertGreaterEqual(int(R[1][sv[:, 2] == sv[:, 2].max()].min()), 2)  # the sheath's front: behind it
        # anything else keeps Écorché's order: the same boxes as two other muscles
        bv, bf = box(0.009, 0.010, 0.04)
        parts = [dict(parts[0], group="vastus_lateralis"), {"group": "rectus_femoris", "verts": bv, "tris": bf}]
        R = anatomy.layer_ranks(parts)
        self.assertEqual(int(R[0][rv[:, 2] == rv[:, 2].max()].min()), 1)
        self.assertEqual(int(R[1][bv[:, 2] == bv[:, 2].max()].max()), 0)


class Winding(unittest.TestCase):
    def test_inside_and_outside_a_sphere(self):
        V, F = icosphere(3)
        w = anatomy.winding(np.array([[0, 0, 0], [0.3, 0.2, 0.1], [0, 0, 1.5], [2, 0, 0]]), V, F)
        self.assertGreater(abs(w[0]), 0.9)
        self.assertGreater(abs(w[1]), 0.9)
        self.assertLess(abs(w[2]), 0.1)
        self.assertLess(abs(w[3]), 0.1)


class Format(unittest.TestCase):
    def synthetic(self, n=40):
        rng = np.random.default_rng(3)
        idx = rng.integers(0, 5, size=(n, 4))
        ji, wq = kmesh.quant_weights(idx, rng.dirichlet(np.ones(4), size=n))
        return {"verts": rng.normal(size=(n, 3)), "normals": rng.normal(size=(n, 3)), "joints": ji, "weights": wq,
                "anchor": rng.integers(0, 100, size=(n, 3)).astype(np.uint16),
                "bary": anatomy.quant_bary(rng.dirichlet(np.ones(3), size=n)),
                "transfer": rng.integers(0, 256, size=n).astype(np.uint8),
                "depth": rng.integers(0, 256, size=n).astype(np.uint8),
                "group": rng.integers(0, 3, size=n).astype(np.uint8),
                "flags": rng.choice([0, 1, 2, 5, 9, 0x11, 0x2a, 0x35], size=n).astype(np.uint8),
                "colour": rng.integers(0, 256, size=(n, 3)).astype(np.uint8),
                "tris": rng.integers(0, n, size=(30, 3))}

    def test_round_trip(self):
        m = self.synthetic()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "x.kmus")
            kmus.write(p, m, ["a_b", "bone", "c"], {"a_b": "m", "bone": "b", "c": "f"}, "ab" * 32, 100, 5)
            r = kmus.read(p)
        for k in ("joints", "weights", "anchor", "bary", "transfer", "depth", "group", "flags", "colour"):
            self.assertTrue(np.array_equal(r[k], m[k]), k)
        self.assertTrue(np.array_equal(r["tris"], m["tris"]))
        span = m["verts"].max(0) - m["verts"].min(0)
        self.assertLess((np.abs(r["verts"] - m["verts"]) / span).max(), 1e-4)
        self.assertEqual(r["keys"], ["a_b", "bone", "c"])
        self.assertEqual(r["skin_sha256"], "ab" * 32)
        self.assertEqual((r["skin_v"], r["bones"]), (100, 5))
        self.assertTrue(np.all(r["weights"].astype(int).sum(1) == 255))

    def test_cut_file_is_refused(self):
        m = self.synthetic()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "x.kmus")
            kmus.write(p, m, ["a", "b", "c"], {"a": "m", "b": "b", "c": "f"}, "00" * 32, 100, 5)
            data = open(p, "rb").read()
            open(p, "wb").write(data[:-9] + b"KEND")
            with self.assertRaises(Exception):
                kmus.read(p)

    def test_bary_quantisation_sums_to_255(self):
        b = np.random.default_rng(4).dirichlet(np.ones(3), size=500)
        q = anatomy.quant_bary(b)
        self.assertTrue(np.all(q.astype(int).sum(1) <= 255))
        self.assertLess(np.abs(anatomy.bary_float(q) - b).max(), 1.0 / 255 + 1e-9)


class Runtime(unittest.TestCase):
    def test_rest_pose_leaves_deep_points_alone_and_guards_shallow_ones(self):
        # skin: one big triangle in the z = 0 plane facing +z (a "body" whose outward side is +z)
        km = {"verts": np.array([[-1, -1, 0], [1, -1, 0], [0, 1, 0], [0, 0, -1.0]]),
              "tris": np.array([[0, 1, 2], [0, 3, 1], [1, 3, 2], [2, 3, 0]]),
              "joints": np.zeros((4, 4), np.uint8), "weights": np.array([[255, 0, 0, 0]] * 4, np.uint8)}
        M = np.zeros((1, 3, 4))
        M[0, :, :3] = np.eye(3)
        mu = {"verts": np.array([[0, 0, -0.01], [0.1, 0, 0.002], [0, 0.1, -0.0005]]),
              "normals": np.array([[0, 0, 1.0]] * 3), "joints": np.zeros((3, 4), np.uint8),
              "weights": np.array([[255, 0, 0, 0]] * 3, np.uint8), "anchor": np.array([[0, 1, 2]] * 3, np.uint16),
              "bary": anatomy.quant_bary(np.array([[1 / 3, 1 / 3, 1 / 3]] * 3)),
              "transfer": np.array([255, 255, 0], np.uint8), "depth": np.array([40, 0, 0], np.uint8)}
        skin = km["verts"].astype(float)
        P, N = anatomy.runtime_muscles(mu, km, M, skin_lbs=skin, skin_final=skin)
        self.assertAlmostEqual(P[0, 2], -0.01, places=9)          # 10 mm deep, keeps 6 mm: unchanged
        self.assertAlmostEqual(P[1, 2], -anatomy.GUARD, places=9)  # outside: pushed under the guard
        self.assertAlmostEqual(P[2, 2], -0.0005, places=9)       # transfer 0 (a bone): never guarded
        self.assertTrue(np.allclose(N, [[0, 0, 1]] * 3))


class Groups(unittest.TestCase):
    def test_table_and_app_map_agree(self):
        rows, keys, kinds = anatomy.read_groups()
        self.assertGreaterEqual(len([k for k in keys if kinds[k] == "m"]), 45)
        self.assertEqual(len({r["structure"] for r in rows}), len(rows))
        for r in rows:
            self.assertIn(r["kind"], "mbf")
            self.assertRegex(r["group"], r"^[a-z_]+$")
            self.assertNotIn("Right ", r["structure"])
        for g in keys:
            if kinds[g] == "b":
                self.assertIn(g, anatomy.BONE_ON)
        src = open(os.path.join(ROOT, "core/src/main/kotlin/app/klabs/kinetry/core/human3d/MuscleMap.kt")).read()
        named = set(re.findall(r'"([a-z_]+)"', src))
        for k in named:
            self.assertIn(k, keys, f"MuscleMap names {k}, which groups.csv lacks")
            self.assertEqual(kinds[k], "m", k)

    def test_mirror_names(self):
        self.assertEqual(anatomy.mirror_name("Left gluteus maximus"), "Right gluteus maximus")
        self.assertEqual(anatomy.mirror_name("Lateral head of left gastrocnemius"), "Lateral head of right gastrocnemius")
        self.assertEqual(anatomy.mirror_name("Linea alba"), "Linea alba")


if __name__ == "__main__":
    unittest.main()
