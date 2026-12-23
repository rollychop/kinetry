"""Chooses and ranks the base pack's foods (docs/diet-plan.md §6.2 "Search quality").

The pack holds at most MAX_FOODS foods: every Kinetry dish, every source food a recipe uses, then source
foods by a relevance score (Indian staples and plain raw or cooked foods first; brands, US restaurant and
fast food, baby food and long processed descriptions last). Names can be rewritten for display with
display_names.toml; the source name stays searchable in the aliases.
"""
import re

from hindi_fold import fold, has_devanagari, hinglish

MAX_FOODS = 4000

INDIAN = re.compile(
    r"\b(indian|curry|curried|dahl|dal|daal|chapat+i|naan|paratha|samosa|bhaji|bhajia|pakora|pilau|pulao|biryani|"
    r"tikka|korma|masala|raita|dosa|idli|vada|pap+adum|pop+adum|chutney|paneer|ghee|lassi|kheer|halwa|jalebi|"
    r"gulab|barfi|bhuna|saag|sag|aloo|chana|channa|rogan|tandoori|balti|jalfrezi|vindaloo|dhansak|keema|kofta|"
    r"pasanda|madras|tarka|puri|poori|roti|khichdi|bombay|lentils?|chickpeas?|mung|moong|basmati|pigeon peas?|"
    r"mungo|okra|eggplant|cauliflower|spinach|yogurt|buttermilk|semolina|millet|sorghum|tamarind|jaggery|"
    r"coriander|cumin|turmeric|cardamom|fenugreek|mustard|coconut|cashew|mango|guava|papaya|banana|plantain|"
    r"chicken|goat|mutton|egg|eggs|milk|rice|wheat|flour|peanuts?|almonds?|onions?|tomato(es)?|potato(es)?)\b",
    re.IGNORECASE)

SKIP_CATEGORIES = {"baby foods", "fast foods", "restaurant foods", "american indian/alaska native foods",
                   "meals, entrees, and side dishes"}
CATEGORY_WEIGHT = {
    "cereal grains and pasta": 6, "legumes and legume products": 7, "vegetables and vegetable products": 6,
    "fruits and fruit juices": 5, "dairy and egg products": 6, "spices and herbs": 3, "nut and seed products": 5,
    "fats and oils": 3, "poultry products": 5, "finfish and shellfish products": 4, "baked products": 2,
    "beverages": 2, "sweets": 1, "lamb, veal, and game products": 3, "breakfast cereals": 1, "snacks": 1,
    "soups, sauces, and gravies": 0, "beef products": 0, "pork products": -1, "sausages and luncheon meats": -2,
}
PENALTY_WORDS = ("frozen", "canned", "commercial", "prepared from recipe", "dehydrated", "imitation", "reduced fat",
                 "low sodium", "with added", "fortified", "enriched", "industrial", "formula", "baby", "toddler",
                 "microwaved", "ready-to-", "school lunch", "usda commodity", "nfs", "includes foods for")
BRAND = re.compile(r"\b[A-Z][A-Z'&.]{2,}\b")
COOKED = re.compile(r"\b(raw|cooked|boiled|steamed|roasted|baked|fried|grilled|dry|dried|fresh|whole)\b", re.I)

COFID_GROUPS = {"A": "CEREAL", "B": "DAIRY", "C": "PULSE_PROTEIN", "D": "VEG_FRUIT", "F": "VEG_FRUIT",
                "G": "PULSE_PROTEIN", "H": "OTHER", "J": "PULSE_PROTEIN", "M": "PULSE_PROTEIN", "O": "FAT_SUGAR",
                "P": "DRINK", "Q": "DRINK", "S": "FAT_SUGAR", "W": "MIXED"}


