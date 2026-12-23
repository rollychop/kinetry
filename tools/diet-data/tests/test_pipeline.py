"""Pipeline tests: python3 -I -m unittest discover -s tools/diet-data/tests  (standard library only)."""
import gzip
import hashlib
import json
import os
import sqlite3
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.dirname(HERE)
ROOT = os.path.dirname(os.path.dirname(DATA))
sys.path.insert(0, os.path.join(DATA, "pipeline"))

import barcode  # noqa: E402
import cofid  # noqa: E402
import match  # noqa: E402
import pack_sqlite  # noqa: E402
import publish  # noqa: E402
import recipes as rec  # noqa: E402
import select_foods as sel  # noqa: E402
from hindi_fold import fold, read_vectors  # noqa: E402

FOOD_SCHEMA = os.path.join(ROOT, "feature", "diet", "schemas", "app.klabs.kinetry.diet.data.pack.FoodPackDatabase", "1.json")


def food(fid, desc, kcal, p, c, f, source="SR Legacy", category="Legumes and Legume Products", **kw):
    d = {"id": fid, "source": source, "sourceId": fid.split(":")[1], "description": desc, "category": category,
         "kcal": kcal, "protein": p, "carbs": c, "fat": f, "fibre": kw.get("fibre", 0.0), "sugar": None,
         "sodium": kw.get("sodium"), "satfat": None, "water": None, "portions": [], "quality": 3}
    return d


class HindiFoldTest(unittest.TestCase):
    def test_shared_vectors_match_kotlin(self):
        rows = read_vectors(os.path.join(DATA, "hindi_fold_vectors.tsv"))
        self.assertGreaterEqual(len(rows), 10)
        for a, b in rows:
            self.assertEqual(b, fold(a), a)

    def test_recipe_hindi_names_fold_stably(self):
        _reg, recipes = rec.load_recipes(os.path.join(DATA, "recipes"))
        for r in recipes:
            self.assertEqual(fold(fold(r["name_hi"])), fold(r["name_hi"]), r["id"])


class RecipeMathTest(unittest.TestCase):
    """Two hand-worked dishes: per 100 g = sum(raw g/100 × per-100 g) × 100 / yield."""

    def test_dal_and_combo(self):
        matches = {"dal": food("usda:1", "Dal", 340, 22, 60, 1.5), "ghee": food("usda:2", "Ghee", 900, 0, 0, 100),
                   "water": None}
        recipes = [
            {"id": "dal", "kind": "dish", "ingredients": [{"ing": "dal", "g": 100}, {"ing": "water", "g": 390, "role": "water"},
                                                          {"ing": "ghee", "g": 10, "role": "fat"}],
             "yield_g": 500, "oil_added_g": 10, "fat_range_g": [5, 20]},
            {"id": "plate", "kind": "combo", "components": [{"recipe": "dal", "g": 200}, {"recipe": "dal", "g": 100}],
             "yield_g": 300, "oil_added_g": 0, "fat_range_g": [0, 0]},
        ]
        v = rec.compute(recipes, matches)
        # Total 340 + 90 = 430 kcal in 500 g -> 86 kcal/100 g; protein 22/500*100 = 4.4.
        self.assertAlmostEqual(86.0, v["dal"]["kcal"])
        self.assertAlmostEqual(4.4, v["dal"]["protein"])
        self.assertAlmostEqual((430 - 5 * 9) / 5, v["dal"]["kcal_low"])
        self.assertAlmostEqual((430 + 10 * 9) / 5, v["dal"]["kcal_high"])
        self.assertAlmostEqual(2.0, v["dal"]["oil_g_per_100g"])
        self.assertAlmostEqual(86.0, v["plate"]["kcal"])

    def test_unmatched_ingredient_stops_the_build(self):
        with self.assertRaises(SystemExit):
            rec.compute([{"id": "x", "kind": "dish", "ingredients": [{"ing": "paneer", "g": 100}], "yield_g": 100,
                          "oil_added_g": 0, "fat_range_g": [0, 0]}], {"paneer": None})

    def test_real_recipes_validate(self):
        sys.path.insert(0, DATA)
        import validate_recipes
        self.assertEqual(0, validate_recipes.main(["v", os.path.join(DATA, "recipes")]))


