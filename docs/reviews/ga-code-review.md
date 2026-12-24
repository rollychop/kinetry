# Code review: guided mode G-A (wip/guided)

Reviewer: strict code reviewer. Date: 2026-12-23.
Scope: `origin/main...origin/wip/guided` (code 9bd0eda, docs c0eed8f, CI green), against `reviews/guided-mode-critique.md` (R1–R17, G-A acceptance) and `research/guided-mode.md`. Read-only, no commits. Some findings were confirmed with a throwaway JVM probe test in a scratch clone (deleted afterwards).

## Verdict: **FAIL**

F1–F3 block the merge. F4–F7 should be fixed in the same round. F8–F17 are minor and can go to docs/TODO.md.

What is solid:
- The state machine's core: a restored draft and ON_STOP both hold the guide (rotation excluded), so Resume never starts anything by itself. Rep sets never log by timeout in any mode. Ask's Done in a rest skips it, and Auto ignores it.
- GUIDED sets are decode-safe: drafts read unknown sources as manual, and Importer refuses them. The Room converter is right. GUIDED sets are listed on the finish sheet, and the finish sheet's Save is the only save path. The edited-down progression test is meaningful.
- The bed holds no audio focus. Speech ducks it 8 dB with an 80 ms ramp. The track runs at the device rate.
- The MediaSession runs only while visible, guided and opted in, and is released at Done or stop.
- Brightness is a window attribute. The burn-in shift is in.
- No new permission or FGS (the manifest is untouched). The existing cue-golden files are untouched.
- The Hindi lines have no first-person verbs.

## Findings

### Blocking

**F1. High: hands-free lead-in speech collides and gets cut off at every pose change in a `restSec 0` flow (acceptance 1).**
- Where: `core/.../cue/GuidePlan.kt:67-84`; `PlayerCuePlan.kt:121` (in Ready, the existing `afterHold` still plans "And release. Next up: X").
- The scheduler flushes speech and never queues it. Probe: Full + Auto, the second pose (Warrior two), 8 s lead-in:
  - `g:lead0` "Next: Warrior two, 45 seconds." at +0.40 s, ends +2.58 s;
  - `v:release` "And release. Next up: Warrior two." at +0.62 s cuts it off after 220 ms;
  - `g:lead1` "Get into position." at +2.88 s clips the release line;
  - `g:ready` "Get ready." at +3.50 s cuts "Get into position" about 0.8 s early;
  - the 3-2-1 burst starts at +5.0 s.
- The result is the next move said twice and three clipped lines. Hindi lengths make it worse. The same happens in Ask (the `askstart` prompt follows `lineAt`).
- The R15 test only checks the session's first lead-in (12 s, no `afterHold`).
- Fix:
  - When the guide's lead-in speaks in Ready after a hold, drop the guide's `nextLine` (or reduce `afterHold` to "And release.").
  - Place "Get ready" after `lineAt`, and only if it ends `GAP_MS` before the burst, the way `rest()` already does.
  - If the lines don't fit, lengthen the lead-in or drop P2 lines.
  - Add a golden test: for the 2nd and 3rd poses (and an Ask flow), no two planned lines overlap (`at + span + GAP ≤ next.at`) and none enters the burst. Run it with EN and HI-length estimates.

**F2. High: the Air bed hard-cuts on every stop, which fails acceptance 4's "no click".**
- Where: `app/.../audio/SessionAudio.kt:157-168` and `:146-149`.
- When `pcm == null` (timer paused, 3 s before the end, skip, Done), `src` drops to 0 at once while `gain` is still ramping. That is a step from bed level to silence at an arbitrary phase.
- On a jump, `fadeOut` covers only one 20 ms chunk of a 30 ms ramp (it ends at about 0.33 gain) and then sets `gain = 0`, which is a second step.
- On a bed change (`k != key`), there is no fade-out at all.
- `stop()` does `pause()`/`flush()` with no fade.
- Fix:
  - Keep the last `pcm`/`pos` while `gain > 0` and ramp to 0 over the full 30 ms, across chunks.
  - Fade the old bed out before switching to a new one.
  - Fade 30 ms before releasing on stop.
  - Move the mixer (gain, duck, jump) into `:core` as a pure class. Add a JVM test: the largest sample step at stop, pause, jump and bed change stays under the same threshold the synth's turn test uses.

