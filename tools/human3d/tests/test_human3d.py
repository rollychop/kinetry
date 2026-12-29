"""Pipeline tests (NumPy only): rig maths, delta mush, metrics, correctives drivers, the kmesh format, the reference
runtime, the texture rasteriser and the licence gate."""
import os
import sys
import tempfile
import unittest

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import bake  # noqa: E402
import correctives  # noqa: E402
import gate  # noqa: E402
import json  # noqa: E402
import zipfile  # noqa: E402
import kmesh  # noqa: E402
import pack  # noqa: E402
import poses  # noqa: E402
import rigmath  # noqa: E402
import runtime  # noqa: E402


def cylinder(r=0.05, h=0.6, nu=32, nv=30):
    V, T = [], []
    for i in range(nv + 1):
        for j in range(nu):
            a = 2 * np.pi * j / nu
            V.append([r * np.cos(a), -h * i / nv, r * np.sin(a)])
    for i in range(nv):
        for j in range(nu):
            a, b = i * nu + j, i * nu + (j + 1) % nu
            T += [[a, a + nu, b], [b, a + nu, b + nu]]
    return np.array(V), np.array(T)


class RigMath(unittest.TestCase):
    def test_rodrigues_and_rotvec_round_trip(self):
        rng = np.random.default_rng(1)
        for _ in range(50):
            v = rng.normal(size=3)
            v *= rng.uniform(0.01, 3.1) / np.linalg.norm(v)
            R = rigmath.rodrigues(v, np.linalg.norm(v))
            self.assertTrue(np.allclose(R @ R.T, np.eye(3), atol=1e-9))
            self.assertTrue(np.allclose(rigmath.rotvec(R), v, atol=1e-6))

    def test_swing_maps_direction(self):
        u, v = np.array([0, -1.0, 0]), np.array([0.3, 0.2, 0.9])
        self.assertTrue(np.allclose(rigmath.swing(u, v) @ u, v / np.linalg.norm(v)))

    def test_lbs_rest_is_identity(self):
        V, T = cylinder()
        parents = np.array([-1, 0])
        rest = np.array([[0, 0, 0.0], [0, -0.3, 0]])
        G = rigmath.fk_globals(parents, {})
        M, _ = rigmath.skin_matrices(parents, rest, G)
        w = np.clip((-V[:, 1] - 0.25) / 0.1, 0, 1)
        idx = np.stack([np.zeros(len(V), int), np.ones(len(V), int)], 1)
        val = np.stack([1 - w, w], 1)
        P, _ = rigmath.lbs(V, idx, val, M)
        self.assertTrue(np.allclose(P, V))

    def test_delta_mush_is_exact_for_rigid_motion(self):
        V, T = cylinder()
        dm = rigmath.DeltaMush(V, T, iterations=10)
        R = rigmath.rodrigues([0.2, 1, 0.1], 0.7)
        P = V @ R.T + [0.1, 0.2, 0.3]
        self.assertLess(np.abs(dm.apply(P) - P).max(), 1e-9)

    def test_section_area_of_cylinder(self):
        V, T = cylinder(r=0.05)
        a = rigmath.section_area(V, T, [0, -0.3, 0], [0, -1, 0], radius=0.2)
        self.assertAlmostEqual(a, 32 / 2 * np.sin(2 * np.pi / 32) * 0.05 ** 2, places=6)

    def test_joint_volume_unchanged_by_rigid_motion(self):
        V, T = cylinder()
        c = np.array([0, -0.3, 0])
        v0 = rigmath.joint_volume(V, T, c, V, c, radius=0.12)
        R = rigmath.rodrigues([1, 0, 0], 0.5)
        v1 = rigmath.joint_volume(V @ R.T, T, R @ c, V, c, radius=0.12)
        self.assertGreater(v0, 0)
        self.assertAlmostEqual(v0, v1, places=9)

    def test_prune_keeps_four_and_sums_to_one(self):
        rng = np.random.default_rng(2)
        W = rng.random((100, 12))
        i, v = rigmath.prune_weights(*rigmath.dense_to_sparse(W / W.sum(1, keepdims=True), k=8), 4)
        self.assertEqual(i.shape[1], 4)
        self.assertTrue(np.allclose(v.sum(1), 1))


