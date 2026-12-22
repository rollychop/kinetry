# Critique: diet and body module design (docs/diet-plan.md, wip/diet @ bbfdc1b)

Critic, 22 Dec 2026. Read: diet-plan.md, research-diet/*.md, design.md, plan.md, settings.gradle.kts, app/build.gradle.kts, AndroidManifest.xml, ui/kit, ui/theme, ui/glyph, KinetryApp.kt, backup rules, CI workflows.

## Verdict: PASS, buildable once the required changes below are made

The design meets the owner's limits in substance:
- Photos stay on the phone, the network is download-only, and nothing is uploaded.
- ODbL data is kept in its own file. IFCT/INDB numbers are excluded.
- There is no somatotype classification and no body fat from photos. Estimates are labelled, there is an adult gate, and safety rules are strong.
- Choosing a library module with downloadable data over a dynamic feature module is right. A DFM would save about 1 MB and break GitHub sideloads.

The five-layer network design is sound and testable. Layer (d) plus layer (a) covers both MediaPipe paths.

The failures below are concrete. Several would break the build, CI or existing tests on day one (R2, R3, R4, R5, R8). None needs a redesign.

---

## Required changes (numbered; implementers apply the exact text)

### Scope, modules and milestones

**R1. Split the milestones.** D1 as written means one implementer has to do all of the following, with three review roles: the module split, five network layers, a downloader, a CI data pipeline, 100 hand-built recipes, every Log screen, setup, targets, safety, Settings and the docs. That is not realistic. Replace §11 with:
- **D0 Refactor (no feature):** module split (R2), `KinetryApplication` (R3), ABI splits, and the size-baseline file. Gate: every existing screenshot is pixel-identical (R2) and all existing tests pass.
- **D1 Network and data:** the NSC and dead CA, the manifest changes, `SafeHttp`, `NetGuard`, `PackDownloader`/`PackWorker`, the CI checks, `food-data.yml`, `FoodPackDatabase`, search and its Hindi tests, and a base pack built from USDA/CoFID with at least 20 seed dishes.
- **C1 Content (parallel to D1, its own reviewer):** recipes for at least 100 Indian dishes, Hindi names, aliases and the popularity list (R23). It ships a cross-check report listing each dish's kcal against CoFID or FNDDS where one exists, with its deviation.
- **D2 Food UI:** the old D1 UI items plus R14–R20.
- **D3 Body:** the old D2.
- **D4 Barcode and photo:** the old D3.

**R2. The design-system move is wrong in scope as written.** Fix §1:
- `ui/kit/Surfaces.kt` imports `app.klabs.kinetry.ui.glyph.PoseGlyph` and `GlyphMotion`. So **`ui/glyph/PoseGlyph.kt` moves too.** Its only dependencies are `:core` and theme, so `:core:designsystem` must depend on `:core`.
- Kit files use 17 `R.string` references across 12 ids, among them `common_on`, `common_off`, `common_increase`, `common_decrease`, `common_back`, `player_more`, `player_less`, `search_short` and `library_search_clear`. Move each of those strings, **in both `values/` and `values-hi/`**, into `core/designsystem/src/main/res` under the same names. With non-transitive R classes, any `:app` file that uses them must import `app.klabs.kinetry.designsystem.R`.
- "Pixel-identical" can't be checked today: `roborazzi.test.record=true` always records and never compares. Add `tools/screens/compare.py`, which diffs the PNGs on `ci-screens-main` against those on `ci-screens-wip-diet` and fails on any differing pixel. Run it once by hand as the D0 gate.
- Is the move worth it now? Yes, but only as D0 on its own, merged before any diet code. Package names stay the same, so about 40 importing files are untouched and only the R imports change. No other branches are open, so conflict risk is low. The alternative, an interface that `:feature:diet` calls into `:app` through, would mean duplicating `EnergyArc`/`NutrientBar` or passing composable lambdas for every kit piece. That is worse.

**R3. NetGuard under Robolectric.** Every existing Robolectric test, including the screenshot classes, will now start `KinetryApplication`:
- Robolectric downloads its android-all jars through `java.net.URL`, and the factory is once per JVM across sandboxes. Add to `KinetryApplication.attachBaseContext`: `if (Build.FINGERPRINT == "robolectric") return` before `NetGuard.install()`.
- `PackDownloader` reads the guard state through an injected `() -> NetGuard.State`, so its tests run without the factory.
- `NetGuardOkHttpTest` keeps its own forked test task.

**R4. Pack compatibility must not use versionCode.** `versionCode = 1` for every build (app/build.gradle.kts; CI never changes it), so `"minApp": 7` would block every build. Replace `minApp` with:
- `"compat": <int>`, compared with `BuildConfig.DIET_DATA_COMPAT`;
- per pack, `"roomSchemaVersion"` and `"roomIdentityHash"`.

The app installs only a pack whose identity hash equals the hash compiled into its own Room `@Database`. Otherwise Room's open-time check throws on an older app.

**R5. Installed-pack state must come from disk, not from backed-up DataStore.** `data_extraction_rules.xml` sends `file/datastore/` to cloud backup, but the packs live in `no_backup`. On a restored phone the app would believe the packs are installed.
- Keep the installed-pack records in `noBackupFilesDir/diet/packs/installed.json`, written atomically next to the files.
- At start, an entry counts only if its file exists with the recorded size.
- Remove "installed pack ids/versions/sha256" from `DietSettings`.

**R6. Cloud backup and "nothing leaves the app".**
- `diet.db` holds weight, waist and intake. `noTargetsReason` encodes a pregnancy or health-condition answer, and the health-condition box sits beside the eating-disorder box. Under the current rules (`<include domain="database" path="."/>`) all of it would go to Google Drive.
- Change: store `noTargetsReason` in `noBackupFilesDir/diet/safety.json`, never in `diet.db`. If it's missing after a restore, setup asks the optional question again.
- Exclude `diet.db` from `<cloud-backup>` and from `backup_rules.xml`, and keep it in `<device-transfer>`.
- Add owner open item 7: "Allow the food diary in Google cloud backup? (default: no; phone-to-phone transfer only)".

**R7. No network before the first Download tap.** §7 fetches the manifest whenever the Food tab opens, so the app's first-ever network request would happen without any user action.
- Until a pack has been downloaded once, use the bundled manifest only.
- The data card copy becomes: "Download food data · 6.1 MB from GitHub. Nothing is uploaded. After this, Kinetry checks GitHub for updates when you open Food (at most once a day)."
- When the phone is on a metered network and Wi-Fi only is on, add a text button "Use mobile data this time". It enqueues with `CONNECTED` for this one download.

### Data, vision and search

**R8. The vision artifact will expire.** GitHub workflow artifacts are kept for at most 90 days, so a monthly `food-data.yml` run would lose the model.
- `food-vision.yml` publishes `food-vision-v<M>.bin` parts as their own release `vision-v<M>` (`--prerelease --latest=false`).
- `tools/diet/sources.lock.json` pins the URL and SHA-256.
- Split the dish-text matrix and ids out of the container into `food-vision-index-v<N>.bin`. At about 0.15–1.5 MB, it ships in each data release and is tied to `modelVersion`. Adding a dish then never re-downloads the 23 MB model.

**R9. The parity gate must run through MediaPipe.**
- In `food-vision.yml`, load the converted file with `mediapipe.tasks.python.vision.ImageEmbedder`, the same C++ graph as on Android, and require cosine ≥ 0.98 against PyTorch on the 32 images.
- The metadata normalisation must match the wrapper: input is 0–1, so the metadata is mean `[0,0,0]` and std `[255,255,255]`. The wrapper bakes in the CLIP mean/std.
- If `ImageEmbedder` refuses the model, stop and report. Adding the LiteRT runtime (+1–3 MB per ABI) needs its own size review.
- Install torch from the CPU wheel index (`https://download.pytorch.org/whl/cpu`, hashes from that index). Otherwise PyPI pulls about 2.5 GB of CUDA wheels onto a 14 GB runner.

**R10. Hindi text normalisation.** FTS4 `simple` keeps Devanagari words whole, but keyboards and sources disagree on code points: ड़ can be U+095C or U+0921 U+093C, and मूँग/मूंग differ in candrabindu vs anusvara.
- Add `HindiFold` in `:core`: NFC, remove nukta U+093C, U+0901→U+0902, strip ZWJ/ZWNJ.
- Add an FTS column `nameHiFold`. Fold queries the same way.
- Extend `FoodSearchHindiTest`: "तड़का" typed with U+095C and with U+0921+U+093C both match दाल तड़का; "मूंग" matches "मूँग दाल".

**R11. Read-only packs: DAOs are suspend-only.**
- Room's `InvalidationTracker` creates TEMP triggers when a `Flow`, `LiveData` or `PagingSource` observes a table. `PRAGMA query_only = 1` (set in `onOpen`) is expected to reject that (verify).
- Rule: `FoodPackDatabase`/`BarcodePackDatabase` DAOs expose only `suspend` functions.
- `FoodPackOpenTest` calls every pack DAO method after `onOpen`.

**R12. Data model fixes (§6.1).**
- `food_log`: add `kcal100 REAL?, protein100 REAL?, carbs100 REAL?, fat100 REAL?, fibre100 REAL?, oilGPer100g REAL?, gramsPerUnit REAL?`. Editing grams, unit, size or oil level recomputes from these. Without them, an oil-level change can't be recomputed once the pack is gone, and a gram-ratio rescale gets oil wrong.
- `diet_profile`: add `goalStartedEpochDay INT`. "Ignore the first 7 days after starting a deficit" needs it.
- `Recent`: add `WHERE foodRef IS NOT NULL`. Otherwise every quick add collapses into one null row.

**R13. A time-aware EMA.** The app's own copy says "once or twice a week is plenty". With α = 0.095 applied per weigh-in, the trend then lags by about 10 weeks.
- On each weigh-in, use `α_eff = 1 − (1 − α)^Δdays`, where Δdays is the number of days since the previous weigh-in.
- Each recompute moves the target by at most ±150 kcal, with one recompute per Food-tab open after ≥ 7 days.
- Add `TrendTest` vectors: daily vs twice-weekly weigh-ins of the same underlying line give trends within 0.2 kg after 6 weeks.

**R23. Search quality: curate, rank and name.** Without this, "rice" returns dozens of US entries named "Rice, white, long-grain, regular, cooked".
- Cap the base pack at **≤ 4,000 foods** through the selection lists.
- Define `popularity` from `data/diet/popularity.toml`: kin dishes and about 300 curated Indian staples get 100–1000, everything else 0.
- Add `data/diet/display_names.toml` to rewrite USDA names.
- Hindi names become required for curated staples, not only `kin:` foods. Acceptance: "चावल" and "rice" both put cooked rice in the top 3.
- `dietTag` is set only for kin foods and curated staples. Others are `UNKNOWN` and show no annotation, because a wrong VEG tag breaks trust.

### UX

**R14. The bottom bar doesn't fit five labels at the current cap.** Measured with `res/font/instrument_sans.ttf` at wght 600 and 15sp: "Progress" is 63.4dp at 1.0× and 82.4dp at 1.3×. Five items on 360dp leave 68dp per label (72 − 4 padding), so at the existing 1.3× cap the word breaks mid-word.
- In `KtBottomBar`, set `val cap = if (items.size >= 5) min(1f, 1.05f / fontScale) else …`.
- Update the comment "Four labels share 360dp".
- Add `BottomBarLabelTest` at 360dp: in English and Hindi, at 1.0, 1.3 and 1.6×, no label breaks inside a word.
- Hindi labels: खाना for Food (short), and keep प्लान.

**R15. GlassRow doesn't fit.** Ten glasses at 48dp each is 480dp. The card's content width on a 360dp phone is about 288dp (360 − 2×20 margin − 2×16 padding).
- Spec: two rows of 5 with ≥ 8dp gaps.
- Tapping glass k sets the count to k. Tapping the last filled glass sets k − 1.
- TalkBack gets one adjustable node, "5 of 10 glasses", with increase and decrease actions.

**R16. Leaks in the hide-numbers modes.**
- **Hide weight** also hides the BMI number (BMI plus height gives weight) and shows the range words only. The weigh-in entry becomes a numeric field that starts empty, never shows the previous value, and never shows the saved value afterwards. The `TickRuler` readout would reveal both.
- **Hide calories** covers search rows, the serving sheet, slot headers, entry rows, photo chips, the Today card and the targets card.
- Acceptance (D2): with Hide calories on, no diet screenshot contains "kcal" or "किलो कैलोरी". This is a test over the screenshot text tree.

**R17. Logging speed is a measured goal.**
- After **Add**, search stays open on the same slot with the snackbar "Added 2 roti · Undo".
- Recent and Favourite rows get a trailing 48dp **+** that adds the default portion in one tap.
- Roti-type units show quantity chips **1 · 2 · 3 · 4** before the stepper.
- Acceptance (UI test): "2 roti + 1 katori dal to Lunch: ≤ 5 taps from Recent, ≤ 7 taps with typing."

**R18. Empty states (exact copy; one glyph vignette plus one action each, as in design.md):**
- Log, empty day, each slot: row text "Nothing logged" in `inkMuted`, plus the slot's **Add**.
- Search before the pack: "Food data isn't downloaded yet. You can still quick add." **Download · 6.1 MB** and **Quick add**.
- Recent: "Foods you log show up here." Favourites: "Tap the star on a food to keep it here." My foods: "Foods you add yourself show up here." **Add my food**.
- Body without waist: "Add your waist to see your waist-to-height ratio." **Measure**.
- Weight with < 2 weigh-ins: "Your trend line starts after two weigh-ins."
- Downloads with nothing installed: "No food data on this phone yet." **Download**.

**R19. Opt-out at the first open, and a quieter Today.**
- The intro gets a third text button, **Not for me · hide Food tab**, which sets `showFoodTab = false` and returns to Today with the snackbar "Food tab hidden. Turn it on in Settings → Diet."
- The **Food today** card appears only after setup or diary mode has been chosen, not merely because the tab is on.

**R20. No bar without a target.** Carbs and fat have no target, so they are text rows (`CARBS 180 G`), not `NutrientBar`s. A bar reads as a goal.

### Licences, honesty, owner items

**R21. Add to §12 Open items:**
- "7. TinyCLIP weights are MIT, but they were trained on LAION-400M (web-scraped). LAION withdrew it in Dec 2023 after the CSAM-link findings, and LAION describes its datasets as for research. Accept this before D4 ships the model, or skip photo suggestions." (Renumber R6's item.)
- privacy-policy.md and data-safety.md: add the sentence "Kinetry blocks these connections" and the answer "No data collected" **only after real-phone check 26 has passed and is logged**. Until then the drafts carry the Diagnostics (MediaPipe) disclosure.

**R22. Data release lifecycle (§8.1 step 7):**
- Create `data-current` once with `gh release create data-current --prerelease --latest=false`.
- Add a comment to `debug-build.yml` and `release-build.yml`: "never delete `data-*` or `vision-*` releases".
- Note in §7: if GitHub changes its asset redirect host, downloads fail closed until an app update. The jsDelivr mirror (open item 2) is the only fallback.

---

## Should-changes

- **S1. Don't nest modules.** Name them `:designsystem` and `:net` (top level) instead of nesting Android libraries under the Kotlin/JVM `:core` project. `core/build.gradle.kts` and its shared `src/test/.../testing` source dir make nesting confusing. Update `check_net_usage.py` paths to match.
- **S2. Pack integrity beyond HTTPS.**
  - Sign `manifest.json` with ECDSA P-256 (`SHA256withECDSA`, available on API 28 with no library). The private key goes in an Actions secret and the public key in `:core:net`.
  - Run `PRAGMA quick_check` on the unpacked DB before the swap.
  - On API 30 and up, run `PRAGMA trusted_schema = OFF`.
  - Why: crafted FTS3/4 databases have a memory-corruption history (Magellan, 2018), and data bypasses Play review.
- **S3. Keep discipline colours for disciplines.** Nutrient bars that reuse discipline hues (protein = Strength cobalt, fat = Cardio magenta) dilute the rule in design.md B1/B2. Use `ink` with the four patterns instead (solid, hatch, stripes, dots). No new tokens are needed.
- **S4. Avoid countdown framing.** Change the arc centre from `≈650 KCAL LEFT` to `≈1,450` with `OF ≈2,100 KCAL`. This is gentler for disordered eating and matches the Today card text.
- **S5. More in setup.** Step 2 adds diet preference (Veg · Egg · Non-veg · Any) and BMI cut-offs, with the Asian set as default when the device region is IN, not the language. If weight is skipped, Step 3 offers only Just track, with the line "Add your weight later to get targets."
- **S6. Offer the pack download in setup.** At the end of Step 3, show the size and the GitHub line, so search works on the first **Add food**.
- **S7. Make the low body fat note reachable.** Navy already sends men under 5% to "please re-measure", so the 5% note can never show. Use BN's 14% (women) / 6% (men).
- **S8. Search rows.** Use 72dp rows. Show the source annotation only for non-Kinetry sources. Five text items don't fit in 64dp at 1.0×.
- **S9. Custom foods per serving without grams.** Add `basis TEXT PER_100G|PER_SERVING` and make `servingG` nullable. Many Indian packs show per-pack values only.
- **S10. Saved plates.** Move "Save as plate" (thali) from D3's "if time allows" into D2 (BN §5.1): one tap logs 2 roti + dal + sabzi + curd.
- **S11. Hide body fat** also hides the body-fat clause of the "Higher body fat at a typical weight" insight. The waist-based wording stays.
- **S12. Check 26 additions:**
  - `adb logcat` shows no repeating MediaPipe upload exceptions;
  - 10-minute battery use is within 2% of release-6 on the same phone (blocked uploads may retry).
- **S13. Tooling.** Check the current name of `ai-edge-torch` (it may be published as `litert-torch`) and pin it. Measure int8 vs fp16 latency on the low-end phone in check 29 (XNNPACK's dynamic-range int8 path varies by TFLite version).
- **S14. Size gate baseline.** Store `tools/size/baseline-arm64.txt` (bundletool `get-size total` of the release-6 AAB) and pin the bundletool jar by SHA-256.
- **S15. Drop CNF from v1.** It mostly duplicates SR Legacy, and our portions table already covers household measures. That's one licence line and one parser fewer.
- **S16. jsDelivr mirror.** Recommend the owner turns the mirror on for the food packs only (small). It removes the single-host risk in R22.

## What passes as is
- The five network layers and their tests, keeping `JobInfoSchedulerService`, and making OkHttp the only client.
- The ODbL pack separation and its attribution text.
- The USDA/CoFID licence handling and the IFCT/INDB exclusion.
- ZXing core rather than ML Kit or zxing-cpp.
- The safety section (age gate, no-targets reasons, floors, gentle flags, Tele-MANAS, banned words). The body card wording and the one-time "skinny fat" line.
- Photo beta honesty: off by default, "Accuracy not yet measured", never logs without a tap, no bitmap on disk.
- The nutrient copy in `food_log`, the separate `diet.db`, and packs kept out of backup.