**F3. High: Back on the hands-free screen ends the workout.**
- Where: `ui/player/PlayerRoute.kt:171` (`BackHandler { vm.finish() }`); `HandsFree.kt` has no BackHandler.
- In Pocket, an edge back-swipe from fabric or a key press finishes the session: the finish sheet opens and Full says the summary. On Back from the finish sheet, the guide is cleared, so Auto stalls.
- Fix: add `BackHandler(enabled = true)` inside `HandsFreeScreen`: Floor closes the hands-free screen, Pocket swallows Back. Add a Robolectric test for each mode.

### Should fix

**F4. Medium-high: Full now speaks guide lines in Manual workouts.**
- Where:
  - `GuidePlan.kt:48-53`: `rest()` and `summary()` are gated on `full` only, not on `s.guide`;
  - `CueEngine.kt:280` always passes `guideOptions`;
  - `PlayerVoice.kt:128-130` builds the hold voice with guide lines for strength-only sessions whenever the level is Full;
  - `PlayerCuePlan.kt:313` changes the done line.
- Probe: a Manual push-up set at Full plans "Set done, 10 reps. Rest 1 minute." and "Get ready.". Existing Guided users (relabelled Full) also get "Workout complete…", and the M-V done line loses "Well done".
- This contradicts the Settings copy ("…and **with hands-free**, the next move, sets, counts and rests"), "Manual = today's player", and the intent that the M-S/M-V timelines don't change (in tests the goldens never pass `guide`, but the app always does).
- `nothingNewInStandardWithoutTheGuide` only checks a fresh Ready state.
- Fix:
  - Gate all of `GuidePlan.plan`, and the `doneLine` change, on `s.guide != null`. Build the guide lines only when `setAdvance != MANUAL`, or Full plus guide.
  - Extend the test to Resting, Ready-after-hold and Done, for every `VoiceDetail`, with `voice.guide` set and `guide = GuideOptions()`. The plan must equal the pre-G-A plan.

**F5. Medium: existing Minimal and Standard users get a new sound they never picked.**
- Where: `data/SettingsStore.kt:326`. Every pre-G-A user who wasn't on Guided reads as `BreathStyle.AUTO`, and `GuidedSettingsTest.guidedBeforeGaKeepsTheBell` pins Standard → AUTO.
- After the update, every yoga or mobility hold plays a continuous Air bed, including for TalkBack users on Minimal. The session track also streams silence for the whole session (`PlayerRoute.kt:211`, `airChosen`).
- Fix: when the settings file exists without `breath_style`, read Guided → BELL and everyone else → OFF; use AUTO only for fresh installs. Or raise it as an owner decision. Update the test.

**F6. Medium: in Ask, the pause gesture starts the hold.**
- Where: `Player.kt:375` (`s.guide.held || s.readyAt == null -> resumeGuide`).
- A 1 s hold on the hands-free screen, or earphone play/pause, on a hold that is waiting for Done starts an 8 s lead-in. Probe: `readyAt` goes from null to +13 s. Ask must never start without Done (R1, R5).
- Fix: resume only when `held`. With `readyAt == null && !held`, hold the guide (or do nothing). Add a test.

**F7. Medium: the Air cycle is rendered on the audio thread.**
- Where: `SessionAudio.kt:141` (`cycle()` renders lazily inside `loop()`), buffer `:119` (`max(min, 80 ms)`).
- The first bed, and any mid-hold pace or style change (AUTO switching on a route change), runs `BreathSynth.render`:
  - 0.5–0.8 M samples, each with `pow` and `sin`;
  - about 14 MB of transient doubles from `out` plus the copy in `normalise`;
  - on the writer thread, behind an 80 ms buffer.
