# D4a barcode scan: code review

Branch `wip/d4` at 6e01140 (CI green), diff `origin/main...origin/wip/d4` (37 files, +2093/-26). Reviewer: strict code review, read-only.

## Verdict: FAIL (2 must-fix, then recheck)

The structure is sound: offline-only lookup, no network before a tap, frames never written, GTIN maths correct (check digit, UPC-E expansion verified by hand for all four last-digit cases), ODbL attribution on the sheet and in Licences (DbCL text included), EN/HI string sets match one to one, hide modes respected, size +99.6 KB APK. Two problems block the merge: the scanner re-opens the same product right after Add or Dismiss, and the per-frame work is much heavier than needed on the low-end phones that are a fixed priority.

## Findings

### Must fix

1. **The same pack re-triggers right after Add or Dismiss (risk of a duplicate log).** `BarcodeRoute.kt:164-170` calls `resume()` on Add and on Dismiss. `BarcodeAnalyzer.kt:32` then resets the consensus, and the pack is usually still in view. Two frames later (about 100 ms) the same code is confirmed again: haptic, lookup and the serving sheet open again. A second Add logs the food twice. The user can't leave the sheet without moving the phone away first.
   Fix: keep the last handled code in the analyzer or consensus. Ignore it until it has been absent for about 1 s (frames with no read or with another code) or for a fixed cooldown of about 2 s. Add a pure test on `BarcodeConsensus` and `BarcodeAnalyzer`: confirm X, resume, X keeps appearing → no second confirm; X gone for 1 s, then X twice → confirm.

