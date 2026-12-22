# rc2 recheck (wip/rc2 @ 8c9b276)

**Verdict: PASS** (0 blockers, 0 majors, 3 nits). CI run 51017045507 green on 8c9b276.

## Findings from rc2-code-review.md / rc2-tests.md

1. **GPU crash loop (major): fixed.** `ProcessorSwitch.open()` writes the `gpu_trying` mark (no_backup, `FileGpuMarks`)
   before `create(GPU)`, for Automatic and for a GPU picked by hand. Cleared only when: create throws (Java), the
   GPU detector is closed cleanly (`open()` swap or `closeNow()` from `onCleared`), or it has answered `PROVEN`=5 times
   with the chooser settled. `GpuCrashGuard.start` at the next start turns a leftover mark into a sticky `gpu_crashed`
   mark: Automatic → CPU (saved), manual GPU → Settings set to CPU (may be picked again, tried under the mark).
   All mark IO runs on the coach executor (`switch()` is built there, `gpuTrying` and `closeNow` run there);
   `FileDeviceMarks` now reads its file once and caches it. Tests: `ProcessorSwitchGuardTest` (leftover mark, manual
   crash, file marks, set/clear order, create failure, clean close).
2. **Push-up lockout (major): fixed.** `PushUp.rest` back to 155, matching kdoc and research doc; test
   `pushUpLockoutStaysAt155` (asserts the constant only; fine since the value is reverted, not changed).
3. **Tester bugs: fixed, `@Ignore` removed** (no `@Ignore` left in app/core tests):
   late GPU answer (generation + `staleUpTo` + source check), slow GPU kept when CPU slower (budget rule removed,
   CPU timed instead), Health Connect on Android 9-13 without the app → NOT_INSTALLED (package check; `<queries>`
   already lists the provider).
4. **Minors 3-5, 7, 9 also addressed**: stale answers, late GPU failure (15 in a row) and Retry → CPU, no mid-set
   swap, form trend `flowOn(Default)` + off-main remember, device mark cached.

## New code checked, no bugs found

- Generation tagging: `detach()`/`attach()` bump the generation and set `staleUpTo = lastOffered`; answers checked by
  source identity and by frame time (uptimeMillis, monotonic, so new frames are never dropped); `judge()` drops a
  queued answer whose generation is old. `self` in `MediaPipeLandmarker.create` is set before any `detectAsync`.
- Slow-GPU timing: GPU fast (≤30 ms) settles GPU; otherwise CPU timed and the faster kept, GPU on a tie.
- Never swap mid-set: only timing steps are held while counting; failure steps still swap (tested).

## Nits (no action needed for rc2)

- A. If the CPU-probe step comes while counting, the chooser stays in CPU_PROBE with the GPU active for that
  screen, so nothing is remembered and the GPU mark is not cleared until the clean close; the next session probes
  again. Intended per test `automaticNeverSwapsDetectorsOnceCounting`.
- B. An unproven GPU (first ~2-3 s, or the case in A) whose process is killed by the system in the background, with
  no `onCleared`, reads as a crash next time → CPU for good on that phone. Safe side; note it in
  docs/real-phone-tests.md if seen.
- C. `HealthConnectSync.status()` now does a `getPackageInfo` call; keep it off hot UI paths (one binder call, not
  per frame).
