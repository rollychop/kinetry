# Real breath: code review (wip/breath 663cb3a, Dec 24 2026)

Scope: `git diff origin/main...origin/wip/breath` (78 files, +4350/−81), against reviews/real-breath-critique.md (items 1–14, B0–B7) and research/real-breath.md. Worked in /tmp, nothing pushed. Ran the breath core tests (`tools/core-test`, RealBreath*, BreathPins*, all pass; render 4·6 ×4 at 48 kHz: 126 ms) and a throwaway probe test (deleted) for timing split, take pools and grain-rate flutter.

## Verdict: **FAIL** (2 must-fix, then a short recheck)

The pipeline, provenance and the renderer's DSP are good work. Two bugs block the merge: the session track can never close after a rep exhale is cut by leaving the player, and the 4-cycle round-robin does nothing at the default pace (every cycle plays the same inhale and the same exhale).

## Must fix

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| M1 | **High** | app/.../audio/SessionAudio.kt:265, :288 | When `closing` is set, `shotMixer.mix` is skipped, so a rep exhale that is still sounding is never advanced or removed. `shotMixer.audible` stays true, so `if (closing && !mixer.audible && !shotMixer.audible) break` is never met. The worker keeps writing silence forever: the track is never released, BT earphones stay awake, and a later `start()` opens a second track beside it, because the old worker is `closing`. The exhale is also cut mid-sample when the fade starts (a click). Trigger: rep breath on, leaving the player within 0.9 s of a lift in reps 1–3. | While closing, keep mixing the shots with no new starts and a 30 ms fade-out (e.g. `ShotMixer.fadeOut(ms)`, then `clear()`), so `audible` becomes false. Add a JVM test: plan a shot, start it, close, and assert `audible` turns false within the fade, with no step > −40 dBFS. |
| M2 | **High** | core/.../cue/RealBreath.kt:83–91 (`fitting`), :106–107 | Outside 0.75–1.8, `fitting` returns only the takes that tie for the least overshoot, which is one take. With the shipped lengths (in 1440–1590 ms, out 2730–2810 ms) the pools are: 4·6 in 1 / out 1; 4·4 in 1 / out 6; 5·5 in 1 / out 1; 3·3 in 1; 8·10 in 1 / out 1. So the default pace loops R1-in-04991 + R1-out-00499 in all 4 cycles, and item 7 ("never sounds like a loop") isn't met. The only variation left is ±1 dB, ±2 % and grain jitter. | When out of range, return **all** takes sorted by overshoot (or every take within ln 1.15 of the best). The shipped takes differ by < 10 %, so the factors barely change. Seed the take order per hold (e.g. `seed = SEED xor zeroMs`), so the 2 takes a 4-cycle loop leaves out also get played. |
| M2t | High | core/src/test/.../RealBreathTest.kt:209 `cyclesUseDifferentTakes` | Passes without round-robin: its fixtures (INS 1350–1550) also give a 1-take pool at 4·6, and grain jitter alone makes the samples differ. | Have `render` report the take ids per cycle (an internal `plan()` or a returned list) and assert ≥ 3 distinct inhale and exhale ids across the 4 cycles at 4·6, 4·4 and 5·5, using the **shipped** lengths from `BreathPins.TAKES`. |

## Should fix

