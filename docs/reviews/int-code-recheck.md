# Kinetry integration re-check (code)

Branch `wip/integrate` at `8bbf074`, after the fix round and the three-way merge of the logic fixes, the UI fixes and the Hindi content. The repo was not changed. The only throwaway output is under `/tmp/kint-tests`.

Paths are relative to `app/src/main/java/app/klabs/kinetry/` unless they start with `core/` or `app/`.

## Verdict: PASS

**Counts:** 0 blockers, 0 majors, 7 minors, 7 nits.

All 27 earlier findings are fixed, except #13, which is partly fixed and was minor before. All 11 tester bugs are fixed: their tests have no `@Ignore` left, and they pass.

## How this was checked

- **Core tests (run here):** 396 tests, 0 failed, 1 skipped. The skipped test is `GlyphSheetTest.renderSheets`, which only runs on request.
- **CI on `8bbf074` (run 50705386878):** green. It covers:
  - the app unit tests (Robolectric);
  - the debug APK;
  - the shrunk R8 release APK;
  - the check that the merged manifest has no INTERNET permission;
  - the screenshots.

  There is no Android SDK here, so the app tests were not run locally.
- **Merge:** each conflict resolution was read with `git show --remerge-diff` for both merges:
  - `core/.../log/Player.kt`;
  - `ui/player/PlayerViewModel.kt`;
  - `ui/screens/ExerciseDetailScreen.kt`;
  - `ui/screens/ProgressScreen.kt`;
  - `data/AppContainer.kt`.

  No behaviour was lost. Each side's changes were kept:
  - Logic side: clamped `restRemaining`, the Log-set guard, `act()`, the save `Mutex` and uid, `restKey`, the unfinished-workout logic.
  - UI side: rest pause/resume, `extendTimer` with `extraMs`, `includedNext`, the per-metric sparkline, range-aware periods.
  - Both sides together: a paused rest is skipped by the clock-back re-anchor in `step()`, and pause and resume go through the clamped `restRemaining`.
- **Resources:** 665 string, plurals and array keys in `values` and 665 in `values-hi`. None are missing or extra, placeholders match, and every plural has `one` and `other`.
- **Network:** a grep found no `HttpURLConnection`, OkHttp, `URL(`, Socket, Retrofit, Ktor or WebView. The only `https://` is the Play Store fallback in a VIEW intent (`ui/KinetryApp.kt:113`), and `INTERNET` and `ACCESS_NETWORK_STATE` are removed in the manifest.
- **Room:** still version 1. `schemas/.../1.json` matches the entities:
  - `source` is TEXT NOT NULL through the new `Converters`, so the identity hash doesn't change;
  - the unique index on `uid` is still there;
  - `insertSets` is a plain `@Insert` (ABORT);
  - undo uses `@Upsert`;
  - `DbMigrationTest` is present.

## Earlier findings (m2-code-review.md)

