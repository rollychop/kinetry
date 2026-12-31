# Kinetry

Strength, yoga, mobility and cardio in one Android app that works offline, with a camera form coach that runs fully on the phone. Built by Kitewise.

> Name is a suggestion (no existing app or brand found under it); check Play Console, domain and trademark before launch.

## Status

| Milestone | State |
|---|---|
| M0 Foundation: plan, licences, build, CI | done (reviewed) |
| M1 Library and plans | done (reviewed) |
| M2 Training log and progress | done (reviewed) |
| M3 Camera coach | done (reviewed); thresholds still need real-phone tuning |
| M4 Polish, Hindi, release drafts | Hindi in; privacy, listing, Data safety and release drafts written; real-phone tests not run yet |

Debug APKs: see [Releases](../../releases) (prereleases named "Debug build N"). Nothing is on Play yet.

## Features

- **Library**: 202 exercises (77 strength, 63 yoga, 38 mobility, 24 cardio, including breathing practices and sun salutations) with steps, cues, common mistakes, easier and harder versions, and a stick-figure diagram drawn in code. Search and filters.
- **Plans**: 22 built-in plans, beginner to intermediate, on the days you pick; a plan builder for your own.
- **Workout player**: sets with weight (kg/lb), reps or hold time; rest timer with -15/+15/skip and a notification countdown; interval timer for cardio; breathing guide for yoga; finish summary with personal records.
- **Progress**: history calendar, estimated one-rep max per lift, weekly volume, minutes per discipline, camera form trend and PRs; every chart has a one-line summary and a table view.
- **Camera form coach**: squat, lunge (also jump lunge), push-up, glute bridge, jumping jack and plank; single-leg RDL, crunch, reverse crunch, leg raise, V-up, donkey kick, front raise, sumo squat, side lunge and side-lying leg raise; plus 11 yoga poses (mountain, tree, warrior II, chair, triangle, goddess, downward dog, cobra, thunderbolt, reverse tabletop, raised leg). Live skeleton, rep count or hold timer, one plain cue at a time, framing meter, spoken cues and haptics. On-device MediaPipe Pose Landmarker lite.
- **Sound & voice**: our own cue sounds (one musical key, about 68 KB, made by `tools/sounds/gen_sounds.py`) for the 3-2-1, go, rest end, set done, side switch, halfway and finish, plus breath tones in Guided mode; one cue scheduler keeps sounds, voice and haptics from ever overlapping, ducks music once per burst, and stays silent during calls.
- **Spoken yoga timer**: holds are talked through in English or Hindi on the phone's own offline voice (pose name and length, halfway, 10 seconds left, switch sides, release and the next pose, breath words in Guided), timed by the same cue scheduler so no line talks over a tick; each line shows as a caption; falls back to English or to tones when the phone has no voice.
- **Form videos (optional, off by default)**: add your own YouTube link to any exercise; it opens in your browser, as a sheet over the app where the browser supports it (or the YouTube app), never inside Kinetry, and Kinetry keeps only the video's ID.
- **Settings and data**: units, timers, sound & voice, haptics, theme, reduce motion, English or Hindi, export (JSON/CSV), import, delete all, licences, safety note, More apps.
- **Private**: no account, no ads, no analytics. The only internet use is downloading free food data from GitHub when you tap Download; workouts and camera images stay on your phone.

## Screens

Light and dark theme for each screen, from the screenshot tests in CI. The camera coach, barcode scan and hands-free screen are always dark, so their light and dark pictures are the same.

