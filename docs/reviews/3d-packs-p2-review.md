# 3D packs P2 review — moves as data (motion pack v1)

Branch `wip/3d-motion-pack` head d1c53184 (base main 6634f85a, release-22). Independent code review + tester + motion/UI
check, 2026-12-31. Tests branch `wip/3d-motion-pack-tests` (from d1c53184; bugs as @Ignore / skip). Not merged.

## Verdict: FAIL (1 must-fix before merge; 6 must-fix before P3)

The data side is very good: the 68 baked moves + dumbbell are exactly what the published release holds, they play the
same as the release-22 generator, old apps are untouched and the size saving is real. What fails is the app's view of
"installed": the moves are now part of the body set, so a phone that has a body but not a move file (the upgrade
from release-22, and every future index that adds a move) loses 3D for every exercise and gets the first-time card.

## What I checked (all re-run, nothing taken from the report)

| Check | Result |
|---|---|
| Pins vs `content-files` prerelease | Downloaded all 69 assets: size + SHA-256 = bundled index pins, bytes == `tools/content/moves/*`, no extra assets; every `.kmove` rig (bytes 10-42) = index rig = that LOD's `.kmesh` SHA in human3d-v7. `assets/packs/index.json` == `index-payload.json` (seq 1, human3d-v7, muscles3d-v3). |
| Bake is reproducible | `tools/motion run ... --check` locally: same bytes (69 files, 399,465 B). |
| Generator moved unchanged | Every moved file is byte-identical to main except `Motion3d.PALM_AT = BodyDeformer.PALM_AT` (same 0.45); gait JSON identical. |
| 17 moves play the same (old vs new) | Own check: generator (fresh) vs baked through the app's `PosedBody`, 300 random times per move × f0/f1/m0/m1: vertices ≤ 0.20 mm everywhere outside the bridged windows; contacts, period, still time, prop, grip identical. Dense joint check (64,000 samples/move): ≤ 0.05° except the 3 bridged f-LOD1 moves. Render goldens (52927265144, on 63942c08) render the baked files and are unchanged; no `core/src/main`, render-test or moves change after 63942c08. |
| Tests | tools/motion 48/0 (BakedMovesTest 6/6), core-test 1383/0 (1 skip), python tools/content 42/0 (+1 skipped review test). |
| Old readers | release-21 and release-22 `ContentIndex.parse` on the P2 payload: both parse it, ignore moves/props (ignored 19/18), keep credits; release-21 picks no body (v7 is format 7: the known S5 rule, not P2). |
| Older apps' releases | human3d-v5/v7, muscles3d-v3 assets untouched (newest asset dates before P2); P2 only adds `content-files`. |
| Data only | `.kmove`/`.kprop` readers parse numbers only; fuzz 69 files × 400 byte-flip/truncate cases: only `KMoveFormatException`/`RenderException`, nothing else thrown. |
| BY-SA | `check_no_bysa.py` on the 69 published files: clean; CI scan of APK/AAB clean; the baker reads no muscle data. |
| Size | CI 52933548200: APK −78,883 B, AAB −112,842 B vs release-22; AAB +2,845,295 B over release-6 (~155 KB left). Real. |
| Commits | 7 commits, all Rohit/Rohit. |

## Must-fix before merge

**M1 — upgrade from release-22 (body already here, no moves): what the user sees is worse than the report says.**
`installed(body)` now needs every move file, so `tileFor` is not Ready: with automatic downloads off the user who had
3D gets the first-time setup card (body picker, "Get 3D (1.2 MB)"); with it on, a Waiting/Downloading card; offline it
stays that way. The report says "shows the drawing until the moves arrive"; it does not. The card's size is wrong too:
it adds the muscles pack though it is already installed (only ~0.2 MB downloads), and its note calls the moves "the
body (197 kB)". Fix: when the body and light are in and only moves are missing, never show the first-time card: show
the drawing with one line ("Getting the 3D moves…", or the waiting reason), or a progress card that names the moves
and their real size; count only files not installed (test R-S2). Whether to bundle LOD0 moves to keep offline 3D
(~126 KB gzip, both bodies; the cap now allows it) is Rohit's call; say so in the report rather than "no worse".

## Must-fix before P3 (not reachable in P2: K1 is empty, the bundled index only changes with an app update)

