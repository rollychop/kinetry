# UI/UX + sound critique: guided mode G-A (wip/guided c0eed8f)

Critic: strict UI/UX + sound. Date: 2026-12-23.
Input: screens/guided/ 95–98 (light, dark, 1.6× text, Hindi), docs/design.md (B2, B8, B9, B10), reviews/guided-mode-critique.md (R1–R17), source: `ui/player/HandsFree.kt`, `PlayerScreen.kt` (GuideStrip, GuideChip), `PlayerRoute.kt`, `FinishSheet.kt`, `audio/SessionAudio.kt`, `audio/CueEngine.kt`, `core/cue/BreathSynth.kt`, `BreathPace.kt`, `GuideLines.kt`, `values/strings_guide.xml`, `values(-hi)/strings.xml` (`voice_guide_*`).
Sound analysis: `BreathSynth.render` ported 1:1 to Python (stdlib maths + numpy for the FFT); the port reproduces the pinned hash `d834dff62f6d55db` exactly, so every number below is the app's own output. Render time measured on the JVM with the real Kotlin (`tools/core-test`, a temporary timing test, not committed).

## Verdict: **FAIL**

Must fix before merge: **S1, S2, U1, U2, U3, U4**. The rest are should/nice and can go to docs/TODO.md.

What is good: no clicks anywhere (measured); the bed's loudness is right; the 30 ms fades and 80 ms duck ramp are correct; Bell/Off/pace copy has no claims and keeps "follow your own breath"; the hands-free screen text passes contrast (6.1:1 and 11.2:1 on black); dark theme is first class; the Hindi spoken lines are natural and free of gendered first-person verbs, with every critique §20 fix in; Floor/Pocket split, the finish-sheet review group and the "held after process death" state all exist and read well in English.

---

## Sound: the Air breath bed (measured)

| Measure (pace 4·6, 48 kHz) | Air | Air + tone |
|---|---|---|
| Sample step at the turn (±10 ms) / body max | 0.00006 / 0.028 | 0.00003 / 0.033 |
| Loop wrap step | 0.0 | 0.0 |
| >4 kHz energy in 10 ms frames at the turn (re median) | −50 dB (no click burst) | −54 dB |
| Momentary max loudness (BS.1770 K-weighted) | −26.6 LUFS | −25.9 LUFS |
| Same after a phone-speaker high-pass (700 Hz, 4th order) | −30.4 LUFS | −28.1 LUFS |
| Whole-cycle level lost on that speaker | −5.8 dB | −3.2 dB |
| Energy below 150 / 600 / 1,000 Hz | 15 % / 49 % / 81 % | 6 % / 11 % / 74 % |
| Spectral centroid | 759 Hz | 1,099 Hz |
| Tone vs noise level (Air + tone) | — | **tone +1.1 dB above the noise** |
| Level 0.4 s / 1.0 s into the inhale, re the peak | −21 / −10 dB | −21 / −10 dB |
| Level 1.5 s / 0.5 s before the exhale ends, re the peak | −16 / −26 dB | −16 / −27 dB |
| Render time, desktop JVM (warm → cold) | 34–79 ms | 74–107 ms (8·8) |

For reference, the existing Bell cues measure −20.9 (inhale) and −21.9 (exhale) LUFS momentary max, so the bed sits about 5 dB under Bell, and with the 0.8 cue volume about 7 dB; with speech it is ducked 8 dB more. That is the intended "bed under the cues". Loudness: **pass.** Clicks: **pass.**

