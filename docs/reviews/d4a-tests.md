# D4a barcode scan: tester report

Branch `wip/d4-tests` (from `wip/d4` 6e01140), head 859bb51, author Rohit. Tests only; no main code changed. CI green: run 51419193588 (Debug build). Bug check: `wip/d4-tests-bugcheck` (cc87abd; every `@Ignore("BUG: …")` removed). Run 51416050149 failed on exactly the 8 feature bugs below. The core bug was confirmed failing locally with `tools/core-test`. The 9th failure in that run came from a test fixture issue, which is fixed in 859bb51. `wip/d4-tests-bugcheck` is safe to delete.

## Files (7 new test classes)
- `core/src/test/.../core/diet/TesterGtinEdgeTest.kt`: leading zeros, every spelling maps to one GTIN-14, EAN-8 never read as a cut EAN-13, every wrong check digit, lengths other than 8/12/13/14, separators, NBSP, Devanagari digits, UPC-E expansion for both number systems and all ten last digits, ISBN, ISSN, coupons and in-store codes (valid numbers, simply not found).
- `feature/diet/src/test/.../d4/pure/TesterBarcodeDecodeTest.kt`: decoding robustness. Very low contrast, noise, inverted, cut-off code, two packs in the frame, and QR ignored: each gives the right number or nothing, never a wrong one. UPC-E in both systems, EAN-13 with a leading 0, EAN-8, ISBN, odd frame sizes. Double-read consensus: two misreads, window edges, a clock that goes back.
- `.../d4/TesterBarcodeAnalyzerTest.kt` (new): the CameraX analyzer with fake `ImageProxy` frames. A code is handed over once and reading pauses. Every frame is closed (paused, no planes, stride padding, tiny frame). Another pack after resume is read at once, and the same pack after a 1.2 s gap is read again. A read before a pause doesn't combine with one after resume. Covers code-review #10 (no analyzer test) and must-fix #1.
- `.../d4/TesterBarcodeLookupTest.kt`: own food found without the pack (EAN-8 saved, EAN-13 scanned); own food under another spelling wins over the pack; clearing or blanking the barcode gives the pack back; deleting the food gives Not found or the pack; Add as my food then rescan finds and carries the barcode, and a second Add moves it; typed spaces cleaned; ISBN/ISSN not found; invalid numbers never reach the databases; the pack downloaded later is found; the pack removed mid-scan gives Not found (no stale product, no download).
- `.../d4/TesterBarcodeScreenTest.kt`: permission first ask, denied once and don't-ask-again (Open settings + Type the number), no camera start or download without permission, camera can't start → typing works, Look up off until typed, digits only incl. Devanagari, cut at 14, 8- and 14-digit numbers looked up, Not found while downloading shows progress (no second button), typing-only Not found reopens typing, Add as my food → Save returns to the scan and the next look-up finds the own food (no OFF credit, nothing logged without Add), pack removed then typed number offers the download again (not started), under-18 diary sees no kcal or macros on a scanned product (credit stays).
- `.../d4/TesterBarcodeNoNetworkTest.kt` (new): with the real pack manager and nothing installed, the barcode route makes no download client and no request. This covers the permission screen and the camera-failed → type → Not found path. The one size-showing tap starts exactly one barcode download and no food-data download. Covers code-review #10 (NoNetworkBeforeTapTest skips food/barcode).
- Hide calories on the found sheet is already covered by `BarcodeFlowTest.hideCaloriesShowsNoKcalOnTheProduct`, so there is no duplicate.

