# UI/UX critique: Milestone 3, camera form coach (branch wip/m3)

**Verdict: FAIL.** There are 0 blockers, 7 majors and 12 minors.

**Scope.** I viewed all 32 screenshots in `screens/m3/` and read these files:
- `ui/camera/CoachScreen.kt`, `SkeletonOverlay.kt`, `CoachSummary.kt`, `CameraGate.kt`, `CameraCoachRoute.kt`
- `camera/CueSpeaker.kt`, `camera/CoachPipeline.kt`
- `ui/CueText.kt`, `ui/screens/ExerciseDetailScreen.kt` (`cameraChecks`)
- `res/values*/strings*.xml`
- `assets/content/exercises.json` and `assets/content/hi/cues.json`

I checked everything against design.md B2, B3, B7, B8, B9 and B10.

**Test I applied.** Picture a user propped 2 m from a typical 420 ppi phone, mid-squat. A 20/20 eye resolves letters about 2.9 mm tall at that distance, and comfortable reading needs roughly 2–3× that.

## B10 instant-fail check

| Rule | Result |
|---|---|
| More than one live cue | **Pass.** Exactly one cue card, and setup shows one framing line. |
| More than one accent per region | **Pass in portrait.** See the ruling below. Landscape is at risk (M4). |
| Colour as the only status signal | **Pass.** Paused uses dashes, 40% numeral and `PAUSED`. Flagged joints use ring + diamond + text. Chart uses hatch + label. |
| Generic ring instead of angle-arc | **Pass.** The countdown uses a 300° arc. |
| Text under 12sp | **Pass.** |
| Motion under reduced motion | **Pass.** The bump, shake, flash rule and cross-fades are all gated on `Kt.reduceMotion`. |
| Roboto, photos, confetti, guilt copy | **Pass.** |

### Ruling on the "two diamonds" the builder admitted

In 52b, 52d and the Hindi 52b there are two vermilion marks:
- the joint's ring with its diamond, mid-frame;
- the 14dp diamond on the cue card, about 170dp lower.

They are in different regions, and the shared shape is what ties the cue to the joint. So this is **not** a B10 instant fail in portrait.

It does break B1's "one vermilion mark shows the user where to look". When a rep lands during a fault, the vermilion flash rule under the count makes it three marks. That is logged as minor m1. In landscape the two marks collapse into one region (M4).

## What works (keep it)

- **Rep count.** The 120sp condensed numeral is about 11 mm tall on the phone, easily read at 2 m. The `/ 10` at 60% is a good hierarchy.
- **States.** Paused (52c) reads instantly: dashed skeleton, 40% numeral, `PAUSED` pill, and a cue that names the problem. No-rep (52d) is excellent: `NO REP · DEPTH` replaces the `REPS` pill, with the shake and the REJECT haptic.
- **Countdown.** The countdown (51b) is unmissable.
- **Cue card.** It never disappears, and "Looks good" at 70% keeps the layout still.
- **Haptics match B7.** TICK on 3-2-1, CONFIRM on start and on each rep, REJECT on a no-rep, and TICK on a cue only when voice is off.
- **Summary.** The insight sentence ("6 of 8 attempts reached the target depth.") is the right Gentler-Streak tone, and hatch + `SHALLOW` makes flagged bars legible in greyscale.
- **Permission explainer.** It is honest and calm ("Frames are read on this phone, never stored or sent. Kinetry has no internet permission."), it does not ask on first run, and it offers "Log manually instead" everywhere.

## Blockers

None.

## Majors

### M1. The one live cue is too small to read from 2 m

**Where:** 52, 52b, 52d, 53, 54 · `CoachScreen.kt` `CueCard` uses `Kt.type.cue` (24sp).

24sp gives a cap height of about 2.7 mm on a 420 ppi phone. That is at or below the 20/20 limit at 2 m, so users with average or corrected eyesight won't read "Chest up" mid-rep. The count above it is about 4× larger, yet the cue is the reason the screen exists. The card is 76dp+ tall and mostly empty.

