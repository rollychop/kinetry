# Motion replay: UI/UX critique

Strict critic pass, 2026-12-22, on `/home/claude/krec` at e5ea54c. I looked at all 33 screenshots in `screens/replay/` and checked `ui/replay/ReplayScreen.kt`, `ReplayParts.kt`, `camera/CoachSummary.kt`, `screens/SessionDetailScreen.kt` and `strings_replay.xml` against design.md B2, B7–B10, `recording-design.md` §1–2 and the S2/S8 notes in `recording-design-critique.md`.

## Verdict: FAIL (3 majors, 0 blockers)

The core works. In portrait it really does feel like watching your set:
- full dark chrome and a big count;
- the cue card as it was at that moment;
- a scrubber with play/pause, rep jumps and 0.5×/1×/2×.

Other things are right too:
- The playhead is the only accent in the control area (S2).
- Markers use shape, not colour: solid bar, hatched bar, diamond, hatched hold span.
- Reduced motion opens paused, with no tween and no bump.
- Playback is silent.
- TalkBack gets a heading with a summary, a scrubber with stateDescription, setProgress and next/previous rep actions, and a polite announcement on jumps.
- The explainer is honest: no picture, under 0.2 MB a minute, not backed up or exported, oldest removed past 50 MB.

Three things break the "like a video" promise or its honesty. All three are small, local fixes.

---

## MAJOR

**1. Landscape: the skeleton is tiny. It is about a quarter of the stage height, and the knee arc is bigger than the limbs.** Screen: `59e-replay-landscape-dark`.
- Cause: `Stage` pads the overlay by a fixed `top = 150.dp` (the count) and `bottom = 96.dp` (the cue card). On a ~360dp-tall landscape stage, that leaves about 110dp for the body. The angle arc has a fixed dp radius, so it dwarfs the figure.
- Fix: in landscape, move the count to the top-start corner of the stage, as a compact `numeralL`, and the cue card to the bottom-start, max ~60% width. Pad the overlay by only 8–12dp, so `fit` gets the full stage height.
- Also put Reps and the speed control on one row in the 300dp rail, so 0.5×/1×/2× isn't below the fold. It is clipped in the screenshot.
- Add the reworked landscape screenshot.

**2. A cue card that wraps covers the skeleton.** Screen: `59b-replay-paused-no-rep-hindi`. "थोड़ा और नीचे जाएँ" wraps to two lines, and the card sits over the feet and ankle.
- Cause: the same thing will happen with any long English cue at 1.3–1.6×. The overlay reserves a fixed 96dp, but the card is `heightIn(min = 64.dp)`, holds display-size text, and is overlaid in a `Box`.
- Fix: lay the stage out as a `Column`: count, overlay `weight(1f)`, cue card. Or measure the card (`onSizeChanged`) and pad the overlay's bottom by its real height. Keep the reserved height stable while playing, using the tallest cue in the replay, so the figure doesn't jump when a cue appears.
- Add a screenshot test with the Hindi no-rep frame at 1.6×.

**3. The partial-replay notice is unexplained, and TalkBack never hears it.** Screen: `59d-replay-partial-dark`.
- Visually, the overline reads `MOTION REPLAY · PARTIAL REPLAY`. That says "replay" twice and never says what is missing.
- In code, the title column's `contentDescription = "$title. $summary"` replaces its children's text, and `summaryWords` doesn't mention partial. A TalkBack user is never told the replay is incomplete.
- `ReplayRow.truncated` exists but the camera summary never shows it, so the user is first told on the replay screen.
- Fix:
  - Make the overline `MOTION REPLAY · PARTIAL`.
  - Add one muted line under the title, or in the summary sentence: "The end of this set wasn't saved (the phone was busy)." Or say "Part of this set couldn't be read" for a corrupt chunk; pick by `truncatedReason` and `complete`.
  - Append the same sentence to `summaryWords`.
  - Show `· PARTIAL` in the summary's `MOTION REPLAY · 0:58 · 66 KB` annotation when `truncated`.
  - Add English and Hindi strings.

---

## MINOR (fix in the same pass where cheap)

4. **"PAUSED" on a hold replay is ambiguous.** Screens: `59c-replay-hold-dark`, `59c-replay-hold-big-text`. The hold annotation reads `PAUSED · GOAL 0:30` while the replay itself is paused (Play icon showing), so it reads as playback state. Use a replay-specific string for GRACE/PAUSED/not tracking, for example `TIMER PAUSED · GOAL 0:30` (Hindi too).

5. **Dead transport buttons on holds.** Screen: `59c`. Previous and Next rep are always disabled for a hold: two 56dp controls that do nothing. Either make them jump between marks (lost-form spans and Switch sides, with labels "Previous mark" and "Next mark"), or hide them when `header.isHold` and `attempts` is empty.

6. **The elapsed time isn't mono.** Screen: all `59*`. `0:04 / 0:12` uses `Kt.type.label` (sans). The spec says JetBrains Mono with `tnum`, matching the annotations. Use the mono annotation or numeral style.

7. **The rep list shows "current" by brightness only.** Screen: `59f-replay-reps-sheet-dark`. The row at the playhead differs only by ink vs inkMuted. Add a non-colour cue, such as a `NOW` annotation or a leading playhead tick, and set `selected = true` for TalkBack.

