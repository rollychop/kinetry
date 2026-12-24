# D4b code review: food photo suggestions (Beta)

Branch `wip/d4b` at d90a71e (CI green), diffed against `origin/main...origin/wip/d4b` (42 files, +3,481/-17). Read with docs/diet-plan.md §2.7, §9, §11 D4, §12, docs/research-diet/food-vision.md and docs/TODO.md D4b. Reviewer did not edit, commit or push.

## Verdict: FAIL

Two must-fix lifecycle bugs (F1, F2) can crash or leak the native model on real phones. Everything else is should-fix or minor. Privacy holds: no file writes, no image logging, no network before the tap, pinned and atomic download, Delete works, off by default, and off cancels. The pipeline's permissions and the main refusal are sound.

## Findings

### Must fix

**F1. High. The mapped model buffer can be unmapped while MediaPipe still uses it.** `feature/diet/src/main/kotlin/app/klabs/kinetry/diet/vision/FoodEmbedder.kt:35-42`
`buffer` is a local `MappedByteBuffer`. MediaPipe's `BaseOptionsUtils.createExternalFileFromBuffer` passes a direct buffer to native code as a raw pointer (`FilePointerMeta`, no copy). Neither `ImageEmbedder` nor its graph executor or `TaskRunner` keeps a Java reference to the options or the buffer. Once `init` returns, the buffer is unreachable. On Android, a mapped `DirectByteBuffer` is unmapped by its Cleaner at GC, and TFLite or MediaPipe then reads freed memory (constant tensors, the flatbuffer model). That means a SIGSEGV or SIGBUS on a later `embed()`, most likely on low-RAM phones where GC runs often. The pose coach avoids this by using `setModelAssetPath`.
Fix: use `setModelAssetPath(model.absolutePath)` (native code opens and maps the file itself), or keep `buffer` in a `private val` field until `close()`. Add a JVM test that `MediaPipeFoodEmbedder` keeps the buffer as a field (reflection), or a comment plus a real-phone step in check 54: open the screen, force GC (`adb shell am send-trim-memory … RUNNING_CRITICAL`), then take 5 photos.

**F2. Medium-High. Leaving the photo screen while the model opens leaks the native embedder.** `feature/diet/src/main/kotlin/app/klabs/kinetry/diet/vision/PhotoViewModel.kt:139-143` with `VisionPacks.kt:243-246`
`openEmbedder()` runs in `withContext(Dispatchers.IO)`. If `viewModelScope` is cancelled while it runs (the user taps Back during OPENING, which can take 0.5–2 s on the 2 GB phone), `withContext` throws `CancellationException` on return and drops the embedder it just built. `runCatching` swallows that, so `opened == null` and nothing closes it. Each quick open and back leaks a native graph of tens of MB, which breaks acceptance 3 ("no leak after 10 open/close") and check 54.
Fix: build it under `withContext(NonCancellable + io)` (or return it through `suspendCancellableCoroutine` with an `onCancellation` close), then do the `cleared` check as now. Don't let `runCatching` eat `CancellationException`. Add a test with a fake source whose `openEmbedder` suspends: clear the VM mid-open, then resume, and assert the fake was closed.

### Should fix

**F3. Medium. A capture that lands as the screen closes can leave the embedder open and the photo unrecycled.** `PhotoViewModel.kt:152-190`
`captured()` sets `busy = true`, then `viewModelScope.launch`. If the scope is already cancelled, the launch never starts. That happens because `ViewModel.clear()` cancels the scope before `onCleared()`, and because the callback runs on the camera thread and dispatches to Main. Either way the `finally` inside `withContext` never runs: `busy` stays true, `onCleared` skips the close, the embedder leaks and the bitmap waits for GC. A cancellation before `withContext` enters its block does the same.
Fix: `launch(start = CoroutineStart.ATOMIC)`, with the try/finally around the whole body (outside `withContext`). The finally resets `busy`, closes the embedder if `cleared`, and recycles `photo` if the pipeline never took it. Also move `VisionScoring.score` inside the `runCatching` (line 172): a dimension mismatch now throws in `viewModelScope` and crashes the app. The SHA tie makes this unlikely, but it costs nothing.