**Fix:**
- Add a camera-only style `cueXL`: Instrument Sans 700 at wdth 85, 44sp, line height 48, `TextAutoSize` 30–44sp, max 2 lines.
- Use it in `CueCard` and in the framing line of `SetupCard`.
- Amend design.md B3 with the computed size rationale.

### M2. Live pose cues are sentences, not 2–4-word imperatives

**Where:** 55c shows "Bend your lifted knee more and bring the foot higher." · `assets/content/exercises.json` `cueIfLow` / `cueIfHigh`, `hi/cues.json`.

55 of 84 target cues have more than 4 words; the longest has 11 ("Push the floor away and reach your chest toward your legs."). Several contain semicolons ("Ease up; your front knee is bending too far."). They are shown live through `CueText.of` and are also spoken by TTS (B9.11 makes voice text equal on-screen text). An 11-word utterance arrives after the moment has passed, and on screen it wraps to 3 lines at 24sp. This breaks B8 ("2–4 word imperative").

**Fix:**
- Add `cueShortIfLow` / `cueShortIfHigh` (2–4 words, no punctuation) for live display and voice, for example "Knee higher", "Lean over front leg", "Ease the front knee".
- Keep the long form for the summary's "Most frequent cue" and the Exercise detail Cues tab.
- Translate the short forms in `hi/cues.json`.
- Add a content test asserting at most 4 words and at most 24 characters.

### M3. The framing meter reads as a phone-signal icon and contradicts the paused state

**Where:** all live screens; 51 shows "3/5"; 52c shows "5/5" next to "Need more light" · `CoachScreen.kt` `FramingMeter`, `strings_cues.xml` `framing_*`.

**Problems:**
1. Five bars of rising height are the universal cellular-signal glyph. In an app whose pitch is "no internet permission", top-right signal bars send exactly the wrong message.
2. The visible text is a bare `3/5`. The meaningful `"%d/5 in view"` / `In frame` string is only in the contentDescription.
3. While paused for low confidence (52c) the meter shows a full 5/5, so the meter and the hint disagree.
4. Hints don't name the problem. B8 asks for "Step back: feet not visible", but the app says "Step back".

**Fix:**
- Redraw the meter as 5 equal-height segments stacked vertically, a body ruler from head to feet, so the missing segment shows *which* part is out (for example, the bottom segment hollow means feet).
- Label it in mono: `IN FRAME` / `FEET OUT` / `LOW LIGHT`.
- Drive the segments from per-region confidence, not only presence.
- Change the framing strings to "Step back: feet not visible", "Step back: head not visible", "Turn side-on", "More light needed", with Hindi equivalents.

### M4. Landscape covers the lower body and risks two accent marks in one region

**Where:** 57 · `CoachScreen.kt`, landscape `Row` at `BottomCenter`.

In landscape, the single bottom row (End, cue card, controls) takes the bottom ~25% of a 412dp-tall view. In 57 the knee, its angle arc and the shin are under the cue card, and the `KNEE 104°` pill sits on the card's top edge. For a squat, the knee is the joint being judged. When a depth fault fires, the vermilion knee ring will sit under the scrim within about 100dp of the card's vermilion diamond. That is B10's "more than one accent element in the same region", and no screenshot covers it.

**Fix:**
- In landscape, use a trailing side rail about 280dp wide: count at top, cue card in the middle, End, flip and voice stacked at the bottom.
- Keep the bottom edge and the person's column clear.
- Clamp the angle pill so it stays out of chrome bounds (pass the chrome rects to `drawKeyAngle`).
- Add the screenshots `57b-coach-landscape-fault` and `57c-coach-landscape-big-text`.

### M5. The Hindi permission screen lists the camera checks in English

**Where:** 09-camera-permission-hindi shows "Go a bit lower" under "बॉडीवेट स्क्वाट में यह क्या जाँचता है" · `ExerciseDetailScreen.kt` `cameraChecks()` returns `CueKey.text` and raw `cueIfLow/High`, bypassing `CueText`.

The same bug will show on the Exercise detail Cues tab in Hindi.

**Fix:**
- Make `cameraChecks` return `Cue`s or keys.
- Render them through `cueText.of(...)` (string resources for `CueKey`, `poseCues` for targets).
- Add a Hindi screenshot test that fails if any visible text on the screen is in Latin script, apart from digits and units.

