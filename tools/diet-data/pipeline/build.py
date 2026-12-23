#!/usr/bin/env python3
"""Builds Kinetry's food data packs (docs/diet-plan.md §8). Standard library only.

  python3 -I tools/diet-data/pipeline/build.py --data-version N [--skip-barcode] [--out DIR]
  python3 -I tools/diet-data/pipeline/build.py --fixture       (the small test pack, no downloads)

Steps: validate recipes; fetch USDA FDC (Foundation, SR Legacy, FNDDS) and UK CoFID per sources.lock.json;
match the ingredient registry (writes matches.toml); compute the Indian dishes; choose ≤ 4,000 foods; build
food-base from Room's schema JSON (FTS4, Hindi folding); build the India barcode pack from Open Food Facts;
write manifest.json, ATTRIBUTION.txt, LICENSE-ODbL.txt, BUILD.md and report.md into the output folder.
"""
import argparse
import datetime
import json
import os
import sys
import tomllib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import barcode  # noqa: E402
import cofid  # noqa: E402
import fdc  # noqa: E402
import match  # noqa: E402
import pack_sqlite  # noqa: E402
import recipes as rec  # noqa: E402
import select_foods as sel  # noqa: E402
from hindi_fold import fold, has_devanagari  # noqa: E402
from sources import ensure_sources  # noqa: E402

DATA = os.path.dirname(HERE)
ROOT = os.path.dirname(os.path.dirname(DATA))
SCHEMAS = os.path.join(ROOT, "feature", "diet", "schemas")
FOOD_SCHEMA = os.path.join(SCHEMAS, "app.klabs.kinetry.diet.data.pack.FoodPackDatabase", "1.json")
BARCODE_SCHEMA = os.path.join(SCHEMAS, "app.klabs.kinetry.diet.data.pack.BarcodePackDatabase", "1.json")
REPO = "rollychop/kinetry"
COMPAT = 1
SAMPLES = ["roti", "steamed-rice", "dal-tadka", "toor-dal-plain", "paneer", "boiled-egg", "chicken-curry",
           "masala-chai", "poha", "idli", "plain-dosa", "chole", "rajma", "aloo-paratha", "chicken-biryani",
           "curd", "samosa", "gulab-jamun", "dal-chawal", "palak-paneer"]

DIET = {"veg": "VEG", "egg": "EGG", "nonveg": "NONVEG"}
# Owner decision §12 item 5 is open: our recipes and computed values stay all rights reserved until he chooses.
RECIPES_LICENCE_INFO = "CC0 1.0 (USDA) + OGL v3 (CoFID) + (c) Kitewise, all rights reserved (Kinetry recipes)"
BASE_LICENCE = "CC0 1.0 + OGL-UK-3.0 + Kinetry recipes (c) Kitewise (see ATTRIBUTION.txt)"


def r1(v, n=2):
    return None if v is None else round(float(v), n)


def kin_rows(recipes, values, popularity):
    foods, portions = [], []
    pid = 1
    for r in sorted(recipes, key=lambda r: r["id"]):
        v = values[r["id"]]
        fid = "kin:" + r["id"]
        default_id = None
        for s in r["servings"]:
            portions.append({"id": pid, "foodId": fid, "unit": s["unit"], "sizeTag": s.get("size"),
                             "labelEn": s["label_en"], "labelHi": s["label_hi"], "grams": float(s["g"])})
            if s.get("default"):
                default_id = pid
            pid += 1
        words = [r["name_en"]] + list(r.get("aliases", []))
        pop = popularity.get(r["id"], {"staple": 600, "dish": 500, "combo": 450}[r["kind"]])
        foods.append({
            "id": fid, "source": "kinetry", "sourceId": r["id"], "nameEn": r["name_en"], "nameHi": r["name_hi"],
            "nameHiFold": fold(r["name_hi"]), "nameHiLatn": None,
            "aliases": sel.aliases_for(words + [a for a in r.get("aliases", []) if has_devanagari(a)], names=[r["name_en"]]),
            "foodGroup": r["food_group"], "dietTag": DIET[r["diet"]], "isDish": 0 if r["kind"] == "staple" else 1,
            "isLiquid": 1 if r["category"] == "drink" else 0, "densityGPerMl": 1.0 if r["category"] == "drink" else None,
            "kcal": r1(v["kcal"], 1), "proteinG": r1(v["protein"]), "carbsG": r1(v["carbs"]), "fatG": r1(v["fat"]),
            "fibreG": r1(v["fibre"]), "sugarG": r1(v["sugar"]), "sodiumMg": r1(v["sodium"], 0), "satFatG": r1(v["satfat"]),
            "kcalLow": r1(v["kcal_low"], 1), "kcalHigh": r1(v["kcal_high"], 1),
            "oilGPer100g": r1(v["oil_g_per_100g"]) if v["oil_g_per_100g"] > 0 else None,
            "quality": 5, "popularity": pop, "defaultPortionId": default_id,
        })
    return foods, portions, pid