**F4. Medium. The parity gate is measured on the same images the fp16 layers were chosen on.** `tools/diet-data/vision/convert.py:183-231`, `check.py:126-154`
`mixed_search` ranks layer sensitivity on `imgs[:8]` and stops adding fp16 layers once all 32 gate images reach 0.985. `check.py` then gates the same 32 images. The reported min 0.9895 is selection-biased. With plain int8 at 0.74–0.76, real photos may fall well below. Fix: generate a second synthetic set with another seed, held out from the search, and gate on it, plus a few CC0 Commons food photos if the eval manifest exists. Record both sets' cosines in report.md.

**F5. Medium. A new dish index always re-downloads the 19 MB model (plan acceptance 2).** `VisionPacks.kt:190-195`, `VisionWorker` line 316, `publish_vision.py` manifest
Model and index share `visionVersion`. A new recipe means a new `vision-v<M+1>` with `food-vision-v<M+1>.tflite.gz` at version M+1, and `have.version != e.version` forces the model again. Conversion also isn't shown to be byte-reproducible, so even its SHA would change and the index would be tied to the new hash. Plan §11 D4 acceptance 2 says "a new dish index downloads without re-downloading the model". Fix: give the model its own version (or skip the download when the installed unpacked SHA-256 equals the manifest's, whatever the version). Let a release carry an index only, pointing at the previous model's URL and hash. At the least, note the deviation in diet-plan.md §9.2 and TODO.

**F6. Medium. Memory and speed on low-end phones are unmeasured, and the camera thread does not survive OOM.** `PhotoRoute.kt:194`, `:236-237`, `FoodEmbedder.kt`
The mixed model is weight-only int8 plus fp16, so every weight goes through DEQUANTIZE to fp32. At runtime that is roughly the fp32 tower (~70–80 MB native) on top of the 22.6 MB mapping, and XNNPACK may not take convs whose filters are no longer static. Check 54 times the photo but doesn't measure memory. `image.toBitmap()` is wrapped in `catch (e: Exception)`, so an `OutOfMemoryError` on the camera thread crashes the app.
Fix: catch `Throwable` there and in `square()`'s callers (and leave the ImageProxy closed). Ask CameraX for about 640×480: CLIP only needs 224, which also cuts the decode to about 1.2 MB and the aliasing in F9. Add to check 54 `adb shell dumpsys meminfo in.klabs.kinetry.debug` (PSS) on the photo screen, and the all-int8 vs mixed timing the TODO mentions. Consider `ActivityManager.isLowRamDevice()` → show the Beta as unavailable rather than crash.

**F7. Low-Medium. Vision venvs are not reproducible.** `requirements-check.txt` (`numpy` unpinned), `requirements-convert.txt` (`regex`, `tqdm` unpinned), `pip install --upgrade pip` unpinned, apt packages unpinned, no `--require-hashes`.
Plan §9.2 asks for hashes. The TODO lists this as not built, and the `pip freeze` output helps. Fix: pin every line with `==`, pin pip, and move to `--require-hashes` lock files before vision-v2. Note that the build job that runs this code is read-only (good), but its artifact is what publish ships.

### Minor

**F8. Low. Stale "int8" wording.** `FoodEmbedder.kt:28` ("int8 TinyCLIP image tower"), `THIRD_PARTY_LICENSES.md` ("converted to int8 TFLite") and `app/src/main/assets/licenses/model-TinyCLIP-MIT.txt` ("Converted to TensorFlow Lite (int8)"). The shipped model is mixed int8/fp16. Say "int8 and float16". diet-plan.md §2.7 still says top-5 chips with kcal, but the build shows top 3 in words without kcal (a fine choice, and safer under Hide calories). Update §2.7 and §9.3 (TOP = 3).

