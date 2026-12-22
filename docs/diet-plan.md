# Kinetry diet and body module: v1 design

Status: design for implementers, 22 Dec 2026. Branch `wip/diet`. Read with [plan.md](plan.md), [design.md](design.md) and the research in [research-diet/](research-diet/): [food-data.md](research-diet/food-data.md), [food-vision.md](research-diet/food-vision.md), [body-nutrition.md](research-diet/body-nutrition.md) (cited as **BN §x**), [modular.md](research-diet/modular.md).

The owner's ask: diet, body type, fat %, "skinny fat", a calorie counter, and photos to add calories. Photos are processed on the phone. Internet is used only to download free, non-rate-limited public data and cache it. Nothing leaves the app. Keep it modular so the Play download stays small.

Fixed limits for this module:
- Estimates only, always labelled. No medical claims. Adults only for numbers.
- Download only. No upload, no account, no API key, no analytics.
- No IFCT 2017 or INDB numbers (NIN copyright; INDB has no licence). They may be read by a human to sanity-check our values, never stored.
- Repo is public: no secrets in it. The test signing key stays a test key.

---

## 0. Key decisions

| # | Decision | Why |
|---|---|---|
| 1 | **Food becomes a 5th bottom-bar tab, second place: Today · Food · Library · Progress · Plans.** Settings → Diet → Show Food tab (on by default) hides it. | Food is logged several times a day, more often than anything but Today. A section inside Today would bury search and the body screens. |
| 2 | The Food tab has two top tabs: **Log** (today's diary) and **Body** (profile, measurements, body composition, weight trend, targets). | Keeps body numbers one tap away from the log without a 6th tab. |
| 3 | Code in a plain library module **`:feature:diet`** inside the base APK. **Data and model download on first use.** No dynamic feature module. | Code is about 1 MB; the 22–35 MB of data and model download anyway (modular.md §1). |
| 4 | New shared modules **`:core:designsystem`** (theme + kit, moved out of `:app`) and **`:core:net`** (the only network code). Diet maths in `:core` (`core/diet/`, pure Kotlin). | `:feature:diet` can't depend on `:app`; the network code must be in one auditable place. |
| 5 | Network: the five layers of modular.md §2.2, exactly. `INTERNET` comes back; `ACCESS_NETWORK_STATE` stays. | MediaPipe has two telemetry paths (datatransport and native Clearcut via `java.net.URL`); each layer covers a gap. |
| 6 | Data is published as GitHub Releases of **this repo** (`rollychop/kinetry`), tags `data-v1`, `data-v2`… plus a rolling `data-current` release that holds only `manifest.json`. jsDelivr mirror for the manifest and food packs only, from an orphan tag, gated in CI on its limits. | No bandwidth limit, no key, fixed URLs. `releases/latest` can't be used: it points at the app's `release-N`. |
| 7 | Food data: one **base pack** (USDA CC0 + CoFID OGL v3 + CNF OGL-Canada + our own computed Indian dishes) and a **separate ODbL barcode pack** (Open Food Facts India). | ODbL share-alike stays inside its own file (food-data.md §1.4). |
| 8 | Photo logging: TinyCLIP ResNet-19M image tower (MIT), int8 TFLite, run by MediaPipe `ImageEmbedder`; text embeddings computed in CI. Top-5 suggestions + search; the user always confirms. **Ships as "Beta", off by default, "accuracy not yet measured"** until a legally usable test set passes the gate (§9.4). | No commercially usable Indian food image dataset exists (food-vision.md §2). |
| 9 | Barcode: **ZXing Java core 3.5.x** (Apache-2.0), EAN/UPC readers only. | Pure Java, no native lib, about 0.2–0.4 MB after R8 vs about 1–1.5 MB per ABI for zxing-cpp. No ML Kit (closed, sends diagnostics). |
| 10 | No body-type (somatotype) classification. "Body type" becomes a **Body composition** card. "Skinny fat" is shown as **"Higher body fat at a typical weight"** (BN §3.4, §3.5). | Somatotype diets have no evidence; the plain label is kinder and accurate. |
| 11 | No photo-based body fat. No progress photos in v1. | BN §2.5. |
| 12 | Separate user database `diet.db` (`DietDatabase`) in `:feature:diet`, not a migration of `KinetryDatabase`. Packs are separate read-only Room DBs. | Diet migrations stay independent; "Delete diet data" is one DAO call; packs are swapped as files. |

---

## 1. Modules and files

```
settings.gradle.kts:  include(":app", ":core", ":core:designsystem", ":core:net", ":feature:diet")
```

| Module | Type | Contents |
|---|---|---|
| `:core` (exists) | Kotlin/JVM | New package `app.klabs.kinetry.core.diet`: `Energy.kt` (BMR, PAL, TDEE), `Targets.kt` (goal, floors, protein, fibre, water, rounding), `BodyComp.kt` (BMI classes, WHtR, Navy, RFM, Deurenberg, combine, insight rule), `Trend.kt` (EMA), `AdaptiveTdee.kt`, `Safety.kt` (age gate, no-targets reasons, gentle flags), `Portions.kt` (unit maths, S/M/L, oil level), `Gtin.kt` (check digit), `VisionScoring.kt` (cosine, top-k, temperature, kNN blend, non-food rejection). All unit-tested on the JVM. |
| `:core:designsystem` (new) | Android library | `ui/theme/*` and `ui/kit/*` moved from `:app` **with package names unchanged** (`app.klabs.kinetry.ui.kit`, `…ui.theme`), fonts from `res/font`, `KtIcons`. Module namespace `app.klabs.kinetry.designsystem` (its own `R`). Pure move; screenshot tests must be pixel-identical before and after. New kit pieces for diet live here: `EnergyArc`, `NutrientBar`, `GlassRow`, `UnitGlyphs` (§4.2). |
| `:core:net` (new) | Android library | `NetGuard.kt` (URL handler factory, layer d), `AllowedHosts.kt`, `SafeHttp.kt` (the one OkHttp client, layer c), `PackDownloader.kt` (Range resume, size cap, SHA-256, gunzip, atomic rename). The **only** module allowed to depend on OkHttp. |
| `:feature:diet` (new) | Android library | `app.klabs.kinetry.diet`: `DietEntry.kt` (nav graph + Today card API for `:app`), `ui/` screens, `data/user/` (`DietDatabase`, entities, DAOs, `DietRepository`), `data/pack/` (`FoodPackDatabase`, `BarcodePackDatabase`, `PackManager`, `PackWorker`), `vision/` (`FoodEmbedder`, `DishIndex`, `PhotoMemory`), `barcode/` (`BarcodeAnalyzer`), `settings/DietSettings.kt` (DataStore keys). Depends on `:core`, `:core:designsystem`, `:core:net`, Room, WorkManager, CameraX, `tasks-vision` (same version as `:app`), ZXing core. Room schema export to `feature/diet/schemas/`. |
| `:app` | Android app | Adds `KinetryApplication` (new; installs `NetGuard` in `attachBaseContext`), the NSC, manifest changes, the Food tab, Today card, Settings → Diet entry, export/delete hooks. |

New dependencies (all Apache-2.0): `com.squareup.okhttp3:okhttp` 4.12.x (+ Okio), `androidx.work:work-runtime-ktx` 2.10.x, `com.google.zxing:core` 3.5.3. Test only: `okhttp3:mockwebserver`, `okhttp3:okhttp-tls`, `androidx.work:work-testing`.

ABI splits for the GitHub APKs (`app/build.gradle.kts`): `splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }`. Release prereleases upload arm64-v8a and armeabi-v7a; debug prereleases add x86_64 for emulators. All splits share one versionCode (only one installs per phone; Play gets the AAB, which ignores `splits`). README gets a "Which APK?" line (most phones: arm64-v8a). Expected release APK about 32 MB instead of 89 MB (modular.md §1.4).

Size budget (gate in CI with `bundletool get-size total` on the AAB, arm64 config): base download grows **≤ 1.5 MB**. Packs: base food ≤ 8 MB compressed, barcode-in ≤ 5 MB, vision ≤ 30 MB.

---

## 2. Screens and flows

Routes (Compose navigation, registered by `DietEntry.dietGraph()` from `:app`): `food` (tab: Log/Body), `food/setup`, `food/search?slot=`, `food/item/{foodRef}?slot=&entry=`, `food/quick?slot=`, `food/custom?barcode=`, `food/barcode?slot=`, `food/photo?slot=`, `body/profile`, `body/measure`, `body/weight`, `diet/targets`, `diet/support`, `settings/diet`, `settings/diet/packs`.

### 2.1 Food tab: first open (setup)
Shown once, skippable at every step, at most 3 steps after the intro (design.md first-run rule).

- **Intro:** headline "Food and body", one line of what it does, the disclaimer (BN §4.7) and the privacy chip `PHOTOS AND MEALS STAY ON THIS PHONE`. Accent **Set up**; text button **Just keep a food diary** (goes to just-track mode, still asks the age question).
- **Step 1, About you:** birth year (number field, 4 digits). Under 18 → the kind message from BN §4.1, then **diary without numbers** (§3.1) and setup ends. Then the optional question "Do any of these apply? (optional)": *Pregnant or breastfeeding* · *Eating disorder, now or in the past* · *A health condition that affects what you eat (for example diabetes on insulin, kidney disease)* · *None of these*. Any tick except "None" → no targets (§3.2). Only the outcome is stored (`noTargetsReason`), not which box.
- **Step 2, Body and activity:** sex used for the estimate (Male · Female · Prefer not to say), height (cm or ft/in), weight (optional: "Skip, just track"), activity (5 levels, BN §1.2 UI copy). Ruler inputs use `TickRuler`.
- **Step 3, Goal and display:** goal (Lose · Maintain · Build muscle · Just track). Lose is not offered when BMI < 18.5; pace Gentle 0.25% · **Steady 0.5% (default)** · Faster 0.75% per week. Then display choices: Hide calories · Hide weight · Hide body fat (switches, all off). Finish → Food Log with the data card (§2.2).

### 2.2 Food Log (tab "Log")
Top to bottom:
1. `annotation` line: `MON 22 DEC · LUNCH NEXT` (no numbers in this line).
2. **Daily summary card** (`KtCard`):
   - **Energy arc**: a 240° `EnergyArc` (the protractor arc, like the rest timer), swept in `ink` with a hairline target tick; centre `numeralM` `≈650` and `annotation` `KCAL LEFT`. Above target: `≈120` with `ABOVE TODAY'S TARGET`, same colours, no red, no accent. Just-track: the arc becomes a plain `numeralM` total `≈1,450 KCAL TODAY`.
   - **Nutrient bars**: Protein, Carbs, Fat, Fibre as `NutrientBar` rows: label + `annotation` value `62 / 95 G`, a 6dp bar with the nutrient's colour **and** pattern (§4.2), target as a plumb tick. Carbs and fat show amount only (no target).
   - **Water**: `GlassRow` of 8–10 glass glyphs (250 ml each); filled = ink fill + shape change, tap toggles, TalkBack "5 of 10 glasses".
   - Hide calories on: the arc is replaced by **plate balance**: food-group servings as mono counts (`CEREALS 4 · PULSES & PROTEIN 3 · VEG & FRUIT 2 · DAIRY 1`), from each food's `food_group`.
3. **Meal slot cards**, one `PlumbCard` per slot (rule in `inkMuted`, not a discipline colour): header `annotation` `BREAKFAST · ≈420 KCAL`; rows 56dp: food name (`titleS`), portion `1 katori · 150 g` (`bodyS`, `inkMuted`), kcal mono at the end, `EST` annotation on estimates; tap opens the serving sheet for editing (with Delete). Footer: outlined **Add** and text **Repeat from yesterday** (copies that slot's entries). Default slots: Breakfast · Lunch · Snacks · Dinner; Settings adds Early tea and Late night and renames slots (BN §5.1).
4. **Day status row**: "Is today's log complete?" Complete · Partial (feeds adaptive TDEE, BN §1.5), and the **Occasion day** switch (hides the target bar for the day, copy from BN §5.4).
5. **Data card** until the base pack is installed: "Download food data · 6.1 MB" (size from the manifest), Wi-Fi-only note, accent **Download**. Without it, Quick add and custom foods still work.

Primary action: sticky 56dp accent pill **Add food** (opens search for the next slot by time of day). It is the only accent on the screen.

### 2.3 Food search
- Pinned `KtSearchField` ("Search foods, in English or Hindi"). Top-bar icons: barcode (custom vector), camera (only when Photo suggestions beta is on), Quick add.
- Under the field, `KtTabs`: **Recent** (last 20 distinct foods from `food_log`) · **Favourites** · **My foods** (custom).
- Results (typing): rows 64dp: name, Hindi name in `bodyS`, mono line `PER KATORI ≈180 KCAL · P 9 G`, a source annotation (`KINETRY ESTIMATE`, `USDA`, `UK COFID`, `CANADA CNF`, `COMMUNITY · OFF`), a diet annotation (`VEG`, `EGG`, `NON-VEG`; text, not a coloured dot) and a star toggle. Foods matching the profile's diet preference rank first; nothing is hidden.
- Ranking: custom foods, then FTS prefix match on any word, then `popularity`, then source quality (Kinetry dish > Foundation > SR Legacy > CoFID > CNF > FNDDS).
- No results: shrug vignette, "No match for 'xyz'." **Add as my food** (custom) and **Quick add**.

### 2.4 Serving sheet (`food/item`)
`KtSheet`:
- Title: food name; subtitle: Hindi name; `annotation` source and `ESTIMATE` where it is one.
- **Unit chips**: the units this food has (katori, roti, cup, glass, piece, plate, bowl, tbsp, tsp, slice, serving, g, ml), each with its `UnitGlyph`.
- **Quantity**: `PillStepper` in 0.5 steps (0.5–10); **size** S · M · L where the portion table has sizes (roti, katori, piece).
- **Grams**: `numeralM` `≈150 g` with a `TickRuler` (5 g steps) for fine-tuning; editing grams switches the unit to g.
- **Oil level** (cooked dishes with `oil_g_per_100g`): Light · Medium · Rich (§5.3); restaurant dishes default to Rich.
- Live preview: `numeralM` kcal (or the range `≈250–350 KCAL` when the dish has `kcal_low/high`; midpoint is logged) and `P · C · F · FIBRE` annotations.
- Slot chips (Breakfast…), then accent **Add to Lunch**. Editing an entry: **Save** + text **Delete**.

### 2.5 Quick add and custom foods
- **Quick add**: name (optional), kcal (required), protein/carbs/fat/fibre (optional). Stored as a log entry with `method = QUICK`, grams null.
- **Custom food** (`food/custom`): name, Hindi name (optional), per 100 g or per serving (kcal, P, C, F, fibre), serving label + grams, optional barcode. Saved to `custom_food`, searchable under My foods.

### 2.6 Barcode scan (D3)
Always-dark camera chrome like the coach. A horizontal guide box, torch toggle, `annotation` `LOOKED UP ON THIS PHONE`. On a read: `CONFIRM` haptic, then the serving sheet with the product (source `COMMUNITY · OFF`, attribution line "Data from Open Food Facts, ODbL"). Not found: "This barcode isn't in the offline data yet." **Add as my food** (saves the barcode on the custom food, so the next scan finds it). **Type the number** fallback with GTIN check-digit validation. First use without the barcode pack: "Download barcode data (India) · 3.4 MB".

### 2.7 Photo suggestions (D3, Beta)
- Settings → Diet → **Photo suggestions (beta)**, off by default, with the line "Suggests dishes from a photo. Accuracy not yet measured; you always choose." Turning it on offers the model download (size from manifest).
- Screen: always-dark camera chrome, shutter 64dp, chip `PHOTO STAYS ON THIS PHONE`. After capture: on-device embedding, then a results sheet: **top-5 suggestion chips** (name + `≈180 KCAL / KATORI`), "Not here? Search" (opens search with the slot), **portion S · M · L** (0.7× / 1× / 1.4× the food's default serving, grams shown as `≈` estimate, editable in the serving sheet), slot, accent **Add**. Nothing is logged without a tap. If a non-food prompt scores highest: "This doesn't look like food. Search instead?"
- The photo bitmap is never written to disk and is released after the embedding. With **Remember my dishes** on (default on, explained on first use), the confirmed photo's embedding (512 numbers, not the picture) is kept in `diet_vision.db` for personal suggestions. Settings → **Forget my food photos** deletes it.
- `BETA` annotation chip on the screen until the eval gate passes (§9.4).

### 2.8 Body tab
1. **Body composition card** (replaces "body type"):
   - **Waist-to-height** headline: `numeralM` `0.52` with a mini tick ruler marked at 0.5 (plumb line) and the line "Keep your waist under half your height." Bands 0.40–0.49 / 0.50–0.59 / ≥ 0.60 shown as words (BN §3.2).
   - **BMI** with its neutral range label (Below typical · Typical · Above typical · High range), cut-off set from Settings (Asian default when locale is India; BN §3.1).
   - **Body fat estimate**: `≈22%` + `annotation` `LIKELY 19–25% · NAVY` (method + range, BN §2.4). Hide body fat on → this row is hidden.
   - **Insight** (only when the rule fires, BN §3.4): titled **"Higher body fat at a typical weight (estimate)"** with the supportive copy. The first time it is shown it adds one line: "This is often called 'skinny fat'." (flag `akaShown` in DataStore, never shown again). Action: **See a strength plan** (Plans) and the suggestion to set the goal to Maintain with protein 1.6 g/kg.
   - Low body fat note (BN §3.3) when the estimate is below 12% (women) / 5% (men); never praise.
   - Every number has an info icon opening a method sheet (formula in words, range, "not validated in Indians" for RFM, etc.).
2. **Weight trend**: `LineChart` with raw weigh-ins as dim dots and the EMA trend line (accent dot only on the last trend point); range 4W · 3M · 1Y; one insight sentence ("Your trend is down 0.6 kg in 4 weeks."); "View as table". Hide weight on → chart hidden, only "Trend: going down / steady / going up" in words (or nothing, user choice). Copy: "Your trend smooths out day-to-day water changes." Weigh-in entry: `TickRuler` (0.1 kg / 0.2 lb). Line under it: "Once or twice a week is plenty." No reminders.
3. **Measurements**: last waist, neck, hip with dates; **Measure** opens a sheet with a pose-glyph standing figure and a hairline tape at the site being measured (reuse the glyph renderer; no images), the site description (BN §2.1), three readings averaged.
4. **Targets card**: `≈2,100 KCAL · PROTEIN 95 G · FIBRE 25 G · WATER 10 GLASSES`. **How this was worked out** opens `diet/targets`: BMR method and value, activity, goal adjustment, floor note if applied (neutral copy, BN §1.4), adaptive status ("Learning from your logs · 9 of 14 complete days"). Edit target: custom kcal clamped at the floor with the same neutral note; above 5000 asks to confirm.
5. **Profile** row → `body/profile` (edit setup answers, goal, pace, cut-off set, diet preference).

### 2.9 Today integration
A **Food today** card on Today, after the session card and before Quick start: compact `EnergyArc` (or plate balance / totals, following the display settings) + "≈1,450 of 2,100 kcal · Protein 62 of 95 g" and an outlined **Add food** (Today's accent stays on Start session). Hidden when the Food tab is off. Under-18 / no-targets: "3 meals logged today".

### 2.10 Settings → Diet (`settings/diet`)
Grouped list with `annotation` headers:
- **Food tab**: Show Food tab.
- **Display**: Hide calories · Hide weight · Hide body fat · Just track mode.
- **Meals**: slot names, show Early tea, show Late night.
- **Units**: weight uses the app's kg/lb; length cm / in (new); energy kcal.
- **Estimates**: BMI cut-offs (Asian / General WHO), diet preference (Veg · Egg · Non-veg · Any).
- **Photo suggestions (beta)**, Remember my dishes, Forget my food photos.
- **Downloads** → `settings/diet/packs`: each pack with name, version, installed size, download size, source line, **Remove**; Wi-Fi only (default on); **Check for updates**; last checked time. A line: "Downloads come from GitHub. Nothing is uploaded."
- **Support** → `diet/support` (§3.5).
- **Delete diet data** (confirm dialog): profile, food log, water, weigh-ins, measurements, targets history, custom foods, favourites, photo memories. Packs stay (removed separately). Settings → Data → Delete all data also calls it.
- **About** → Licences screen with the data-source section (§10).

---

## 3. Safety (must-haves, each with a test)

### 3.1 Adults-only numbers
- Birth year asked before any number. Age = current year − birth year; when that gives exactly 18, one more question: "Have you had your birthday this year?" (No → 17). Age for the BMR uses the same number.
- Under 18: **diary without numbers**: food log with portions only, no kcal, no targets, no Body tab (adult BMI cut-offs don't apply to under-18s), no weight trend numbers, no photo kcal. Workouts unaffected. Copy from BN §4.1.
- 65+: targets allowed; goal defaults to Maintain; line "Check with your doctor before changing your diet."

### 3.2 No targets for some users
`noTargetsReason` ∈ {NONE, PREGNANCY_OR_BREASTFEEDING, HEALTH_CONDITION} → just-track mode forced, targets hidden, matching copy from BN §4.5, Support link. Logging still works. The user can change the answer in Profile.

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
- Same tokens, type and kit. **No new hex colours** (so no new contrast work): nutrients reuse the discipline colour values with their patterns, and nutrient bars never sit in the same card as discipline markers.
- One accent per region: Add food (Log), Add / Save (sheets), Download (data card), the shutter (camera). Arcs and bars are `ink` or nutrient colours.
- No food photos or stock icons. Food has no pictures; units have glyphs.
- The angle arc, not a ring, for energy. Rulers, not sliders, for grams, weight and height.
- 1.6× text: nutrient rows stack label over bar; search rows wrap to 3 lines; the 5-item bottom bar wraps labels, never icon-only (test on 360dp).

### 4.2 New kit pieces (`:core:designsystem`)
| Piece | Spec |
|---|---|
| `EnergyArc(eaten, target?, hidden)` | 240° sweep, 8dp stroke `ink` on `hairline` track, target tick 3dp `inkMuted`, `dataSpring` sweep (none with reduced motion), contentDescription "About 1,450 of 2,100 kilocalories today, about 650 left". |
| `NutrientBar(nutrient, amount, target?)` | Protein: Strength cobalt + solid; Carbs: Mobility ochre + diagonal hatch; Fat: Cardio magenta + stripes; Fibre: Yoga jade + dots (existing `drawPatternRect`). Label + mono value always. |
| `GlassRow(filled, total)` | Custom glass vectors 24dp grid, 1.75dp stroke; filled glass = ink fill. Each glass a 48dp target. |
| `UnitGlyphs` | katori, roti, cup, glass, plate, bowl, piece, spoon, slice, scale (g): custom `ImageVector`s, 24dp grid, 1.75dp stroke. |

Motion: a logged food row fills from the leading edge like a logged set (280ms); no bumps for calories; reduced motion = instant.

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
| `ema` | α = 2/(N+1), N = 20; missing days carry the trend | §1.5 |
| `adaptiveTdee` | window 21 d (min 14 complete days, ≥ 6 weigh-ins); intake mean of complete days; TDEE_obs = intake − ΔTrend × 7700 / D; confidence = clamp(days/28) × clamp(weighIns/10); blend; clamp 0.75–1.35 × prior; shown target moves ≤ ±150 kcal/week; ignore first 7 days after starting a deficit; floors re-applied. Recomputed when the Food tab opens and ≥ 7 days passed since the last snapshot (no background work). | §1.5 |
| `bmiClass(bmi, set)` | WHO 18.5/25/30; Asian 18.5/23/27.5 (India note in the info sheet: clinics use 25) | §3.1 |
| `whtr` | waist / height; bands 0.5 / 0.6 | §3.2 |
| `bfNavy` | metric Hodgdon–Beckett; guards (waist − neck ≤ 0 → reject); clamp 3–60; outside 5–55 → "please re-measure"; ±4 | §2.1 |
| `bfRfm` | 64 − 20 × H/waist + 12 × female; ±5; "not validated in Indians" | §2.2 |
| `bfDeurenberg` | 1.20 BMI + 0.23 A − 10.8 male − 5.4; ±6; only when no waist; "rough, based on BMI" | §2.3 |
| `bfCombined` | device > Navy > RFM > Deurenberg; Navy + RFM → mean, range covers both ± 3. Sex "not said": female/male average of the formulas, range widened by 2. | §2.4 |
| `higherFatAtTypicalWeight` | typicalBMI ∧ (WHtR ≥ 0.50 ∨ waist ≥ 90 M / 80 F ∨ BF ≥ aboveTypical(age, sex) + 2); skip when any input is missing | §3.3–3.4 |
| `oilAdjust(level, servingG)` | Light −50% of the recipe's added oil, Rich +75%, Medium 0; added-oil grams × 9 kcal from fat | §5.3 |

`core/src/test/kotlin/.../diet/*Test.kt` must include every row of the **BN §6 test vectors**, plus the rounding rule (floor → round up).

---

## 6. Data model

### 6.1 User data: `DietDatabase` (`diet.db`, version 1, schemas exported, migrations tested like `DbMigrationTest`)
In the app's database directory, so it is in Auto Backup like the training log (privacy policy says so).

```
diet_profile(id INTEGER PK = 1, birthYear INT, sexForEstimate TEXT M|F|X, heightCm REAL,
             activity TEXT SEDENTARY|LIGHT|MODERATE|VERY|EXTREME, goal TEXT LOSE|MAINTAIN|GAIN|TRACK,
             ratePctPerWeek REAL, gainPct REAL, goalWeightKg REAL?, dietPref TEXT VEG|EGG|NONVEG|ANY,
             bmiCutoffs TEXT ASIAN|WHO, noTargetsReason TEXT NONE|PREGNANCY_OR_BREASTFEEDING|HEALTH_CONDITION,
             customKcal INT?, disclaimerSeenAt INT, createdAt INT, updatedAt INT)
weigh_in(epochDay INT PK, kg REAL, createdAt INT)                     -- one per day, last entry wins
measurement(id PK, epochDay INT, waistCm REAL?, neckCm REAL?, hipCm REAL?,
            deviceBfPct REAL?, deviceLabel TEXT?, createdAt INT)       -- index epochDay
food_log(id PK, uid TEXT UNIQUE, epochDay INT, slot TEXT, loggedAt INT,
         foodRef TEXT?,            -- "base:kin:dal-tadka", "base:usda:171705", "bar:8901…", "custom:12", null for quick add
         packVersion INT?, method TEXT SEARCH|RECENT|FAVOURITE|CUSTOM|QUICK|BARCODE|PHOTO|REPEAT,
         name TEXT, nameHi TEXT?, unit TEXT?, unitCount REAL?, sizeTag TEXT? S|M|L, grams REAL?,
         oilLevel TEXT? LIGHT|MEDIUM|RICH,
         kcal REAL, proteinG REAL, carbsG REAL, fatG REAL, fibreG REAL, sugarG REAL?, sodiumMg REAL?,
         kcalLow REAL?, kcalHigh REAL?, foodGroup TEXT?, isEstimate INT, barcode TEXT?)
         -- index (epochDay, slot); nutrients are a COPY of the totals for this entry at log time
day_status(epochDay INT PK, complete INT?, occasion INT)
water(epochDay INT PK, ml INT)
favourite(foodRef TEXT PK, name TEXT, addedAt INT)
custom_food(id PK, name, nameHi?, kcal100, protein100, carbs100, fat100, fibre100,
            servingLabel TEXT, servingG REAL, barcode TEXT? UNIQUE, createdAt, updatedAt)
target_snapshot(weekStartEpochDay INT PK, tdeePrior REAL, tdeeObs REAL?, confidence REAL,
                tdeeUsed REAL, kcalTarget INT, proteinG INT, fibreG INT, waterMl INT,
                floorApplied INT, reason TEXT)                          -- explains every target change
flag_shown(kind TEXT PK, lastShownAt INT, dismissedAt INT?)
```
Editing an entry's amount rescales its stored totals by the gram (or unit) ratio, so pack updates and pack removal never change history. Recent = `SELECT foodRef, name, MAX(loggedAt) … GROUP BY foodRef ORDER BY 3 DESC LIMIT 20`.

`diet_vision.db` (separate Room DB at `noBackupFilesDir/diet_vision.db`, not backed up): `photo_memory(id PK, foodRef TEXT, embedding BLOB /*D float16*/, modelVersion INT, createdAt INT)`, index foodRef; capped at 2,000 rows (oldest dropped); rows from another model version are ignored and pruned.

Settings (DataStore, `DietSettings`): showFoodTab, hideCalories, hideWeight, hideBodyFat, justTrack, slot names and toggles, lengthUnit, wifiOnly, photoBeta, rememberDishes, akaShown, lastManifestCheck, installed pack ids/versions/sha256.

Export: `LogTransfer` JSON gets a `diet` section (profile without `noTargetsReason`, logs, weigh-ins, measurements, custom foods, favourites) in D2; import merges by `uid`/day.

### 6.2 Read-only packs (built by CI, opened in place)
Files in `noBackupFilesDir/diet/packs/`. Room `@Database(…, exportSchema = true)` classes in `:feature:diet` whose exported schema JSON the CI builder reads, so `room_master_table` identity hash and `PRAGMA user_version` match and Room never writes (modular.md §4). Opened with `journalMode(TRUNCATE)` and `PRAGMA query_only = 1` in `onOpen`. Swap = close, atomic rename, reopen.

`FoodPackDatabase` (`food-base-vN.db`):
```
food(id TEXT PK,                 -- "kin:dal-tadka", "usda:171705", "cofid:11-845", "cnf:4321"
     source TEXT, sourceId TEXT, nameEn TEXT, nameHi TEXT?, nameHiLatn TEXT?, aliases TEXT,
     foodGroup TEXT CEREAL|PULSE_PROTEIN|VEG_FRUIT|DAIRY|FAT_SUGAR|DRINK|MIXED|OTHER,
     dietTag TEXT VEG|EGG|NONVEG|UNKNOWN, isDish INT, isLiquid INT, densityGPerMl REAL?,
     kcal REAL, proteinG REAL, carbsG REAL, fatG REAL, fibreG REAL,       -- per 100 g (or 100 ml if liquid)
     sugarG REAL?, sodiumMg REAL?, satFatG REAL?, kcalLow REAL?, kcalHigh REAL?,
     oilGPer100g REAL?, quality INT, popularity INT, defaultPortionId INT?)
portion(id INT PK, foodId TEXT, unit TEXT, sizeTag TEXT?, labelEn TEXT, labelHi TEXT, grams REAL)
                                 -- index foodId
food_fts  @Fts4(contentEntity = Food) over nameEn, nameHi, nameHiLatn, aliases   -- simple tokenizer
pack_info(key TEXT PK, value TEXT)  -- packId, version, builtAt, source versions, licences
```
`BarcodePackDatabase` (`food-barcode-in-vN.db`): `product(code TEXT PK, name, brand?, quantityLabel?, kcal, proteinG, carbsG, fatG, fibreG?, sugarG?, sodiumMg?, servingG?, dietTag, quality)` + `pack_info`. Not merged with the base pack, never encrypted (ODbL).

Search query: each word → `word*`, `MATCH` on `food_fts`, join `food`, order by `popularity DESC, quality DESC`, limit 50; custom foods searched with `LIKE` in `diet.db` and placed first. Hindi works with FTS4 `simple` (measured in modular.md §4); `FoodSearchHindiTest` (Robolectric) checks `चा*` matches चावल and not चिकन करी / चना मसाला.

### 6.3 Indian household measures (`data/diet/portions.toml`, our own numbers)
katori 150 ml (≈150 g cooked dal/sabzi; 120 g dry sabzi) · roti S 30 / M 40 / L 55 g · paratha 80 g · puri 25 g · cup (chai) 150 ml · glass 250 ml · bowl 250 ml · plate (biryani/pulao) 250 g · idli 40 g · dosa M 90 g · tbsp 15 g · tsp 5 g · piece per food (samosa 60 g, gulab jamun 40 g, egg 50 g) · slice (bread 28 g). S/M/L for dishes without sizes = 0.7 / 1 / 1.4 × default portion.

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
    <domain includeSubdomains="false">cdn.jsdelivr.net</domain>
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

**Does it break our client? No, by design:** OkHttp opens its own sockets through `SocketFactory`/`SSLSocketFactory` and parses with `HttpUrl`; it never calls `URL.openConnection`. Where it creates a `java.net.URL` (`HttpUrl.toUrl()`), construction only looks the handler up (ours) and never calls it. MediaPipe's native Clearcut and datatransport's CCT both go through `HttpURLConnection` → blocked whatever the host. Health Connect, CameraX, TTS and WorkManager use IPC, not HTTP. Proven by `NetGuardOkHttpTest` (JVM, own forked test task because the factory is once per JVM): install the guard, assert `URL("https://play.googleapis.com/log").openConnection()` throws, then download a file over HTTPS from `MockWebServer` (with an `okhttp-tls` held certificate) through `SafeHttp` and check the bytes.

### (e) Checks
- `tools/net/check_merged_manifest.py` (replaces "No INTERNET permission in the merged manifest" in `debug-build.yml`; runs on debug **and** release merged manifests): `INTERNET` present (expected); no `TransportBackendDiscovery` service; no `backend:com.google.android.datatransport.cct.CctBackendFactory` meta-data; `networkSecurityConfig` set; NSC base anchors = only `@raw/kt_dead_ca` (no `system`, no `user`); domain-config hosts == `AllowedHosts.DOWNLOAD` (read from `core/net/allowed-hosts.txt`, the single source the Kotlin file is checked against by a unit test); no `debug-overrides`; dead CA hash matches.
- Unit tests: `SafeHttpTest` (POST impossible by API; off-list host refused; redirect to off-list host refused at the hop; `http://` refused; query on the first URL refused; > manifest size aborted; SHA mismatch deletes the file), `NetGuardOkHttpTest`, `AllowedHostsMatchNscTest`.
- Instrumented/Robolectric: `getServiceInfo(TransportBackendDiscovery)` throws `NameNotFoundException`; pose and embedder still run (existing pose tests).
- **Real phone**, new check **26** in [real-phone-tests.md](real-phone-tests.md) (and check 12 rewritten): PCAPdroid (no root) capturing the app's uid only, 10 minutes of camera coaching + 5 food photos + browsing every screen, then a deliberate pack download. Pass: **zero** connections except to the allow-listed hosts during the download; nothing to `play.googleapis.com` / `firebaselogging*.googleapis.com`; `adb logcat -s TransportRuntime Uploader` shows "Unknown backend … deleting event batch" or nothing. Note the PCAPdroid export in the test log.
- Release checklist: MediaPipe ToS says the SDK sends metrics; blocking follows the maintainer's own "block the host" suggestion (issue 6291). Owner to accept or build MediaPipe from source (modular.md §2.3).

### Downloader (`PackDownloader` + `PackWorker`)
As modular.md §3, with these specifics:
- Manifest: `https://github.com/rollychop/kinetry/releases/download/data-current/manifest.json`; fallback `https://cdn.jsdelivr.net/gh/rollychop/kinetry@data-vN-cdn/manifest.json` (last known N); last resort: the manifest bundled in `feature/diet/src/main/assets/diet/manifest-bundled.json` (copied from `data-current` when the app is built; CI step "Bundle data manifest").
- Fetched only when the Food tab opens (≤ once per 24 h) or on **Check for updates**. No periodic work.
- Downloads start only from a tap that shows the size. `CoroutineWorker`, unique work `diet-pack-<id>`, `KEEP`; constraints `UNMETERED` when Wi-Fi only (default) else `CONNECTED`, `setRequiresStorageNotLow(true)`; exponential backoff; no foreground service.
- `noBackupFilesDir/diet/tmp/<file>.part`; `Range` resume (206 append, 200 restart); always restart from the `github.com` URL (signed redirects expire); reject bytes > manifest size or Content-Length mismatch; hard cap 64 MB/file; `StatFs` ≥ 2 × (size + unpacked); SHA-256 of the compressed file, gunzip, SHA-256 of the unpacked file; atomic rename to `packs/<id>-v<ver>.<ext>`; record in DataStore; delete the old file after reopen. Multi-part files (model) are joined then checked against the joined hash.
- Progress in the data card and in Settings → Downloads (percentage, Cancel). Failure copy: "Download paused. It will continue when you're on Wi-Fi." (no error red).

---

## 8. Data pipeline (CI)

### 8.1 Workflow `.github/workflows/food-data.yml`
Triggers: `workflow_dispatch` (input `publish: true|false`, `cdn_mirror: true|false`), schedule monthly (`0 3 1 * *`), push to `main` on `tools/diet/**`, `data/diet/**`. `permissions: contents: write`. Runs on `ubuntu-latest`, Python 3.11, pip install pinned with hashes from `tools/diet/requirements.txt` (only `openpyxl` (MIT) for CoFID's XLSX; everything else stdlib: `sqlite3`, `tomllib`, `gzip`, `hashlib`, `json`, `csv`).

Steps:
1. **Fetch** sources listed in `tools/diet/sources.lock.json` (URL, expected SHA-256, licence, version): USDA FDC Foundation, SR Legacy, FNDDS JSON zips + USDA retention factors (CC0); CoFID XLSX (OGL v3); CNF CSV zip (OGL-Canada); OFF JSONL export (ODbL; verified against OFF's published `gz-sha256sum`, not pinned, version = export date). A changed upstream file fails the run until the lock is updated in a PR (deterministic builds).
2. **Normalise** (`tools/diet/build_packs.py`) to the §6.2 schema, per 100 g edible portion; nutrient ids: kcal 1008/2047 (else Atwater), protein 1003, carbs 1005, fat 1004, fibre 1079, sugars 2000, sodium 1093. Selection lists `data/diet/select/usda.txt`, `cofid.txt`, `cnf.txt` keep the base pack small (raw Indian staples, common foods, CoFID's South Asian dishes as cross-checks and entries).
3. **Indian dishes** (`tools/diet/recipes.py`): `data/diet/recipes/*.toml` (our own recipes: ingredient → raw grams from USDA/CoFID ids, cooking method, cooked yield, added oil grams, servings, Hindi name, aliases, diet tag, food group, variability → `kcalLow/High`). Sum ingredients, apply USDA retention factors and yield, compute per 100 g + per serving. Start with the 150 dishes of food-data.md §4 (D1 ships ≥ 100, the rest by D3). Names: `data/diet/names_hi.toml`, aliases `data/diet/aliases.toml` (Wikidata CC0 labels as a seed, reviewed by us).
4. **Checks** (`tools/diet/tests/`, run with `python3 -I -m unittest`): Atwater 4P + 4C + 9F within ±20% of kcal; kcal ≤ 900/100 g; non-negative; every dish within ±25% of its CoFID equivalent where one exists (report, fail above ±40%); required Indian dishes present; Hindi name present for all `kin:` foods; FTS rows = food rows; determinism (two builds → same content hash). OFF filter: energy + protein + carbs + fat per 100 g present, Atwater ±20%, valid GTIN check digit, India (`countries_tags` contains `en:india`).
5. **Build** SQLite via the Room schema JSON (`feature/diet/schemas/…FoodPackDatabase/1.json`, `…BarcodePackDatabase/1.json`), write `room_master_table` + `user_version`, `VACUUM`, gzip `-9 -n` (no timestamps). Also writes the small test fixture `feature/diet/src/test/resources/diet/fixture-base.db` (committed, ≈ 50 KB; CI checks it matches).
6. **Package**: `food-base-v<N>.db.gz` + `ATTRIBUTION.txt`; `food-barcode-in-v<N>.db.gz` + `LICENSE-ODbL.txt` + `BUILD.md` (how to recreate it: points to `tools/diet/` in this public repo, which satisfies ODbL §4.6); vision files from §9.2 (copied from the latest `food-vision` run). `manifest.json`:
```json
{ "schema": 1, "dataVersion": 3, "minApp": 7, "builtAt": "2027-01-01T03:12:00Z",
  "packs": [
    { "id": "food-base", "version": 3, "file": "food-base-v3.db.gz", "size": 6100000,
      "sha256": "…", "unpackedSize": 14200000, "unpackedSha256": "…",
      "licence": "CC0 + OGL-UK-3.0 + OGL-Canada (see ATTRIBUTION.txt)",
      "urls": ["https://github.com/rollychop/kinetry/releases/download/data-v3/food-base-v3.db.gz",
               "https://cdn.jsdelivr.net/gh/rollychop/kinetry@data-v3-cdn/food-base-v3.db.gz"] },
    { "id": "food-barcode-in", "version": 3, "file": "food-barcode-in-v3.db.gz", "licence": "ODbL-1.0", "…": "…" },
    { "id": "food-vision", "version": 1, "parts": [ {"file": "food-vision-v1.bin.part1", "size": 19000000, "sha256": "…"},
                                                   {"file": "food-vision-v1.bin.part2", "size": 4300000, "sha256": "…"} ],
      "sha256": "…(joined)", "size": 23300000, "licence": "MIT (TinyCLIP)",
      "eval": null } ] }
```
   `food-vision-v1.bin` is a simple container: `KTVP` magic, version, then the TFLite model, the float16 dish-text matrix and the ids JSON, each with its length (§9.2).
7. **Publish** (when `publish` and something changed): `N` = previous `data-current` dataVersion + 1, only if any pack's content hash changed. `gh release create data-v<N> <files> --prerelease --latest=false --title "Food data v<N>" --notes-file notes.md` (notes: sources, versions, licences, sizes). Then replace the `data-current` release's single asset with `gh release upload data-current manifest.json --clobber`. Data releases are never marked latest, so app `release-N` stays "latest", and they don't match the `debug-*` names.
8. **jsDelivr mirror** (when `cdn_mirror`; gated): create an orphan commit holding only `manifest.json` and the **food packs** (not the model), tag `data-v<N>-cdn`, push the tag. Gate: every file ≤ 19 MB and the tree ≤ 45 MB (jsDelivr: 20 MB/file, 50 MB/package), else skip the mirror and omit jsDelivr URLs from the manifest. Trade-off for the owner: each mirrored version adds its pack sizes (≈ 10 MB) to the public repo's history; default off until he says yes. The model is GitHub-only.

### 8.2 Licences per pack (in `ATTRIBUTION.txt` and the Licences screen)
- "Includes data from USDA FoodData Central (public domain, CC0). U.S. Department of Agriculture, Agricultural Research Service. FoodData Central, 2026."
- "Contains public sector information licensed under the Open Government Licence v3.0 (UK CoFID, Public Health England 2021)."
- "Contains information from Health Canada's Canadian Nutrient File 2015, licensed under the Open Government Licence – Canada. Not endorsed by Health Canada."
- "Indian dish values are Kinetry estimates computed from the sources above with our own recipes."
- Barcode pack: "Barcode data from Open Food Facts, available under the Open Database License (ODbL 1.0); individual contents under the Database Contents License (DbCL 1.0)."
- Open item for the owner: a licence for our own recipe files and computed values (suggest CC BY 4.0); until chosen, they are "© Kitewise, published for use in Kinetry".

---

## 9. Vision (D3)

### 9.1 Model and runtime
TinyCLIP ResNet-19M/Text-19M (LAION-400M), MIT (food-vision.md §1.4). Only the image tower ships, int8 weights, run by MediaPipe `ImageEmbedder` (IMAGE mode, CPU/XNNPACK, `l2Normalize = true`, `quantize = false`) from `tasks-vision` already in the app: no new native code. Loaded on the photo screen, closed when it leaves (like the pose model; `FoodEmbedder` is a `Closeable` owned by the screen's ViewModel).

### 9.2 Conversion pipeline (`.github/workflows/food-vision.yml`, manual only)
Python 3.11, pinned with hashes (`tools/diet/vision/requirements.txt`):
- `torch` + `torchvision` (BSD-3), `open_clip_torch` (MIT) to load the TinyCLIP checkpoint (pinned URL + SHA-256 from `wkcn/TinyCLIP-model-zoo` releases; the OpenCLIP model name for TinyCLIP to be verified in the first run, else TinyCLIP's own code from microsoft/Cream, MIT).
- **`ai-edge-torch`** (Apache-2.0) to convert the image tower; wrapper module bakes in CLIP mean/std normalisation and NHWC input (`[1,224,224,3]` float 0–1), so the model is right even if metadata is ignored. **Fallback converter: `onnx2tf` (MIT)** via `torch.onnx.export`.
- **`ai-edge-quantizer`** (Apache-2.0), recipe dynamic int8 weights / float activations.
- MediaPipe metadata writer (`mediapipe` pip, Apache-2.0, `metadata_writers`) for image input + embedding output metadata.
- Text embeddings: the text tower embeds every dish in `data/diet/vision/dishes.toml` (food id → 3–5 English prompts with romanised names, e.g. "a photo of rajma chawal, kidney bean curry with rice, Indian food"), prompts averaged, L2-normalised, float16 `[N × D]` (D read from the model). Plus 20 non-food prompts ("a photo of a person", "a page of text", "an empty plate"…) stored as a separate block.
- Gates (fail the run): TFLite vs PyTorch cosine ≥ 0.99 (float) and ≥ 0.98 (int8) on 32 synthetic images + any eval photos; model ≤ 25 MB; joined container ≤ 30 MB; every dish in `dishes.toml` exists in the base pack.
- Output: `food-vision-v<M>.bin` split into ≤ 19 MB parts, uploaded as a workflow artifact for `food-data.yml` step 6 (no separate release).

### 9.3 Scoring (`core/diet/VisionScoring.kt`)
`s_i = cos(img, text_i)`; zero-shot probabilities `softmax(s / 0.01)`; personal kNN over `photo_memory` (k = 5, same model version): per food, max cosine; when the user has ≥ 3 memories, `score = 0.6 × zeroShot + 0.4 × personal`; top-5 by score; if the best non-food prompt beats the best dish by > 0.02 cosine, show the non-food line. Pure functions, unit-tested with synthetic vectors.

### 9.4 Release gate (honest about accuracy)
- Eval set manifest `tools/diet/vision/eval/manifest.csv`: `url, licence (CC0|CC-BY|CC-BY-SA|own), author, sha256, foodId, verifiedBy`. Only Wikimedia Commons CC0/CC-BY/CC-BY-SA photos, or photos the owner took himself. Downloaded in CI for scoring, never committed or shipped.
- If the set has ≥ 30 dishes × 10 verified photos: compute top-1/top-5, write `eval: {n, top1, top5, date}` into the pack manifest, show it in Settings ("Tested on 300 photos: the right dish was in the top 5 for 74%"). **Gate to drop "Beta": top-5 ≥ 70%.** Below it: try TinyCLIP ViT-22M/32, or AIY `food_V1` as a second signal (only after its licence is confirmed from the TFLite metadata).
- If CI can't gather such a set (labels need a human check, so v1 likely can't): the feature ships **Beta, off by default, "Accuracy not yet measured"**. This is the expected v1 state.

### 9.5 Barcode
`BarcodeAnalyzer`: CameraX `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`, YUV_420_888, 1280×720 target), Y plane → `PlanarYUVLuminanceSource` cropped to the guide box → `MultiFormatUPCEANReader` (hints: EAN_13, EAN_8, UPC_A, UPC_E, `TRY_HARDER`), retried rotated 90° for portrait-held packs; two identical reads in a row before accepting. Lookup: barcode pack, then `custom_food.barcode`. ZXing's QR/2D classes are stripped by R8 (we reference only the 1D readers).

---

## 10. Licences, privacy and Play forms

- **Licences screen** (`ui/Licences.kt`, new `Kind.MIT`, `Kind.ODBL`, `Kind.OGL_UK_3`, `Kind.OGL_CA`, `Kind.CC0`): OkHttp, Okio, WorkManager, ZXing core (Apache-2.0); TinyCLIP weights (MIT, Microsoft; "trained on LAION-400M"); new section **Data sources** with the five statements of §8.2; licence texts bundled in `assets/licenses/` (MIT, ODbL summary + link text, OGL v3, OGL-Canada). URLs stay plain text (the browser opens them by intent only if tapped).
- **THIRD_PARTY_LICENSES.md**: the same additions.
- **privacy-policy.md**: new sections "Food and body data" (on the phone; in Android backup like the training log), "Downloads" (modular.md §2.3 wording: food data and the photo model come from GitHub, and jsDelivr if mirrored; requests carry only the file name and normal web details such as IP address, which Kinetry doesn't use or store; nothing is uploaded), "Food photos" (processed on the phone, never stored; only an embedding of photos you confirm, if Remember my dishes is on; Forget deletes it), "Barcodes" (looked up in offline data only), "MediaPipe statistics" (the library tries to send usage statistics; Kinetry blocks these connections). Permissions: INTERNET (downloads only), ACCESS_NETWORK_STATE (wait for Wi-Fi). Children: numbers are for adults; under-18s get a diary without numbers.
- In-app strings to change (English and Hindi): `privacy_line`, `camera_setup_privacy` ("Kinetry has no internet permission" → "Kinetry only downloads data; it never uploads anything."), store listing "Private by design", README.
- **data-safety.md**: answer stays **"No data collected or shared" only if real-phone check 26 shows zero telemetry**; otherwise declare App info and performance → Diagnostics (MediaPipe, Google) and add the consent notice. Update "Security practices": data in transit = downloads only over HTTPS. Health apps declaration: add nutrition and weight tracking features (to confirm in Play Console). Health Connect writing nutrition/weight: not in v1.

---

## 11. Milestones

Each milestone passes the code reviewer, the UI/UX critic (screens light, dark, 1.6× text; design.md B10 + §4.1 here) and the tester; CI green; debug prerelease; README screenshots for new screens. English + Hindi strings in every milestone (Hindi read-through by the owner is listed, not blocking).

### D1: network, downloader, data packs, food log, targets, safety
Build:
- Module split (`:core:designsystem`, `:core:net`, `:feature:diet`) with pixel-identical existing screenshots; `KinetryApplication` + `NetGuard`; NSC + dead CA; manifest changes; `SafeHttp`, `PackDownloader`, `PackWorker`; CI `check_merged_manifest.py` + `check_net_usage.py`; ABI splits.
- `food-data.yml`, `build_packs.py`, recipes for ≥ 100 Indian dishes, base pack published as `data-v1` + `data-current`; bundled manifest.
- `DietDatabase` v1, `FoodPackDatabase`; Food tab (Log), setup flow, search (Recent / Favourites / My foods), serving sheet with Indian measures and oil level, quick add, custom foods, repeat-from-yesterday, water, day status and occasion day, Today card, Settings → Diet (display, meals, units, downloads, support, delete), Profile + Targets card + targets screen (prior only), all safety rules of §3 (adaptive and flags come in D2), Support screen, licences/privacy/data-safety/real-phone updates.

Acceptance:
1. Fresh install → Food tab → setup in ≤ 3 steps; under-18 birth year → diary without numbers, no kcal anywhere (screenshot test).
2. Data card shows the manifest size; download on Wi-Fi completes, survives airplane mode mid-download (resumes), SHA mismatch leaves no pack.
3. Offline after download: search "dal" and "दाल" both find दाल तड़का; log 1 katori to Lunch; arc, nutrient bars and Today card update; Hide calories shows plate balance.
4. Remove the pack → history unchanged (`FoodLogCopyTest`).
5. BN §6 vectors pass; floor rounding up; no Lose offered at BMI 18.4; custom target clamped.
6. CI: merged-manifest and net-usage checks pass; base download growth ≤ 1.5 MB; pack ≤ 8 MB.
7. `DietCopyTest` passes; critic finds no B10 fail.

Tests: `EnergyTest`, `TargetsTest`, `SafetyGateTest`, `PortionsTest`, `GtinTest` (used in D3), `SafeHttpTest`, `NetGuardOkHttpTest`, `AllowedHostsMatchNscTest`, `PackDownloaderTest` (WorkManager `TestDriver`, MockWebServer: 206 resume, 200 restart, oversize, bad hash, atomic swap), `FoodPackOpenTest` (Robolectric opens the fixture via Room), `FoodSearchHindiTest`, `DietDbMigrationTest` (schema v1 baseline), `FoodLogCopyTest`, `DietCopyTest`, screenshot tests for every new screen, Python pipeline tests.

### D2: body composition, weight trend, adaptive TDEE
Build: Body tab (composition card, BMI with cut-off setting, WHtR, Navy/RFM/Deurenberg/device with ranges and method sheets, "Higher body fat at a typical weight" insight with the one-time "often called 'skinny fat'" line, low-BF note), measurements with glyph guide, weigh-ins, EMA trend chart + table, adaptive TDEE with weekly `target_snapshot`, gentle flags + throttle, BMI < 18.5 auto-switch to maintain, export/import of diet data, saved plates (thali) if time allows.

Acceptance: insight shows only when the rule holds and never with missing inputs; "skinny fat" text appears exactly once in the app's lifetime (test); hide weight/body fat hide those numbers everywhere (Today included); adaptive target stays at the prior with < 14 complete days and moves ≤ 150 kcal/week after; flags never use accent/error tokens and show at most once per 14 days.

Tests: `BodyCompTest` (BN §6 Navy/RFM/Deurenberg vectors, BMI classes both sets, WHtR bands, combine rule, insight truth table, low-BF note), `TrendTest`, `AdaptiveTdeeTest` (blend, clamps, weekly limit, first-7-days exclusion, partial days excluded, floors re-applied), `FlagsTest`, export round-trip test, screenshot tests.

### D3: barcode and photo
Build: barcode screen + ZXing analyzer + OFF India pack (ODbL files, attribution on results) + not-found → custom food with barcode; `food-vision.yml` + vision container in the next data release; photo screen (Beta toggle, top-5, S/M/L, search fallback, non-food line), `diet_vision.db` memories + Forget, Settings eval line, remaining recipes to 150, real-phone checks 26–29.

Acceptance: a printed EAN-13 from the pack is read in ≤ 2 s on the low-end phone; unknown code → custom food → next scan finds it; photo flow never logs without a tap; with photo beta off no model is downloaded; model loads and closes cleanly (no leak after 10 open/close); PCAPdroid during photos shows zero connections.

Tests: `BarcodeDecodeTest` (ZXing writers in test scope encode EAN-13/UPC-A, decoded through `BarcodeAnalyzer`'s luminance path, rotated too), `GtinTest`, `BarcodeLookupTest` (fixture barcode pack), `VisionScoringTest` (top-k, temperature, kNN blend, model-version filter, non-food rejection), `PhotoMemoryTest` (cap, forget), `VisionContainerTest` (parse parts, hash), CI parity gate.

### New real-phone checks (add to real-phone-tests.md)
26 No traffic but downloads (§7e). 27 Pack download on a slow / flaky connection, Wi-Fi only on mobile data (waits), resume after reboot. 28 Barcode on 10 Indian packs in normal light and dim light. 29 Photo suggestions on 20 home meals: note how often the right dish is in the top 5 (feeds the Beta decision; not a substitute for the CI gate), embedding time on the low-end phone (target < 400 ms).

---

## 12. Open items for the owner (none block D1)
1. Accept that Kinetry blocks MediaPipe's metrics (ToS question), or build MediaPipe from source.
2. jsDelivr mirror on or off (adds about 10 MB to the repo history per data version).
3. A licence for our recipe files and computed values (suggest CC BY 4.0).
4. Optional: write to ICMR-NIN for permission to use IFCT 2017 (would improve Indian accuracy). Nothing is sent without his yes.
5. Optional: photos of his own meals for the vision eval set (he owns those rights).
6. Hindi read-through of the diet strings and Hindi food names.