| # | Status | Notes |
|---|---|---|
| 1 Stepper repeat loop stuck | Fixed | The repeat job runs inside the gesture's `coroutineScope`, with `try/finally { job.cancel(); pressed = false }`, `pointerInput(Unit)` and `enabled` read through `rememberUpdatedState` (`ui/kit/Inputs.kt:122-158`). `KitInteractionTest` covers it. |
| 2 Double save | Fixed | `saveLock` Mutex; a uid made once and persisted; `TrainingRepository.save` returns the existing id for a known uid; `requestSave` in `viewModelScope`; a busy, disabled button; a failure sets `saveFailed` and the toast offers Try again. See N2 for a narrow gap. |
| 3 Double Log set with rest 0 | Fixed | A 600 ms guard in the VM (`lastLogAt`, reset by any other action and set when a hold logs itself). Core also has `logSet(debounceMs)`. |
| 4 New workout overwrites the unfinished one | Fixed, with a gap | Nothing is written to the draft until the first set; an `unfinished` sheet asks first, and dismissing it resumes the old workout. One gap after process death (N1). |
| 5 Records quadratic, main thread | Fixed | One pass with `PrDetector.Tracker`: 18,000 sets in 17 ms in the test. `rememberOffMain` moves Today and Progress off the main thread (nit N12). |
| 6 Reorder actions unreachable | Fixed | The actions go on the item's own focusable row (`ui/kit/Reorder.kt:95`, `PlayerScreen.kt:944`, `PlanBuilderScreen.kt:344`). |
| 7 Import/export on main | Fixed | `LogTransfer`: builds and parses on Default, streams JSON with `encodeToStream`, writes CSV row by row, buffered. |
| 8 Wall-clock timers | Fixed | `MonotonicClock` (wall time anchored once, then advanced by `elapsedRealtime`), and `restRemaining` is clamped to the rest's length. |
| 9 No rest-over signal | Fixed | A "Rest over" channel (HIGH, vibration only, can be turned off in Settings). An alarm on `ELAPSED_REALTIME_WAKEUP` fires even if the process is frozen. Holds, work blocks and side switches get an ongoing chronometer. |
| 10 Alert for an expired rest on load | Fixed | `load()` alerts only when `restRemaining > 0` (but see nit N7 for `resumeUnfinished`). |
| 11 Background wake-ups and 10 Hz redraws | Fixed | The VM ticks only while timed. The route's clock runs only while STARTED, and `now` is passed as a function. `PlayerEnv` and the permission check are remembered. |
| 12 Stale settings in the VM | Fixed | `settingsFlow` is the app's `SettingsStore`. |
| 13 Background catch-up logs full holds | Partly | Holds still log both sides at full target after time away, but the countdown now shows in the ongoing notification. Still minor; carried as M13 below. |
| 14 CSV formula guard | Fixed | Core test `csvDefusesSpacedAndTabbedFormulas`. |
| 15 Export file handling | Fixed | Tries `"wt"` then `"w"`; deletes the document on failure; buffered. |
| 16 Delete all and import cancelled by Back | Fixed | Run in `AppScope.async{}.await()` (nit N9 on the settings update). |
| 17 Import checks | Fixed | Byte-order mark, duplicate plan names in one file, note length, future start times, bad plan items: all tested. |
| 18 Export loses plan links; Replace leaves a broken active plan | Fixed | Plans keep their file id when it is free; sessions and the active plan follow it; `activePlanAfterImport` clears a custom plan that is gone. |
| 19 Set gaps, empty sessions | Fixed | `closeGap` and `openGap` in a transaction; empty sessions are left out of `history`. |
| 20 Minutes inflated after a resume | Fixed | The gap counts as a long rest (`aWorkoutLeftOpenCountsTheGapAsALongRest`). |
| 21 Backup rules | Fixed | The draft is in `no_backup/session_draft.json` (moved from the old Room table on first read). The stray exclusion and the wrong comment are gone. |
| 22 Hard-coded English | Fixed | Day names are stored blank and labelled from resources. Titles use `session_title_two` and `session_title_more`. The builder's internal "Day A" keys are shown through `dayLabel`. |
| 23 Room gaps | Fixed | See "Room" above. |
| 24 Sparkline mixes units | Fixed | `metricOf` plus `bestOf(sets, kind)`, so one metric per screen. |
| 25 Today fixed at start | Fixed | `DateTicker`: midnight, `DATE_CHANGED`, `TIME_SET` and `TIMEZONE_CHANGED`, with a not-exported dynamic receiver (system broadcasts still arrive). |
| 26 Production builds a test database | Fixed | `training` is required, and nothing in `ui/` calls `inMemory`. |
| 27 No way back after notifications are declined | Fixed | A Settings row opens `ACTION_APP_NOTIFICATION_SETTINGS` and re-reads the state on resume. |

**Tester bugs (m2-tests.md) 1–11:** no `@Ignore` is left in `app/src/test` or `core/src/test`. The core tests pass here and the app tests pass in CI. Bug 10 (Add set during a rest) is covered by `restKey`, which includes `nextSets`.

## Notifications, alarms, receivers

- **PendingIntents:** all three are `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`:
  - the activity intent, request code 0;
  - the over-broadcast, request code 1, explicit to `RestOverReceiver`.
- **Receivers:** `RestOverReceiver` is `exported="false"`. The `DateTicker` receiver is registered with `RECEIVER_NOT_EXPORTED`.
- **Exact alarms:** neither `SCHEDULE_EXACT_ALARM` nor `USE_EXACT_ALARM` is declared.
  - On API 31 and up, `canScheduleExactAlarms()` is false, so the code falls back to `setAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP)`, which is inexact.
  - Below 31, `setExactAndAllowWhileIdle` needs no permission.
  - A `SecurityException` is caught.
  - This is the right choice for an offline fitness app and needs no Play declaration.
- **Alarm lifecycle:**
  - the alarm is cancelled on every `restEnded`, including pause, skip, save, discard and `onCleared`;
  - it is set again on resume and on ±15 s;
  - it runs on the elapsed-realtime clock, so a wall-clock change can't move it.
