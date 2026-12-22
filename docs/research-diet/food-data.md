# Kinetry diet module: food composition data (research, 22 Dec 2026)

Scope: which free food datasets the app can download and cache, under the owner's limits (download only, free, no keys/accounts/rate limits, nothing uploaded). Not legal advice; licence text should be re-read before release.

## TL;DR

- **Ship (low risk):** USDA FoodData Central (CC0) as the backbone; UK CoFID (OGL v3, attribution); Canada CNF (Open Government Licence, attribution; household measures).
- **Indian dishes:** compute ourselves from ingredients (USDA/CoFID raw ingredients + USDA retention/yield factors) with our own standard recipes and Indian serving sizes; Hindi names written by us (Wikidata CC0 labels as a starting point).
- **Barcodes:** Open Food Facts bulk export (ODbL) as a **separate, optional, region pack** (India first), offered under ODbL with attribution. No live OFF API calls (rate-limited 15 req/min/IP and would send the barcode out).
- **Do not ship:** IFCT 2017 numbers (NIN copyright forbids electronic storage without written permission), INDB (no licence; built on IFCT), FAO/INFOODS tables (no clear licence; FAO terms bar use "in conjunction with the promotion of a commercial enterprise"), AFCD/AUSNUT (CC BY-SA-based custom licence with extra conditions; little Indian value), Khana image set (CC BY-NC-ND).
- **Hosting:** GitHub Releases on rollychop/kinetry (or a separate data repo): no bandwidth limit, assets < 2 GiB, fixed download URLs (no API calls). jsDelivr as an optional mirror for small files only.

---

## 1. Candidate datasets

