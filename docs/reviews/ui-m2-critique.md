# Kinetry M2: UI/UX critique (wip/m2)

**Verdict: FAIL.** There are 2 blockers, 12 majors and 22 minors.

Scope:
- All 84 screenshots in `screens/m2/`: light, dark, 1.6× and Hindi. Names below drop `.png`.
- The code under `ui/**`: `player/*`, `kit/Inputs.kt`, `screens/ProgressScreen.kt`, `PlanBuilderScreen.kt`, `PlansScreens.kt`, `ExerciseDetailScreen.kt`, `DataSettings.kt` and `KinetryApp.kt`.
- `docs/design.md` sections B7–B10.
- The open majors in `ui-m1-recheck.md`.

## What works

M2 still looks like one product. The player reads as a draughting sheet, not a gym template:
- **Signature details carry through.** The session tick ruler, the plumb line on the next set, the mono annotations and the ink 240° rest arc with dial ticks are all present. The hand-drawn PR ellipse uses `PathMeasure`, shows "WAS 84.5 KG" and fires a double `CONFIRM`. The breath wave and the "Next pose" card are there too.
- **Logged sets** use the discipline fill plus a check (B9.4). The fill sweeps in over 280ms with emphasizedDecelerate.
- **Charts** use patterns as well as colour: solid, dots and stripes, with marker + swatch legends. Each has a "View as table" toggle and a spoken summary.
- **Data settings** are honest and calm. Delete uses the error outline with the Info icon. Replace and Discard both have a second confirm in code.
- **Motion and accessibility code:**
  - reduced motion is honoured everywhere I checked (rep bump, set sweep, PR draw, breath wave, rest digits);
  - keep-screen-on is set;
  - haptics fire at rest 3-2-1, at rest end, on set logged and on a PR;
  - set rows merge into one spoken node;
  - the rest card announces once and again at 10 s.
- **Dark mode** contrast holds on every M2 screen.
- **No guilt copy.** Missed days are a hairline dot, never red.

The failures are about usability mid-workout, about insight sentences that don't interpret, and about M1 majors that were left open.

---

## Blockers (B10 instant fails)

**1. Two accent pills in one viewport on the empty History tab.**

Screens: 22-detail-history (light, dark, big-text). `ExerciseDetailScreen.kt:207`.

The empty state's **Log it now** (accent, `EmptyState`) sits about 140dp above the sticky accent **Add to next session**. B8 says empty states use the accent only on their single button, and B10 fails more than one competing accent.

**Fix:**
- Remove the action from this empty state (`action = null`). The sticky bar is already the action.
- Alternatively, render it as `KtButtonStyle.Outlined`, which `HistoryTab` already does at `:476`.

**2. The interval block bar shows progress by colour alone.**

Screens: 37-player-interval (light, dark, big). `PlayerParts.kt` `BlockBar`.

- Finished and upcoming work blocks differ only in alpha (`container` 1.0 vs 0.55, `line` 1.0 vs 0.35).
- Finished and upcoming rest blocks are identical (1dp `outline`).
- In dark mode the upcoming magenta stripes are close to the surface.

This fails B9.4 and B10 ("status by colour only").

**Fix:**
- Draw a 12dp ink check (or a 2dp ink underline) inside each finished work block.
- Give finished rest blocks a `hairline` fill, and draw upcoming rest blocks dashed (4dp on, 3dp off).
- Keep the current block's 2dp ink outline.

---

## Major

**1. The rest timer can't be paused (B9.9).**

Screens: 35-player-rest (all). `RestControls` offers only −15 s, +15 s and Skip.

**Fix:** add a 4th control, **Pause / Resume** (`KtIcons.Pause`), as a 56dp icon-plus-label pill. To keep the row at 3 equal parts, make Pause a 56dp circle at the start of the row and keep −15 s, +15 s and Skip at `weight(1f)`.

**2. Hold and interval have no single primary action, and "Done" is ambiguous.**

Screens: 36-player-hold, 37-player-interval (all).

- **Pause** and **Done** are both outlined at equal weight, with no primary in the thumb zone.
- "Done" means "end this hold early". On intervals it reads like "end the workout".
- Intervals can't be extended (B9.9).

**Fix:**
- Make the main action a filled 64dp pill:
  - while running: **Pause** (ink fill, not accent, because the timer is the focus);
  - while paused: **Resume** (accent).
