"""Tester (D1) pipeline tests: python3 -I -m unittest discover -s tools/diet-data/tests  (standard library only).

Small fixtures for the recipe maths (yield, oil absorption, servings, combos), the matches step, the ODbL
separation and the committed manifest. Search-ranking checks run on a real built pack when KINETRY_FOOD_PACK
points at an unpacked food-base-*.db (CI builds one in tools/diet-data/dist; otherwise they are skipped).
Known bugs are marked with @unittest.skip("BUG: ...") so they show in the output without failing the build.
"""
import glob
import json
import os
import re
import sqlite3
import sys
import tempfile
import tomllib
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.dirname(HERE)
ROOT = os.path.dirname(os.path.dirname(DATA))
sys.path.insert(0, os.path.join(DATA, "pipeline"))

import build  # noqa: E402
import match  # noqa: E402
import pack_sqlite  # noqa: E402
import recipes as rec  # noqa: E402
import select_foods as sel  # noqa: E402
from hindi_fold import fold, hinglish, read_vectors  # noqa: E402

SCHEMAS = os.path.join(ROOT, "feature", "diet", "schemas")
FOOD_SCHEMA = os.path.join(SCHEMAS, "app.klabs.kinetry.diet.data.pack.FoodPackDatabase", "1.json")
BARCODE_SCHEMA = os.path.join(SCHEMAS, "app.klabs.kinetry.diet.data.pack.BarcodePackDatabase", "1.json")
MANIFEST = os.path.join(ROOT, "feature", "diet", "src", "main", "assets", "diet", "manifest.json")


def src(fid, kcal, p, c, f, desc=None, fibre=0.0):
    return {"id": fid, "source": "SR Legacy", "sourceId": fid.split(":")[1], "description": desc or fid, "category": "",
            "kcal": kcal, "protein": p, "carbs": c, "fat": f, "fibre": fibre, "sugar": 0.0, "sodium": 0.0, "satfat": 0.0,
            "water": None, "portions": [], "quality": 3}


def recipe(rid, ingredients, yield_g, oil=0.0, fat_range=(0, 0), kind="dish", **kw):
    r = {"id": rid, "kind": kind, "ingredients": ingredients, "yield_g": yield_g, "oil_added_g": oil,
         "fat_range_g": list(fat_range), "name_en": kw.get("name_en", rid), "name_hi": kw.get("name_hi", "दाल"),
         "aliases": kw.get("aliases", []), "food_group": "MIXED", "diet": kw.get("diet", "veg"),
         "category": kw.get("category", "dal_legume"), "servings": kw.get("servings", [
             {"unit": "katori", "label_en": "1 katori", "label_hi": "1 कटोरी", "g": 150, "default": True}])}
    return r


MATCHES = {
    "rice": src("usda:1", 360.0, 7.0, 79.0, 0.6),
    "potato": src("usda:2", 77.0, 2.0, 17.0, 0.1),
    "oil": src("usda:3", 884.0, 0.0, 0.0, 100.0),
    "dal": src("usda:4", 340.0, 22.0, 60.0, 1.5, fibre=15.0),
    "water": None,
}


class RecipeYieldAndOilTest(unittest.TestCase):
    def test_water_gain_in_cooking_is_the_yield(self):
        # 100 g raw rice + 200 g water -> 300 g cooked: 360 kcal / 300 g = 120 kcal per 100 g.
        v = rec.compute([recipe("rice", [{"ing": "rice", "g": 100}, {"ing": "water", "g": 200, "role": "water"}], 300)], MATCHES)
        self.assertAlmostEqual(120.0, v["rice"]["kcal"])
        self.assertAlmostEqual(7.0 / 3, v["rice"]["protein"])
        self.assertAlmostEqual(0.0, v["rice"]["oil_g_per_100g"])

    def test_water_loss_concentrates(self):
        # 200 g raw potato roasted down to 150 g: 154 kcal / 150 g.
        v = rec.compute([recipe("roast", [{"ing": "potato", "g": 200}], 150)], MATCHES)
        self.assertAlmostEqual(154.0 / 1.5, v["roast"]["kcal"])

    def test_deep_fry_counts_the_absorbed_oil(self):
        # Fries: 100 g potato, 12 g oil absorbed (the fat line is what the food takes up), 70 g out of the pan.
        r = recipe("fries", [{"ing": "potato", "g": 100}, {"ing": "oil", "g": 12, "role": "fat"}], 70, oil=12, fat_range=(8, 18))
        v = rec.compute([r], MATCHES)
        total = 77.0 + 0.12 * 884.0
        self.assertAlmostEqual(total / 0.7, v["fries"]["kcal"])
        self.assertAlmostEqual(12 * 100 / 70, v["fries"]["oil_g_per_100g"])
        self.assertAlmostEqual((total - 4 * 9) / 0.7, v["fries"]["kcal_low"])
        self.assertAlmostEqual((total + 6 * 9) / 0.7, v["fries"]["kcal_high"])
        self.assertLessEqual(v["fries"]["kcal_low"], v["fries"]["kcal"])
        self.assertLessEqual(v["fries"]["kcal"], v["fries"]["kcal_high"])

    def test_kcal_low_never_goes_negative(self):
        # Almost only oil, and a range down to none: the low end is clamped at 0, not negative.
        r = recipe("tadka", [{"ing": "oil", "g": 10, "role": "fat"}], 10, oil=10, fat_range=(0, 10))
        self.assertGreaterEqual(rec.compute([r], MATCHES)["tadka"]["kcal_low"], 0.0)

    def test_water_line_with_another_key_and_no_match_is_fine(self):
        m = dict(MATCHES, stock=None)
        r = recipe("soup", [{"ing": "dal", "g": 50}, {"ing": "stock", "g": 450, "role": "water"}], 500)
        self.assertAlmostEqual(34.0, rec.compute([r], m)["soup"]["kcal"])

    def test_unknown_and_unmatched_ingredients_are_both_listed(self):
        rs = [recipe("a", [{"ing": "nope", "g": 10}], 10), recipe("b", [{"ing": "khoya", "g": 10}], 10)]
        with self.assertRaises(SystemExit) as cm:
            rec.compute(rs, dict(MATCHES, khoya=None))
        msg = str(cm.exception)
        self.assertIn("a: unknown ingredient nope", msg)
        self.assertIn("b: ingredient khoya is unmatched", msg)

    def test_fibre_and_missing_nutrients(self):
        # A source food without sugar/sodium contributes 0 for them rather than failing.
        m = dict(MATCHES, bare={"kcal": 100.0, "protein": 5.0, "carbs": 15.0, "fat": 2.0})
        v = rec.compute([recipe("x", [{"ing": "dal", "g": 100}, {"ing": "bare", "g": 100}], 400)], m)
        self.assertAlmostEqual(15.0 / 4, v["x"]["fibre"])
        self.assertAlmostEqual(0.0, v["x"]["sugar"])


