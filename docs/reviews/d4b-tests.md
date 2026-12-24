# D4b photo suggestions: tester report

Branch `wip/d4b-tests` (from `wip/d4b` d90a71e). Tests only. Every bug test is `@Ignore("BUG: …")` and ran un-ignored once (core locally, Robolectric on CI runs 51505449408 and 51507942872) to confirm it fails.

## Files added
- `core/src/test/kotlin/app/klabs/kinetry/core/diet/VisionScoringEdgeTest.kt` (25 tests): ties, top 0/large, non-food, only non-food prompts, nothing allowed, NaN/Inf/zero embeddings, wrong dims, softmax extremes, hand-built index files (version/magic, header dims ≠ vectors, dim 0/4097, negative/huge counts, an id longer than the file, every truncation, NaN/Inf vectors, zero rows, duplicate ids), all 65 536 half-floats.
- `feature/diet/src/test/kotlin/app/klabs/kinetry/diet/d4b/TesterPhotoFlowTest.kt` (16): bad model output in the VM, double tap while looking, photo after the screen closed, delete model mid-look, a new VM after process death, retake during a look, every rotation × odd frames (1×1, 4000×3, 3×4000…) with both bitmaps recycled, the square recycled when the model throws, an already-recycled frame, no file written in data/cache/files/no-backup/external/obb across a session, only Add logs (one `vm.log` and it sits inside onAdd; the VM never writes), the sheet gets `ui.showKcal` (Hide calories + under-18) and `ui.showNutrients`, the switch off by default.
- `…/d4b/TesterVisionPacksTest.kt` (13): pins (manifest sha, file sha, one extra byte, GitHub-only URLs), screenshot size vs manifest, no manifest → no work, Wi-Fi only → UNMETERED, "mobile data once" replaces the waiting work with CONNECTED, Wi-Fi off → CONNECTED, a double tap makes one work item, a broken download resumes with Range from the exact byte (index not fetched again), cancel, Delete during a download (worker fails, model never fetched, nothing installed, tmp empty), installed index truncated → NO_MODEL, model v2 manifest makes the v1 files "not installed" and then installs v2, an index on disk for another model is never used.
- `…/d4b/TesterPhotoScreensTest.kt` (EN 6 + HI 2): no numbers/kcal/% on the photo screen (EN+HI), switched off shows no model card/Download/Delete (EN+HI), each suggestion is one clickable TalkBack node with name + strength word, Take photo disabled while looking and enabled when ready, the search camera button only when on and labelled "Suggest from a photo", "Not here? Search" only below suggestions.

