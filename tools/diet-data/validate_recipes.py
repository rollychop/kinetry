#!/usr/bin/env python3
"""Validate the Indian food pack recipe files (tools/diet-data/recipes/*.toml).

Stdlib only. Run:  python3 -I tools/diet-data/validate_recipes.py [recipes_dir]
Exit code 0 = all good, 1 = errors (printed). Schema: recipes/SCHEMA.md.
"""
import collections
import pathlib
import re
import sys
import tomllib

REGIONS = {"north", "south", "east", "west", "northeast", "pan_india"}
CATEGORIES = {"bread", "rice", "dal_legume", "breakfast", "chutney", "vegetable", "veg_protein",
              "egg", "chicken", "meat_fish", "dairy", "snack", "sweet", "drink", "fruit_nut", "combo"}
DIETS = {"veg": 0, "egg": 1, "nonveg": 2}
FOOD_GROUPS = {"CEREAL", "PULSE_PROTEIN", "VEG_FRUIT", "DAIRY", "FAT_SUGAR", "DRINK", "MIXED", "OTHER"}
KINDS = {"staple", "dish", "combo"}
METHODS = {"raw", "mix", "boil", "pressure_cook", "simmer", "steam", "saute", "tawa", "shallow_fry",
           "deep_fry", "roast", "tandoor", "bake", "ferment_steam", "combo"}
ROLES = {"main", "water", "fat"}
UNITS = {"katori", "roti", "cup", "glass", "plate", "bowl", "piece", "tbsp", "tsp", "slice", "g"}
SIZES = {"S", "M", "L"}
SOURCES = {"usda_sr", "usda_foundation", "usda_fndds", "cofid", "none"}
ID_RE = re.compile(r"^[a-z0-9]+(-[a-z0-9]+)*$")
KEY_RE = re.compile(r"^[a-z0-9]+(_[a-z0-9]+)*$")
DEVANAGARI_RE = re.compile(r"[\u0900-\u097F]")

RECIPE_REQUIRED = ["id", "name_en", "name_hi", "aliases", "region", "category", "diet", "food_group",
                   "kind", "method", "water_added_g", "oil_added_g", "yield_g", "servings",
                   "fat_range_g", "range_note"]
RECIPE_ALLOWED = set(RECIPE_REQUIRED) | {"ingredients", "components", "needs_review"}


def is_num(v):
    return isinstance(v, (int, float)) and not isinstance(v, bool)


