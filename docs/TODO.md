# What's left

**How to mark done:** each item is a checkbox. When you fix one, tick it (`- [x]`) in the same commit or PR as the fix and add the commit link after it, e.g. `- [x] X4 ... (abc1234)`.


State on 21 Dec 2026: main builds green, debug APK on prerelease `debug-64`. Review notes from every round are in [docs/reviews/](reviews/).

## Must do before release
- [ ] **Real-phone tests.** Nothing has run on a phone yet. Work through [real-phone-tests.md](real-phone-tests.md): camera FPS and battery on a low-end phone, rep thresholds (lunge and jumping jack at 15 fps), rotation and front/back mirroring, TTS voices (Hindi voice may be missing), notifications and rest alarm, zero network traffic.
- [ ] **Replace the test signing key.** The repo is public, so `app/upload-test.jks` (password `kinetry-test`) is public too: NEVER use it for Play. Make a real upload key, keep it out of git, pass it to `release-build.yml` from repository secrets, and delete the test key. Never commit real keys or secrets to this repo.
- [ ] **Your release steps** in [release-checklist.md](release-checklist.md): name and trademark check for "Kinetry", Play Console app, upload key and `KT_*` secrets, release workflow (none yet), host the privacy policy, store assets, pricing, Health apps declaration.
- [ ] **Drafts to check:** [privacy-policy.md](privacy-policy.md), [store-listing.md](store-listing.md), [data-safety.md](data-safety.md). Confirm whether Android Auto Backup must be declared.
- [ ] **Hindi content** (`app/src/main/assets/content/hi/`): needs a read by a native speaker.