class Poses(unittest.TestCase):
    def rest(self):
        r = {}
        for s, x in (("l", 1), ("r", -1)):
            r.update({f"hip_{s}": [0.1 * x, 0.9, 0], f"knee_{s}": [0.11 * x, 0.5, 0], f"ankle_{s}": [0.12 * x, 0.08, 0],
                      f"toe_{s}": [0.12 * x, 0.02, 0.12], f"clav_{s}": [0.03 * x, 1.42, 0],
                      f"arm_{s}": [0.18 * x, 1.4, 0], f"elbow_{s}": [0.38 * x, 1.2, 0],
                      f"wrist_{s}": [0.55 * x, 1.03, 0]})
        r.update({"pelvis": [0, 0.95, 0], "spine1": [0, 1.05, 0], "spine2": [0, 1.15, 0], "spine3": [0, 1.3, 0],
                  "neck": [0, 1.48, 0], "head": [0, 1.58, 0]})
        return {k: np.array(v, float) for k, v in r.items()}

    def test_knee145_bends_back(self):
        r = self.rest()
        G = poses.pose("knee145", r)
        shin = G["knee_l"] @ (r["ankle_l"] - r["knee_l"])
        ang = np.degrees(np.arccos(np.dot(shin / np.linalg.norm(shin), [0, -1, 0])))
        self.assertAlmostEqual(ang, 145, delta=0.5)
        self.assertLess(shin[2], 0)  # foot goes behind

    def test_all_poses_are_rotations(self):
        r = self.rest()
        for n in poses.ALL_POSES:
            for R in poses.pose(n, r).values():
                self.assertTrue(np.allclose(R @ R.T, np.eye(3), atol=1e-9), n)


def mh_zip(d, entries, files):
    p = os.path.join(d, "mh.zip")
    with zipfile.ZipFile(p, "w") as z:
        z.writestr("packs/makehuman_system_assets.json", json.dumps(entries))
        for n, t in files.items():
            z.writestr(n, t)
    return p


class Gate(unittest.TestCase):
    CC0_HEAD = "# This asset was explicitly released as CC0 in september 2020.\nname x\n"

    def test_cc_by_asset_fails_and_cc0_passes(self):
        with tempfile.TemporaryDirectory() as d:
            z = mh_zip(d, {"good": {"license": "CC0"}, "bad": {"license": "CC-BY 4.0"}},
                       {"skins/good/good.mhmat": self.CC0_HEAD, "skins/good/g.png": "x",
                        "skins/bad/bad.mhmat": self.CC0_HEAD, "skins/bad/b.png": "y"})
            r = gate.run(z, ["skins/good/g.png", "skins/bad/b.png"])
        self.assertFalse(r["ok"])
        self.assertEqual([x["file"] for x in r["failed"]], ["makehuman_system_assets/skins/bad/b.png"])

    def test_cc_by_material_header_fails(self):
        bad = open(os.path.join(HERE, "fixtures", "ccby.mhmat")).read()
        with tempfile.TemporaryDirectory() as d:
            z = mh_zip(d, {"s": {"license": "CC0"}}, {"skins/s/s.mhmat": bad, "skins/s/s.png": "x"})
            self.assertFalse(gate.run(z, ["skins/s/s.png"])["ok"])

    def test_unlisted_or_missing_member_fails(self):
        with tempfile.TemporaryDirectory() as d:
            z = mh_zip(d, {}, {"skins/s/s.png": "x"})
            self.assertFalse(gate.run(z, ["skins/s/s.png"])["ok"])
            self.assertFalse(gate.run(z, ["skins/t/t.png"])["ok"])
            self.assertFalse(gate.run(None, [])["ok"])  # an empty gate never passes

    def test_other_words_are_refused(self):
        for w in ("CC-BY-SA 4.0", "GPL-3.0", "CC BY-NC", "All rights reserved", "AGPL"):
            self.assertTrue(gate.normalise(w).startswith("OTHER"), w)
        self.assertEqual(gate.normalise("Apache-2.0"), "Apache-2.0")
        self.assertEqual(gate.own_licence(os.path.join(HERE, "fixtures", "cc0.mhmat")), "CC0-1.0")