def source_rows(chosen, display, used_ids, start_pid):
    foods, portions = [], []
    pid = start_pid
    for f in sorted(chosen, key=lambda f: f["id"]):
        if f.get("kcal") is None:
            continue
        name = display.get(f["description"], f["description"])
        default_id = None
        for label, g in f["portions"][:6]:
            if not label or g <= 0:
                continue
            portions.append({"id": pid, "foodId": f["id"], "unit": "serving", "sizeTag": None, "labelEn": label[:60],
                             "labelHi": label[:60], "grams": round(g, 1)})
            default_id = default_id or pid
            pid += 1
        foods.append({
            "id": f["id"], "source": {"Foundation": "usda", "SR Legacy": "usda", "FNDDS": "usda", "CoFID": "cofid"}[f["source"]],
            "sourceId": f["sourceId"], "nameEn": name, "nameHi": None, "nameHiFold": None, "nameHiLatn": None,
            "aliases": sel.aliases_for([f["description"]] if name != f["description"] else [], names=[name]),
            "foodGroup": sel.food_group(f), "dietTag": "UNKNOWN", "isDish": 1 if f["source"] == "FNDDS" else 0,
            "isLiquid": 1 if sel.is_liquid(f) else 0, "densityGPerMl": None,
            "kcal": r1(f["kcal"], 1), "proteinG": r1(f["protein"]) or 0.0, "carbsG": r1(f["carbs"]) or 0.0,
            "fatG": r1(f["fat"]) or 0.0, "fibreG": r1(f["fibre"]) or 0.0, "sugarG": r1(f["sugar"]), "sodiumMg": r1(f["sodium"], 0),
            "satFatG": r1(f["satfat"]), "kcalLow": None, "kcalHigh": None, "oilGPer100g": None,
            "quality": f["quality"], "popularity": 100 if f["id"] in used_ids else 0, "defaultPortionId": default_id,
        })
    return foods, portions


def check_kin(foods, problems):
    for f in foods:
        if not f["id"].startswith("kin:"):
            continue
        if not f["nameHi"] or not has_devanagari(f["nameHi"]):
            problems.append(f"{f['id']}: no Hindi name")
        if f["kcal"] is None or f["kcal"] < 0 or f["kcal"] > 900:
            problems.append(f"{f['id']}: kcal {f['kcal']} out of range")
        at = 4 * f["proteinG"] + 4 * f["carbsG"] + 9 * f["fatG"]
        if f["kcal"] and f["kcal"] > 20 and abs(at - f["kcal"]) > 0.25 * f["kcal"]:
            problems.append(f"{f['id']}: Atwater {at:.0f} vs kcal {f['kcal']:.0f}")
        if f["nameHiFold"] != fold(f["nameHi"]):
            problems.append(f"{f['id']}: nameHiFold != fold(nameHi)")


def entry(pack_id, version, gz, db, identity, schema_version, licence, rows, release):
    name = os.path.basename(gz)
    return {"id": pack_id, "version": version, "file": name, "size": os.path.getsize(gz), "sha256": pack_sqlite.sha256(gz),
            "unpackedSize": os.path.getsize(db), "unpackedSha256": pack_sqlite.sha256(db),
            "roomSchemaVersion": schema_version, "roomIdentityHash": identity, "licence": licence, "rows": rows,
            "urls": [f"https://github.com/{REPO}/releases/download/{release}/{name}"]}


def built_at():
    """Build time for manifest.json only: SOURCE_DATE_EPOCH when set (reproducible builds), else now."""
    epoch = os.environ.get("SOURCE_DATE_EPOCH")
    t = datetime.datetime.fromtimestamp(int(epoch), datetime.timezone.utc) if epoch else datetime.datetime.now(datetime.timezone.utc)
    return t.strftime("%Y-%m-%dT%H:%M:%SZ")


def write_text(path, text):
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