class MatchTest(unittest.TestCase):
    def test_exact_then_other_sources_then_unmatched(self):
        idx = match.Index({"sr": [food("usda:1", "Lentils, pink or red, raw", 358, 24, 63, 2)],
                           "foundation": [], "fndds": [],
                           "cofid": [food("cofid:11-1", "Paneer", 320, 18, 3, 25, source="CoFID")]})
        reg = {"masoor": {"source": "usda_sr", "fdc_query": "lentils, PINK or red,  raw", "needs_match": True},
               "paneer": {"source": "cofid", "fdc_query": "Paneer", "needs_match": True},
               "khoya": {"source": "cofid", "fdc_query": "Khoa", "needs_match": True},
               "water": {"source": "none", "fdc_query": "", "needs_match": False}}
        m, d, problems = match.match_registry(reg, idx, previous={})
        self.assertEqual("usda:1", m["masoor"]["id"])
        self.assertEqual("cofid:11-1", m["paneer"]["id"])
        self.assertIsNone(m["khoya"])
        self.assertEqual("unmatched", d["khoya"]["how"])
        self.assertEqual(1, len(problems))
        # A manual decision in matches.toml wins.
        m2, d2, p2 = match.match_registry(reg, idx, previous={"khoya": {"how": "manual", "id": "cofid:11-1"}})
        self.assertEqual("cofid:11-1", m2["khoya"]["id"])
        self.assertEqual([], p2)
        with tempfile.TemporaryDirectory() as t:
            path = os.path.join(t, "m.toml")
            match.write_toml(path, d)
            import tomllib
            with open(path, "rb") as f:
                self.assertEqual("unmatched", tomllib.load(f)["khoya"]["how"])


class SelectTest(unittest.TestCase):
    def test_cap_must_include_and_brand_filter(self):
        foods = [food(f"usda:{i}", f"Lentils, variety {i}, raw", 350, 24, 60, 2) for i in range(50)]
        foods.append(food("usda:900", "Cereals ready-to-eat, KELLOGG, KELLOGG'S CORN FLAKES", 357, 7, 84, 0.4, category="Breakfast Cereals"))
        foods.append(food("usda:901", "Baby food, lentils", 80, 5, 12, 1, category="Baby Foods"))
        chosen = sel.choose(foods, {"usda:49"}, cap=10)
        ids = [f["id"] for f in chosen]
        self.assertEqual(10, len(chosen))
        self.assertIn("usda:49", ids)
        self.assertNotIn("usda:900", ids)
        self.assertNotIn("usda:901", ids)

    def test_plausibility(self):
        self.assertTrue(sel.plausible(food("usda:1", "x", 358, 24, 63, 2)))
        self.assertFalse(sel.plausible(food("usda:1", "x", 958, 24, 63, 2)))
        self.assertFalse(sel.plausible(food("usda:1", "x", 100, 24, 63, 2)))
        self.assertFalse(sel.plausible(food("usda:1", "x", 100, -1, 20, 2)))


class BarcodeTest(unittest.TestCase):
    def test_gtin_check_digit(self):
        self.assertTrue(barcode.gtin_ok("8901058000290"[:-1] + str(self._check("890105800029"))))
        self.assertTrue(barcode.gtin_ok("4006381333931"))
        self.assertFalse(barcode.gtin_ok("4006381333932"))
        self.assertFalse(barcode.gtin_ok("12345"))
        self.assertTrue(barcode.gtin_ok("96385074"))

    @staticmethod
    def _check(body):
        t = sum(int(d) * (3 if i % 2 == 0 else 1) for i, d in enumerate(reversed(body)))
        return (10 - t % 10) % 10

    def test_product_filter(self):
        row = {"code": "4006381333931", "product_name": "Masala oats", "brands": "Brand, Other", "countries_tags": "en:india",
               "energy-kcal_100g": "380", "proteins_100g": "12", "carbohydrates_100g": "64", "fat_100g": "8",
               "fiber_100g": "9", "sodium_100g": "0.5", "labels_tags": "en:vegetarian", "serving_quantity": "38"}
        p = barcode.product(row)
        self.assertEqual("VEG", p["dietTag"])
        self.assertEqual(500, p["sodiumMg"])
        self.assertEqual("Brand", p["brand"])
        self.assertIsNone(barcode.product({**row, "countries_tags": "en:france"}))
        self.assertIsNone(barcode.product({**row, "energy-kcal_100g": "950"}))
        self.assertIsNone(barcode.product({**row, "energy-kcal_100g": "200"}), "Atwater off by far")
        self.assertIsNone(barcode.product({**row, "proteins_100g": ""}))
        self.assertIsNone(barcode.product({**row, "code": "4006381333932"}))