8. **The overflow mixes a developer export with Delete.** Screen: `59g-replay-tuning-sheet-dark`.
   - ⋮ opens a sheet titled "Save tuning data" that also holds Delete replay. Title the sheet "Replay options", or "This replay".
   - Keep the two export rows under a small `TUNING DATA` annotation, and keep Delete as the last row.
   - "Raw replay (.krec) · For re-running the coach when tuning it" is developer-facing. Fine for now; consider "For app tuning (advanced)".

9. **The delete button has an Info icon.** Screens: `59g`, `47h-*`. The shared `DangerButton` (`player/FinishSheet.kt`) uses `Icons.Filled.Info`. For delete it should be the trash glyph, already used on the Settings → Data rows. This is a pre-existing component; changing it fixes every destructive sheet.

10. **The delete-all button is cramped at 1.6×.** Screen: `47h-settings-delete-replays-sheet-big-text`. The label wraps to two lines and touches the pill's border, because `DangerButton` has no vertical padding. Add `padding(vertical = 12.dp)` and `textAlign = Center`.

11. **Copy on Settings → Data.** Screens: `47g-settings-data-replays-*`, `47h-*`.
    - "14 replays · 1.3 MB · the oldest go past 50 MB" is ambiguous English. Use "14 replays · 1.3 MB · oldest removed above 50 MB".
    - The "Delete all data" subtitle, "Sessions, sets and your plans", should add "and motion replays" (it deletes them).
    - The delete-all sheet's secondary button "Keep it" should say "Keep them" for more than one.

12. **The camera switch row doesn't mention the 50 MB limit (S8).** Screen: `29d-settings-motion-replays-*`. S8 asked that both the explainer and the Settings row say this. The explainer and the Data row do; the Camera coach switch row doesn't. Suggested copy: "Keep the skeleton and angles of each set to watch later. No video is saved. Under 0.2 MB a minute."

13. **The summary hint's button is misaligned.** Screen: `55e-coach-summary-replay-hint-dark`. "Turn on motion replays" (ghost `KtButton`) is indented ~16dp from the body line above it. Remove the ghost button's start content padding, or use a text link aligned to the body.

14. **The screenshot fixtures disagree with each other.** Screens: `55d*` and `59*`. This is what the owner will see in the README.
    - The summary says `CAMERA SET · 0:12`, 8 attempts (reps 3 and 6 shallow), and `MOTION REPLAY · 0:58 · 66 KB`.
    - The replay of the same squat is 0:12 long and shows 7 attempts, with rep 5 as the no-rep.
    - Make the fixtures one coherent set.

15. **Screenshot coverage gaps.**
    - No session detail screenshot with the trailing play button. The code looks right: 48dp `KtIconButton`, a11y "Watch motion replay, set 2, squat", and columns kept aligned.
    - The 1.6× summary (`55d-…-big-text`) and 1.6× Settings (`29d-…-big-text`) shots stop before the new rows.
    - Add a session-detail shot, scroll the two big-text shots to the replay rows, and add an explicit reduced-motion "opened paused at the first rep's bottom" shot.

16. **TalkBack details.**
    - The speed group sets `contentDescription = "Playback speed"` on the row, and each option also says "Playback speed 1×", so it is read twice. Use `Modifier.selectableGroup()` on the row, and give each option just "1×" with `Role.RadioButton`.
    - The hidden announcement `Text` (1dp, alpha 0) stays focusable with stale text after a jump. Add `invisibleToUser()`, or clear the text after announcing.

---

## Checked and fine

- **Portrait framing:** the figure is centred and fills the stage between the count and the card. The same overlay marks (flagged ring and diamond, angle pill) appear as live. Grid at 6% white reads as a diagram, not a camera.
- **Accent (B2/B10):** in the control area, only the playhead is accent. The ring and diamond on the skeleton are the live fault mark, in a separate region (S2). Watch replay is an outlined button, not a second accent next to Save.
- **Markers (B9.4):** counted = solid bar, no-rep = hatched outline, fault = outline diamond, hold = hatched span plus diamond, switch sides = ring. Tap snaps to a mark within 16dp. Marks are hidden at large text, with the Reps sheet instead, as designed.
- **Controls:** 56/64dp round buttons, 48dp speed segments and Reps pill, 12dp gaps. Back and ⋮ are 48dp. Content descriptions are on all of them. Restart at the end says "Play from the start".
- **Reduced motion (B7):** opens paused at `openingMs()`; jumps set the playhead directly; no numeral bump. Playback stops on `ON_PAUSE` and the frame loop ends when not playing.
- **Hindi:** the replay, summary, explainer, privacy text and no-rep reason are all translated, and there are no clipped glyphs (except #2).
- **Honesty:** the setting subtitle, explainer, privacy line, Health Connect page and tuning-sheet warning all say "points and angles, no pictures". Data → Motion replays shows the count and size. The delete confirm says the sets and counts stay.
- **Entry points:** the summary row appears only when a replay exists; the hint only while replays are off, never in the live coach; session detail has a per-row play button only when the file exists. Nothing is added to the live coach screen apart from the existing chip reading `NO VIDEO · MOTION SAVED` (`51d`).
