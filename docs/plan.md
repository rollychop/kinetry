# Kinetry v1 plan

Kinetry (say "kin-EH-tree", kinetic + geometry) is an offline Android app for strength, yoga, mobility and cardio, with a camera form coach that runs fully on the phone. The name is a suggestion: the web search found no app or brand using it, but a Play Console, domain and trademark check is still needed before launch.

- Package id `in.klabs.kinetry`, Kotlin namespace `app.klabs.kinetry`, publisher Kitewise.
- Kotlin + Jetpack Compose, minSdk 28 (MediaPipe needs it), target/compile SDK 36.
- No account, no sign-in, no network. The manifest removes `INTERNET`, so nothing (camera frames, logs, MediaPipe usage metrics) can leave the phone.

## Features (v1)

1. **Library**: 202 exercises (77 strength, 24 cardio, 63 yoga, 38 mobility; 51 added in the missing-workouts pass, see missing-workouts.md) with steps, cues, common mistakes, modifications, safety line and a pose glyph (stick figure drawn in code from joint angles; no photos). Search, discipline chips, filters (equipment, body region, level, camera-supported).
2. **Plans**: 22 built-in plans from beginner to intermediate (bodyweight, barbell linear, upper/lower, dumbbell home, HIIT, walk-to-jog, core, gym starter, glutes and legs, upper body dumbbell, core builder, cardio mix, morning flow, beginner yoga, desk mobility, post-run, hips and lower back, bedtime, balance, full-body mobility, yoga flow 20, breath and calm). Start a plan on chosen days; custom plan builder.
3. **Workout player + logger**: sets, weight (kg/lb with plate increment), reps or hold time, rest timer with -15/+15/skip and an ongoing notification, interval timer for cardio, breathing guide for yoga, finish summary with PRs.
4. **Progress**: history calendar, per-lift e1RM, weekly volume, minutes per discipline, camera form trend, PR list, each chart with one plain sentence and a table view.
5. **Camera coach** for squat, push-up, lunge, plank, glute bridge, jumping jack and 8 yoga poses (mountain, tree, warrior II, chair, downward dog, cobra, triangle, goddess): live skeleton, rep count or hold timer, one plain cue at a time, framing/visibility meter, voice cues (Android TextToSpeech, offline) and haptics so the user needn't look at the screen, end summary saved to the log.
6. **Settings**: units, plate increment, default rest, haptics, voice cues, camera options, theme (system/light/dark), reduce motion, language (English, Hindi), export/import/delete data, licences, privacy.
7. **More apps** screen linking Quilt Tally and Lumber Tally on Play (store intent, no network needed).
8. **Safety**: a first-run and About note: "Kinetry gives general exercise guidance, not medical advice. Check with a doctor or physio before starting if you have an injury or health condition. Stop if you feel pain, dizziness or shortness of breath." No medical claims anywhere.
9. **Optional later (v1.1)**: Health Connect write of finished sessions (needs its own Play declaration).

## Screens

Today · Library · Exercise detail · Workout player (strength / hold / interval variants) · Finish summary · Camera setup + coach + summary · Progress · Plans · Plan detail · Plan builder · Settings · About/licences · More apps · First run (welcome + 3 steps). Layouts, colours, type, motion and accessibility rules are in [design.md](design.md).

## Design direction

"Annotated Motion": a coach's annotated movement diagram. Warm paper (light) or graphite (dark), hairline construction lines, angle arcs, monospaced measurements (`KNEE 92°`), one vermilion accent. Bricolage Grotesque numerals, Instrument Sans body, JetBrains Mono annotations (all SIL OFL). Disciplines have a colour, a marker shape and a chart pattern, so colour is never the only signal. No photos, gradients, streak flames, confetti or guilt copy. Full rules and the critic's instant-fail list: [design.md](design.md).

## Architecture

