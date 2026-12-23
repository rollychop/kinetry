# Indian food pack: recipe file schema (v1)

`docs/diet-plan.md` §8 step 3 lists the fields a recipe needs but no file layout, so this file defines it.
The pipeline (`tools/diet/recipes.py`, planned) reads these files; `tools/diet-data/validate_recipes.py` checks them.
Note: diet-plan.md names the folder `data/diet/recipes/`; these files live in `tools/diet-data/recipes/` for now.
Moving them is a rename only.

## Files

| File | What |
|---|---|
| `ingredients.toml` | Ingredient registry: one entry per raw source food, with the USDA / CoFID lookup. |
| `<group>.toml` (any other `*.toml`) | Recipes, as an array of `[[recipe]]` tables. Group files are only for review; the pipeline reads all of them. |

## Ingredient registry (`ingredients.toml`)

```toml
[ing.toor_dal]                       # key: snake_case, used by recipes
name = "Toor dal (split pigeon pea), raw"
source = "usda_sr"                   # usda_sr | usda_foundation | usda_fndds | cofid | none
fdc_id = 0                           # optional: verified USDA FDC id (integer)
cofid_code = ""                      # optional: verified CoFID food code, e.g. "13-123"
fdc_query = "Pigeon peas (red gram), mature seeds, raw"   # exact source description to match
needs_match = true                   # true until fdc_id / cofid_code is verified against the source file
diet = "veg"                         # veg | egg | nonveg
note = "…"                           # optional: proxy choice, caveats
```

Rules:
- `source = "none"` is only for water and items with no nutrients (`fdc_query` may be empty).
- If `needs_match = false`, `fdc_id` (USDA sources) or `cofid_code` (CoFID) must be set.
- `fdc_query` is the exact food description as written in the source file, so the pipeline can match it
  deterministically; if it finds no exact match it fails and lists the key (no fuzzy matching in release builds).
- A `note` saying "proxy" means no closer food exists in USDA/CoFID; the pipeline uses it as written.

## Recipe (`[[recipe]]`)

| Field | Type | Rule |
|---|---|---|
| `id` | string | kebab-case, unique across all files; becomes food id `kin:<id>`. |
| `name_en` | string | English display name. |
| `name_hi` | string | Hindi name in Devanagari (natural, as people say it). |
| `aliases` | list of strings | Search synonyms: Hinglish spellings, regional names, Devanagari variants. Lower case for Latin script. |
| `region` | enum | `north`, `south`, `east`, `west`, `northeast`, `pan_india`. |
| `category` | enum | `bread`, `rice`, `dal_legume`, `breakfast`, `chutney`, `vegetable`, `veg_protein`, `egg`, `chicken`, `meat_fish`, `dairy`, `snack`, `sweet`, `drink`, `fruit_nut`, `combo`. |
| `diet` | enum | `veg`, `egg`, `nonveg` (must agree with the ingredients: any `nonveg` ingredient makes the dish `nonveg`; any `egg` makes it at least `egg`). |
| `food_group` | enum | Same values as the pack's `foodGroup`: `CEREAL`, `PULSE_PROTEIN`, `VEG_FRUIT`, `DAIRY`, `FAT_SUGAR`, `DRINK`, `MIXED`, `OTHER`. |
| `kind` | enum | `staple` (one ingredient, as bought or plainly cooked), `dish`, `combo` (made of other recipes). |
| `method` | enum | `raw`, `mix`, `boil`, `pressure_cook`, `simmer`, `steam`, `saute`, `tawa`, `shallow_fry`, `deep_fry`, `roast`, `tandoor`, `bake`, `ferment_steam`, `combo`. The pipeline maps it to a USDA retention-factor group. |
| `ingredients` | list of inline tables | `{ ing = "<registry key>", g = <raw grams, > 0>, role = "main" \| "water" \| "fat" }`; `role` defaults to `main`. Grams are raw, edible portion (bones, peel, shells removed). For `deep_fry`, the `fat` line is the oil the food **absorbs**, not the oil in the pan. |
| `components` | list of inline tables | Only for `kind = "combo"`: `{ recipe = "<id>", g = <cooked grams> }`. A combo has no `ingredients`. |
| `water_added_g` | number | Must equal the sum of `role = "water"` lines (0 if none). |
| `oil_added_g` | number | Must equal the sum of `role = "fat"` lines (0 if none). Drives the Light / Medium / Rich oil level (diet-plan §5, `oilAdjust`). |
| `yield_g` | number | Cooked weight of the whole recipe, > 0. For `raw` staples it equals the ingredient weight. For combos it equals the sum of components. |
| `servings` | list of inline tables | `{ unit, label_en, label_hi, g, default = true }`; at least one; exactly one `default = true`; `g > 0`. Units: `katori`, `roti`, `cup`, `glass`, `plate`, `bowl`, `piece`, `tbsp`, `tsp`, `slice`, `g`. Optional `size = "S" \| "M" \| "L"`. |
| `fat_range_g` | `[low, high]` | Plausible added fat for the whole recipe across homes and shops; `low <= oil_added_g <= high`. The pipeline turns it into `kcalLow` / `kcalHigh`. |
| | | For combos: `[0, 0]`; the pipeline sums the components' own ranges (scaled by grams). |
| `range_note` | string | One plain sentence on what makes the value vary (oil, ghee, cream, sugar, size). |
| `needs_review` | bool | Optional; `true` when grams or yield are a first guess that a human should check against a weighed home batch. |

Grams follow our own household measures (diet-plan §6.3): katori 150 g cooked dal/sabzi (120 g dry sabzi), roti 40 g (S 30 / L 55), paratha 80 g, puri 25 g, plate of biryani/pulao 250–300 g, idli 40 g, dosa 90 g, cup 150 ml, glass 250 ml.

All recipes and numbers here are our own. No values are copied from IFCT 2017 or INDB; those may only be used by a human as a spot check (see `docs/research-diet/food-data.md` §1.5–1.6).
