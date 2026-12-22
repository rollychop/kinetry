# rc2 code review (wip/rc2 @ 0ab7570)

**Verdict: FAIL** (0 blockers, 2 majors, 7 minors/nits)

Checked: merge seams (SettingsStore, SettingsScreens, PlayerRoute, KinetryApp, MainActivity, AndroidManifest), en/hi strings
(no duplicates, no missing keys, format args match), GPU switch and fallback, squat/lunge counters, Health Connect
(write-only permission, rationale activity + Android 14 alias with START_VIEW_PERMISSION_USAGE, `<queries>` package,
no reads, clientRecordId upsert, not-installed / revoked states), backup rules, form-trend query, content validation
(ContentRepository.validate still asserted; CI content-build check green).
Core tests: pass. CI run 51005675002: unit tests, debug APK, release check, "No INTERNET permission in the merged
manifest" and shrunk release all green and screenshots: run completed success.

## Majors

1. **MAJOR: GPU crash loop risk on Automatic (the default).** `app/src/main/java/app/klabs/kinetry/camera/ProcessorSwitch.kt:62`.
   Automatic with nothing remembered starts every phone on the GPU. `runCatching` catches Java exceptions only; a native
   crash in a vendor GL/OpenCL driver (SIGSEGV/abort, known on some Mali/Adreno/PowerVR phones with MediaPipe's GPU
   delegate) kills the process before `remember()` runs, so every camera open crashes again and the user can only get
   out by finding Settings → Processing → CPU. Before rc2 the default was CPU.
   *Fix:* before creating a GPU detector while Automatic is still probing, write a `no_backup/` mark (the existing
   `FileDeviceMarks` pattern, keyed with `ProcessorMemory.deviceKey()`), and clear it once the chooser settles. If the
   mark is still there at the next start, treat the GPU as failed (remember CPU for this phone). Add a unit test for
   "leftover mark → CPU". Or keep CPU as the default until the real-phone list covers the GPU path.

2. **MAJOR: push-up lockout tightened without a word.** `core/src/main/kotlin/app/klabs/kinetry/core/coach/Thresholds.kt:74`
   (`PushUp.rest` 155 → 160, in ce7cd30 "split squat…" commit). The commit message, the `PushUpCoach` kdoc
   (`RepCoaches.kt:224`, "rest ≥ 155°") and `docs/research-pose.md` all still say 155. A rep now ends only once the
   elbow reaches 160°, so people who lock out at 155–159° (common with soft elbows or a noisy far arm) lose reps,
   which is the "reps don't count" complaint this release is meant to fix.
   *Fix:* revert to 155, or keep 160 only with a reason in the commit, the kdoc and research doc, and a push-up test
   at a 156–158° top.

## Minors / nits

3. **Minor: results from the old detector are judged as the new one.** `ProcessorSwitch.kt:171` / `CoachPipeline.kt:306`.
   `judge()` reads `active` when the posted block runs, not when the result was made. Results/errors the closed detector
   delivers during `close()` run after `open()` and count as the new processor's samples (a GPU timing in the CPU probe);
   they also clear `busySince` for the new detector's in-flight frame. *Fix:* give each attached landmarker a generation
   number, pass it with `onResult/onError`, and drop answers from a detached one.

4. **Minor: a GPU that fails after its first success never falls back.** `ProcessorSwitch.kt:102` + `CameraCoachRoute.kt:243`.
   `error()` only counts failures before any success; with Automatic remembered = GPU, a driver that starts failing
   mid-session leads to `detectorFailed`, and Retry doesn't recreate the detector (`processors.running` is still true).
   *Fix:* on Retry after `detectorFailed` with `active == GPU`, switch to the CPU (and remember it under Automatic).

5. **Minor: Automatic's first run swaps detectors mid-set.** `ProcessorSwitch.kt` (GPU probe → CPU probe → maybe GPU).
   Each swap reloads the model (GPU init can take 1–3 s); if the person is already repping, frames are lost and the
   filter resets across the gap. *Fix:* hold a switch until the set ends (or until the coach is back in SETUP), or
   probe only during setup/countdown.

6. **Minor: verify Health Connect in the shrunk release on a phone.** No app-side keep rules for `connect-client`;
   it relies on the library's consumer rules (its shaded proto classes have been stripped by R8 full mode before).
   CI only proves it builds. *Fix:* add "turn on Health Connect, finish a workout, see it in Health Connect" for the
   release APK to `docs/real-phone-tests.md`; if it fails, keep `androidx.health.platform.client.proto.**`.

7. **Minor: form trend recomputed on every recomposition.** `ProgressScreen.kt:286`, `TrainingRepository.kt:62`.
   `CameraForm.series` (group/sort over every camera result ever) runs inside the LazyColumn builder without `remember`,
   and the repository `map` has no `flowOn`, so mapping runs on the main thread. Fine at today's sizes. *Fix:*
   `remember(cameraForm, today, range, filter, zone)` and `.flowOn(Dispatchers.Default)` like `history`.

8. **Nit: Health Connect metadata.** `HealthConnect.kt:64`. Player sessions are timed live, so
   `Metadata.activelyRecorded(...)` fits better than `manualEntry`. `clientRecordVersion` is fixed at 1, so a session
   edited later in Kinetry never updates in Health Connect (documented "stays there" for deletes; edits aren't mentioned).

9. **Nit: disk read on the main thread.** `SettingsStore.kt:208`. `settingsFrom()` calls `File.exists()` on every
   settings emission, in the collector's context (Main). StrictMode will flag it. *Fix:* read the mark once into memory
   (lazy) and update that copy when it is written.

## Looked at, no issue found

- Manifest: `WRITE_EXERCISE` only; rationale activity exported for `ACTION_SHOW_PERMISSIONS_RATIONALE`; alias guarded by
  `START_VIEW_PERMISSION_USAGE` with `HEALTH_PERMISSIONS` category; `<queries>` for the provider package;
  `uses-native-library` OpenCL entries all `required="false"`. CI's merged-manifest check confirms no INTERNET.
- HealthConnectSync: every call guarded; no-op when off, no sets, not installed, or permission revoked; row re-reads on resume.
- Backup: Health Connect setting and Automatic's choice ride in DataStore (backed up) but the choice is device-keyed and
  writes need a fresh grant on the new phone; `notificationsAsked` now gated by a `no_backup` mark.
- Squat hip-return check and 3-frame both-knees debounce; lunge/split-squat held knees, per-leg vote, setup-only gate.
- TTS engine choice (default engine respected, Google only when default lacks the language; shutdown races handled).
- End waits for an in-flight detection with a timer and a single `flushEnd`; HandBack ties camera sets to the entry.
- Strings en/hi: no duplicates, parity complete, format arguments match.