ATTRIBUTION = """Kinetry food data, base pack (food-base)

Includes data from USDA FoodData Central (public domain, CC0 1.0). U.S. Department of Agriculture,
Agricultural Research Service. FoodData Central, {year}. fdc.nal.usda.gov. Data types: Foundation, SR Legacy,
FNDDS ({versions}).

Contains public sector information licensed under the Open Government Licence v3.0 (UK CoFID, Public Health
England 2021): www.nationalarchives.gov.uk/doc/open-government-licence/version/3/

Indian dish values are Kinetry estimates computed from the sources above with our own recipes
(tools/diet-data/recipes in github.com/rollychop/kinetry). Recipes and computed dish values:
(c) Kitewise, all rights reserved; published for use in the Kinetry app. No values come from IFCT 2017 or the Indian Nutrient Databank. All values are estimates; nothing
here is medical advice.
"""

ODBL = """Kinetry India barcode pack (food-barcode-in)

This database is derived from Open Food Facts (openfoodfacts.org) and is made available under the Open
Database License (ODbL) v1.0: opendatacommons.org/licenses/odbl/1-0/ . Individual contents are under the
Database Contents License (DbCL) v1.0: opendatacommons.org/licenses/dbcl/1-0/ .

Source: the Open Food Facts CSV export of {date} (sha256 {sha}). Products sold in India with complete
nutrition values per 100 g were kept; see BUILD.md for how to rebuild this file.
"""

BUILD_MD = """# How to rebuild the Kinetry data packs

These files were built by the public script `tools/diet-data/pipeline/build.py` in
https://github.com/rollychop/kinetry (workflow `.github/workflows/diet-data.yml`), commit {commit}.

    python3 -I tools/diet-data/pipeline/build.py --data-version {version}

- `food-base-*.db.gz`: SQLite (Room schema in `feature/diet/schemas/`), USDA FoodData Central (CC0) and UK
  CoFID (OGL v3) foods plus Kinetry's computed Indian dishes. Source files and hashes: `sources.lock.json`.
- `food-barcode-in-*.db.gz`: SQLite, derived from the Open Food Facts CSV export ({off_date}) under the ODbL
  1.0 (LICENSE-ODbL.txt). Filter: `countries_tags` contains `en:india`, valid GTIN check digit, a product name,
  energy, protein, carbohydrate and fat per 100 g present, kcal ≤ 900, Atwater 4P + 4C + 9F within ±20 %.
- `manifest.json`: sizes and SHA-256 of every file; the Kinetry app pins these hashes in its build.
"""