class Drivers(unittest.TestCase):
    def test_hinge_tent_and_hold(self):
        d = {"kind": 0, "keys": ["k90", "k145"], "samples": [0.05, np.radians(90), np.radians(145)]}
        w = correctives.driver_weights(d, np.radians(90))
        self.assertAlmostEqual(w["k90"], 1.0)
        self.assertAlmostEqual(w["k145"], 0.0)
        w = correctives.driver_weights(d, np.radians(160))
        self.assertAlmostEqual(w["k145"], 1.0)  # the largest key holds
        self.assertAlmostEqual(w["k90"], 0.0)
        mid = correctives.driver_weights(d, np.radians(117.5))
        self.assertAlmostEqual(mid["k90"] + mid["k145"], 1.0)

    def test_runtime_shape_weight_matches_driver(self):
        smp = [0.05, np.radians(90), np.radians(145)]
        c = {"driver": "knee_l", "kind": 0, "lo": smp[0], "key": smp[1], "hi": smp[2], "hold": False}
        J = {"hip_l": np.array([0, 1.0, 0]), "knee_l": np.array([0, 0.55, 0])}
        for deg in (30, 90, 120, 150):
            a = np.radians(deg)
            J["ankle_l"] = J["knee_l"] + 0.4 * np.array([0, -np.cos(a), -np.sin(a)])
            want = correctives.driver_weights({"kind": 0, "keys": ["a", "b"], "samples": smp},
                                              correctives.driver_value(J, "knee", "l"))["a"]
            self.assertAlmostEqual(runtime.shape_weight(c, J), want, places=9)

    def test_soft_floor_is_monotonic_and_above_margin(self):
        s = np.linspace(-0.05, 0.05, 1001)
        f = correctives._soft_floor(s)
        self.assertTrue((np.diff(f) > 0).all())
        self.assertTrue((f > correctives.CONTACT_MARGIN).all())
        self.assertLess(abs(f[-1] - s[-1]), 3e-4)


class Seam(unittest.TestCase):
    def test_seam_weight_is_zero_on_the_seam_and_one_far_away(self):
        V, T = cylinder(nv=120)  # 5 mm rings
        segs = np.where(V[:, 1] > -0.3, "thigh_l", "shin_l")
        w = correctives.seam_weight(V, segs)
        near = np.abs(V[:, 1] + 0.2975) < 0.003  # the two rings either side of the seam
        self.assertLess(float(w[near].max()), 0.3)  # 5 mm rings: the nearest other ring is 5 mm away
        self.assertTrue(np.allclose(w[np.abs(V[:, 1] + 0.3) > 0.02], 1.0))


class Raster(unittest.TestCase):
    def test_two_triangles_cover_the_square_once(self):
        uv = np.array([[[0, 0], [1, 0], [1, 1]], [[0, 0], [1, 1], [0, 1]]], float)
        tri, bar = bake.rasterize(uv, 16)
        self.assertTrue((tri >= 0).all())
        self.assertTrue(np.allclose(bar.sum(-1), 1))
        self.assertEqual(int(tri[0, 0]), 1)   # row 0 is v = 1: the upper-left triangle
        self.assertEqual(int(tri[15, 15]), 0)


class Garments(unittest.TestCase):
    def test_edge_distance_is_metres_to_the_region_edge(self):
        n, L = 64, 0.2   # a flat 20 cm square mapped 1:1 onto the texture
        c = (np.arange(n) + 0.5) / n
        u, v = np.meshgrid(c, c[::-1])
        Pg = np.stack([u * L, v * L, np.zeros_like(u)], -1)
        filled = np.ones((n, n), bool)
        filled[:, 40:] = False      # an island border is no edge
        inside = u < 0.5
        d = bake.edge_distance(Pg, inside, filled, 0.03)
        want = np.minimum((0.5 - u[inside]) * L, 0.03)
        self.assertLess(float(np.abs(d - want).max()), 1e-9)
        d2 = bake.edge_distance(Pg, filled, filled, 0.03)   # the whole island: its border is no edge
        self.assertTrue(np.allclose(d2, 0.03))

    def test_hair_retint_keeps_hair_colour_in_clear_texels(self):
        import parts
        from PIL import Image
        a = np.zeros((32, 32, 4), np.uint8)
        a[8:24, 8:24] = (90, 60, 40, 255)
        im, info = parts.retint(Image.fromarray(a, "RGBA"), parts.HAIR_SRGB["f"], 16)
        o = np.asarray(im).astype(float)
        clear = o[..., 3] < 5
        self.assertTrue(clear.any())
        self.assertGreater(float(o[clear, :3].mean()), 0.8 * float(o[o[..., 3] > 250, :3].mean()))
        # a speck no card maps (a watermark) turns clear; the mapped block stays
        a[1:3, 29:31] = (200, 200, 200, 255)
        uv = np.array([[[0.2, 0.2], [0.8, 0.2], [0.8, 0.8]], [[0.2, 0.2], [0.8, 0.8], [0.2, 0.8]]])
        im, info = parts.retint(Image.fromarray(a, "RGBA"), parts.HAIR_SRGB["f"], 32, card_uv=uv)
        o = np.asarray(im)
        self.assertGreater(info["cleared_texels"], 0)
        self.assertLess(int(o[1:3, 29:31, 3].max()), 5)
        self.assertGreater(int(o[10:22, 10:22, 3].min()), 250)