class ComboTest(unittest.TestCase):
    def test_combo_is_the_gram_weighted_mean_and_order_does_not_matter(self):
        rice = recipe("rice", [{"ing": "rice", "g": 100}, {"ing": "water", "g": 200, "role": "water"}], 300)
        dal = recipe("dal", [{"ing": "dal", "g": 100}, {"ing": "water", "g": 390, "role": "water"}, {"ing": "oil", "g": 10, "role": "fat"}],
                     500, oil=10, fat_range=(5, 20))
        plate = {"id": "plate", "kind": "combo", "components": [{"recipe": "rice", "g": 200}, {"recipe": "dal", "g": 150}],
                 "yield_g": 350, "oil_added_g": 0, "fat_range_g": [0, 0]}
        v1 = rec.compute([plate, rice, dal], MATCHES)  # combo listed before its parts
        v2 = rec.compute([rice, dal, plate], MATCHES)
        for k in v1["plate"]:
            self.assertAlmostEqual(v1["plate"][k], v2["plate"][k], msg=k)
        want = (v1["rice"]["kcal"] * 200 + v1["dal"]["kcal"] * 150) / 350
        self.assertAlmostEqual(want, v1["plate"]["kcal"])
        self.assertAlmostEqual((v1["rice"]["kcal_low"] * 200 + v1["dal"]["kcal_low"] * 150) / 350, v1["plate"]["kcal_low"])
        self.assertAlmostEqual(v1["dal"]["oil_g_per_100g"] * 150 / 350, v1["plate"]["oil_g_per_100g"])

    def test_combo_of_combos(self):
        rice = recipe("rice", [{"ing": "rice", "g": 100}, {"ing": "water", "g": 200, "role": "water"}], 300)
        half = {"id": "half", "kind": "combo", "components": [{"recipe": "rice", "g": 100}], "yield_g": 100, "oil_added_g": 0, "fat_range_g": [0, 0]}
        big = {"id": "big", "kind": "combo", "components": [{"recipe": "half", "g": 50}, {"recipe": "rice", "g": 50}], "yield_g": 100,
               "oil_added_g": 0, "fat_range_g": [0, 0]}
        v = rec.compute([big, half, rice], MATCHES)
        self.assertAlmostEqual(120.0, v["big"]["kcal"])