- **R-B1 — a newly listed move takes the installed body out of 3D** (test `aMoveANewerIndexAddsDoesNotTakeTheInstalledBodyOutOf3d`).
  Every P3 batch adds moves; `ContentSync.check` fetches only moves the phone has some version of, commits, and then
  `installed(body)` is false until `ensureAuto` fetches the new files (never, with auto off, over budget, Data Saver or
  offline). All 17 existing exercises drop to the setup/waiting card. Make `installed` = body + light; per move: in →
  3D, missing → drawing + fetch (sync should fetch new move files for the installed body before the commit; they are
  tiny).
- **G-B1 — content-files GC fails open** (test `test_a_failed_read_of_the_live_index_stops_the_gc`, skipped).
  `gc_files.referenced()` treats any failed `gh release download` of the live index as "no index", so a `--delete` run
  during a GitHub hiccup deletes every file only a live signed index names (all P3 files). Only release/asset not found
  may mean "no index"; anything else must stop the job. Also keep files of `debug-*` tags and of the previous live
  index for a grace period (phones hold their stored index until the next check).
- **Fix the push-up IK spin at the source, and turn the baker's bridge into an allow-list.** Judgement on the female
  LOD1 bridge: fine for P2 (it replaces release-22's twice-per-rep elbow flick on the Low tier: the generator's left
  forearm runs ~100-340°/s then stops dead in 1 ms; the bridge is ≤ 0.8× maxAccel, hands ≤ 1 mm, left upper/forearm
  vertices ≤ 10 mm from the generator for ~210 ms, i.e. ~13 % of each rep on that arm). But it is smoothing, not a fix:
  `arm_l`+`elbow_l` swing across a near-straight arm on LOD1 only, so LOD0 and LOD1 show different arms. P3 has many
  straight-arm poses (planks, dog, side plank, crow); a silent auto-bridge there could hide a wrong IK branch. Fix the
  pole/branch choice in the arm solver, and make the bake fail on any bridge not listed (move, body, LOD, joint).
- **Old-reader jar**: freeze release-23's reader (ContentIndex + KMove + KProp) as a test jar and run every candidate
  index through it before publish (I did it by hand for release-21/22 on the P2 payload: fine).
- **Per-move muscles outside-skin gate** (M4 gate on 10 poses per move, both bodies): P2 poses are the M3/M4 ones (gated
  in M4), so not needed now; P3 adds lying/kneeling/deep poses.
- **CoM inside support for static moves**: not needed for the 17 (unchanged poses); needed from B1 (tree, warrior).
- `MuscleMap` into the index: **not needed** (it maps the catalog's 16 muscle tags to mesh groups and covers them all;
  every P3 exercise is in the catalog). Drop it from the plan and say so.

## Should-fix

- **R-S1 — non-file load errors delete the body** (test `aMoveTheIndexNoLongerListsIsNoReasonToDeleteTheBody`).
  `loadMove` throws `IOException` for "not listed"/"not installed"/"no pins"; `isPackFileError` counts every
  `IOException`, so the card discards the 1.2-1.4 MB body. Same for a bent 3 KB move file: it re-downloads the whole
  body. Only file/pin/format errors of the move should drop that move (and fetch it again); never the body.
- **R-S2 — setup card size counts installed muscles** (test `theSetupCardsSizeLeavesOutMusclesThatAreAlreadyHere`; part of M1).
- **Drawing flash**: `Viewer3dCard` shows the drawing while the move file is read, so every 3D open goes drawing →
  3D card (a frame or more, and a height jump); release-22 had the move at once. Show the 3D card's own loading state
  (or keep a small parsed-move cache keyed by SHA). When a move fails (`NoMoveForBody`), the 3D tab stays selected over
  the drawing with no line saying why.