class KMesh(unittest.TestCase):
    def test_round_trip_and_weights_sum_to_255(self):
        V, T = cylinder()
        rng = np.random.default_rng(3)
        W = rng.random((len(V), 6))
        W /= W.sum(1, keepdims=True)
        i, v = rigmath.prune_weights(*rigmath.dense_to_sparse(W, 8), 4)
        j, w = kmesh.quant_weights(i, v)
        self.assertTrue((w.astype(int).sum(1) == 255).all())
        self.assertLessEqual(int((w > 0).sum(1).max()), 4)
        N = rigmath.vertex_normals(V, T)
        uv = rng.random((len(V), 2))
        bones = [{"name": "a", "parent": -1, "control": 0, "twist_driver": -1, "twist_fraction": 0.0, "bind": [0, 0, 0]},
                 {"name": "b", "parent": 0, "control": 1, "twist_driver": 0, "twist_fraction": 0.5, "bind": [0, -.3, 0]}]
        cor = [{"name": "k_l", "driver": "knee_l", "kind": 0, "frame": (0, 1), "lo": 0.0, "key": 1.5, "hi": 2.5,
                "hold": True, "scale": 1e-5, "verts": np.array([1, 5, 9]),
                "delta": np.array([[1, 2, 3], [-4, 5, 6], [7, -8, 9]], np.int16), "normal": kmesh.oct_encode(N[[1, 5, 9]])},
               {"name": "s_l", "driver": "arm_l", "kind": 2, "frame": (1, 0), "sigma": 0.7,
                "samples": np.array([[0, -1.0, 0], [1.0, 0, 0]]), "coef": np.array([-0.2, 1.3]), "scale": 2e-5,
                "verts": np.array([2]), "delta": np.array([[5, 5, 5]], np.int16), "normal": kmesh.oct_encode(N[[2]])}]
        segs = np.arange(len(V)) % len(kmesh.SEGMENTS)
        logical = [("knee_l", 1), ("hip_l", 0)]
        contact = {k: float(i) for i, k in enumerate(kmesh.CONTACT_FIELDS)}
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "x.kmesh")
            kmesh.write(p, V, N, uv, j, w, T, bones, cor, segs, logical, contact, np.linspace(0, 1, len(V)))
            r = kmesh.read(p)
        self.assertEqual(r["version"], 3)
        self.assertTrue(np.array_equal(r["segs"], segs))
        self.assertEqual(int(r["cweight"][0]), 0)
        self.assertEqual(int(r["cweight"][-1]), 255)
        self.assertEqual(r["logical"], logical)
        self.assertEqual(r["contact"]["smooth_lambda"], float(len(kmesh.CONTACT_FIELDS) - 1))
        self.assertEqual(r["correctives"][1]["kind"], 2)
        self.assertTrue(r["correctives"][0]["hold"])
        self.assertEqual(r["correctives"][1]["frame"], (1, 0))
        self.assertTrue(np.allclose(r["correctives"][1]["coef"], [-0.2, 1.3]))
        span = V.max(0) - V.min(0)
        self.assertLess(np.abs(r["verts"] - V).max(), span.max() / 65535 + 1e-9)
        self.assertGreater(np.min(np.sum(r["normals"] * N, 1)), 0.999)
        self.assertTrue(np.array_equal(r["tris"], T))
        self.assertEqual(r["bones"][1]["twist_fraction"], 0.5)
        self.assertEqual(r["correctives"][0]["driver"], "knee_l")
        self.assertTrue(np.array_equal(r["correctives"][0]["delta"], cor[0]["delta"]))

    def test_rejects_kind1_on_write_and_cut_files_on_read(self):
        V, T = cylinder()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "x.kmesh")
            with self.assertRaises(ValueError):
                kmesh.write(p, V, V, np.zeros((len(V), 2)), np.zeros((len(V), 4), np.uint8),
                            np.tile([255, 0, 0, 0], (len(V), 1)).astype(np.uint8), T,
                            [{"name": "a", "parent": -1, "control": 0, "twist_driver": -1, "twist_fraction": 0.0,
                              "bind": [0, 0, 0]}],
                            [{"name": "s", "driver": "arm_l", "kind": 1, "frame": (0, 0), "sigma": 1.0,
                              "samples": np.zeros((1, 3)), "coef": np.zeros(1), "scale": 1e-5,
                              "verts": np.array([0]), "delta": np.zeros((1, 3), np.int16),
                              "normal": np.zeros((1, 2), np.int8)}],
                            np.zeros(len(V)), [], {k: 0.0 for k in kmesh.CONTACT_FIELDS}, np.zeros(len(V)))
            kmesh.write(p, V, V, np.zeros((len(V), 2)), np.zeros((len(V), 4), np.uint8),
                        np.tile([255, 0, 0, 0], (len(V), 1)).astype(np.uint8), T,
                        [{"name": "a", "parent": -1, "control": 0, "twist_driver": -1, "twist_fraction": 0.0,
                          "bind": [0, 0, 0]}], [], np.zeros(len(V)), [], {k: 0.0 for k in kmesh.CONTACT_FIELDS},
                        np.zeros(len(V)))
            data = open(p, "rb").read()
            for cut in (data[:-1], data[:-5] + b"KEND", data + b"x"):
                open(p, "wb").write(cut)
                with self.assertRaises(Exception):
                    kmesh.read(p)

    def test_oct_round_trip(self):
        rng = np.random.default_rng(4)
        n = rng.normal(size=(500, 3))
        n /= np.linalg.norm(n, axis=1, keepdims=True)
        self.assertGreater(np.min(np.sum(kmesh.oct_decode(kmesh.oct_encode(n)) * n, 1)), 0.998)