- Demote the second action to a Ghost text button: "End hold" (hold) and "Skip round" (interval).
- Add +15 s to the interval controls.

**3. The ± steppers fire on finger-down inside a scrolling column. The weight ± are too small.**

Code: `kit/Inputs.kt` `RepeatButton`. `detectTapGestures(onPress = { step() … })` steps on press, before the system knows whether the touch is a scroll. The player body uses `verticalScroll`, so a sweaty thumb that starts a scroll on a ± button changes the weight or reps.

Other problems:
- The weight ± are `size = 48.dp`. B9.1 asks for 56dp on the player's actions.
- The glyphs are text "−"/"+" in `title` (20sp, weight 600). They look thin and small on 56dp discs (34, 45).

**Fix:**
- Step on release, or after 120ms without vertical movement greater than `touchSlop`.
- Start the repeat only after a 400ms hold, as now.
- Make every player stepper 56dp.
- Replace the text glyphs with `Icons.Filled.Add` and a custom 24dp minus vector (1.75dp stroke, B5) at 24dp.
- Add `liveRegion = Polite` to the ruler's `stateDescription`, so held weight steps are announced (B8).

**4. The exercise History headline mislabels its number.**

Screens: 49-detail-history-data (all). `ExerciseDetailScreen.kt:448`.

- The card reads "LAST 6 SESSIONS · BEST ESTIMATE **81.5 kg**", but the list below shows **84.5 kg** on Fri 11 Dec. The headline is the *latest* session's best, not the best.
- There is no insight sentence (B1: every chart gets one).
- There is no "View all" link (B8).

**Fix:**
- Label the number `LATEST` and show `BEST 84.5` as an annotation beside it.
- Mark the best row with the small PR ellipse.
- Add one sentence from `Insights.e1rmTrend`, for example "3 kg under your best from 11 Dec, and steady over 6 sessions".
- Add a "View all" link.

**5. The insight sentences don't interpret, and some are wrongly scoped.**

Screens: 39, 40, 41, 43b and 48.

- **Wrong scope:**
  - 4W shows "up 11.5 kg in **5 weeks**", because `e1rmTrend(windowWeeks = 6)` ignores the range.
  - 1Y shows "**0 minutes** of yoga this week".
- **They restate totals instead of interpreting:**
  - `VOLUME_TOTAL`: "Total volume this week: 2,880 kg".
  - `MINUTES_TOTAL`: "52 minutes of training this week".
  - Today: "26 minutes of cardio this week".
- **The partial week reads as a drop.** The current week (Wednesday) is drawn as a full bar about half its neighbours' height. B1 asks for kind, interpretive copy.

**Fix:**
- Pass the range into every insight. 1Y compares months ("Yoga most months since March").
- Mark the current week as **so far**:
  - draw the bar with a 1dp outline and the pattern at 50%;
  - add an `annotation` "SO FAR" above it;
  - phrase the sentence as pace: "2,880 kg so far, on pace with your 4-week average".
- Never lead with a zero. At zero, fall back to the range: "Yoga on 5 days this year".

**6. The 1Y range is unreadable.**

Screens: 43b-progress-year-yoga (all).

- The minutes chart crams 5 hairline-wide bars into the right 8% of the plot.
- The x labels "22 Dec … 14 Dec" have no year, so they read as reversed.
- The dot-grid calendar has no month labels.
- The axis case is mixed: "22 Dec" on the chart, "22 DEC" on the calendar.

**Fix:**
- At 1Y, aggregate to 12 monthly bars, each at least 16dp wide.
- Label the axis `JAN … DEC`, adding a year where it changes: `DEC '25`.
- Add month initials under the calendar strip.
- Use `annotation` uppercase for every tick.

**7. Table headers break mid-word at 1.6×.**

Screens: 42b-progress-minutes-table-big-text. The headers read "STREN / GTH" and "CARDI / O", and "30 / Nov" wraps. This fails B9.3.

**Fix:**
- At `largeText()`, use discipline markers as column heads (■ ● ▲, with the spoken label in `contentDescription`). Alternatively, transpose the table to one row per discipline.
- Set `softWrap = false` with `TextAutoSize` down to 12sp, and never break inside a word.

**8. The plan builder can lose work silently.**

Code: `PlanBuilderScreen.kt:206`; `KinetryApp.kt:336` (`onBack = { nav.popBackStack() }`, no `BackHandler`).