| # | Sev | Where | Finding | Fix |
|---|---|---|---|---|
| S1 | Med | app/.../audio/SessionAudio.kt:154, :173 | A render that throws (e.g. OutOfMemoryError in `RealBreath.render`, or an `Error` in decode, which `catch (e: Exception)` doesn't catch) leaves `takesFailed` false. Then `main.post{setBed}` → `choose` → null → `prepare` → render again, about every 130 ms, each pass allocating ~30 MB, until the hold's grace point. This repeats on every hold. | Keep a `failedKeys` set. Any Throwable from `make()` marks that key as failed, and `choose(realFailed = …)` reads it. Catch `Throwable` in `loadTakes`. Test: a renderer that throws gives Air with no second render. |
| S2 | Med | core/.../cue/BreathPace.kt:74; data/SettingsStore.kt | Auto now resolves to Real breath for every install, and existing release-13 users with Auto change silently from Air. The critique (Defaults, D-B2) said Auto stays Air until Rohit has picked takes. TODO asks him after the fact. | Until D-B2 is answered: `AUTO → airFor(route)`, with Real breath selectable. Or keep it, but only with Rohit's explicit yes recorded in HANDOFF. |
| S3 | Med | .github/workflows/breath-sounds.yml:64 | Only `vorbis-tools` is pinned. The bytes come from `libvorbisenc2`/`libvorbis0a`, which are unpinned. The two-run check proves determinism inside one job, not across runner image updates, and `publish` would just re-pin whatever comes out. | Pin `libvorbis0a`/`libvorbisenc2` too, and put the `dpkg-query -W` versions into encoder.txt / `BreathPins.ENCODER`. Add a "reproduces the shipped pins" step: when `cuts.json` and `sources.json` match what was last published, the rebuilt shipped OGG hashes must equal `BreathPins`, else fail (and only `publish=true` may re-pin). |
| S4 | Med | breath-sounds.yml:116–118 | The commit job checks out `ref: github.ref_name` (the branch head now), but the takes were built from `github.sha`. If the branch moved during the run, assets built from older cuts land on newer code. | Check out `${{ github.sha }}` and `git push origin HEAD:$GITHUB_REF_NAME` (a moved branch then fails as non-fast-forward, which is correct). |
| S5 | Med | breath-sounds.yml:50 + process.py:400 | `--record` is always passed, so on any push a new source with `"sha256": null` is trusted on first download and auto-committed (TOFU in CI). | Record only on `workflow_dispatch` with an explicit `record=true` input; fail on push when a pin is null. |
| S6 | Med | process.py:509–523, cuts.json (exert takes) | Item 13 asks for the exertion exhale's > 5 kHz to be cut by 6 dB. No exert cut sets `shelfDb`, and no check measures the HF share, so the "shh/hiss" risk is unmeasured on the real R3M takes. | Report `hf5k` (the energy share above 5 kHz) in build-report for every take. For `exert`, set `shelfDb: -6` or fail when hf5k > 25 %. |
| S7 | Med | RealBreath.kt:116–192, :285; RealBreathTest.kt:232 | CPU: the B2 target is < 100 ms; measured 122–129 ms (split: phases 82 ms, A-weighted normalise 29 ms, rest ~18 ms). The test allows 250 ms. Peak transient memory at 4·6 is ~30 MB (FloatArray loop 7.7 MB + `aWeighted` DoubleArray 15.4 MB + ShortArray 3.8 MB + per-phase arrays); at 8·10 it is ~42 MB. | (a) Drop the whole-loop measurement: the takes are CI-levelled to −26.6 dB(A) and the stretch keeps level (±0.3 dB, tested), so gain = target − max per-cycle gain. Or measure one cycle with streaming biquads and a 400 ms ring buffer, with no DoubleArray (−29 ms, −15 MB). (b) In `phase`, fill `direct` only over the head and tail ranges, precompute the crossfade gain tables (no `when`/sin/cos per sample), pad the take's pcm by 2 samples so `interp` has no bounds branch, and keep the inner loop in Float (expected −30–40 %). (c) Then tighten the test to 150 ms. |
| S8 | Med | RealBreath.kt:121–129 (stretch at ×2.5 overall) | The ends stay untouched, so the middle stretches more than the headline factor: at 4·6 the inhale middle is **×3.4** and the exhale middle ×2.4; at 5·5 the inhale is ×4.4, at 8·10 ×7.5. On noise the flutter is fine (probe: grain-rate modulation at ×2.6 is no worse than at ×1). The risk is the "frozen/smeared" texture of a slowed breath, which only Rohit's ear can judge (D-B1). | Scale the grain with the middle factor: 60 ms up to ×1.8, 80–100 ms with ±40–50 ms jitter above it. Let the attack and tail take a mild share of the stretch (≤ ×1.3) so the middle factor drops. The real fix is item 6's long takes (≈ 4.5 s): R6/R4 via B0, or the longest natural R1 breaths. |

## Minor

| # | Where | Finding | Fix |
|---|---|---|---|
| N1 | RealBreath.kt:76 | `coerceIn(2, 4)` breaks the 6 MB cap at high output rates (96 kHz 8·10: 6.9 MB; 192 kHz 4·6: 7.7 MB). The test allows it (`|| cyclesFor == 2`). | Allow 1 cycle, or render at min(rate, 48 kHz) for any rate above that. |
| N2 | SessionAudio.kt:324 | `MAX_CYCLES = 3` can hold two Real loops (old pace + new) plus Air: ≤ 13 MB, plus 2.7 MB of decoded takes. | When a Real loop is stored, evict other Real keys. |
| N3 | tools/release/check_release_strip.py:19–20 | The list misses `app.klabs.kinetry.audio.LabPlayer` and `ComposableSingletons$SoundLabKt`. | Add them. (The asset check for `breath-candidates/` is good.) |
| N4 | app/src/main/assets/breath/manifest.json | 5.5 KB shipped in the release, read by nothing at run time (BreathPins has it all). | Move it to tools/sounds/breath, or to the debug assets with candidates.json. |
| N5 | GuidePlan.kt (rep breath), SessionAudio shots | The exhale starts at the same instant as the spoken count ("1", "2", "3"), and shots aren't ducked, so the word masks the exhale. `rep − down ≥ 600` is always true (the lift is fixed at 1000 ms). | UI/sound critic to judge. Optionally duck shots under speech like the bed, or start the word ~150 ms after. Keep the guard; note that it's for future tempos. |
| N6 | PlayerCuePlan.kt `FIRST_MINUTE_CYCLES = 6` | "First minute" is 36 s at 3·3 and 108 s at 8·10 (the subtitle says "Six breaths", which is honest). | Use cycles = round(60 s / cycle), at least 3, or rename to "Guide the first six breaths". |
| N7 | SoundLab.kt:190 | The A/B plays Air + tone only. | Follow the route: Air on earphones. |
| N8 | breath-sounds.yml:34, :116 | Actions are pinned by major tag, in a job with `contents: write`. That matches the repo's other workflows. | Optional: pin by SHA. The write job could also use `persist-credentials: false` and push with the token URL, as the listen step does. |
| N9 | SessionAudio.kt:107 / RealBreath.kt:106 | Rotation is fixed (same 4 takes, same order, `SEED = 7`), so 2 of the 6 shipped takes per kind never play. | Covered by the M2 fix (per-hold seed). |

## Checked and fine

- **Licences.** bigsoundbank.com is refused from this session's network (proxy 403), so I could not verify the pages myself. The recorded evidence says: R1 s2195, R2 s1405 and R3W s1345 were fetched twice on Dec 24 (research via WebFetch, then the critique re-fetch), each with "CC0 (public domain): Free and royalty-free" and the licences page saying "without any restrictions… never licensed exclusively". Certainty **High**. R3M s1103 (it ships 3 exert takes): research quotes "CC0 (same)", and the critique says "not re-fetched". HANDOFF says "rechecked CC0", but the repo holds no quote or date beyond `"checked": "2026-12-24"` in sources.json. Certainty **Medium-High**. Asks: (L1) record the quoted line and fetch date for s1103 in sources.json; (L2) turn the "Download links" step into a licence gate: fetch each page and require the exact `licence` string, warn on push and fail with `publish=true`. Attribution: THIRD_PARTY_LICENSES.md, the generated NOTICE.md (every take, page, cut), assets/licenses/sounds-BigSoundBank-CC0.txt and the Licences "Sounds" row are all present and accurate, with no endorsement implied. No Freesound, no previews, no minors' recordings. CI log: sources downloaded from the pinned direct BWF URLs, SHA-256 ok.
- **Workflow.** Top-level `contents: read`, with write only in the commit job. The commit job runs only for `wip/` branch refs (plus a redundant main refusal), so it never touches main. Publish is gated on dispatch `publish=true` or "[breath-publish]". `--serial 1` is set, the two-run diff passed (68 identical lines), the 200 KB cap holds (162,952 B), and the commit author is Rohit. The throwaway force-pushed `ci-breath-*` branch follows the existing ci-output/ci-screens pattern.
- **DSP.** The sqrt-Hann window `sin(π(u+½)/N)` at 50 % hop is power-complementary. 60 ms grains, ±30 ms jitter, pointer on the time map. Catmull-Rom resample in the same pass. Equal-power crossfades into the untouched ends. Exact zeros at the turns, so the loop point and the ±1 dB per-cycle gains don't click (test). Seeded xorshift, so renders are deterministic (hash pins at 48 k and 44.1 k). Transient guard (an injected click is never repeated). The A-weighting matches between Python and Kotlin.
- **BedMixer.** The loop position is `loopPhaseAt(at, cycles)`. `drift` wraps on the loop length. The Want key carries the hold's zero, so a style or pace switch fades. Per-style duck: 12 dB Real, 8 dB Air, 80 ms at any depth (test).
- **BedChoice.** Air for the whole hold if Real breath isn't ready 150 ms before the first breath, or if decode failed. No switch mid-hold. The audio thread polls every 100 ms, so the fallback lands in time. Decode: SHA-256 pin check before decode, 3 s timeout, codec and extractor released in finally.
- **Rep exhales.** Tempo count only (Full, unweighted, 1–50 reps), set 1, reps 1–3, ≥ 6 reps, off by default. Lead-compensated by the AudioTimestamp, as the bed is. More than 40 ms late is skipped, not played off-beat (tests with 40–250 ms latency).
- **Settings.** The new keys have safe defaults, and an unknown voice reads as Deeper (test). The Sound lab sits behind `BuildConfig.DEBUG` and `check(BuildConfig.DEBUG)`. Candidates are in src/debug. The release strip check covers the classes, the string and the `assets/breath-candidates/` entries.
- **Size.** APK +206,321 B, AAB +162,863 B over release-13: inside the 600 KB per-change gate. With D4b (~+170 KB) this is about 2.3 of the 3 MB cap over release-6.
- **Tests.** Mostly meaningful: ripple and level at ×0.75–×5.5, item 9 audibility at 3·3/4·6/8·10, clicks, loop length, level vs Air ≤ 1 dB, pins vs assets, budget, debug-only candidates, latency. Gaps: M2t; no test for the closing path (M1); none for render failure (S1).

## Fix round 1 (wip/breath 82b79d5 takes / 7563ce3 code, Dec 24 2026)

Merged wip/breath-tests and origin/main (release-14). Core suite 1191 tests, 0 failed (1 older skip); app unit tests green on CI.

| # | Status | What changed |
|---|---|---|
| M1 | Fixed | `ShotMixer.mix(stopping = true)`: starts nothing, fades what sounds over 30 ms (`BedMixer.FADE_MS`) and drops it, so `audible` turns false and the worker releases the track; SessionAudio mixes shots while closing. Test `closingWithAShotSoundingFadesItAndLetsTheTrackClose` (no step > 330/32768 ≈ −40 dBFS, quiet within 3 chunks). |
| M2 | Fixed | `fitting`: in-range takes if ≥ `MIN_POOL` (3), else plus every take within ln 1.25 of the closest outside (all 6 shipped per kind at every preset). `plan()` shuffles the pools by seed (SplitMix64-mixed). SessionAudio gives each hold its own generation/seed (`SEED + gen`): a hold plays the newest ready loop and starts the next; older Real loops evicted. |
| M2t | Fixed | `RealBreath.plan()` returns the takes per cycle. `theLoopRotatesTheShippedTakesAtEveryPreset`: with `BreathPins.TAKES` lengths, ≥ 3 distinct inhales and exhales per loop at 4·6, 4·4, 5·5, 3·3, 8·10, and every shipped take heard across 12 seeds. Measured on the real WAVs: 4 distinct in + out per loop at 4·6/4·4/5·5/3·3. |
| S1 | Fixed | New pure `LoopRenders` (cache + background renders): any `Throwable` from a render marks the key failed, never retried; `BedChoice` gets `realFailed`. `loadTakes` catches `Throwable`. `LoopRendersTest`. |
| S2 | Fixed | `AUTO.resolve` = route's Air while `BreathStyle.AUTO_IS_REAL = false` (owner D-B2); Real breath is its own choice. Auto subtitle back to release-13's. T7 un-ignored. |
| S3 | Fixed | `encoder-pins.txt` pins vorbis-tools, libvorbisenc2, libvorbis0a, libogg0 (installed exactly, dpkg-checked; versions in `BreathPins.ENCODER`). `process.py verify`: if `BreathPins.INPUTS` (SHA-256 of cuts, sources, process.py, encoder pins) matches, rebuilt shipped OGGs must equal the pins, else fail; only publish re-pins. |
| S4 | Fixed | Commit job checks out `github.sha` and pushes `HEAD:refs/heads/<branch>` (a moved branch is refused). |
| S5 | Fixed | `--record` only on `workflow_dispatch` with `record=true`; on push a null pin fails. |
| S6 | Fixed | `hf5k` (energy share > 5 kHz) in build-report for every take; an exertion take over 25 % fails. Shipped exert takes: 1.0–1.8 %. No shelf added (not needed by measurement). |
| S7 | Fixed | No whole-loop measurement: level from cycle 0's A-weighted Leq with streamed float biquads (`leqADb`); phases written in place (no per-phase arrays), direct copy only over head/tail, float Catmull-Rom. 4·6 ×4 at 48 kHz: ~50 ms (was 122–129); transient ≈ 11.5 MB (was ~30). Test now < 150 ms. |
| S8 | Partly | Grains 90 ms ±45 when the middle stretches > ×1.8. Longer takes are not possible from these sources: R1's calm breaths are ~0.8 s in / ~1.1 s out above the noise (proposals.json), and the lead-in trim (UI S1) made takes shorter (in 1.28–1.43 s, out 2.58–2.66 s). Middle at 4·6: in ×4.1–5.0, out ×2.6–2.7. New: weighted time map (quiet stretches < −18 dB get 0.1 of the time) so a take's quiet end doesn't eat the phase. Ends not stretched (that would need granular ends; pitch otherwise). Owner: longer sources (B0) and D-B1 listening. |
| N1 | Fixed | `cyclesFor` floors at 1; session track at most 48 kHz (`RealBreath.rateFor`). T6 un-ignored (checks via `rateFor`). |
| N2 | Fixed | `LoopRenders` byte budget (2 × 6 MB + 2 MB), other paces' and older generations' Real loops evicted. |
| N3 | Fixed | `LabPlayer`, `ComposableSingletons$SoundLabKt` added to check_release_strip (green on CI). |
| N4 | Fixed | manifest.json now in tools/sounds/breath (not in the APK). |
| N5 | Fixed | Rep exhale 200 ms after the number (`REP_BREATH_DELAY_MS`), ducked 12 dB under speech in `ShotMixer`, cut to 780 ms. T3 un-ignored. |
| N6 | Fixed | Renamed "Guide the first six breaths only" (EN/HI); still 6 cycles. |
| N7 | Fixed | Sound lab A/B plays Air on earphones, Air + tone on the speaker. |
| N8 | Not done | Pinning actions by SHA is repo-wide (all workflows use major tags); out of scope for this branch. |
| N9 | Fixed | Covered by M2 (per-hold seed). |
| L1 | Fixed | sources.json: each page's licence line as fetched by CI on Dec 24 (run 51599104120), all four incl. s1103. |
| L2 | Fixed | `process.py licence` fetches every page and requires the pinned licence string (tags stripped); warns on push, fails on publish. All 4 pages passed. |

Also: takes re-cut and re-published (lead-in trim, −3 dB low shelf < 300 Hz; R1-out-00119 replaces R1-out-05927, whose quiet end dropped 3–4 s exhales under −20 dB at 81–83 %). Shipped OGGs ~156 KB.

## Recheck 1 (independent, wip/breath 4e8b59c, Dec 24 2026)

Read `git diff 663cb3a..origin/wip/breath` (breath paths), the Fix round 1 tables, and ran the core suite in /tmp: **1191 tests, 0 failed, 1 older skip**. CI on 4e8b59c: Debug build green. Dispatched Breath sounds on wip/breath (run 51637073414, publish=false): pinned encoder dpkg-checked (4 packages ok), licence gate ok on all 4 pages (s1103 included), deterministic ×2, **`verify`: "reproduces the 15 shipped pins"**, commit job "nothing to commit". `inputs_hash()` of the tree equals `BreathPins.INPUTS`.

### Verdict: **PASS** (merge; nits below go to TODO)

| # | Verdict | Checked |
|---|---|---|
| M1 | **Fixed** | Mixers are per worker; while `closing`, `ShotMixer.mix(stopping = true)` starts nothing, fades over 30 ms and removes the voices, so `audible` turns false and the worker leaves through `closing && !mixer.audible && !shotMixer.audible`. Mixed even when `exhales` is empty (voice change), `pcmFor` returns null then. Test covers the step size and the close. |
| M2/M2t | **Fixed** | `fitting` keeps ≥ 3 (all 6 shipped per kind at every preset); `plan()` shuffles by SplitMix64(seed ⊕ salt). Scratch Kotlin dump with the real WAVs, seeds 7–10: 4 distinct inhales and exhales per loop at 4·6/4·4/5·5/3·3, 3/3 at 8·8 and 6·10 (3 cycles fit). `bindGeneration`: hold N plays gen g (seed 7 + g) and renders g + 1; a resumed hold keeps its loop (keyed by `holdKey`). |
| S1 | Fixed | `LoopRenders`: any Throwable marks the key failed, never re-rendered; `resolveWant` passes `loops.failed(key)` to `BedChoice`. `loadTakes` catches Throwable. |
| S2 | Fixed | `AUTO.resolve` = `airFor(route)` while `AUTO_IS_REAL = false`; `prepare()` then renders no Real loop for Auto users. |
| S3–S5 | Fixed | Encoder pins installed exactly and dpkg-checked; `verify` exercised (above); commit job checks out `github.sha`, pushes `HEAD:refs/heads/<branch>`; `--record` only on dispatch + record=true. |
| S6 | Fixed | `hf5k` reported, exert > 25 % fails. |
| S7 | Fixed | Render 4·6 ×4 at 48 kHz, warm JVM: **41–71 ms** (first call 330 ms with JIT); 6·10/8·8: 62–66 ms. No whole-loop A-weighting pass. |
| S8 | Partly (accepted) | 90 ms grains above ×1.8. The weighted map makes the loud body stretch more than the headline: at 4·6 local ×5.0–5.5 on inhales, up to ×5.8 on one exhale (R1-out-04737). Measured flutter is clean (UI recheck), so it is Rohit's listening item D-B1, not a blocker. |
| N1–N3, N5–N7, N9, L1, L2 | Fixed | As listed in Fix round 1 (rate cap 48 kHz, `cyclesFor` ≥ 1, byte budget 14 MB, strip list, rep exhale +200 ms / ducked / 780 ms, "first six breaths", route A/B). |
| N4 | Fixed | manifest.json is in tools/sounds/breath, not in assets. |
| N8 | Open (accepted) | Repo-wide action SHA pins: TODO. |

Regressions: Air / Air + tone / Bell renders unchanged (BreathSynth only gained the `hold` field); G-A (GuidedMode*, GuidedFixRoundOne) and M-S (CueSound*, HoldVoice*, cue golden files untouched) suites green.

New nits (TODO, not blocking):
- R1-a: the loop is levelled on cycle 0 only, so a loop whose first take is quiet lands up to −1.1 to −1.25 dB vs Air at 3·3/8·8 (seeds 7, 10). Level on the mean of the cycles' Leq (same streaming filter, K× the work ≈ +10 ms) or the loudest cycle.
- R1-b: SessionAudio `style` KDoc still says "Auto is Real breath".
- R1-c: `LoopRenders.trim` is LRU by `get`; a stale in-flight render of an old pace (finishing after the evict) can push the current loop out at 6·10/8·8 sizes (3 × ~4.6 MB + Air > 14 MB). Rare (pace change during a render); the playing `Want` keeps its array, so at worst the next hold falls back to Air. Drop results whose key was evicted while pending.
- R1-d: `render`'s per-cycle `Rng(seed)` uses consecutive raw seeds (7, 8, …) for gain/speed/jitter; xorshift's first outputs are correlated for nearby seeds. Use `mix(seed)` there too (cosmetic).