class Transfer(unittest.TestCase):
    def test_vertices_on_the_mesh_get_their_own_values(self):
        V, T = cylinder()
        tri, bary = pack.transfer(V, T, V[::7])
        f = np.arange(len(V), dtype=float)[:, None]
        got = pack.interp(f, T, tri, bary)[:, 0]
        self.assertTrue(np.allclose(got, f[::7, 0], atol=1e-6))


if __name__ == "__main__":
    unittest.main()


class SwingRbf(unittest.TestCase):
    """v2 normalised swing RBF (M0 review #1): exact at samples, partition of unity, no far cross-talk."""

    def samples(self):
        d = lambda az, el: np.array([np.cos(np.radians(el)) * np.cos(np.radians(az)), np.sin(np.radians(el)),
                                     np.cos(np.radians(el)) * np.sin(np.radians(az))])
        return [d(0, -45), d(0, 0), d(0, 45), d(0, 80), d(90, 80), d(90, 0), d(90, 45), d(90, -45)]

    def test_exact_at_samples_and_bounded(self):
        S = self.samples()
        sig, A, cond = correctives.pick_sigma(S, len(S) - 1)
        self.assertLessEqual(cond, correctives.RBF_COND_MAX)
        self.assertLessEqual(np.abs(A).max(), correctives.RBF_COEF_MAX)
        d = {"kind": 2, "keys": [f"k{i}" for i in range(1, len(S))], "samples": [s.tolist() for s in S],
             "A": A.tolist(), "sigma": sig}
        for i, s in enumerate(S):
            w = correctives.driver_weights(d, s)
            for k, x in w.items():
                self.assertAlmostEqual(x, 1.0 if k == f"k{i}" else 0.0, places=5)
        rng = np.random.default_rng(5)
        for _ in range(200):
            v = rng.normal(size=3)
            v /= np.linalg.norm(v)
            w = correctives.driver_weights(d, v)
            self.assertTrue(all(0 <= x <= 1 for x in w.values()))
        # straight forward (a sample) gets nothing of the overhead shapes (v1 gave 0.87)
        w = correctives.driver_weights(d, S[5])
        self.assertLess(w["k3"] + w["k4"], 1e-6)

    def test_runtime_formula_matches(self):
        S = self.samples()
        sig, A, _ = correctives.pick_sigma(S, len(S) - 1)
        d = {"kind": 2, "keys": [f"k{i}" for i in range(1, len(S))], "samples": [s.tolist() for s in S],
             "A": A.tolist(), "sigma": sig}
        v = np.array([0.3, -0.2, 0.9])
        v /= np.linalg.norm(v)
        J = None
        want = correctives.driver_weights(d, v)
        for i, k in enumerate(d["keys"]):
            c = {"kind": 2, "sigma": sig, "samples": np.array(S), "coef": A[:, i]}
            ang = np.arccos(np.clip(c["samples"] @ v, -1, 1))
            a2 = ang * ang
            ph = np.exp(-(a2 - a2.min()) / sig ** 2)
            self.assertAlmostEqual(float(np.clip(ph @ c["coef"] / ph.sum(), 0, 1)), want[k], places=9)