### M6. At 1.6× the summary chart loses all values, and its scale reads inverted

**Where:** 55 vs 55-big-text, and 55-hindi · `CoachSummary.kt` `RepChart` (`showAngles`).

**Problems:**
1. At 1.6× `showAngles` is false, so 8 bars have no numbers at all. Only "SHALLOW" survives. That breaks B9.3 (no lost critical text).
2. Even at 1.0× the mapping is counter-intuitive. `86°` is a tall bar *above* a line labelled `TARGET 100°`, while `121°` is short. A user reading numbers thinks "86 is less than 100, so it missed".
3. Rotated Devanagari ("कम गहरा" turned 90°) is close to unreadable.
4. There are no rep numbers on the x-axis.

**Fix:**
- Relabel the line `TARGET ≤100°` and add a mono `DEEPER ↑` axis tag at top-left.
- Put rep numbers (`1 2 3 …`) under the bars and the angle only on flagged bars, or for every bar when it fits.
- At font scale 1.3× or above, switch to a compact table (`REP 3 · 121° · SHALLOW`) instead of dropping labels.
- Never rotate the label. Use the short upright form (`SHALLOW` / `कम`) above the bar, or a footnote marker (`a`, `b`) explained under the chart.

### M7. Setup doesn't show clearly where to stand or which way to face

**Where:** 09 diagram, 51, 51b · `CameraGate.kt` `SetupDiagram`, `R.string.camera_setup_step2`, `CoachScreen.kt` `Ghost`.

**Problems:**
1. The explainer diagram is a side elevation with the figure drawn in profile, toes pointing away from the phone. Read literally, it says "face away from the camera", which is the opposite of "side-on".
2. Step 2 is hard-coded "Stand side-on…", but front-view coaches (tree pose, jumping jack) then say "facing you" in the live setup card. So the explainer and the live screen contradict each other.
3. The live ghost is 42% white with 3dp strokes on a busy real background, and it is drawn in the top 50% of the frame. Its feet float mid-screen instead of marking where the user's feet must land, which is above the cue card.
4. The live screen never says which side (left or right) may face the phone.