| Screen | Light | Dark |
|---|---|---|
| **Today**<br>Today's session from your plan, with a camera check one tap away. | <img src="docs/screens/today-light.png" width="200" alt="Today, light theme"> | <img src="docs/screens/today-dark.png" width="200" alt="Today, dark theme"> |
| **Library**<br>202 exercises with search, discipline chips and filters. | <img src="docs/screens/library-light.png" width="200" alt="Library, light theme"> | <img src="docs/screens/library-dark.png" width="200" alt="Library, dark theme"> |
| **Exercise detail**<br>Steps, cues, mistakes and the stick-figure diagram. | <img src="docs/screens/exercise-detail-light.png" width="200" alt="Exercise detail, light theme"> | <img src="docs/screens/exercise-detail-dark.png" width="200" alt="Exercise detail, dark theme"> |
| **3D human**<br>A lit 3D person on 17 exercises (squats, lunges, push-ups, planks, curls and raises, walk and jog); the body follows your finger all the way round, full screen to zoom. The Kinetry mark is printed on both bodies' tops. Body files (about 1.5 MB with the moves, then about 1 MB for Muscles) download by themselves after the first app open, no tap (the body can be changed on the 3D card); the 17 moves are download files too, so new exercises can come without an app update once the content signing key is set, and update by themselves from the app's GitHub releases, only what changed (Settings → 3D view: Automatic 3D downloads, Wi-Fi only off by default). **Muscles** mode: muscles and bones under see-through skin, the move's main muscles in orange and helpers in light peach, tap a muscle to name it; illustrative, not measured. Muscles: Écorché, CC BY-SA 4.0, based on BodyParts3D © DBCLS (CC BY 4.0) and Z-Anatomy (CC BY-SA 4.0), modified; never inside the app. | <img src="docs/screens/3d-human-light.png" width="200" alt="3D human, light theme"> | <img src="docs/screens/3d-human-dark.png" width="200" alt="3D human, dark theme"> |
| **Form video**<br>Your own YouTube link, opened in your browser or the YouTube app (off by default). | <img src="docs/screens/form-video-light.png" width="200" alt="Form video, light theme"> | <img src="docs/screens/form-video-dark.png" width="200" alt="Form video, dark theme"> |
| **Plans**<br>22 built-in plans and your own. | <img src="docs/screens/plans-light.png" width="200" alt="Plans, light theme"> | <img src="docs/screens/plans-dark.png" width="200" alt="Plans, dark theme"> |
| **Plan detail**<br>Weeks, days and exercises before you start a plan. | <img src="docs/screens/plan-detail-light.png" width="200" alt="Plan detail, light theme"> | <img src="docs/screens/plan-detail-dark.png" width="200" alt="Plan detail, dark theme"> |
| **Workout player**<br>Logging weight and reps for a set. | <img src="docs/screens/player-light.png" width="200" alt="Workout player, light theme"> | <img src="docs/screens/player-dark.png" width="200" alt="Workout player, dark theme"> |
| **Rest timer**<br>Countdown with -15, +15 and skip. | <img src="docs/screens/rest-light.png" width="200" alt="Rest timer, light theme"> | <img src="docs/screens/rest-dark.png" width="200" alt="Rest timer, dark theme"> |
| **Hold**<br>Timed hold for yoga and mobility. | <img src="docs/screens/hold-light.png" width="200" alt="Hold, light theme"> | <img src="docs/screens/hold-dark.png" width="200" alt="Hold, dark theme"> |
| **Spoken yoga timer**<br>Pose, hold time and breath cues read aloud, with captions. | <img src="docs/screens/spoken-hold-light.png" width="200" alt="Spoken yoga timer, light theme"> | <img src="docs/screens/spoken-hold-dark.png" width="200" alt="Spoken yoga timer, dark theme"> |
| **Hands-free**<br>Double-tap anywhere when a set is done; the voice and breath sound guide the rest. Always dark. | <img src="docs/screens/hands-free-light.png" width="200" alt="Hands-free screen"> | <img src="docs/screens/hands-free-dark.png" width="200" alt="Hands-free screen"> |
| **Breath guide**<br>A breath sound to follow in holds: recorded Real breath (CC0), Air, Air + tone or Bell, at 4·6, 4·4, 5·5 or your own pace. | <img src="docs/screens/breath-guide-light.png" width="200" alt="Breath guide, light theme"> | <img src="docs/screens/breath-guide-dark.png" width="200" alt="Breath guide, dark theme"> |
| **Interval**<br>Work and rest rounds for cardio. | <img src="docs/screens/interval-light.png" width="200" alt="Interval, light theme"> | <img src="docs/screens/interval-dark.png" width="200" alt="Interval, dark theme"> |
| **Finish**<br>Session summary with personal records. | <img src="docs/screens/finish-light.png" width="200" alt="Finish, light theme"> | <img src="docs/screens/finish-dark.png" width="200" alt="Finish, dark theme"> |
| **Progress**<br>Calendar, lift and volume charts, each with a one-line summary. | <img src="docs/screens/progress-light.png" width="200" alt="Progress, light theme"> | <img src="docs/screens/progress-dark.png" width="200" alt="Progress, dark theme"> |
| **Session**<br>One past session, set by set. | <img src="docs/screens/session-light.png" width="200" alt="Session, light theme"> | <img src="docs/screens/session-dark.png" width="200" alt="Session, dark theme"> |
| **Plan builder**<br>Build your own plan day by day. | <img src="docs/screens/plan-builder-light.png" width="200" alt="Plan builder, light theme"> | <img src="docs/screens/plan-builder-dark.png" width="200" alt="Plan builder, dark theme"> |
| **Settings**<br>Units, timers, voice, haptics, theme, language and data. | <img src="docs/screens/settings-light.png" width="200" alt="Settings, light theme"> | <img src="docs/screens/settings-dark.png" width="200" alt="Settings, dark theme"> |
| **Food log**<br>Calories and protein as estimates, meal by meal. | <img src="docs/screens/food-log-light.png" width="200" alt="Food log, light theme"> | <img src="docs/screens/food-log-dark.png" width="200" alt="Food log, dark theme"> |
| **Barcode scan**<br>Read on the phone and looked up offline; type the number instead if you like. Always dark. | <img src="docs/screens/barcode-scan-light.png" width="200" alt="Barcode scan"> | <img src="docs/screens/barcode-scan-dark.png" width="200" alt="Barcode scan"> |
| **Photo suggestions (Beta)**<br>Off by default. A photo of your plate is looked at on the phone, never saved or sent; you pick the dish and portion. Always dark. | <img src="docs/screens/photo-suggestions-light.png" width="200" alt="Photo suggestions"> | <img src="docs/screens/photo-suggestions-dark.png" width="200" alt="Photo suggestions"> |
| **Body**<br>Waist-to-height, BMI and body fat estimates with gentle notes. | <img src="docs/screens/body-light.png" width="200" alt="Body, light theme"> | <img src="docs/screens/body-dark.png" width="200" alt="Body, dark theme"> |
| **Camera setup**<br>Where to put the phone, before the coach starts. | <img src="docs/screens/camera-setup-light.png" width="200" alt="Camera setup, light theme"> | <img src="docs/screens/camera-setup-dark.png" width="200" alt="Camera setup, dark theme"> |
| **Camera coach**<br>Live skeleton and rep count. | <img src="docs/screens/camera-live-light.png" width="200" alt="Camera coach, light theme"> | <img src="docs/screens/camera-live-dark.png" width="200" alt="Camera coach, dark theme"> |
| **Camera cue**<br>A flagged rep with one plain cue. | <img src="docs/screens/camera-fault-light.png" width="200" alt="Camera cue, light theme"> | <img src="docs/screens/camera-fault-dark.png" width="200" alt="Camera cue, dark theme"> |
| **Camera hold**<br>A yoga pose timed while you hold it. | <img src="docs/screens/camera-hold-light.png" width="200" alt="Camera hold, light theme"> | <img src="docs/screens/camera-hold-dark.png" width="200" alt="Camera hold, dark theme"> |
| **Camera summary**<br>Reps, flagged reps and the main cue, saved to the log. | <img src="docs/screens/camera-summary-light.png" width="200" alt="Camera summary, light theme"> | <img src="docs/screens/camera-summary-dark.png" width="200" alt="Camera summary, dark theme"> |
| **First run**<br>Welcome and the safety note. | <img src="docs/screens/first-run-light.png" width="200" alt="First run, light theme"> | <img src="docs/screens/first-run-dark.png" width="200" alt="First run, dark theme"> |

