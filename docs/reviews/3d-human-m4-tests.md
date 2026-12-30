# 3D human M4 (muscle view): tester report

Branch `wip/3d-muscles-tests` (from `wip/3d-muscles` 3a000bc8), tests only, no production code touched. Commits f8fabffd (all tests, the 2 feature bug probes un-ignored once), 8e2945f6 (those 2 ignored). Author Rohit/Rohit, no AI lines. Every BUG test was run un-ignored once and failed (core + python locally; feature in CI run 52761185604, where exactly those 2 failed).

## Added
| file | tests | what |
|---|---|---|
| core/src/test/.../human3d/MusclesBreakTest.kt | 13 (2 @Ignore BUG) | pins: committed manifest fits both bodies, one muscles LOD per body LOD, other sex/unknown body never fit; 21 bent manifests refused (other host/repo, http, body release URL, no urls, gate off/missing, release name, path/non-zip name, zip over budget/empty, bad SHA, LOD path/kind/skin SHA/size, no LODs, third body, no bodies) + 5 junk texts; a pack bound to another skin / with extra LODs doesn't fit. Reader: 69 cuts (with and without a put-back trailer) and ~2,500 single-byte bends only ever throw KMeshFormatException. Real packs: ≤ 80 groups, every triangle one group + one side (0 mixed), file groups = manifest groups in order. Highlight table: every tag alone / as helper / both / twice → only 1.0 or 0.5, lights iff mapped, main wins; all tags = `allKeys`; FULL_BODY/CARDIO light nothing alone or mixed; `levelsFor` with short/wide outputs, unknown groups, empty pack. Legend vs body for all 202 exercises (no tag in Main and Also, no duplicates, Main tags' groups at 1.0, each Also tag has a group at 0.5, nothing lit the legend doesn't explain). Names: every m/b group in groups.csv has a MuscleNames entry and EN + HI string (Devanagari, no placeholders, no two groups with one name), fill groups unnamed, every lit key named, every pack group named. Credits: full + short credit hold Écorché / CC BY-SA 4.0 / BodyParts3D / CC BY 4.0 / Z-Anatomy / repo link in EN and HI; panel (offer + view), full screen, Settings, Licences use them; licence text ships. |
| core/src/test/.../render3d/MusclePickTest.kt | 6 (1 @Ignore BUG) | CPU pick on two patches bound to the real body: a deep patch 1 mm in front but one layer deeper names the superficial one (as drawn, 3 mm push), 5 mm in front names the deep one, same layer nearest wins, flattened sheets (0 mm) pick the superficial whichever is first in the file, distance is the real hit; nothing attached / not posed / detached → no hit. Renderer tap (FakeGles, real packs, both bodies, LOD0 + LOD1): a tap on each thigh names a thigh muscle on the body's own side; off-body → -1; muscles hidden → no answer; face and hand → nothing. |
| feature/human3d/src/test/.../Human3dMusclesTest.kt | 13 (2 @Ignore BUG) | Pack (Robolectric, real pins): the APK's trimmed manifest pins both bodies on our release, CC-BY-SA licence id, sizes, nothing fetched before a tap; the worker fetches only `muscles-f.zip` (no body), reads offline at both LODs, LOD1 bound to the LOD1 skin, installed bytes count it; a cut download isn't installed and the next try finishes; a bent byte is never kept; validate refuses no licence / no attribution / no LOD1 / stray path / bent LOD / the male files; discard and Delete while loaded remove the files and the cached copy (load then throws). UI: Skin \| Muscles kept across process death both ways; nothing downloads before Download, Not now goes back to Skin, Download keeps Wi-Fi-only; credit on the offer; illustrative + credit inline and in full screen; a move that lights nothing → "Works many muscles", no pills, TalkBack says so; TalkBack hears "Main muscles: Quads, Glutes. Also: Hamstrings."; out of memory keeps the files and 3D. |
| tools/release/test_check_no_bysa.py | 8 (2 skip BUG) | R16 scan: what ships passes (trimmed muscles manifest, EN/HI strings, licence text, our names in dex); pack files by name (case too); kmus/glTF magic in renamed blobs; nested zips (asset zip, jar in zip, AAB module zip); structure names UTF-8, UTF-16, mirrored Right; a groups.csv line; the CLI exits 0 clean / non-zero naming the entry. |

