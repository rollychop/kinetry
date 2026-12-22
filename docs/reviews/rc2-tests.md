# rc2 tester report (branch wip/rc2-tests = wip/rc2 + tests only)

No main code changed. Commits by Rohit only.

## Tests added (8 files, 61 tests)

Core (run locally, `tools/core-test`): 476 tests, 0 failures, 1 skipped (pre-existing glyph sheet).
- `core/.../coach/Rc2LungeSquatTest.kt` (10): alternating lunges L/R tallied per leg (15/30 fps, far leg 0.9 / 0.3 / 0.2–0.5); same leg repeated (both legs); far leg as the front leg hidden all set (vis 0.1) tallies the far leg; 1% landmark noise; walking gait and fast high knees count 0; reset forgets last front leg; squats still count at 15/30 fps with 1% noise; 2 noisy far-knee frames still not "both knees bent"; box step-down with dim far leg at 15/30 fps = 0.
- `core/.../log/CameraFormRc2Test.kt` (11): no camera data / holds only → no series; flagged-only set; range starts on the Monday and ends today; IST vs UTC day edge; two sessions per day; per-move series; rounding; 2-session and 7-session insight, rise threshold inclusive; empty series; SESSION_COUNT text.
- `core/.../content/Rc2NewContentTest.kt` (6): all 51 new exercises load; en + hi text (name, steps, cues, safety); glyph drawable (finite points, 2–4 keyframes, valid override frames); 6 new plans reference real exercises, perSide only on two-sided moves, Hindi names; no duplicate names (en, hi, Hindi plan names).

App (CI, Robolectric): 336 tests run, 3 failed = the 3 bug tests below, now @Ignore'd.
- `camera/ProcessorSwitchRc2Test.kt` (16): medians exactly at 60 / 61 / 30 / 31 ms; GPU-CPU tie keeps GPU; 2 s with < 8 answers waits; even-count median; remembered GPU that no longer starts or fails 5× moves memory to CPU; manual CPU/GPU ignores memory and is never remembered; 4 fails then an answer keeps GPU; device key with "|"; switch: middling GPU beats CPU → GPU reopened and remembered, GPU that stops starting falls back to CPU, remembered slow GPU not re-timed.
- `camera/VoiceEngineRc2Test.kt` (6): default engine with a Hindi voice speaks itself; only English → try Google for Hindi; network/undownloaded voice = no voice; unknown default / no engine list / failed default.
- `camera/Cam2EdgesRc2Test.kt` (8): X2 error in flight ends End once, End past busy timeout doesn't wait, no frames after End; X3 same entry other move → MovedOn, old JSON matched by entry, no current entry; X4 Retry after give-up, Retry after close closes the new detector; X5 unpadded/heap rows, too-small buffers refused.
- `data/HealthConnectRc2Test.kt` (8): stable client record id across rewrites/edits, different id per session; DST offsets at each end; title cut to 100, type by most sets; end before start; empty session never written; permission not granted → no write, no throw; Android 13 with the provider package but no service → not available.
- `data/ProcessingSettingsRc2Test.kt` (2): defaults; Processing + Automatic's per-phone result + Health Connect round-trip; manual choice clears memory.

Health Connect note: `HealthConnectSync` builds its own client, so a fake client can't be injected; the not-installed / denied paths are tested against Robolectric's phone instead. Consider a client parameter to allow a fake.

## Bugs (ignored tests that demonstrate them; each failed on CI before @Ignore)

1. `ProcessorSwitchRc2Test.aLateGpuAnswerIsNotCountedForTheCpu`: an answer from the GPU detector that arrives after the switch to the CPU is judged as a CPU answer (`ProcessorSwitch.judge` uses `active`, not the detector that answered). Low impact with the default 8-sample median; shown with probeMs 0 / minSamples 1.
2. `ProcessorSwitchRc2Test.aSlowGpuIsKeptWhenTheCpuIsSlowerStill` (BUG? / design): a GPU over the 60 ms budget is dropped for the CPU without timing the CPU, even when the CPU is slower (GPU 70 ms vs CPU 160 ms → CPU kept and remembered). Matters on low-end phones.
3. `HealthConnectRc2Test.androidThirteenWithoutTheAppIsNotInstalled`: on Android 9–13 without Health Connect, `getSdkStatus` returns UPDATE_REQUIRED, so the row says "Health Connect needs an update" instead of "isn't on this phone".

Lunge/split squat and squat changes: no bugs found in the cases above.