### 1.1 USDA FoodData Central (FDC) — RECOMMENDED (backbone)
- **Licence:** "in the public domain and they are not copyrighted", published under **CC0 1.0**; "No permission is needed for their use." Citation requested, not required: "U.S. Department of Agriculture, Agricultural Research Service. FoodData Central, [year]. fdc.nal.usda.gov." — https://fdc.nal.usda.gov/api-guide
- **Commercial use / redistribution:** yes, no conditions. Covers all FDC data types including Branded (same CC0 statement).
- **Datasets** (https://fdc.nal.usda.gov/download-datasets):
  | Type | Release | JSON zip / unzipped | CSV zip / unzipped | Notes |
  |---|---|---|---|---|
  | Foundation | 10/2026 | 681 KB / 9 MB | 4.1 MB / 35 MB | Few hundred analytical raw foods; best quality. |
  | SR Legacy | 04/2018 (frozen) | 12.3 MB / 205 MB | 6.7 MB / 54 MB | ~7,800 foods, full nutrients, household portions (food_portion). |
  | FNDDS (Survey) | 10/2024 | 3.7 MB / 64 MB | 200 MB / 1.6 GB | ~5,000+ "as eaten" foods/dishes with portions; some South Asian items (roti/chapati, naan, curries, samosa — verify in CI). |
  | Branded | 10/2026 | 187 MB / 3 GB | 432 MB / 3 GB | US label data, GTIN/UPC barcodes; little Indian coverage. |
  | Full | 10/2026 | — | 463 MB / 3.1 GB | All types. |
  URLs: `https://fdc.nal.usda.gov/fdc-datasets/FoodData_Central_{foundation_food,sr_legacy_food,survey_food}_json_<date>.zip` (exact names on the download page). Note: fdc.nal.usda.gov is blocked from this research sandbox, so CI (GitHub Actions) must fetch it.
- **Nutrients:** everything we need (energy kcal, protein, carbs, fat, fibre, total sugars, sodium, plus sat fat, cholesterol, micronutrients). Portions/household measures in `food_portion` (SR Legacy, FNDDS, Foundation partly).
- **Indian coverage:** raw ingredients are excellent (whole-wheat flour, rice, lentils/dals as "lentils", "pigeon peas" (toor), "mung beans", chickpeas, kidney beans, ghee ("butter oil, anhydrous"), mustard oil, spices, milk, curd/yogurt). Prepared Indian dishes: thin.
- **Cadence:** Foundation/Branded about twice a year; FNDDS every 2 years; SR Legacy frozen.
- Also useful, same terms: USDA Table of Nutrient Retention Factors (Release 6) and cooking yield tables — for computing cooked recipes.

### 1.2 UK CoFID (McCance & Widdowson's Composition of Foods Integrated Dataset) — RECOMMENDED
- **Licence:** **Open Government Licence v3.0**, Crown copyright — https://www.gov.uk/government/publications/composition-of-foods-integrated-dataset-cofid . OGL allows commercial use, adaptation, redistribution with attribution: "Contains public sector information licensed under the Open Government Licence v3.0." Suggested citation: PHE (2021) Composition of foods integrated dataset (CoFID).
- **Coverage:** 2,887 foods + 393 in "old foods" file — https://fnnbri.quadram.ac.uk/data/ . Full proximates incl. kcal, protein, carbs, fat, AOAC fibre and NSP, total sugars, sodium, minerals, vitamins. Per 100 g; **no household measures** (use our own portions).
- **Indian coverage:** the best of the government sets for prepared South Asian dishes as eaten in the UK (chapati, naan, paratha, dahl variants, bhajis, samosas, pilau rice, curries e.g. chicken tikka masala/korma, saag aloo, raita, Bombay mix). Good cross-check for our computed values.
- **Format/size:** XLSX, 4.42 MB (+634 KB old foods). Last update 19 Mar 2021 (irregular cadence).

### 1.3 Canadian Nutrient File (CNF) 2015 — RECOMMENDED (secondary)
- **Licence:** dataset page metadata lists **"Open Government Licence"** (Canada) — https://www.canada.ca/en/health-canada/services/food-nutrition/healthy-eating/nutrient-data/canadian-nutrient-file-2015-download-files.html . Archived copyright guidelines: "may be downloaded and used without further permission" on condition of crediting Health Canada and not implying endorsement — https://www.canada.ca/en/health-canada/services/food-nutrition/healthy-eating/nutrient-data/copyright-guidelines-canadian-nutrient-file.html . Attribution: "Health Canada, Canadian Nutrient File, 2015 version" (+ OGL–Canada wording: "Contains information licensed under the Open Government Licence – Canada").
- **Coverage:** ~5,700 foods (> 400,000 records), up to ~150 nutrients, per 100 g, **with household measure conversion factors** — FAQ: https://www.canada.ca/en/health-canada/services/food-nutrition/healthy-eating/nutrient-data/frequently-asked-questions-canadian-nutrient-file.html . Many foods are derived from USDA SR, so mostly useful for its measures and a few extra items.
- **Format/size:** CSV zip 2.9 MB (`.../cnf-fcen-csv.zip` under `https://www.canada.ca/content/dam/hc-sc/migration/hc-sc/fn-an/alt_formats/zip/nutrition/fiche-nutri-data/`), plus update files. Indian coverage: low.
- **Risk:** licence statement is metadata-level and the guidelines page is archived (2016); low risk, but keep attribution.

### 1.4 Open Food Facts (OFF) — RECOMMENDED for barcodes, as a separate pack
- **Licence:** database **ODbL 1.0**; individual contents **DbCL 1.0**; product images **CC BY-SA** (may include third-party logos) — https://in-hi.openfoodfacts.org/data , https://openfoodfacts.github.io/openfoodfacts-server/api/tutorials/license-be-on-the-legal-side . Attribution example: "Contains data from Open Food Facts, available under the Open Database License", with links to OFF and ODbL in the UI.
- **What ODbL means for us** (summary of ODbL 1.0, https://www.opendatacommons.org/licenses/odbl/summary/):
  - Commercial use is allowed.
  - **Attribute** wherever the data is used/shown (About/Licences screen + small credit on barcode results).
  - **Share-alike:** if we *publicly use* (distribute) a **derivative database** (our filtered/normalised OFF subset), we must offer that derivative under ODbL (and its contents under DbCL) or provide the means to recreate it (e.g. the CI script). Publishing the pack openly on GitHub Releases with an ODbL licence file and the script satisfies this.
  - **Collective database:** keeping the OFF pack as a separate, independent database (its own file) next to the USDA/CoFID core means share-alike does **not** extend to the core or to app code. Do **not** merge OFF rows into the core DB file.
  - **Produced works** (screens showing a product's nutrition) need only an attribution notice, not share-alike.
  - No DRM-style restriction on the derived DB ("keep open"): don't encrypt/obfuscate the pack.
  - User-entered foods that copy OFF values become derivative only if republished; we don't upload anything, so no issue.
- **Bulk exports (nightly):** JSONL `https://static.openfoodfacts.org/data/openfoodfacts-products.jsonl.gz`; CSV `https://static.openfoodfacts.org/data/en.openfoodfacts.org.products.csv.gz` (~0.9 GB gz / ~9 GB); Parquet on Hugging Face `https://huggingface.co/datasets/openfoodfacts/product-database/resolve/main/food.parquet`; daily deltas index `https://static.openfoodfacts.org/data/delta/index.txt`; checksums at `/data/gz-sha256sum`. OFF explicitly directs bulk users to the exports; no rate limit is documented on the static files.
- **API:** 15 req/min/IP for product reads, 10 req/min/IP for search; custom User-Agent required — https://openfoodfacts.github.io/openfoodfacts-server/api . **Do not use from the app**: rate-limited and the scanned barcode would leave the device.
- **India coverage:** ~20,000 Indian products (Feb 2026) — https://indiafoodstats.blogspot.com/2026/02/wikipedia-of-food-in-india-just-got.html ; share with complete nutrition facts unknown (filter in CI: require energy + protein + carbs + fat per 100 g).
- **Quality:** crowd-sourced; values can be wrong or per-serving mislabelled. CI should sanity-check (Atwater: 4P+4C+9F within ±20 % of kcal; kcal ≤ 900/100 g).

### 1.5 Indian Food Composition Tables 2017 (IFCT, ICMR-NIN) — DO NOT SHIP
- 528 key foods, ~150 components; the authoritative Indian source.
- **Terms:** "Copyright © 2017 by National Institute of Nutrition"; "can be reproduced for personal use with full acknowledgment", but "no part of this publication can be stored or reproduced in any electronic format" without prior written permission of NIN, Hyderabad — https://nin.res.in/ebooks/IFCT2017.pdf .
- Facts themselves are arguably not copyrightable, but a commercial app storing the table electronically is exactly what the notice forbids. Third-party repackagings (e.g. github.com/ifct2017, AGPL-3.0 code licence) do not change NIN's terms.
- **Allowed use:** a human may consult it to sanity-check our computed dish values; nothing copied into the DB. Option for the owner: write to NIN for written permission (his call; not done).

### 1.6 Indian Nutrient Databank (INDB) — DO NOT SHIP
- 1,095 raw foods + 1,014 recipes, ~39 nutrients; raw values mainly from IFCT 2017/2004, gaps from CoFID and USDA; recipes from two Delhi University cookery manuals + 148 blog recipes — https://pmc.ncbi.nlm.nih.gov/articles/PMC11277795 (article CC BY; the *database* licence is not stated).
- Repo https://github.com/lindsayjaacks/Indian-Nutrient-Databank-INDB- has no LICENSE file; README says IFCT data "must be requested from the original source". Recipe values derive from IFCT, so IFCT's restriction carries over. Also referred to as Anuvaad Solutions' work; no licence found.
- **Allowed use:** its dish list and serving-size ideas as inspiration; not its numbers.

### 1.7 Indian recipe / dish datasets
- **6000+ Indian Food Recipes (Mendeley):** CC BY 4.0 by uploader, but scraped from Archana's Kitchen; recipe text/instructions likely remain the site's copyright — https://data.mendeley.com/datasets/xsphgmmh7b/1 . Use at most as a reference for dish names / typical ingredients; don't ship text.
- **Indian Packaged Foods Nutritional Composition Dataset 2026 (Mendeley):** 852 products, CC BY 4.0, from labels — https://data.mendeley.com/datasets/rhswn9z9xr/1 . Could go in the India barcode pack with attribution if it has barcodes (not confirmed).
- **Khana** (131K images, 80 Indian dishes): CC BY-NC-ND — no commercial use — https://arxiv.org/html/2509.06006v1 . Relevant to the photo-model research, not usable for a paid app.
- **Wikidata** (CC0): Hindi/regional labels for many dishes and ingredients; a free starting point for Hindi names (we still review/write them).

### 1.8 FAO/INFOODS — AVOID
- Databases (uFiSh, uPulses, PulsesDM, BioFoodComp, AnFooD, WAFCT, Density DB) are free Excel files but the listing states no licence — https://www.fao.org/infoods/infoods/tables-and-databases/faoinfoods-databases . FAO's general database terms: CC BY 4.0 unless stated otherwise, **but** datasets may not be used "for or in conjunction with the promotion of a commercial enterprise" — https://www.fao.org/contact-us/terms/db-terms-of-use . Ambiguous for a paid app; skip. (Density values for volume→grams can be sourced from USDA portions instead.)

### 1.9 Australia AFCD / AUSNUT — AVOID
- Custom licence "based on" CC BY-SA 3.0 Australia plus FSANZ conditions: derivative works must carry the same licence, each copy must include the licence link, a Limitation of Data statement and a note that the data is Australian; no technological measures — https://www.foodstandards.gov.au/science-data/monitoringnutrients/afcd/datauserlicenceagreement . Share-alike + extra conditions, little Indian value → not worth it.

---

## 2. Recommended stack and trade-offs

| Pack | Sources | Licence posture | Est. size (compressed) |
|---|---|---|---|
| **Core** (bundled or first download) | USDA Foundation + SR Legacy + selected FNDDS; CoFID; CNF measures | CC0 + OGL-UK + OGL-Canada → attribution screen only; core can stay non-ODbL | ~3–6 MB (SQLite + FTS, ~12 nutrients) |
| **Indian dishes** | Our ~150–300 computed recipes (ingredients from USDA/CoFID), our Indian portions, our Hindi names | Our own work (+ CC0/OGL inputs) | < 300 KB |
| **Barcode – India** | OFF India subset (+ Mendeley 852 if barcoded) | **ODbL**, separate file, published openly with script | ~2–4 MB |
| **Barcode – other regions** (optional) | OFF by country; USDA Branded for US | ODbL (OFF) / CC0 (USDA) — keep files separate | 5–60 MB each |

Why:
- **USDA first:** CC0 removes all licence friction, largest and best-documented; weak on Indian dishes, which we fill ourselves.
- **CoFID:** OGL is as permissive as CC-BY; adds UK-style Indian dishes and fibre data; useful as a cross-check.
- **CNF:** cheap to add, brings household measures; mostly duplicates USDA, so optional.
- **Computed Indian dishes:** the only clean way to get good Indian coverage without IFCT/INDB permission. Trade-off: values are estimates that vary with recipe/oil; show "estimate" and let users adjust oil/ghee and portion.
- **OFF separate:** keeps ODbL share-alike confined to that file. Trade-off: crowd-sourced quality, uneven Indian coverage (~20k products); offline-only lookup means newly launched products are missing until the next pack refresh.
- **No live APIs:** OFF API (15/min) and USDA API (needs key) both break the owner's rules.

Attribution screen text (Settings → About → Data sources):
- "Includes data from USDA FoodData Central (public domain, CC0)."
- "Contains public sector information licensed under the Open Government Licence v3.0 (UK CoFID, Public Health England 2021)."
- "Contains information from Health Canada's Canadian Nutrient File 2015, licensed under the Open Government Licence – Canada."
- "Barcode data from Open Food Facts, available under the Open Database License (ODbL); contents under DbCL." (link to openfoodfacts.org and ODbL)

## 3. Data pipeline sketch

**CI job** (`.github/workflows/food-data.yml`, monthly + manual; downloads are from CI, the app never contacts these sources):
1. Download sources with pinned URLs; verify OFF against its published sha256; record source versions.
2. Normalise to one schema (per 100 g edible portion):
   ```
   food(id, source, source_id, name_en, name_hi, group, kcal, protein_g, carbs_g, fat_g, fibre_g, sugar_g, sodium_mg, sat_fat_g?, is_dish, quality_flag)
   portion(food_id, label_en, label_hi, grams)      -- e.g. "1 roti" 40 g, "1 katori" 150 g
   barcode(code, food_id)                            -- OFF pack only
   alias(food_id, text, lang)                        -- search synonyms: "chapati", "phulka", "रोटी"
   + FTS5 table over names/aliases
   ```
   Map nutrient IDs: USDA 1008/2047 (kcal), 1003 protein, 1005 carbs, 1004 fat, 1079 fibre, 2000 sugars, 1093 sodium. Energy: prefer reported kcal; else Atwater.
3. Indian dish builder: `data/recipes/*.yaml` (our own recipes: ingredient → grams raw, cooking method, cooked yield, serving sizes, Hindi name). Script sums ingredient nutrients from USDA/CoFID, applies USDA retention factors and water loss/gain via yield, outputs per 100 g + per serving. Unit tests: Atwater check, sum checks, ±25 % sanity band against CoFID equivalents where they exist (and a human spot-check vs IFCT/INDB, not stored).
4. Dedupe (prefer Foundation > SR Legacy > CoFID > CNF > FNDDS for raw items), strip unused columns, `VACUUM`, compress (`.sqlite.gz` or zstd).
5. Split into packs: `core-v<N>.db.gz`, `india-dishes-v<N>.db.gz`, `off-in-v<N>.db.gz` (+ LICENSE-ODbL.txt and build script link), optional `off-<cc>-v<N>`.
6. Write `manifest.json` {pack, version, url, size, sha256, licence, min_app_version}; publish as release `food-data-v<N>` on GitHub.

**App side:** a dynamic feature / on-demand module for the diet UI (Play Feature Delivery) keeps base APK small; packs downloaded into app-private storage via WorkManager (Wi-Fi by default, resumable), verified by SHA-256 before swapping in; read with Room/SQLite FTS. Nothing is uploaded; plain GET only, no identifiers in requests. Note: Kinetry currently has no INTERNET permission — adding it (merged into the base manifest) is needed and must be reflected in Data safety ("no data collected/shared") and the privacy policy.

**Hosting limits:**
- **GitHub Releases:** assets must be < 2 GiB, up to 1,000 assets per release, "no limit on the total size of a release, nor bandwidth usage" — https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases . Use fixed `https://github.com/rollychop/kinetry/releases/download/food-data-vN/<file>` URLs (redirects to GitHub's object storage). Avoid the REST API (60 req/h unauthenticated) — fetch `manifest.json` from a fixed release URL instead (e.g. a rolling `food-data-latest` tag). **Safest primary.**
- **jsDelivr:** free for commercial use, "no bandwidth or request limits" if rules are followed; forbids general file hosting/backups but says asset-heavy apps are not abuse; GitHub repos/packages over **50 MB** (npm 150 MB) are not supported — https://raw.githubusercontent.com/jsdelivr/jsdelivr/master/Terms%20of%20Use.md , https://raw.githubusercontent.com/jsdelivr/data.jsdelivr.com/HEAD/README.md . jsDelivr serves repo files, not release assets, so it would need a small separate data repo (e.g. rollychop/kinetry-data) and the main repo (with APKs) is far over 50 MB. A per-file cap (~20 MB) is commonly reported but not confirmed here. Use as a mirror for the manifest and small packs only; fall back to GitHub.
- Repo is public, so packs are public — fine (and required for the ODbL pack).

## 4. Must-cover Indian foods (150) and how to get values

**Method:** for each item: (a) raw staples come straight from USDA/CoFID (e.g. curd = yogurt whole milk; paneer = CoFID paneer; ghee = USDA butter oil); (b) dishes are computed from our own standard recipe (ingredients in grams, oil/ghee amount explicit, cooked yield) with USDA retention factors; (c) per-serving values use our own Indian household measures (1 roti ≈ 35–40 g, 1 katori ≈ 150 g cooked dal/sabzi, 1 cup chai ≈ 150 ml, 1 idli ≈ 40 g, 1 medium dosa ≈ 80–100 g, 1 plate biryani ≈ 250 g); (d) cross-check against CoFID dishes where present; IFCT/INDB only for human spot checks. Offer "light / normal / rich" oil variants for curries and fried items.

Breads & grains (20): roti/chapati, phulka, tandoori roti, naan, butter naan, plain paratha, aloo paratha, gobi paratha, paneer paratha, methi thepla, puri, bhatura, kulcha, missi roti, bajra roti, jowar bhakri, makki di roti, ragi mudde, steamed rice, jeera rice.

Rice dishes (12): veg pulao, chicken biryani, mutton biryani, egg biryani, veg biryani, khichdi, curd rice, lemon rice, tamarind rice (puliyogare), bisi bele bath, pongal (ven pongal), fried rice (Indo-Chinese).

Dals & legumes (14): toor dal (plain), dal tadka, dal fry, dal makhani, moong dal, masoor dal, chana dal, sambar, rasam, chole/chana masala, rajma, lobia curry, kadhi (pakora kadhi), sprouts salad (moong).

Breakfast & South Indian (16): idli, plain dosa, masala dosa, rava dosa, uttapam, medu vada, upma, poha, sabudana khichdi, appam, puttu, pesarattu, dhokla, besan chilla, coconut chutney, tomato chutney.

Vegetable dishes (18): aloo sabzi, aloo gobi, jeera aloo, bhindi masala, baingan bharta, palak paneer, paneer butter masala, matar paneer, kadai paneer, shahi paneer, mixed veg curry, malai kofta, lauki sabzi, cabbage sabzi, saag (sarson ka saag), aloo matar, dum aloo, avial.

Non-veg & egg (16): boiled egg, omelette (masala), egg bhurji, egg curry, chicken curry (home style), butter chicken, chicken tikka, tandoori chicken, chicken 65, chicken korma, mutton curry (rogan josh), keema, fish curry, fish fry, prawn curry, chicken shawarma roll/kathi roll.

Dairy (10): milk (toned), milk (full cream), curd/dahi, paneer (raw), ghee, butter, buttermilk (chaas), sweet lassi, raita, khoya.

Snacks & street food (20): samosa, kachori, pakora/bhajiya (onion), aloo tikki, pav bhaji, vada pav, pani puri, bhel puri, sev puri, dahi puri, momos (veg), momos (chicken), Maggi-style instant noodles, chole bhature (combo), dabeli, namkeen/bhujia, roasted chana, makhana (roasted), banana chips, mathri.

Sweets (12): gulab jamun, rasgulla, jalebi, kheer, gajar halwa, suji halwa, besan ladoo, motichoor ladoo, kaju katli, barfi, rasmalai, shrikhand.

Drinks (6): chai (milk + sugar), black coffee / filter coffee, nimbu pani, coconut water, sugarcane juice, mango shake.

Fruits & others (6): banana, mango, papaya, guava, roasted peanuts, soya chunks (cooked).

(Total 150. Extend to ~300 later with regional items: litti chokha, misal pav, thalipeeth, dal baati, undhiyu, appe, kothu parotta, Kerala parotta, neer dosa, poori bhaji, etc.)

**Hindi names:** we write them (रोटी, दाल तड़का, पोहा, …) with transliteration aliases ("roti", "chapati", "phulka") for search; Wikidata Hindi labels (CC0) can seed the list.

## Open risks / follow-ups
1. IFCT/INDB permission would greatly improve Indian accuracy — owner could email NIN (needs his decision; nothing sent).
2. OFF India pack quality: filter and flag; show "community data" label.
3. Confirm FNDDS South Asian items and CoFID dish list in CI (fdc.nal.usda.gov was unreachable from this sandbox).
4. CNF licence: OGL–Canada listed in metadata only; keep attribution and endorsement disclaimer.
5. INTERNET permission + Data safety/privacy text must be updated when downloads ship.
6. No medical claims; show values as estimates.