**F9. Low. Preprocessing differs from CLIP's and isn't covered by the gate.** `FoodEmbedder.kt:75-95`. A single bilinear `createBitmap` from about 960 px to 224 px aliases, while CLIP uses an antialiased bicubic resize. The gate feeds 224×224 synthetic images, so this path is untested. Fix: the smaller capture from F6, or halve with `createScaledBitmap(filter=true)` steps until under 2×224, then the final scale.

**F10. Low. Scoring constants assume CLIP's logit scale.** `VisionScoring.kt:12` (T = 0.01 means a scale of 100). Read `model.logit_scale.exp()` in `convert.py` and record it in report.md (or the index header) so T matches TinyCLIP. Non-food vectors are single prompts while dish vectors are averages of up to 9 prompts. Averaged centroids tend to score higher, which biases against the non-food line. Ensemble the non-food prompts too, or tune `NON_FOOD_MARGIN` on the eval set later.

**F11. Low. A dead test and gaps.** `VisionPacksTest.thisBuildPinsNoModelYetSoNothingCanBeDownloaded` now returns at once because pins exist. Give it a `manifestSource = { null }` / empty-pins case so it keeps running. No test covers the Settings `toggle(false)` → `cancelDownload()` wiring in `DietEntry.kt:219-222`; `VisionPacksTest` tests only `cancel()`. No test covers F2 or F3.

**F12. Low. The model opens before the camera permission.** `PhotoRoute.kt:91` calls `prepare()` while the explainer is still up, so a user who then declines has paid the load and memory for nothing. Call `prepare()` once `granted`.

**F13. Low. A tap can race the install check.** `DietEntry.kt` SearchRoute: `photoReady` starts false until `produceState` reads disk, so a quick tap on the camera icon opens Settings even when the model is installed. Hold the tap until the first read, or read `installed()` in the click handler off Main.