## Bugs (each `@Ignore("BUG: …")`, each confirmed failing once un-ignored)
1. **Must-fix #1: the same pack reopens after Add or Dismiss.** `TesterBarcodeAnalyzerTest.theSamePackStillInViewAfterResumeDoesNotReopen`: after `paused = false`, the same pack still in view is confirmed again about 100 ms later.
2. **A typed UPC-E is refused** (code-review #7). `TesterGtinEdgeTest.typedUpcEIsAccepted` (core): `Gtin.problem("04252614")` says the check digit is wrong. `TesterBarcodeScreenTest.typedUpcEIsLookedUp`: the screen says "the last digit doesn't match".
3. **An own food saved with a typed UPC-E loses its barcode.** `TesterBarcodeLookupTest.ownFoodWithATypedUpcEIsFoundByTheScan`: the scan, which gives the UPC-A form, never finds it.
4. **Consensus: A, misread, A is never accepted.** `TesterBarcodeDecodeTest.consensusAcceptsACodeReadTwiceAroundAMisread`. The KDoc says "read twice within the window".
5. **Consensus stalls on alternating misreads.** `consensusDoesNotStallOnAlternatingMisreads`: with A, B, A, B … for 3 s, nothing is accepted.
6. **Not found is stale after the pack arrives.** `TesterBarcodeScreenTest.notFoundDoesNotSayTheDataIsMissingOnceItIsThere`: with the pack now installed, the card still says the data isn't on this phone. Look the number up again, or key the text on `ui.pack.installed`.
7. **The typed-number error has no error semantics.** `aWrongNumberIsAnnouncedAsAnError`: no `Error` or live-region node. This matches UI critique #1.
8. **The keyboard action doesn't look up.** `keyboardActionLooksUp`: the field's imeAction is Next, with nothing to go to.

## Not testable without a code change (for the fixer)
- Code-review #4 (camera reads while the Type sheet is open) and #6 (pause race) need an `onTyping` action or a pause re-check hook. #5 (late callback after dispose) needs a disposed flag. Add tests with those fixes.
- Code-review #9: the length message says "8, 12 or 13" while 14 is accepted (`eightAndFourteenDigitNumbersAreLookedUp` pins today's behaviour). If 14 is dropped, update that test.
- Code-review #2 (per-frame cost): no timing guard added. Add one with the band rewrite.

## Notes
- The custom food form shows the Energy field only when the profile shows numbers (container `reset(DONE)` here), so the test fills it only when present.
- One CI run hit Maven Central HTTP 429 on the Robolectric jar (`:core:update`). It was rerun, then superseded by 859bb51.

## Fix round 1 (wip/d4)

| Bug test | Fix | Status |
|---|---|---|
| 1 `theSamePackStillInViewAfterResumeDoesNotReopen` | handled code ignored until out of view 1 s | un-ignored |
| 2 `typedUpcEIsAccepted`, `typedUpcEIsLookedUp` | `Gtin.isUpcE`/`accepts`, both spellings | un-ignored |
| 3 `ownFoodWithATypedUpcEIsFoundByTheScan` | save keeps a printed UPC-E; a scanned UPC-A also tries its UPC-E text | un-ignored |
| 4 `consensusAcceptsACodeReadTwiceAroundAMisread` | consensus keeps every code read in the window | un-ignored |
| 5 `consensusDoesNotStallOnAlternatingMisreads` | same | un-ignored |
| 6 `notFoundDoesNotSayTheDataIsMissingOnceItIsThere` | card keys on `ui.pack.installed`; route looks the number up again when the data arrives | un-ignored, plus `notFoundIsLookedUpAgainOnceTheDataArrives` (route) |
| 7 `aWrongNumberIsAnnouncedAsAnError` | `DietField(error)`: error semantics + live region | un-ignored |
| 8 `keyboardActionLooksUp` | IME Done looks up | un-ignored |

Hooks asked for: `BarcodeActions.typing(open)` (#4), `paused` re-checked after the read (tested by pausing from the clock hook, #6), `BarcodeAnalyzer.close()`/`closed` (#5), `onFrameNanos` + `BarcodeFrameCostTest` timing and allocation guard (#2). `BarcodeDecodeTest.consensusNeedsTwoReads` updated: A, B, A now counts (the new rule). Tests that scrolled to panel buttons no longer scroll (the buttons are pinned).
