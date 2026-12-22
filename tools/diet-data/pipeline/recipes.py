"""Computes the Indian dishes from our recipes (docs/diet-plan.md §8.1 step 3, recipes/SCHEMA.md).

Per recipe: sum the raw ingredients' nutrients (grams × per-100 g values of the matched source food), then
divide by the cooked yield. Water loss or gain is what the yield captures. USDA's retention factors cover
vitamins and minerals, not energy or macronutrients, so they don't change any value the app shows and are not
applied. Combos sum their components' per-100 g values by cooked grams. The added-fat range gives kcalLow /
kcalHigh (±9 kcal per gram of fat), and the added oil per 100 g drives the app's oil level.
"""
import glob
import os
import tomllib

NUTRIENTS = ("kcal", "protein", "fat", "carbs", "fibre", "sugar", "sodium", "satfat")


def load_recipes(recipes_dir):
    registry = {}
    with open(os.path.join(recipes_dir, "ingredients.toml"), "rb") as f:
        registry = tomllib.load(f)["ing"]
    recipes = []
    for path in sorted(glob.glob(os.path.join(recipes_dir, "*.toml"))):
        if path.endswith("ingredients.toml"):
            continue
        with open(path, "rb") as f:
            recipes.extend(tomllib.load(f).get("recipe", []))
    return registry, recipes


def _per100(food, n):
    v = food.get(n) if food else None
    return float(v) if v is not None else 0.0


def compute(recipes, matches):
    """Returns {recipe id: values} with per-100 g nutrients, kcal_low/high and oil_g_per_100g.
    Raises SystemExit listing recipes that use unmatched ingredients."""
    by_id = {r["id"]: r for r in recipes}
    out = {}
    missing = []

    def single(r):
        total = {n: 0.0 for n in NUTRIENTS}
        for line in r["ingredients"]:
            key = line["ing"]
            if key not in matches:
                missing.append(f"{r['id']}: unknown ingredient {key}")
                continue
            food = matches[key]
            if food is None and key != "water" and line.get("role") != "water":
                missing.append(f"{r['id']}: ingredient {key} is unmatched")
                continue
            for n in NUTRIENTS:
                total[n] += line["g"] / 100.0 * _per100(food, n)
        y = float(r["yield_g"])
        per = {n: total[n] * 100.0 / y for n in NUTRIENTS}
        lo, hi = r["fat_range_g"]
        oil = float(r["oil_added_g"])
        per["kcal_low"] = max(0.0, (total["kcal"] - (oil - lo) * 9.0) * 100.0 / y)
        per["kcal_high"] = (total["kcal"] + (hi - oil) * 9.0) * 100.0 / y
        per["oil_g_per_100g"] = oil * 100.0 / y
        return per

    def combo(r):
        y = float(r["yield_g"])
        per = {n: 0.0 for n in NUTRIENTS + ("kcal_low", "kcal_high", "oil_g_per_100g")}
        for c in r["components"]:
            part = value(c["recipe"])
            for n in per:
                per[n] += part[n] * c["g"] / y
        return per

    def value(rid):
        if rid not in out:
            r = by_id[rid]
            out[rid] = combo(r) if r["kind"] == "combo" else single(r)
        return out[rid]

    for r in recipes:
        value(r["id"])
    if missing:
        raise SystemExit("Recipes with unmatched ingredients:\n  " + "\n  ".join(sorted(set(missing))))
    return out