- On the 2 GB reference phone that means an underrun, which is audible on a mid-hold switch. R10 asked for a pre-render on `Dispatchers.Default`.
- `renderIsFastEnough` allows 500 ms on a desktop JVM, which is not the ≤ 150 ms phone target.
- Fix:
  - Pre-render (the pace × both Air styles) off-thread when the track opens or the settings change; the worker writes silence until the cycle is ready.
  - Normalise in place.
  - Use `Process.setThreadPriority(THREAD_PRIORITY_AUDIO)` instead of the Java `MAX_PRIORITY`.
  - Use a buffer of about 160–200 ms; latency is already compensated through `getTimestamp`.

### Minor

**F8. Low:** switching Auto → Ask during a lead-in keeps the pending start (`Player.kt:400`, `withAdvance` keeps `startAt`; the probe still starts at +12 s). Clear `startAt` for a non-strength entry in Ready when the mode becomes Ask.

**F9. Low:** a route change in the middle of a hold doesn't re-resolve AUTO until the next state change. `AudioDeviceCallback` only updates `route`, and `bedFor` runs only in `player()`. Re-post the bed from `lastPlayer` on a device change, after F7's pre-render.

**F10. Low:** Pocket shows "Paused · hold to resume" (`HandsFree.kt:239`), but a hold is swallowed in Pocket. Use Pocket copy, such as "Paused · unlock to resume".

**F11. Low:** in Floor, a 1 s hold (toggle) followed by a quick tap counts as a double tap. `detectTapGestures` has no `onLongPress` (`HandsFree.kt:160-169`), so resuming and then tapping can log a rep set. Use one detector, and ignore taps for the double-tap timeout after a long press.

**F12. Low:** TalkBack in Floor:
- the screen node has no `onClick`, so TalkBack's double-tap does nothing;
- the 2-finger double tap (R16) reaches us only when Earphone buttons is on (it needs the MediaSession).
- Add `onClick(doneLabel)` (or Pause), and record the limitation in `real-phone-tests.md`.

**F13. Low:** size is +132,284 B APK and +82,042 B AAB, against the critique's ≤ 60 KB (acceptance 9). It is within the 600 KB gate. Owner or critic to accept it; log it in TODO.

**F14. Low:** in Hindi `hf_pick_sub`, "सेटिंग्स, आवाज़, और में बदलें" reads "और" as "and". Use the app's actual Hindi labels with arrows, for example "सेटिंग्स → ध्वनि और आवाज़ → और विकल्प".

**F15. Low:** `SessionAudio.loop` builds two Strings per 20 ms chunk (`k` and the `cycle()` key) on the audio thread. Compute the key once in `setBed`.

**F16. Low:** if `AudioTrack.Builder` fails, `loop()` returns but leaves `running = true`, so `start()` never retries in that session. Reset `running` in a `finally`.

**F17. Low:** Previous ("repeat") replays `cues.caption.value`, which can be minutes old. Repeat only while `now < caption.untilMs + a few s`; otherwise replan the current state's last line.

## Recheck asks
- F1 overlap golden (EN and HI lengths).
- F2 mixer JVM test.
- F3 Back tests.
- F4 extended "Manual is unchanged" test.
- F5 migration test.
- F6 test.
- F7: worker never renders, plus a phone timing note.
- CI green.
- The size line restated.

## Fix round 1 (wip/guided f4c0df2 + affb774, CI green run 51469892189)

