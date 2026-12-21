# Kinetry M2 code review (training log)

Code reviewed: `/home/claude/kinetry-m2`, branch `wip/m2` at `47c07c1`. It was compared with `origin/wip/ui` (54 files, +8191/−94) and checked against docs/plan.md (data model, M2) and docs/design.md (B7, B8, B9).
Paths are relative to `app/src/main/java/app/klabs/kinetry/` unless they start with `core/`, `app/` or `docs/`.

**Counts: 1 blocker, 6 major, 20 minor.**

## How the findings were checked

Each finding was checked by reading the code.

Four of them were also run as JVM tests on a throwaway copy of `:core` under `/tmp/kcheck`:
- 3: `Player.logSet` called twice with `restSec = 0` gave 2 sets.
- 5: `Records.all` over 900 sessions × 20 sets took 415 ms on a desktop JVM.
- 8: with the clock set back 1 h during a 90 s rest, the rest showed 3690 s left.
- 14: `csvCell("\t=cmd")` and `csvCell(" =cmd")` came back unchanged.

The Android-only findings (1, 2, 4, 6) could not be run here because there is no Android SDK. Each of their fixes names a test to add.

## Blocker

### 1. A stepper's repeat loop keeps running after the value reaches its limit, so the value gets stuck there
- **File:** `ui/kit/Inputs.kt:113-129`, in `RepeatButton`. It is used by `PillStepper` in the player (reps), the set edit sheet and the plan builder (sets, reps, hold, rest).
- **Problem:**
  - The repeat job is started with `scope.launch` on a `rememberCoroutineScope`, and `job.cancel()` only runs after `tryAwaitRelease()`.
  - The modifier is `pointerInput(enabled)`. When a step reaches the end of the range, the parent passes `enabled = false`.
  - That key change cancels the gesture coroutine while it waits in `tryAwaitRelease()`. So `job.cancel()` and `pressed = false` never run.
  - The orphaned job keeps calling `step()` every 45–90 ms for as long as the screen is open.
  - This happens even with a single tap that reaches the limit, because the 400 ms delay is already scheduled.
- **Example:**
  1. In the builder, tap Sets − from 2 to 1.
  2. Tap + to get back to 2.
  3. Within 90 ms the orphaned − loop sets it back to 1.

  So the value cannot be moved away from the limit, and the button stays drawn as pressed.
- **Fix:**
  - Cancel the job in `try { tryAwaitRelease() } finally { job.cancel(); pressed = false }`.
  - Better: launch the repeat inside the gesture scope (`coroutineScope { launch { … } }`) so it is cancelled with the gesture.
  - Key `pointerInput` on `Unit` and read `enabled` through `rememberUpdatedState`, so the gesture isn't restarted when the button turns disabled. Stop the loop yourself when `enabled` turns false.
  - Add a Compose test: tap − at `range.first + 1`, wait 1 s, tap +, and assert the value is `range.first + 1`.

## Major

### 2. Tapping Save twice can save the workout twice
- **Files:** `ui/player/PlayerRoute.kt:104`, `ui/player/PlayerViewModel.kt:306-313`, `ui/player/FinishSheet.kt:125`.
- **Problem:**
  - `onSave` calls `scope.launch { vm.save(feel) }`, and nothing guards against a save already running.
  - `save()` reads `_state`, makes a new `UUID` and suspends in `d.training.save(...)`. `closing` is set only later, in `close()`.
  - A second tap during the Room insert saves a second session with a different uid. Volume, minutes, PRs and plan progress (`doneInPlan`) all count it twice.
  - If the insert throws, the exception escapes the composition scope and crashes the app.
- **Fix:**
  - Run the save in `viewModelScope` with a `saving` flag (or a `Mutex`). Return early if a save is running or the screen is closed.
  - Create the uid once per draft and keep it in `PlayerState`, so a retry stays idempotent. The `uid` unique index then rejects a double insert.
  - Show the Save button as busy or disabled while saving.
  - Catch the error and show a toast; the draft is kept.
  - Add a VM test: call `save()` twice concurrently and expect 1 row.