- "Remove this day" deletes a day and all its moves in one tap, with no confirm or undo.
- Back, or the system back gesture, drops every unsaved edit.

**Fix:**
- Show an undo toast for Remove day. `ToastState` is already used for set deletes.
- When the draft differs from `initial`, intercept Back with a sheet: "Leave without saving?" with **Save plan** and **Leave** (`DangerButton`).

**9. The Plans cards contradict themselves.**

Screens: 46-plans-custom (all).

- The card says "6 WEEKS · **2×/WEEK**", but the header says "6 OF **18** SESSIONS DONE" (6 × 2 = 12). "2×/WEEK" counts day templates, while `totalSessions` counts the chosen training days (3).
- The active plan appears twice, as YOUR PLAN and again under YOUR PLANS.
- Today (48) names a different active plan ("Bodyweight Basics, week 3 of 8") from Plans ("Morning strength, week 3 of 6"). Check the fixture.

**Fix:**
- Label templates as "2 DAYS · A/B" and frequency as "3×/WEEK" from `daysMask`.
- Leave the active plan out of YOUR PLANS, or show it there only as a compact row with the ACTIVE tag.

**10. M1 major A is still open: some glyphs don't read.**

Screens: 10b-session-upper, 45-plan-builder, 45b, 36-player-hold.

- **Bent-over row:** the plate is still at the chest under a blue triangle.
- **Goblet squat:** the arms still spike.
- **Warrior I:** the overhead arm still starts at the head circle.
- **Biceps curl:** still a thin "1" (M1 minor 16).

**Fix:** apply the M1 fixes as written (forearms vertical to the dumbbell; bar below the shoulders at knee height; overhead-arm root offset ±0.06h). Add these four to `GlyphSheetTest`.

**11. M1 major D is still open: Hindi content stays English.**

Screens: 34-hindi, 38-hindi, 39-hindi.

- Exercise names, the plan line "BARBELL STARTER · DAY A" and names inside insight sentences ("Barbell back squat का अनुमान…") are English.
- "PR" is not localised.

**Fix:** use the `values-hi` content from M1-D. Until it lands, show the one-line notice on the player and the finish sheet.

**12. M1 major F is still open: "Add to next session".**

Screens: 22 and 49 (sticky CTA). The target is still ambiguous.

**Fix:** use "Add to today's session", or "Add to Fri 18 Dec", as specified in M1-F.

---

## Minor

1. **34, 35 (current set row):** set 3 shows "– –" while the numeral above shows 72.5 × 5.
   - Show the pending values in `inkMuted` in the row.
   - At 1.6× (34-big, 35-big) the current row sits under the Log set bar. Auto-scroll so the next row stays at least 16dp above the bar.
2. **Top-bar "9:00" has no label.** Is it elapsed or remaining? Add an `annotation` prefix, "IN 9:00", or a 16dp clock vector.
3. **35 rest, "Next" line:** "Next: set 3 · 72.5 kg × 5" is `bodyS inkMuted`, hard to read at arm's length.
   - Use `titleS ink` (16sp).
   - During rest, shrink the duplicate `numeralM` set line at the top to `title`.
4. **34, accent count:** three accents in one screen (session tick, ruler tick, Log set). Draw the ruler's 3×28dp selected tick in `ink`, matching the M1 minor 9 decision for the rest ruler. The accent is then the position tick and Log set.
5. **36 hold:**
   - "0:18" gives no target. Add "OF 0:30" in `annotation`.
   - Consider the same 240° ink arc used for rest, for consistency.
