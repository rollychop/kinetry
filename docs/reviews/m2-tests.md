# M2 tester report (branch wip/m2-tests)

Tests only; no main code changed. Commits by Rohit, no attribution lines.

## Added

Core (`core/src/test`, run locally and in CI), 54 tests:
- `log/PlayerEdgeTest` (23): skip/reorder/add/delete/jump mid-rest, finish during rest + resume, double Log set while resting, side switch (-15, log during switch, done early on side 2, pause + JSON restore on side 2, background catch-up through both sides), one-sided intervals, paused intervals in background, back-to-back intervals, empty queue, skip everything, 0 sets / negative rest coerced, 50-exercise session (order, JSON size < 100 KB), 50 intervals catching up over several ticks to the exact end time, unknown JSON fields.
- `training/UnitsProgressionEdgeTest` (13): lb round trips (1000 conversions, no drift), 20 sets at 135 lb keep identical kg, plate loads after conversion, snapping, lb progression (+5 / +2.5 lb, kg history to lb), misses, bodyweight reps, hold time caps, reps-at-weight PR through conversions, editing a PR set down removes it.
- `log/ProgressExportEdgeTest` (18): LA late Sunday / Kolkata early Monday weeks, records dated by local day, Y1 across New Year, M3 across month ends, US DST week, Hindi/emoji JSON + CSV, CSV escaping with an RFC 4180 reader, malformed/truncated/deep-nested/old-schema files, 2000-session import speed, merge.

App (Robolectric, CI), 40 tests:
- `data/TrainingRepositoryEdgeTest` (12): cascades (delete all, delete one set + camera result), session edit keeps sets, set edit after a PR, merge with a duplicate uid, Replace keeps the draft, failed import rolls back, full round trip (notes, RPE, camera source, Hindi, open session, plan weeks) and re-export byte-equal, plan merge by name, broken plan row, 300 sessions.
- `ui/player/PlayerViewModelEdgeTest` (17): fake clock; double tap, custom plan day, ±15/skip/finish alerts, skip/jump alerts, side switch posts no alert, background rest and intervals, saved state beats the draft, broken draft, mid-hold restore, skip-all saves nothing, lb user saves exact kg and gets 140 lb next.
- `data/RestNotifierTest` (7): ShadowNotificationManager posted/replaced/cancelled, channel silent + low, chronometer countdown, denied permission, notifications off, through the ViewModel (skip, finish, save, ViewModelStore.clear), denied then granted mid-rest + refreshRestAlert.
- `ui/TimeZoneProgressTest` (4): default TZ Asia/Kolkata and America/Los_Angeles for weeks, PR dates, minutes, CSV identical, DB times, lb/kg number formatting.

## Results

- Core local: 373 tests, 0 failed, 6 skipped (1 existing + 5 bug tests).
- CI run 1 (no @Ignore on app bug tests): 73 app tests, exactly the 6 bug tests failed, each for the expected reason. CI run 2 (6217303, bug tests @Ignore'd): green, every step including screenshots. Core 373 tests / 6 skipped / 0 failed; app unit tests 73 / 6 skipped / 0 failed.

## Bugs (each has an @Ignore("BUG: ...") test)

Core:
1. `successNeverSuggestsLessThanAMiss`: hitting every rep with a lighter back-off set suggests 52.5 kg; missing a rep would keep 60 kg (progression starts from the lightest set only on success).
2. `aResumedWorkoutDoesNotCountTheGapAsTraining`: minutes per discipline use whole wall time, so a workout resumed hours later shows hours of training.
3. `byteOrderMarkIsAccepted`: an export saved with a UTF-8 BOM is refused as "not JSON".
4. `importRefusesPlansTheBuilderWouldRefuse`: import accepts custom plans with no days or an empty day.
5. `csvDefusesTabAndCarriageReturnLeadingCells`: cells starting with tab/CR then a formula aren't defused (low).

App:
6. `customPlanLinksSurviveExportAndImport`: custom plans export with id 0 and get new ids; sessions' planId and the active plan keep custom-<old id>, pointing at nothing or another plan after import (KinetryApp also drops a custom active plan on import).
7. `startingANewWorkoutKeepsTheUnfinishedOne`: starting any workout while a draft with logged sets exists overwrites it without asking (Today's session card stays tappable).
8. `savingTwiceSavesOneSession`: no guard in save(); a double tap on Save stores the session twice.
9. `doubleTapOnLogSetWithNoRestLogsOnce`: with rest 0 (allowed in the plan builder) a quick second tap logs another set.
10. `addSetDuringRestUpdatesTheSetCountInTheNotification`: notification keeps "set 2 of 3" after Add set.
11. `restoringAfterTheRestRanOutPostsNoRestAlert`: after process death with an expired rest, load() posts a rest notification for an ended rest (cleared on the next tick; low).

## Not tested / noted from reading

- `KinetryApp` keeps `today = remember { LocalDate.now() }`: left open past midnight, Progress drops sessions dated "tomorrow" until restart (not unit-testable without a Compose test).
- Oversized import (>20 MB cap in DataSettings) reports NOT_JSON (private helper, untested).
- Compose UI of the player/finish sheet (gestures, ruler snapping in lb), real POST_NOTIFICATIONS prompt flow in PlayerRoute, DataStore settings round trip, Room migrations (only v1), concurrent double-tap via coroutines (sequential case covers it), Insights text.