| # | Status | What changed |
|---|---|---|
| F1 | Fixed | `GuidePlan.ready`: one owner of the transition. Lead lines start after the timer's "And release" line; when the guide names the next move (with its target) the release is cut to "And release."; if that doesn't fit before the 3-2-1, the release keeps "Next up" and the guide doesn't repeat it. Lines are fitted (intro dropped first, then "Get into position"), "Get ready" only if it ends GAP before the burst. Goldens: `GuidedFixRoundOneTest` (Auto poses 1–4, Ask before/after Done, rep set + rest; EN and HI lengths): no overlap, nothing in a burst, next move said once. |
| F2 | Fixed | New pure `core/cue/BedMixer`: full 30 ms fade across chunks on stop/pause/skip/Done, jump, bed change and close (the track fades before it releases). JVM test: largest step ≤ 1.1× the sound's own in every case; silent after the fade. |
| F3 | Fixed | `BackHandler` in `HandsFreeScreen`: Floor closes the screen, Pocket swallows Back; the picker's Back = Not now. (Robolectric Back test not added: covered by phone check 62's new line.) |
| F4 | Fixed | `GuidePlan.plan` returns at once when `s.guide == null`; the done line's "Well done" drop only in a guided workout. Test: every `VoiceDetail` × fresh Ready, rest after a rep set, running hold, Ready after a hold, rest after a hold, Done: plan with guide voice + `GuideOptions()` equals the pre-G-A plan. |
| F5 | Fixed | Saved settings with no `breath_style` (every save writes it): Guided → Bell, everyone else → Off; Auto only on a fresh install. Tests updated + fresh-install test. |
| F6 | Fixed | `togglePause` in Ready: held → resume, pending start → hold, Ask waiting → nothing. B2 un-ignored. |
| F7 | Fixed | `SessionAudio.prepare(pace)` renders both Air styles on a background executor at track open and on a pace change; the audio thread only reads the cache (silence until ready); cache bounded to 2; `THREAD_PRIORITY_AUDIO`; 180 ms buffer. Render is ~10× cheaper (per-block coefficients, phasor tone, float buffer, in-place normalise); B5 (≤ 30 ms desktop for 8·8) passes. |
| F8 | Fixed | `withAdvance` Auto → Ask on a hold in Ready drops `startAt`. Test added. |
| F9 | Fixed | The bed carries the chosen style; `SessionAudio` resolves Auto by the route and re-resolves on a device change. |
| F10 | Fixed | Pocket shows "Paused · unlock to resume". |
| F11 | Fixed | One floor detector (`floorGestures`): double tap = Done; 1 s hold within touch slop = pause; taps ignored for the double-tap timeout after a long press. B6 un-ignored. |
| F12 | Fixed | Floor node has `onClick(Done)`; the 2-finger double tap limit written into check 62. |
| F13 | Logged | Size now +135,088 B APK / +86,733 B AAB vs release-12 (gate 600 KB). No cheap cut found (no new assets or deps; it is code + EN/HI strings). Logged in docs/TODO.md for owner/critic. |
| F14 | Fixed | See UI U4. |
| F15 | Fixed | Cache key built once per `setBed`, not per chunk. |
| F16 | Fixed | `start()` reopens when the old worker thread is gone (a failed `AudioTrack.Builder`). |
| F17 | Partly | Previous repeats only while the caption is ≤ 5 s old; older → nothing (no re-plan of the state's last line). In TODO. |

## Recheck 1 (wip/guided affb774, docs c4e2000; reviewed 2026-12-24)

Scope: `git diff 9bd0eda..affb774` (26 files), read-only scratch clone. CI run 51469892189 green on affb774. Local `tools/core-test`: 1,067 tests, 0 failures (1 skipped: the glyph-sheet assumption). No change under `core/src/test/resources` (M-S/M-V cue goldens unchanged) and no manifest change.

### Verdict: **PASS** (merge OK; R1–R3 to docs/TODO.md)

| # | Verdict | Checked |
|---|---|---|
| F1 | PASS | `GuidePlan.ready` owns the transition: lead lines start after the `v:release` line ends + GAP; the release is cut to "And release." only when next + "Get into position" (or next) fit before the 3-2-1, else the release keeps "Next up" and the guide drops the move. "Get ready" only if it ends GAP before the burst. `GuidedFixRoundOneTest` covers Auto poses 1–4, Ask before/after Done, rep set + rest, EN and HI lengths, "named once". |
| F2 | PASS (see R1) | `BedMixer` is pure and right: `leaving` covers stop, key change and drift > 100 ms; the fade runs per sample across chunks on the old cycle; the new bed starts at `want + i` only after silence; resuming mid-fade ramps back up without a step. JVM test: ≤ 1.1× the sound's own step for stop, jump, bed change, close; 30 ms tail checked. |
| F3 | PASS (see R2) | `BackHandler` in `HandsFreeScreen` (Floor = exit, Pocket = swallow) and in the picker (= Not now). It registers after PlayerRoute's `BackHandler { vm.finish() }` (line 171), and lifecycle re-adds keep that order, so it wins. |
| F4 | PASS | `GuidePlan.plan` returns when `s.guide == null`; `doneLine` drops "Well done" only when `guide != null && s.guide != null`. The test compares every `VoiceDetail` × 6 states with/without guide voice + `GuideOptions()`: equal. |
| F5 | PASS | Saved prefs without `breath_style` → Guided: Bell, else Off; only an empty store is Auto. `update()` is the only writer of the "settings" store and always writes `breath_style`, so a fresh install that saves once keeps Auto. Tests updated + fresh-install test. |
| F6 | PASS | `togglePause` in Ready: held → resume, pending start → hold, Ask waiting → unchanged. B2 un-ignored. |
| F7 | PASS | `SessionAudio.prepare` renders both Air styles on a single background executor at track open and on a settings change; `resolveWant` only reads the cache (null → silence and a prepare); a post re-sets the bed when a cycle lands; LRU of 2; `THREAD_PRIORITY_AUDIO`; 180 ms buffer. The audio loop never renders. Real Kotlin render (warm JVM): 4·6 Air 7 ms, 8·8 Air + tone 12–13 ms (was 34–107 ms). |
| F8 | PASS | `withAdvance` Auto → Ask on a non-strength Ready drops `startAt`; test. |
| F9 | PASS | The bed carries the chosen style; `readRoute()` re-runs `setBed`, so Auto follows a device change mid-hold. |
| F10 | PASS | `hf_paused_pocket` "Paused · unlock to resume". |
| F11 | PASS | One `floorGestures` detector: still 1 s hold = toggle; slide or 2nd finger = nothing; taps ignored for the double-tap timeout after a long press; triple tap = one Done. B6 un-ignored. |
| F12 | PASS | Floor node `onClick(Done)` + Done/Pause custom actions; 2-finger limit in check 62. |
| F13 | Accepted | +135,088 B APK / +86,733 B AAB vs release-12: code and strings only, under the 600 KB gate; logged. |
| F14 | PASS | Picker path matches the real labels (`settings_sound`, `settings_sound_more`) in EN and HI. |
| F15 | PASS | Key built once per `setBed` (`Want.key`); no per-chunk Strings. |
| F16 | PASS | `start()` reopens when the old worker thread is dead. |
| F17 | Accepted (partly) | Repeat only within 5 s of the caption's end; re-plan left in TODO. |
| B1–B9 | PASS | All un-ignored and green (B1 camera set clears `held`; B3 `endRestEarly` gives a full lead-in on Skip/−15 s; B5 now well inside its 30 ms). Finish order after Undo: `guidedSets()` + test. |

### Leftovers (TODO, not blocking)
- **R1. Low-medium: the close fade is written but not heard.** `loop()` writes the 30 ms fade into a 180 ms buffer, then `track.pause(); track.flush()` throws away what is still queued (the fade included), so a close mid-hold cuts at the playhead and relies on AudioFlinger's own pause ramp. Fix: after the fade, call `track.stop()` (stream mode plays out the queue) or wait until `playbackHeadPosition >= written`, then release. Add a line to real-phone check 57–59 (leave the player mid-hold on earbuds).
- **R2. Low:** the F3 Robolectric Back tests (Floor exits, Pocket swallows, picker = Not now) were asked and not added; only check 62 covers them.
- **R3. Low:** the S3 claim "≥ −12 dB 0.5 s into each phase" holds only for an inhale ≤ ~4.3 s (see the UI recheck).
