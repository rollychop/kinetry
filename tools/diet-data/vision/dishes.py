"""The dish list and its text prompts for the food photo index (standard library only).

Every Kinetry recipe (tools/diet-data/recipes) is a dish, so every dish exists in the base pack as
`kin:<id>`; prompts.toml lists the templates, the skipped recipes and the non-food prompts.
"""
import os
import re
import sys
import tomllib

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(DATA, "pipeline"))

import recipes as rec  # noqa: E402


def load_prompts(path=os.path.join(HERE, "prompts.toml")):
    with open(path, "rb") as f:
        return tomllib.load(f)


def names(recipe, max_aliases):
    """The names a dish is known by in English prompts: its English name (brackets moved out), the words in its
    brackets when they describe the dish, then up to [max_aliases] Latin-script aliases. Lower case, no repeats."""
    en = recipe["name_en"]
    bracket = re.findall(r"\(([^)]*)\)", en)
    base = re.sub(r"\s*\([^)]*\)", "", en).replace(" / ", " or ").strip()
    out = [base]
    for b in bracket:
        b = b.strip()
        # "(plain)", "(1 plate)", "(ripe)" add nothing a photo shows; longer bracket text describes the dish.
        if len(b.split()) >= 2 and not re.match(r"^\d", b):
            out.append(f"{base}, {b}")
    added = 0
    for a in recipe.get("aliases", []):
        if added >= max_aliases:
            break
        if a.isascii() and a.lower() not in (n.lower() for n in out):
            out.append(a)
            added += 1
    seen, uniq = set(), []
    for n in out:
        k = n.lower()
        if k not in seen:
            seen.add(k)
            uniq.append(k)
    return uniq


def dish_prompts(recipes_dir=os.path.join(DATA, "recipes"), prompts=None):
    """[(food id, [prompt, ...])] in recipe order, every id "kin:<recipe id>"."""
    p = prompts or load_prompts()
    _, recipes = rec.load_recipes(recipes_dir)
    skip = set(p.get("skip", []))
    out = []
    for r in recipes:
        if r["id"] in skip:
            continue
        ps = [t.format(name=n) for n in names(r, p.get("max_aliases", 2)) for t in p["templates"]]
        out.append(("kin:" + r["id"], ps))
    return out


def non_food_prompts(prompts=None):
    return list((prompts or load_prompts())["non_food"])
