# Review: wip/fix-squat (d0ef77d) and wip/voice-talkback (c633ee2)

Date: 22 Dec 2026. Read-only review; nothing edited or pushed.

## A) wip/fix-squat at d0ef77d: APPROVE

Tests: `tools/core-test test` passes. 435 tests, 0 failures, 0 errors, 1 skipped (431 before, plus 4 new).

The three review fixes are in and correct:
1. **Opt-in gate (HIGH): done.** `gateOnlyAtSetup` defaults to false in `RepCoach`. Only `SquatCoach` sets it to true, and `effectiveReady = if (setActive && gateOnlyAtSetup) raw != null else rawReady`. So push-up, glute bridge and jumping jack keep their gate during the set. The new test `pushUpGateStaysOnAfterTheSetWhenStandingAndBendingArms` checks 0 extra reps and no speech.
2. **Lifted foot needs squat evidence (MEDIUM): done.** A window with a lifted foot counts only if the smoothed knee reaches depth (100° or less) and either the near hip drops at least 0.2 of the standing leg length, or both knees go below 140°. The hip baseline is learned only while standing straight outside a rep. Image y grows downward, so the sign of the drop is right. The new march test (2 far-leg visibilities x 2 speeds) gives 0 reps.
3. **Smoothed window minimum (MEDIUM): done.** `windowMin` now comes from `observe()`, which gets the smoothed value the counter uses. This also fixes old LOW item 4: the per-frame `startWindow()` in `feature()` is gone. The new noisy-dip walking test checks that "Go lower" is never said. The real-phone test (knee 56–94°, 15/30 fps, dim far leg, ankle drift) counts 6/6 with no "Get into position".

Can hipDropMin 0.2 let marching or step-ups through?
- **Marching, high knees, walking:** no. The hip stays roughly level, so the drop is about 0.05 or less, far below 0.2.
- **Step-up (onto a box):** no. The hip rises, so the drop is negative, and the trailing knee stays straight.
- **Step-down from a box of about 25 cm or more:** possible. The baseline re-learns while the person stands on the box. Stepping down then drops the hip about 0.3 of leg length, and the stance knee can reach 100°. That isn't a squat-session movement, so it's not blocking.

Should fix (not blocking):
- To close the step-down gap, also require the hip to come back to within about 0.1 of the baseline when the rep ends. After stepping down, the hip ends lower than where it started.
- `bothKneesBent` can trip on a single raw frame. A noisy far knee from a dim leg could combine with a swing-leg bend. Use smoothed knees, or require about 3 frames in a row.
- TODO.md ticks don't carry the commit id, which the how-to asks for.

## B) wip/voice-talkback at c633ee2: APPROVE

Checked:
- **Voice choice: OK.** `VoicePicker.usable` skips voices that need the network, are not installed, or use network synthesis. Ranking goes region first (the user's region, then IN/US/GB for English), then highest quality, then lowest latency. If the app's language has no voice, it falls back to an English voice and sets `usesEnglish`, so the English words are spoken. A failed `setVoice` leaves the language's default voice. Tests cover all of this.
- **No network, no new permissions: OK.** The manifest still removes INTERNET and ACCESS_NETWORK_STATE. The TTS_SERVICE query was already there.
- **Counts use QUEUE_FLUSH: OK.** INFO cues are held back for 1.8 s after a spoken count. Form and safety cues still interrupt.
- **Praise timing: OK.** The count is always said first. Praise comes at most every 3 reps. "Two more", "one more" and "set done" always play, and the bonus line only plays once. The same praise never plays twice in a row, and a lower count restarts the set.
- **TTS lifecycle: OK.** Shutdown stops the engine, nulls it and gives back audio focus. If init fails, or comes back after shutdown, `failed` is set and the cues tick instead of speaking.
- **TTS settings row: OK.** `runCatching` catches ActivityNotFoundException, so a missing activity can't crash the app.
- **en/hi strings: OK.** Both have the same 12 keys and the same `%1$d` placeholders.

Should fix (not blocking):
- **The Google engine is forced (`com.google.android.tts`) whenever it's installed.** This ignores the "Preferred engine" the user picks in the TTS settings that the new row opens. It can also be worse for Hindi: say Samsung TTS has Hindi installed, but Google TTS has no Hindi data. The app then speaks English, where the old default engine spoke Hindi. Fix: use Google only when the default engine (`tts.defaultEngine`) has no usable voice for the language, or simply respect the default.
- **If the TTS settings activity is missing, a tap does nothing.** Fall back to `Settings.ACTION_SETTINGS`, or show a short message.
- **Check on the phone:** for per-leg exercises (split squat), `CoachEvent.Rep.reps` is the total across both legs. Make sure "Set done" lines up with how the target is counted.