class XlsxCofidTest(unittest.TestCase):
    def _xlsx(self, path):
        def sheet(rows):
            out = ['<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>']
            for ri, r in enumerate(rows, 1):
                out.append(f'<row r="{ri}">')
                for ci, v in enumerate(r):
                    ref = chr(65 + ci) + str(ri)
                    if isinstance(v, (int, float)):
                        out.append(f'<c r="{ref}"><v>{v}</v></c>')
                    else:
                        out.append(f'<c r="{ref}" t="inlineStr"><is><t>{v}</t></is></c>')
                out.append("</row>")
            out.append("</sheetData></worksheet>")
            return "".join(out)
        prox = [["Food Code", "Food Name", "Group", "Water (g)", "Protein (g)", "Fat (g)", "Carbohydrate (g)", "Energy (kcal) (kcal)", "Total sugars (g)", "AOAC fibre (g)"],
                ["13-123", "Paneer", "BL", 50, 18.3, 26, 3.6, 321, "Tr", "N"],
                ["notes", "x"]]
        inorg = [["Food Code", "Food Name", "Sodium (mg)"], ["13-123", "Paneer", 30]]
        with zipfile.ZipFile(path, "w") as z:
            z.writestr("xl/workbook.xml", '<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="1.3 Proximates" sheetId="1" r:id="rId1"/><sheet name="1.4 Inorganics" sheetId="2" r:id="rId2"/></sheets></workbook>')
            z.writestr("xl/_rels/workbook.xml.rels", '<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml" Type="x"/><Relationship Id="rId2" Target="worksheets/sheet2.xml" Type="x"/></Relationships>')
            z.writestr("xl/worksheets/sheet1.xml", sheet(prox))
            z.writestr("xl/worksheets/sheet2.xml", sheet(inorg))

    def test_reads_proximates_and_sodium(self):
        with tempfile.TemporaryDirectory() as t:
            p = os.path.join(t, "c.xlsx")
            self._xlsx(p)
            foods = list(cofid.load(p))
        self.assertEqual(1, len(foods))
        f = foods[0]
        self.assertEqual("cofid:13-123", f["id"])
        self.assertEqual(321, f["kcal"])
        self.assertEqual(0.0, f["sugar"])
        self.assertIsNone(f["fibre"])
        self.assertEqual(30, f["sodium"])