### S1. Air + tone is a whistle, not "air with a quiet tone" — **major, must fix**
`BreathSynth.kt` adds `0.25 * sin(tonePhase)`; its comment says "about −12 dB under the noise's level". Measured: the tone is **+1.1 dB above** the filtered noise (tone −15.1 dB RMS, noise −16.1 dB RMS before normalising). Auto picks Air + tone on every phone speaker, so most users (speaker, low-end phones) hear a sine gliding E5→A5 with some hiss: it reads as a hum or whistle, and the settings copy ("Higher, with a quiet tone under it") is untrue.
Fix: scale the tone so it really sits about 10–12 dB under the noise (≈ `0.07 * sin`), re-pin the hash, and add a test that splits the render into tone and noise and asserts the ratio (≤ −8 dB). Then listen on a speaker at 50 % next to a fan (critique R11); if the noise alone is too thin there, raise the band, not the tone.

### S2. The cycle is rendered on the audio thread, mid-stream, and is too slow for a low-end phone — **major, must fix**
`SessionAudio.loop()` calls `cycle()` → `BreathSynth.render()` lazily, inside the write loop of a track whose buffer is `max(minBuffer, 80 ms)`. Warm desktop JIT takes 34–107 ms; a cold Cortex-A53 is typically 5–10× slower (two `pow` and one or two `sin` per sample), so 0.3–1 s on the 2 GB reference phone. Result: an underrun at the first hold of the session (and on every pace/route change), and the first inhale starts late until the 100 ms re-sync jump. Critique R10/acceptance 4 asked for "pre-render at session start on Dispatchers.Default … ≤ 150 ms … never in the audio path".
Fix:
1. Pre-render when the session track opens (and when Pace or route changes) on `Dispatchers.Default`; the worker writes silence until the cycle is in the map.
2. Make the render cheap: replace the per-sample `pow` with a per-sample multiplicative step (`fc *= k`), and recompute the SVF coefficient every 32 samples; the tone's `pow` the same way. Expect ≥ 5× faster.
3. Bound the cache (the last 2 cycles; each 8·8 cycle is 1.5 MB).

### S3. The turn between breaths is mushy on a speaker — should fix
The inhale is −21 dB at 0.4 s and −10 dB at 1.0 s (sin² to 80 %); the exhale's last 1.5 s is under −16 dB; there are ~0.5 s under −40 dB around the loop point. On a phone speaker in a room the inhale is heard about 1 s after the dot starts rising, so an eyes-closed user breathes in late. Fix: inhale swell sin² to ~45 % (then hold to 85 %, then the same 15 % ease); exhale decay `pow 1.1` with a 10 % fade tail; target ≥ −12 dB re peak by 0.5 s into each phase. Keep the near-silence at the turn itself (it is what stops clicks).

### S4. Sub-bass is wasted headroom — nice
Air has 15 % of its energy below 150 Hz (the `0.25 * low` of pink noise) and 49 % below 600 Hz. Earbuds barely play it, phones not at all, and the −26 dB normaliser counts it, so the audible band is quieter than planned. A one-pole high-pass at ~200 Hz before normalising fixes it. (Air picked by hand on a speaker loses ~6 dB overall, ~10 dB at the phase edges; the "Best on earphones" subtitle already covers this.)

### S5. Auto doesn't follow a route change mid-hold — nice
`CueEngine.player()` resolves the style once per player state; plugging in earbuds during a hold keeps Air + tone until the next state. Re-resolve in `SessionAudio.readRoute()` (it already has the callback).

---

## Screens

### U1. The lead-in countdown is the smallest thing on the screen — **major, must fix** (96, 96 big-text; design B9 rule 9)
In 96 the hero still reads **0:30**, the primary button **Start · 0:30**, and the only countdown is a muted 14 sp "Starts in 8 s" at the bottom left (at 1.6× it is squeezed under the breath card, which is sliced in half). Rule 9: "Nothing auto-advances the user without a visible countdown." Fix: during a lead-in, the hero annotation (or the primary button) shows the countdown: e.g. button **Start now** with "Starts in 8" above the timer in accent ink; make it a polite live region announced once (at the start), not every second.