def main(argv):
    root = pathlib.Path(argv[1]) if len(argv) > 1 else pathlib.Path(__file__).parent / "recipes"
    errors, warnings = [], []

    def err(where, msg):
        errors.append(f"{where}: {msg}")

    # ---- ingredient registry ----
    reg_path = root / "ingredients.toml"
    with reg_path.open("rb") as f:
        reg = tomllib.load(f).get("ing", {})
    if not reg:
        err("ingredients.toml", "no [ing] entries")
    unmatched_ings = set()
    for key, e in reg.items():
        w = f"ingredients.toml:{key}"
        if not KEY_RE.match(key):
            err(w, "key must be snake_case")
        if not isinstance(e, dict):
            err(w, "must be a table")
            continue
        for fld in ("name", "source", "fdc_query", "needs_match", "diet"):
            if fld not in e:
                err(w, f"missing {fld}")
        if e.get("source") not in SOURCES:
            err(w, f"bad source {e.get('source')!r}")
        if e.get("diet") not in DIETS:
            err(w, f"bad diet {e.get('diet')!r}")
        if e.get("source") != "none" and not str(e.get("fdc_query", "")).strip():
            err(w, "fdc_query required unless source = none")
        if e.get("needs_match") is False and e.get("source") != "none":
            if str(e.get("source", "")).startswith("usda") and not (isinstance(e.get("fdc_id"), int) and e["fdc_id"] > 0):
                err(w, "needs_match = false needs a positive fdc_id")
            if e.get("source") == "cofid" and not str(e.get("cofid_code", "")).strip():
                err(w, "needs_match = false needs cofid_code")
        if e.get("needs_match") is True:
            unmatched_ings.add(key)

    # ---- recipes ----
    recipes = {}
    files = sorted(p for p in root.glob("*.toml") if p.name != "ingredients.toml")
    for path in files:
        with path.open("rb") as f:
            data = tomllib.load(f)
        extra = set(data) - {"recipe"}
        if extra:
            err(path.name, f"unknown top-level keys {sorted(extra)}")
        for i, r in enumerate(data.get("recipe", [])):
            rid = r.get("id", f"#{i}")
            w = f"{path.name}:{rid}"
            for fld in RECIPE_REQUIRED:
                if fld not in r:
                    err(w, f"missing {fld}")
            for fld in set(r) - RECIPE_ALLOWED:
                err(w, f"unknown field {fld}")
            if not isinstance(rid, str) or not ID_RE.match(rid):
                err(w, "id must be kebab-case")
            if rid in recipes:
                err(w, f"duplicate id (also in {recipes[rid][0]})")
            recipes[rid] = (path.name, r)
            if not str(r.get("name_en", "")).strip():
                err(w, "name_en empty")
            if not DEVANAGARI_RE.search(str(r.get("name_hi", ""))):
                err(w, "name_hi must be Devanagari")
            al = r.get("aliases")
            if not isinstance(al, list) or not all(isinstance(a, str) and a.strip() for a in al):
                err(w, "aliases must be a list of non-empty strings")
            elif len(set(al)) != len(al):
                err(w, "duplicate alias")
            for fld, allowed in (("region", REGIONS), ("category", CATEGORIES), ("diet", DIETS),
                                 ("food_group", FOOD_GROUPS), ("kind", KINDS), ("method", METHODS)):
                if fld in r and r[fld] not in allowed:
                    err(w, f"bad {fld} {r[fld]!r}")
            for fld in ("water_added_g", "oil_added_g", "yield_g"):
                if fld in r and (not is_num(r[fld]) or r[fld] < 0):
                    err(w, f"{fld} must be a number >= 0")
            if is_num(r.get("yield_g")) and r["yield_g"] <= 0:
                err(w, "yield_g must be > 0")
            if not str(r.get("range_note", "")).strip():
                err(w, "range_note empty")
            fr = r.get("fat_range_g")
            if not (isinstance(fr, list) and len(fr) == 2 and all(is_num(x) and x >= 0 for x in fr) and fr[0] <= fr[1]):
                err(w, "fat_range_g must be [low, high] with 0 <= low <= high")
            elif is_num(r.get("oil_added_g")) and not (fr[0] <= r["oil_added_g"] <= fr[1]):
                err(w, f"oil_added_g {r['oil_added_g']} outside fat_range_g {fr}")

            # servings
            sv = r.get("servings")
            if not isinstance(sv, list) or not sv:
                err(w, "servings must be a non-empty list")
            else:
                defaults = 0
                for s in sv:
                    if not isinstance(s, dict):
                        err(w, "serving must be a table")
                        continue
                    if s.get("unit") not in UNITS:
                        err(w, f"serving unit {s.get('unit')!r} not allowed")
                    if not is_num(s.get("g")) or s["g"] <= 0:
                        err(w, f"serving {s.get('label_en')!r}: g must be > 0")
                    if not str(s.get("label_en", "")).strip():
                        err(w, "serving label_en empty")
                    if not DEVANAGARI_RE.search(str(s.get("label_hi", ""))):
                        err(w, f"serving {s.get('label_en')!r}: label_hi must be Devanagari")
                    if "size" in s and s["size"] not in SIZES:
                        err(w, f"bad serving size {s['size']!r}")
                    if s.get("default") is True:
                        defaults += 1
                    for k in set(s) - {"unit", "label_en", "label_hi", "g", "default", "size"}:
                        err(w, f"serving: unknown field {k}")
                if defaults != 1:
                    err(w, f"exactly one serving must have default = true (found {defaults})")

    # second pass: ingredients / components need the full recipe map
    for rid, (fname, r) in recipes.items():
        w = f"{fname}:{rid}"
        kind = r.get("kind")
        ings, comps = r.get("ingredients"), r.get("components")
        if kind == "combo":
            if ings:
                err(w, "combo must not have ingredients")
            if not isinstance(comps, list) or len(comps) < 2:
                err(w, "combo needs >= 2 components")
                continue
            if r.get("method") != "combo":
                err(w, "combo must use method = combo")
            total, worst = 0.0, 0
            for c in comps:
                ref = c.get("recipe")
                if ref not in recipes:
                    err(w, f"component {ref!r} not found")
                    continue
                if recipes[ref][1].get("kind") == "combo":
                    err(w, f"component {ref!r} is itself a combo")
                if not is_num(c.get("g")) or c["g"] <= 0:
                    err(w, f"component {ref!r}: g must be > 0")
                else:
                    total += c["g"]
                worst = max(worst, DIETS.get(recipes[ref][1].get("diet"), 0))
            if is_num(r.get("yield_g")) and abs(total - r["yield_g"]) > 0.5:
                err(w, f"combo yield_g {r['yield_g']} != sum of components {total}")
            if DIETS.get(r.get("diet"), 0) < worst:
                err(w, "diet is less strict than a component")
            continue
        if comps:
            err(w, "only combos may have components")
        if not isinstance(ings, list) or not ings:
            err(w, "ingredients must be a non-empty list")
            continue
        total = water = fat = 0.0
        worst = 0
        seen = set()
        for ing in ings:
            key = ing.get("ing")
            if key not in reg:
                err(w, f"ingredient {key!r} not in registry")
                continue
            role = ing.get("role", "main")
            if role not in ROLES:
                err(w, f"ingredient {key}: bad role {role!r}")
            if (key, role) in seen:
                err(w, f"ingredient {key} ({role}) listed twice")
            seen.add((key, role))
            for k in set(ing) - {"ing", "g", "role"}:
                err(w, f"ingredient {key}: unknown field {k}")
            g = ing.get("g")
            if not is_num(g) or g <= 0:
                err(w, f"ingredient {key}: g must be > 0")
                continue
            total += g
            if role == "water":
                water += g
            if role == "fat":
                fat += g
            worst = max(worst, DIETS.get(reg[key].get("diet"), 0))
        if is_num(r.get("water_added_g")) and abs(water - r["water_added_g"]) > 0.5:
            err(w, f"water_added_g {r['water_added_g']} != sum of water lines {water}")
        if is_num(r.get("oil_added_g")) and abs(fat - r["oil_added_g"]) > 0.5:
            err(w, f"oil_added_g {r['oil_added_g']} != sum of fat lines {fat}")
        if DIETS.get(r.get("diet"), 0) < worst:
            err(w, f"diet {r.get('diet')!r} but an ingredient is {[k for k, v in DIETS.items() if v == worst][0]}")
        elif DIETS.get(r.get("diet"), 0) > worst:
            warnings.append(f"{w}: diet {r.get('diet')!r} is stricter than its ingredients")
        y = r.get("yield_g")
        if is_num(y) and total > 0:
            if r.get("method") == "raw" and abs(y - total) > 0.5:
                err(w, f"raw recipe: yield_g {y} must equal ingredient total {total}")
            if y > total * 1.05:
                err(w, f"yield_g {y} > ingredient total {total} (+5%)")
            if y < total * 0.25:
                err(w, f"yield_g {y} < 25% of ingredient total {total}")
        if kind == "staple" and len([i for i in ings if i.get("role", "main") == "main"]) != 1:
            err(w, "staple must have exactly one main ingredient")

    # alias clashes: an alias equal to another recipe's English name
    names = {r["name_en"].lower(): rid for rid, (_, r) in recipes.items() if "name_en" in r}
    for rid, (fname, r) in recipes.items():
        for a in r.get("aliases", []) if isinstance(r.get("aliases"), list) else []:
            other = names.get(a.lower())
            if other and other != rid:
                warnings.append(f"{fname}:{rid}: alias {a!r} is the name of {other}")

    # ---- summary ----
    needs = sorted(rid for rid, (_, r) in recipes.items()
                   if any(i.get("ing") in unmatched_ings for i in r.get("ingredients", []) or []))
    by_region = collections.Counter(r.get("region") for _, r in recipes.values())
    by_cat = collections.Counter(r.get("category") for _, r in recipes.values())
    by_diet = collections.Counter(r.get("diet") for _, r in recipes.values())
    print(f"recipes: {len(recipes)} in {len(files)} files; ingredients: {len(reg)} "
          f"({len(unmatched_ings)} need matching)")
    print("by region:   " + ", ".join(f"{k} {v}" for k, v in sorted(by_region.items())))
    print("by category: " + ", ".join(f"{k} {v}" for k, v in sorted(by_cat.items())))
    print("by diet:     " + ", ".join(f"{k} {v}" for k, v in sorted(by_diet.items())))
    print(f"recipes using an unmatched ingredient: {len(needs)}")
    print(f"needs_review: {sum(1 for _, r in recipes.values() if r.get('needs_review'))}")
    for wmsg in warnings:
        print("WARN  " + wmsg)
    for e in errors:
        print("ERROR " + e)
    print("OK" if not errors else f"{len(errors)} error(s)")
    return 0 if not errors else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