## What was tested and what wasn't

**Tested on the build machine and in CI**
- About 800 unit tests: `:core` (content, plans, e1RM and PRs, export/import, pose maths, rep counters, hold timers, cue rules, glyphs) and `:app` (Room and migrations, player and coach view models, camera save, voice and haptics), run on every push.
- The camera pipeline with synthetic landmarks fed through the app's real frame path.
- Robolectric screenshots of every screen in light, dark, large text and Hindi, reviewed by the UI critic each milestone.
- CI fails if the merged manifest gains `INTERNET`, and builds the R8-shrunk release APK.

**Not tested yet (needs a real phone)**
- Frame rate, battery and heat on low-end and mid-range phones.
- Rep and form thresholds on real people: they are starting values from research, not tuned.
- Real camera mirroring, rotation and framing, TTS voices (English and Hindi), TalkBack, haptics.
- Zero network traffic measured on a device (the manifest check is in CI; traffic is not).
- A Play-signed release build. A native-speaker read of the Hindi text.

The full list is in [real-phone-tests.md](docs/real-phone-tests.md).

## Docs

- [Plan](docs/plan.md) · [Design spec](docs/design.md) · [Content notes](docs/content.md)
- [Pose research](docs/research-pose.md) · [Research sources](docs/research-sources.md) · [Third-party licences](THIRD_PARTY_LICENSES.md)
- [Real-phone checks](docs/real-phone-tests.md)
- Release drafts (not published): [Privacy policy](docs/privacy-policy.md) · [Store listing](docs/store-listing.md) · [Data safety, content rating, Health apps](docs/data-safety.md) · [Release checklist](docs/release-checklist.md)

## Build

- Android Studio, JDK 17+. `./gradlew :app:assembleDebug`.
- Modules: `:app`; `:core` (pure Kotlin: content, plans, pose maths, coaches); `:core:designsystem` (Android library: theme, UI kit, pose glyph, fonts and their strings; packages `app.klabs.kinetry.ui.*`, R class `app.klabs.kinetry.designsystem.R`).
- `:core` (pure Kotlin) tests without the Android SDK: `gradle -p tools/core-test test`.
- Screenshot check: on `wip/` branches CI compares each screenshot with `ci-screens-main` (`tools/screens/compare.py`). It fails on any changed pixel for `wip/d0*` and `wip/refactor-*` branches and only reports otherwise.
- CI (GitHub Actions) runs unit tests, builds the debug APK, takes screenshots and publishes a prerelease on every push to `main`.

## Privacy

No account, no ads, no analytics. The app works offline; the internet is used only to download free food data from GitHub when you tap Download, and nothing you log is uploaded. Camera frames are processed on the phone and never stored or sent by Kinetry. Until real-phone check 26 passes, the [privacy policy draft](docs/privacy-policy.md) treats MediaPipe's usage statistics (never camera images) as possibly sent to Google. The training log stays on the phone; Android's own backup may copy it to your Google account if device backup is on. See the [privacy policy draft](docs/privacy-policy.md).

## Safety

Kinetry gives general exercise guidance, not medical advice. Check with a doctor or physio before starting if you have an injury or health condition, and stop if you feel pain, dizziness or shortness of breath.