class KinRowsTest(unittest.TestCase):
    """What the computed values become in the pack: servings, default portion, popularity, names."""

    def rows(self, recipes, popularity=None):
        values = rec.compute(recipes, MATCHES)
        return build.kin_rows(recipes, values, popularity or {})

    def test_servings_become_portions_and_the_default_is_marked(self):
        r = recipe("roti", [{"ing": "rice", "g": 30}, {"ing": "water", "g": 20, "role": "water"}], 40, servings=[
            {"unit": "roti", "size": "S", "label_en": "1 small roti", "label_hi": "1 छोटी रोटी", "g": 30},
            {"unit": "roti", "size": "M", "label_en": "1 roti", "label_hi": "1 रोटी", "g": 40, "default": True},
            {"unit": "roti", "size": "L", "label_en": "1 large roti", "label_hi": "1 बड़ी रोटी", "g": 55}])
        foods, portions, next_pid = self.rows([r])
        f = foods[0]
        self.assertEqual("kin:roti", f["id"])
        self.assertEqual(4, next_pid)
        self.assertEqual([30.0, 40.0, 55.0], [p["grams"] for p in portions])
        self.assertEqual(["S", "M", "L"], [p["sizeTag"] for p in portions])
        default = next(p for p in portions if p["id"] == f["defaultPortionId"])
        self.assertEqual(40.0, default["grams"])
        # Per serving = per 100 g × grams / 100: 30 g rice (108 kcal) in a 40 g roti -> 1 roti is 108 kcal.
        self.assertAlmostEqual(108.0, f["kcal"] * default["grams"] / 100, delta=0.1)
        self.assertAlmostEqual(270.0, f["kcal"], delta=0.05)

    def test_popularity_defaults_by_kind_and_overrides(self):
        a = recipe("a", [{"ing": "rice", "g": 10}], 10, kind="staple")
        b = recipe("b", [{"ing": "rice", "g": 10}], 10, kind="dish")
        c = {**recipe("c", [], 10, kind="combo"), "components": [{"recipe": "a", "g": 10}]}
        foods, _, _ = self.rows([a, b, c], popularity={"b": 999})
        pop = {f["id"]: f["popularity"] for f in foods}
        self.assertEqual({"kin:a": 600, "kin:b": 999, "kin:c": 450}, pop)
        isdish = {f["id"]: f["isDish"] for f in foods}
        self.assertEqual({"kin:a": 0, "kin:b": 1, "kin:c": 1}, isdish)

    def test_names_aliases_and_tags(self):
        r = recipe("dal-tadka", [{"ing": "dal", "g": 100}, {"ing": "oil", "g": 5, "role": "fat"}], 400, oil=5, fat_range=(2, 10),
                   name_en="Dal Tadka", name_hi="दाल तड़का", aliases=["Daal Tadka", "dal tadka", "दाल तड़का", "तड़का दाल"], diet="veg")
        drink = recipe("chaas", [{"ing": "rice", "g": 1}], 100, category="drink", diet="veg")
        egg = recipe("anda", [{"ing": "rice", "g": 1}], 100, diet="egg")
        foods, _, _ = self.rows([r, drink, egg])
        f = {x["id"]: x for x in foods}
        dt = f["kin:dal-tadka"]
        self.assertEqual(fold("दाल तड़का"), dt["nameHiFold"])
        words = dt["aliases"]
        self.assertIn("dal tadka", words)
        self.assertIn("daal tadka", words)            # lower-cased
        self.assertIn(fold("तड़का दाल"), words)        # Devanagari aliases folded
        self.assertEqual("VEG", dt["dietTag"])
        self.assertEqual(5, dt["quality"])
        self.assertAlmostEqual(1.25, dt["oilGPer100g"])
        self.assertEqual("EGG", f["kin:anda"]["dietTag"])
        self.assertIsNone(f["kin:anda"]["oilGPer100g"], "no added oil -> no oil level")
        self.assertEqual(1, f["kin:chaas"]["isLiquid"])
        self.assertEqual(1.0, f["kin:chaas"]["densityGPerMl"])

    def test_aliases_are_deduplicated_after_folding(self):
        self.assertEqual("dal tadka " + fold("तड़का"), sel.aliases_for(["Dal Tadka", "dal tadka", " DAL TADKA ", "तड़का", "तड़का"]))


class RealRecipesTest(unittest.TestCase):
    """Every committed recipe through the maths with stand-in ingredient values (the real ones need downloads)."""

    @classmethod
    def setUpClass(cls):
        cls.registry, cls.recipes = rec.load_recipes(os.path.join(DATA, "recipes"))

    def test_every_recipe_computes_with_low_le_mid_le_high(self):
        stand_in = {k: (None if e.get("source") == "none" else src(f"usda:{i}", 4 * 10 + 4 * 20 + 9 * 5, 10, 20, 5))
                    for i, (k, e) in enumerate(sorted(self.registry.items()))}
        values = rec.compute(self.recipes, stand_in)
        self.assertEqual({r["id"] for r in self.recipes}, set(values))
        for rid, v in values.items():
            self.assertGreaterEqual(v["kcal"], 0, rid)
            self.assertLessEqual(v["kcal_low"], v["kcal"] + 1e-9, rid)
            self.assertLessEqual(v["kcal"], v["kcal_high"] + 1e-9, rid)
            self.assertGreaterEqual(v["oil_g_per_100g"], 0, rid)

    def test_every_recipe_ingredient_is_in_the_registry_and_in_matches(self):
        with open(os.path.join(DATA, "matches.toml"), "rb") as f:
            decisions = tomllib.load(f)
        for r in self.recipes:
            for line in r.get("ingredients", []):
                self.assertIn(line["ing"], self.registry, r["id"])
        self.assertEqual(set(self.registry), set(decisions), "matches.toml has one decision per registry ingredient")
        for k, d in decisions.items():
            self.assertNotEqual("unmatched", d["how"], k)
            if d["how"] != "none":
                self.assertRegex(d.get("id", ""), r"^(usda:\d+|cofid:\d+-\d+[A-Za-z]?)$", k)

    def test_roti_family_has_the_hinglish_names(self):
        roti = next(r for r in self.recipes if r["id"] == "roti")
        words = {a.lower() for a in roti["aliases"]}
        for w in ("chapati", "phulka", "fulka", "चपाती", "फुलका"):
            self.assertIn(w, words)

    def test_every_dal_dish_is_found_by_the_daal_spelling(self):
        # Fixed by Hinglish keys rather than by listing every spelling in every recipe: search ORs each typed
        # word with its key (daal/dhal -> dal) and the pack's search words carry the keys of the names.
        for typed in ("daal", "dhal", "dhaal", "dal"):
            self.assertEqual("dal", hinglish(typed))
        for r in self.recipes:
            words = (r["name_en"] + " " + " ".join(r.get("aliases", []))).lower()
            if re.search(r"\bdal\b", words):
                built = set(sel.aliases_for([r["name_en"]] + list(r.get("aliases", [])), names=[r["name_en"]]).split())
                self.assertIn(hinglish("daal"), built, r["id"])

    def test_servings_have_household_grams(self):
        for r in self.recipes:
            for s in r["servings"]:
                self.assertGreater(s["g"], 0, r["id"])
                self.assertLess(s["g"], 1000, r["id"])
            self.assertEqual(1, sum(1 for s in r["servings"] if s.get("default")), r["id"])