- `:core` (pure Kotlin/JVM, unit-tested on any machine): content model and JSON parsing, plan scheduling, e1RM and progression rules, PR detection, pose math (joint angles, One Euro filter, visibility gating, side selection), rep counters (hysteresis state machines), hold timers, form rules and cue priority/debounce, pose-glyph forward kinematics.
- `:app` (Android): Compose UI, Room database (sessions, sets, plans, camera results), DataStore settings, CameraX + MediaPipe Pose Landmarker lite (LIVE_STREAM), TextToSpeech, haptics, notifications.
- Content ships as JSON in `app/src/main/assets/content/`, written in our own words from the research in `/docs`. Hindi UI strings in `values-hi`; exercise text is English in v1, with per-locale content files (`content/<lang>/`) supported by the loader.

### Data model (Room)

- `WorkoutSession(id, startedAt, endedAt, planId?, planDay?, title, feel?, notes?)`
- `LoggedSet(id, sessionId, exerciseId, order, setIndex, weightKg?, reps?, holdSec?, durationSec?, rpe?, completedAt, source = manual|camera)`
- `CameraResult(id, setId, exerciseId, reps, flaggedReps, topCue?, angleTraceJson)`
- `CustomPlan(id, name, weeks, daysJson)` and `SessionDraft` (the workout in progress as the player's state JSON, so a closed app can resume it).
- The active plan (`planId, startDate, trainingDays bitmask`) stays in DataStore with the other settings: it is one small value read at start-up with them, and keeping it there avoids a second source of truth. Custom plans are referred to as `custom-<id>`.
- Settings in DataStore.

## Pose checking

MediaPipe Pose Landmarker lite (`pose_landmarker_lite.task`, Apache 2.0, bundled, SHA-256 `59929e1d…d574a`), 33 landmarks. Angles from 2D image coordinates, smoothed with a One Euro filter, gated on landmark visibility, using the side nearer the camera. Reps counted by a hysteresis state machine per exercise; holds timed while the pose stays inside its targets. One cue at a time, safety first, then depth, then tempo, with a 400 ms persistence and 1.5 s minimum display. Thresholds are starting values from `research-pose.md` and need tuning on real reps. What a single 2D camera cannot judge (e.g. push-up elbow flare) is not checked.

The camera coach (M3) runs CameraX (preview + RGBA analysis at about 640×480, keep-only-latest) into MediaPipe in LIVE_STREAM mode on one worker thread: frames are rotated upright, never mirrored, dropped while a detection runs, and every coach update, the summary included, happens on that thread; the screen gets at most 30 states a second plus every rep, no-rep and cue as an event. Landmarks are mirrored only for drawing the front camera. Voice cues use Android's offline TextToSpeech (flush, never queued; English voice and words when the phone has no voice for the app's language).

### Real-phone checks

Frame rate on a low-end phone, battery over 10 minutes, threshold tuning on real reps, front/back mirroring, TTS voices present and no network traffic, among others: see [real-phone-tests.md](real-phone-tests.md).

## Milestones

Each milestone is done only after it passes the code reviewer, the UI/UX critic (screenshots of every screen in light, dark and 1.6x text) and the tester, and CI is green. Each one ends with a debug APK prerelease and fresh README screenshots.

- **M0 Foundation**: repo, plan, licences, build, CI, theme tokens, fonts, design kit, app shell with bottom bar.
- **M1 Library and plans**: `:core` content + glyphs, Today, Library, Exercise detail, Plans, Plan detail, Settings, First run, More apps.
- **M2 Training log**: Room, workout player (all variants), rest timer + notification, finish summary, Progress screen, plan builder, export/import.
- **M3 Camera coach**: CameraX + MediaPipe, rep counters, holds, cues, voice, haptics, summary, permission flow.
- **M4 Polish and release prep**: Hindi strings, accessibility pass, performance on low-end phones, privacy policy, store listing and Data safety drafts, real-phone test list.

## Roles in the build loop

Implementer · code reviewer (against this plan and design.md) · UI/UX critic (strict, from screenshots, design.md B10 instant fails) · tester (unit tests, pose logic with synthetic landmark data, screenshot tests). Findings are fixed before the next milestone.