6. **38 finish sheet:**
   - The PR ellipse runs to the sheet edge (about x = 858/900). Inset the stamp 8dp.
   - Feel tiles have uneven heights ("Very / easy" wraps, 2–4 don't). Set `heightIn(min = 72.dp)` and use `label` 13sp, not mono.
   - "Finish here?" on an early finish doesn't say what's left. Add "2 moves not started", neutral, no guilt.
7. **38-hindi:**
   - "बहुत कठिन" touches the tile borders; set `padding(horizontal = 4.dp)`.
   - Mono Devanagari word gaps persist (M1 minor 8).
8. **39, 41, 45b (chip rows):** discipline and lift chip rows are hard-clipped ("Mobility", "Barbell bent-ov", "Mobi"). Add the 24dp edge fade the Library uses, and scroll the selected chip into view.
9. **40, 41:**
   - The volume y-axis tops at 10,000 against data around 5,500. Use nice-max 6,000.
   - Only the first and last x labels show. At 4W, label every week.
   - "View as table" is inset 32dp from the card text. Align it to the 20dp card padding (Ghost, `contentPadding start = 0`).
10. **42 tables:** the best row (84.5) isn't marked. Add a `PR` annotation in `accentInk`.
11. **43 PR list:**
    - Superseded records are listed (Forearm plank 0:43 under 0:45). Show only the current best per exercise and record type.
    - Eight grey ellipses dilute the stamp. Draw the ellipse only on records set in the last 7 days; draw the rest as plain `title` numerals.
12. **Title Case (M1 minor 7):** "Child's Pose", "Tree Pose", "Triangle Pose" and "Mountain Pose" persist (43).
13. **44 session detail:**
    - At 1.6×, "VOLUME (KG)" wraps and drops its numeral 1 line below TIME and SETS. Bottom-align the numerals, or write "2,880 kg" with the unit after the number.
    - A past session can't be edited or deleted.
    - The header isn't a plumb card (B8 session rows).
14. **45 builder:**
    - The length stepper "−/+" is text; use the same icon fix as Major 3.
    - At 1.6×, the "+ Add day" chip is cut off at the right. Use `FlowRow`.
    - "Add moves" is half hidden under the Save bar. Add bottom padding of the bar height + 16dp.
15. **45b picker:**
    - At 1.6× the search placeholder truncates (M1 minor 11). Use "Search".
    - The disabled "Pick moves to add" in dark has no container, so it reads as a caption. Give it a `surfaceRaised` fill and a 1dp `hairline` border.
16. **46:**
    - "Build a plan" is an outlined pill inside an outlined container (double border). Drop the container.
    - The chevron sits before "Continue". Remove it or make it trailing.
17. **47 data:** the trash icon on "Delete all data" pushes its text 96dp in, out of line with the other rows. Move the icon to the trailing edge, or give every row the same leading slot (M1 minor 12 pattern).
18. **48 Today, Last session card:** "26 minutes of cardio this week" isn't about the session. Compare it with history instead: "Your longest jog so far".
19. **4W calendar cells (39):** cells are about 36dp wide at 360dp width, below the 48dp of B9.1. Use `minimumInteractiveComponentSize()`, or make the day tap open a bottom sheet from the whole row.
20. **34b-player-strength-table** is pixel-identical to 34, so the table state isn't actually covered. Recapture it scrolled to the table, with a done row being edited.
21. **37:** about 200dp of dead space between "Up next" and the bottom bar. Move "Up next" under the block bar, aligned to the start, or enlarge the glyph to 200dp.
22. **43b:** the calendar header says "5 DAYS" at 1Y without saying of what. Use "5 YOGA DAYS".

---

## B10 sweep

- No purple or teal, no Roboto, no photos or emoji, no confetti or streaks, no guilt copy.
- No text under 12sp seen.
- Two accents in one region: Blocker 1 (22). The player's three accents are spread over separate regions (minor 4).
- Status by colour only: Blocker 2 (37 block bar).
- No generic progress ring: the rest and plan arcs are angle arcs.

---

## Top 3 changes to raise the bar

1. **Make the player one-thumb, one-glance.**
   - Every screen gets one filled 64dp primary in the thumb zone: Log set, Pause/Resume, Finish.
   - The secondary action is Ghost.
   - Steppers become 56dp vector icons that fire on release.
   - The pending set row shows its values.
   - The rest card gains Pause and a 16sp "Next" line.

   It should work with a sweaty thumb at arm's length, without reading anything smaller than 16sp.
2. **Make every insight sentence an interpretation scoped to the range.**
   - Mark partial weeks as "so far".
   - Compare against the user's own average.
   - Never lead with zero.
   - Aggregate 1Y by month.
   - Fix the History headline (latest vs best).

   This is the product's stated differentiator (B1), and today it mostly restates numbers.
3. **Close the M1 carry-overs before adding surface:**
   - the four glyphs;
   - Hindi content;
   - the "next session" naming;
   - Title Case.

   Then add `GlyphSheetTest` and a Hindi screenshot for every new M2 screen (rest, hold, interval, progress tables), so these can't silently regress again.