- **Chronometer:** set as wall now + time left on the player's clock, so it is right at the moment it is posted (nit N14 covers a clock change after that).
- **Background and foreground:**
  - The over-alert is posted only when the app isn't in the foreground (`getMyMemoryState`).
  - Re-posting on the same id with `setOnlyAlertOnce` means the alarm and the tick never buzz twice.
  - `restStarted` cancels any over-alert left showing.
- **Permission:** POST_NOTIFICATIONS is checked before every post, and the `SecurityException` is caught.

## Minors (new or remaining)

### N1. After process death the unfinished prompt is lost, and the waiting workout can then be overwritten or deleted
- **Where:**
  - `ui/player/PlayerViewModel.kt:269-276`: `_unfinished` is only worked out when `saved == null`;
  - `:442-444`: `persist`;
  - `:568-572`: `close()` always sends `Write.Clear`.
- **Problem:**
  1. Workout A, with sets, is waiting as the draft. The user starts B, and the "Resume or discard?" sheet is up. `load()` has already put B in the SavedStateHandle.
  2. The process is killed while the sheet is open (app in the background on a low-end phone).
  3. On restore, `saved` is B, so `onDisk` is never read and no prompt appears; `ownsDraft` stays false.
  4. If the user logs a set, A's draft is overwritten with no question.
  5. If the user goes Back, Finish, Leave instead, `close()` clears A's draft.

  The data loss is real, but it needs process death while a modal sheet is open, so this is minor. Fix it before testers get builds.
- **Fix:**
  - In `load()`, read `onDisk` whenever `!ownsDraft` and the saved state has no sets. Set `_unfinished` when `onDisk` has sets and its `uid` or `startedAt` differs from the saved state's.
  - In `close()` for discard, send `Clear` only when `ownsDraft`.
  - Test: put B in the handle, put A on disk, rebuild the VM, and expect the prompt; Leave keeps A.

### N2. Save isn't app-scoped, and a saved session whose draft wasn't cleared drops later sets
- **Where:**
  - `PlayerViewModel.kt:551-555`: `requestSave` uses `viewModelScope`, but its KDoc says "leaving the screen can't cancel it";
  - `:568-573`;
  - `data/TrainingRepository.kt:69`.
- **Problem:**
  1. The VM is cleared, or the Clear write fails (`runCatching` in the writer), after the insert has committed but before `close()` finishes.
  2. The draft is left behind with the saved session's uid, and Today shows "Unfinished workout" for a session that is already saved.
  3. If it is resumed and more sets are logged, Save finds the uid and returns the old id. The new sets are dropped without a word.

  The window is narrow, because Back is blocked while saving.
- **Fix:**
  - Run save plus clear in `AppScope`, like `LogTransfer`.
  - In `load()` (and in Today), drop a draft whose `uid` is already in the log.
  - Or, when Save finds the uid with fewer sets, add the missing sets.

### N3. Pausing a side switch leaves its notification counting down
- **Where:**
  - `PlayerViewModel.kt:422` builds the SWITCH `TimerInfo` with `running = true` and `elapsed = now - startedAt`, and ignores `pausedLeftMs`;
  - the pause button shows for any `Resting`, side switches included (`PlayerScreen.kt:734`).
- **Problem:** the lock-screen chronometer reaches 0 and goes negative while the switch is paused.
- **Fix:** do one of:
  - use `running = p.pausedLeftMs == null` and `elapsed = total - restRemaining`;
  - or hide Pause during a 5 s switch.

### N4. A paused rest drops its notification, and the VM keeps ticking 4 times a second
- **Where:** `PlayerViewModel.kt:259`. `isTimed` counts a paused `Resting`, so the loop wakes every 250 ms for as long as the rest is paused, in the background too.
- **Problems:**
  - the ticks do nothing while the rest is paused;
  - pausing calls `restEnded()`, so the lock screen shows nothing until Resume.
- **Fix:**
  - in `isTimed`, require `pausedLeftMs == null`;
  - optionally post the timer notification as paused ("Rest paused"), as holds already do.

### N5. "My next workout" isn't cleared when such a workout is saved after a resume
- **Where:** `PlayerViewModel.kt:298, 306-309, 537`.
- **Problem:**
  - Whether the session took the next-workout moves is only known through `launch == Next` and `includedNext`, and neither is in `PlayerState`.
  - A Next workout, or a plan day with added moves, that is resumed from Today after the app closed is saved without emptying the list, so the same moves are offered again.
  - A `Resume` with no draft builds the Next list without setting `includedNext`.