- **CC BY credit on the public release**: the `content-files` notes say every file is "our own work (© Kitewise)", and
  the app's PackEntry licence is "Kitewise", but `walk-*`/`jog-*` are adapted from the Bath CC BY 4.0 data. Owner: edit
  the release notes (this session can't); fix the text in `moves3d.yml` and the walk/jog entries' licence.
- **Generator state leaks across moves**: one `Motion3d` reused for several moves gives a different pose (f LOD1
  reverse lunge after split squat/lunge: up to 10.7 mm on the right leg vs a fresh one). The baker uses a fresh one,
  so the files are right, but `BakedMovesTest.theAppDeformsTheBakedMovesAsTheGeneratorDoes` reuses one `GenBody` per
  variant across moves, so its 0.5 mm gate compares against a stale generator (it passes only because its 120 times
  miss the bad ones). Use a fresh `GenBody` per move, and reset the per-clip state in `Motion3d` on a clip change.
- **"Every LOD" coupling**: `src.load()` falls back to LOD0 when a LOD is missing but `loadMove` throws → body wiped.
  Same rule both places.

## Nits

- `BakedMove.rig` KDoc says "LOD0 .kmesh"; it is per LOD. `BakedMovesTest` header says the same.
- KMove: root/bell-position channels have no range check beyond |lo| ≤ 100 (values up to ~33 km); add a bound
  (e.g. |x| ≤ 5 m) as for rotations.
- Format 1 keeps one base per joint and refuses |rotvec component| > 3 rad: a joint that turns more than ~170° from its
  base in one loop can't be baked (P3: check rolls/flows such as sun salutations).
- Worker installs move/prop entries with `Human3dManifest.VERSION` instead of `e.version` (harmless today: not read).
- Worker progress `total` counts files already installed (the upgrade shows ~90 % at once).
- 35 small GETs per body download (each a GitHub redirect); fine, but one failing asset now fails the whole body.
- In-app privacy lines (P1, EN/HI) don't mention the moves; the policy doc does.

## Tests added (`wip/3d-motion-pack-tests`, Rohit/Rohit)

- `feature/human3d/.../Human3dMovesReviewTest.kt`: R-B1, R-S1, R-S2 (Robolectric), each @Ignore with its id.
- `tools/content/test_p2_review.py`: G-B1 (skipped) + a passing "no content-index release yet" case.
- Probes: run 52941551380 (f4544665) failed on exactly G-B1 in the python step (`SystemExit not raised`); run
  52942238683 attempt 2 (520db017; attempt 1 was the Robolectric jar flake) failed on exactly the three app tests at
  their own assertions (`:feature:human3d` 119 tests, 3 failed). Then ignored: head 50735b78, Debug build 52944651132 green.
- Fixer: merge `wip/3d-motion-pack-tests`, un-ignore/un-skip each test with its fix.

## Fix round 1 (2026-12-31, `wip/3d-motion-pack`, merged `wip/3d-motion-pack-tests` 50735b78 first; all review tests un-ignored and passing)

| Id | Fix | Test |
|---|---|---|
| M1 | Body in, moves not (the release-22 upgrade, or a newer index's new move): the tile is Ready (body + light), the 3D tab shows the drawing with one line under it: "Getting the 3D moves (197 kB)…", "Getting the 3D moves… x of y", the wait reason (Wi-Fi / Data Saver / connection / space / battery), the error with Try again, or with automatic downloads off or after a Cancel "The 3D moves (197 kB) aren't downloaded yet" + Download (their own size). Never the setup or the body's waiting card; nothing deleted. The automatic set queues the body set when only moves are missing (the worker fetches only what's missing; its progress now counts only that). Bundling LOD0 moves (~126 KB gzip) left as Rohit's call (TODO), not "no worse". | `Human3dP2FixRound1Test` (line, size, progress, wait, auto off, ensureAuto called, no setup card), `aBodyIsInWithItsPackAndLight…` |
| M1/R-S2 | Card sizes count only what isn't here: the Download tap shows `downloadBytes` (missing files only); the muscles are named as following by themselves only when not installed. | `theSetupCardsSizeLeavesOutMusclesThatAreAlreadyHere` (un-ignored, adapted to D2: no Get 3D), `theCardsNameTheBodysOwnSize…` |
| R-B1 | `installed(body)` = body + light; each move plays once its own file (and its prop) is in (`moveInstalled`). `ContentSync.check` fetches every move and prop file of a body that is on the phone, new ones too, before the commit; gc keeps the other body only until the chosen body + light are in. | `aMoveANewerIndexAddsDoesNotTakeTheInstalledBodyOutOf3d` (un-ignored), `aNewerIndexsNewMoveForTheBodyHereIsFetchedBeforeTheCommit` (signed test index with one more move: 2 files fetched, committed, plays), ContentSyncTest gc updated |
| R-S1 | `MoveUnavailable` (not an IOException) for not listed / not in this build / not downloaded / no file for this body: never a pack file error. A move's own file or pin error drops that move (both LODs, its prop) via `discardMove`, never the body; it is then fetched again (at most two drops per view, then 3D off for the session). | `aMoveTheIndexNoLongerListsIsNoReasonToDeleteTheBody` (un-ignored), `aBentMoveFileDropsThatMoveOnlyNeverTheBody`, Human3dMovesTest (discardMove keeps body and other moves) |
| R-S1 nit | Missing dumbbell: the body loads without it (assets cache keyed on the prop's presence); a move that holds it waits for it. | Human3dMovesTest |
| Every-LOD | `loadMove` uses the body's rule (a LOD the body lacks plays LOD0's file). | Human3dMovesTest (`lod 5` plays LOD0's rig) |
| Drawing flash | While an installed move is read the 3D card shows its own frame ("Getting the 3D view ready…"), never the drawing; a parsed-move LRU (8, by file SHA) opens a reopened view at once. `NoMoveForBody`: the drawing with "This move has no 3D for the Female body yet…". | `whileTheMoveFileIsReadThe3dCardShowsItsOwnFrameNotTheDrawing`, `aMoveAlreadyReadOpensAtOnce`, `aMoveWithNoFileForThisBodySaysWhyOverTheDrawing` |
| G-B1 | `gc_files.referenced()` fails closed: only "release not found" / "no assets match" / HTTP 404 means no index; any other gh, git or JSON failure stops before anything is deleted; no release-N tags (shallow checkout) stops. Keeps files of `debug-N` tags, and of every replaced signed index for 30 days after its successor (the publish job now also uploads a never-replaced `history-<channel>-<seq>.json`). | `test_a_failed_read_of_the_live_index_stops_the_gc` (un-skipped, made hermetic), `test_gc_fix_round1.py` (7: debug tags, shallow, git failure, bad index, failed listing, grace, unreadable history) |
| Push-up IK | Fixed at the source: PlankClip solved the line angle for the average arm, so on the female LOD1 the shorter left arm's wrist was out of reach at the top (IK clamped straight, then snapped bent: the "spin"). Now each arm keeps its own reach (`overReach`: the more stretched arm has the target elbow). Also `armTo` takes its bend plane from the pole (v × u, as the legs), so a straight arm never spins on rounding. The baker's bridge is an allow-list (`MoveBaker.ALLOWED_BRIDGES`, empty): an unlisted glitch fails the bake. 16 files rebaked (push-up family + high plank, all four variants; no bridges), render goldens pass unchanged (max 0.38 % px over 8/255 on push-up/plank). | `GeneratorFixRound1Test` (no bridge on any body; no limb target out of reach, 1,000 samples × 17 × 4; female LOD1 left elbow > 5.5° and ≤ maxAccel from the top; allow-list fails/passes), BakedMovesTest (bake = committed, parity) |
| Old-reader jar | `tools/content/readers/reader-release-23.jar` (84 classes: ContentIndex, KMove, KProp and what they reach; `freeze.py`, deterministic, note with SHA) loaded in its own class loader; every frozen reader must read the candidate payload and every move and prop file it uses. Runs in moves3d test and in a new `readers` job of content-index.yml that `sign` needs (runner JDK, no new action). | `OldReadersTest` (3: jar = note, reads candidate: 17 moves, 69 files; refuses a cut file) |
| Muscles gate | Per move, 10 poses (keys + even), both bodies, both LODs, through `PosedBody` + `MuscleDeformer`: muscle points and bone points outside the skin (in front of their anchor and outside by winding number), head/hands/feet aside. Muscles ≤ 0.15 % everywhere (gate 0.5 %). **Found:** the squat family's lower back ribs come 1-17 mm through the back at the bottom (bones up to 1.57 %, f LOD1 squat); capped where they are (`KNOWN_BONES`), fix is a muscles3d rebuild (TODO). | `MoveGatesTest.theMusclesStayUnderTheSkinInEveryMove`, gate self-check |
| CoM | Every move whose contacts never change (13 per body/LOD): the posed skin's volume centroid over the hull of the skin within 6 mm of the floor at 64 times: worst 22.9 mm inside (m LOD1 split squat). | `MoveGatesTest.movesThatStayOnTheirSupports…` |
| MuscleMap | Dropped from the plan (catalog tags, all covered; plan §7 P2 and §8 say so). | — |
| Should | Load errors deleting the body: R-S1. Drawing flash: above. Walk/jog credit: pack entries carry the move credit's licence (CC-BY-4.0), moves3d.yml's notes text fixed for a new release; **owner** edits the live `content-files` notes (this session can't). Generator state: `Motion3d` starts clean on a move change (solvers, warm starts, arm angles, diagnostics); BakedMovesTest uses a fresh GenBody per move. | `theGeneratorsPosesDoNotDependOnWhatItPlayedBefore` (pack order, shuffled, reversed; scrubbed times; ≤ 1e-9) |
| Nits | `rig` KDoc per LOD; KMove offsets |x| ≤ 5 m; worker installs with `e.version`; worker total = missing only; in-app privacy line names the moves (EN+HI); format 1's ~170° limit noted for P3 (plan); 35 GETs per body noted (TODO). | — |
| D2 (new, Rohit) | "Download by itself": `ContentSync.firstBody` chooses the preselected body (Female) on the first app open when no body was ever chosen and automatic downloads are on (`bodyChosenOnce`: after a Delete nothing comes back until the next 3D open). The 3D card has no Get 3D step: "Female body, 1.4 MB, downloading by itself…" (queues on show), progress / wait reason / Try again / Download after a Cancel, each with the Female | Male picker (a pick downloads the other body). Automatic off: the setup card's Download tap as before. EN + HI strings; privacy policy, Data safety, real-phone 85-90b, README; D2 recorded as decided in 3d-packs-p1.md, the plan and HANDOFF. | TileTest, Human3dHeaderTest (no tap, ensureAuto with Female, body change, auto off, held), `d2ANewInstall…`, `d2NothingIsChosen…` |

~~Not done: publishing the 16 rebaked files to `content-files`~~ [Edit: done another way, row "Files release" below: the existing `content-files` release is never written to.]

| Id | Fix | Test |
|---|---|---|
| Files release (publish of the 16 rebaked files) | The existing `content-files` prerelease stays exactly as it is (69 old assets; nothing uploaded, edited or deleted): the full set the bundled index needs (17 moves × 4 + dumbbell = 69 files) is on a **new prerelease `content-files-2`** (as human3d-v6/v7). `tools/content/index-src.json` `files_release` is stamped by `build_index.py` on every baked move and prop as `release`; the app builds their URLs from it (`ContentIndex.filesRelease`, `ContentUrls.isFilesTag`: `content-files` or `content-files-<n>`; no `release` = `content-files`; a body, index or odd tag refused). moves3d.yml publish reads the one release the bundled index names, refuses `content-files`, any existing release, git tag or draft of that name, creates it with every pinned file in one `gh release create`, and verifies size + SHA-256 of every pin from that tag (no `gh release upload` anywhere). `pinned_releases.py` checks each file on its own release. reader-release-23 re-frozen from 8ebee1f0 (not shipped; only ContentIndex/ContentUrls classes differ). Release-22 reads no moves or props (formats `{}`), so it is unaffected. Commits 8ebee1f0, f1193717. Publish run 52965048360 (verify step: 69/69); independent check: 69/69 pins download from `content-files-2` with the pinned size + SHA; `content-files` asset list (ids, sizes, dates), notes, title and tag SHA identical before and after. CI on f1193717: moves3d 52964410162 green (gates, fresh bake, `--check`, OldReadersTest), Debug build 52964410163 green, render goldens 52967284737 green (dispatch, unchanged). Next set: bump `files_release` (content-files-3). | `ContentIndexTest` (`aMoveAndPropOnALaterFilesReleaseAreFetchedFromThere`, `aMoveOrPropOnAnyOtherReleaseIsRefused`), `ContentUrlTest`, `tools/content/test_files_release.py` (4: stamp, bad tag stops the build, own release kept, publish job never uploads to / deletes from an existing release), Human3dPacksTest (moves from `content-files-2`), Human3dP2FixRound1Test, OldReadersTest (re-frozen jar) |

All commits Rohit/Rohit.

## Recheck 1 (2026-12-31, independent, branch head 3d2bbc48, diff d1c53184..3d2bbc48)

### Verdict: PASS (merge). No must-fix; 1 before-P3 item and 4 nits below (TODO).

| Check | Result |
|---|---|
| M1 / R-S2 | `installed` = body + light; a Ready tile with a missing move shows the drawing + `MovesLine` (getting / x of y / wait reason / Try again / Download with `movesMissingBytes`), never Setup; `ensureAuto` queues the body set when only moves are missing; the worker counts only missing files. Setup's size = `downloadBytes` (missing only); muscles named only when not installed. Screens 85b-85e (EN/HI/dark/big text) read right. |
| R-B1 | `ContentSync.check` wants every move/prop of a body that has some version here (`always = bodyHere`) under the one install lock before the commit; `moveInstalled` per move; gc's "chosen in" = body + light. Review test un-ignored and green in CI (Human3dMovesReviewTest 3/3). |
| R-S1 | `MoveUnavailable` (not an IOException) for not listed / not here / no file; a move's own file or pin error → `discardMove` (that move's LODs + its prop), at most 2 per view, then 3D off for the session; never `discard(body)`. |
| G-B1 | Read `gc_files.py`: only "release not found" / "no assets match" / HTTP 404 = nothing to keep; any other gh/git/JSON failure, a listed-but-undownloadable history file and a tagless checkout `SystemExit` before the delete loop; debug-N tags and replaced indexes for 30 days kept. Fails closed. |
| Push-up arm | Fixed at the source: `PlankSolver.overReach` keeps each wrist within its own arm's reach (the more stretched arm gets the target elbow), `armTo` bend plane from the pole. `MoveBaker.ALLOWED_BRIDGES` is empty and an unlisted glitch fails the bake. 16 rebaked files = the committed bytes. |
| Old-reader jar | `reader-release-23.jar` frozen from 8ebee1f0; `core`, `feature`, `app` are unchanged 8ebee1f0..3d2bbc48 and main is an ancestor, so the jar is exactly what release-23 ships. OldReadersTest: 17 moves, 1 prop, 69 files read in its own class loader. Note: it must be re-frozen if core/packs or KMove/KProp change before release-23 is tagged (they don't in this merge). |
| Gates (run locally with the real packs, `KINETRY_H3D_REQUIRED=1`) | tools/motion 59/0, 0 skipped: MoveGatesTest 3/3 (muscles ≤ 0.144 %; bones outside 0 % except the squat family + walk/jog ≤ 0.35 %), CoM check, GeneratorFixRound1Test 5/5, BakedMovesTest 6/6 (parity ≤ 0.020°, ≤ 0.030 mm). |
| Squat-family ribs | Capped at today's values in `KNOWN_BONES` (e.g. m LOD1 squat 1.302 % under a 1.4 cap; f LOD1 1.57 % under 1.6), no other move over 0.5 %, rebuild in TODO. Not blocking. |
| Files release | content-files: 69 assets, newest 08:18 UTC (before the review), same notes and tag SHA 0139ea89: untouched. content-files-2: 69 assets, no extra/missing; I downloaded every pin from it: 69/69 size + SHA-256 = pins = committed bytes. `build_index.py --check` OK. Release-22 reads no moves/props (formats `{}`) and fetches no index (K1 empty): unaffected. |
| D2 | `ContentSync.firstBody` sets `Body.DEFAULT` on the first app open only when no body was ever chosen and automatic downloads are on; `ensureAuto` then applies the existing rules (Wi-Fi only off by default, Data Saver/battery waits, Cancel → held → Setup with Download). Starting/Waiting/Downloading cards carry the body picker (`switchBody`). EN + HI strings, in-app privacy lines, privacy policy, Data safety and real-phone 85-90b match. Screens 81/81b/81c read right. |
| Tests / CI | python tools/content 53/0 locally; CI on f1193717: Debug 7,034 tests, 0 failures (89 skipped, old), moves3d + render goldens green. |
| Size (CI f1193717) | APK 92,206,726 B (−56,303 vs release-22), AAB 50,093,812 B (−92,345). |
| Commits | 24 new commits, all author + committer Rohit <rollychop@gmail.com>. |

**Before P3**
- `gc_files.py` only cleans `content-files` and keeps by name across releases: safe (it keeps more), but it never cleans `content-files-<n>`, and a gc_delete run would now remove the 16 superseded files from `content-files` (no shipped app pins that release). Make it per release before the first content-files-3.

**Nits (TODO)**
- A bad prop file fails the body's `load` → `onPackFailed` → `discard(body)` (body re-downloaded); `propFor`'s comment says the moves that hold it are dropped instead. Rare (installed files are SHA-checked), recoverable.
- A release-22 user who deleted the 3D files has no `body_chosen_once`, so after the upgrade the body downloads on the first app open, not the next 3D open. Only test phones today.
- The Starting card says "downloading by itself…" even when `ensureAuto` holds back for the daily budget (30 MB; a body is ~1.6 MB).
- Real first-download sizes are about 1.6 MB (Female: body + light + moves + dumbbell) and 1.45 MB (Male); screenshot fakes and README said 1.4 MB (README fixed in the merge).