class MatchesAppliedTest(unittest.TestCase):
    def idx(self):
        return match.Index({"sr": [src("usda:10", 358, 24, 63, 2, desc="Lentils, pink or red, raw"),
                                   src("usda:11", 350, 25, 60, 1, desc="Lentils, raw")],
                            "foundation": [], "fndds": [], "cofid": []})

    def test_a_manual_decision_wins_over_the_exact_lookup(self):
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "Lentils, pink or red, raw", "needs_match": True}}
        m, d, p = match.match_registry(reg, self.idx(), previous={"masoor": {"how": "manual", "id": "usda:11"}})
        self.assertEqual("usda:11", m["masoor"]["id"])
        self.assertEqual("manual", d["masoor"]["how"])
        self.assertEqual([], p)

    def test_a_verified_id_wins_over_the_query(self):
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "Lentils, pink or red, raw", "needs_match": False, "fdc_id": 11}}
        m, d, _ = match.match_registry(reg, self.idx(), previous={})
        self.assertEqual(("usda:11", "verified"), (m["masoor"]["id"], d["masoor"]["how"]))

    def test_an_exact_decision_in_matches_toml_is_looked_up_again(self):
        # Only manual/reviewed decisions are kept; an old "exact" one follows the current source file.
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "Lentils, pink or red, raw", "needs_match": True}}
        m, _, _ = match.match_registry(reg, self.idx(), previous={"masoor": {"how": "exact", "id": "usda:11"}})
        self.assertEqual("usda:10", m["masoor"]["id"])

    def test_a_manual_id_that_no_longer_exists_is_reported(self):
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "Lentils, pink or red, raw", "needs_match": True}}
        m, d, p = match.match_registry(reg, self.idx(), previous={"masoor": {"how": "manual", "id": "usda:999"}})
        self.assertTrue(p, "a stale manual id must be reported")

    def test_matched_values_are_the_ones_the_recipes_use(self):
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "lentils,  PINK or red, raw", "needs_match": True},
               "water": {"source": "none"}}
        m, d, p = match.match_registry(reg, self.idx(), previous={})
        v = rec.compute([recipe("masoor-dal", [{"ing": "masoor", "g": 100}, {"ing": "water", "g": 300, "role": "water"}], 400)], m)
        self.assertAlmostEqual(358 / 4, v["masoor-dal"]["kcal"])
        with tempfile.TemporaryDirectory() as t:
            path = os.path.join(t, "matches.toml")
            match.write_toml(path, d)
            with open(path, "rb") as f:
                back = tomllib.load(f)
            # Round trip: the written file, used as `previous`, gives the same matches.
            m2, _, _ = match.match_registry(reg, self.idx(), previous=back)
            self.assertEqual(m["masoor"]["id"], m2["masoor"]["id"])
            self.assertEqual({"how": "none"}, back["water"])

    def test_write_toml_escapes_quotes_and_backslashes(self):
        with tempfile.TemporaryDirectory() as t:
            path = os.path.join(t, "m.toml")
            match.write_toml(path, {"x": {"how": "exact", "id": "usda:1", "description": 'Cheese, "paneer" \\ style'}})
            with open(path, "rb") as f:
                self.assertEqual('Cheese, "paneer" \\ style', tomllib.load(f)["x"]["description"])


