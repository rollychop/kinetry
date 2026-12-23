# Code review: M-V (spoken yoga timer) and M-Y (form videos via Custom Tabs)

Reviewer: strict code reviewer. Date: 2026-12-23. Branch `wip/voice-video` at e5039a4 (CI green), diffed against `origin/main` (46 files, +2666/−70). Checked against `reviews/media-sound-voice-critique.md` (M-V and M-Y acceptance; R1, R3–R5, R12–R20) and the earlier ms-*.md reviews. Partial Custom Tab launch rules checked against Chrome's "Partial Custom Tabs" guide.

## Verdict: **PASS** (no must-fix). Fix M1–M3 before merge, or put them in docs/TODO.md with a reason. L1–L10 can follow up.

What holds up:
- **Scheduler integration.** Lines are `PlannedCue`s with `spanMs`, so the breath tones keep clear of them. Speech always flushes. "No speech in the 3-2-1" comes from the burst spans. Side 2 has no opening line. The 20/30/60 s goldens match the acceptance timeline (pose + length, halfway, 10 s left, switch sides, release + next). With no voice, a planned P2/P3 line falls back to its own tone. Pause, resume and +15 s re-plan with `keepPast=0` and flush. Ids carry no target, so a +15 s never repeats a line.
- **Breath dot.** `breathPhaseMs(timer, spoken)` uses the same start as the plan, and the plan and the UI agree on `spoken` (`holdVoice != null` ⇔ `on`).
- **Fallback chain (R20).** `VoiceMode.choose` gives OWN → ENGLISH (English lines and English names, loaded from English content) → TONES. The notice links to the phone's TTS settings. A session never mixes languages.
- **TalkBack (R19).** The rest dial's live region drops only with TalkBack on and our voice speaking. Detail drops to Minimal unless the user picked one. Captions and the breath guide use `clearAndSetSemantics`.
- **Calls.** These go through the M-S `inCall` / focus path; tested by `nothingIsSpokenDuringACall`.
- **Hindi.** The lines are the §21 register. Pose names have no brackets (content test over every hold, EN and HI). Numbers use `Locale.ROOT` ASCII digits. HoldLines.English is checked against the resources.
- **Custom Tab.** `setInitialActivityHeightPx(…, ACTIVITY_HEIGHT_ADJUSTABLE)` is launched with `startActivityForResult` (Chrome's guide says that is enough without a session). `EXTRA_REFERRER = android-app://<pkg>` is on every intent. The order is PARTIAL → FULL → VIEW, with VIEW only when there is no Custom Tabs browser, and a toast when nothing opens it. The `<queries>` entries for `CustomTabsService` are present. The URL is built only from a checked id, so no `intent:` or `javascript:` can get through. There is no WebView, the NSC is unchanged, and `check_net_usage.py` and the merged-manifest permission gate are green.
- **Parser.** IDs are exactly `[A-Za-z0-9_-]{11}`. Hosts are an exact allow-list. Userinfo, ports, other schemes, non-ASCII and look-alike hosts are refused. Stored ids go through the same checks when read back. Fuzz and look-alike tests pass.
- **Settings and copy.** Form videos is off by default and no video UI shows while it's off. The consent sheet comes on an explicit tap, carries both policy links and has "Don't ask again". The ids go to the settings DataStore, which Android backs up. The privacy policy and data-safety text match.

---

## Findings

### Medium (should fix)

**M1. The line measurer competes with the live voice on the engine's single synthesis thread.**
*Where:* `audio/SpeechMeasurer.kt:88` (`synthesizeToFile` in a loop); started from `ui/player/PlayerVoice.kt:173-178` as soon as the mode is known.

*Problem:* Android's `TextToSpeechService` handles requests from every client on one synthesis thread. `QUEUE_FLUSH` from the player's engine flushes only its own items. So while the measurer is rendering, every cue the player speaks waits behind the render already in progress. On a 2 GB phone that wait can be about 0.3–1 s per line. On a first session (no cache), that happens through the first hold or two, up to 80 lines: the opening line, breath words and "10 seconds left" start late and drift from the dot and the captions.

*Fix:* Measure only when no line is due soon. For example, pause the queue while the scheduler has a spoken cue within 3 s, or measure only in Ready, Rest and Paused. Measure the next hold's own lines first: the opening line is currently near the end of `sessionLines`. Add a real-phone row for "first session, no cache, 2 GB phone".

**M2. A measurement error stalls the queue for the rest of the session.**
*Where:* `SpeechMeasurer.kt:89-93` and `finished`.

*Problem:* When `synthesizeToFile` returns ERROR, `busy = false` but `next()` is never called again. Every remaining line stays on the estimate until a later `measure()` call, which only comes on a mode or holdVoice change. If the engine never calls back (it died, or it ignores the request), `busy` stays true forever. There is no timeout.

`current` is also written on the main thread and read in `finished` on the binder thread, and it isn't `@Volatile`. If `finished` sees null, it returns and the queue stalls in the same way.

*Fix:*
- On ERROR, `main.post { next() }`.
- Add a per-line watchdog (about 5 s) that deletes the file and moves on.
- Make `current` `@Volatile`, or compare it against the id on the main thread.
- Add a JVM/Robolectric test for the error path.

**M3. R17 is not met for camera-coached holds.**
*Where:* `ui/camera/CameraCoachRoute.kt:843-844`.

*Problem:* The coach always speaks at 1.05 × the user's speed. The critique says: "A camera-coached hold uses the yoga rate."

*Fix:* When `spec.kind == CameraKind.HOLD`, use `VoiceRules.yogaRate(lang, voiceRate)`, and keep 1.05 for reps. Add a unit test on the rate choice.

### Low

**L1. The English fallback uses the Hindi rate.**
*Where:* `PlayerVoice.kt:103`.

*Problem:* The rate comes from `locale.language`. A Hindi session that falls back to the English voice therefore speaks English at 0.9, not 0.95 (R17).

*Fix:* Choose the base rate from `speech.spokenLocale` once the mode is known.

**L2. `SpeechLengths.voice` and `rate` are set only inside `measure()`.**
*Where:* `SpeechMeasurer.kt:37`.

*Problem:* Until the engine is ready, `lengthMs` keys on the previous session's voice, or on `""` with rate 1.0. Before the first measurement, estimates therefore ignore the yoga rate, which runs 5–10 % short for Hindi. A voice-speed change during a session also updates `speech.rate` without re-keying the lengths or the measurer's engine.

*Fix:* Set the key from `AndroidSpeech` whenever it becomes ready or its rate changes, and restart the measurer when the rate changes.

**L3. Plans don't pick up new measurements.**
*Problem:* `spanMs` is fixed when a plan is built. When measurements arrive in the middle of a hold, the breath-tone spacing still uses the old estimates while `speak()` uses the new ones. A line can then be dropped as "no room" against a breath tone that was placed for a shorter span.

*Fix:* Re-plan once when a batch of measurements lands. A `lengths` version counter in the `LaunchedEffect` key would do it.

**L4. The measurement cache only grows.**
*Problem:*
- `cacheDir/speech-lengths.txt` is never pruned: one entry per voice × rate (13 speeds) × line.
- `tts-measure/` WAVs left behind by a process death are never cleared.
- `load` runs in `CueEngine.<init>` and `save` runs in `onDispose`, both on the main thread.

*Fix:* Cap the file (for example the last 500 keys, or only the current voice), delete `tts-measure/*` on start, and do the I/O on `Dispatchers.IO`.

**L5. The engine isn't warmed up (R13).**
*Problem:* There is no warm-up utterance when the player opens. The first spoken line ("Tree pose…") therefore carries the cold-start latency that the critique called out for low-end phones.

*Fix:* Speak an empty or silent utterance (or `playSilentUtterance(1, …)`) once the engine is ready.

**L6. Three breath-word cycles, not two.**
*Where:* `core/cue/PlayerCuePlan.kt:44` (`BREATH_WORD_CYCLES = 3`).

*Problem:* R14 says "only the first 2 cycles". The 60 s golden speaks five breath words.

*Fix:* Use 2, or record the change with the UI critic's sign-off and update the golden.

**L7. `holdFor` can differ between measurement and plan.**
*Where:* `PlayerVoice.kt:80`.

*Problem:* `sessionLines` uses `e.holdSec ?: 30`, but the plan uses `e.holdSec ?: target/1000`. When `holdSec` is null, the measured "…hold for N seconds" is a different string from the one spoken.

*Fix:* Share one helper between the two.

**L8. TalkBack state is read once.**
*Where:* `PlayerVoice.kt:183`.

*Problem:* `remember { cues.talkBack() }` never updates. If TalkBack is turned on in the middle of a session, the rest dial keeps its live region and TalkBack talks over the voice.

*Fix:* Use an `AccessibilityManager.TouchExplorationStateChangeListener`, or re-read the state on resume.

**L9. Consent copy says "Chrome".**
*Problem:* `video_consent_body` and `video_note` in EN and HI say Chrome. The Custom Tab opens in the user's default Custom Tabs browser, which may be Samsung Internet or Firefox.

*Fix:* Say "your browser (Chrome shows it as a sheet over Kinetry)", as the privacy policy already does.

**L10. Untested and unspecified pieces.**
- **No `SpeechMeasurer` test.** Nothing covers temp-file deletion, the error path (M2) or close-during-render.
- **Parser is stricter than R5.** It refuses `youtube-nocookie.com`, `/embed/` and `/live/`. That is acceptable as a stricter choice, but document it in the KDoc and `video_error`.
- **Manifest scheme mismatch.** The `<queries>` VIEW intent declares only `https`, while `CustomTabsClient.getPackageName` resolves `http://`. It has no effect today because the Custom Tabs query makes those browsers visible, but add `http` for parity.

### Not issues (checked)
- No new permissions.
- No WebView.
- No NSC change.
- No `intent:` or `javascript:` path.
- The partial height is ignored safely by browsers that don't support it.
- The settings round-trip re-validates ids.
- Export doesn't carry ids yet; that is already in docs/TODO.md.
- The `androidx.browser` size cost is within the CI size gate.
- The keep-screen-on hold (R18) is already in the player.
- No foreground service was added.

---

## Recheck 1 (wip/voice-video @ fb1a2bc; diff e5039a4..fb1a2bc, tests branch ec9925d merged in)

Reviewer: code reviewer recheck, 2026-12-23. CI run 51330669976 **success** at fb1a2bc. `ci-output/unit-tests/` (the new step that keeps the XMLs): 0 failures, 0 errors. The 4 tester bug tests are un-ignored and pass: `longHoldsAreAnnouncedInMinutes`, `aHugeChunkSizeIsNullNotACrash`, `liveLinksAreAccepted`, `anUnexpectedSheetFailureStillFallsBack`. The assertions were not weakened. New: `VoiceFixRoundOneTest` (12) and `okHidesTheNoticeForTheSession`. The "Fix round 1" table wasn't appended to this file, so the fixes were mapped from the messages of commits 031cb47 and fb1a2bc. Both commits are authored by Rohit only.

### Verdict: **PASS**. Ready to merge after `origin/main` is merged in.

| Item | Verdict | Evidence |
|---|---|---|
| M1 measurer vs live voice | PASS | `CueScheduler.speechQuiet` (nothing said, no text cue due within 3 s); `MeasureQueue.next(now, quiet)`; `sessionLines(entries, cursor)` puts the coming hold first and is re-keyed on `cursor`. |
| M2 stall / watchdog / threading | PASS | A refused render goes to `finished` + `post(pump)`. The engine's `onError` goes to `finished`. 5 s watchdog via `timedOut` and a 1 s pump; a late callback is ignored (`current !== r` on main). `current` is `@Volatile`. Tested: `anErrorOrASilentEngineNeverStallsTheQueue`. |
| M3 coach hold rate | PASS | `VoiceRules.coachRate(isHold, lang, user)`, applied through `rateFor` once the voice is chosen; unit test. |
| L1 fallback rate | PASS | `AndroidSpeech.rateFor` uses `spokenLocale.language` in `onInit`, in both the player and the coach. |
| L2 lengths key | PASS | `SideEffect` keys the voice and rate before the engine is ready. `measure()` re-keys, and calls `setSpeechRate` on a speed change. `Render` keeps its own voice and rate. |
| L3 re-plan on batch | PASS | `takeBatch` (every 8, and when the queue runs dry) calls `CueEngine.lengthsChanged`, which calls `player(lastPlayer)`. With the same state, nothing fires twice: no transition, no flush, stable ids. |
| L4 cache | PASS | `MAX_SAVED = 500`, LRU order. Stale `tts-measure/*` are deleted on start. Load and save run on daemon threads. |
| L5 warm-up | PASS | `playSilentUtterance(1, QUEUE_ADD, "warm-up")` when ready (player only). |
| L6 breath cycles | PASS (accepted) | Stays at 3. Recorded in TODO ("Breath words for a whole hold"), and the Guided copy now says "first breaths, then tones". The UI critic signs off. |
| L7 holdFor helper | PASS | `PlayerCuePlan.spokenHoldSec` is shared by the plan and `sessionLines`. |
| L8 TalkBack live | PASS | `addTouchExplorationStateChangeListener` updates `talkBackOn`, which the UI collects. |
| L9 "Chrome" copy | PASS | EN, HI, README and privacy policy are browser-neutral. |
| L10 | PASS | `/live/` and `/embed/` are accepted (id only), and the stricter refusals are documented in the KDoc. `http` VIEW is in `<queries>`. There is no Android `SpeechMeasurer` test, but its logic now sits in the pure `MeasureQueue`, which is tested. |
| Tester bug 1 minutes | PASS | `HoldLines.length()` with EN/HI strings: "1 minute 30 seconds" / "1 मिनट 30 सेकंड". |
| Tester bug 2 WAV | PASS | `WavLength` uses Long offsets and `le32` returns Long. |
| Tester bug 3 live links | PASS | See L10. |
| Tester bug 4 Custom Tab fallthrough | PASS | Any exception now falls through PARTIAL → FULL → VIEW, and `false` comes only after all three fail. |
| Regressions | none found | Size: AAB 48.6 MB and the CI size gate is green. No new permissions and no network. Goldens: only `yoga-60s-guided-hi` changed (the neutral next line). |

### Remaining findings (none block)
- **Low R1. Start during a render.** In Ready, no cue is planned yet, so `speechQuiet` is true and a render can be in flight when Start is tapped. The opening line can then wait up to about 1 s. This is mostly covered, because the coming hold's opening is measured first. *Fix:* in `rememberPlayerVoice`, report not-quiet while `phase is Ready` and the current entry is a HOLD, or `tts.stop()` the measurer on `startTimer`. Add a real-phone row for it.
- **Low R2. Load/save race.** `SpeechMeasurer.load` posts its result to main later. If the player closes before it lands, `save` writes only this session's lines and the older cache is lost. *Fix:* add a `loaded` flag and skip `save` until it is set, or merge with the file inside the save thread.
- **Nit R3. Dangling KDoc.** In `core/.../log/Player.kt:241`, the KDoc "The current hold or block's target…" now sits above `DEFAULT_HOLD_SEC`'s own KDoc and no longer documents `timerTarget`. *Fix:* move it below the const.
- **Nit R4. No explanation when Play sample is disabled.** In `SettingsScreens.kt` `VoiceSpeedSheet`, the button stays disabled with no reason when the engine fails. Show `settings_voice_status_none` under it.

R1–R4 can go to docs/TODO.md.