## Bugs found (ignored tests; fixer: fix, un-ignore)
| # | sev | test | bug | fix idea |
|---|---|---|---|---|
| B1 | **Major** | Human3dMusclesTest.anotherBodysMusclesDownloadIsNotShownAsThisBodys | One unique work (`human3d-muscles`) for both bodies, and `MusclesPanel` ignores `H3dProgress.body`: start the female pack, switch to the male body → the male view shows "Downloading… 380 kB of 0.98 MB" for the female pack (Cancel cancels it; a FAILED female run shows its error on the male offer). The body tile already fixed this in M2 S3. | In `MusclesPanel`/`rememberMuscles` treat progress as this body's only when `p.body == body` (else IDLE); same for FAILED. |
| B2 | **Major** (UX) | Human3dMusclesTest.aMusclesFileThatFailsToLoadIsRemovedAndTheUserIsToldWhy | A muscles file error discards the files and sets `filesError`, but the same `LaunchedEffect` sets `mode = false`; the "didn't pass their check… download again" line lives in the offer card, which only shows in Muscles mode. The user taps Muscles and it springs back to Skin, no word (UI critique #9 too). | Keep `mode = true` on a file error (the offer card then shows the line and Try again); flip to Skin only for non-file errors, with a one-line note. |
| B3 | Minor | MusclePickTest.aTapOnTheHairNamesNothing | From behind, a tap on the ponytail (drawn over the back) names `trapezius_lower`: `HumanRenderer.nameAt` checks the skin's opaque head/hands/feet but not the hair (or eyes). | In `nameAt`, `raycastPart` each part; a part hit nearer than the muscle hit → `cb(-1, 0)`. |
| B4 | Minor (latent) | MusclesBreakTest.aPackWithMoreGroupsThanTheShaderHasSlotsIsRefused | `KMuscles.read` takes up to 255 groups; the shader has 80 highlight slots (`MUSCLE_SLOTS` 20 × 4) and `setHighlight` fills only those. An 81+-group pack indexes `uLevel` out of range in the fragment shader (undefined in GLSL ES). v2 has 73: 7 to spare. | Refuse `ng > 4 * Shaders.MUSCLE_SLOTS` in the reader (and a pipeline gate in anatomy.py). |
| B5 | Minor (latent) | MusclesBreakTest.aPackMissingALodTheBodyHasDoesNotFit | `MusclesManifest.fits` accepts a pack with fewer LODs than the body ("bound to exactly" says otherwise); `loadMuscles(body, 1)` then falls back to the LOD0 muscles, which the LOD1 body refuses at `checkSkin` → low-tier phones quietly never show muscles. | `fits`: require `m.lods.size == body.lods.size`; drop the `?: b.lods.first()` fallback. |
| B6 | Minor | test_check_no_bysa.test_a_compressed_copy_is_found | R16 scan opens zips only: a gzipped .kmus under a neutral name (`assets/data.bin.gz`) passes. | Also gunzip `.gz`/gzip-magic entries (and xz/zstd magics) before matching. |
| B7 | Minor | test_check_no_bysa.test_a_renamed_kmus_of_another_version_is_found | The magic pins `KMUS 01 00 00 00`: a renamed kmus of version 2 or with flags passes (only the `.kmus` name is caught). | Match `KMUS` + `KEND` trailer (or `KMUS` + small u16 version) instead of the full 8 bytes. |

## Not bugs (checked)
- A male thigh tap on the low tier can name the femur near the hip (greater trochanter, under the skin there): accepted in the test.
- Turning Muscles off drops the renderer's pose; GlRenderThread poses again before drawing (`!r.posed`), so no "draw before pose" in the app (the test rig does the same).
- No .kmus triangle crosses groups or sides, so naming a hit by its first vertex is safe on v2.

## Runs
- Core (local, tools/core-test): MusclesBreakTest 13 (2 ignored) + MusclePickTest 6 (1 ignored) pass; un-ignored, exactly the 3 BUG tests fail (tail tap named trapezius_lower; 81 groups read; fits true). Packs: build/h3d-test from the implementer clone (same pins).
- Python: `python3 -I -m unittest discover -s tools/release -p 'test_*.py'` 44 tests OK (2 skipped); un-skipped, exactly the 2 BUG tests fail.
- CI Debug build run 52761185604 on f8fabffd: only the 2 un-ignored feature BUG tests failed (lines 355, 371), everything else in :core:test, :feature:human3d and the python step passed. Debug build run 52762471735 on 8e2945f6: **green** (all unit tests incl. the new ones, APK, release check, R16 scan, screenshots).

## Fix round 1

origin/wip/3d-muscles-tests (8e2945f6) merged into `wip/3d-muscles`; all 7 BUG tests un-ignored and passing (no @Ignore / skip left for M4).

| # | Status | Fix |
|---|---|---|
| B1 | Fixed | Progress and FAILED count for this view only when `p.body == body`; otherwise IDLE. |
| B2 | Fixed | A file error keeps Muscles on (offer card shows the reason + Try again); only non-file errors go back to Skin, with a line. |
| B3 | Fixed | `nameAt` raycasts hair (bent as drawn) and eyes; a part in front of the muscle hit names nothing. |
| B4 | Fixed | `KMuscles.read` refuses > 4 × `MUSCLE_SLOTS` groups; pipeline gate too. |
| B5 | Fixed | `fits` needs exactly the body's LOD count; no LOD0 fallback. |
| B6 | Fixed | Scanner opens gzip, xz and bzip2 streams (by magic) before matching. |
| B7 | Fixed | KMUS matched with any u16 version/flags + KEND trailer. |

Runs: core 1349/0 (1 old skip) local on 69d94145; python tools/release 46/46 OK; CI on the head in the HANDOFF State line.