@unittest.skipUnless(os.path.exists(FOOD_SCHEMA), "needs the exported Room schema")
class PackBuildTest(unittest.TestCase):
    def _build(self, path):
        foods = [{"id": "kin:dal", "source": "kinetry", "sourceId": "dal", "nameEn": "Dal tadka", "nameHi": "दाल तड़का",
                  "nameHiFold": fold("दाल तड़का"), "nameHiLatn": None, "aliases": "dal tadka", "foodGroup": "PULSE_PROTEIN",
                  "dietTag": "VEG", "isDish": 1, "isLiquid": 0, "densityGPerMl": None, "kcal": 110.0, "proteinG": 5.0,
                  "carbsG": 14.0, "fatG": 3.0, "fibreG": 2.0, "sugarG": None, "sodiumMg": None, "satFatG": None,
                  "kcalLow": 90.0, "kcalHigh": 140.0, "oilGPer100g": 1.6, "quality": 5, "popularity": 900, "defaultPortionId": 1}]
        foods += [{**foods[0], "id": f"usda:{i}", "nameEn": f"Food {i}", "nameHi": None, "nameHiFold": None, "popularity": 0}
                  for i in range(200)]
        portions = [{"id": 1, "foodId": "kin:dal", "unit": "katori", "sizeTag": None, "labelEn": "1 katori", "labelHi": "1 कटोरी", "grams": 150.0}]
        return pack_sqlite.build(path, FOOD_SCHEMA, [("food", foods), ("portion", portions), ("pack_info", [{"key": "packId", "value": "food-base"}])], fts="food_fts")

    def test_room_compatible_searchable_and_deterministic(self):
        with tempfile.TemporaryDirectory() as t:
            a, b = os.path.join(t, "a.db"), os.path.join(t, "b.db")
            ident, ver = self._build(a)
            self._build(b)
            c = sqlite3.connect(a)
            self.assertEqual(ver, c.execute("PRAGMA user_version").fetchone()[0])
            self.assertEqual(ident, c.execute("SELECT identity_hash FROM room_master_table WHERE id = 42").fetchone()[0])
            self.assertEqual("ok", c.execute("PRAGMA quick_check").fetchone()[0])
            hit = c.execute("SELECT food.id FROM food JOIN food_fts ON food.rowid = food_fts.rowid WHERE food_fts MATCH ?", ("तडका*",)).fetchall()
            self.assertEqual([("kin:dal",)], hit)
            self.assertEqual(201, c.execute("SELECT COUNT(*) FROM food_fts").fetchone()[0])
            c.close()
            pack_sqlite.gzip_file(a, a + ".gz")
            pack_sqlite.gzip_file(b, b + ".gz")
            self.assertEqual(pack_sqlite.sha256(a), pack_sqlite.sha256(b))
            self.assertEqual(pack_sqlite.sha256(a + ".gz"), pack_sqlite.sha256(b + ".gz"))
            with gzip.open(a + ".gz", "rb") as g:
                self.assertEqual(pack_sqlite.sha256(a), hashlib.sha256(g.read()).hexdigest())

    def test_not_null_columns_are_enforced(self):
        with tempfile.TemporaryDirectory() as t:
            with self.assertRaises(ValueError):
                pack_sqlite.build(os.path.join(t, "x.db"), FOOD_SCHEMA, [("pack_info", [{"key": "k", "value": None}])])


@unittest.skipUnless(os.path.exists(FOOD_SCHEMA), "needs the exported Room schema")
class FixtureTest(unittest.TestCase):
    def test_committed_fixture_matches_a_fresh_build(self):
        import build
        with tempfile.TemporaryDirectory() as t:
            build.build_fixture(t)
            for name in ("fixture-base.db", "fixture-barcode.db"):
                committed = os.path.join(ROOT, "feature", "diet", "src", "test", "resources", "diet", name)
                fresh, old = sqlite3.connect(os.path.join(t, name)), sqlite3.connect(committed)
                try:
                    self.assertEqual(list(fresh.iterdump()), list(old.iterdump()), f"{name}: run build.py --fixture")
                finally:
                    fresh.close()
                    old.close()


class PublishTest(unittest.TestCase):
    def test_pins_cover_the_manifest_and_every_pack(self):
        m = {"schema": 1, "dataVersion": 3, "compat": 1, "release": "data-v3",
             "packs": [{"file": "food-base-v3-s1.db.gz", "sha256": "ab" * 32}, {"file": "food-barcode-in-v3-s1.db.gz", "sha256": "cd" * 32}]}
        data = json.dumps(m).encode()
        kt = publish.pins_kotlin(data)
        self.assertIn(f'MANIFEST_SHA256 = "{hashlib.sha256(data).hexdigest()}"', kt)
        self.assertIn('"food-base-v3-s1.db.gz" to "' + "ab" * 32 + '"', kt)
        self.assertIn("DATA_VERSION = 3", kt)
        self.assertIn('RELEASE = "data-v3"', kt)

    def test_committed_pins_match_the_committed_manifest(self):
        asset = os.path.join(ROOT, "feature", "diet", "src", "main", "assets", "diet", "manifest.json")
        with open(asset, "rb") as f:
            data = f.read()
        with open(publish.PINS, encoding="utf-8") as f:
            self.assertEqual(publish.pins_kotlin(data), f.read())


if __name__ == "__main__":
    unittest.main()
