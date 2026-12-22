"""Reads USDA FoodData Central JSON downloads (Foundation, SR Legacy, FNDDS) into plain dicts per 100 g."""
import io
import json
import zipfile

# FDC nutrient ids (docs/diet-plan.md §8.1 step 2), first available wins.
KCAL = (1008, 2047, 2048)
PROTEIN = (1003,)
FAT = (1004, 1085)
CARBS = (1005, 1050)
FIBRE = (1079,)
SUGAR = (2000, 1063)
SODIUM = (1093,)
SATFAT = (1258,)
WATER = (1051,)

DATA_TYPES = {"fdc_foundation": ("Foundation", 4), "fdc_sr_legacy": ("SR Legacy", 3), "fdc_fndds": ("FNDDS", 1)}


def _first(nut, ids):
    for i in ids:
        if i in nut:
            return nut[i]
    return None


def _nutrients(food):
    out = {}
    for fn in food.get("foodNutrients", []):
        n = fn.get("nutrient") or {}
        nid = n.get("id")
        amt = fn.get("amount")
        if nid is None or amt is None:
            continue
        # Some Foundation rows give energy in kJ under 1008's neighbours; keep kcal only.
        unit = (n.get("unitName") or "").lower()
        if nid in KCAL and unit not in ("kcal", ""):
            continue
        out.setdefault(int(nid), float(amt))
    return out


def load(path, key):
    """Yields dicts: id, source, sourceId, description, category, kcal, protein, fat, carbs, fibre, sugar,
    sodium, satfat, water, portions [(label, grams)], quality."""
    label, quality = DATA_TYPES[key]
    with zipfile.ZipFile(path) as z:
        name = next(n for n in z.namelist() if n.endswith(".json"))
        with z.open(name) as f:
            data = json.load(io.TextIOWrapper(f, encoding="utf-8"))
    foods = next(v for v in data.values() if isinstance(v, list)) if isinstance(data, dict) else data
    for food in foods:
        nut = _nutrients(food)
        protein = _first(nut, PROTEIN)
        fat = _first(nut, FAT)
        carbs = _first(nut, CARBS)
        kcal = _first(nut, KCAL)
        if kcal is None and None not in (protein, fat, carbs):
            kcal = 4 * protein + 4 * carbs + 9 * fat
        cat = food.get("foodCategory") or {}
        wweia = food.get("wweiaFoodCategory") or {}
        category = cat.get("description") if isinstance(cat, dict) else str(cat)
        if not category:
            category = wweia.get("wweiaFoodCategoryDescription", "")
        portions = []
        for p in food.get("foodPortions", []) or []:
            g = p.get("gramWeight")
            if not g:
                continue
            desc = p.get("portionDescription") or ""
            if not desc or desc.lower().startswith("quantity not specified"):
                mu = (p.get("measureUnit") or {}).get("name") or ""
                amount = p.get("amount") or p.get("value") or 1
                mod = p.get("modifier") or ""
                desc = " ".join(str(x) for x in (amount if amount != 1 else 1, mu if mu and mu != "undetermined" else "", mod) if x)
            portions.append((desc.strip(), float(g)))
        fid = food.get("fdcId")
        yield {
            "id": f"usda:{fid}", "source": label, "sourceId": str(fid), "description": food.get("description", "").strip(),
            "category": category or "", "kcal": kcal, "protein": protein, "fat": fat, "carbs": carbs,
            "fibre": _first(nut, FIBRE), "sugar": _first(nut, SUGAR), "sodium": _first(nut, SODIUM),
            "satfat": _first(nut, SATFAT), "water": _first(nut, WATER), "portions": portions, "quality": quality,
        }