### 3. Logging a set twice when its rest is 0 gives two sets
- **Files:** `core/.../log/Player.kt:237-292` and `ui/player/PlayerScreen.kt:723-726`.
- **Problem:**
  - A double tap on **Log set** is only absorbed because the first tap starts a rest, and `logSet` ignores taps during a rest.
  - With `restSec == 0`, the phase goes straight back to `Ready`, so the second tap logs another set.
  - At the last set of a move, the second tap logs the first set of the next move instead.
  - The plan builder allows rest 0 for any move (`PlanBuilderScreen.kt:332`), and built-in plans have rest-0 items.
  - Verified: two `logSet` calls 1 ms apart gave 2 sets.
- **Fix:** debounce in the screen (ignore a second log within about 600 ms), or have `Player.logSet` take an "expected set index" and drop a call that doesn't match. Add a core test for this.

### 4. Starting any workout silently overwrites an unfinished one
- **Files:** `ui/player/PlayerViewModel.kt:181-188` and `ui/KinetryApp.kt:164, 207, 249`.
- **Problem:**
  - `load()` builds a new state for any launch other than `Resume` and calls `persist(s)` right away, which writes it to `session_draft`.
  - Only Today's session card goes quiet while a draft exists. Exercise detail **Log now**, Plan session **Start**, **Start next** and Progress **Start a session** all start a player that replaces the draft.
  - Even opening the player and backing out with no sets replaces it. Today only shows drafts with sets, so the user's unfinished workout disappears with no warning.
- **Fix:**
  - Don't write the draft until the first set is logged (`if (s.sets.isNotEmpty()) writes.trySend(...)`).
  - Before any launch other than Resume, if a draft with sets exists, ask "Finish or discard the unfinished workout first?", or keep the old draft until the user chooses.
  - Add a VM test: with a draft present, launch `Single` and check the draft is unchanged.

### 5. Progress and Today work through the whole history on the main thread, and PR detection is quadratic
- **Files:**
  - `core/.../log/Progress.kt:37-47`: `Records.all` calls `PrDetector.detect(before, recs)`, which rebuilds the bests from every earlier set for each session. That is O(sessions × sets).
  - `ui/screens/ProgressScreen.kt:187` calls `ProgressModel.build` inside `remember` during composition.
  - `ui/KinetryApp.kt` (Today) runs `LogModel.lastInsight`, `doneByDay` and `history.records()` in composition.
  - `TrainingRepository.history` maps the whole log every time a session or set changes.
- **Problem:**
  - Measured: 900 sessions × 20 sets (about 2.5 years of daily training) took 415 ms on a desktop JVM. A low-end phone (an M4 goal) is several times slower.
  - That runs on the main thread each time the range or filter changes and after every save, so there will be visible jank and a possible ANR.
- **Fix:**
  - Make `Records.all` one pass: keep the running `Bests` per exercise and check each session against them. This is O(n) and needs no copies.
  - Compute `ProgressData` off the main thread, e.g. `produceState { withContext(Dispatchers.Default) { … } }` or a ViewModel `StateFlow` with `flowOn(Default)`.
  - Keep the last result while the next one is computed.
  - Add a core benchmark test with a time budget.

### 6. TalkBack can't reach the "Move up" and "Move down" actions
- **Files:** `ui/kit/Reorder.kt:83-95`, used by the player queue sheet (`PlayerScreen.kt:760`) and the plan builder (`PlanBuilderScreen.kt:215`).
- **Problem:**
  - The `customActions` are set on a wrapper `Box` whose semantics neither merge nor speak.
  - Each item's content has its own focusable clickable row (queue row; `ItemCard`'s clickable row and × button), so TalkBack focuses the child, which has no custom actions.
  - In Compose, a non-leaf node without `mergeDescendants` and without spoken content isn't screen-reader focusable, so the actions are never offered. Design B8 requires them ("accessible Move up / Move down custom actions").