**F14. Info. The checkpoint licence source.** The checkpoint comes from the personal repo `wkcn/TinyCLIP-model-zoo` (the TinyCLIP author's), while `model.lock.json` cites Cream's MIT LICENSE. I could not open that repo from here. Add the link that connects the two (the Cream TinyCLIP README's model-zoo links, or the HF model card's MIT) to `model.lock.json`'s licence comment. The LAION-400M note is present in the Licences screen, THIRD_PARTY_LICENSES and the release notes, as §12 item 4 asks.

## Checked and fine
- **Photo never written:** `takeInMemory` uses only `OnImageCapturedCallback`, the ImageProxy is closed in `finally`, and `PhotoPipeline` recycles the camera bitmap and the square (MediaPipe's `BitmapImageContainer.close()` also recycles). No `Log`, `cacheDir`, temp file, `compress` or MediaStore anywhere in the new code. Tests check the file tree and the source.
- **Network:** nothing before the Download tap (`VisionPacksTest`, `PhotoViewModelTest`). Downloads go through `DietPacks.fetcher`/`guardState` (allow-list, NetGuard). The manifest is pinned by `VisionPins` (manifest SHA plus per-file SHAs), and the URLs are github.com release assets only.
- **Install:** `PackDownloader` (Range resume, cooperative cancel, caps, unpacked SHA, atomic rename). Index first, model is TFL3, index tied to the model's SHA. `noBackupFilesDir`. Delete takes the install lock after cancelling, and the `removals` counter stops a running worker.
- **Embedder lifecycle in the normal path:** opened once per screen, closed in `onCleared`, or after a running look via `busy`. One embed at a time. CPU/XNNPACK only, as plan §9.1 says. There is no GPU path, and none should be added without a GPU parity gate (TFLite's GPU delegate is unverified with weight-only int8/fp16 DEQUANTIZE). The CPU run is proven by the gate through MediaPipe 1.4.0's Python ImageEmbedder on x86. ARM numerics are left to checks 53–54.
- **Index format:** the Kotlin reader matches `index_file.py` (fixture test). Counts are bounded, there is no int overflow, and half floats are handled. Scoring matches §9.3 except TOP and the kNN, which is not built and is in the TODO.
- **food-vision.yml:** `contents: read` at the top. Only publish and report can write, and they run only our scripts. `publish` defaults to false and is refused on main and on tags. The release is a prerelease, not latest. The run is idempotent and won't change a vision release. Checkpoint and Cream commit are pinned by SHA. Actions are tag-pinned like the other workflows. The force push goes only to the throwaway ci-output branch, as in debug-build.yml.
- **Single .gz instead of parts:** acceptable. The parts were for jsDelivr's 20 MB file limit, and jsDelivr is off (§12 item 2). At 19.2 MB the model stays under that limit if the mirror is ever turned on, but with little room.
- **Settings:** Photo suggestions is off by default (`photoBeta = false`). Off cancels the download, and the camera icon shows only when it's on. Under-18 and Hide calories: the photo screen shows no numbers, and the serving sheet uses `showKcal`/`showNutrients`. The privacy policy section is accurate.
- **APK +170 KB:** no new native code. `tasks-vision` was already in the app, and `-keep class com.google.mediapipe.**` already kept all of MediaPipe. The growth is our code (about 1.3k lines of Compose, view model and packs), about 40 strings × 2 locales, the 1 KB manifest and the 2 KB licence text. If that figure came from the debug APK (no R8), re-check it on the release size gate after the merge. I didn't break the APK down: no SDK here.

## Recheck needs
F1, F2 and F3 fixed with tests (F2/F3 in `PhotoViewModelTest`). F4 a held-out gate set (dry build `[vision-build]`; republishing is not needed if the current model passes the held-out set, so just record it). F5 fixed or documented as a deviation. F6 Throwable catch, smaller capture and a meminfo step in check 54.

## Fix round 1 (wip/d4b f7a23ea, 3ce900a, 9df9243)

| # | Status | Fix |
|---|---|---|
| F1 | Fixed | `MediaPipeFoodEmbedder` keeps the mapped buffer in a field until `close()`; reflection test `theFoodEmbedderKeepsItsMappedModelAsAField`; check 54 adds the RUNNING_CRITICAL trim + 5 photos. |
| F2 | Fixed | Open under `NonCancellable`; an embedder that finishes after the screen left is closed; `CancellationException` no longer eaten. Test with a suspending fake source. |
| F3 | Fixed | `launch(start = ATOMIC)`, try/finally around the whole body (busy reset, close if cleared, photo recycled if never taken); scoring inside the error path (tester B1). |
| F4 | Fixed | Held-out synthetic set (seed 1000003) never seen by the per-layer search; gate needs both sets. Dry build run 51514253981: pinned/mixed min 0.9895 search set, **0.9899 held-out** (mean 0.9963). No republish needed. |
| F5 | Fixed | Installed is decided by unpacked SHA-256, not version; `"reuseModel": true` publishes an index-only `vision-v<M+1>` that copies the model entry. Test `aNewIndexAloneDoesNotDownloadTheModelAgain`. Plan §9.2 "As built". |
| F6 | Fixed (part) | Capture at 640×480, `Throwable` caught on the camera thread; check 54 measures PSS before/after 10 rounds and after the trim. `isLowRamDevice()` hiding left to check 54's result (TODO). |
| F7 | Fixed | Check/meta venvs `--require-hashes` (`requirements-*.lock`, `lock_hashes.py`), pip pinned, convert pinned by version (`constraints-convert.txt`; +cpu torch wheels come from PyTorch's index). |
| F8 | Fixed | "int8 and float16" in FoodEmbedder, THIRD_PARTY_LICENSES, licence asset; plan §2.7/§9.3 top-3. |
| F9 | Fixed | Halving `createScaledBitmap(filter = true)` steps to under 2×224, then the final scale (plus the smaller capture). |
| F10 | Fixed (part) | Logit scale recorded: **TinyCLIP's is 50, not 100**, so `VisionScoring.TEMPERATURE` is now 0.02; `model.lock.json` records 50.0 and `check.py` fails a run whose scale doesn't match the app's T (unit test). Non-food ensemble / margin tuning needs an index release and the eval set: TODO. |
| F11 | Fixed | Dead test now runs with no manifest; `photoToggle` off → cancel then save, tested; F2/F3 tests added. |
| F12 | Fixed | `prepare()` only once the camera is granted. |
| F13 | Fixed | The camera tap reads `installed()` off Main at the tap. |
| F14 | Fixed | `model.lock.json` `licenceSource` links the pinned Cream TinyCLIP README model-zoo row to the checkpoint URL. |

## Recheck 1 (wip/d4b 9df9243 code, head 7ff8402 docs; diff d90a71e..origin/wip/d4b, 41 files)

### Verdict: PASS

CI green on 9df9243 (Debug build 51537400384, Food data, Food photo model). Core tests pass locally (`tools/core-test`), vision Python tests 14/14. No `@Ignore` left in the D4b tests (d4b/*, VisionScoring*, ScreenshotsTestPhoto); B1–B10 un-ignored.

| # | Verdict | Checked |
|---|---|---|
| F1 | PASS | `MediaPipeFoodEmbedder.buffer` is a `@Volatile` field, read in `embed()` (so R8 can't drop it as write-only), nulled only after `embedder.close()`. Reflection test + check 54 trim step. |
| F2 | PASS | `ensureActive()` before the open, then open + hand-over/close in one `withContext(NonCancellable + io)`; a late embedder on a cleared VM is closed; Throwable from the open → FAILED, no CancellationException swallowed outside it. Suspending-fake test. |
| F3 | PASS | `launch(start = ATOMIC)`; `taken` flag set inside `withContext(work)`, so a cancel before the block runs recycles the photo in the outer finally; busy reset and close-if-cleared in the same finally; scoring inside the catch (B1). `PhotoPipeline.embed` recycles photo + square on every path. |
| F4 | PASS | Held-out set (seed 1000003) made in convert.py, never passed to `mixed_search`; `passes()` needs both sets; pinned model is measured every run (0.9899 held-out min, recorded). |
| F5 | PASS | `installedFile` and `VisionWorker` decide by unpacked SHA, not version; `reuseModel` → convert `--skip-quant`, check gates only the pinned model, publish copies the pinned entry after a SHA match and uploads only files whose URL is in the new release. Test `aNewIndexAloneDoesNotDownloadTheModelAgain`. |
| F6 | PASS (part, as agreed) | 640×480 capture, `catch (t: Throwable)` around `toBitmap()` with `image.close()` in finally, OOM inside `square()` frees the halved copy; low-RAM hide left to check 54 (TODO). |
| F7 | PASS | pip, check and meta venvs `--require-hashes`; convert pinned by version via constraints (torch +cpu index), freeze kept. |
| F8, F9 | PASS | Wording; halving `createScaledBitmap(filter=true)` until < 2×224, intermediates recycled. |
| F10 | PASS | `TEMPERATURE = 0.02` = 1/50; `model.lock.json` logitScale 50.0; convert.py records `logit_scale.exp()`; check.py reads T from VisionScoring.kt and fails when scale·T is off by > 5 %; plan §9.3 says T = 0.02. Consistent end to end. |
| F11–F14 | PASS | Dead test now runs with no manifest; `photoToggle` cancel-then-save tested; `prepare()` only once granted; tap reads `installed()` off Main; licence source linked. |
| B1–B8 | PASS | Scoring: non-finite/zero embedding → nothing; not-food caps at UNSURE; CLOSE strictly > 0.5. Index: NaN/Inf, non-unit (±0.05) rows and duplicate ids refused. |

### Minor (not blocking; TODO is fine)
- **R1. Low.** `retry()` can be called twice before the first reopen lands (double tap on Try again within a frame): two opens run, and the second `embedder = e` overwrites the first without closing it. Guard the hand-over with `embedder == null` (else close `e`), or ignore `retry()` while OPENING.
- **R2. Nit.** `tools/diet-data/vision/convert.py:315` comment still says `VisionScoring.TEMPERATURE = 0.01`; say 0.02 / scale 50.
- No regressions found: Hindi `food_add_to` now uses `slotLabelIn` in all three callers (English unchanged); SearchRoute's tap-time check navigates from a remembered scope (cancelled if the screen leaves).