## Diet module, D1 (branch `wip/d1`, see [diet-plan.md](diet-plan.md) §7, §8.3)
- [ ] **Real-phone check 26** (no traffic but downloads). Until it passes, the privacy policy and Data safety drafts keep the MediaPipe Diagnostics disclosure.
- [ ] **Owner choice:** data updates ship with app updates (pinned hashes, no signing key). Add manifest signing later if packs should update without an app update.
- [x] **Size gate:** (fix round 1, this branch: `tools/size/check_size.py` in the debug build fails when the release APK or AAB grows more than 1.5 MB over release-6, `tools/size/baseline.json`; an APK/AAB check, not bundletool's per-device size) the base-download gate (≤ 1.5 MB over release-6). **Changed in D3 fix round 1:** each change may add at most **600 KB** over the latest `release-N` on main (the workflow reads its sizes from the GitHub API; committed fallback release-9), with a hard cap of **3 MB** over release-6. Raising either needs the lead's sign-off. **Fixed after the M-V/M-Y merge:** the gate skips drafts and any release made from the same commit, so on main it compares with the previous release-N instead of the build's own release (+0).
- [ ] **Owner choice: recipe licence.** Recipes and computed dish values are "© Kitewise, all rights reserved" until you choose a licence (diet-plan.md §12 item 5). **data-v1 carried a CC BY 4.0 note for recipes — owner to decide whether to delete it** (its ATTRIBUTION.txt says CC BY 4.0, and copies already taken keep that licence; the app pins data-v2 since fix round 1, which says all rights reserved). Don't delete data-v1 without that decision.
- [ ] **Food data review:** `tools/diet-data/matches.toml` (9 manual picks), proxies for khoya (whole milk powder, reads high) and jaggery (brown sugar), atta mapped to soft whole-grain wheat flour; USDA/CoFID foods have no Hindi names yet.

## Diet module, D2 (branch `wip/d2`, see [diet-plan.md](diet-plan.md) §2, §3, §11 D2)
- [ ] **Hindi read-through** of the diet strings (`feature/diet/src/main/res/values-hi/strings.xml`) and the unit words (कटोरी, बड़ा चम्मच…).
- [ ] **Slot renames** (Settings → Diet → Meals): Early tea and Late night can be shown; renaming slots is not built yet.
- [ ] **Data card copy:** v1 has no remote manifest (pinned hashes), so the card says new food data comes with app updates instead of "checks GitHub once a day" (R7 copy). Restore that line if manifest signing comes back.
- [x] **Gentle flags** (§3.4) and "target edited below the floor twice" come with D3, with the weigh-in trend. (wip/d3: `core/diet/GentleFlags.kt`, `target_edit` table)
- [ ] **Real phone:** setup, logging speed and the Food tab at 1.6× and in Hindi (labels fitted by measurement, §4.3).
- [x] **In-app updates (Play In-App Updates):** soft prompt, forced after N days (owner said 14, maybe 7) — research → critic → build (branch `wip/updates`, docs/release-checklist.md §3b). Research: [research-more/in-app-updates.md](research-more/in-app-updates.md); YouTube, sounds and spoken yoga timer: [research-more/media-sound-voice.md](research-more/media-sound-voice.md).

## In-app updates (branch `wip/updates`, see [release-checklist.md](release-checklist.md) §3b)
- [ ] **Real phone:** checks 36–39 in [real-phone-tests.md](real-phone-tests.md) (internal app sharing, internal track priority and staleness, no sockets, GitHub check).
- [ ] **Owner choice:** Data safety answer for Play's update check ([data-safety.md](data-safety.md) "In-app updates", To confirm).
- [ ] **Optional:** `PLAY_SERVICE_ACCOUNT_JSON` secret for the internal-track upload with priority; pin `r0adkll/upload-google-play` to a commit first.
- [ ] **Hindi read-through** of the update strings (`update_*`, `forced_*`, `github_*`, `whats_new_*`).
- [ ] **Food photo camera (D3):** hold `ActiveSessionGuard.Holder.DIET_CAMERA` on its screen when it lands.

## Diet module, D3 (branch `wip/d3`, see [diet-plan.md](diet-plan.md) §2.8, §5, §11 D3)
- [ ] **Owner: Allow writing weight to Health Connect? (built, off).** Diet-plan §10 keeps weight out of Health Connect in v1, so fix round 1 turned it off: `HealthConnectMapping.WEIGHT_WRITES = false`, no WRITE_WEIGHT permission in the manifest, no Settings row, no writes. To turn it on: set the flag, add the permission back (manifest and `tools/net/check_merged_manifest.py`), restore the Settings → Food and body row, and update the Health Connect rationale text (EN + HI), [privacy-policy.md](privacy-policy.md) and [data-safety.md](data-safety.md). Also then: delete Kinetry's records on Delete diet data and Replace import (review #5).
- [ ] **Real phone:** a week of weigh-ins (twice a week) and the trend chart; Measure with a tape (waist, neck, hip) and the figure guide; the Body tab at 1.6× and in Hindi.
- [ ] **Hindi read-through** of the new `body_*` strings (fix round 1 took the critic's wording for कमर-लंबाई अनुपात, संभावित, पर्याप्त प्रोटीन, शरीर की संरचना, नज़दीकी 50).
- [x] **Owner choice (decided by the review):** adaptive TDEE keeps its factor on a goal change and resets to the formula on an activity change, learning again from that day (fix round 1).
- [ ] **Owner choice:** with a health-condition answer the Body tab shows no BMI, waist or body fat verdicts at all (like pregnancy). The UI critic suggested an opt-in "Show body estimates" for that case; not built.
- [ ] **D3 code minors** (reviews d3-code-review.md Recheck 1): R1 `AdaptiveTdee` averages intake over the whole window, not from `startDay`; R2 a Replace import with a missing/invalid profile clears the user's profile (keep the current one); R3 Targets → "Use my body fat estimate" still shows for a re-measure or > 90-day-old estimate (gate like `bodyFatForBmr` or say why); R4 after a > 14-day gap a typo gets no outlier question; R5 `resetAdaptive` kdoc says "after today" but `learnFrom` includes the day.
- [ ] **D3 UI minors** (reviews d3-ui-critique.md Recheck 1): U1 "WEIGH-IN (KG)" wraps while "TREND (KG)" doesn't at 1.0× (shot 79); U2 waist-only "Higher body fat at a typical weight" card under a low-body-fat note reads as a contradiction (65r; use a waist title); U3 re-measure state still shows "≈3% · likely 2–8%" (65s; show no number); U4 owner: should the health-condition answer turn Hide weight on by default? (65m); U5 big text: "0.5" scale label touches its caption (+4dp); U6 "66.9" value plate touches the trend line at a steep kink (65n).
## Diet module, D4 (D4a merged to main; see [diet-plan.md](diet-plan.md) §2.6, §2.7, §9, §11 D4)
D4 is split: **D4a barcode** is built on `wip/d4`; **D4b photo suggestions (beta)** is not started (too heavy for the same pass: it needs a model conversion pipeline in CI and its own release).
- [x] **D4a barcode scan** (this branch): ZXing core 3.5.3 (Apache-2.0, 1D readers only) on CameraX YUV frames, read twice before it counts, turned upright and also read across the box; offline lookup in diet.db (your own foods first) then the India barcode pack (Open Food Facts, ODbL, attribution on the serving sheet), every spelling of the number (`Gtin.candidates`); Not found → Add as my food with the barcode saved; Type the number with the GS1 check digit; barcode data downloaded only on a tap (scan screen or Downloads), its own Remove; camera explainer and Open settings after "don't ask again"; EN + HI.
- [ ] **D4a real phone:** checks 49–52 in [real-phone-tests.md](real-phone-tests.md) (≤ 2 s on the low-end phone is the acceptance).
- [ ] **D4a choice to confirm (owner):** the user's own food saved with a barcode wins over the pack's product (their correction); the plan said pack first. diet-plan.md §9.5 now says own foods first and notes this item.
- [x] **D4a review fix round 1** (reviews/d4a-code-review.md, d4a-ui-critique.md, d4a-tests.md): same pack not reopened after Add/Dismiss until out of view 1 s; band read straight from the camera buffer (no full-frame copy, one binarizer, 80 lines, across pass every other frame, ~0.7 ms and ~77 KB per miss frame on the JVM); band = the on-screen guide box, which no longer moves between states; reading paused while typing and re-checked before a hand-over; late reads after close dropped; double read survives interleaved misreads; typed UPC-E accepted and found both ways; Not found looked up again when the data arrives; typed-number error with icon, red edge and TalkBack; keyboard action looks up; "Community data"; pinned panel buttons at 1.6× text; Downloads "Check for updates" under both packs.
- [ ] **D4a leftovers (not D4):** the serving ruler runs 50–450 g even for a 25 g serving (shared D2 component: let the range follow the serving); Hindi macro short form "का" for carbs reads as "of" (add to the Hindi read-through, same in D2 67); at 1.6× text the kit's KtButton drops the camera icon from Allow camera (kit behaviour, intended); 14-digit numbers stay accepted when typed while the copy says 8, 12 or 13 (packs never print 14).
- [x] **D4a recheck 1 should-fix and nits** (merge commit): camera denial saved from the last result (an expired "Only this time" grant or a revoke in Settings shows Allow, not Open settings; check 51 updated); `typingOpen` cleared on a typed look-up; band bytes cleared on the analysis thread.
- [ ] **D4a recheck 1 UI minors** ([UI critique](reviews/d4a-ui-critique.md) Recheck 1): M1 Not found (80d, 80e, 80r) "Saved with this barcode, so the next scan finds it." sits under the title and can read as already saved: move it under Add as my food, or say "Add it as your food and the next scan finds it." (HI to match); M2 Found sheet at 1.6× (80k, 80l): meal chips cut by the pinned totals' hairline on first open, add a short fade at that edge (shared D2 sheet); M3 80r: more gap after the WAITING line to group the download pair apart from Scan again.
- [ ] **D4b photo suggestions (beta)**, not started. Scope, in order:
  1. `.github/workflows/food-vision.yml` (manual): TinyCLIP ResNet-19M image tower (MIT; checkpoint URL + SHA-256 pinned) → `litert-torch`/`ai-edge-torch` (check the current PyPI name) with CLIP mean/std baked in, int8 dynamic-range weights (`ai-edge-quantizer`), MediaPipe metadata (mean 0, std 255); **parity gate through `mediapipe.tasks.python.vision.ImageEmbedder`** (cosine ≥ 0.98 int8) on 32 synthetic images; ≤ 25 MB; CPU torch wheels. Publishes `vision-v1` (prerelease, not latest) in ≤ 19 MB parts; URLs + SHA-256 into `tools/diet-data/sources.lock.json` and pinned in the app like `DataPins`. If `ImageEmbedder` refuses the model, stop and ask (LiteRT runtime is +1–3 MB per ABI: owner's yes).
  2. `vision-index` job: text tower embeds `data/diet/vision/dishes.toml` (3–5 prompts per dish, every dish in the base pack) + 20 non-food prompts → `food-vision-index-vN.bin` (float16) in the next data release.
  3. App: `core/diet/VisionScoring.kt` (cosine, softmax T = 0.01, kNN blend 0.6/0.4 after ≥ 3 memories, non-food margin 0.02) with `VisionScoringTest` on synthetic vectors; `FoodEmbedder` (MediaPipe `ImageEmbedder`, opened on the photo screen, closed on leave); `diet_vision.db` (`photo_memory`, 2,000 cap, model version filter) + Forget my food photos; Settings → Photo suggestions (beta), **off by default**, "Accuracy not yet measured; you always choose", Wi-Fi only; model downloaded only after its own Download tap (test on the WorkManager queue: switch off = no model work); photo screen (always dark, `PHOTO STAYS ON THIS PHONE`, `BETA`), top suggestions with "≈ estimate" labels, S · M · L, "Not here? Search", non-food line, **never logs without Add**; bitmap kept in memory only and released after the embedding (test); hidden for under-18 kcal and Hide calories like every kcal figure; LAION-400M training-data note on the Licences screen and in THIRD_PARTY_LICENSES (TinyCLIP MIT); privacy-policy "Food photos"; EN + HI; screenshots; real-phone checks (20 home meals top-5 rate; int8 vs fp16 embedding time < 400 ms on the low-end phone; PCAPdroid zero connections during photos).
  4. Owner can still say "skip photo suggestions" (diet-plan.md §12 item 4); then only the Licences note and this item go.

## Open code findings (from [final-code-recheck.md](reviews/final-code-recheck.md))
The final code recheck found 1 major, now fixed on main (`CameraCoachRoute`: exit only claimed once the screen is resumed). No recheck has been run since that fix. Minors left:
- [x] **Squat (should fix):** (this branch: hip must return within 0.1 leg length at the end of a lifted-foot rep; both knees bent needs 3 frames in a row) stepping down from a box ~25 cm or higher could count as a rep; add an end-of-rep hip-return check. "Both knees bent" can be set by one noisy frame. See [squat-voice-review.md](reviews/squat-voice-review.md).
- [x] (this branch: the default engine is used; Google's only when the default has no voice for the language; the row says so when there is no speech settings screen) **Rep voice (should fix):** the app always uses Google's speech engine when installed, ignoring the engine picked in phone settings; and the Voice row does nothing on phones with no speech settings screen.
- [x] **Review fixes for `wip/fix-squat`** (d0ef77d) (works on a real phone; review says changes needed, see [fix-squat-review.md](reviews/fix-squat-review.md)). Before merging:
  1. HIGH, `Coach.kt:173`: the "gate only before the set" change sits in the base `RepCoach`, so push-up, glute bridge and jumping jack lose their start gates too. Make it opt-in (`gateOnlyAtSetup = true` for squat, maybe lunge) and add a push-up regression test.
  2. MEDIUM, `RepCoaches.kt:118`: the deep-knee exception in `windowValid` lets high-knee marching or step-ups count. Also require the hip to drop (~0.25 leg length) or both knees to bend.
  3. MEDIUM, `RepCoaches.kt:104-110`: `windowMin` uses the raw knee angle while the counter uses the smoothed one. Track the minimum from the smoothed value.
- [x] (this branch: counts on the more bent knee, each knee held through dropouts, front leg voted per rep, hip-drop check when the far ankle is hidden; needs a real-phone check) **Split squat reps not counted on a real phone,** same symptom as squat. Re-evaluate the split squat / lunge coach with the same approach as `wip/fix-squat` (setup-only gate, near leg, smoothing, hold last angle), counted per leg, with tests at the real-phone knee range.
- [x] **Squat reps not counted on a real phone (side view).** (d0ef77d) At the bottom (knee 56–94°) the cue flips to "Get into position" and the counter stays 0. Fix prompt:
  > In `core/.../coach` (squat coach, `RepCounter`, ready gate in `CoachThresholds`): check the start-position gate only before the first rep, not during a rep; use the leg nearer the camera (higher visibility) and keep it for the set; smooth the knee angle (One Euro); count a rep going below 100° then back above 160° with hysteresis; during short visibility dropouts hold the last good angle instead of resetting; add unit tests with a side-view squat whose far leg is hidden and knee reaches 56–94°, at 15 and 30 fps. Keep the other coaches' tests green.
- [x] (this branch: End waits up to 600 ms for the detection in flight) **X2:** a pose result that arrives after End is dropped (`camera/` pipeline). Low impact.
- [x] (this branch: matched by entry key; a mismatch shows "Camera set not logged") **X3:** a camera set handed back to the player is matched by exercise only, not by entry, and a mismatch is dropped with no message (`PlayerRoute` decode).
- [x] (this branch: the old detector is closed on the coach thread before a new one is made) **X4:** Retry after a detector error can create a second landmarker and leak the first. Close the old one on the coach executor before creating a new one.
- [x] (this branch: padded rows are packed into a reused buffer and bitmap) **X5:** `ImageProxy.toBitmap()` still allocates every frame on phones with padded rows (`PoseAnalyzer`).
- [x] Nits N8, N9, N14 in [int-code-recheck.md](reviews/int-code-recheck.md), e.g. a restored backup never asks for the notification permission on the new phone. (this branch: "asked" is also marked in `no_backup/`; import and Delete all await the settings write; a too-large import says so; the rest alarm follows Rest over and clock changes)

## Open UI findings (from [ui-final-recheck.md](reviews/ui-final-recheck.md), 14 minors, no majors)
- [x] Camera: the angle pill shows `KNEE` while the cue is about the chest; show the angle behind the current cue. (merged to main)
- [x] Camera: during setup the skeleton shows through the scrims of the controls and framing meter. (this branch: clipped out of the chrome bands)
- [x] Camera landscape: the side rail can cover the person if they stand right of centre. (this branch: the rail moves to the other side)
- [x] Hindi annotations at 13sp (theme-wide). (this branch: `TextStyle.forScript`, used by annotations, chart and glyph labels)
- [x] Glyphs only partly improved: eagle, figure four, open book, seated twist; squat sits low in its hero tile; arms-overhead poses tilt the head back. (this branch: raised arms pass beside the face; a paused or screenshot hero fits its pose)
- [x] The rest are listed in the recheck file. (this branch: first-run plan diagram, last-session sentence, rest dial and feel tiles at 1.6×, shared fixture; 8 and 10 were already fixed; camera minors 1–4 left to the camera stream)

## Not built yet
- [x] **README screenshots.** (done: 40 images in docs/screens from CI run on 8ae52c9) CI makes them on every push (branch `ci-screens-main`); copy the chosen ones into `docs/screens/` with the names the README table uses (`today-light.png` etc.).
- [x] Camera form trend chart on Progress. (merged to main)
- [x] GPU delegate for MediaPipe (CPU only now). (this branch: Settings → Camera coach → Processing; Automatic times the GPU once per phone and falls back to the CPU; needs a real-phone check)
- [x] Health Connect sync (optional, v1.1). (this branch: write-only exercise sessions, off by default; check on a real phone)
- [ ] Cobra pose camera targets need checking on real people (the stick figure can't reach them).

- [x] **Find all missing workouts.** Some exercises he expected aren't in the app. List what's missing from the library (151 exercises) and from the camera coach (squat, push-up, lunge/split squat, glute bridge, jumping jack, plank, 8 yoga poses), then add the most-wanted ones to `tools/build_content.py` content and, where a 2D side or front view can judge them, to the coach. (this branch, `wip/workouts`: 51 exercises and 6 plans added; gap list in [missing-workouts.md](missing-workouts.md))
- [x] (this branch, `wip/new-coaches`: 12 rep moves and 3 yoga holds coached, 37 camera exercises; skipped ones with reasons in missing-workouts.md; needs real-phone checks 23–25) **Camera coach for the new moves.** Candidates a 2D view could judge are listed in [missing-workouts.md](missing-workouts.md#camera-candidates).

## Ideas (owner to say go)
- [ ] **3D skeleton view** (feasible: world landmarks in .krec v2 + Compose Canvas stick figure, ~50 KB; see [research-more/3d-skeleton.md](research-more/3d-skeleton.md)) — owner to say go.

## Last (later, not now)
- [x] **Optional session recording for tuning: motion replays.** (this branch, `wip/replay`: no video, only the calculated pose data. Settings → Camera coach → Save motion replays, off by default, with an explainer; every frame the coach judged is kept as 23 body points, the key angle, hold time and rep/cue events in a compact `.krec` file, under 0.2 MB a minute, in `no_backup/recordings/`, out of backup and the export. Watch it from the camera summary or the session's set as an animated skeleton with a scrubber, rep jumps and 0.5×/1×/2×; save tuning data as CSV or the raw file through the file picker; the core re-run harness replays `.krec` files through the coach. Design: [recording-design.md](reviews/recording-design.md), [critique](reviews/recording-design-critique.md).)
- [ ] **Motion replays, later:** an entry on the exercise page's History tab; Share (FileProvider) besides Save; measure real KB per minute and MediaPipe jitter on a phone ([real-phone-tests.md](real-phone-tests.md)); drop real-phone `.krec` files with an `.expected.json` into `core/src/test/resources/recordings/` as the tuning corpus.
- [ ] RDL camera coach (minor, from [new-coaches-recheck.md](reviews/new-coaches-recheck.md)): if the far hip is hidden too, a two-footed bend could count; one frame with the ankle visible switches the rep to the foot-lift rule.

## Cue sounds (M-S), later
- [ ] **Listening test** (critique M-S §D): real phone speaker and earbuds at 30/60/100 % media volume, with and without music; blind A/B of tick, go and set_done against Kenney's CC0 Interface Sounds. Real-phone tests 27–35.
- [x] (wip/voice-video, M-V) **Voice rate and engine status under Sound & voice → More** (R11): Voice speed 0.7×–1.3× on top of the per-session rates (camera 1.05, yoga 0.95 EN / 0.9 HI, R17), and the phone's voice status (own language, English instead, or none) with a link to the phone's speech settings.
- [ ] **Halfway in Guided holds** (critique M-S #15): the halfway bell takes that cycle's inhale slot (about 9 s with only an exhale); consider putting it on the exhale slot, or skipping it in Guided.
- [x] (done in the M-S merge commit on main: both parameters kept, real-phone sound checks renumbered 27–35, d2's check 26 kept) **Merge with `wip/d2`** (review M-S): keep both `SettingsScreen` parameters, re-check every settings screenshot's scroll index after d2's "Food and body" row, renumber the real-phone tests block that both add from 26.

## Spoken yoga timer (M-V) and form videos (M-Y), later
- [ ] **Real-phone checks 40–48** ([real-phone-tests.md](real-phone-tests.md)): the spoken timer in English and Hindi on Samsung and Google TTS, fallbacks, voice speed, TalkBack, calls, line lengths; form videos on Chrome/Samsung Internet/Firefox/no Custom Tabs browser with PCAPdroid.
- [ ] **Hindi read-through of the voice lines** (critique N6), with the pending Hindi read-through: `voice_yoga_*` in values-hi, the written-out pose names in `SpokenNames` (वीरभद्रासन एक/दो/तीन, सूर्य नमस्कार ए/बी, the CARs).
- [ ] **Dim the screen after 30 s of a voice-guided hold** (R18, "if possible"): the player keeps the screen on but at full brightness.
- [x] **Voice speed sample**: "Play sample" in the Voice speed sheet says "Tree pose. Hold for 30 seconds." at the chosen yoga rate (M-V fix round 1).
- [ ] **One Hindi word for "exercise"** (UI critique M-V #23): the library and pages say एक्सरसाइज़, the player and builder say कसरत; the form-video strings now use कसरत. Pick one app-wide in the Hindi read-through.
- [ ] **Breath words for a whole hold** (UI critique M-V #14): Guided says breathing words for the first 3 cycles, then tones (the copy now says so). An option to keep words for the whole hold could follow real-phone listening.
- [ ] **Form video IDs in the exported log**: they are in Android backup with the settings, not in Export/Import yet.
- [ ] **Curated form videos (N5, phase 2)**: only after each pick is reviewed against the no-medical-claims and safety rules; a pack field in the data manifest.
- [ ] **Voice-video recheck 1 leftovers** (none block; [code review](reviews/mv-my-code-review.md) R1–R4, [UI critique](reviews/mv-my-ui-critique.md) N1–N3):
  - [ ] **R1 Start during a render** (code, low): in Ready no cue is planned, so the measurer can be mid-render when Start is tapped and the opening line waits up to about 1 s. Report not-quiet in `rememberPlayerVoice` while `phase is Ready` on a HOLD, or `tts.stop()` the measurer on `startTimer`; add a real-phone row.
  - [ ] **R2 Load/save race** (code, low): `SpeechMeasurer.load` posts to main later; if the player closes first, `save` writes only this session's lines and drops the older cache. Add a `loaded` flag and skip `save` until set, or merge inside the save thread.
  - [ ] **R3 Dangling KDoc** (code, nit): `core/.../log/Player.kt:241`, "The current hold or block's target…" sits above `DEFAULT_HOLD_SEC`'s KDoc; move it below the const onto `timerTarget`.
  - [ ] **R4 / N3 Disabled Play sample has no reason** (code nit + UI nice): in `VoiceSpeedSheet` show `settings_voice_status_none` under the button when the engine fails.
  - [ ] **N1 Screenshot 36c fixture** (UI nice): shows Warrior I at 0:30 but the caption says "Warrior two. Hold for 1 minute 30 seconds." Give it a 90 s Warrior II hold, or caption "Warrior one. Hold for 30 seconds." plus a separate long-hold shot.
  - [ ] **N2 Screenshot 36e staging** (UI nice): Back squat set 3 of 3 with "Next up: Back squat". Stage at the squat's first set, right after a hold.

## Guided mode G-A (merged to main, [critique](reviews/guided-mode-critique.md) R1–R17)
Built: Auto/Ask/Manual with a saved lead-in time (`Guide.startAt`, held after process death or Home), hands-free Done with sets marked `guided` and listed on the finish sheet, the Air breath sound (`BreathSynth`, one streaming track at the phone's rate, mixed, ducked 8 dB under speech, silence kept open for Bluetooth), Breath guide + Pace, Full's session lines EN/HI, the hands-free screen (Floor/Pocket), earphone buttons (opt-in), the one-time "Try hands-free?" chip. Real-phone checks 57–64 (53–56 kept for the D4b photo Beta).

**Owner decisions** (built with the critic's leanings; say if you want another):
- [ ] **D1 default guide for new users:** built as Standard + Manual with a one-time "Try hands-free?" chip (turns on Full + Auto). Alternative: Full + Auto from the first workout.
- [ ] **D2 bodyweight reps without the camera in Auto:** built as (b): they wait for Done like weighted sets (the app doesn't write reps it didn't see); the tempo count is only a guide. Alternative (a): log the target when the count ends, marked for review.
- [ ] **D3 earphone buttons:** built **off** (opt-in, with the music-conflict line) until check 60 shows how Bluetooth routes on your phones.
- [ ] **D4 G-B screen-off guiding:** not built (needs a `mediaPlayback` foreground service, a Play declaration with your video, a lock-screen card). Critic: wait until G-A is used on real phones.
- [ ] **D5 G-C "Say done":** not built (microphone permission, mic dot, Android 12+ with an installed offline language).
- [ ] **D6 hands-free screen after 20 s:** built **off** by default (Settings → Sound & voice → More).

**Deferred / later:**
- [ ] **G-B screen-off guiding** (only on D4 = go; gate and build list in the critique: session controller out of the ViewModel, `GuideService` mediaPlayback, speech through our own track, MediaStyle notification, manifest gate update, R18 amended).
- [ ] **G-C "Say done"** (only on D5 = go; on-device recognizer only, never `triggerModelDownload`, privacy line from the critique).
- [ ] **Camera sets hand back at the target by themselves** (critique R3); today the coach is unchanged.
- [ ] **Camera dropout → tempo** (research §2.2) needs R3 first.
- [ ] **Measure the guide's lines** like the yoga lines (R13): today they use the estimate; add `GuidePlan.sessionLines` to the measurer queue.
- [ ] **Breath haptic tick** (R11, View `CLOCK_TICK`, screen-on only) and **"Breath cue in long rests"** (research §1.3): options not built.
- [ ] **Hindi read-through** of `voice_guide_*` and the hands-free strings, with the pending one (check 63).
- [ ] **G-A size** (code review F13): +135,088 B APK / +86,733 B AAB vs release-12, over the critique's 60 KB, inside the 600 KB gate; no cheap cut (code + EN/HI strings). Owner or critic to accept.
- [ ] **Previous on earphones** (code review F17): repeats only a line ≤ 5 s old; an older one says nothing instead of re-planning the state's last line.
- [ ] **TalkBack note** "Kinetry will speak the workout; TalkBack still reads buttons" (research §2.5): Full with TalkBack is honoured only when picked (R21); the one-time note isn't shown yet.
- [x] **G-A recheck 1 fixes** (merge commit): R1 the close fade is played out (track drained to the written end, then paused) before release, check 59 line added; N2 Hindi player hero "%d सेकंड में शुरू"; N3 the inhale swell is a fixed ~1.2 s (`BreathSynth.swellOf`), every preset and the 8 s maximum ≥ −12 dB 0.5 s into each phase (test), hash re-pinned 203bb0510e2a0e67.
- [ ] **G-A recheck 1 leftovers** ([code](reviews/ga-code-review.md) R2, [UI](reviews/ga-ui-critique.md) N1): R2 Robolectric Back tests for the hands-free screen (Floor exits, Pocket swallows, picker = Not now), today only check 62; N1 at 1.6× and in Hindi (96, 96b, 96c) the guide strip slices the breath card or Next pose card: give the column bottom padding equal to the strip, or put the strip in the bottom panel.

## Real breath (branch `wip/breath`, [critique](reviews/real-breath-critique.md) items 1–14, B0–B7)
Built: CI pipeline `.github/workflows/breath-sounds.yml` + `tools/sounds/breath/` (pinned CC0 BigSoundBank WAVs by SHA-256, hand-pinned cuts, transient/audibility/A-weighted loudness checks, pinned oggenc 1.4.2-2 `-q 0 --serial 1`, two runs byte-identical, publish only on wip/), 15 shipped takes (162,952 B: 6 nose inhales, 6 nose exhales, 3 exertion exhales, "Deeper") + 18 debug-only candidates, `RealBreath` renderer (sqrt-Hann granular stretch, Catmull-Rom resample, 4-cycle round-robin loop, A-weighted level = Air's), Real breath style (Auto default; Air for a hold whose loop isn't ready, never silence), 12 dB duck, rep exhales on the tempo count (off), "Guide the first minute only" (off), Sound lab (debug), licences row. Real-phone 66–73.

**Owner decisions:**
- [ ] **D-B1 pick takes by ear:** Settings → Developer → Sound lab (debug build) → tick → Copy picks → paste to us. Until then the shipped set is the measured pick (cleanest onset/sustain, no clicks or voicing).
- [ ] **D-B2 Real breath as the default:** built as Auto = Real breath (your ask after release-13). Say if Auto should stay Air until you've picked.
- [ ] **D-B3 Lighter voice (~+145 KB):** no calm lighter CC0 source yet (BigSoundBank's breathless woman is in the Sound lab as a candidate only).
- [ ] **Optionally upload Freesound originals to `breath-src-v1`** (owner): Freesound's API is non-commercial and needs a login, so CI never calls it. If you download R4–R6 originals by hand (logged in), upload them to a `breath-src-v1` prerelease; the pipeline can then pin and cut them (longer takes, smaller stretch).

**Leftovers:**
- [ ] **Stretch range:** BigSoundBank's calm takes are ~1.5 s in / ~2.75 s out, so 4 · 6 needs about ×2.7 / ×2.2 (the critique wanted 0.75–1.8 with 2.5 s and 4.5 s takes). Fitting still prefers the closest take; longer takes need new sources (item above).
- [ ] **Listen WAVs from the real code** (item 14): the Sound lab plays the real renderer on the phone; a JVM dump needs a Vorbis decoder in tests (not added). Delete `research/breathproto/air_current_4_6.ogg` as an A/B reference (stale envelope).
- [ ] **B7 synth upgrade** (formant inhale for Air): optional, after listening.
- [ ] **Camera-triggered rep breath:** deferred until real-phone lag numbers (item 13).

## Review nits after the d2 + sounds merge (none blocks)
- [ ] Q1 (d2 review): `PackManager.foodDbLocked` keeps a retired read-only DB open until the process ends if a file goes unusable without `close`/`remove`. Negligible.
- [ ] Q2 (d2 review): `DietContainer` test base still creates the unused process-wide `diet_settings` DataStore; test DataStore scopes are never cancelled. Test-only.
- [ ] Q3 (d2 review): add one Robolectric test on `KinetryApp`'s bar for the `foodTabShown` mirror (first frame with the Food tab hidden).
- [ ] Q4 (d2 review): `FoodPackDao.search` tier 5 checks only the first typed word; revisit if multi-word qualifiers matter.
- [ ] S4 (M-S review): after a non-call transient focus loss (an assistant), consider no focused cue for about 2 s.