def food_group(f):
    cat = (f.get("category") or "").lower()
    desc = f["description"].lower()
    if f["source"] == "CoFID":
        return COFID_GROUPS.get((f.get("category") or "?")[:1].upper(), "OTHER")
    if "dairy and egg" in cat:
        return "PULSE_PROTEIN" if desc.startswith("egg") else "DAIRY"
    for key, g in (("cereal", "CEREAL"), ("baked", "CEREAL"), ("breakfast", "CEREAL"), ("legume", "PULSE_PROTEIN"),
                   ("nut and seed", "PULSE_PROTEIN"), ("poultry", "PULSE_PROTEIN"), ("fish", "PULSE_PROTEIN"),
                   ("lamb", "PULSE_PROTEIN"), ("beef", "PULSE_PROTEIN"), ("pork", "PULSE_PROTEIN"),
                   ("sausage", "PULSE_PROTEIN"), ("vegetable", "VEG_FRUIT"), ("fruit", "VEG_FRUIT"),
                   ("fats and oils", "FAT_SUGAR"), ("sweets", "FAT_SUGAR"), ("beverage", "DRINK"), ("milk", "DAIRY"),
                   ("soup", "MIXED"), ("spices", "OTHER")):
        if key in cat:
            return g
    return "MIXED" if f["source"] == "FNDDS" else "OTHER"


def is_liquid(f):
    cat = (f.get("category") or "").lower()
    return f["source"] == "CoFID" and (f.get("category") or "")[:1] in ("P", "Q") or "beverage" in cat


def plausible(f):
    vals = [f.get(k) for k in ("kcal", "protein", "fat", "carbs")]
    if any(v is None or v < 0 for v in vals):
        return False
    kcal, p, fat, c = vals
    if kcal > 900:
        return False
    atwater = 4 * p + 4 * c + 9 * fat
    if kcal >= 40 and abs(atwater - kcal) > 0.25 * kcal:
        return False
    return True


def score(f):
    desc = f["description"]
    cat = (f.get("category") or "").lower()
    s = CATEGORY_WEIGHT.get(cat, 1)
    if f["source"] == "Foundation":
        s += 2
    if INDIAN.search(desc):
        s += 4
    if COOKED.search(desc):
        s += 2
    low = desc.lower()
    s -= 3 * sum(1 for w in PENALTY_WORDS if w in low)
    s -= max(0, desc.count(",") - 2)
    s -= len(desc) / 40.0
    if BRAND.search(desc):
        s -= 8
    return s


def eligible(f):
    cat = (f.get("category") or "").lower()
    if cat in SKIP_CATEGORIES:
        return False
    if f["source"] in ("CoFID", "FNDDS") and not INDIAN.search(f["description"]):
        return False
    if f["source"] in ("SR Legacy", "Foundation") and BRAND.search(f["description"]):
        return False
    return plausible(f) and bool(f["description"])


def choose(source_foods, must_ids, cap):
    """source_foods: all source food dicts; must_ids: ids that must be included. Returns the chosen list."""
    by_id = {f["id"]: f for f in source_foods}
    chosen = [by_id[i] for i in sorted(must_ids) if i in by_id]
    seen_desc = {f["description"].lower() for f in chosen}
    rest = [f for f in source_foods if f["id"] not in must_ids and eligible(f)]
    rest.sort(key=lambda f: (-score(f), -f["quality"], f["id"]))
    for f in rest:
        if len(chosen) >= cap:
            break
        d = f["description"].lower()
        if d in seen_desc:
            continue
        seen_desc.add(d)
        chosen.append(f)
    return chosen


def aliases_for(words, names=()):
    """Space-separated search words: lower case, Devanagari folded, de-duplicated in order, then the Hinglish
    spelling key (hindi_fold.hinglish: daal/dhal -> dal, moong -> mung) of every Latin word in `words` and
    `names` (the food's own names, indexed in their own columns) that differs from the word itself, so a search
    for either spelling finds the food (search ORs each typed word with its key)."""
    seen, out = set(), []
    for w in words:
        w = fold(w.strip())
        if w and w not in seen:
            seen.add(w)
            out.append(w)
    tokens = set()
    for w in out:
        tokens.update(re.findall(r"[a-z0-9]+", w))
    keys = []
    for text in list(out) + [fold(n or "") for n in names]:
        for t in re.findall(r"[a-z0-9]+", text):
            k = hinglish(t)
            if k != t and k not in tokens:
                tokens.add(k)
                keys.append(k)
    return " ".join(out + keys)