### U2. "Wait" → "Hands-free paused" → "Resume" + "Start": three verbs, two starts — **major, must fix** (96, 96c, `guide_wait`, `guide_held`)
Tapping **Wait** produces a line that says "Hands-free paused", although nothing is paused (the hold hasn't started), and then offers **Resume** next to a primary **Start · 0:30**. Users can't tell Resume from Start. Fix: lead-in button **Not yet**; held line **"Won't start by itself"** with button **Auto-start**; Start stays the only "start now". Hindi: **अभी नहीं** (not रुकें, which reads as "stop"), **"अपने आप शुरू नहीं होगा"**, **"अपने आप शुरू करें"**.

### U3. Pocket + Earphone buttons off (the default) has no Done for rep sets — **major, must fix** (97, 95d)
Pocket ignores every touch and earphone buttons are opt-in, so a rep set can't be logged without unlocking. The picker ("Touches are ignored. To unlock, swipe up with two fingers.") and Settings don't say so; the voice will say "Done? Tap the button on screen", which in a pocket means "take the phone out". Fix: Pocket subtitle adds "Rep sets: unlock to log, or turn on Earphone buttons." (HI: "रेप सेट के लिए खोलें, या ईयरफ़ोन के बटन चालू करें।"), and the picker shows that line only when earphone buttons are off.

### U4. Hindi picker path is broken; English path doesn't match the labels — **major, must fix** (97 Hindi, `hf_pick_sub`)
"सेटिंग्स, आवाज़, और में बदलें" reads "change in settings, voice, and": "और" (More) parses as "and", and the section is "ध्वनि और आवाज़", not "आवाज़". English "Settings, Sound and voice, More" also doesn't match the labels on screen ("SOUND & VOICE", "More sound options"). Fix: EN "Asked once. Change it in Settings › Sound & voice › More sound options." HI "एक बार पूछा जाता है। बदलने के लिए: सेटिंग्स › ध्वनि और आवाज़ › और ध्वनि विकल्प।"

### U5. Other Hindi fixes — should (95c, 96b, 98, 95, 95d)
- `breath_pace_secs` "%s से." → **"%s सेकंड"** ("से." reads as "from"; the stepper has room: 5.5 सेकंड fits at 1.0×; at 1.6× use the existing numeral auto-size).
- `guide_rep_hint` "हो जाने पर सेट दर्ज करें दबाएँ…" → **"हो जाने पर ‘सेट दर्ज करें’ दबाएँ, या हैंड्स-फ़्री स्क्रीन पर दो बार टैप करें।"** (button names in quotes; same for "हो गया" in `settings_set_advance_sub`).
- `finish_guided_title` "हैंड्स-फ़्री दर्ज: सेव करने से पहले जाँचें" → **"हैंड्स-फ़्री से दर्ज: सहेजने से पहले जाँच लें"** (the button says सहेजें, not सेव).
- `settings_earphones_sub` "चलाएँ या रोकें = रोकें" → **"चलाएँ/रोकें = रोकें"**.
- Everything else read naturally: ज़मीन पर / जेब में, सेट 1, कुल 3, बस 3 और, आख़िरी रेप, पोज़िशन में आ जाइए, तैयार हो जाइए, रोक दिया, फिर से शुरू, वर्कआउट पूरा … बहुत बढ़िया. No first-person verbs. Still owner item: native read-through (check 63).

### U6. Plural — should (`finish_guided_reps`)
"%d reps" is a plain string: a 1-rep set shows "1 reps" on the finish sheet. Use `<plurals>` (or reuse the voice's `reps()`/`one_rep` pair). (`voice_guide_intro` is only said for 2+ moves, so it is fine.)

### U7. Finish rows reverse the player's order — should (98)
Rows say "5 reps × 20 kg"; the player says "20 kg × 5" and the set table KG then REPS. Use "20 kg × 5" on the rows.

### U8. The "Try hands-free?" chip — should (96d, `PlayerViewModel.tryHandsFree`)
- It shows on any first Manual workout, including a barbell day where "holds start by themselves" doesn't apply. Show it only on workouts with holds or interval blocks, or use a body that fits rep work.
- "Try it" silently changes two global settings (Auto + Full, `voiceDetailPicked = true`). Say so: body ends "Turns on Auto and Full voice; change it in Settings." or show a snackbar with Undo.

### U9. TalkBack on the hands-free screen — should (`HandsFree.kt`)
- Floor: the screen node has custom actions but no `onClick`, so a TalkBack double tap (what a sighted double tap does) does nothing. Give it `onClick(label = "Done")` and keep Pause as the custom action.
- The GuideStrip countdown is not a live region: TalkBack users get nothing when a hold is about to start (voice may be off). Announce once.

### U10. Burn-in: Exit and the bottom hint never move — nice (97b, 97c, 97d)
Only the centre column shifts; "Exit" and the hint are static for the whole session. Shift them with the same offset (design/critique R16 "static text moves").

### U11. The bottom hint repeats and sometimes contradicts the third line — nice (97c)
During a lead-in the centre says "Hold to pause" and the bottom still says "Double-tap anywhere when a set is done. Hold 1 second to pause." Show the bottom hint only for the first 10 s of the screen, or only on rep sets.

### U12. English copy — nice
- `settings_earphones_sub`: "next is Done, play or pause pauses, previous repeats the last line" → "During a workout: Next = Done, Play/Pause = pause, Previous = say the last line again. If music is playing, they may control your music instead."
- `guide_held` see U2.

### U13. Floor long-press needs no stillness — nice (`HandsFree.kt`)
Any pointer held 1 s toggles pause, even a sliding palm (child's pose, plank next to the phone). Require the touch to stay within touch slop, like `detectTapGestures`' long press.

### U14. Screenshot fixtures don't show what they claim — should (ScreenshotsTestGuided)
- 97c caption is a hard-coded English "Morning flow. 5 exercises." on the Hindi shot, and "5 exercises" contradicts "Exercise 1 of 8" in 96. Use the real `voice_guide_intro` text and the plan's count.
- 95c at 1.6× shows the style list, not the custom steppers it is named for: scroll to them (without a paused clock).
- 95d shows Earphone buttons **on**; the default is off (D3). Shoot the default.

### U15. Auto-on after 20 s can open the picker mid-set — nice (`PlayerRoute`)
With the option on and no mode picked yet, the "Where's your phone?" picker opens by itself over a set. Open it only once a mode is picked (or after the first manual open).

---

## Checklist against design.md B9/B10
- Touch targets: OK (Exit 48 dp; chip/strip buttons KtButton).
- TalkBack: U9.
- 1.6×: no critical text clipped; U1 slice of the breath card; U14 coverage gap.
- Colour-only status: none.
- Contrast: hands-free text #8A8A8A 6.08:1, #BDBDBD 11.18:1 on black. OK.
- Dark mode: OK. Reduced motion: nothing animates on these screens. OK.
- Rule 9 (visible countdown): **U1**.
- Rule 11 (spoken = shown): captions present (strip, hands-free); OK.
- Instant fails (B10): none.

## Fix round 1 (wip/guided affb774, screens/guided/ refreshed from CI)

| # | Status | What changed |
|---|---|---|
| S1 | Fixed | Tone gain 0.056 (≈ −12 dB under the noise). New test splits tone and noise: ≤ −8 dB at every preset; tester B4 passes. Hash re-pinned (08ec479de1df1168). Listening stays check 59. |
| S2 | Fixed | Pre-render off the audio thread (code F7); render ~10× cheaper (no per-sample pow/sin: per-32-sample coefficients and envelope, phasor tone); cache bounded to 2 cycles. B5 passes. |
| S3 | Fixed | Inhale sin² to 35 %, hold to 85 %; exhale decay ^1.1 with a 10 % fade tail; ≥ −12 dB 0.5 s into each phase; turns still exact zeros. |
| S4 | Fixed | One-pole high-pass at 200 Hz before normalising. |
| S5 | Fixed | Auto re-resolves on a route change mid-hold (code F9). |
| U1 | Fixed | Lead-in: "Starts in 8" in accent ink above the timer (title size), one polite announcement at the start; primary reads "Start now"; strip no longer repeats the count (96). |
| U2 | Fixed | "Not yet" / "Won't start by itself" / "Auto-start" (HI अभी नहीं / अपने आप शुरू नहीं होगा / अपने आप शुरू करें); Start (now) is the only start (96c). |
| U3 | Fixed | Pocket picker adds "Rep sets: unlock to log, or turn on Earphone buttons." when they're off; Pocket on a rep set shows that line (97, 97d). |
| U4 | Fixed | EN "…Settings › Sound & voice › More sound options."; HI "…बदलने के लिए: सेटिंग्स › ध्वनि और आवाज़ › और ध्वनि विकल्प।" B8 passes. |
| U5 | Fixed | सेकंड, quoted button names in `guide_rep_hint`/`settings_set_advance_sub`, "हैंड्स-फ़्री से दर्ज: सहेजने से पहले जाँच लें", "चलाएँ/रोकें = रोकें". |
| U6 | Fixed | `<plurals name="finish_guided_reps">` EN/HI. B7 passes. |
| U7 | Fixed | Rows read "20 kg × 5" (98). |
| U8 | Fixed | Chip only on workouts with holds or blocks; body says it turns on Auto and Full voice. |
| U9 | Fixed | Floor `onClick(Done)`; the lead-in countdown is announced once (live region). |
| U10 | Fixed | Exit and the bottom hint shift with the burn-in offset. |
| U11 | Fixed | Floor hint shows for the first 10 s, then only on rep sets (always in Pocket). |
| U12 | Fixed | Earphone buttons copy as suggested (EN/HI). |
| U13 | Fixed | Long press needs stillness within touch slop (code F11). |
| U14 | Fixed | 97c caption is the real `voice_guide_intro` with the plan's count; a custom pace opens the sheet at its steppers (95c big text shows them); 95d shoots the default (Earphone buttons off). |
| U15 | Fixed | Auto-on after 20 s only once a hands-free mode is picked. |

## Recheck 1 (wip/guided affb774; screens/guided/ 95–98, 52 files; 2026-12-24)

Sound: the Python port of the new `BreathSynth.raw` (blocks of 32, phasor tone, 200 Hz one-pole high-pass, new envelope, float32 normalise and PCM) reproduces the pinned hash **08ec479de1df1168** exactly, so these are the app's own samples. Render cost is the real Kotlin on the JVM.

| Measure (48 kHz) | Air 4·6 | Air + tone 4·6 | Air 8·8 | Air + tone 8·8 | Air + tone 3·3 |
|---|---|---|---|---|---|
| Step at the turn (±10 ms) / body max | 0.00003 / 0.032 | 0.00003 / 0.047 | 0.00003 / 0.030 | 0.00003 / 0.048 | 0.00015 / 0.054 |
| Loop wrap step | 0 | 0 | 0 | 0 | 0 |
| >4 kHz at the turn, 10 ms frames re median | −35 dB | −35 dB | −42 dB | −41 dB | −23 dB |
| Tone vs noise (parts rendered apart) | — | **−10.9 dB** (−11.2 after a 700 Hz speaker HP) | — | −11.0 dB | −10.9 dB |
| Momentary max loudness | −26.1 LUFS | −24.9 LUFS | −25.9 | −24.7 | −25.0 |
| Level lost on a phone speaker (700 Hz HP) | −3.7 dB (was −5.8) | −1.2 dB (was −3.2) | −3.8 | −1.2 | −1.2 |
| Energy below 150 Hz | 1.4 % (was 15 %) | 0.9 % | 1.5 % | 0.9 % | 0.9 % |
| Level 0.5 s into the inhale / exhale, re peak | −9.6 / −0.4 dB | −9.9 / −0.6 | **−20.8** / −0.8 | **−21.4** / −0.3 | −5.7 / −1.4 |
| Render, warm JVM | 7 ms | — | — | 12–13 ms | — |

### Verdict: **PASS** (merge OK; N1–N3 to docs/TODO.md)

| # | Verdict | Note |
|---|---|---|
| S1 | PASS | Tone ≈ −11 dB under the noise at every pace, also through a speaker high-pass: "air with a quiet tone", and the settings copy is now true. Listening stays check 59. |
| S2 | PASS | Never rendered on the audio thread; ~8× cheaper (8·8 Air + tone 12 ms warm, so about 60–120 ms on the A53 reference, within 150 ms); cache of 2. |
| S3 | PASS for the 4·6 default and 4·4; see N3 | Turns still clean (no step, no HF burst, exact zeros at turns and loop). |
| S4 | PASS | Sub-bass 15 % → 1.4 %; the speaker loses 2 dB less. |
| S5 | PASS | Auto re-resolves on a route change mid-hold (code F9). |
| U1 | PASS | 96: "Starts in 8" in accent title type above the timer, primary "Start now", strip no longer counts; one polite announcement (`remember(at)`); also at 1.6× and in Hindi. |
| U2 | PASS | 96/96c: Not yet → "Won't start by itself" + Auto-start; Start · 0:30 is the only start. HI अभी नहीं / अपने आप शुरू नहीं होगा / अपने आप शुरू करें. |
| U3 | PASS | 97 picker adds the rep-set line when Earphone buttons are off; 97d Pocket on a rep set shows it (EN/HI). |
| U4 | PASS | Picker path matches the real labels in EN and HI (97). |
| U5 | PASS | सेकंड (95c, fits at 1.6×), quoted button names (96b), सहेजने से पहले जाँच लें (98), चलाएँ/रोकें (95d). |
| U6 | PASS | `<plurals>` EN/HI. |
| U7 | PASS | 98 rows "20 kg × 5" / "20 कि.ग्रा. × 5". |
| U8 | PASS | Chip only with holds or blocks; body says it turns on Auto and the Full voice (96d). |
| U9 | PASS | Floor `onClick(Done)`; lead-in announced once. |
| U10 | PASS | Exit and the hint take the burn-in offset. |
| U11 | PASS | Floor hint for 10 s, then rep sets only (97b, 97c at open). |
| U12 | PASS | Earphone buttons copy (95d EN/HI). |
| U13 | PASS | Long press needs stillness (code F11, B6). |
| U14 | PASS | 97c real intro with the plan's count ("8 exercises", matches "1 of 8"); 95c big text shows the steppers; 95d shoots Earphone buttons off. |
| U15 | PASS | Auto-open only once a mode is picked. |

Big text (1.6×): no critical text clipped; every primary action is full width. Hindi: natural, no first-person verbs; native read-through stays owner check 63.

### Leftovers (TODO, not blocking)
- **N1. Minor (96, 96b, 96c at 1.6×; 96 Hindi):** the guide strip sits over the scroll content, so the breath card's top or the Next pose card is sliced behind it (it scrolls, so nothing is lost). Give the column bottom padding equal to the strip, or put the strip in the bottom panel.
- **N2. Nit:** player `guide_starts_in_big` HI "%d में शुरू" reads bare; the hands-free screen already says "8 सेकंड में शुरू", which fits the hero at 1.0× too.
- **N3. Minor (S3):** the inhale swell is 35 % of the inhale, so 0.5 s in it is −11 dB at 4 s but −14.5 dB at the 5·5 preset and −22 dB at 8 s. Make the swell a fixed time (about `min(0.35, 1.2 s / inhale)`), re-pin the hash, and test −12 dB at 0.5 s for every preset and the 8 s maximum.