def build_fixture(out=None):
    """feature/diet/src/test/resources/diet/fixture-base.db from fixture/foods.toml (no downloads)."""
    with open(os.path.join(DATA, "fixture", "foods.toml"), "rb") as f:
        fx = tomllib.load(f)
    foods, portions = [], []
    pid = 1
    for i, x in enumerate(fx["food"]):
        foods.append({"id": x["id"], "source": x["id"].split(":")[0].replace("kin", "kinetry"), "sourceId": x["id"].split(":", 1)[1],
                      "nameEn": x["name_en"], "nameHi": x.get("name_hi"), "nameHiFold": fold(x["name_hi"]) if x.get("name_hi") else None,
                      "nameHiLatn": None, "aliases": sel.aliases_for([x["name_en"]] + x.get("aliases", [])),
                      "foodGroup": x["group"], "dietTag": x.get("diet", "UNKNOWN"), "isDish": x.get("dish", 0), "isLiquid": 0,
                      "densityGPerMl": None, "kcal": x["kcal"], "proteinG": x["p"], "carbsG": x["c"], "fatG": x["f"],
                      "fibreG": x.get("fibre", 0.0), "sugarG": None, "sodiumMg": None, "satFatG": None, "kcalLow": None,
                      "kcalHigh": None, "oilGPer100g": x.get("oil"), "quality": x.get("quality", 5),
                      "popularity": x.get("popularity", 0), "defaultPortionId": pid})
        portions.append({"id": pid, "foodId": x["id"], "unit": x.get("unit", "katori"), "sizeTag": None,
                         "labelEn": x.get("label_en", "1 katori"), "labelHi": x.get("label_hi", "1 कटोरी"), "grams": x.get("g", 150.0)})
        pid += 1
    out = out or os.path.join(ROOT, "feature", "diet", "src", "test", "resources", "diet")
    os.makedirs(out, exist_ok=True)
    db = os.path.join(out, "fixture-base.db")
    ident, ver = pack_sqlite.build(db, FOOD_SCHEMA, [("food", foods), ("portion", portions),
                                                     ("pack_info", [{"key": "packId", "value": "food-base"}, {"key": "version", "value": "0"}])],
                                   fts="food_fts")
    bdb = os.path.join(out, "fixture-barcode.db")
    pack_sqlite.build(bdb, BARCODE_SCHEMA, [("product", [
        {"code": "8901058000290", "name": "Fixture biscuits", "brand": "Fixture", "quantityLabel": "100 g", "kcal": 480.0,
         "proteinG": 7.0, "carbsG": 70.0, "fatG": 19.0, "fibreG": None, "sugarG": 25.0, "sodiumMg": 300.0, "servingG": 25.0,
         "dietTag": "VEG", "quality": 1}]), ("pack_info", [{"key": "packId", "value": "food-barcode-in"}])])
    print(f"fixture: {db} ({len(foods)} foods, identity {ident}, schema v{ver}); {bdb}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data-version", type=int, default=1)
    ap.add_argument("--out", default=os.path.join(DATA, "dist"))
    ap.add_argument("--cache", default=os.path.join(DATA, ".cache"))
    ap.add_argument("--skip-barcode", action="store_true")
    ap.add_argument("--allow-unmatched", action="store_true", help="report unmatched ingredients instead of failing")
    ap.add_argument("--fixture", action="store_true")
    ap.add_argument("--commit", default=os.environ.get("GITHUB_SHA", "local"))
    a = ap.parse_args()
    if a.fixture:
        build_fixture()
        return 0

    report, problems = [], []
    log = lambda s: (print(s, file=sys.stderr), report.append(s))  # noqa: E731
    sys.path.insert(0, DATA)
    import validate_recipes  # noqa: E402
    if validate_recipes.main(["validate", os.path.join(DATA, "recipes")]) != 0:
        return 1

    paths, lock = ensure_sources(os.path.join(DATA, "sources.lock.json"), a.cache,
                                 ["fdc_foundation", "fdc_sr_legacy", "fdc_fndds", "cofid"])
    by_src = {
        "foundation": list(fdc.load(paths["fdc_foundation"], "fdc_foundation")),
        "sr": list(fdc.load(paths["fdc_sr_legacy"], "fdc_sr_legacy")),
        "fndds": list(fdc.load(paths["fdc_fndds"], "fdc_fndds")),
        "cofid": list(cofid.load(paths["cofid"], report)),
    }
    for k, v in by_src.items():
        log(f"source {k}: {len(v)} foods")

    registry, recipes = rec.load_recipes(os.path.join(DATA, "recipes"))
    matches_path = os.path.join(DATA, "matches.toml")
    previous = {}
    if os.path.exists(matches_path):
        with open(matches_path, "rb") as f:
            previous = tomllib.load(f)
    index = match.Index(by_src)
    matches, decisions, unmatched = match.match_registry(registry, index, previous)
    match.write_toml(matches_path, decisions)
    n_matched = sum(1 for d in decisions.values() if d["how"] not in ("unmatched", "none"))
    log(f"ingredients: {n_matched} matched, {len(unmatched)} unmatched, of {len(registry)}")
    for u in unmatched:
        log("  UNMATCHED " + u)
    stale = [u for u in unmatched if "not in the source files" in u]
    if (unmatched and not a.allow_unmatched) or stale:  # a lost human decision always stops the build
        write_report(a.out, report)
        return 2

    usable = [r for r in recipes if all(matches.get(l["ing"]) is not None or l["ing"] == "water" for l in r.get("ingredients", []))]
    usable_ids = {r["id"] for r in usable}
    usable = [r for r in usable if r["kind"] != "combo" or all(c["recipe"] in usable_ids for c in r["components"])]
    values = rec.compute(usable, matches)
    with open(os.path.join(DATA, "popularity.toml"), "rb") as f:
        popularity = tomllib.load(f).get("kin", {})
    with open(os.path.join(DATA, "display_names.toml"), "rb") as f:
        display = tomllib.load(f).get("names", {})
    kfoods, kportions, next_pid = kin_rows(usable, values, popularity)
    check_kin(kfoods, problems)

    used_ids = {f["id"] for f in matches.values() if f}
    all_sources = [f for v in by_src.values() for f in v]
    chosen = sel.choose(all_sources, used_ids, sel.MAX_FOODS - len(kfoods))
    sfoods, sportions = source_rows(chosen, display, used_ids, next_pid)
    foods = kfoods + sfoods
    if len(foods) > sel.MAX_FOODS:
        problems.append(f"{len(foods)} foods > cap {sel.MAX_FOODS}")
    counts = {}
    for f in chosen:
        counts[f["source"]] = counts.get(f["source"], 0) + 1
    log(f"base pack: {len(kfoods)} Kinetry dishes + {len(sfoods)} source foods {counts}; {len(kportions) + len(sportions)} portions")

    os.makedirs(a.out, exist_ok=True)
    release = f"data-v{a.data_version}"
    versions = ", ".join(f"{k} {v.get('version', '')}" for k, v in sorted(lock["sources"].items()) if k.startswith("fdc"))
    info = [{"key": "packId", "value": "food-base"}, {"key": "version", "value": str(a.data_version)},
            # No build date inside the pack: the same sources and recipes give the same bytes on any day (the
            # date is in manifest.json only), so a pack's hash changes only when its content does.
            {"key": "sources", "value": versions + ", CoFID 2021"},
            {"key": "licence", "value": RECIPES_LICENCE_INFO}]
    db = os.path.join(a.out, f"food-base-v{a.data_version}-s1.db")
    identity, sv = pack_sqlite.build(db, FOOD_SCHEMA, [("food", foods), ("portion", kportions + sportions), ("pack_info", info)], fts="food_fts")
    pack_sqlite.gzip_file(db, db + ".gz")
    packs = [entry("food-base", a.data_version, db + ".gz", db, identity, sv,
                   BASE_LICENCE, len(foods), release)]
    write_text(os.path.join(a.out, "ATTRIBUTION.txt"), ATTRIBUTION.format(year=datetime.date.today().year, versions=versions))

    off_meta = {"date": "", "sha256": ""}
    if not a.skip_barcode:
        products, off_meta = barcode.india_products(a.cache, log)
        bdb = os.path.join(a.out, f"food-barcode-in-v{a.data_version}-s1.db")
        binfo = [{"key": "packId", "value": "food-barcode-in"}, {"key": "version", "value": str(a.data_version)},
                 {"key": "source", "value": f"Open Food Facts export {off_meta.get('date')} sha256 {off_meta.get('sha256')}"},
                 {"key": "licence", "value": "ODbL 1.0; contents DbCL 1.0"}]
        bident, bsv = pack_sqlite.build(bdb, BARCODE_SCHEMA, [("product", products), ("pack_info", binfo)])
        pack_sqlite.gzip_file(bdb, bdb + ".gz")
        packs.append(entry("food-barcode-in", a.data_version, bdb + ".gz", bdb, bident, bsv, "ODbL-1.0", len(products), release))
        write_text(os.path.join(a.out, "LICENSE-ODbL.txt"), ODBL.format(date=off_meta.get("date"), sha=off_meta.get("sha256")))
        log(f"barcode pack: {len(products)} products")
    write_text(os.path.join(a.out, "BUILD.md"), BUILD_MD.format(commit=a.commit, version=a.data_version, off_date=off_meta.get("date")))

    manifest = {"schema": 1, "dataVersion": a.data_version, "compat": COMPAT,
                "builtAt": built_at(),
                "release": release, "packs": packs}
    with open(os.path.join(a.out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=1, ensure_ascii=False)
        f.write("\n")
    for p in packs:
        log(f"{p['file']}: {p['size'] / 1e6:.2f} MB gz, {p['unpackedSize'] / 1e6:.2f} MB unpacked, {p['rows']} rows")

    log("\nSample values (per 100 g; default serving):")
    by_id = {f["id"]: f for f in foods}
    portion_by_id = {p["id"]: p for p in kportions}
    for s in SAMPLES:
        f = by_id.get("kin:" + s)
        if not f:
            log(f"  {s}: not built")
            continue
        p = portion_by_id.get(f["defaultPortionId"])
        serv = f" | {p['labelEn']} {p['grams']:.0f} g = {f['kcal'] * p['grams'] / 100:.0f} kcal, P {f['proteinG'] * p['grams'] / 100:.1f} g" if p else ""
        log(f"  {s}: {f['kcal']:.0f} kcal (range {f['kcalLow']:.0f}-{f['kcalHigh']:.0f}), P {f['proteinG']} C {f['carbsG']} F {f['fatG']} fibre {f['fibreG']}{serv}")
    for pr in problems:
        log("PROBLEM " + pr)
    write_report(a.out, report)
    return 3 if problems else 0


def write_report(out, report):
    os.makedirs(out, exist_ok=True)
    write_text(os.path.join(out, "report.md"), "# Food data build report\n\n" + "\n".join(report) + "\n")


if __name__ == "__main__":
    sys.exit(main())
