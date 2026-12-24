# Kinetry diet and body module: v1 design

Status: design for implementers, revision 2, 22 Dec 2026. Branch `wip/diet`. Revision 2 applies every required change (R1–R23) and the agreed should-changes of [the design critique](reviews/diet-design-critique.md) (S2–S15; S1 and S16 declined, reasons in §13). Items the owner hasn't decided use the defaults in **§12 Owner decisions**, each marked "owner can change". Read with [plan.md](plan.md), [design.md](design.md) and the research in [research-diet/](research-diet/): [food-data.md](research-diet/food-data.md), [food-vision.md](research-diet/food-vision.md), [body-nutrition.md](research-diet/body-nutrition.md) (cited as **BN §x**), [modular.md](research-diet/modular.md).

The owner's ask: diet, body type, fat %, "skinny fat", a calorie counter, and photos to add calories. Photos are processed on the phone. Internet is used only to download free, non-rate-limited public data and cache it. Nothing leaves the app. Keep it modular so the Play download stays small.

Fixed limits for this module:
- Estimates only, always labelled. No medical claims. Adults only for numbers.
- Download only. No upload, no account, no API key, no analytics.
- No IFCT 2017 or INDB numbers (NIN copyright; INDB has no licence). They may be read by a human to sanity-check our values, never stored.
- Repo is public: no secrets in it. The test signing key stays a test key. **v1 has no manifest-signing key at all** (§8.3 "v1 trust model"): the app pins the SHA-256 of the manifest and of every pack in its own build.
- **No network request before the user taps a Download button** that shows the size (§7). Until then the app uses only the manifest bundled in the APK.
- Diet data and the safety answers never go to Google cloud backup (§6.4; owner can change).

---

## 0. Key decisions