- **Fix:**
  - Pass the actions to `content` and attach them to the item's own focusable node: the clickable row in the queue, or a merged row in `ItemCard`.
  - Or use `semantics(mergeDescendants = true)` on the wrapper and keep the click inside it.
  - Add a semantics test: `onNode(hasText(name)).fetchSemanticsNode().config[SemanticsActions.CustomActions]` contains both labels.

### 7. Import and export run on the main thread, and imports up to 20 MB are allowed
- **File:** `ui/screens/DataSettings.kt:134-161`.
- **Problem:**
  - `write()` calls `text()`, which is `Exporter.toJson` or `toCsv` on the whole history, in the composition scope on Main. Only the stream write is on IO.
  - On import, `Importer.parse(text)` (a JSON tree plus decoding of everything) runs on Main after `withContext(IO)` returns.
  - With the 20 MB cap, and about 4–5 MB for a few years of logs, a low-end phone will freeze or hit an ANR.
  - Two copies of the export are also kept in memory: the String and the byte array.
- **Fix:**
  - Do the build and parse inside `withContext(Dispatchers.Default)`.
  - For export, stream: `Exporter.json.encodeToStream(ExportFile.serializer(), file, out.buffered())`, and write CSV row by row to a `BufferedWriter`.
  - Show progress, and disable the rows while one is running.

## Minor

### 8. Timers use the wall clock, so changing the phone's clock breaks the rest timer
- **Files:** `ui/player/PlayerViewModel.kt:79` and `PlayerRoute.kt:81-86`.
- **Problem:**
  - Rest ends and hold starts are stored as `System.currentTimeMillis()`.
  - If the clock is set back (by hand, or a network time correction), the rest grows: setting it back 1 h made a 90 s rest show 3690 s left. Setting it forward ends rests and holds at once.
- **Fix:**
  - Run the live timers on `SystemClock.elapsedRealtime()`.
  - Keep the wall time only in the saved draft, and re-anchor once on load.
  - Or clamp: `restRemaining = min(endsAt - now, endsAt - startedAt)`, and skip catch-up when `now < startedAt`.

### 9. Nothing tells the user a rest has ended when the app is in the background
- **Files:** `data/RestNotifier.kt:216-237` and `PlayerScreen.kt:184-189`.
- **Problem:**
  - The notification is silent and just times out.
  - The CONFIRM haptic at 0 needs the screen to be visible. With the phone in a pocket or showing the lock screen, nothing signals the end of the rest.
  - Holds and interval work blocks get no notification at all.
- **Fix:**
  - Add a second channel, "Rest over", with a short vibration that the user can turn off.
  - Or schedule an inexact `AlarmManager`/`WorkManager` notification at `endsAt`.
  - Show an ongoing chronometer during `Timing` too.

### 10. A rest that has already ended still gets a notification after the app restarts
- **File:** `PlayerViewModel.kt:181-189`.
- **Problem:** `load()` calls `alertRest(s)` before any `tick`. A draft or saved state whose rest has already ended posts a notification (shown for at least 1 s because of the coerce), which is cancelled about 250 ms later.
- **Fix:** run `s = Player.tick(s, d.clock())` before publishing and alerting.

### 11. The player keeps waking up in the background and redraws the whole screen 10 times a second
- **Files:** `PlayerViewModel.kt:169-177` and `PlayerRoute.kt:70-86, 95, 101`.
- **Problems:**
  - The ViewModel tick loop wakes every 250 ms for the ViewModel's whole life, including in `Ready` and in the background.
  - `PlayerRoute` collects with `collectAsState` and runs a 100 ms `now` loop, so the whole `PlayerScreen` recomposes 10 times a second.
  - On each of those recompositions:
    - `checkSelfPermission` is called;
    - a new `PlayerEnv` is made;
    - `vm::previous` re-sorts the whole history for the set table.
