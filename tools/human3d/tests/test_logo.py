"""v6 logo print (logo.py): the mark matches the app's launcher vector, reads the right way round on the front and
the back, keeps its proportions on a curved surface and never comes near a garment edge."""
import os
import re
import sys
import unittest

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import logo  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
ICON = os.path.join(ROOT, "app", "src", "main", "res", "drawable", "ic_launcher_foreground.xml")


def numbers(s):
    return [float(x) for x in re.findall(r"-?\d+(?:\.\d+)?", s)]


def lines_of(pd):
    """M/L path data (absolute) -> polylines of (x, y)."""
    out = []
    for part in re.findall(r"[ML][^ML]*", pd):
        xy = numbers(part[1:])
        if part[0] == "M":
            out.append([])
        out[-1].append((xy[0], xy[1]))
    return out


class Mark(unittest.TestCase):
    def test_mark_is_the_launcher_vector(self):
        xml = open(ICON).read()
        paths = re.findall(r"<path(.*?)/>", xml, re.S)
        attr = lambda p, k: re.search(k + r'="([^"]*)"', p).group(1)
        head, body, arc, ground = paths
        # head: M58,30 m-6,0 a6,6 0 1,0 12,0 ...: a circle of radius 6 at (58, 30)
        hd = numbers(attr(head, "android:pathData"))
        self.assertEqual((hd[0], hd[1]), logo.MARK["ring"]["c"])
        self.assertEqual(hd[4], logo.MARK["ring"]["r"])
        self.assertEqual(float(attr(head, "android:strokeWidth")), logo.MARK["ring"]["w"])
        self.assertEqual([[tuple(map(float, p)) for p in pl] for pl in logo.MARK["body"]["lines"]],
                         lines_of(attr(body, "android:pathData")))
        self.assertEqual(float(attr(body, "android:strokeWidth")), logo.MARK["body"]["w"])
        a = numbers(attr(arc, "android:pathData"))   # M50,50 A10,10 0 0,0 55,60
        self.assertEqual((a[0], a[1]), logo.MARK["arc"]["p0"])
        self.assertEqual((a[2], a[5], a[6]), (logo.MARK["arc"]["r"], logo.MARK["arc"]["large"], logo.MARK["arc"]["sweep"]))
        self.assertEqual((a[7], a[8]), logo.MARK["arc"]["p1"])
        self.assertEqual([[tuple(map(float, p)) for p in pl] for pl in logo.MARK["ground"]["lines"]],
                         lines_of(attr(ground, "android:pathData")))
        self.assertEqual(attr(arc, "android:strokeColor"), "#C9390E")   # the accent (printed as the dark theme's)

    def test_arc_centre_is_r_from_both_ends(self):
        s = logo.MARK["arc"]
        cx, cy = logo.arc_centre(s["p0"], s["p1"], s["r"], s["large"], s["sweep"])
        for p in (s["p0"], s["p1"]):
            self.assertAlmostEqual(np.hypot(p[0] - cx, p[1] - cy), s["r"], places=9)

    def test_coverage_inside_strokes_and_clear_outside(self):
        X, Y = np.meshgrid(np.linspace(20, 90, 281), np.linspace(10, 95, 341))
        cov, near = logo.coverage(X, Y, 0.25)
        total = cov["figure"] + cov["accent"] + cov["ground"]
        self.assertLessEqual(float(total.max()), 1 + 1e-9)
        out = (X < logo.BOX[0] - 0.5) | (X > logo.BOX[2] + 0.5) | (Y < logo.BOX[1] - 0.5) | (Y > logo.BOX[3] + 0.5)
        self.assertEqual(float(total[out].max()), 0.0)
        # the box is tight: every side is touched by a stroke
        on = total > 0.5
        self.assertAlmostEqual(float(X[on].min()), logo.BOX[0], delta=0.6)
        self.assertAlmostEqual(float(X[on].max()), logo.BOX[2], delta=0.6)
        self.assertAlmostEqual(float(Y[on].min()), logo.BOX[1], delta=0.6)
        self.assertAlmostEqual(float(Y[on].max()), logo.BOX[3], delta=0.6)
        # the arm points to +x of the mark (to the right, as on the icon)
        self.assertGreater(float(cov["figure"][(np.abs(Y - 47) < 1) & (np.abs(X - 71) < 1)].mean()), 0.9)
        self.assertEqual(float(cov["figure"][(np.abs(Y - 47) < 1) & (np.abs(X - 40) < 1)].max()), 0.0)


def cylinder_torso(r=0.15, step=0.0008):
    """Points of a vertical cylinder (axis y, radius r) facing every way, as torso texels."""
    a = np.arange(-np.pi, np.pi, step / r)
    y = np.arange(1.0, 1.6, step)
    A, Yg = np.meshgrid(a, y)
    P = np.stack([r * np.sin(A), Yg, r * np.cos(A)], -1).reshape(-1, 3)
    N = np.stack([np.sin(A), np.zeros_like(A), np.cos(A)], -1).reshape(-1, 3)
    return P, N, np.full(len(P), "torso")


class Placement(unittest.TestCase):
    def setUp(self):
        self.P, self.N, self.seg = cylinder_torso()
        self.J = {"neck": np.array([0, 1.45, 0.0]), "spine3": np.array([0, 1.25, 0.0])}

    def placed(self, sex, name):
        old = logo.PRINTS[sex]
        logo.PRINTS[sex] = [p for p in old if p["name"] == name]
        try:
            cov, info, near = logo.place(self.P, self.N, self.seg, self.J, sex, 0.0008)
        finally:
            logo.PRINTS[sex] = old
        return cov, info[0], near

    def test_front_reads_left_to_right_from_the_front_and_back_from_behind(self):
        for sex in ("m", "f"):
            for name, side in (("chest", 1), ("back", -1)):
                cov, info, _ = self.placed(sex, name)
                arm = cov["figure"] > 0.5
                P = self.P[arm]
                self.assertTrue(np.all(side * P[:, 2] > 0), (sex, name))       # on its own side only
                # the arm (the mark's right end) lies to the viewer's right: +x from the front, -x seen from behind
                top = P[P[:, 1] > np.percentile(P[:, 1], 40)]
                right = top[np.argmax(side * top[:, 0])]
                pr = [p for p in logo.PRINTS[sex] if p["name"] == name][0]
                self.assertGreater(side * (right[0] - pr["x"]), 0.25 * info["width_m"], (sex, name))

    def test_arc_length_keeps_the_proportions_on_a_curve(self):
        cov, info, _ = self.placed("m", "back")
        ink = (cov["figure"] + cov["accent"] + cov["ground"]) > 0.5
        P = self.P[ink]
        ang = np.arctan2(P[:, 0], -P[:, 2])
        width_arc = 0.15 * float(np.ptp(ang))
        height = float(np.ptp(P[:, 1]))
        self.assertAlmostEqual(width_arc / height, (logo.BOX[2] - logo.BOX[0]) / (logo.BOX[3] - logo.BOX[1]), delta=0.03)

    def test_near_marks_the_margin_around_the_strokes(self):
        cov, info, near = self.placed("m", "chest")
        ink = (cov["figure"] + cov["accent"] + cov["ground"]) > 0
        self.assertTrue(np.all(near[ink]))
        d = np.linalg.norm(self.P[near][:, None] - self.P[ink][None, ::7], axis=-1).min(1)
        self.assertLessEqual(float(d.max()), logo.MARGIN_M + 0.004)   # ink points sampled 1 in 7


if __name__ == "__main__":
    unittest.main()
