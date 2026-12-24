# Real breath: UI/UX + sound critique (wip/breath 663cb3a, Dec 24 2026)

Read: HANDOFF, reviews/real-breath-critique.md (the plan), docs/design.md, the diff vs main (78 files), screens/breath (10 of 28 viewed closely: sheet, sheet end, custom, developer, Sound lab, licences in light / big text / Hindi / dark; the rest are the same layouts).
Sound: no stdlib Vorbis decoder, so the shipped OGGs were **not** decoded; measured the pre-encode WAVs from `ci-breath-wip-breath` (`breath-out1/wav`, the same cuts and gains as the 15 shipped takes) and Kotlin renders made by a scratch JVM test (not committed) of `RealBreath.render` (seed 7, 48 kHz) and `BreathSynth` Air / Air + tone. A stdlib Python port of `RealBreath` matches the Kotlin render to 2e-5 (float32 vs float64). Scripts: `/tmp/critic/scripts/{rb,analyse,renders,more,peaks}.py` (not in repo).

## Verdict: **FAIL** (2 must-fix, then a recheck; the DSP itself is sound)

The stretch, turns and loop are clean: no clicks, no grain flutter, every phase audible past 89 %. But the round-robin the plan asked for doesn't happen with the shipped takes (one inhale take plays every breath, at every pace), and Auto was switched to Real breath for existing users before Rohit's D-B2 answer.

## What I measured