## Bugs (ignored tests, un-ignore when fixed)
| # | Test | Bug |
|---|------|-----|
| B1 | `TesterPhotoFlowTest.modelOutputWithTheWrongDimsShowsFailedNotACrash` | **Must fix.** Model output length ≠ index dim (e.g. model and index out of step): `VisionScoring.score`'s `require()` runs outside `runCatching` in `PhotoViewModel.captured`, the coroutine dies and the screen **stays in LOOKING forever** (Take photo disabled). Fix: wrap scoring in the runCatching, so the result is FAILED. |
| B2 | `VisionScoringEdgeTest.notFoodNeverComesWithACloseMatch` | **Must fix** (UI M1). `notFood = true` still labels the top dish CLOSE, so the screen shows "doesn't look like food" above "Close match". Fix: cap matches at UNSURE when notFood. |
| B3 | `VisionScoringEdgeTest.aNaNEmbeddingSuggestsNothing`, `anInfiniteEmbeddingSuggestsNothing`, `TesterPhotoFlowTest.nanModelOutputShowsNoRows` | A NaN or Inf embedding gives three "Long shot" rows with NaN probability. Fix: return no suggestions (or FAILED) when the embedding or scores aren't finite. |
| B4 | `VisionScoringEdgeTest.aZeroEmbeddingSuggestsNothing`, `TesterPhotoFlowTest.allZeroModelOutputShowsNoRows` | An all-zero embedding gives a uniform softmax, so three "Possible" rows. Fix: a zero-length vector suggests nothing. |
| B5 | `VisionScoringEdgeTest.aTwoWayTieIsNotTwoCloseMatches` | A 50/50 tie labels both dishes "Close match" (`p >= 0.5`). Fix: `>` 0.5, or CLOSE only for the top row with a margin over the second. |
| B6 | `VisionScoringEdgeTest.nanOrInfiniteVectorsInTheFileAreRefused` | `VisionIndex.parse` accepts NaN/Inf halves, so a corrupted but well-sized index loads and every score is NaN. Fix: reject non-finite values. |
| B7 | `VisionScoringEdgeTest.allZeroDishVectorsAreRefused` | `parse` accepts all-zero (not unit-length) rows. Fix: reject rows with ‖v‖ far from 1 (say ±0.05; fp16 rounding is ~1e-3). |
| B8 | `VisionScoringEdgeTest.duplicateIdsAreRefused` | `parse` accepts duplicate dish ids. Fix: reject them. |
| B9 | `TesterPhotoScreensTest.notHereSearchOnlyBelowSuggestions` | UI M2: "Not here? Search" is shown in ready/looking/failed/no-model/camera-failed. Fix: "Search instead" outside RESULT. |
| B10 | `TesterVisionPacksTest.theScreenshotsShowTheRealDownloadSize` | UI S2: the screenshot fixture hardcodes 17,912,334 B, but the vision-v1 manifest is 19,575,290 B. Fix: take the sizes from the bundled manifest. |

## Passed (no bug found)
No files written, and bitmaps recycled on every path (errors, rotations, double taps, closed screen). Only Add logs. Hide calories/under-18 reach the sheet. Off by default. No network or work before the tap. Pins hold. Wi-Fi only, mobile data once and double-tap rules hold. Range resume is exact. Delete mid-download wins. Version bumps and mismatched or truncated indexes are refused. Suggestion rows are proper TalkBack nodes.

## Notes for the fixer
- A Delete while a look runs doesn't close the open (memory-mapped) model until the screen leaves. That's harmless on Linux, but the next photo on that screen still works after "Delete". Consider sending the screen to NO_MODEL after Delete.
- `installed()` doesn't re-check the index file, so a corrupt index shows "installed" in Settings but "isn't on this phone" on the camera. Consider re-hashing at prepare, or Settings showing "Damaged, download again".
- CI flakes seen: Robolectric jar 429 and `PlayAppUpdaterTest.flexibleHappyPath` (0.42 vs 0.0), both passed on rerun and neither comes from D4b.

## Fix round 1 (wip/d4b; tests branch merged, every @Ignore removed)

| # | Status | Fix |
|---|---|---|
| B1 | Fixed | Scoring runs inside the capture's error path: a dimension mismatch ends in FAILED, never stuck in LOOKING. |
| B2 | Fixed | `notFood` caps every row at Unlikely. |
| B3 | Fixed | A NaN or infinite embedding (or score) suggests nothing. |
| B4 | Fixed | A zero-length embedding suggests nothing. |
| B5 | Fixed | Close match only strictly above 0.5, so a 50/50 tie is two Possible rows. |
| B6 | Fixed | `VisionIndex.parse` refuses NaN/Inf halves. |
| B7 | Fixed | `parse` refuses rows whose length is far from 1 (±0.05). |
| B8 | Fixed | `parse` refuses duplicate dish ids. |
| B9 | Fixed | "Search instead" outside RESULT. |
| B10 | Fixed | Screenshot sizes come from the bundled manifest. |
| Notes | Deferred | Delete during a running look and a damaged index still reading as installed in Settings are in docs/TODO.md (low impact). The softmax temperature changed to 0.02 (TinyCLIP's logit scale is 50); the edge tests use explicit T and still pass. |