- **Fix:**
  - Only loop while a timer runs, using `repeatOnLifecycle(STARTED)` or `collectAsStateWithLifecycle`.
  - Pass `now` as a `() -> Long` or `State` and read it only in the timer and arc leaves.
  - `remember` the `PlayerEnv`, the permission check and the previous sets per move.

### 12. The ViewModel holds onto settings from the first screen it was opened from
- **File:** `PlayerRoute.kt:392-405`.
- **Problem:** `PlayerDeps.settings = { latest }` and `updateSettings` capture `State` objects from the first composition. After the Activity is recreated (for example a locale change, which isn't in `configChanges`), the ViewModel still reads the stale holder.
- **Fix:** give the ViewModel the `SettingsStore` flow (or `AppViewModel.settings`) instead of composition state.

### 13. After time in the background, holds and interval blocks are filled in as if completed
- **File:** `core/.../log/Player.kt:329-351`.
- **Problem:**
  - After the app has been in the background, `tick` logs holds and interval blocks at their full target. For one-sided holds, it also starts and logs side 2 on its own after the 5 s switch.
  - A phone call during a 60 s plank records 2 × 60 s that weren't done. Design B9.9: nothing auto-advances without a visible countdown.
- **Fix:**
  - Cap catch-up for HOLD at the side in progress, and pause before an auto-start that wasn't seen.
  - Or show the timing notification (see 9) so the countdown is visible.

### 14. The CSV formula guard misses some prefixes
- **File:** `core/.../log/Export.kt:199-202`.
- **Problem:**
  - Cells that start with a tab, a carriage return, or spaces before `=`/`+`/`-`/`@` are not defused. Verified: `"\t=cmd"` and `" =cmd"` came back unchanged.
  - Titles come from plan or program names and user plans, so this is low risk, but OWASP lists tab and CR as triggers.
- **Fix:** check `v.trimStart()`'s first character and also `\t` and `\r`, and prefix `'`. Also quote cells that contain `\t`.

### 15. Export has smaller file-handling gaps
- **File:** `DataSettings.kt:134-145`.
- **Problems:**
  - `openOutputStream(uri, "wt")` is refused by some document providers (some cloud providers support only `"w"`).
  - On failure, a partial or empty document is left behind.
- **Fix:**
  - Try `"wt"`, then fall back to `"w"`.
  - On failure, call `DocumentsContract.deleteDocument(resolver, uri)`.
  - Write through a `BufferedOutputStream` (see 7).

### 16. Delete all and import can be cancelled by leaving the screen
- **File:** `DataSettings.kt:168-178`.
- **Problem:** both run in the Settings screen's `rememberCoroutineScope`. Pressing Back right after confirming cancels the transaction, so it rolls back without a toast. The user thinks the data is deleted or imported when it isn't.
- **Fix:** run them in an app-lifetime scope (`AppContainer.appScope`) or a ViewModel, and show the result when the screen comes back.

### 17. Import checks have gaps
- **File:** `core/.../log/Export.kt:224-256`.
- **Problems:**
  - Two plans with the same name in one file are both imported, because `merge` only compares names already on the phone.
  - `notes` length isn't limited.
  - A blank `title`, a `startedAt` in the future and `completedAt` aren't checked.
  - A UTF-8 BOM makes the file fail as `NOT_JSON`.
- **Fix:** remove duplicate plans by name inside the file, limit notes (for example 2000 characters), strip the BOM before parsing, and refuse start times more than a day in the future.

### 18. The export file leaves some data out and Replace can leave a broken active plan
- **Files:** `core/.../log/Export.kt:147-160`, `data/TrainingRepository.kt:101-120` and `ui/KinetryApp.kt` (import callback).
- **Problems:**
  - `camera_result` isn't exported. It is empty in M2, but M3 must add it and raise `SCHEMA` to 2.
  - An active custom plan is dropped on import, because ids are new.
  - Replace deletes custom plans but leaves `settings.activePlan = custom-<old id>` in place. Today falls back to Suggested and the setting never clears.
- **Fix:**
  - Export plans with a stable `uid` (as sessions have), and map `activePlan` through it.
  - On Replace, clear an active plan whose custom id no longer exists.

### 19. Deleting sets from a saved session leaves gaps and can leave an empty session
- **Files:** `data/TrainingRepository.kt:73` and `ui/screens/SessionDetailScreen.kt:185`.
- **Problems:**
  - In a saved session, deleting a set doesn't renumber the later sets, so the screen shows "Set 1, Set 3" (the player does renumber).
  - Deleting every set leaves an empty session, which still appears as "Last session" and in the counts.
- **Fix:**
  - In a transaction, decrement `setIndex` for the same `sessionId` and `position` where `setIndex >` the deleted one; restore shifts them back.
  - When the last set goes, offer to delete the session.

### 20. Minutes are inflated when a workout is resumed much later
- **Files:** `core/.../log/Progress.kt:154-161` and `Player.kt:442-455`.
- **Problem:**
  - A draft resumed the next day keeps its old `startedAt`. Its `durationSec` (wall time, up to many hours) is then shared out as minutes, so minutes per discipline and Today's "done in N min" are inflated.
  - The session is also dated to the day it started.
- **Fix:** cap the wall time at the active time plus the planned rests plus a margin (for example 2× active, or 4 h at most). Or end the draft at the last set's `completedAt` plus its rest when the gap is over 1 h.

### 21. Backup rules: the database goes to cloud backup, and a stale comment and exclusion are left over
- **Files:** `app/src/main/res/xml/backup_rules.xml` and `data_extraction_rules.xml`.
- **Problems:**
  - `kinetry.db`, including `session_draft`, goes to Google cloud backup and device transfer. That is reasonable for keeping a log on a new phone, but:
    - the M4 privacy policy and Data safety draft must say so, because plan.md says "nothing … can leave the phone";
    - a restored draft shows a stale "Unfinished workout" on the new phone.
  - The comment "keeps projects on a new phone" and the `pro_cache.preferences_pb` exclusion were copied from another app.
- **Fix:**
  - Exclude the draft. A separate `draft.db`, or keep the draft in a file under `no_backup/`, is easiest.
  - Fix the comment and remove the stray exclusion.
  - Note the backup in the privacy copy.

### 22. Some text is still hard-coded in English
- **Files:** `ui/screens/PlanBuilderScreen.kt:104` and `ui/player/PlayerViewModel.kt:230-234`.
- **Problems:**
  - `dayName(i) = "Day " + ('A' + i)` is English, not in resources, and is saved into `daysJson`, so Hindi users see "Day A" for good.
  - `titleOf` builds the `" +N"` suffix and the `" · "` join in code.
- **Fix:**
  - Use a `R.string.builder_day` (`"Day %1$s"`, Hindi `"दिन %1$s"`) at display time, and store an empty or derived name instead of the English text.
  - Build the session title with a resource, e.g. `R.string.session_title_more` (`"%1$s · %2$s +%3$d"`).

### 23. Room schema has gaps to fix before M3
- **Files:** `data/db/Daos.kt:123-124`, `KinetryDatabase.kt` and `app/build.gradle.kts:73-74`.
- **Problems:**
  - `insertSets` uses `REPLACE`. In SQLite that is a delete plus an insert, so once M3 writes `camera_result`, an undo restore or a re-insert will cascade-delete the set's camera results.
  - The comment in `build.gradle.kts` refers to a `DbMigrationTest` that doesn't exist.
  - `source` is a free string.
- **Fix:**
  - Use `@Upsert` (Room 2.5+) or `ABORT` for sets.
  - Add `MigrationTestHelper`-based `DbMigrationTest` scaffolding now, so v2 can't ship without a migration.
  - Add a `TypeConverter` for `SetSource`.

### 24. The exercise sparkline can mix units
- **File:** `ui/screens/ExerciseDetailScreen.kt:433-443`.
- **Problem:** when an exercise has both sessions with e1RM and sessions without (weight 0, or imported bodyweight sets), `weighted` is true for all of them. But `bestOf` returns reps for the unweighted ones, which are then converted with `fromKg` and plotted as kg.
- **Fix:** take one metric per exercise (`bestOf` with a fixed kind), or drop sessions that don't have the chosen metric.

### 25. "Today" and the time zone are fixed when the app starts
- **File:** `ui/KinetryApp.kt:135-136`.
- **Problem:** `remember { LocalDate.now() }` and `remember { ZoneId.systemDefault() }` never update. Left open past midnight or after travel, Today, "done today", Progress ranges and dates in the log stay on the old day or zone. Partly inherited from M1, but M2 makes it matter for logging.
- **Fix:** keep `today` and `zone` in state, updated on `ON_RESUME` and on `ACTION_DATE_CHANGED`, `TIME_SET` and `TIMEZONE_CHANGED`.

### 26. Production code builds a test database that allows main-thread queries
- **File:** `ui/KinetryApp.kt:134`.
- **Problem:** if `training` is null, an in-memory database with `allowMainThreadQueries()` is built.
- **Fix:** make `training` required, and pass a test repository from the tests.

### 27. Once notifications are declined, the app gives no way back
- **Files:** `ui/player/PlayerRoute.kt:427-448` and `SettingsScreens.kt`.
- **Problem:** after "Not now" or a denial, `notificationsAsked` is true for good. The app offers no way to turn rest notifications back on.
- **Fix:** add a Settings row, "Rest notification", that opens `Settings.ACTION_APP_NOTIFICATION_SETTINGS` and shows the current state.

## Checked and found fine

- Schema v1 is exported and in git.
- Foreign keys use CASCADE, and Room enables `foreign_keys`.
- `uid` has a unique index; there are indexes on `sessionId`, `exerciseId`, `startedAt` and `setId`.
- There is no destructive migration fallback.
- Weights are always stored in kg. Conversions go through `Units`, and the lb ruler round-trips exactly.
- Merge and Replace run in one `withTransaction`. Uids are de-duplicated inside the file and against the phone.
- The import stream is capped and closed (`use`).
- Delete all is one transaction, and the draft is cleared.
- Notifications:
  - the `PendingIntent` is `FLAG_IMMUTABLE`;
  - the channel is IMPORTANCE_LOW and silent;
  - `setTimeoutAfter` cleans up after process death;
  - the notification is cancelled in `onCleared`, `close()` and on every exit from a rest;
  - a `SecurityException` is caught;
  - the permission is checked before posting.
- Keep-screen-on is set on the player's view and cleared in `onDispose`.
- The draft writer is conflated and ordered. Clear lands after the last write, and the writer stops when the channel closes.
- `SavedStateHandle` plus the `session_draft` table cover process death and an app swiped away.
- e1RM: Epley/Brzycki with reps capped at 12. PRs need a baseline.
- Weeks are Monday-based and days come from `LocalDate` in the zone, used the same way in core and the UI.
- Hindi plurals cover `one` and `other`, and placeholders match English; all 537 strings are present.
- There is no logging of personal data, and `INTERNET` is still removed.
- R8: kotlinx-serialization 1.9 and Room 2.7 ship their own consumer rules, and CI builds the shrunk release. Consider a release-APK smoke test that restores a draft and imports a file, since only the JVM tests run the serializers.
- Accessibility:
  - set rows merge into one node, as B9 asks;
  - the rest live region announces only at the start, at 10 s and at the side switch;
  - timer numerals are not live regions;
  - charts have descriptions and table views.