- **Fix:** add `includesNext: Boolean` to `PlayerSource`, set it in `build()`, and test it on save, `resumedOther` included.

### N6. After a language switch, the player and Today keep some old-language text
- **Player:**
  - Where: `ui/player/PlayerRoute.kt:58-67`; `PlayerViewModel` `restInfo` and `showTimer`.
  - Problem: the ViewModel keeps the `ContentRepository` it was made with. It outlives the activity a language switch recreates, so rest and timer notifications keep the old language's exercise names until the player closes. The screen itself uses the new content through `PlayerEnv`.
  - Fix: pass `content: () -> ContentRepository`, or the AppViewModel flow.
- **Today:**
  - Where: `ui/KinetryApp.kt:190`.
  - Problem: the `insight` keys leave out `repo`. After the switch, the first composition can still hold the old repo, because content loads asynchronously, and the insight then stays in the old language until the history changes.
  - Fix: add `repo` (and `names`) to the keys.

### M13 (carried). After time away, holds are still filled in as if completed
- **Where:** `core/.../log/Player.kt:398-405`.
- **Problem:** a one-sided hold still logs both sides at the full target after the app has been in the background.
- **What improved:** the ongoing notification now shows the countdown.
- **Fix (as before):** cap catch-up at the side in progress.

## Nits

- **N7.** `resumeUnfinished()` (`PlayerViewModel.kt:347-351`) alerts before any tick. An old workout whose rest has already ended flashes a rest notification for about 250 ms. Run `Player.tick(other, d.clock())` first.
- **N8.** Backup restores DataStore, and `notificationsAsked = true` with it. On a new phone the permission was never granted, so the player never asks; only the Settings row can turn it on. Keep that flag in `no_backup/`, or ask again when the permission is missing after a restore.
- **N9.**
  - `LogTransfer.import` and `deleteAll` run in `AppScope`, but their settings change goes through `AppViewModel.updateSettings`, which uses `viewModelScope`. That last step can still be cancelled.
  - An import over 20 MB is reported as "not JSON". Give it a "file too large" error.
- **N10.** `AppContainer.content()` reads `loaded` outside the lock without `@Volatile` (`data/AppContainer.kt:58-64`).
- **N11.** The `FileDraftStore` migration clears the old Room draft even when writing the file failed (`data/DraftStore.kt:52-57`). The draft is then lost on the next start. Clear only after a successful write.
- **N12.** `rememberOffMain` works out the first value on the main thread (`ui/OffMain.kt:24`), so opening Progress with a long history still pays for one build in composition. Records are now about 17 ms for 18,000 sets, so this is acceptable. Consider an empty first frame or a placeholder above about 500 sessions.
- **N14.**
  - A wall-clock change mid-rest leaves the rest notification's chronometer off, because it isn't posted again on `TIME_SET`. The alarm and the in-app timer stay right.
  - Turning "Rest over" off mid-rest doesn't cancel the alarm already set.

## Also checked and fine

- **Threads:** all state changes run on Main.
  - The draft writer is a conflated channel on IO that receives only JSON strings.
  - `close()` sets `closing` before it sends Clear, so no Save can replace it, and it waits for Clear to land.
  - `onCleared` closes the channel after the last write.
  - A second Save waits on the Mutex and returns `savedId`.
  - Discard takes the same lock.
- **`MonotonicClock`:** made once per ViewModel, so a reload re-anchors to the wall clock. Drafts, sessions and set times stay close to epoch times.
- **`FileDraftStore`:** writes go to a temporary file and are renamed into place, under a Mutex, with an in-memory `StateFlow` for Today.
- **R8:**
  - `PlayerState` and the sealed `Phase` use kotlinx-serialization's generated serializers, and the library's consumer rules keep them;
  - Room and the manifest receiver are covered by generated rules;
  - MediaPipe is kept by hand;
  - CI's shrunk release build passes.

  A release smoke test that restores a draft and imports a file is still worth adding.
- **Hard-coded text:** apart from the separators `·`, `×` and `−` and plain numbers, user-visible text comes from resources. Notification text and channel names come from resources too.
- **Locale reload:** the content is reloaded per language; a stale load can't overwrite a newer one; `CueText` is keyed by locale; there is a `locales_config`. Other phone languages fall back to English content.