| Check | Result | Pass? |
|---|---|---|
| Phase audibility (item 9) on the real takes, 4·6 / 4·4 / 5·5 / 3·3 / 8·8 | Sustain ≥ −20 dB re peak to **0.89–0.99** of every phase (all 4 cycles) | **Pass** (≥ 0.85) |
| Onset (−10 dB re phase peak) | Inhale 265–345 ms; **exhale 365 ms (4·6), 385 (5·5), 395 (8·8)**; 265–275 ms at 4·4, 3·3 | Exhale **fails** item 9's 350 ms at 3 paces (S1) |
| A-weighted loudest 400 ms | Real −26.60 every pace; Air −27.13…−27.52; Air + tone −25.82…−26.02 | Pass (≤ 1 dB, item 10's metric) |
| Whole-loop A-weighted Leq | Real −31.9…−33.2; Air −30.9…−31.5; Air + tone −29.2…−29.9 | Real 0.9–2.1 dB under Air, **2.4–3.7 dB under Air + tone** (S2) |
| Phone-speaker weighting (2× 2nd-order HPF 400 Hz + A), Leq | Real −32.3…−33.7 vs Air + tone −29.6…−30.2 | **Real 2.7–3.8 dB quieter** than what speaker Auto users hear today (S2) |
| Clicks at turns and loop point | Max sample step within ±1 ms of every turn and the wrap: digital silence (edges are exact zeros) | Pass |
| Transients in the render (process.py's detector) | 0 marks in any stretched middle; one mark at 4·4, 10 ms after an in→out turn (the exhale's own start) | Pass |
| Grain-rate flutter (hop 30 ms → 33.3 Hz AM, 5 ms RMS envelope, 200 ms detrend, Goertzel vs 15–52 Hz baseline) | Peak/baseline 0.1–2.4 across all phases, no consistent peak; envelope sd 1.47–1.65 dB vs source takes 1.58–1.83 dB | **Pass**: no audible tremolo by measurement; still a listening item |
| Stretch actually applied to the middle | 4·6: inhale **×3.4**, exhale **×2.4** (the 250 ms attack + 350 ms tail are copied at ×1, so the middle carries more than the ×2.5 / ×2.1 the Sound lab shows) | Works, but see M1 / N1 |
| Spectral shape, inhales (vs Werner 2023's 1.45–1.85 kHz peaks) | 1.4–1.9 kHz vs neighbours: −1.0 to +1.2 dB (no emphasis). R1-in-04991 (the one that plays, M1): strongest at **200 Hz**, 0.7 kHz −4.6, 1.6 kHz −9.9, 2.0 kHz −5.8 dB. 30–43 % of inhale energy is 100–500 Hz. Inhale centroid 1.16–1.33 kHz is *lower* than exhale 1.45–1.77 kHz | Real recording, so not wrong, but dull on a speaker (N5) |
| Exertion takes (rep exhale) | > 5 kHz: 2–3 % of energy (synth was 36 %); centroid 1.24–1.47 kHz; onset 45–65 ms; 49–55 % of energy in 1.0–1.9 kHz | Pass; but squarely in the speech band (S3) |
| Take edges | First and last samples 0.0000; no transient marks in any shipped take | Pass |

### Take pools per pace (`RealBreath.fitting`, shipped lengths)

| Pace | Inhale pool (factor) | Exhale pool |
|---|---|---|
| **4·6 (default)** | **R1-in-04991 only** (×2.52) | **R1-out-00499 only** (×2.14) |
| 4·4 | R1-in-04991 only | all 6 (×1.42–1.47) |
| 5·5 | R1-in-04991 only | R1-out-00499 only (×1.78) |
| 3·3 | R1-in-04991 only (×1.89, just over 1.8) | all 6 |
| 8·8, 6·10, 3·10 | R1-in-04991 only | R1-out-00499 only |

Five of the six shipped inhales are never played in a hold; at the default pace every one of the 4 "round-robin" cycles is the same inhale and the same exhale, varied only by ±1 dB, ±2 % rate and grain jitter.

## Findings

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| M1 | **Must** | `RealBreath.fitting` (core/cue/RealBreath.kt ~L84–94) | When no take is within 0.75–1.8 it returns only the single closest take (`<= best + 1e-9`). All shipped inhales are 1.44–1.59 s, so every pace ≥ 3·3 gets one inhale; 4·6, 5·5 and longer get one exhale. Item 7's round-robin is defeated exactly at the default pace, so ten minutes of 4·6 are the same breath 60 times (real-phone check 67 will likely fail). Tests miss it: their synthetic takes pass `cyclesUseDifferentTakes` through grain jitter alone. ~55 KB of shipped inhales are dead weight in the bed. | Out of range: return **all** takes, sorted by distance (or every take within ln 1.15 of the best factor), so the loop rotates them; the factors differ by < 10 %. Add a test with 6 takes of 1.44–1.59 s at 4·6: 4 cycles use ≥ 3 different inhales. |
| M2 | **Must (owner)** | `BreathStyle.resolve`, SettingsStore (`AUTO` stored by name) | Auto now resolves to Real breath, so **every release-13 user on Auto** (the default since G-A) switches to Real breath on update, without a choice. The plan said Auto stays Air until Rohit picks takes (D-B1) and says yes to D-B2. | Keep Auto → Air / Air + tone until D-B2 is answered (one constant), Real breath selectable meanwhile; flip after his yes. If Rohit says yes before merge, close this. |
| S1 | Should | `tools/sounds/breath/cuts.json`, item 9 | Every take starts with ~200 ms at about −15 dB re its peak before the breath rises (lead-in 50 ms steps, R1-out-01623: −20.6, −19.1, −19.6, −19.3, −15.7, −8.9 dB). So the turn is heard ~250 ms late, and exhale onset misses 350 ms at 4·6 / 5·5 / 8·8 (365–395 ms). For hands-free following, a late turn is the thing people notice. | Move each cut's start 120–150 ms later (keep ~50 ms of lead-in), re-run the onset check (target ≤ 150 ms in the take, ≤ 350 ms in the render at all presets). Add render-level onset asserts on a slow-rise synthetic take (270 ms rise), not only the 150 ms one. |
| S2 | Should | `RealBreath.TARGET_A_DB`, item 10 | Matched on the loudest 400 ms only. Over the cycle Real breath is 0.9–2.1 dB under Air and 2.4–3.7 dB under Air + tone; on a phone-speaker weighting it is **2.7–3.8 dB quieter than Air + tone**, the sound speaker users get today and the fallback they'd switch to mid-session. Cause: 30–43 % of inhale energy at 100–500 Hz (peak 200 Hz), which a phone speaker drops. | Within item 4's ±3 dB tilt: low shelf −3 dB below ~300 Hz in process.py, then level on the loop's A-weighted Leq (or per route: speaker-weighted on SPEAKER) so Real vs Air + tone is ≤ 1 dB on the speaker. Re-pin. |
| S3 | Should | `SessionAudio` loop / `ShotMixer`, `GuidePlan.repBreaths` | The rep exhale starts at the **same instant** as the spoken count number ("1", "2", "3") and is never ducked (only the bed ducks). The exertion takes put 49–55 % of their energy in 1.0–1.9 kHz, the band the number lives in, at full cue volume. Likely masks the count, the thing the user follows. | Either duck shots 12 dB while a line plays (same `duckUntil`), or start the exhale ~150 ms after the number, or say no number for those 3 reps (the breath is the count). Rohit to judge (listening list 7). |
| S4 | Should | strings_guide.xml `breath_first_minute` (EN + HI) | Title says "first minute", but it is 6 cycles: 48 s at 4·4, 60 s at 4·6/5·5, up to 96 s at 6·10 (the custom screenshot shows 6·10 with it on). | "Guide the first six breaths only" / "सिर्फ़ पहली छह साँसें गाइड करें"; sub "Then quiet; the dot keeps the pace. Off: …". |
| S5 | Should | `rep_breath_sub` (EN + HI), Breath guide sheet | "Breath on reps" sits in a sheet whose header says "yoga and mobility holds", and its copy leads with jargon ("Full guide's rep count"). A user can't tell it's for strength sets or that it needs Voice detail Full. | Sub: "Strength sets, when the voice counts reps (Full): a breath-out sound as you lift, on the first 3 reps of a move's first set (6+ reps). Breathe however suits you." Hindi to match. Optionally a small "Strength" subheader above it. |
| S6 | Should | docs/design.md L338 | Still says Auto plays Air / Air + tone, 8 dB duck, picker Auto · Air · Air + tone · Bell · Off; nothing on Real breath, 12 dB duck, first-minute option, rep breath or the Sound lab. | Update the Breath guide paragraph and add Sound lab to Developer. |
| N1 | Minor | SoundLab.kt (screens 97d) | (a) No Custom pace chip (plan asked 4·6/4·4/5·5/Custom). (b) The ×factor is the whole-phase factor; the middle actually carries ×3.4 at 4·6: show "middle ×3.4". (c) Big text wraps inside the pace: "×2.7 at 4 / · 6" (use the pace label with non-breaking spaces). (d) "Alone" / "Loop" are bare text with no button look. (e) Picks don't change what plays (M1) until M1 is fixed; say so in the lab or fix M1 first. | As listed. |
| N2 | Minor | Settings, About (screen 97c) | "Open-source licences: Fonts, the pose model and libraries": now also holds the breath recordings. | "Fonts, sounds, the pose model and libraries" (HI too). |
| N3 | Minor | `RealBreath.cyclesFor`, `SessionAudio` cache | `cyclesFor` never goes under 2, so the 6 MB budget is broken above 48 kHz (96 kHz 8·8: 6.1 MB; 192 kHz: 12.3 MB). Peak during a pace change at 48 kHz: old + new Real loop (2 × 3.8 MB) + Air loop (0.96 MB) + decoded takes as FloatArray (~2.7 MB) ≈ 11 MB. | Render at min(rate, 48 kHz) (the track resamples), or allow 1 cycle when 2 don't fit; keep takes as ShortArray (halves 2.7 MB); evict the old Real loop on pace change. |
| N4 | Minor | listening only | Flutter and clicks pass by measurement (table). Vorbis q0 at 24 kHz mono can add "swirl" to breath noise; not measurable here (no decoder). | Listening items 2 and 3. |
| N5 | Minor | take choice | The inhale that plays (R1-in-04991) has no 1.4–1.9 kHz lift and peaks at 200 Hz: may read as "wind/rumble" on earphones and thin on a speaker. R1-in-04170 has peaks at 1.4 and 1.8 kHz (−5.5/−4.2 dB). | After M1, let Rohit's picks decide; optional +2 dB bell at 1.6 kHz on inhales (inside ±3 dB). |

UI that works: picker order and copy (Auto explains the fallback, Real breath says recorded, nose in then out, earphones and speaker), no gendered labels, Deeper/Lighter correctly hidden while only Deeper ships, Hindi reads naturally ("असली साँस", "अपनी"), big text has no clipping in the sheets, dark mode fine, Licences "Sounds" row with author and CC0, Sound lab only under Developer in debug with the release strip check extended (classes, string, `assets/breath-candidates/`).

## Rohit's listening test (debug build, Settings → Developer → Sound lab, then a real hold)

Earphones first, then the phone speaker. Eyes closed where it says so.

1. **Same breath every time?** Yoga hold at 4·6 for 3 minutes. Does it sound like one recording on repeat? (Expected yes until M1 is fixed; check again after.)
2. **Stretch:** 4·6 and Custom 6·10. Any warble, "underwater" or phasing in the middle of the inhale (it's stretched ×3.4)? Is a long slow inhale believable?
3. **Swirl / clicks:** any metallic swirl in the hiss (encoder) or a tick at the turns?
4. **Turn timing:** eyes closed, follow it at 4·6. Does each breath start when you'd expect, or a beat late (S1)?
5. **Loudness:** switch Real breath ↔ Air ↔ Air + tone on the speaker. Is Real breath clearly quieter (S2)? Same on earphones?
6. **Voice over it:** do the spoken lines stay clear over Real breath (12 dB duck)?
7. **Rep breath:** squats at Full with Breath on reps on. Does the exhale cover the count "1, 2, 3" (S3)? Helpful or annoying?
8. **Takes:** in the Sound lab, play each inhale alone and looped at 4·6; tick the ones that sound like a calm nose breath, untick rumbly or "windy" ones (R1-in-04991 vs R1-in-04170, N5). Copy picks and send them.
9. **Auto default (D-B2):** after the above, should Auto become Real breath for everyone, including people already on Auto (M2)?

## Fix round 1 (wip/breath, Dec 24 2026)

Measured on the re-published takes' WAVs (ci-breath-wip-breath, the shipped set with R1-out-00119) through the real `RealBreath` (8 seeds per pace, every cycle, 48 kHz):

| Pace | Onset max (in / out) | Sustain min (phase) | Earphones: Real − Air (cycle Leq, A) | Speaker: Real + 1.6 − Air + tone (speaker Leq) | Distinct takes per loop (in / out) |
|---|---|---|---|---|---|
| 4·6 | 165 / 155 ms | 0.88 | −0.1 dB | −0.1 dB | 4 / 4 |
| 4·4 | 165 / 155 | 0.89 | −0.5 | −0.5 | 4 / 4 |
| 5·5 | 155 / 155 | 0.89 | −0.4 | −0.5 | 4 / 4 |
| 3·3 | 155 / 155 | 0.86 | −0.6 | −0.8 | 4 / 4 |
| 8·8 | 155 / 155 | 0.91 | −0.8 | −0.9 | 3 / 3 (3 cycles fit) |
| 6·10 | 155 / 155 | 0.92 | −0.1 | −0.1 | 3 / 3 |

R1-out-05927 (long quiet end: 0.81–0.83 at 3–4 s) is now a debug-only candidate; R1-out-00119 ships instead. Render 4·6 ×4 at 48 kHz: ~50 ms.

| # | Status | What changed |
|---|---|---|
| M1 | Fixed | Pools keep every shipped take at every preset; shuffled per seed, a new seed each hold: 4 different inhales and exhales per loop at 4·6/4·4/5·5/3·3. |
| M2 | Fixed | Auto = Air / Air + tone until D-B2 (`AUTO_IS_REAL`); Auto subtitle back to "Air on earphones, Air + tone on the phone's speaker."; Real breath subtitle adds "Air if it can't play on this phone." (EN/HI). |
| S1 | Fixed | Cuts start (onset − 100 ms) later; take onset 85–155 ms; render onset ≤ 165 ms at every preset (was 365–395 for exhales). CI check now 150 ms per take. Renderer also skips a slow lead-in. |
| S2 | Fixed | −3 dB low shelf < 300 Hz on calm takes (−1 / −1.5 on three whose tails would drop under −20 dB). Loop levelled on the A-weighted Leq of a cycle (= Air's at 4·6, −31.5 dB); +1.6 dB on the phone speaker. Table above: ≤ 1 dB at every preset on both routes. Loudest 400 ms is now ~3 dB above Air (Real is peakier): listening item 5. |
| S3 | Fixed | Exhale 200 ms after the number, ducked 12 dB while a line plays (same duck as the bed), ≤ 780 ms. |
| S4 | Fixed | "Guide the first six breaths only" / "सिर्फ़ पहली छह साँसें गाइड करें"; sub "Then quiet; the dot keeps the pace. Off: …". |
| S5 | Fixed | Sub: "Strength sets, when the voice counts reps (Full): a breath-out sound as you lift, on the first 3 reps of a move's first set (6+ reps). Breathe however suits you." Hindi to match. No subheader (the sub says it). |
| S6 | Fixed | design.md Breath guide paragraph: Real breath, Auto until D-B2, 12 dB duck, first six breaths, Breath on reps, Sound lab, licences row. |
| N1 | Fixed | (a) Custom chip with In/Out ± steppers (screen 97e); (b) "×2.8 (middle ×4.4)"; (c) pace with no-break spaces; (d) Alone/Loop outlined buttons; (e) loops now rotate. |
| N2 | Fixed | "Fonts, sounds, the pose model and libraries" (HI too). |
| N3 | Fixed | Track ≤ 48 kHz, `cyclesFor` ≥ 1, byte-budgeted cache with old Real loops evicted. Takes stay FloatArray (2.7 MB, under the 3 MB test); not halved. |
| N4 | Open | Listening (encoder swirl): item 3. |
| N5 | Partly | Low shelf done; no 1.6 kHz bell: Rohit's picks decide (D-B1). |

Stretch: R1's calm breaths are too short to cut longer takes (in 1.28–1.43 s, out 2.58–2.66 s): 4·6 middle in ×4.1–5.0, out ×2.6–2.7 (90 ms grains above ×1.8; quiet ends weighted down). Listening items 2 and 8 decide; longer sources are owner item B0.

## Recheck 1 (independent, wip/breath 4e8b59c, Dec 24 2026)

Sound: a new stdlib Python port of `RealBreath` (lead skip, weighted time map, pools, SplitMix shuffle, long grains, cycle Leq) matches a scratch Kotlin render of the same WAVs (`ci-breath-wip-breath`, the 7563ce3 build = shipped cuts) to **1 LSB** (max diff 3.05e-5). Measured on Kotlin renders, 48 kHz, 6 paces × seeds 7–10 (24 loops, every phase). Air / Air + tone from `BreathSynth` at the same paces. Viewed 7 of the 32 screens (sheet, sheet end big text, Hindi end, developer, Sound lab big text, Sound lab Custom, licences dark).

### Verdict: **PASS** (merge; the stretch is Rohit's listening item, not a blocker)

| Check | Result | Pass? |
|---|---|---|
| Onset (−10 dB re phase peak), item 9 | **125–155 ms** every phase, every pace and seed (was 365–395 ms exhales) | Pass (≤ 350) |
| Sustain ≥ −20 dB re phase peak | **0.86–0.95** of every phase (min 0.86 at 3·3) | Pass (≥ 0.85) |
| Clicks at turns and loop wrap (±1 ms) | Max step **0 LSB** (exact zeros at every turn and the wrap) | Pass |
| Steps anywhere | Max |Δ| 1660–2100 LSB vs 99.9th pct 1000–1190: ordinary noise, no outliers | Pass |
| Transients in the render (process.py's detector) | 3 marks in 24 loops (~200 s): 4·4 s8 one in an inhale's tail crossfade, 6·10 s7 one in a middle; crest 4.7–4.9, no step outlier | Pass (listening item 3) |
| Grain-rate flutter (90 ms grains → 22.2 Hz AM; 60 ms → 33.3 Hz) | AM at the hop rate **0.3–3.2 %** (≤ 0.3 dB), the same as neighbouring frequencies (12–41 Hz); peak/baseline 1.5–2.7, one 4.1 (3·3 s10, no consistent peak across cycles) | Pass |
| Take rotation | 4 / 4 distinct takes per loop at 4·6, 4·4, 5·5, 3·3; 3 / 3 at 8·8, 6·10; a new order per seed (each hold) | Pass (M1 fixed) |
| Level vs Air, whole loop A-weighted Leq (earphones) | **−1.11…+0.37 dB** (4·6: −0.33…+0.37) | Pass (two loops at −1.1 dB: code R1-a) |
| Speaker (2×HPF 400 Hz + A), Real + 1.6 dB vs Air + tone | **−1.25…+0.34 dB** (4·6: −0.35…+0.34) | Pass (was −2.7…−3.8) |
| Cycle-to-cycle level spread | 0.75–3.0 dB (±1 dB per-cycle gain by design + takes) | Listening item 5 |
| Stretch | Middle ×4.4–5.0 inhale / ×2.6–2.75 exhale at 4·6; the weighted map puts more on the loud body: local up to ×5.5 inhale, ×5.8 one exhale | **Listening (D-B1)**: no artefact measurable |
| Auto | Auto → Air / Air + tone (`AUTO_IS_REAL = false`); copy back to release 13's | Pass (M2 fixed) |

UI: sheet copy, "Guide the first six breaths only" + sub, rep breath sub (EN/HI) read well and fit at big text; Real breath sub adds "Air if it can't play on this phone."; licences "Fonts, sounds, the pose model and libraries"; Sound lab has Custom with In/Out ±, "×3.0 (middle ×4.7)", outlined Alone/Loop, no wrapping inside the pace at big text; dark licences "Sounds" row fine.

Nits (TODO): Sound lab's "middle ×" is the average; the loud part runs higher (×5.5) — say "about" or show the max. Hindi sheet uses "गति" as the heading but "रफ़्तार" in the first-six sub; pick one.

Rohit's listening list (above) stays; items 1 (same breath) and 4 (late turn) should now pass; 2 (stretch ×4–5.8), 3 (swirl), 5 (loudness steps between cycles), 7 (rep breath at +200 ms, ducked) and 8–9 (takes, D-B2) are his.