| # | Decision | Why |
|---|---|---|
| 1 | **Food becomes a 5th bottom-bar tab, second place: Today · Food · Library · Progress · Plans.** Settings → Diet → Show Food tab (on by default) hides it; so does **Not for me** at the first open (§2.1). Labels are fitted to the slot width by measurement, never broken mid-word, never icon-only (§4.3). | Food is logged several times a day, more often than anything but Today. A section inside Today would bury search and the body screens. Merging Library and Plans to stay at 4 tabs was considered and rejected: it changes screens the owner likes. |
| 2 | The Food tab has two top tabs: **Log** (today's diary) and **Body** (profile, measurements, body composition, weight trend, targets). | Keeps body numbers one tap away from the log without a 6th tab. |
| 3 | Code in a plain library module **`:feature:diet`** inside the base APK. **Data and model download on first use.** No dynamic feature module. | Code is about 1 MB; the 22–35 MB of data and model download anyway (modular.md §1). |
| 4 | New shared modules **`:core:designsystem`** (theme, kit, glyph renderer and the kit's strings, moved out of `:app` in a refactor-only milestone D0) and **`:core:net`** (the only network code). Diet maths in `:core` (`core/diet/`, pure Kotlin). | `:feature:diet` can't depend on `:app`; the network code must be in one auditable place. |
| 5 | Network: the five layers of modular.md §2.2, exactly. `INTERNET` comes back; `ACCESS_NETWORK_STATE` stays. | MediaPipe has two telemetry paths (datatransport and native Clearcut via `java.net.URL`); each layer covers a gap. |
| 6 | Data is published as GitHub Releases of **this repo** (`rollychop/kinetry`), tags `data-v1`, `data-v2`… plus a rolling `data-current` release that holds only `manifest.json` and `manifest.json.sig`. The vision model has its own releases `vision-v<M>`. The manifest is signed (ECDSA P-256) and packs are matched to the app by a compat number and the Room identity hash, never by versionCode (§8.3). jsDelivr mirror built but **off** (owner can change). | No bandwidth limit, no key, fixed URLs. `releases/latest` can't be used: it points at the app's `release-N`. |
| 7 | Food data: one **base pack** (USDA CC0 + CoFID OGL v3 + our own computed Indian dishes; at most 4,000 curated foods) and a **separate ODbL barcode pack** (Open Food Facts India). CNF is dropped from v1 (it mostly duplicates SR Legacy). | ODbL share-alike stays inside its own file (food-data.md §1.4). |
| 8 | Photo logging: TinyCLIP ResNet-19M image tower (MIT), TFLite with int8 and float16 weights, run by MediaPipe `ImageEmbedder`; text embeddings computed in CI. Top-3 suggestions (built; was top-5) + search; the user always confirms. **Ships as "Beta", off by default, "accuracy not yet measured"** until a legally usable test set passes the gate (§9.4). The Licences screen states that the weights were trained on LAION-400M (owner can change: skip photo suggestions instead). | No commercially usable Indian food image dataset exists (food-vision.md §2). |
| 9 | Barcode: **ZXing Java core 3.5.x** (Apache-2.0), EAN/UPC readers only. | Pure Java, no native lib, about 0.2–0.4 MB after R8 vs about 1–1.5 MB per ABI for zxing-cpp. No ML Kit (closed, sends diagnostics). |
| 10 | No body-type (somatotype) classification. "Body type" becomes a **Body composition** card. "Skinny fat" is shown as **"Higher body fat at a typical weight"** (BN §3.4, §3.5). | Somatotype diets have no evidence; the plain label is kinder and accurate. |
| 11 | No photo-based body fat. No progress photos in v1. | BN §2.5. |
| 12 | Separate user database `diet.db` (`DietDatabase`) in `:feature:diet`, not a migration of `KinetryDatabase`. Packs are separate read-only Room DBs with suspend-only DAOs. | Diet migrations stay independent; "Delete diet data" is one DAO call; packs are swapped as files; `diet.db` can be left out of cloud backup on its own. |
| 13 | **MediaPipe usage metrics stay blocked** (layers a, b, d of §7). Owner can change (§12). | Matches "nothing leaves the app". |

---

## 1. Modules and files

```
settings.gradle.kts:  include(":app", ":core", ":core:designsystem", ":core:net", ":feature:diet")
```
Nested paths are kept (S1 declined, §13): `:core`'s own source sets are `core/src/**` only, so `core/designsystem/` and `core/net/` are separate project dirs. A child project depending on `:core` is normal Gradle.

| Module | Type | Contents |
|---|---|---|
| `:core` (exists) | Kotlin/JVM | New package `app.klabs.kinetry.core.diet`: `Energy.kt` (BMR, PAL, TDEE), `Targets.kt` (goal, floors, protein, fibre, water, rounding), `BodyComp.kt` (BMI classes, WHtR, Navy, RFM, Deurenberg, combine, insight rule), `Trend.kt` (EMA), `AdaptiveTdee.kt`, `Safety.kt` (age gate, no-targets reasons, gentle flags), `Portions.kt` (unit maths, S/M/L, oil level), `Gtin.kt` (check digit), `VisionScoring.kt` (cosine, top-k, temperature, kNN blend, non-food rejection). All unit-tested on the JVM. |
| `:core:designsystem` (new, D0) | Android library, depends on `:core` | `ui/theme/*`, `ui/kit/*` **and `ui/glyph/*`** (`PoseGlyph`, `GlyphMotion`; `ui/kit/Surfaces.kt` imports them) moved from `:app` **with package names unchanged** (`app.klabs.kinetry.ui.kit`, `…ui.theme`, `…ui.glyph`), fonts from `res/font`, `KtIcons`. Module namespace `app.klabs.kinetry.designsystem` (its own `R`). **The kit's strings move too**, in both `values/` and `values-hi/`, under the same names: every id the moved files reference (17 references across 12 ids today, among them `common_on`, `common_off`, `common_increase`, `common_decrease`, `common_back`, `player_more`, `player_less`, `search_short`, `library_search_clear`; the implementer lists the full set with `grep -o 'R.string.[a-z_]*'` over the moved files). R classes are non-transitive, so each `:app` file that uses a moved string imports `app.klabs.kinetry.designsystem.R` (aliased where it also uses the app's `R`). Pure move; screenshots must be pixel-identical before and after (D0 gate, `tools/screens/compare.py`). New kit pieces for diet (`EnergyArc`, `NutrientBar`, `GlassRow`, `UnitGlyphs`, §4.2) are added in D2, not D0. |
| `:core:net` (new, D1) | Android library | `NetGuard.kt` (URL handler factory, layer d), `AllowedHosts.kt`, `SafeHttp.kt` (the one OkHttp client, layer c), `ManifestVerifier.kt` (ECDSA P-256 over `manifest.json`, public key compiled in, §8.3), `PackDownloader.kt` (Range resume, size cap, SHA-256, gunzip, atomic rename; reads the guard state through an injected `() -> NetGuard.State`). The **only** module allowed to depend on OkHttp. |
| `:feature:diet` (new) | Android library | `app.klabs.kinetry.diet`: `DietEntry.kt` (nav graph + Today card API for `:app`), `ui/` screens, `data/user/` (`DietDatabase`, entities, DAOs, `DietRepository`), `data/pack/` (`FoodPackDatabase`, `BarcodePackDatabase`, `PackManager`, `PackWorker`), `vision/` (`FoodEmbedder`, `DishIndex`, `PhotoMemory`), `barcode/` (`BarcodeAnalyzer`), `settings/DietSettings.kt` (DataStore keys). Depends on `:core`, `:core:designsystem`, `:core:net`, Room, WorkManager, CameraX, `tasks-vision` (same version as `:app`), ZXing core. Room schema export to `feature/diet/schemas/`. |
| `:app` | Android app | Adds `KinetryApplication` (new in D1; installs `NetGuard` in `attachBaseContext`, skipped under Robolectric, §7d), the NSC, manifest changes, backup rules (§6.4), the Food tab, Today card, Settings → Diet entry, export/delete hooks. |

New dependencies (all Apache-2.0): `com.squareup.okhttp3:okhttp` 4.12.x (+ Okio), `androidx.work:work-runtime-ktx` 2.10.x, `com.google.zxing:core` 3.5.3. Test only: `okhttp3:mockwebserver`, `okhttp3:okhttp-tls`, `androidx.work:work-testing`.

ABI splits for the GitHub APKs (`app/build.gradle.kts`): `splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }`. Release prereleases upload arm64-v8a and armeabi-v7a; debug prereleases add x86_64 for emulators. All splits share one versionCode (only one installs per phone; Play gets the AAB, which ignores `splits`). README gets a "Which APK?" line (most phones: arm64-v8a). Expected release APK about 32 MB instead of 89 MB (modular.md §1.4).

Size budget (gate in CI with `bundletool get-size total` on the AAB, arm64 config): base download grows **≤ 1.5 MB** over `tools/size/baseline-arm64.txt` (committed in D0: the release-6 AAB's `get-size total`). The bundletool jar is downloaded by URL and checked against a pinned SHA-256 in `tools/size/bundletool.sha256`. Packs: base food ≤ 8 MB compressed, barcode-in ≤ 5 MB, vision model ≤ 25 MB, vision index ≤ 2 MB.

---

## 2. Screens and flows

Routes (Compose navigation, registered by `DietEntry.dietGraph()` from `:app`): `food` (tab: Log/Body), `food/setup`, `food/search?slot=`, `food/item/{foodRef}?slot=&entry=`, `food/quick?slot=`, `food/custom?barcode=`, `food/barcode?slot=`, `food/photo?slot=`, `body/profile`, `body/measure`, `body/weight`, `diet/targets`, `diet/support`, `settings/diet`, `settings/diet/packs`.

### 2.1 Food tab: first open (setup)
Shown once, skippable at every step, at most 3 steps after the intro (design.md first-run rule).

- **Intro:** headline "Food and body", one line of what it does, the disclaimer (BN §4.7) and the privacy chip `PHOTOS AND MEALS STAY ON THIS PHONE`. Accent **Set up**; text button **Just keep a food diary** (goes to just-track mode, still asks the age question); text button **Not for me · hide Food tab**, which sets `showFoodTab = false`, returns to Today and shows the snackbar "Food tab hidden. Turn it on in Settings → Food and body." 
- **Step 1, About you:** birth year (number field, 4 digits). Under 18 → the kind message from BN §4.1, then **diary without numbers** (§3.1) and setup ends. Then the optional question "Do any of these apply? (optional)": *Pregnant or breastfeeding* · *Eating disorder, now or in the past* · *A health condition that affects what you eat (for example diabetes on insulin, kidney disease)* · *None of these*. Any tick except "None" → no targets (§3.2). Only the outcome is stored (`noTargetsReason`), not which box.
- **Step 2, Body and activity:** sex used for the estimate (Male · Female · Prefer not to say), height (cm or ft/in), weight (optional: "Skip, just track"), activity (5 levels, BN §1.2 UI copy), diet preference (Veg · Egg · Non-veg · Any), BMI cut-offs (Asian · General WHO; **Asian is the default when the device region is IN**, read from `LocaleList`'s country, not the app language). Height uses `TickRuler`. Weight is a numeric field when Hide weight is already on (§2.8), otherwise `TickRuler`.
- **Step 3, Goal and display:** goal (Lose · Maintain · Build muscle · Just track). If weight was skipped, only **Just track** is offered, with the line "Add your weight later to get targets." Lose is not offered when BMI < 18.5; pace Gentle 0.25% · **Steady 0.5% (default)** · Faster 0.75% per week. Then display choices: Hide calories · Hide weight · Hide body fat (switches, all off).
- **End of step 3, food data offer:** a card "Download food data · 6.1 MB from GitHub. Nothing is uploaded." (size from the bundled manifest), the switch **Wi-Fi only** (on), accent **Download and finish** and text **Finish without it**. This is the first place the app may touch the network, and only on that tap (§7). Finish → Food Log.

### 2.2 Food Log (tab "Log")
Top to bottom:
1. `annotation` line: `MON 22 DEC · LUNCH NEXT` (no numbers in this line).
2. **Daily summary card** (`KtCard`):
   - **Energy arc**: a 240° `EnergyArc` (the protractor arc, like the rest timer), swept in `ink` with a hairline target tick; centre `numeralM` `≈1,450` and `annotation` `OF ≈2,100 KCAL` (eaten of target; no countdown "left" framing). Above target the same layout, the sweep simply passes the tick; no red, no accent, no extra words. Just-track: the arc becomes a plain `numeralM` total `≈1,450 KCAL TODAY`.
   - **Nutrients**: Protein and Fibre (they have targets) as `NutrientBar` rows: label + `annotation` value `62 / 95 G`, a 6dp `ink` bar with the nutrient's pattern (§4.2), target as a plumb tick. **Carbs and fat have no target, so they are text rows**, `CARBS 180 G` and `FAT 48 G` in `annotation`, never bars (a bar reads as a goal).
   - **Water**: `GlassRow` of 8–10 glass glyphs (250 ml each) laid out as **two rows of 5** with ≥ 8dp gaps (§4.2). Tapping glass k sets the count to k; tapping the last filled glass sets k − 1. TalkBack sees one adjustable node, "5 of 10 glasses", with increase and decrease actions.
   - Hide calories on: the arc is replaced by **plate balance**: food-group servings as mono counts (`CEREALS 4 · PULSES & PROTEIN 3 · VEG & FRUIT 2 · DAIRY 1`), from each food's `food_group`.
3. **Meal slot cards**, one `PlumbCard` per slot (rule in `inkMuted`, not a discipline colour): header `annotation` `BREAKFAST · ≈420 KCAL`; rows 56dp: food name (`titleS`), portion `1 katori · 150 g` (`bodyS`, `inkMuted`), kcal mono at the end, `EST` annotation on estimates; tap opens the serving sheet for editing (with Delete). An empty slot shows the row "Nothing logged" in `inkMuted`. Footer: outlined **Add**, text **Repeat from yesterday** (copies that slot's entries) and, in the slot's overflow, **Save as plate** (§2.5). Default slots: Breakfast · Lunch · Snacks · Dinner; Settings adds Early tea and Late night and renames slots (BN §5.1).
4. **Day status row**: "Is today's log complete?" Complete · Partial (feeds adaptive TDEE, BN §1.5), and the **Occasion day** switch (hides the target bar for the day, copy from BN §5.4).
5. **Data card** until the base pack is installed: "Download food data · 6.1 MB from GitHub. Nothing is uploaded. After this, Kinetry checks GitHub for updates when you open Food (at most once a day)." (size from the bundled manifest), the Wi-Fi-only note, accent **Download**. When the phone is on a metered network and Wi-Fi only is on, a text button **Use mobile data this time** enqueues this one download with `CONNECTED`. Without the pack, Quick add, custom foods and plates still work.

Primary action: sticky 56dp accent pill **Add food** (opens search for the next slot by time of day). It is the only accent on the screen.

### 2.3 Food search
- Pinned `KtSearchField` ("Search foods, in English or Hindi"). Top-bar icons: barcode (custom vector), camera (only when Photo suggestions beta is on), Quick add.
- Under the field, `KtTabs`: **Recent** (last 20 distinct foods from `food_log`) · **Favourites** · **My foods** (custom).
- Results (typing): rows **72dp** (wrap to 3 lines at 1.6×): name (display name, §6.2), Hindi name in `bodyS`, mono line `PER KATORI ≈180 KCAL · P 9 G`, a source annotation **only for non-Kinetry sources** (`USDA`, `UK COFID`, `COMMUNITY · OFF`), a diet annotation (`VEG`, `EGG`, `NON-VEG`; text, not a coloured dot) **only when `dietTag` is known** (Kinetry dishes and curated staples; others show none), and a star toggle. Foods matching the profile's diet preference rank first; nothing is hidden.
- Recent and Favourite rows (and results the user has logged before) get a trailing 48dp **+** that adds the food's default portion to the current slot in one tap.
- Ranking: custom foods and plates, then FTS prefix match on any word, then `popularity` (§6.2), then source quality (Kinetry dish > Foundation > SR Legacy > CoFID > FNDDS).
- **Logging speed** (measured, R17): after **Add** in the serving sheet, search stays open on the same slot with the snackbar "Added 2 roti · Undo". Acceptance UI test: "2 roti + 1 katori dal to Lunch" takes ≤ 5 taps from Recent and ≤ 7 taps with typing.
- No results: shrug vignette, "No match for 'xyz'." **Add as my food** (custom) and **Quick add**. Empty states for the tabs and for no pack: §2.11.

### 2.4 Serving sheet (`food/item`)
`KtSheet`:
- Title: food name; subtitle: Hindi name; `annotation` source and `ESTIMATE` where it is one.
- **Unit chips**: the units this food has (katori, roti, cup, glass, piece, plate, bowl, tbsp, tsp, slice, serving, g, ml), each with its `UnitGlyph`.
- **Quantity**: for count units (roti, puri, idli, piece, slice, egg) quantity chips **1 · 2 · 3 · 4** come first, then the `PillStepper` in 0.5 steps (0.5–10) for other amounts; **size** S · M · L where the portion table has sizes (roti, katori, piece).
- **Grams**: `numeralM` `≈150 g` with a `TickRuler` (5 g steps) for fine-tuning; editing grams switches the unit to g. Every change recomputes from the per-100 g values copied into the entry (§6.1), never by scaling the old totals.
- **Oil level** (cooked dishes with `oil_g_per_100g`): Light · Medium · Rich (§5.3); restaurant dishes default to Rich.
- Live preview: `numeralM` kcal (or the range `≈250–350 KCAL` when the dish has `kcal_low/high`; midpoint is logged) and `P · C · F · FIBRE` annotations.
- Slot chips (Breakfast…), then accent **Add to Lunch**. Editing an entry: **Save** + text **Delete**.

### 2.5 Quick add and custom foods
- **Quick add**: name (optional), kcal (required), protein/carbs/fat/fibre (optional). Stored as a log entry with `method = QUICK`, grams null.
- **Custom food** (`food/custom`): name, Hindi name (optional), **basis Per 100 g · Per serving** (kcal, P, C, F, fibre), serving label, serving grams (optional when the basis is per serving: many Indian packs print per-pack values only; such a food is logged in servings only), optional barcode. Saved to `custom_food`, searchable under My foods.
- **Saved plates** (thali, BN §5.1): **Save as plate** on a slot saves its entries (food, unit, count, size, oil level) under a name, e.g. "Usual lunch: 2 roti + dal + sabzi + curd". Plates show first under My foods and in search; one tap on a plate's **+** logs every item to the current slot as separate entries (method `PLATE`). Edit and delete from the plate's sheet.

### 2.6 Barcode scan (D4)
Always-dark camera chrome like the coach. A horizontal guide box, torch toggle, `annotation` `LOOKED UP ON THIS PHONE`. On a read: `CONFIRM` haptic, then the serving sheet with the product (source `COMMUNITY · OFF`, attribution line "Data from Open Food Facts, ODbL"). Not found: "This barcode isn't in the offline data yet." **Add as my food** (saves the barcode on the custom food, so the next scan finds it). **Type the number** fallback with GTIN check-digit validation. First use without the barcode pack: "Download barcode data (India) · 3.4 MB".

### 2.7 Photo suggestions (D4, Beta, off by default; owner can change)
- Settings → Diet → **Photo suggestions (beta)**, off by default, with the line "Suggests dishes from a photo. Accuracy not yet measured; you always choose." Turning it on offers the model download (size from manifest, Wi-Fi only switch, same rules as §7). With the switch off no model file is ever downloaded.
- Screen: always-dark camera chrome, shutter 64dp, chip `PHOTO STAYS ON THIS PHONE`. After capture: on-device embedding, then a results panel: **top-3 suggestions named in words** (Close match / Possible / Unlikely; no kcal on the list, which also suits Hide calories; built so in D4b, was top-5 chips with kcal), "Not here? Search" (opens search with the slot), **portion S · M · L** (0.7× / 1× / 1.4× the food's default serving, grams shown as `≈` estimate, editable in the serving sheet), slot, accent **Add**. Nothing is logged without a tap. If a non-food prompt scores highest: "This doesn't look like food. Search instead?"
- The photo bitmap is never written to disk and is released after the embedding. With **Remember my dishes** on (default on, explained on first use), the confirmed photo's embedding (512 numbers, not the picture) is kept in `diet_vision.db` for personal suggestions. Settings → **Forget my food photos** deletes it.
- `BETA` annotation chip on the screen until the eval gate passes (§9.4).

### 2.8 Body tab
1. **Body composition card** (replaces "body type"):
   - **Waist-to-height** headline: `numeralM` `0.52` with a mini tick ruler marked at 0.5 (plumb line) and the line "Keep your waist under half your height." Bands 0.40–0.49 / 0.50–0.59 / ≥ 0.60 shown as words (BN §3.2).
   - **BMI** with its neutral range label (Below typical · Typical · Above typical · High range), cut-off set from Settings (Asian default when locale is India; BN §3.1).
   - **BMI** under Hide weight: the number is hidden too (BMI plus height gives weight); only the range words show.
   - **Body fat estimate**: `≈22%` + `annotation` `LIKELY 19–25% · NAVY` (method + range, BN §2.4). Hide body fat on → this row is hidden.
   - **Insight** (only when the rule fires, BN §3.4): titled **"Higher body fat at a typical weight (estimate)"** with the supportive copy. The first time it is shown it adds one line: "This is often called 'skinny fat'." (flag `akaShown` in DataStore, never shown again). Action: **See a strength plan** (Plans) and the suggestion to set the goal to Maintain with protein 1.6 g/kg. With Hide body fat on, the insight keeps only its waist-based wording; the body-fat clause is dropped.
   - Low body fat note (BN §3.3) when the estimate is below **14% (women) / 6% (men)** (BN's thresholds; Navy already sends men under 5% to "please re-measure", so a 5% note could never show); never praise.
   - Every number has an info icon opening a method sheet (formula in words, range, "not validated in Indians" for RFM, etc.).
2. **Weight trend**: `LineChart` with raw weigh-ins as dim dots and the EMA trend line (accent dot only on the last trend point); range 4W · 3M · 1Y; one insight sentence ("Your trend is down 0.6 kg in 4 weeks."); "View as table". Hide weight on → chart hidden, only "Trend: going down / steady / going up" in words (or nothing, user choice). Copy: "Your trend smooths out day-to-day water changes." Weigh-in entry: `TickRuler` (0.1 kg / 0.2 lb). **With Hide weight on, the entry is a numeric field that starts empty, never shows the previous value and never shows the saved value afterwards** (the ruler's readout would reveal both); after saving only "Saved" shows. Line under it: "Once or twice a week is plenty." No reminders. With fewer than 2 weigh-ins: §2.11.
3. **Measurements**: last waist, neck, hip with dates; **Measure** opens a sheet with a pose-glyph standing figure and a hairline tape at the site being measured (reuse the glyph renderer; no images), the site description (BN §2.1), three readings averaged.
4. **Targets card**: `≈2,100 KCAL · PROTEIN 95 G · FIBRE 25 G · WATER 10 GLASSES`. **How this was worked out** opens `diet/targets`: BMR method and value, activity, goal adjustment, floor note if applied (neutral copy, BN §1.4), adaptive status ("Learning from your logs · 9 of 14 complete days"). Edit target: custom kcal clamped at the floor with the same neutral note; above 5000 asks to confirm.
5. **Profile** row → `body/profile` (edit setup answers, goal, pace, cut-off set, diet preference).

### 2.9 Today integration
A **Food today** card on Today, after the session card and before Quick start: compact `EnergyArc` (or plate balance / totals, following the display settings) + "≈1,450 of 2,100 kcal · Protein 62 of 95 g" and an outlined **Add food** (Today's accent stays on Start session). It appears **only after setup is finished or diary mode was chosen**, not merely because the tab is on; hidden when the Food tab is off. Under-18 / no-targets: "3 meals logged today".

### 2.10 Settings → Diet (`settings/diet`)
Grouped list with `annotation` headers:
- **Food tab**: Show Food tab.
- **Display**: Hide calories · Hide weight · Hide body fat · Just track mode. **Hide calories** removes every kcal figure from search rows, the serving sheet, slot headers, entry rows, photo chips, plates, the Food today card and the targets card (protein, fibre and water stay). **Hide weight** removes weight, BMI number, goal weight and the trend numbers everywhere, Today included. Acceptance (D2): with Hide calories on, no diet screenshot's text tree contains "kcal" or "किलो कैलोरी"; with Hide weight on, none contains a weight value (test over the screenshot semantics tree).
- **Meals**: slot names, show Early tea, show Late night.
- **Units**: weight uses the app's kg/lb; length cm / in (new); energy kcal.
- **Estimates**: BMI cut-offs (Asian / General WHO), diet preference (Veg · Egg · Non-veg · Any).
- **Photo suggestions (beta)**, Remember my dishes, Forget my food photos.
- **Downloads** → `settings/diet/packs`: each pack with name, version, installed size, download size, source line, **Remove**; Wi-Fi only (default on); **Check for updates** (a network request only on this tap until a first pack is installed, §7); last checked time. A line: "Downloads come from GitHub. Nothing is uploaded." The installed list is read from disk (`installed.json` plus file checks, §7), never from settings.
- **Support** → `diet/support` (§3.5).
- **Delete diet data** (confirm dialog): profile, food log, water, weigh-ins, measurements, targets history, custom foods, favourites, photo memories. Packs stay (removed separately). Settings → Data → Delete all data also calls it.
- **About** → Licences screen with the data-source section (§10).

### 2.11 Empty states (exact copy; one glyph vignette plus one action each, as in design.md)
| Where | Copy | Action |
|---|---|---|
| Log, empty slot | Row "Nothing logged" in `inkMuted` | the slot's **Add** |
| Search before the base pack | "Food data isn't downloaded yet. You can still quick add." | **Download · 6.1 MB** and **Quick add** |
| Recent | "Foods you log show up here." | none |
| Favourites | "Tap the star on a food to keep it here." | none |
| My foods | "Foods you add yourself show up here." | **Add my food** |
| Body, no waist | "Add your waist to see your waist-to-height ratio." | **Measure** |
| Weight, < 2 weigh-ins | "Your trend line starts after two weigh-ins." | **Add weigh-in** |
| Downloads, nothing installed | "No food data on this phone yet." | **Download** |

Each string exists in English and Hindi; a screenshot test covers each state.

---

## 3. Safety (must-haves, each with a test)

### 3.1 Adults-only numbers
- Birth year asked before any number. Age = current year − birth year; when that gives exactly 18, one more question: "Have you had your birthday this year?" (No → 17). Age for the BMR uses the same number.
- Under 18: **diary without numbers**: food log with portions only, no kcal, no targets, no Body tab (adult BMI cut-offs don't apply to under-18s), no weight trend numbers, no photo kcal. Workouts unaffected. Copy from BN §4.1.
- 65+: targets allowed; goal defaults to Maintain; line "Check with your doctor before changing your diet."

### 3.2 No targets for some users
`noTargetsReason` ∈ {NONE, PREGNANCY_OR_BREASTFEEDING, HEALTH_CONDITION} → just-track mode forced, targets hidden, matching copy from BN §4.5, Support link. Logging still works. The user can change the answer in Profile.
- **Where it is stored:** `noBackupFilesDir/diet/safety.json` (written atomically), **never in `diet.db`** and never in DataStore, so it can't reach any backup. The eating-disorder box maps to HEALTH_CONDITION and only the outcome is stored.
- **After a restore or phone transfer** the file is missing: setup asks the optional question again before showing any target (`SafetyRestoreTest`).

### 3.3 Limits (in `core/diet/Targets.kt`)
- Floors: `target = max(TDEE − deficit, BMR_mifflin, sexFloor)`, sexFloor 1200 F / 1500 M / 1500 not said (BN §1.4). Round to 50; **round up when a floor applied**.
- Deficit = min(W × rate × 7700 / 7, 0.25 × TDEE, 750). Rate options 0.25 / 0.5 / 0.75 %/week; internal max 1%.
- **No Lose goal when BMI < 18.5**; goal weight ≥ weight at BMI 18.5; on Lose, if BMI drops below 18.5 the goal switches to Maintain with a kind note.
- Gain: +5% (default) or +10% of TDEE, cap +15% / +500 kcal.
- Custom targets: clamped at the floor; > 5000 needs confirmation.
- No "eat back exercise calories" in v1 (the activity level already counts training, BN §1.2).

### 3.4 Gentle flags (`Safety.kt`, BN §4.4)
Non-blocking card, plain `surface` with the Info icon, never accent or error colour, dismissible, each kind at most once per 14 days (`flag_shown` table):
- Trend loss > 1% body weight/week averaged over 3 weeks → slower-pace message + offer **Switch to gentle pace**.
- Logged intake below the floor on ≥ 5 of the last 7 complete days → "eating enough" message + Support link.
- Target edited below the floor twice → Support info once.
- Weight gain on a Lose goal is never flagged.

### 3.5 Support screen (`diet/support`)
- "If you're worried about your eating, talking to a doctor, dietitian or mental health professional can help."
- **India: Tele-MANAS 14416** (toll-free, 24/7). Button **Call 14416** uses `ACTION_DIAL` (opens the dialer; no permission).
- No confidentiality claims. Other countries: generic line only in v1 (add Beat / National Alliance for Eating Disorders later, numbers checked first; never NEDA's old line).

### 3.6 Words and design
- Banned in diet strings (en): good, bad, clean, junk, cheat, guilt, guilt-free, sinful, earn, burn off, obese, overweight, skinny fat (except the one `diet_insight_aka` string), "over budget", "streak". `DietCopyTest` scans the strings named `diet_*`, `food_*` and `body_*` in `values/strings.xml` and `values-hi/strings.xml` (the coach's "Looks good" is outside its scope) (Hindi list: बुरा, गंदा, मोटापा, धोखा; the Hindi read-through still checks the rest).
- Over target is neutral text, same colour. No streaks, no leaderboards, no before/after, no red days.
- Every computed number shows `≈` or an `EST`/`ESTIMATE` annotation and has an info sheet with its method.
- Fasting days and late meals are normal slots; never suggest skipping meals.
- Disclaimer (BN §4.7) at setup and in Settings → Diet → About.

---

## 4. Design language for diet screens

### 4.1 Rules (additions to design.md, the critic checks them)
- Same tokens, type and kit. **No new hex colours** (so no new contrast work). **Discipline colours stay for disciplines** (design.md B1/B2): nutrient bars are `ink` and differ by pattern only (§4.2).
- One accent per region: Add food (Log), Add / Save (sheets), Download (data card), the shutter (camera). Arcs and bars are `ink` or nutrient colours.
- No food photos or stock icons. Food has no pictures; units have glyphs.
- The angle arc, not a ring, for energy. Rulers, not sliders, for grams, weight and height.
- 1.6× text: nutrient rows stack label over bar; search rows wrap to 3 lines; the 5-item bottom bar follows §4.3 (labels fitted by measurement, never broken mid-word, never icon-only; tested on 360dp in English and Hindi).

### 4.2 New kit pieces (`:core:designsystem`)
| Piece | Spec |
|---|---|
| `EnergyArc(eaten, target?, hidden)` | 240° sweep, 8dp stroke `ink` on `hairline` track, target tick 3dp `inkMuted`, `dataSpring` sweep (none with reduced motion), centre "≈1,450" over "OF ≈2,100 KCAL", contentDescription "About 1,450 of 2,100 kilocalories today". |
| `NutrientBar(nutrient, amount, target)` | Only for nutrients **with a target** (protein, fibre; target is not optional). `ink` fill with a pattern: Protein solid, Fibre dots (existing `drawPatternRect`); hatch and stripes are reserved for any later targeted nutrient. Label + mono value always. Carbs and fat use a text row, not this piece. |
| `GlassRow(filled, total, onSet)` | Custom glass vectors 24dp grid, 1.75dp stroke; filled glass = ink fill. Each glass a 48dp target; **two rows of 5** with ≥ 8dp gaps (10 × 48dp = 480dp would not fit the ≈288dp card content width on a 360dp phone). Tap k sets k; tap the last filled glass sets k − 1. One adjustable semantics node ("5 of 10 glasses", increase/decrease custom actions); the glasses themselves are hidden from TalkBack. |
| `UnitGlyphs` | katori, roti, cup, glass, plate, bowl, piece, spoon, slice, scale (g): custom `ImageVector`s, 24dp grid, 1.75dp stroke. |

Motion: a logged food row fills from the leading edge like a logged set (280ms); no bumps for calories; reduced motion = instant.

### 4.3 Bottom bar with five tabs (`KtBottomBar`, changed in D2)
Measured with `res/font/instrument_sans.ttf` at wght 600, 15sp: "Progress" is 63.4dp at 1.0× and 82.4dp at 1.3×. Five items on a 360dp phone leave 68dp per label (72dp slot − 4dp padding), so a fixed 1.3× cap breaks the word, and 1.6× (101dp) cannot fit at all.

Solution: **labels are fitted to the slot by measurement**, not by a fixed cap.
- With ≥ 5 items, `KtBottomBar` measures every label in the current locale with `rememberTextMeasurer` at the user's scale. If the widest label doesn't fit the slot width, the label scale steps down until it does (`labelScale = min(userScale, fitScale)`, floor 1.0×; never below the system default size). The 4-item bar keeps today's rule. On a 360dp phone this gives about 1.07× for English; on a 411dp phone about 1.2×.
- The bar still responds to large text: icons grow from 24dp to 28dp at ≥ 1.3× and the bar height grows to keep 48dp targets. Each tab's full label is its content description, and the screen title under it scales fully, so nothing is lost at 1.6×.
- Hindi labels: **खाना** for Food (short) and keep **प्लान**; the measured fit covers Hindi the same way.
- If even 1.0× doesn't fit (a narrow phone or a future language), a label may wrap to two lines **only at a space** (`Hyphens.None`, word-boundary line breaking); a single word that still doesn't fit shrinks until it does (floor 12sp). It is never broken mid-word or ellipsised.
- Update the code comment "Four labels share 360dp".
- `BottomBarLabelTest` (Robolectric, 360dp and 411dp): English and Hindi at 1.0, 1.3 and 1.6×, five tabs and four tabs: no label breaks inside a word, no label is clipped, every tab has a ≥ 48dp target and a content description equal to its label.

---

## 5. Formulas (all in `:core`, citing BN)

| Function | Formula | BN |
|---|---|---|
| `bmrMifflin(sex, kg, cm, age)` | 10W + 6.25H − 5A + 5 (M) / −161 (F) / −78 (not said) | §1.1 |
| `bmrKatch(lbm)` | 370 + 21.6 × LBM, LBM = W(1 − BF/100); used only with device, Navy or RFM BF the user accepted; prior = mean(Mifflin, Katch) | §1.1 |
| `tdeePrior` | BMR × PAL {1.2, 1.375, 1.55, 1.725, 1.9} | §1.2 |
| `kcalTarget` | §3.3 above | §1.3–1.4 |
| `proteinTarget` | g/kg: just track / sedentary 1.0, light–moderate 1.2, strength-focused or losing while training 1.6; reference weight = weight at BMI 24.9 (WHO) or 22.9 (Asian) when above; display cap 2.2 g/kg; "Higher body fat at a typical weight" → 1.6 | §1.6 |
| `fibre`, `water` | 25 g; water 2.0 L F / 2.5 L M / 2.25 L not said, shown as 250 ml glasses (rounded up) | §1.7 |
| `ema` | α = 2/(N+1), N = 20 (α ≈ 0.095 per day). **Time-aware:** on each weigh-in, `α_eff = 1 − (1 − α)^Δdays`, Δdays = days since the previous weigh-in (≥ 1). Without this, twice-weekly weigh-ins (the app's own advice) would lag about 10 weeks. Days without a weigh-in carry the trend. | §1.5 |
| `adaptiveTdee` | window 21 d (min 14 complete days, ≥ 6 weigh-ins); intake mean of complete days; TDEE_obs = intake − ΔTrend × 7700 / D; confidence = clamp(days/28) × clamp(weighIns/10); blend; clamp 0.75–1.35 × prior; **each recompute moves the shown target by at most ±150 kcal**, and there is at most one recompute per Food-tab open after ≥ 7 days since the last snapshot (no background work); ignore the first 7 days after `goalStartedEpochDay` when the goal is a deficit; floors re-applied. | §1.5 |
| `bmiClass(bmi, set)` | WHO 18.5/25/30; Asian 18.5/23/27.5 (India note in the info sheet: clinics use 25) | §3.1 |
| `whtr` | waist / height; bands 0.5 / 0.6 | §3.2 |
| `bfNavy` | metric Hodgdon–Beckett; guards (waist − neck ≤ 0 → reject); clamp 3–60; outside 5–55 → "please re-measure"; ±4 | §2.1 |
| `bfRfm` | 64 − 20 × H/waist + 12 × female; ±5; "not validated in Indians" | §2.2 |
| `bfDeurenberg` | 1.20 BMI + 0.23 A − 10.8 male − 5.4; ±6; only when no waist; "rough, based on BMI" | §2.3 |
| `bfCombined` | device > Navy > RFM > Deurenberg; Navy + RFM → mean, range covers both ± 3. Sex "not said": female/male average of the formulas, range widened by 2. | §2.4 |
| `higherFatAtTypicalWeight` | typicalBMI ∧ (WHtR ≥ 0.50 ∨ waist ≥ 90 M / 80 F ∨ BF ≥ aboveTypical(age, sex) + 2); skip when any input is missing | §3.3–3.4 |
| `oilAdjust(level, servingG)` | Light −50% of the recipe's added oil, Rich +75%, Medium 0; added-oil grams × 9 kcal from fat | §5.3 |

`core/src/test/kotlin/.../diet/*Test.kt` must include every row of the **BN §6 test vectors**, plus the rounding rule (floor → round up). `TrendTest` adds: daily and twice-weekly weigh-ins sampled from the same underlying line give trends within 0.2 kg of each other after 6 weeks; a 10-day gap moves the trend by `α_eff`, not by one α step.

---

## 6. Data model

### 6.1 User data: `DietDatabase` (`diet.db`, version 1, schemas exported, migrations tested like `DbMigrationTest`)
In the app's database directory, but **excluded from Google cloud backup** and kept in phone-to-phone transfer (§6.4; owner can change). The safety answer is not in this database (§3.2).

```
diet_profile(id INTEGER PK = 1, birthYear INT, sexForEstimate TEXT M|F|X, heightCm REAL,
             activity TEXT SEDENTARY|LIGHT|MODERATE|VERY|EXTREME, goal TEXT LOSE|MAINTAIN|GAIN|TRACK,
             ratePctPerWeek REAL, gainPct REAL, goalWeightKg REAL?, dietPref TEXT VEG|EGG|NONVEG|ANY,
             bmiCutoffs TEXT ASIAN|WHO, goalStartedEpochDay INT,   -- set whenever goal or pace changes
             customKcal INT?, disclaimerSeenAt INT, createdAt INT, updatedAt INT)
             -- no noTargetsReason here: it lives in noBackupFilesDir/diet/safety.json (§3.2)
weigh_in(epochDay INT PK, kg REAL, createdAt INT)                     -- one per day, last entry wins
measurement(id PK, epochDay INT, waistCm REAL?, neckCm REAL?, hipCm REAL?,
            deviceBfPct REAL?, deviceLabel TEXT?, createdAt INT)       -- index epochDay
food_log(id PK, uid TEXT UNIQUE, epochDay INT, slot TEXT, loggedAt INT,
         foodRef TEXT?,            -- "base:kin:dal-tadka", "base:usda:171705", "bar:8901…", "custom:12", null for quick add
         packVersion INT?, method TEXT SEARCH|RECENT|FAVOURITE|CUSTOM|QUICK|BARCODE|PHOTO|REPEAT|PLATE,
         name TEXT, nameHi TEXT?, unit TEXT?, unitCount REAL?, sizeTag TEXT? S|M|L, grams REAL?,
         oilLevel TEXT? LIGHT|MEDIUM|RICH,
         kcal100 REAL?, protein100 REAL?, carbs100 REAL?, fat100 REAL?, fibre100 REAL?,
         oilGPer100g REAL?, gramsPerUnit REAL?,      -- per-100 g copy of the food at log time
         kcal REAL, proteinG REAL, carbsG REAL, fatG REAL, fibreG REAL, sugarG REAL?, sodiumMg REAL?,
         kcalLow REAL?, kcalHigh REAL?, foodGroup TEXT?, isEstimate INT, barcode TEXT?)
         -- index (epochDay, slot); totals and per-100 g values are a COPY made at log time
day_status(epochDay INT PK, complete INT?, occasion INT)
water(epochDay INT PK, ml INT)
favourite(foodRef TEXT PK, name TEXT, addedAt INT)
custom_food(id PK, name, nameHi?, basis TEXT PER_100G|PER_SERVING,
            kcal, proteinG, carbsG, fatG, fibreG,          -- per 100 g or per serving, by basis
            servingLabel TEXT, servingG REAL?,             -- null allowed only for PER_SERVING
            barcode TEXT? UNIQUE, createdAt, updatedAt)
plate(id PK, name TEXT, createdAt INT, updatedAt INT)
plate_item(id PK, plateId INT, position INT, foodRef TEXT?, name TEXT, unit TEXT?, unitCount REAL?,
           sizeTag TEXT?, grams REAL?, oilLevel TEXT?, kcal100 REAL?, protein100 REAL?, carbs100 REAL?,
           fat100 REAL?, fibre100 REAL?, oilGPer100g REAL?, gramsPerUnit REAL?,
           kcal REAL, proteinG REAL, carbsG REAL, fatG REAL, fibreG REAL)   -- index plateId; FK CASCADE
target_snapshot(weekStartEpochDay INT PK, tdeePrior REAL, tdeeObs REAL?, confidence REAL,
                tdeeUsed REAL, kcalTarget INT, proteinG INT, fibreG INT, waterMl INT,
                floorApplied INT, reason TEXT)                          -- explains every target change
flag_shown(kind TEXT PK, lastShownAt INT, dismissedAt INT?)
```
Editing an entry's grams, unit, size or oil level **recomputes its totals from the copied per-100 g values** (`Portions.recompute`, with the oil adjustment applied to `oilGPer100g`), so pack updates and pack removal never change history and an oil change still works after the pack is gone. Quick-add entries (no per-100 g values) are edited as totals. Recent = `SELECT foodRef, name, MAX(loggedAt) … WHERE foodRef IS NOT NULL GROUP BY foodRef ORDER BY 3 DESC LIMIT 20` (without the filter every quick add would collapse into one null row).

`diet_vision.db` (separate Room DB at `noBackupFilesDir/diet_vision.db`, not backed up): `photo_memory(id PK, foodRef TEXT, embedding BLOB /*D float16*/, modelVersion INT, createdAt INT)`, index foodRef; capped at 2,000 rows (oldest dropped); rows from another model version are ignored and pruned.

Settings (DataStore file `diet_settings`, `DietSettings`): showFoodTab, setupState (NONE|DONE|DIARY), hideCalories, hideWeight, hideBodyFat, justTrack, slot names and toggles, lengthUnit, wifiOnly, photoBeta, rememberDishes, akaShown, lastManifestCheck. **No installed-pack records here** (they are on disk, §7). The file is excluded from cloud backup with `diet.db` (§6.4).

Export: `LogTransfer` JSON gets a `diet` section (profile, logs, weigh-ins, measurements, custom foods, favourites, plates; never the safety answer) in D3; import merges by `uid`/day. Export is a file the user saves through the system picker, which is not an upload by the app.

### 6.2 Read-only packs (built by CI, opened in place)
Files in `noBackupFilesDir/diet/packs/`. Room `@Database(…, exportSchema = true)` classes in `:feature:diet` whose exported schema JSON the CI builder reads, so `room_master_table` identity hash and `PRAGMA user_version` match and Room never writes (modular.md §4). Opened with `journalMode(TRUNCATE)`; in `onOpen`: `PRAGMA query_only = 1` and, on API 30+, `PRAGMA trusted_schema = OFF`. Before a new pack file is swapped in, the downloader opens it with plain `SQLiteDatabase.openDatabase(…, OPEN_READONLY)` and requires `PRAGMA quick_check` = `ok` and the `room_master_table` identity hash to equal the app's compiled hash (§8.3); otherwise the file is deleted. Swap = close, atomic rename, reopen.

**DAOs are suspend-only.** Room's `InvalidationTracker` creates TEMP triggers when a `Flow`, `LiveData` or `PagingSource` observes a table, which `query_only` is expected to reject. So `FoodPackDatabase` and `BarcodePackDatabase` DAOs expose only `suspend` functions (a lint-style unit test reflects over the DAO interfaces and fails on any non-suspend method). `FoodPackOpenTest` calls every pack DAO method after `onOpen` on the fixture.

`FoodPackDatabase` (`food-base-vN.db`):
```
food(id TEXT PK,                 -- "kin:dal-tadka", "usda:171705", "cofid:11-845"
     source TEXT, sourceId TEXT, nameEn TEXT, nameHi TEXT?, nameHiFold TEXT?, nameHiLatn TEXT?, aliases TEXT,
     foodGroup TEXT CEREAL|PULSE_PROTEIN|VEG_FRUIT|DAIRY|FAT_SUGAR|DRINK|MIXED|OTHER,
     dietTag TEXT VEG|EGG|NONVEG|UNKNOWN, isDish INT, isLiquid INT, densityGPerMl REAL?,
     kcal REAL, proteinG REAL, carbsG REAL, fatG REAL, fibreG REAL,       -- per 100 g (or 100 ml if liquid)
     sugarG REAL?, sodiumMg REAL?, satFatG REAL?, kcalLow REAL?, kcalHigh REAL?,
     oilGPer100g REAL?, quality INT, popularity INT, defaultPortionId INT?)
portion(id INT PK, foodId TEXT, unit TEXT, sizeTag TEXT?, labelEn TEXT, labelHi TEXT, grams REAL)
                                 -- index foodId
food_fts  @Fts4(contentEntity = Food) over nameEn, nameHiFold, nameHiLatn, aliases   -- simple tokenizer
pack_info(key TEXT PK, value TEXT)  -- packId, version, builtAt, source versions, licences
```
`BarcodePackDatabase` (`food-barcode-in-vN.db`): `product(code TEXT PK, name, brand?, quantityLabel?, kcal, proteinG, carbsG, fatG, fibreG?, sugarG?, sodiumMg?, servingG?, dietTag, quality)` + `pack_info`. Not merged with the base pack, never encrypted (ODbL).

Search query: the query is folded with `HindiFold` (below), each word → `word*`, `MATCH` on `food_fts`, join `food`, order by `popularity DESC, quality DESC`, limit 50; custom foods and plates searched with `LIKE` in `diet.db` and placed first. Hindi works with FTS4 `simple` (measured in modular.md §4).

**Hindi folding (`core/text/HindiFold.kt`, pure Kotlin, shared by the app and the Python builder's port `tools/diet/hindi_fold.py`, kept equal by a shared vector file `data/diet/hindi_fold_vectors.tsv` that both test suites read):** Unicode NFC, then remove nukta U+093C, map candrabindu U+0901 → anusvara U+0902, strip ZWJ U+200D and ZWNJ U+200C. Keyboards and sources disagree (ड़ is U+095C or U+0921 U+093C; मूँग vs मूंग). NFC turns U+095C into U+0921 U+093C first (it is a composition exclusion), so both forms fold to ड. The builder writes `nameHiFold`; the display keeps `nameHi` unchanged.

`FoodSearchHindiTest` (Robolectric, fixture pack): `चा*` matches चावल and not चिकन करी / चना मसाला; "तड़का" typed with U+095C and with U+0921 U+093C both match दाल तड़का; "मूंग" matches "मूँग दाल"; "चावल" and "rice" both put cooked rice in the top 3.

**Search quality (curate, rank, name):**
- The base pack holds **at most 4,000 foods**, chosen by the selection lists `data/diet/select/usda.txt` and `cofid.txt` (CI fails above the cap).
- `popularity` comes from `data/diet/popularity.toml`: Kinetry dishes and about 300 curated Indian staples get 100–1000; everything else 0.
- `data/diet/display_names.toml` rewrites source names for display ("Rice, white, long-grain, regular, cooked" → "Rice, white, cooked"); the source name stays in `aliases`.
- Hindi names are **required for every curated staple**, not only `kin:` foods (CI check).
- `dietTag` is set only for Kinetry dishes and curated staples; all others are `UNKNOWN` and show no annotation (a wrong VEG tag breaks trust).

### 6.3 Indian household measures (`data/diet/portions.toml`, our own numbers)
katori 150 ml (≈150 g cooked dal/sabzi; 120 g dry sabzi) · roti S 30 / M 40 / L 55 g · paratha 80 g · puri 25 g · cup (chai) 150 ml · glass 250 ml · bowl 250 ml · plate (biryani/pulao) 250 g · idli 40 g · dosa M 90 g · tbsp 15 g · tsp 5 g · piece per food (samosa 60 g, gulab jamun 40 g, egg 50 g) · slice (bread 28 g). S/M/L for dishes without sizes = 0.7 / 1 / 1.4 × default portion.

### 6.4 Backup (owner can change: §12 item 3)
Default: **diet data never goes to Google cloud backup**; phone-to-phone transfer keeps it. Packs, the vision memories and the safety answer are in `no_backup/` and never move.

`data_extraction_rules.xml` (Android 12+), inside `<cloud-backup>` after the existing includes:
```xml
<exclude domain="database" path="diet.db"/>
<exclude domain="database" path="diet.db-wal"/>
<exclude domain="database" path="diet.db-shm"/>
<exclude domain="file" path="datastore/diet_settings.preferences_pb"/>
```
`<device-transfer>` is unchanged (the includes already cover `diet.db` and the settings file). `backup_rules.xml` (Android 11 and below, which has no transfer/cloud split) gets the same four excludes. The comments at the top of both files say why. `BackupRulesTest` parses both XML files and asserts: the excludes are present in `<cloud-backup>` and the legacy file, absent from `<device-transfer>`, and `no_backup` paths appear nowhere. The privacy policy and Data safety drafts say: "Food, weight and body data stay on this phone. They are not included in Google cloud backup; Android's phone-to-phone transfer can copy them to your new phone."

---

## 7. Network: download only (modular.md §2.2, all five layers)

### (a) Network Security Config with a dead trust anchor
`app/src/main/res/xml/network_security_config.xml`, `android:networkSecurityConfig="@xml/network_security_config"` on `<application>`:
```xml
<network-security-config>
  <base-config cleartextTrafficPermitted="false">
    <trust-anchors><certificates src="@raw/kt_dead_ca"/></trust-anchors>
  </base-config>
  <domain-config cleartextTrafficPermitted="false">
    <domain includeSubdomains="false">github.com</domain>
    <domain includeSubdomains="false">objects.githubusercontent.com</domain>
    <domain includeSubdomains="false">release-assets.githubusercontent.com</domain>
    <!-- cdn.jsdelivr.net is added here and to allowed-hosts.txt only if the owner turns the mirror on (§12) -->
    <trust-anchors><certificates src="system"/></trust-anchors>
  </domain-config>
</network-security-config>
```
`res/raw/kt_dead_ca.pem`: a self-signed P-256 CA made once by `tools/net/make_dead_ca.sh` (`openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout /dev/null -subj "/CN=Kinetry dead trust anchor" -days 36500 -out kt_dead_ca.pem`): the private key is never written anywhere, so nothing can ever chain to it. Only the public cert is committed (not a secret); its SHA-256 is in `tools/net/kt_dead_ca.sha256`. No `<debug-overrides>`, no `user` anchors. OkHttp on Android uses the platform trust manager with the hostname-aware check, so NSC applies to it too (verify on a phone, §7e).

### (b) Remove the datatransport backend only
In `app/src/main/AndroidManifest.xml`: delete the two `tools:node="remove"` permission lines; declare `<uses-permission android:name="android.permission.INTERNET"/>` with a comment ("download-only; see docs/diet-plan.md §7"); keep `ACCESS_NETWORK_STATE` (WorkManager); add
```xml
<service android:name="com.google.android.datatransport.runtime.backends.TransportBackendDiscovery" tools:node="remove"/>
```
Keep `JobInfoSchedulerService` and `AlarmManagerSchedulerBroadcastReceiver` (crash risk otherwise). No Gradle excludes.

### (c) One client, GET only, allow-listed (`:core:net`)
- `SafeHttp` holds the only `OkHttpClient`: `followRedirects(false)`, `followSslRedirects(false)`, `cookieJar(CookieJar.NO_COOKIES)`, `cache(null)`, timeouts 15 s connect / 30 s read, `retryOnConnectionFailure(true)`.
- Public API has **no way to send a body**: `suspend fun get(url: HttpUrl, rangeFrom: Long? = null): Response` and `head(url)`. Internally builds `Request.Builder().get()`.
- Every hop checked by `AllowedHosts.check(url, hop)`: scheme `https`, host in `AllowedHosts.DOWNLOAD` exactly; **the first URL must have no query or fragment**; redirect hops may carry a query only to `objects.githubusercontent.com` / `release-assets.githubusercontent.com` (GitHub's signed storage URLs). Redirects followed manually, max 5, each re-checked. A network interceptor re-asserts method ∈ {GET, HEAD} and host as defence in depth.
- Headers: `User-Agent: Kinetry/<versionName>`, `Accept-Encoding: identity`, optional `Range`. No IDs, no query parameters, nothing else.
- `tools/net/check_net_usage.py` (CI): fails if `okhttp3`, `HttpURLConnection`, `HttpsURLConnection`, `openConnection(`, `openStream(`, `WebView` or `DownloadManager` appears in Kotlin/Java sources outside `core/net/`, or if any module other than `:core:net` declares OkHttp.

### (d) `NetGuard`: no `java.net.URL` HTTP for anyone else
`KinetryApplication.attachBaseContext` calls `NetGuard.install()` first:
```kotlin
URL.setURLStreamHandlerFactory { p -> if (p == "http" || p == "https" || p == "ftp") BlockedHandler else null }
```
`BlockedHandler.openConnection` throws `IOException("Network is download-only in Kinetry")`. Other protocols (`file`, `jar`) return `null` and keep the platform handlers. Idempotent (`AtomicBoolean`); if a factory was already set (`Error`), `NetGuard.state = FAILED` and **`PackDownloader` refuses to run** (fail closed for our side; a test makes sure this never happens).

**Under Robolectric the guard is not installed.** Every Robolectric test (screenshots included) starts `KinetryApplication`, and Robolectric downloads its android-all jars through `java.net.URL`; the factory can be set only once per JVM, across sandboxes. So `attachBaseContext` begins with `if (Build.FINGERPRINT == "robolectric") return` before `NetGuard.install()` (the check sits in one function, `NetGuard.shouldInstall()`, which `NetGuardRobolectricSkipTest` covers). `PackDownloader` reads the guard state through an injected `() -> NetGuard.State`, so its tests run with a fake `INSTALLED` state and no factory. The real factory is tested only in `NetGuardOkHttpTest`, which keeps its own forked test task (`forkEvery = 1`, filtered to that class).

**Does it break our client? No, by design:** OkHttp opens its own sockets through `SocketFactory`/`SSLSocketFactory` and parses with `HttpUrl`; it never calls `URL.openConnection`. Where it creates a `java.net.URL` (`HttpUrl.toUrl()`), construction only looks the handler up (ours) and never calls it. MediaPipe's native Clearcut and datatransport's CCT both go through `HttpURLConnection` → blocked whatever the host. Health Connect, CameraX, TTS and WorkManager use IPC, not HTTP. Proven by `NetGuardOkHttpTest` (JVM, own forked test task because the factory is once per JVM): install the guard, assert `URL("https://play.googleapis.com/log").openConnection()` throws, then download a file over HTTPS from `MockWebServer` (with an `okhttp-tls` held certificate) through `SafeHttp` and check the bytes.

### (e) Checks
- `tools/net/check_merged_manifest.py` (replaces "No INTERNET permission in the merged manifest" in `debug-build.yml`; runs on debug **and** release merged manifests): `INTERNET` present (expected); no `TransportBackendDiscovery` service; no `backend:com.google.android.datatransport.cct.CctBackendFactory` meta-data; `networkSecurityConfig` set; NSC base anchors = only `@raw/kt_dead_ca` (no `system`, no `user`); domain-config hosts == `AllowedHosts.DOWNLOAD` (read from `core/net/allowed-hosts.txt`, the single source the Kotlin file is checked against by a unit test); no `debug-overrides`; dead CA hash matches.
- Unit tests: `SafeHttpTest` (POST impossible by API; off-list host refused; redirect to off-list host refused at the hop; `http://` refused; query on the first URL refused; > manifest size aborted; SHA mismatch deletes the file), `NetGuardOkHttpTest`, `AllowedHostsMatchNscTest`.
- Instrumented/Robolectric: `getServiceInfo(TransportBackendDiscovery)` throws `NameNotFoundException`; pose and embedder still run (existing pose tests).
- **Real phone**, new check **26** in [real-phone-tests.md](real-phone-tests.md) (and check 12 rewritten): PCAPdroid (no root) capturing the app's uid only, starting from a fresh install: open every screen **before** any download and confirm zero connections; then 10 minutes of camera coaching + 5 food photos + browsing every screen, then a deliberate pack download. Pass: **zero** connections before the first Download tap; afterwards **zero** connections except to the allow-listed hosts during the download; nothing to `play.googleapis.com` / `firebaselogging*.googleapis.com`; `adb logcat -s TransportRuntime Uploader` shows "Unknown backend … deleting event batch" or nothing; `adb logcat` shows **no repeating MediaPipe upload exceptions**; **10-minute battery use is within 2% of release-6** on the same phone and the same coaching routine (blocked uploads may retry). Note the PCAPdroid export in the test log.
- Release checklist: MediaPipe ToS says the SDK sends metrics; blocking follows the maintainer's own "block the host" suggestion (issue 6291). **Default: keep blocking** (owner can change: build MediaPipe from source, modular.md §2.3).

### Downloader (`PackDownloader` + `PackWorker`)
As modular.md §3, with these specifics:
- Manifest: `https://github.com/rollychop/kinetry/releases/download/data-current/manifest.json` plus `manifest.json.sig` (verified, §8.3). The jsDelivr fallback (`https://cdn.jsdelivr.net/gh/rollychop/kinetry@data-vN-cdn/…`) is used only if the mirror is turned on (default off; owner can change). Last resort: the manifest bundled in `feature/diet/src/main/assets/diet/manifest-bundled.json` (+ `.sig`), copied from `data-current` when the app is built (CI step "Bundle data manifest").
- **No network before the first Download tap.** Until a pack has been downloaded once (`installed.json` exists), the app uses only the bundled manifest: sizes and the data card come from it, and the first request is the tapped download itself (the manifest is fetched in the same worker, just before the pack). After that, the manifest is fetched when the Food tab opens (≤ once per 24 h) or on **Check for updates**. No periodic work. `NoNetworkBeforeTapTest` (Robolectric, MockWebServer with a request counter and the allow-list pointed at it) opens Food, setup, search, Body and Settings → Diet with no pack and asserts zero requests.
- Downloads start only from a tap that shows the size. `CoroutineWorker`, unique work `diet-pack-<id>`, `KEEP`; constraints `UNMETERED` when Wi-Fi only (default) else `CONNECTED`, `setRequiresStorageNotLow(true)`; **Use mobile data this time** enqueues that one request with `CONNECTED` without changing the setting; exponential backoff; no foreground service.
- `noBackupFilesDir/diet/tmp/<file>.part`; `Range` resume (206 append, 200 restart); always restart from the `github.com` URL (signed redirects expire); reject bytes > manifest size or Content-Length mismatch; hard cap 64 MB/file; `StatFs` ≥ 2 × (size + unpacked); SHA-256 of the compressed file, gunzip, SHA-256 of the unpacked file; `quick_check` and identity-hash check (§6.2); atomic rename to `packs/<id>-v<ver>.<ext>`; delete the old file after reopen. Multi-part files (model) are joined then checked against the joined hash.
- **Installed-pack state lives on disk, next to the files:** `noBackupFilesDir/diet/packs/installed.json` (`[{id, version, file, size, unpackedSha256, roomIdentityHash}]`), written atomically (temp file + rename) after each swap. At start an entry counts only if its file exists with the recorded size; otherwise it is dropped and the data card shows again. On a restored or transferred phone `no_backup/` is empty, so the app correctly shows no packs (`PackStateRestoreTest`).
- Progress in the data card and in Settings → Downloads (percentage, Cancel). Failure copy: "Download paused. It will continue when you're on Wi-Fi." (no error red).
- **Fail closed on host changes:** if GitHub moves its release-asset redirect host off the allow-list, downloads fail with the paused copy until an app update adds the host. The jsDelivr mirror (off by default) is the only fallback; the bundled manifest keeps sizes and copy working meanwhile.

---

## 8. Data pipeline (CI)

### 8.1 Workflow `.github/workflows/food-data.yml`
Triggers: `workflow_dispatch` (input `publish: true|false`, `cdn_mirror: false` by default), schedule monthly (`0 3 1 * *`), push to `main` on `tools/diet/**`, `data/diet/**`; pull requests run steps 1–5 without publishing. `permissions: contents: write`. Runs on `ubuntu-latest`, Python 3.11, pip install pinned with hashes from `tools/diet/requirements.txt` (only `openpyxl` (MIT) for CoFID's XLSX; everything else stdlib: `sqlite3`, `tomllib`, `gzip`, `hashlib`, `json`, `csv`). Signing uses the runner's `openssl` (§8.3), no extra package.

Steps:
1. **Fetch** sources listed in `tools/diet/sources.lock.json` (URL, expected SHA-256, licence, version): USDA FDC Foundation, SR Legacy, FNDDS JSON zips + USDA retention factors (CC0); CoFID XLSX (OGL v3); the current `vision-v<M>` model parts (URL + SHA-256 pinned, §9.2); OFF JSONL export (ODbL; verified against OFF's published `gz-sha256sum`, not pinned, version = export date). A changed upstream file fails the run until the lock is updated in a PR (deterministic builds).
2. **Normalise** (`tools/diet/build_packs.py`) to the §6.2 schema, per 100 g edible portion; nutrient ids: kcal 1008/2047 (else Atwater), protein 1003, carbs 1005, fat 1004, fibre 1079, sugars 2000, sodium 1093. Selection lists `data/diet/select/usda.txt` and `cofid.txt` keep the base pack small (≤ 4,000 foods: raw Indian staples, common foods, CoFID's South Asian dishes as cross-checks and entries); `display_names.toml`, `popularity.toml`, `names_hi.toml` and `HindiFold` applied (§6.2). CNF is not used in v1.
3. **Indian dishes** (`tools/diet/recipes.py`; the recipe files are milestone C1's content): `data/diet/recipes/*.toml` (our own recipes: ingredient → raw grams from USDA/CoFID ids, cooking method, cooked yield, added oil grams, servings, Hindi name, aliases, diet tag, food group, variability → `kcalLow/High`). Sum ingredients, apply USDA retention factors and yield, compute per 100 g + per serving. Start with the 150 dishes of food-data.md §4 (D1 ships ≥ 20 seed dishes; C1 brings ≥ 100 before D2 is released; the rest by D4). Names: `data/diet/names_hi.toml`, aliases `data/diet/aliases.toml` (Wikidata CC0 labels as a seed, reviewed by us).
4. **Checks** (`tools/diet/tests/`, run with `python3 -I -m unittest`): Atwater 4P + 4C + 9F within ±20% of kcal; kcal ≤ 900/100 g; non-negative; every dish within ±25% of its CoFID or FNDDS equivalent where one exists (report, fail above ±40%); required Indian dishes present; Hindi name present for all `kin:` foods **and every curated staple**; food count ≤ 4,000; `nameHiFold` = `HindiFold(nameHi)` against the shared vectors; FTS rows = food rows; determinism (two builds → same content hash). OFF filter: energy + protein + carbs + fat per 100 g present, Atwater ±20%, valid GTIN check digit, India (`countries_tags` contains `en:india`).
5. **Build** SQLite via the Room schema JSON (`feature/diet/schemas/…FoodPackDatabase/<v>.json`, `…BarcodePackDatabase/<v>.json`), write `room_master_table` + `user_version`, `VACUUM`, gzip `-9 -n` (no timestamps). One file per supported schema version: the latest exported version and the one before it, so the previous app release still finds a pack it can open (§8.3). Also writes the small test fixture `feature/diet/src/test/resources/diet/fixture-base.db` (committed, ≈ 50 KB; CI checks it matches).
6. **Package**: `food-base-v<N>-s<schema>.db.gz` + `ATTRIBUTION.txt`; `food-barcode-in-v<N>-s<schema>.db.gz` + `LICENSE-ODbL.txt` + `BUILD.md` (how to recreate it: points to `tools/diet/` in this public repo, which satisfies ODbL §4.6); `food-vision-index-v<N>.bin` (the dish-text matrix, the non-food block and the ids for the current model, §9.2). The model itself stays in its `vision-v<M>` release and is referenced, not copied. `manifest.json` (format in §8.3):
```json
{ "schema": 2, "dataVersion": 3, "compat": 1, "builtAt": "2027-01-01T03:12:00Z", "kid": "diet-2026-12",
  "packs": [
    { "id": "food-base", "version": 3, "roomSchemaVersion": 1, "roomIdentityHash": "5f1c…",
      "file": "food-base-v3-s1.db.gz", "size": 6100000,
      "sha256": "…", "unpackedSize": 14200000, "unpackedSha256": "…",
      "licence": "CC0 + OGL-UK-3.0 (see ATTRIBUTION.txt)",
      "urls": ["https://github.com/rollychop/kinetry/releases/download/data-v3/food-base-v3-s1.db.gz"] },
    { "id": "food-barcode-in", "version": 3, "roomSchemaVersion": 1, "roomIdentityHash": "a90e…",
      "file": "food-barcode-in-v3-s1.db.gz", "licence": "ODbL-1.0", "…": "…" },
    { "id": "food-vision-model", "version": 1, "modelVersion": 1,
      "parts": [ {"url": "https://github.com/rollychop/kinetry/releases/download/vision-v1/food-vision-v1.bin.part1", "size": 19000000, "sha256": "…"},
                 {"url": "https://github.com/rollychop/kinetry/releases/download/vision-v1/food-vision-v1.bin.part2", "size": 4300000, "sha256": "…"} ],
      "sha256": "…(joined)", "size": 23300000, "licence": "MIT (TinyCLIP; trained on LAION-400M)", "eval": null },
    { "id": "food-vision-index", "version": 3, "modelVersion": 1, "file": "food-vision-index-v3.bin",
      "size": 600000, "sha256": "…", "urls": ["…/data-v3/food-vision-index-v3.bin"] } ] }
```
   `food-vision-v<M>.bin` holds only the model: `KTVM` magic, format version, model version, TFLite length, TFLite bytes. `food-vision-index-v<N>.bin`: `KTVI` magic, format version, the model version it belongs to, D, N, the float16 `[N × D]` dish matrix, the non-food block, and the ids JSON, each with its length. Adding a dish publishes a new index (≈ 0.15–1.5 MB) and never re-downloads the 23 MB model; the app uses an index only with the model version it names.
7. **Publish** (when `publish` and something changed): `N` = previous `data-current` dataVersion + 1, only if any pack's content hash changed. `gh release create data-v<N> <files> --prerelease --latest=false --title "Food data v<N>" --notes-file notes.md` (notes: sources, versions, licences, sizes). Sign the manifest (§8.3), then replace the `data-current` release's assets with `gh release upload data-current manifest.json manifest.json.sig --clobber`. **`data-current` is created once**, by hand in D1, with `gh release create data-current --prerelease --latest=false --title "Food data (current manifest)"`. Data and vision releases are never marked latest, so app `release-N` stays "latest", and they don't match the `debug-*` names. `debug-build.yml` and `release-build.yml` get the comment "never delete `data-*` or `vision-*` releases" next to their release clean-up steps, and their clean-up filters match only `debug-*` / `release-*`.
8. **jsDelivr mirror** (off by default; owner can change; when `cdn_mirror`; gated): create an orphan commit holding only `manifest.json` and the **food packs** (not the model), tag `data-v<N>-cdn`, push the tag. Gate: every file ≤ 19 MB and the tree ≤ 45 MB (jsDelivr: 20 MB/file, 50 MB/package), else skip the mirror and omit jsDelivr URLs from the manifest. Trade-off for the owner: each mirrored version adds its pack sizes (≈ 10 MB) to the public repo's history; **default off** until he says yes. Turning it on also adds `cdn.jsdelivr.net` to the NSC and `allowed-hosts.txt` and the jsDelivr URLs to the manifest. The model is GitHub-only.

### 8.2 Licences per pack (in `ATTRIBUTION.txt` and the Licences screen)
- "Includes data from USDA FoodData Central (public domain, CC0). U.S. Department of Agriculture, Agricultural Research Service. FoodData Central, 2026."
- "Contains public sector information licensed under the Open Government Licence v3.0 (UK CoFID, Public Health England 2021)."
- "Indian dish values are Kinetry estimates computed from the sources above with our own recipes."
- Barcode pack: "Barcode data from Open Food Facts, available under the Open Database License (ODbL 1.0); individual contents under the Database Contents License (DbCL 1.0)."
- Open item for the owner (§12 item 5): a licence for our own recipe files and computed values (suggest CC BY 4.0); until chosen, they are "© Kitewise, published for use in Kinetry".

### 8.3 Manifest signing and version scheme (D1)

**v1 trust model, as built in D1 (lead decision; owner can change).** No Actions secret and no signing key. The pipeline (`.github/workflows/diet-data.yml`, `tools/diet-data/pipeline/`) publishes `data-vN` and then commits two files into the app on the branch it ran on: `feature/diet/src/main/assets/diet/manifest.json` (the published manifest, byte for byte) and the generated `feature/diet/src/main/kotlin/app/klabs/kinetry/diet/data/pack/DataPins.kt` (SHA-256 of that manifest and of every pack file). The app reads only the bundled manifest, checks it against `DataPins`, and checks every download against the pinned hash before it unpacks it, so it can install only packs this build was made with. Consequences: **data updates ship with app updates in v1**; there is no runtime manifest fetch, no `data-current` release and no rollback window to defend; "Check for updates" (D2) has nothing to fetch until signing is added. The owner can add signing later as described below (then the app also accepts a newer signed manifest from `data-current`). The rest of this section describes that later design and stays the plan for it; `compat`, `roomIdentityHash` and the two-schema rule apply already.

Other D1 differences from the text below: the pipeline lives in `tools/diet-data/` (not `tools/diet/` and `data/diet/`), the workflow is `diet-data.yml`, CoFID's XLSX is read with the standard library (no `openpyxl`), and the matched ingredient ids are written to `tools/diet-data/matches.toml` for review. USDA retention factors are not applied: they cover vitamins and minerals, not the energy and macronutrients the app shows.
HTTPS and the per-file SHA-256 only prove the files came from GitHub. A signed manifest also proves they came from our pipeline, which matters because pack data bypasses Play review and crafted FTS3/4 databases have a memory-corruption history (Magellan, 2018).

**Signing**
- Algorithm: ECDSA P-256, `SHA256withECDSA`, DER signature in `manifest.json.sig`. Verified with `java.security.Signature` (API 28 has it; no library).
- Key made once with `tools/diet/make_signing_key.sh` (`openssl ecparam -name prime256v1 -genkey -noout`, then the public key exported as SPKI PEM). **The private key goes only into the Actions secret `DIET_MANIFEST_SIGNING_KEY`** (`gh secret set … < key.pem`, then the local file is shredded); it is never committed, printed or uploaded as an artifact. The public key is committed as `tools/diet/manifest-pub-<kid>.pem` and compiled into `:core:net` (`ManifestKeys.kt`, base64 SPKI keyed by `kid`). A unit test checks the two copies are equal.
- CI signs with `openssl dgst -sha256 -sign "$KEY_FILE" -out manifest.json.sig manifest.json`, where `$KEY_FILE` is a `mktemp` file written from the secret and deleted in an `always()` step. Pull-request runs have no secret and never sign or publish.
- Key rotation: the app accepts any `kid` in `ManifestKeys`; a new key ships in an app update before CI switches to it.
- The bundled manifest is signed too and verified like a downloaded one (`ManifestVerifierTest`: good signature passes; one changed byte, a wrong `kid`, a missing `.sig` and an unsigned manifest all fail; a failure keeps the last good manifest and shows the paused copy).

**Version scheme**
- `schema`: manifest format version. The app reads formats up to its own `MANIFEST_SCHEMA_MAX` and ignores a newer manifest (keeps its last good one).
- `dataVersion`: increases by 1 on every publish. The app rejects a signed manifest whose `dataVersion` is lower than the highest it has accepted (rollback protection; the highest is kept in `no_backup/diet/packs/installed.json`).
- `compat`: an integer compared with `BuildConfig.DIET_DATA_COMPAT` (set in `feature/diet/build.gradle.kts`). It is raised only when the meaning of pack data changes without a Room schema change (units, a column's meaning). The app ignores a manifest whose `compat` differs from its own.
- Per pack: `roomSchemaVersion` and `roomIdentityHash`. The app installs only an entry whose identity hash equals the hash compiled into its own Room `@Database` (Room's generated `…_Impl` exposes it; a test reads it). Otherwise Room's open-time check would throw on an older app. CI publishes a file for the latest two schema versions (§8.1 step 5), and the app picks the entry that matches.
- **`versionCode` is never used** for data compatibility: every build has `versionCode = 1` and CI doesn't change it.
- `PackCompatTest`: a manifest with a mismatched hash, a different `compat` or a lower `dataVersion` installs nothing; a manifest with two schema entries installs the matching one.

---

## 9. Vision (D4)

### 9.1 Model and runtime
TinyCLIP ResNet-19M/Text-19M (LAION-400M), MIT (food-vision.md §1.4). Only the image tower ships, int8 and float16 weights (the 12 most sensitive conv/FC layers in float16: plain int8 failed parity), run by MediaPipe `ImageEmbedder` (IMAGE mode, CPU/XNNPACK, `l2Normalize = true`, `quantize = false`) from `tasks-vision` already in the app: no new native code. Loaded on the photo screen, closed when it leaves (like the pose model; `FoodEmbedder` is a `Closeable` owned by the screen's ViewModel).

### 9.2 Conversion pipeline (`.github/workflows/food-vision.yml`, manual only)
Python 3.11, pinned with hashes (`tools/diet/vision/requirements.txt`):
- `torch` + `torchvision` (BSD-3), `open_clip_torch` (MIT) to load the TinyCLIP checkpoint (pinned URL + SHA-256 from `wkcn/TinyCLIP-model-zoo` releases; the OpenCLIP model name for TinyCLIP to be verified in the first run, else TinyCLIP's own code from microsoft/Cream, MIT).
- `torch` and `torchvision` are installed from the **CPU wheel index** (`--index-url https://download.pytorch.org/whl/cpu`, hashes taken from that index). Otherwise PyPI pulls about 2.5 GB of CUDA wheels onto a 14 GB runner.
- **`ai-edge-torch`** (Apache-2.0) to convert the image tower. Its package may now be published as **`litert-torch`**: the implementer checks the current name on PyPI and pins whichever is current, with hashes. A wrapper module bakes in CLIP mean/std normalisation and NHWC input (`[1,224,224,3]` float 0–1), so the model is right even if metadata is ignored. **Fallback converter: `onnx2tf` (MIT)** via `torch.onnx.export`.
- **`ai-edge-quantizer`** (Apache-2.0), recipe dynamic int8 weights / float activations.
- MediaPipe metadata writer (`mediapipe` pip, Apache-2.0, `metadata_writers`) for image input + embedding output metadata. **The metadata normalisation must match the wrapper:** input is 0–1 and the wrapper already applies the CLIP mean/std, so the metadata says mean `[0,0,0]`, std `[255,255,255]` (MediaPipe maps 0–255 pixels to 0–1).
- Text embeddings: the text tower embeds every dish in `data/diet/vision/dishes.toml` (food id → 3–5 English prompts with romanised names, e.g. "a photo of rajma chawal, kidney bean curry with rice, Indian food"), prompts averaged, L2-normalised, float16 `[N × D]` (D read from the model). Plus 20 non-food prompts ("a photo of a person", "a page of text", "an empty plate"…) stored as a separate block.
- Gates (fail the run): the converted file is loaded with **`mediapipe.tasks.python.vision.ImageEmbedder`** (the same C++ graph as on Android, not the plain TFLite interpreter) and must reach cosine ≥ 0.99 (float) and ≥ 0.98 (int8) against PyTorch on 32 synthetic images **and on 32 held-out synthetic images from another seed that the per-layer search never sees** + any eval photos; model ≤ 25 MB; every dish in `dishes.toml` exists in the base pack. **If `ImageEmbedder` refuses the model, the run stops and reports**; adding the LiteRT runtime instead (+1–3 MB per ABI) needs its own size review and the owner's yes.
- Output: the model `food-vision-v<M>.bin`, split into ≤ 19 MB parts, published as **its own release `vision-v<M>`** (`gh release create vision-v<M> … --prerelease --latest=false`), because workflow artifacts expire after at most 90 days. The run writes the parts' URLs and SHA-256 into `tools/diet/sources.lock.json` in a PR. The dish-text matrix is built into `food-vision-index-v<N>.bin` by a separate `vision-index` job in `food-data.yml`, which installs `tools/diet/vision/requirements.txt` (CPU wheels) and loads the TinyCLIP text tower of the pinned model version. It runs only when `dishes.toml` or the model version changed; otherwise the previous index file is reused unchanged. The base-pack job keeps its single `openpyxl` dependency.
- **As built (D4b, fix round 1):** the model and its index ship together in `vision-v<M>` (single `.gz` files; the index is not in the food-data release). A new dish index without a new model: set `"reuseModel": true` in `tools/diet-data/vision/model.lock.json` and bump `visionVersion`; the run skips the int8 search, measures the pinned model on both image sets, builds the index for it and publishes `vision-v<M+1>` with only the index, its manifest copying the model's entry unchanged (same file, URL, hashes). The app decides "installed" by unpacked SHA-256, not version, so phones download only the index (acceptance 2). Every run also records the pinned model's held-out parity. Pins: the check and meta virtualenvs install hash-locked files (`requirements-*.lock`, made by `lock_hashes.py`); convert pins every package by version (`constraints-convert.txt`), not by hash, because the +cpu torch wheels come from PyTorch's own index.

### 9.3 Scoring (`core/diet/VisionScoring.kt`)
`s_i = cos(img, text_i)`; zero-shot probabilities `softmax(s / T)` with T = 0.02 = 1 / TinyCLIP's logit scale of 50 (CLIP's is 100; `check.py` fails a model run whose scale doesn't match the app's T); personal kNN over `photo_memory` (k = 5, same model version): per food, max cosine; when the user has ≥ 3 memories, `score = 0.6 × zeroShot + 0.4 × personal`; top-3 by score (`VisionScoring.TOP = 3`); Close match only above 0.5 (so never two); an empty, NaN or infinite embedding suggests nothing; if the best non-food prompt beats the best dish by > 0.02 cosine, show the non-food line and cap every row at Unlikely. The non-food prompts are single prompts while dishes average up to 9; the margin is to be tuned on the eval set (§9.4) before the Beta label goes. Pure functions, unit-tested with synthetic vectors.

### 9.4 Release gate (honest about accuracy)
- Eval set manifest `tools/diet/vision/eval/manifest.csv`: `url, licence (CC0|CC-BY|CC-BY-SA|own), author, sha256, foodId, verifiedBy`. Only Wikimedia Commons CC0/CC-BY/CC-BY-SA photos, or photos the owner took himself. Downloaded in CI for scoring, never committed or shipped.
- If the set has ≥ 30 dishes × 10 verified photos: compute top-1/top-5, write `eval: {n, top1, top5, date}` into the model's manifest entry, show it in Settings ("Tested on 300 photos: the right dish was in the top 5 for 74%"). **Gate to drop "Beta": top-5 ≥ 70%.** Below it: try TinyCLIP ViT-22M/32, or AIY `food_V1` as a second signal (only after its licence is confirmed from the TFLite metadata).
- If CI can't gather such a set (labels need a human check, so v1 likely can't): the feature ships **Beta, off by default, "Accuracy not yet measured"**. This is the expected v1 state.

### 9.5 Barcode
`BarcodeAnalyzer`: CameraX `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`, YUV_420_888, 1280×720 target, a background-priority thread). Only the guide box's band is copied out of the Y plane, read row by row from the camera buffer with its row stride; the band is the on-screen guide box mapped through the PreviewView's FILL_CENTER transform and the frame's rotation (a centred 0.9 × 0.6 band until the screen reports the box), so the frame is never turned or copied whole. `MultiFormatUPCEANReader` (EAN_13, EAN_8, UPC_A, UPC_E; no `TRY_HARDER`) reads 80 lines across the band from the middle out, forwards and backwards, through one `GlobalHistogramBinarizer`; each frame's lines sit a third of a step on from the last. Along the box (bars upright) and across it (the pack turned 90°): the way that last read a code is tried every frame, the other every other frame. **Double read:** a code is accepted once it was read twice within 1.5 s; frames with no read and misreads of other numbers in between don't reset it (A, –, A and A, B, A both count; two different misreads never do). After a result (Add or Dismiss) reading resumes, but the code just handled is ignored until it has been out of view for 1 s, so the pack still in front of the camera doesn't reopen. Reading pauses while the Type the number sheet is open. **Lookup order (changed in D4a; owner to confirm, docs/TODO.md):** the user's own custom food saved with that number first (a correction wins), then the India barcode pack. Every spelling is tried (8/12/13/14 digits, and a UPC-E as printed ↔ its UPC-A, `core/diet/Gtin.kt`); an 8-digit number that is a valid GTIN-8 is taken as GTIN-8. ZXing's QR/2D classes are stripped by R8 (we reference only the 1D readers).

---

## 10. Licences, privacy and Play forms

- **Licences screen** (`ui/Licences.kt`, new `Kind.MIT`, `Kind.ODBL`, `Kind.OGL_UK_3`, `Kind.CC0`): OkHttp, Okio, WorkManager, ZXing core (Apache-2.0); TinyCLIP weights (MIT, Microsoft) with the training-data note: "The photo model's weights were trained by Microsoft on LAION-400M, a research dataset of web images. Kinetry uses only the published weights." (shown from D4, when the model can be downloaded); new section **Data sources** with the statements of §8.2; licence texts bundled in `assets/licenses/` (MIT, ODbL summary + link text, OGL v3). URLs stay plain text (the browser opens them by intent only if tapped).
- **THIRD_PARTY_LICENSES.md**: the same additions.
- **privacy-policy.md**: new sections "Food and body data" (on the phone; **not** in Google cloud backup; Android's phone-to-phone transfer can copy it; §6.4), "Downloads" (modular.md §2.3 wording: food data and the photo model come from GitHub, and jsDelivr if mirrored; requests carry only the file name and normal web details such as IP address, which Kinetry doesn't use or store; nothing is uploaded), "Food photos" (processed on the phone, never stored; only an embedding of photos you confirm, if Remember my dishes is on; Forget deletes it), "Barcodes" (looked up in offline data only), "MediaPipe statistics" (the library tries to send usage statistics). **The sentence "Kinetry blocks these connections" is added only after real-phone check 26 has passed and is logged**; until then the draft carries the Diagnostics (MediaPipe) disclosure. Permissions: INTERNET (downloads only), ACCESS_NETWORK_STATE (wait for Wi-Fi). Children: numbers are for adults; under-18s get a diary without numbers.
- In-app strings to change (English and Hindi): `privacy_line`, `camera_setup_privacy` ("Kinetry has no internet permission" → "Kinetry only downloads data; it never uploads anything."), store listing "Private by design", README.
- **data-safety.md**: the answer **"No data collected" is written only after real-phone check 26 has passed and is logged**. Until then the draft declares App info and performance → Diagnostics (MediaPipe, Google) with the consent notice. Update "Security practices": data in transit = downloads only over HTTPS. Health apps declaration: add nutrition and weight tracking features (to confirm in Play Console). Health Connect writing nutrition/weight: not in v1.

---

## 11. Milestones

Each milestone passes the code reviewer, the UI/UX critic (screens light, dark, 1.6× text; design.md B10 + §4 here) and the tester; CI green; debug prerelease; README screenshots for new screens. English + Hindi strings in every milestone that adds strings (the owner's Hindi read-through is listed, not blocking). Order: **D0 → D1 → D2 → D3 → D4**, with **C1** running in parallel from D1's first commit and required before D2 is released. Each milestone merges to `main` only after its review loop passes.

### D0: Refactor only (no feature, no new permission, no network)
Build:
- Create `:core:designsystem` and move `ui/theme/*`, `ui/kit/*` and **`ui/glyph/*`** (`PoseGlyph`, `GlyphMotion`) with package names unchanged; fonts and `KtIcons` move too. The module depends on `:core`.
- Move **every string the moved files use**, in `values/` and `values-hi/`, to `core/designsystem/src/main/res` under the same names; delete them from `:app`; add `import app.klabs.kinetry.designsystem.R` (aliased where needed) to each `:app` file that uses one.
- `KinetryApplication` (new, registered in the manifest) with an empty `attachBaseContext`/`onCreate` hook point, so D1 only adds the guard. It does nothing that Robolectric can't run.
- ABI splits (§1) and the README "Which APK?" line; release and debug workflows upload the per-ABI APKs.
- `tools/size/baseline-arm64.txt` (bundletool `get-size total` of the release-6 AAB, arm64) and `tools/size/bundletool.sha256`; the size gate step in CI (warn-only in D0, enforced from D1).
- `tools/screens/compare.py`: diffs every PNG on `ci-screens-main` against the same name on the branch's screens branch and fails on any differing pixel or missing file (Python stdlib + `zlib` PNG decode; no Pillow).

Acceptance:
1. `compare.py` reports **0 differing pixels** across all existing screenshots (run once by hand as the gate; output pasted into the review).
2. All existing tests pass unchanged (counts equal to `main`), Robolectric screenshot tests included, with `KinetryApplication` in place.
3. Merged manifest permissions are identical to `main` (still no INTERNET).
4. arm64-v8a release APK ≤ 35 MB; AAB `get-size total` within 0.1 MB of the baseline.
5. `:feature:diet` does not exist yet; no diet code in the diff.

Tests: existing suite; new `DesignSystemStringsTest` (every `R.string` referenced under `core/designsystem` exists in that module's `values/` and `values-hi/`); `compare.py` self-test with two tiny PNGs (equal, one pixel off, missing file).

### D1: Network guard, downloader, signed data pipeline
Build:
- `:core:net`: `AllowedHosts` (+ `allowed-hosts.txt`), `SafeHttp`, `NetGuard` (**skipped under Robolectric**, §7d), `ManifestVerifier` + `ManifestKeys`, `PackDownloader`, `PackWorker` (in `:feature:diet`), `installed.json` state (§7).
- `KinetryApplication.attachBaseContext` installs the guard; NSC + dead CA; manifest changes (§7a–b); `check_merged_manifest.py`, `check_net_usage.py`.
- Signing key made (§8.3; secret set by the implementer if the token can set Actions secrets, else an owner action), public key committed.
- `:feature:diet` skeleton: `FoodPackDatabase`, `BarcodePackDatabase` schema (suspend-only DAOs), `PackManager`, food search repository with `HindiFold`; no screens yet.
- First commit: `tools/diet/recipe_format.md` + `tools/diet/validate_recipes.py`, which unblocks C1.
- `food-data.yml` + `build_packs.py` + `recipes.py`; base pack from USDA/CoFID (≤ 4,000 foods, popularity, display names, curated Hindi names) with **≥ 20 seed dishes**; `data-current` created once; `data-v1` published and signed; bundled manifest + signature; the "never delete `data-*` or `vision-*` releases" comments and clean-up filters.

Acceptance:
1. Merged-manifest and net-usage checks pass on debug and release.
2. `NetGuardOkHttpTest` passes in its forked task; the rest of the Robolectric suite runs with the guard skipped and passes.
3. `PackDownloaderTest`: 206 resume, 200 restart, oversize abort, bad hash, failed `quick_check`, wrong identity hash, atomic swap, `installed.json` written; guard `FAILED` → downloader refuses.
4. `ManifestVerifierTest` and `PackCompatTest` pass (§8.3); CI step `verify_published.py` downloads the published `manifest.json` + `.sig` from `data-current` and verifies them with the committed public key.
5. `FoodSearchHindiTest` passes on the fixture, including both तड़का encodings, मूंग/मूँग, and "चावल"/"rice" → cooked rice in the top 3.
6. Base download growth ≤ 1.5 MB over the baseline (enforced); base pack ≤ 8 MB.
7. With no diet UI yet, a fresh install still makes no network request (check 26's first half can be run already).

Tests: `SafeHttpTest`, `NetGuardOkHttpTest`, `NetGuardRobolectricSkipTest`, `AllowedHostsMatchNscTest`, `ManifestVerifierTest`, `ManifestKeysMatchPemTest`, `PackCompatTest`, `PackDownloaderTest` (WorkManager `TestDriver`, MockWebServer with `okhttp-tls`), `PackStateRestoreTest`, `PackDaoSuspendOnlyTest`, `FoodPackOpenTest`, `FoodSearchHindiTest`, `HindiFoldTest` (shared vectors), Python pipeline tests (`python3 -I -m unittest`: Atwater, caps, Hindi names, fold parity, determinism, manifest format, signing round trip with a throwaway key generated in the test).

### C1: Indian dish content (parallel to D1, its own reviewer)
Build (data only, TOML, no Kotlin): `data/diet/recipes/*.toml` for **≥ 100 Indian dishes** from food-data.md §4 (ingredient ids only from USDA/CoFID; household-measure servings from `portions.toml`); `names_hi.toml` (Devanagari + romanised), `aliases.toml`, `popularity.toml` (~300 curated staples + every dish), `display_names.toml`, `select/usda.txt` and `select/cofid.txt`, `portions.toml`.

Reviewer: a content reviewer (nutrition critic role), separate from the code reviewer. Checks recipe realism, oil grams, yields, diet tags and Hindi names; confirms no IFCT/INDB numbers were copied.

Acceptance:
1. `validate_recipes.py` and the pipeline checks pass (Atwater, ≤ 900 kcal/100 g, Hindi names, diet tags, food groups, aliases).
2. `tools/diet/crosscheck.py` writes `docs/reviews/c1-crosscheck.md`: each dish's kcal per 100 g against its CoFID or FNDDS equivalent where one exists, with the deviation; none above ±40%, and each above ±25% has a one-line reason.
3. Every dish has a default portion and `kcalLow`/`kcalHigh` from its variability.
4. Published in the next data release before D2 is released.

Tests: Python recipe tests (format, sums, retention/yield maths on two hand-worked dishes, determinism), cross-check report generation.

### D2: Food log UI, targets and safety
Build: `DietDatabase` v1 (§6.1, plates included); `safety.json`; backup rules (§6.4); kit pieces `EnergyArc`, `NutrientBar`, `GlassRow`, `UnitGlyphs`; **5-tab bottom bar with measured label fitting (§4.3)**; Food tab (Log) with setup (§2.1, Not for me, diet preference, BMI cut-offs by region, Just track when weight skipped, download offer), daily summary (§2.2: "≈1,450 OF ≈2,100 KCAL", protein/fibre bars, carbs/fat text rows, two-row glasses), meal slots, search (§2.3: 72dp rows, quick **+**, stay-open after Add), serving sheet (§2.4: count chips, recompute from per-100 g), quick add, custom foods (per 100 g or per serving), saved plates, repeat from yesterday, day status and occasion day, empty states (§2.11), Food today card (after setup only), Settings → Diet (display, meals, units, estimates, downloads, support, delete), Profile, Targets card and targets screen (prior only), all safety rules of §3 (flags come in D3), Support screen, licences/privacy/data-safety drafts (with the Diagnostics disclosure until check 26).

Acceptance:
1. Fresh install → Food → setup in ≤ 3 steps; under-18 birth year → diary without numbers, no kcal anywhere (screenshot test); **Not for me** hides the tab and shows the snackbar.
2. **No network request** before the first Download tap, across every diet screen (`NoNetworkBeforeTapTest`); the setup offer and data card show the bundled size; Use mobile data this time works on a metered connection.
3. Offline after download: "dal" and "दाल" both find दाल तड़का; "2 roti + 1 katori dal to Lunch" in ≤ 5 taps from Recent and ≤ 7 with typing (UI test); arc, bars and Today card update.
4. Hide calories: no diet screenshot's text contains "kcal" or "किलो कैलोरी"; plate balance shows instead.
5. Removing the pack leaves history unchanged; changing oil level on an old entry after removal recomputes correctly (`FoodLogCopyTest`).
6. BN §6 vectors pass; floor rounds up; no Lose at BMI 18.4; custom target clamped.
7. `BottomBarLabelTest` passes (360dp and 411dp, English and Hindi, 1.0/1.3/1.6×).
8. `BackupRulesTest` and `SafetyRestoreTest` pass.
9. `DietCopyTest` passes; critic finds no B10 fail; no discipline colour in any diet screen.

Tests: `EnergyTest`, `TargetsTest`, `SafetyGateTest`, `SafetyRestoreTest`, `PortionsTest` (recompute, oil on the per-100 g basis, count units), `DietDbMigrationTest` (v1 baseline), `FoodLogCopyTest`, `RecentQueryTest` (quick adds excluded), `PlateTest`, `CustomFoodBasisTest`, `BackupRulesTest`, `NoNetworkBeforeTapTest`, `BottomBarLabelTest`, `GlassRowTest` (tap rules, one semantics node with actions), `HideCaloriesScreenshotTextTest`, `LoggingTapCountTest`, `DietCopyTest`, screenshot tests for every new screen and each empty state.

### D3: Body composition, weigh-ins, gap-aware trend, adaptive TDEE
Build: Body tab (§2.8): composition card (WHtR, BMI with cut-off setting, Navy/RFM/Deurenberg/device with ranges and method sheets, insight with the one-time "often called 'skinny fat'" line, low-BF note at 14% F / 6% M), measurements with the glyph guide, weigh-ins (hidden numeric field under Hide weight), **time-aware EMA trend** chart + table, adaptive TDEE with `target_snapshot` (±150 kcal per recompute, `goalStartedEpochDay`), gentle flags + throttle, BMI < 18.5 auto-switch to Maintain, export/import of diet data, Body empty states.

Acceptance:
1. Insight shows only when the rule holds and never with missing inputs; "skinny fat" appears exactly once in the app's lifetime (test); with Hide body fat the insight keeps only its waist wording.
2. Hide weight: no weight value or BMI number in any screenshot text (Today included); the weigh-in field never shows a previous or saved value.
3. Trend: daily and twice-weekly weigh-ins of the same line agree within 0.2 kg after 6 weeks.
4. Adaptive target stays at the prior with < 14 complete days, ignores the first 7 days after a deficit starts, and moves ≤ 150 kcal per recompute.
5. Flags never use accent or error tokens and show at most once per 14 days.
6. Export → import round trip restores diet data without the safety answer.

Tests: `BodyCompTest` (BN §6 Navy/RFM/Deurenberg vectors, BMI classes both sets, WHtR bands, combine rule, insight truth table incl. Hide body fat, low-BF thresholds), `TrendTest` (time-aware α, gaps), `AdaptiveTdeeTest` (blend, clamps, ±150 per recompute, first-7-days exclusion via `goalStartedEpochDay`, partial days excluded, floors re-applied), `FlagsTest`, `HideWeightScreenshotTextTest`, export round-trip test, screenshot tests.

### D4: Barcode and photo suggestions (beta)
**Status (23 Dec 2026):** split. **D4a barcode** built on `wip/d4` (lookup order changed: the user's own food with that barcode first, then the pack, so a correction wins; typed numbers and every 8/12/13/14-digit spelling via `core/diet/Gtin.kt`; real-phone checks 49–52). **D4b photo suggestions** built on `wip/d4b` (24 Dec): the pipeline's int8 needed a per-layer fp16/int8 mix to reach the ImageEmbedder gate (min cosine 0.9895, 22.6 MB); model and index are single `.gz` files in `vision-v1` (GitHub only, so no parts); the kNN memory (§9.3 personal blend) is not built yet. Details in [TODO.md](TODO.md) under D4.

Build: barcode screen + ZXing analyzer + OFF India pack (ODbL files, attribution on results) + not-found → custom food with barcode; `food-vision.yml` (CPU torch wheels, current `ai-edge-torch`/`litert-torch` name, MediaPipe parity gate, matching metadata) publishing `vision-v1`; `vision-index` job and the index in the next data release; photo screen (Beta, **off by default**, top-5, S/M/L, search fallback, non-food line); `diet_vision.db` memories + Forget; Settings eval line; LAION training-data note on the Licences screen; remaining recipes to 150; real-phone check 26 plus the new D4 checks (numbered from 36; 27–35 are the sound checks).

Acceptance:
1. A printed EAN-13 from the pack is read in ≤ 2 s on the low-end phone; unknown code → custom food → next scan finds it.
2. Photo flow never logs without a tap; with photo beta off no model file is downloaded (test on the WorkManager queue); a new dish index downloads without re-downloading the model.
3. Model loads and closes cleanly (no leak after 10 open/close).
4. The `food-vision.yml` parity gate passes through `ImageEmbedder` (cosine ≥ 0.98 int8).
5. PCAPdroid during photos shows zero connections.

Tests: `BarcodeDecodeTest` (ZXing writers in test scope encode EAN-13/UPC-A, decoded through `BarcodeAnalyzer`'s luminance path, rotated too), `GtinTest`, `BarcodeLookupTest` (fixture barcode pack), `VisionScoringTest` (top-k, temperature, kNN blend, model-version filter, non-food rejection), `PhotoMemoryTest` (cap, forget), `VisionModelFileTest` and `VisionIndexFileTest` (parse, parts join, hash, model-version match), CI parity gate.

### New real-phone checks (D4a barcode took 49–52 in real-phone-tests.md; D4b photo checks take the next free numbers; 27–35 are the sound checks, 36–39 in-app updates and 40–48 the voice and video checks)
26 No traffic but downloads (§7e): zero connections before the first Download tap, then only allow-listed hosts during downloads; no repeating MediaPipe upload exceptions in logcat; 10-minute battery use within 2% of release-6. 36 Pack download on a slow / flaky connection, Wi-Fi only on mobile data (waits; Use mobile data this time works), resume after reboot. 37 Barcode on 10 Indian packs in normal light and dim light. 38 Photo suggestions on 20 home meals: note how often the right dish is in the top 5 (feeds the Beta decision; not a substitute for the CI gate); embedding time on the low-end phone for **int8 and fp16** builds of the model (target < 400 ms; XNNPACK's dynamic-range int8 path varies by TFLite version, so ship whichever is faster at equal parity).

---

## 12. Owner decisions (none block D0 or D1)
Defaults are what the implementers build. Each is marked **owner can change**; a change is a small, listed edit.

| # | Decision | Default built | If the owner changes it |
|---|---|---|---|
| 1 | MediaPipe usage metrics (MediaPipe ToS says the SDK sends them) | **Stay blocked** by §7 layers a, b, d (follows the maintainer's "block the host" suggestion, issue 6291). Owner can change. | Build MediaPipe from source without the logger (modular.md §2.3), a separate project. |
| 2 | jsDelivr mirror for the manifest and food packs | **Off.** No jsDelivr host in the NSC or allow-list. Owner can change. | Run `food-data.yml` with `cdn_mirror: true`; add `cdn.jsdelivr.net` to the NSC and `allowed-hosts.txt`. Costs ≈ 10 MB of repo history per data version; removes the single-host risk of §7. The critic recommends turning it on for the food packs. |
| 3 | Google cloud backup of the food diary, weight and body data | **Excluded**; phone-to-phone transfer only (§6.4). The eating-disorder/pregnancy answer is never backed up or transferred in any case (§3.2). Owner can change. | Remove the four `<exclude>` lines from `<cloud-backup>` and `backup_rules.xml`; update the privacy and Data safety drafts. The safety answer stays out regardless. |
| 4 | TinyCLIP photo suggestions (MIT weights trained on LAION-400M; LAION withdrew the dataset in Dec 2023 after the CSAM-link findings and describes its datasets as for research) | **Ship in D4 as Beta, off by default**, "Accuracy not yet measured", with the training-data note on the Licences screen. Owner can change. | Skip photo suggestions: D4 ships barcode only, and §2.7, §9 and the vision workflow are not built. |
| 5 | Licence for our recipe files and computed values | "© Kitewise, published for use in Kinetry" until chosen (suggest CC BY 4.0). Owner can change. | Add the licence file under `data/diet/` and the line in `ATTRIBUTION.txt`. |
| 6 | First network request | **None until the user taps a Download button**; the download is offered at the end of setup with its size and a Wi-Fi only switch (on), and on the data card. Owner can change. | — |
| 7 | Hide labels on the 5-tab bar at large text | Labels are always shown, fitted by measurement (§4.3). Owner can change. | Merge Library and Plans into one tab to keep 4 tabs (changes screens he likes; not recommended). |

Owner actions (not decisions, nothing blocks D0):
- Set the Actions secret `DIET_MANIFEST_SIGNING_KEY` with `tools/diet/make_signing_key.sh` if the implementer's token can't (D1).
- Real-phone check 26 and the D4 checks (49–52 for the barcode; photo checks later). The privacy policy's "Kinetry blocks these connections" and Data safety's "No data collected" are written only after check 26 passes and is logged.
- Optional: write to ICMR-NIN for permission to use IFCT 2017 (would improve Indian accuracy). Nothing is sent without his yes.
- Optional: photos of his own meals for the vision eval set (he owns those rights).
- Hindi read-through of the diet strings and Hindi food names.

---

## 13. Revision 2: what changed and where
| Item | Where |
|---|---|
| R1 milestones split (D0, D1, C1, D2, D3, D4) | §11 |
| R2 designsystem scope: glyph renderer, kit strings in both locales, R imports, `compare.py` | §1, §11 D0 |
| R3 NetGuard skipped under Robolectric, injected state, forked test | §7d, §1 |
| R4 compat + Room identity hash, no versionCode | §8.1 step 6, §8.3 |
| R5 installed packs from disk (`installed.json`) | §6.1, §7 Downloader |
| R6 diet data out of cloud backup, `safety.json`, open item | §3.2, §6.4, §12 item 3 |
| R7 no network before the first Download tap; data card copy; mobile data once | §2.1, §2.2, §7 |
| R8 `vision-v<M>` releases, pinned in `sources.lock.json`, separate index file | §8.1, §9.2 |
| R9 parity through `ImageEmbedder`, metadata 0/255, CPU torch wheels | §9.2 |
| R10 `HindiFold` + `nameHiFold` + tests | §6.2 |
| R11 suspend-only pack DAOs | §6.2 |
| R12 per-100 g copy, `goalStartedEpochDay`, Recent filter | §6.1 |
| R13 time-aware EMA, ±150 per recompute, vectors | §5 |
| R14 5-tab labels (measured fit, en/hi, 1.0–1.6×) | §4.3 |
| R15 two-row GlassRow, tap rules, one TalkBack node | §2.2, §4.2 |
| R16 Hide weight/calories leaks | §2.8, §2.10 |
| R17 logging speed | §2.3, §2.4 |
| R18 empty states | §2.11 |
| R19 Not for me; quieter Today | §2.1, §2.9 |
| R20 no bar without a target | §2.2, §4.2 |
| R21 LAION open item; privacy/Data safety only after check 26 | §10, §12 |
| R22 `data-current` created once; never-delete comments; fail-closed note | §7, §8.1 step 7 |
| R23 ≤ 4,000 foods, popularity, display names, staple Hindi names, diet tags | §6.2, §8.1 |
| S2 signed manifest, `quick_check`, `trusted_schema` | §6.2, §8.3 |
| S3 nutrient bars in `ink` + patterns | §4.1, §4.2 |
| S4 no countdown framing | §2.2, §4.2 |
| S5 diet preference, BMI cut-offs by region, Just track when weight skipped | §2.1 |
| S6 download offered in setup | §2.1 |
| S7 low-BF note at 14% / 6% | §2.8 |
| S8 72dp rows, source only for non-Kinetry | §2.3 |
| S9 custom foods per serving | §2.5, §6.1 |
| S10 saved plates in D2 | §2.5, §6.1, §11 D2 |
| S11 Hide body fat drops the insight's body-fat clause | §2.8 |
| S12 check 26 additions | §7e, §11 |
| S13 `ai-edge-torch`/`litert-torch` name, int8 vs fp16 | §9.2, §11 (D4 check 51) |
| S14 size baseline + pinned bundletool | §1, §11 D0 |
| S15 CNF dropped | §0, §8 |
| **S1 declined**: nested module paths kept. Gradle supports them, `:core`'s sources are `core/src/**` only, and the required changes (R2, R3) and the owner brief use these names; renaming adds churn without a fix. | §1 |
| **S16 not applied by default**: the mirror stays off because the owner hasn't decided; the critic's recommendation is recorded in §12 item 2. | §12 |