2. **Per-frame cost on low-end phones: about 5 MB of garbage and 4 TRY_HARDER passes per frame, half of them redundant.**
   - `BarcodeReader.kt:48`: `HybridBinarizer` extends `GlobalHistogramBinarizer` and only overrides `getBlackMatrix()`. The 1D readers use `getBlackRow()`, so both loop passes give identical results. Every miss (most frames) does the work twice. Use one `GlobalHistogramBinarizer`.
   - `BarcodeAnalyzer.kt:36-42`: copies the whole Y plane, then copies it again padded (`copyOf(stride*height)`) on most devices, where the last row is shorter than the stride. The padding isn't needed: `Luma.upright` only reads `width` bytes of each row.
   - `BarcodeReader.kt:40-42`, `:113`: `upright` copies the full frame again, then `rotate90` copies the full frame (rotation 90 is the normal portrait case), then `crop` copies, then `crop.rotate90()` copies again. For 1280×720 that is about 4.7 MB allocated per frame, at up to 30 fps.
   - `BarcodeReader.kt:24`: `TRY_HARDER` scans every 3rd row of the 768-row band in both directions, in both orientations, every frame.
   Fix: read the band straight from the `ByteBuffer` with `rowStride` into reused arrays. Map the band to sensor coordinates from `rotationDegrees`, so only the band is copied and only one turn is needed (or use ZXing's `PlanarYUVLuminanceSource` crop plus `rotateCounterClockwise`, as §9.5 planned). Alternate the across-the-box orientation every other frame instead of doing both on every frame. Keep TRY_HARDER only if a quick JVM timing of a 1280×720 rot-90 miss frame stays under about 40 ms on CI. Otherwise drop it and sample about 40 rows across the band. Add a timing or allocation guard test (a miss frame through `read()` stays under N ms or allocates no full-frame copies). Real-phone check 49 (≤ 2 s on the low-end phone) should log frame time.

### Should fix

3. **The analysis band isn't the on-screen guide box.** `BarcodeReader.kt:65` uses a fixed centred band of 0.9 × 0.6 of the frame. `BarcodeScreen.kt:131-132` centres the guide box between the top bar and a panel of up to 55 % of the screen, so the box sits above the frame centre. With 1.6× text the box's top edge falls just outside the band. The band also reads codes far outside the box (behind the panel), for example a second pack. Fix: compute the band from the guide rect through the `PreviewView` transform (CameraX `ViewPort` or `UseCaseGroup`, or the `CoordinateTransform` of camera-view), or at least centre the band on the box's position from layout.
4. **The camera keeps reading while the Type the number sheet is open.** `BarcodeScreen.kt:169-175`: `lookUp` pauses the analyzer only on submit. A read while the user types opens the serving sheet over the number sheet. Pause while `typing` is true (add an `onTyping(Boolean)` action).
5. **A late callback after dispose.** `BarcodeRoute.kt:212`: an analyze already running can still post `code(c)` to Main after `onDispose`. The result is a haptic on a detached view and a lookup for a gone screen. Fix: check a `@Volatile disposed` flag inside the posted block. Optionally set the analysis thread to background priority.
6. **A small race between a typed lookup and a scan.** `BarcodeAnalyzer.kt:31,44`: `paused` is checked only at frame start. A frame in flight when `lookUp` pauses can still confirm and fire a second lookup. Fix: re-check `paused` before calling `onCode`.
7. **UPC-E as typed or as stored by OFF.** `Gtin.kt:19-21,57-68`: a typed 8-digit UPC-E (for example `04252614`) fails the GTIN-8 check, and the user is told the last digit is wrong. Scanned UPC-E codes are looked up only as UPC-A spellings, so OFF rows filed under the 8-digit UPC-E text are missed. Fix: in `candidates()` and `problem()`, also accept an 8-digit number that starts with 0 or 1 when its `upcEToUpcA()` form is valid, and include both spellings. Add tests.
8. **The plan text is out of date (lookup order is a plan change).** `docs/diet-plan.md:518` (§9.5) still says "Lookup: barcode pack, then custom_food.barcode" and "two identical reads in a row". The code checks own foods first and confirms twice within 1.5 s, with frames that read nothing allowed in between. The D4 status line notes the order change, but §9.5 should say the same. The own-food-first order is a reasonable change (a correction wins), but it is a plan change and should be listed for Rohit's decisions record.
9. **Length message and accepted lengths disagree.** `strings.xml:608,611` (EN and HI) say "8, 12 or 13 digits", but `Gtin.LENGTHS` and the 14-digit field accept GTIN-14. Either drop 14 from what typing accepts, or keep it and leave the copy (retail packs never print 14). Pick one and test it.
10. **Test gaps.** No test of `BarcodeAnalyzer` itself (frame closed on every path, pause and resume, consensus reset). `packHeldAcrossTheBox` uses `Band.WHOLE`, not the production `GUIDE` band. `NoNetworkBeforeTapTest` doesn't open `food/barcode`, so add the route to its zero-request walk. No test of the re-trigger in finding 1.

### Minor / nits

11. `BarcodeRoute.kt:197-209`: the Not found card's Download offers no "Use mobile data this time" when Wi-Fi only is on. It just shows Waiting. DataCard elsewhere offers it, so reuse that path.
12. `BarcodeRoute.kt:78-84`: after a permanent denial on an earlier visit, the first tap on Allow camera returns at once with no dialog, and only then does the button switch to Open settings. Check `shouldShowRequestPermissionRationale` with a saved "asked before" flag at start.
13. `DietRepository.kt` (saveCustom): saving a custom food with a barcode silently removes it from another custom food. That is intended, but the form doesn't say so. Add a note under the field when the number is already on another of the user's foods.
14. `strings.xml:628` `barcode_found` (EN and HI) is unused. Remove it.
15. `DietRepository.kt` lookupBarcode/foodByRef: `runCatching` around suspend calls also swallows `CancellationException` (the existing pattern). Rethrow it.
16. `BarcodeAnalyzer.kt:19`: the last frame's Y bytes stay in `buffer` until the screen closes. This is not a leak to disk, but clear it in `onDispose` (`fill(0)`) to match "dropped at once".
17. `BarcodeRoute.kt:144`: `val dark = …ReduceMotionChoice` is misnamed (it is reduce motion, not dark). Rename it.

## Checked and OK
- CameraX: `KEEP_ONLY_LATEST`, YUV_420_888, `image.use {}` closes every frame including early returns, `clearAnalyzer` + `unbindAll` + `executor.shutdown()` on dispose, bound to the NavBackStackEntry lifecycle (stops under other screens), `hasCamera` and bind failure fall back to typing, torch re-applied after rebind.
- Rotation: `rotate90` is clockwise, which matches CameraX `rotationDegrees`. The row stride is handled.
- Check digit (GS1 3-1 weights), the UPC-E→UPC-A table, and `normalise` rejecting a bad check: all correct. Every 8/12/13/14 spelling is tried in both the DAO queries; `ORDER BY quality, length(code)` is sensible.
- Barcode moves between custom foods inside a transaction; the UNIQUE index holds.
- No network before tap: lookups read only diet.db and the pack file; the download starts only from buttons that show the size; Remove affects only the barcode pack (tested).
- Hide calories, diary without numbers and under-18 flow through `ServingSheet(showKcal, showNutrients)` (tested). The attribution survives pack removal (`fromEntry` keeps source `off`).
- Licences: ZXing Apache-2.0 in Licences.kt and THIRD_PARTY_LICENSES; OFF ODbL plus DbCL in the bundled licence text; privacy policy updated (camera row and Barcode scan section).
- EN/HI: 35 new strings, identical key sets; no banned diet words seen.
- Size: +99,640 B APK / +69,085 B AAB, within the 600 KB gate.

## Fix round 1 (wip/d4, 46c8a16 + follow-ups)

| # | Finding | Fix | Test |
|---|---|---|---|
| 1 | Same pack reopens after Add/Dismiss | `BarcodeAnalyzer` keeps the handled code and ignores it until it has been out of view 1 s (no read or another code), counted from resume; another pack is read at once | `TesterBarcodeAnalyzerTest.theSamePackStillInViewAfterResumeDoesNotReopen` (un-ignored), `afterThePackLeavesTheViewItCanBeScannedAgain`, `anotherPackAfterResumeIsReadAtOnce` |
| 2 | Per-frame cost | Band copied straight from the plane's `ByteBuffer` with `rowStride` into one reused array (band mapped through rotation; no upright/rotate/crop copies); one `GlobalHistogramBinarizer`; no `TRY_HARDER`: 80 lines from the middle out, both directions, staggered a third of a step per frame; across pass only every other frame (the way that last read is tried first). JVM: ~0.7 ms and ~77 KB per 1280×720 rot-90 miss frame (was ~4.7 MB). 40 lines was tried and dropped: it missed the blurred+noisy fixture | `BarcodeFrameCostTest` (median < 40 ms, < 230 KB allocated per miss frame, across pass sticks), `onFrameNanos` hook + debug log `KinetryBarcode` for real-phone check 49 (doc updated) |
| 3 | Band ≠ guide box | Screen reports the drawn box (`BarcodeActions.guide`); `Band.fromView` maps it through FILL_CENTER and rotation with a margin; centred 0.9 × 0.6 until known. Box now at a fixed place (UI #4) | `bandFromTheGuideBoxOnScreen`, `aCodeOutsideTheBandIsNotRead`, `theBandMapsThroughEveryRotation`, `theGuideBoxLimitsWhatIsRead`, `theGuideBoxIsReportedInsideTheScreen` |
| 4 | Reads while typing | `BarcodeActions.typing(open)`; route pauses on open, resumes on dismiss only if no result is up; bind applies the current pause | `readingPausesWhileTheNumberSheetIsOpen` |
| 5 | Late callback after dispose | `BarcodeAnalyzer.close()` (frames closed unread), posted block checks `closed`; background-priority thread | `afterCloseNoFrameIsReadAndNothingIsHandedOver` |
| 6 | Pause race | `paused`/`closed` re-checked after the read, before `onCode` | `aPauseWhileTheConfirmingFrameIsReadHandsNothingOver` (pause set from the clock hook) |
| 7 | UPC-E typed / stored | `Gtin.isUpcE`, `accepts`, `upcAToUpcE`; `problem()` and `candidates()` accept a printed UPC-E and give both spellings; a scanned UPC-A also tries its UPC-E text. A number valid as GTIN-8 stays GTIN-8 (one number never means two products). Custom food save and form use `accepts` | `GtinTest.upcEAsTypedIsAcceptedAndSpelledBothWays`, `upcAToUpcEIsTheInverseForEveryLastDigit`, `TesterGtinEdgeTest.typedUpcEIsAccepted`, `TesterBarcodeLookupTest.ownFoodWithATypedUpcEIsFoundByTheScan`, `TesterBarcodeScreenTest.typedUpcEIsLookedUp` (all un-ignored) |
| 8 | Plan text | diet-plan.md §9.5 rewritten (band, lines, double-read rule, re-trigger rule, own foods first marked as owner-confirm); TODO item says the same | — |
| 9 | Length copy vs 14 digits | Kept 14 accepted, copy unchanged (packs never print 14); noted in TODO leftovers | `eightAndFourteenDigitNumbersAreLookedUp` |
| 10 | Test gaps | Analyzer tests (tester's + 4 more), `packHeldAcrossTheProductionGuideBand` (GUIDE band), no-network walk of `food/barcode` is `TesterBarcodeNoNetworkTest` | as listed |
| 11 | Not found Download, Wi-Fi only | "Use mobile data this time" while waiting, and beside Download when on mobile data | screenshot 80r |
| 12 | Permanent denial from an earlier visit | "Asked before" kept in prefs; with no rationale the screen opens on Open settings | existing permission tests |
| 13 | Barcode moves silently | Form note "Now on “X”. Saving moves it here." with the info icon (`DietViewModel.barcodeOwner`) | `customFoodSaysWhenTheBarcodeIsOnAnotherFood`, screenshot 80q |
| 14 | `barcode_found` unused | Removed (EN, HI) | — |
| 15 | `runCatching` swallows cancel | Lookup and `foodByRef` pack reads rethrow `CancellationException` (`orNull`) | — |
| 16 | Last frame's bytes kept | No full-frame buffer any more; `close()` zeroes the band array | — |
| 17 | `dark` misnamed | `reduceMotion` | — |

## Recheck 1 (wip/d4 2db9a44 code, head 1982272 docs only; CI run 51434865668 green)

Diff `6e01140..origin/wip/d4`, tester commits skipped. No `@Ignore` left in the D4 tests.

## Verdict: PASS (one small should-fix, best done before the merge; nits to TODO)

| # | Check | Result |
|---|---|---|
| 1 | Same pack after Add/Dismiss | Fixed. `handled` is suppressed while seen within 1 s (seen time refreshed on every sighting, counted from resume); a null or other code lets the time run out; another pack goes straight to the consensus. Tests un-ignored |
| 2 | Per-frame cost | Fixed. Band copied row by row from the plane `ByteBuffer` with `rowStride` (no full-frame copy, short last row handled by the `limit()` check); one `GlobalHistogramBinarizer`; no TRY_HARDER; 80 lines middle-out, both directions, stagger of a third of a step per frame. `toSensor` checked by hand for 90 and 270 (matches CameraX clockwise rotation). Alternation correct: the way that last read stays first; the other runs on even frames (and every frame when not alternating). Timing/allocation guard test present |
| 3 | Band = guide box | Fixed. `Band.fromView` maps through FILL_CENTER; the preview and the 16:9 analysis frame share the long side in portrait, so the mapping holds for a 4:3 preview too. Real-phone check 49 still the proof |
| 4 | Reads while typing | Fixed (`typing(open)` pauses; resume only with no result up; bind re-applies) |
| 5 | Late callback | Fixed (`closed` checked before and after the read and in the posted block; background thread) |
| 6 | Pause race | Fixed (re-check before `onCode`) |
| 7 | UPC-E | Fixed. `isUpcE` excludes valid GTIN-8 numbers, `upcAToUpcE` is the inverse, both spellings in `candidates()`, save uses `accepts` |
| 8–17 | Rest | Fixed as tabled in Fix round 1 (14-digit copy kept by choice, in TODO) |
| Tester 4–5 | Double read | Fixed: any code seen twice in 1.5 s; A,B,A and A,nothing,A accepted; two different misreads never |
| Tester 6 | Refresh after download | Fixed: card keys on `ui.pack.installed`; `LaunchedEffect(packIn)` looks the number up again |

### New findings
- **N1 (should fix, small): permission flag can show Open settings when a dialog would work.** `BarcodeRoute.kt` opens on Open settings when `ASKED` is saved and there is no rationale. That is also the state after an "Only this time" grant expires, and after the camera is revoked in Settings, so a common case loses the one-tap Allow. Fix: save "denied" from the last result (set on `!ok`, clear on `ok`) instead of "asked", or in settings-only mode launch the request first and open Settings only when it returns denied at once.
- N2 (nit): `lookUp` (typed) closes the sheet without `typing(false)`, so `typingOpen` stays true; it only matters if the camera rebinds in the same composition (then reading stays paused). Set `typingOpen = false` in `lookUp`.
- N3 (nit): `analyzer.close()` runs on the main thread and zeroes `bandBytes` while a read may be running (the KDoc says analysis thread). Harmless (nothing is handed over), but fix the KDoc or post the clear to the executor.

No regressions found in the analyzer crop, binarizer, alternation, out-of-view suppression, typing pause, UPC-E, double read or refresh. Size vs release-12 +117,628 B APK, inside the gate.