@unittest.skipUnless(os.path.exists(FOOD_SCHEMA) and os.path.exists(BARCODE_SCHEMA), "needs the exported Room schemas")
class OdblSeparationTest(unittest.TestCase):
    def test_the_two_schemas_share_no_data_table(self):
        food = {e["tableName"] for e in pack_sqlite.load_schema(FOOD_SCHEMA)["entities"]}
        bar = {e["tableName"] for e in pack_sqlite.load_schema(BARCODE_SCHEMA)["entities"]}
        self.assertEqual({"pack_info"}, food & bar)
        self.assertNotIn("product", food)

    def test_texts_keep_the_licences_apart(self):
        self.assertNotIn("Open Food Facts", build.ATTRIBUTION)
        self.assertNotIn("ODbL", build.ATTRIBUTION)
        self.assertIn("ODbL", build.ODBL)
        self.assertIn("DbCL", build.ODBL)
        self.assertIn("tools/diet-data/pipeline/build.py", build.BUILD_MD)  # ODbL 4.6: how to rebuild

    def test_committed_manifest_keeps_the_barcode_pack_separate(self):
        with open(MANIFEST, encoding="utf-8") as f:
            m = json.load(f)
        by_id = {p["id"]: p for p in m["packs"]}
        base, bar = by_id["food-base"], by_id.get("food-barcode-in")
        self.assertNotIn("ODbL", base["licence"])
        if bar:
            self.assertIn("ODbL", bar["licence"])
            self.assertNotEqual(base["file"], bar["file"])
            self.assertNotEqual(base["sha256"], bar["sha256"])
            self.assertEqual(pack_sqlite.load_schema(BARCODE_SCHEMA)["identityHash"], bar["roomIdentityHash"])
        self.assertEqual(pack_sqlite.load_schema(FOOD_SCHEMA)["identityHash"], base["roomIdentityHash"])

    def test_a_built_base_pack_has_no_barcode_rows(self):
        with tempfile.TemporaryDirectory() as t:
            build.build_fixture(t)
            c = sqlite3.connect(os.path.join(t, "fixture-base.db"))
            try:
                tables = {r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
                self.assertNotIn("product", tables)
                self.assertEqual(0, c.execute("SELECT COUNT(*) FROM food WHERE source NOT IN ('kinetry', 'usda', 'cofid')").fetchone()[0])
            finally:
                c.close()


class CommittedManifestTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with open(MANIFEST, encoding="utf-8") as f:
            cls.m = json.load(f)
        with open(os.path.join(ROOT, "core", "net", "allowed-hosts.txt"), encoding="utf-8") as f:
            cls.hosts = {l.strip() for l in f if l.strip() and not l.startswith("#")}

    def test_urls_are_ones_the_app_will_fetch(self):
        for p in self.m["packs"]:
            self.assertTrue(p["urls"], p["id"])
            u = p["urls"][0]
            self.assertRegex(u, r"^https://[a-z.]+/[^?#@]+$", u)
            host = u.split("/")[2]
            self.assertIn(host, self.hosts, u)
            self.assertEqual(p["file"], u.rsplit("/", 1)[1], "URL names the file")
            self.assertIn(f"/releases/download/{self.m['release']}/", u)
            self.assertNotIn("/", p["file"])
            self.assertNotIn("..", p["file"])

    def test_sizes_hashes_and_caps(self):
        hard_cap, hard_cap_unpacked = 64 * 1024 * 1024, 256 * 1024 * 1024
        for p in self.m["packs"]:
            self.assertRegex(p["sha256"], r"^[0-9a-f]{64}$")
            self.assertGreater(p["size"], 0)
            self.assertLessEqual(p["size"], hard_cap)
            if p["file"].endswith(".gz"):
                self.assertRegex(p.get("unpackedSha256") or "", r"^[0-9a-f]{64}$", "a .gz needs its unpacked hash")
                self.assertLessEqual(p["unpackedSize"], hard_cap_unpacked)
                self.assertGreater(p["unpackedSize"], p["size"])
        by_id = {p["id"]: p for p in self.m["packs"]}
        self.assertLessEqual(by_id["food-base"]["size"], 8_000_000)
        if "food-barcode-in" in by_id:
            self.assertLessEqual(by_id["food-barcode-in"]["size"], 5_000_000)

    def test_versions_agree(self):
        self.assertEqual(1, self.m["schema"])
        self.assertEqual(build.COMPAT, self.m["compat"])
        self.assertEqual(f"data-v{self.m['dataVersion']}", self.m["release"])
        for p in self.m["packs"]:
            self.assertEqual(self.m["dataVersion"], p["version"])
            self.assertIn(f"-v{p['version']}-s{p['roomSchemaVersion']}", p["file"])


@unittest.skipUnless(os.path.exists(FOOD_SCHEMA), "needs the exported Room schema")
class PackSqliteEdgeTest(unittest.TestCase):
    def food_row(self, fid, **kw):
        row = {"id": fid, "source": "kinetry", "sourceId": fid, "nameEn": fid, "nameHi": None, "nameHiFold": None,
               "nameHiLatn": None, "aliases": "", "foodGroup": "OTHER", "dietTag": "UNKNOWN", "isDish": 0, "isLiquid": 0,
               "densityGPerMl": None, "kcal": 100.0, "proteinG": 1.0, "carbsG": 1.0, "fatG": 1.0, "fibreG": 0.0,
               "sugarG": None, "sodiumMg": None, "satFatG": None, "kcalLow": None, "kcalHigh": None, "oilGPer100g": None,
               "quality": 1, "popularity": 0, "defaultPortionId": None}
        row.update(kw)
        return row

    def test_extra_keys_are_ignored_and_quotes_in_text_survive(self):
        with tempfile.TemporaryDirectory() as t:
            p = os.path.join(t, "x.db")
            pack_sqlite.build(p, FOOD_SCHEMA, [("food", [self.food_row("kin:a", nameEn="Kaju \"katli\" 'barfi'", extra="ignored")])], fts="food_fts")
            c = sqlite3.connect(p)
            try:
                self.assertEqual("Kaju \"katli\" 'barfi'", c.execute("SELECT nameEn FROM food").fetchone()[0])
                self.assertEqual("ok", c.execute("PRAGMA integrity_check").fetchone()[0])
            finally:
                c.close()

    def test_duplicate_food_ids_fail_the_build(self):
        with tempfile.TemporaryDirectory() as t:
            with self.assertRaises(sqlite3.IntegrityError):
                pack_sqlite.build(os.path.join(t, "x.db"), FOOD_SCHEMA, [("food", [self.food_row("kin:a"), self.food_row("kin:a")])], fts="food_fts")

    def test_hindi_prefix_match_is_per_word(self):
        rows = [self.food_row("kin:moong-dal", nameEn="Moong dal", nameHi="मूँग दाल", nameHiFold=fold("मूँग दाल"), popularity=850),
                self.food_row("kin:peanuts", nameEn="Roasted peanuts", nameHi="मूंगफली", nameHiFold=fold("मूंगफली"), popularity=730)]
        with tempfile.TemporaryDirectory() as t:
            p = os.path.join(t, "x.db")
            pack_sqlite.build(p, FOOD_SCHEMA, [("food", rows)], fts="food_fts")
            c = sqlite3.connect(p)
            try:
                q = lambda m: [r[0] for r in c.execute(  # noqa: E731
                    "SELECT food.id FROM food JOIN food_fts ON food.rowid = food_fts.rowid WHERE food_fts MATCH ? "
                    "ORDER BY food.popularity DESC, food.quality DESC, length(food.nameEn)", (m,))]
                self.assertEqual(["kin:peanuts"], q(fold("मूंगफली") + "*"))
                self.assertEqual(["kin:moong-dal", "kin:peanuts"], q(fold("मूंग") + "*"), "prefix: मूंग* also matches मूंगफली")
                self.assertEqual(["kin:moong-dal"], q('"' + fold("मूंग") + '"'), "a whole-word match finds only moong")
            finally:
                c.close()


# ---------- search ranking on a real built pack ----------

def _pack_path():
    p = os.environ.get("KINETRY_FOOD_PACK")
    if p and os.path.exists(p):
        return p
    found = sorted(glob.glob(os.path.join(DATA, "dist", "food-base-v*-s1.db")))
    return found[-1] if found else None


_PUNCT = re.compile(r"[\s!-/:-@\[-`{-~।॥]+")  # Java's \p{Punct} is ASCII punctuation only, as in HindiFold.ftsQuery


def search_words(typed):
    """Python copy of HindiFold.searchWords (Kotlin)."""
    words = [w for w in _PUNCT.split(fold(typed)) if w]
    words = ["".join(ch for ch in w if ch.isalnum() or 0x0900 <= ord(ch) <= 0x097F) for w in words]
    words = [w for w in words if w]
    return [w for i, w in enumerate(words) if i == 0 or len(w) > 1]


def prefix_key(word, key):
    """Python copy of HindiFold.prefixKey (Kotlin): a half-typed last word ending in a single a/e/o drops it."""
    if key == word or len(word) < 3:
        return key
    last = word[-1]
    if last not in "aeo" or word[-2] == last:
        return key
    shorter = hinglish(word[:-1])
    return shorter if len(shorter) >= 2 else key


def search_query(typed):
    """Python copy of HindiFold.query (Kotlin): (match, whole, keys, text, first) or None."""
    words = search_words(typed)
    if not words:
        return None
    keys = [hinglish(w) for w in words]
    prefix = keys[:-1] + [prefix_key(words[-1], keys[-1])]
    return " ".join(k + "*" for k in prefix), " ".join(words), " ".join(keys), " ".join(words), words[0]


def fts_query(typed):
    """Python copy of HindiFold.ftsQuery (Kotlin), to run the app's exact search on a built pack."""
    q = search_query(typed)
    return q[0] if q else None


# The exact SQL of FoodPackDao.search (feature/diet, FoodPackDatabase.kt): keep the two equal.
SEARCH_SQL = """SELECT food.id FROM food JOIN (
             SELECT f.rowid AS hit, CASE
               WHEN f.nameEn LIKE :text OR f.nameEn LIKE :text || ' (%' OR f.nameEn LIKE :text || ',%'
                 OR f.nameEn LIKE :text || ' /%' OR f.nameEn LIKE '% / ' || :text
                 OR f.nameEn LIKE :text || 's' OR f.nameEn LIKE :text || 's,%' OR f.nameEn LIKE :text || 's (%'
                 OR f.nameHiFold = :text OR f.nameHiFold LIKE :text || ' (%' OR f.nameHiLatn LIKE :text THEN 0
               WHEN instr(f.nameEn, '(') > 0 AND substr(f.nameEn, instr(f.nameEn, '(')) LIKE '%' || :first || '%'
                 AND ' ' || replace(replace(replace(substr(f.nameEn, 1, instr(f.nameEn, '(') - 1), ',', ' '), '/', ' '), '-', ' ') NOT LIKE '% ' || :first || '%'
                 AND ' ' || replace(f.aliases, lower(f.nameEn), ' ') NOT LIKE '% ' || :first || '%'
                 AND ' ' || coalesce(f.nameHiFold, '') || ' ' || coalesce(f.nameHiLatn, '') NOT LIKE '% ' || :first || '%' THEN 5
               WHEN f.rowid IN (SELECT rowid FROM food_fts WHERE food_fts MATCH :whole) THEN 1
               WHEN f.nameEn LIKE :first || '%' OR f.nameHiFold LIKE :first || '%' OR f.nameHiLatn LIKE :first || '%' THEN 2
               WHEN f.rowid IN (SELECT rowid FROM food_fts WHERE food_fts MATCH :keys) THEN 3
               ELSE 4
             END AS tier
             FROM food AS f JOIN food_fts ON f.rowid = food_fts.rowid
             WHERE food_fts MATCH :match
           ) AS t ON food.rowid = t.hit
           ORDER BY CASE WHEN t.tier <= 1 THEN food.source = 'kinetry' ELSE 0 END DESC, t.tier,
             food.popularity DESC, food.quality DESC, length(food.nameEn)
           LIMIT :limit"""


class SearchSqlMatchesTheDaoTest(unittest.TestCase):
    def test_the_python_sql_is_the_kotlin_sql(self):
        kt = os.path.join(ROOT, "feature", "diet", "src", "main", "kotlin", "app", "klabs", "kinetry", "diet", "data", "pack", "FoodPackDatabase.kt")
        with open(kt, encoding="utf-8") as f:
            src = f.read()
        body = SEARCH_SQL.replace("SELECT food.id FROM", "SELECT food.* FROM")
        self.assertIn(body, src, "SEARCH_SQL differs from FoodPackDao.search")

    def test_hinglish_matches_the_shared_vectors(self):
        for a, b in read_vectors(os.path.join(DATA, "hinglish_vectors.tsv")):
            self.assertEqual(b, hinglish(a), a)


@unittest.skipUnless(_pack_path(), "set KINETRY_FOOD_PACK to an unpacked food-base pack (or build one into dist/)")
class RealPackSearchTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.c = sqlite3.connect(_pack_path())

    @classmethod
    def tearDownClass(cls):
        cls.c.close()

    def ids(self, typed, limit=50):
        q = search_query(typed)
        if q is None:
            return []
        match, whole, keys, text, first = q
        return [r[0] for r in self.c.execute(SEARCH_SQL, {"match": match, "whole": whole, "keys": keys, "text": text, "first": first, "limit": limit})]

    def test_the_python_query_matches_the_kotlin_vectors(self):
        self.assertEqual("दाल* तडका*", fts_query("दाल तड़का"))
        self.assertEqual("dal* tadka*", fts_query("Daal tadka"))
        self.assertEqual("cof*", fts_query("coffe"))
        self.assertEqual("cofi*", fts_query("coffee"))
        self.assertEqual("rice* white*", fts_query("  Rice, white "))
        self.assertIsNone(fts_query(" \"*( "))

    def test_staples_come_first_for_common_queries(self):
        for typed, first in [("roti", "kin:roti"), ("रोटी", "kin:roti"), ("chapati", "kin:roti"), ("chapathi", "kin:roti"),
                             ("phulka", "kin:roti"), ("fulka", "kin:roti"), ("चपाती", "kin:roti"), ("फुलका", "kin:roti"),
                             ("rice", "kin:steamed-rice"), ("chawal", "kin:steamed-rice"), ("चावल", "kin:steamed-rice"),
                             ("dal", "kin:dal-tadka"), ("दाल", "kin:dal-tadka"), ("daal", "kin:dal-tadka"),
                             ("egg", "kin:boiled-egg"), ("anda", "kin:boiled-egg"), ("अंडा", "kin:boiled-egg"),
                             ("paneer", "kin:paneer"), ("पनीर", "kin:paneer"), ("dahi", "kin:curd"), ("curd", "kin:curd"),
                             ("दही", "kin:curd"), ("chai", "kin:masala-chai"), ("चाय", "kin:masala-chai"), ("idli", "kin:idli"),
                             ("dosa", "kin:plain-dosa"), ("poha", "kin:poha"), ("rajma", "kin:rajma"), ("chole", "kin:chole"),
                             ("मूंग", "kin:moong-dal"), ("मूँग", "kin:moong-dal"), ("moong", "kin:moong-dal")]:
            got = self.ids(typed, 5)
            self.assertTrue(got, f"{typed}: no results")
            self.assertEqual(first, got[0], f"{typed}: {got}")

    def test_kinetry_dishes_outrank_source_foods_for_staple_words(self):
        for typed in ("roti", "rice", "dal", "dosa", "idli", "egg", "paneer"):
            got = self.ids(typed, 8)
            kinds = [i.startswith("kin:") for i in got]
            self.assertTrue(kinds[0], f"{typed}: {got}")
            self.assertEqual(sorted(kinds, reverse=True), kinds, f"{typed}: a source food above a Kinetry dish: {got}")

    def test_hindi_prefix_moongphali_finds_only_peanuts(self):
        got = self.ids("मूंगफली")
        self.assertEqual("kin:roasted-peanuts", got[0])
        self.assertNotIn("kin:moong-dal", got)

    def test_whole_word_matches_rank_above_prefix_only_matches(self):
        for typed in ("मूंग", "moong"):
            got = self.ids(typed, 10)
            self.assertIn("kin:moong-dal-chilla", got, f"{typed}: {got}")
            if "kin:roasted-peanuts" in got:  # a prefix-only match may also fall out of the top 10
                self.assertLess(got.index("kin:moong-dal-chilla"), got.index("kin:roasted-peanuts"), f"{typed}: {got}")

    def test_milk_shows_milk_first(self):
        self.assertEqual("kin:milk-toned", self.ids("milk", 3)[0])

    def test_daal_and_dhal_find_the_same_dals_as_dal(self):
        dal = {i for i in self.ids("dal") if i.startswith("kin:") and "dal" in i}
        self.assertLessEqual(dal, set(self.ids("daal")))
        self.assertLessEqual(dal, set(self.ids("dhal")))

    def test_two_word_queries_are_and(self):
        # "dal chawal" finds the plate; words of two different foods find nothing (search offers Quick add).
        self.assertEqual("kin:dal-chawal", self.ids("dal chawal")[0])
        self.assertEqual([], self.ids("roti dal"))

    def test_sugar_puts_a_sugars_row_in_the_top_3(self):
        # D1 R1: match quality beats the Kinetry boost; "(no sugar)" / "with sugar" qualifiers rank last.
        got = self.ids("sugar", 3)
        names = [self.c.execute("SELECT nameEn FROM food WHERE id = ?", (i,)).fetchone()[0] for i in got]
        self.assertTrue(any(n.lower().startswith("sugars") for n in names), names)
        self.assertNotIn("kin:black-coffee", self.ids("sugar", 10))

    def test_multi_word_hinglish_is_and(self):
        # D1 R3: "daal tadka" finds only tadka dishes, in any query syntax (no OR in the expression).
        got = self.ids("daal tadka")
        self.assertTrue(got)
        self.assertEqual("kin:dal-tadka", got[0])
        for i in got:
            self.assertIn("tad", self.c.execute("SELECT aliases || ' ' || lower(nameEn) FROM food WHERE id = ?", (i,)).fetchone()[0], got)

    def test_a_half_typed_word_keeps_its_matches(self):
        # "coffe" (key "cofe") still finds coffee, whose key is "cofi".
        self.assertTrue(any("coffee" in i or i.startswith(("usda", "cofid")) for i in self.ids("coffe", 5)))
        self.assertLessEqual(set(self.ids("coffee", 200)) & {"kin:black-coffee"}, set(self.ids("coffe", 200)))

    def test_every_kinetry_dish_is_found_by_its_hindi_name_and_its_english_name(self):
        rows = self.c.execute("SELECT id, nameEn, nameHi FROM food WHERE id LIKE 'kin:%'").fetchall()
        self.assertGreaterEqual(len(rows), 20)
        for fid, en, hi in rows:
            self.assertIn(fid, self.ids(hi, 200), f"{fid} by {hi}")
            self.assertIn(fid, self.ids(en, 200), f"{fid} by {en}")

    def test_household_servings_are_plausible(self):
        # kcal for the default serving, per food-data.md ranges (wide on purpose: estimates, not targets).
        bands = {"kin:roti": (70, 140), "kin:steamed-rice": (150, 260), "kin:dal-tadka": (90, 250), "kin:boiled-egg": (60, 90),
                 "kin:idli": (40, 90), "kin:plain-dosa": (120, 250), "kin:samosa": (130, 320), "kin:masala-chai": (50, 130),
                 "kin:curd": (50, 120), "kin:poha": (200, 400), "kin:chicken-biryani": (350, 700)}
        for fid, (lo, hi) in bands.items():
            r = self.c.execute("SELECT f.kcal, p.grams FROM food f JOIN portion p ON p.id = f.defaultPortionId WHERE f.id = ?", (fid,)).fetchone()
            self.assertIsNotNone(r, fid)
            kcal = r[0] * r[1] / 100
            self.assertTrue(lo <= kcal <= hi, f"{fid}: {kcal:.0f} kcal per default serving, expected {lo}-{hi}")

    def test_pack_invariants(self):
        c = self.c
        self.assertEqual("ok", c.execute("PRAGMA quick_check").fetchone()[0])
        self.assertEqual(c.execute("SELECT COUNT(*) FROM food").fetchone()[0], c.execute("SELECT COUNT(*) FROM food_fts").fetchone()[0])
        self.assertLessEqual(c.execute("SELECT COUNT(*) FROM food").fetchone()[0], sel.MAX_FOODS)
        self.assertEqual(0, c.execute("SELECT COUNT(*) FROM food WHERE kcalLow > kcal OR kcalHigh < kcal").fetchone()[0])
        self.assertEqual(0, c.execute("SELECT COUNT(*) FROM food f WHERE defaultPortionId IS NOT NULL AND NOT EXISTS "
                                      "(SELECT 1 FROM portion p WHERE p.id = f.defaultPortionId AND p.foodId = f.id)").fetchone()[0])
        self.assertEqual(0, c.execute("SELECT COUNT(*) FROM food WHERE id LIKE 'kin:%' AND (nameHi IS NULL OR nameHi = '')").fetchone()[0])
        self.assertEqual(0, c.execute("SELECT COUNT(*) FROM portion WHERE grams <= 0").fetchone()[0])
        tables = {r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
        self.assertNotIn("product", tables, "no Open Food Facts rows in the base pack")


if __name__ == "__main__":
    unittest.main()