**Fix:**
- Replace the diagram with a top-down floor plan: phone icon, a `≈ 2 m` dimension line, and two footprints with an arrow showing the facing direction parallel to the phone.
- Take step 2 from `placementText(spec)`.
- Draw the ghost at 60% with 4dp strokes, scaled to the safe frame (head at about 10%, feet just above the cue card's top edge), with a hairline floor tick at the feet.
- Add "Either side to the phone" to `coach_setup_side`.

## Minors

### m1. Second vermilion diamond on the cue card

**Where:** 52b, 52d · `CueCard`.

Per B1, make the card's diamond white, as a 14dp outline, so the only vermilion on screen is on the body. The shape still pairs the cue with the joint.

### m2. Flagged joint is hard to pick out at 2 m

**Where:** 52b, 52d · `drawFlag`.

The ring is 15dp radius with a 3dp stroke, and the 7dp-half diamond (14dp across, about 2.2 mm) is below acuity at 2 m. In greyscale, `#FF6A3D` versus a white bone differs only by size.

**Fix:** radius 22dp, 4dp stroke plus a 2dp white inner hairline (a double ring reads without hue), and a 10dp-half diamond.

### m3. The angle pill doesn't match the cue and jumps sides

**Where:** 52b, 54 vs 54b · `drawKeyAngle`.

With the cue "Chest up", the pill still reads `KNEE 94°`, so the annotation and the cue point at different things. The pill also flips from the left of the knee (54) to the right (54b) as the bisector changes.

**Fix:** during a fault, show the angle that drives the cue (for example `TORSO 52°`) at the flagged joint. Add hysteresis so the pill only changes side after the bisector has flipped for more than 500 ms.

### m4. The skeleton shows through the chrome scrims

**Where:** 51 (dashed bones cross the chip, the cue card and the flip button), 51b-big, 57.

The scrim is `#B8000000` (72%). Bones behind the cue text reduce legibility.

**Fix:** either clip the overlay to exclude chrome rects, or raise the card scrim to 88%.

### m5. Skeleton and numeral legibility are only tested on flat graphite

**Where:** all screens.

Every screenshot uses `FakePreview` graphite. Real users have white walls and busy rooms, and a 40% halo under white 4dp strokes will wash out on a white wall.

**Fix:** add `FakePreview(bright)` and `FakePreview(busy)` screenshots. If the strokes fail there, propose a 60% halo in a B8 amendment.

### m6. Countdown arc steps instead of draining, and setup text overflows at 1.6×

**Where:** 51b · `Countdown`.

The arc jumps 300→200→100° per digit instead of draining. At 1.6× (51b-big) the setup card grows to cover the user's feet, and the privacy chip wraps to 2 lines.

**Fix:** drain the arc linearly each second, like the rest timer. During the countdown, hide the placement line and keep only "Hold still, starting…". Shorten the chip to `ON-DEVICE ONLY` when it would wrap.

### m7. Hold has no visible progress toward its goal; "Switch sides" has no countdown

**Where:** 53, 54, 54b · `HoldCount`.

The goal exists only as 12sp mono `GOAL 0:30`. In 54b the timer reads 0:31 on `RIGHT SIDE` with "Switch sides" showing, but there is no countdown to the second side (B9.9).

**Fix:** add a 240° angle-arc (or tick ruler) under the timer that fills to the goal using `dataSpring`. Show `LEFT SIDE NEXT · 3` during the switch window. Make the side dots 14dp.

### m8. The performance overlay collides with the `REPS` pill

**Where:** 52e · `PerfTag` uses a fixed `padding(top = 140.dp)`.

**Fix:** place it below the count column, or at `BottomStart` above End.

### m9. Summary terms don't match the live screen

**Where:** 55, 55-hindi · `coach_flagged`.

The summary says `FLAGGED`, but these are attempts that were *not counted*. Hindi already says "नहीं गिने", and the live screen says `NO REP`.

**Fix:** use `NO REP` in the stat and legend (`6 COUNTED · 2 NO REP`).

### m10. Hindi copy fixes

- `दायाँ हिस्सा` (54-hindi) means "right part". Use `दाईं तरफ़` or `दायाँ पैर`.
- Section headers fall back from mono caps to small Devanagari that looks about 12sp. Bump Hindi `annotation` to 13sp with no tracking.

### m11. Permission screen polish

**Where:** 09, 09b · `CameraGate.kt`.

- The check rows use the same 1dp rounded border as outlined buttons, so they look tappable. Render them as a plain list with the camera vector and a hairline divider.
- The privacy sentence appears twice (the body text and the card). Drop it from the body.
- On the denied screen, label the button "Open settings" when Android won't prompt again.

### m12. Voice and accessibility

- **English voice fallback.** When the phone has no Hindi voice, the app speaks English while the screen shows Hindi, which deviates from B9.11. The note appears only on the setup card. Add an `EN` badge on the voice toggle during live as well.
- **Double audio with TalkBack.** `CueCard` puts `liveRegion` on the text inside `Crossfade`, and TTS speaks the same cue. TalkBack users will hear the cue twice, possibly more during the 150 ms overlap. Move `liveRegion` to the card container keyed on the words, and skip the live region while TTS is on.
- **Error screen background.** `CoachErrorScreen` uses pure `Color.Black`. B1/B2 say graphite: use `#121211`, and add a top bar with back.

## Top 3 changes

1. **Make the cue readable and short** (M1 + M2): a 44sp camera cue style, plus 2–4-word live and voice cue strings with a test that enforces them.
2. **Rebuild the framing meter and setup guidance** (M3 + M7):
   - a vertical body-ruler meter driven by confidence;
   - hints that name the missing part;
   - a top-down placement diagram;
   - a ghost scaled to the safe frame;
   - placement text taken from the exercise's view.
3. **Fix landscape and 1.6× layouts** (M4 + M6): a side rail in landscape that keeps the lower body and flagged joints clear of chrome, and a summary chart that relabels its scale and switches to a table at large text. Add the Hindi checks (M5) to the same pass, and add landscape-fault, bright-preview and Hindi-permission screenshots to prove each fix.
