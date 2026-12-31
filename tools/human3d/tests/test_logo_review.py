"""Review tests for the v6 logo print (reviews/3d-logo-review.md): Rohit's ask ("small on the chest, bigger on the
upper back", both bodies), the print's colours tied to the app's dark theme, the credit, and stroke widths that hold
on the atlas. Bugs found by the review are skipped with "BUG" until the fixer un-skips them."""
import os
import re
import sys
import unittest

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import logo  # noqa: E402

ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
THEME = os.path.join(ROOT, "core", "designsystem", "src", "main", "java", "app", "klabs", "kinetry", "ui", "theme",
                     "Color.kt")
ATTRIBUTION = os.path.join(ROOT, "tools", "human3d", "ATTRIBUTION-gnm.md")
BOX_H = logo.BOX[3] - logo.BOX[1]
# the coarsest torso texel on the 1024 albedo (measured on the published v6 atlases: male chest ~1.9 mm, male back
# ~1.6-1.8 mm, female chest ~1.7 mm, female back ~1.2 mm); a stroke under 1.5 of these is a speck after ETC2
TEXEL_MM = 2.0


def prints(sex):
    return {p["name"]: p for p in logo.PRINTS[sex]}


class Ask(unittest.TestCase):
    def test_each_body_has_one_chest_and_one_back_print(self):
        for sex in ("m", "f"):
            p = prints(sex)
            self.assertEqual(set(p), {"chest", "back"}, sex)
            self.assertEqual(p["chest"]["side"], 1, sex)
            self.assertEqual(p["back"]["side"], -1, sex)

    def test_small_on_the_chest_bigger_on_the_back(self):
        for sex in ("m", "f"):
            p = prints(sex)
            self.assertLessEqual(p["chest"]["h"], 0.07, sex)                  # small: a left-chest logo size
            self.assertGreaterEqual(p["back"]["h"], 1.5 * p["chest"]["h"], sex)   # clearly bigger on the back

    def test_back_about_twice_the_chest(self):
        # fix round 1 (S4): Rohit asked for "bigger on the upper back"; the female back was only 1.56x her chest
        for sex in ("m", "f"):
            p = prints(sex)
            self.assertGreaterEqual(p["back"]["h"], 1.85 * p["chest"]["h"], sex)

    def test_male_chest_on_the_wearers_left_and_backs_centred(self):
        self.assertGreater(prints("m")["chest"]["x"], 0.04)                  # body's left is +x
        for sex in ("m", "f"):
            self.assertEqual(prints(sex)["back"]["x"], 0.0, sex)
        self.assertEqual(prints("f")["chest"]["x"], 0.0)


class Colours(unittest.TestCase):
    def test_ink_is_the_apps_dark_theme(self):
        src = open(THEME).read()
        graphite = src[src.index("val GraphiteColors"):]
        graphite = graphite[:graphite.index("\n)")]
        col = lambda k: re.search(k + r"\s*=\s*Color\(0xFF([0-9A-Fa-f]{6})\)", graphite).group(1)
        rgb = lambda h: tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
        self.assertEqual(logo.INK["figure"], rgb(col("ink")))
        self.assertEqual(logo.INK["accent"], rgb(col("accent")))
        self.assertEqual(logo.INK["ground"], rgb(col("inkMuted")))

    def test_print_lifts_off_both_tops(self):
        # WCAG-style contrast of the figure ink (at the print's opacity) over each top's colour, from the bake's
        # cloth colours (the slate tee and the teal racerback are the darker colourways)
        lin = lambda c: np.where(np.asarray(c) / 255 <= 0.04045, np.asarray(c) / 255 / 12.92,
                                 ((np.asarray(c) / 255 + 0.055) / 1.055) ** 2.4)
        lum = lambda l: float(np.dot(l, [0.2126, 0.7152, 0.0722]))
        import bake
        tops = {s: bake.CLOTH[s]["top"] for s in ("m", "f")}
        for s, top in tops.items():
            bg = lin(top)
            ink = (1 - logo.OPACITY) * bg + logo.OPACITY * lin(logo.INK["figure"])
            ratio = (lum(ink) + 0.05) / (lum(bg) + 0.05)
            self.assertGreater(ratio, 4.5, (s, top, ratio))


class Credit(unittest.TestCase):
    def test_attribution_names_the_logo_as_kitewise_and_outside_apache(self):
        txt = open(ATTRIBUTION).read()
        self.assertIn("Kinetry logo", txt)
        self.assertIn("Kitewise", txt)
        self.assertRegex(txt, r"not covered by the Apache License")


class Legibility(unittest.TestCase):
    def widths_mm(self, pr):
        mm_per_unit = pr["h"] * 1000 / BOX_H
        out = {"figure": min(logo.MARK["ring"]["w"], logo.MARK["body"]["w"]) * mm_per_unit}
        if pr.get("accent", True):
            out["accent"] = logo.MARK["arc"]["w"] * mm_per_unit
        if pr["ground"]:
            out["ground"] = logo.GROUND_W_PRINT * mm_per_unit
        return out

    def test_figure_strokes_hold_on_every_print(self):
        for sex in ("m", "f"):
            for pr in logo.PRINTS[sex]:
                self.assertGreaterEqual(self.widths_mm(pr)["figure"], 1.5 * TEXEL_MM, (sex, pr["name"]))

    def test_every_printed_layer_is_at_least_one_and_a_half_texels(self):
        for sex in ("m", "f"):
            for pr in logo.PRINTS[sex]:
                for layer, w in self.widths_mm(pr).items():
                    self.assertGreaterEqual(w, 1.5 * TEXEL_MM, (sex, pr["name"], layer, round(w, 2)))


if __name__ == "__main__":
    unittest.main()
