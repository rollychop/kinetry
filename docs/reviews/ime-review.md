# Keyboard (IME) fix — code review, UI/UX critique, tests

Branch `wip/ime` at 5964f449 (+ f2265815 docs), diff `origin/main...origin/wip/ime`. Screens: screens/ime (26). Reviewer date 2026-12-24.

## Verdict: PASS with fixes (2 should-fix, merge after fix round 1)

The core fix is sound: Rohit's bug (Body → Measure waist/neck under the keyboard) is fixed at 1.0×, 1.6× and in Hindi 1.6×; every covered screen keeps the focused field above the keyboard and the Save bar sits on it. No existing screenshot changed (ci-screens-main vs ci-screens-wip-ime: only the 26 new ime-* files differ). Two behaviours do not match what the branch claims (Next on the last field, landscape), both caught by tests.

## Code review

| # | Sev | Where | Finding | Fix |
|---|-----|-------|---------|-----|
| C1 | should-fix | core/designsystem/.../kit/Ime.kt:85 `nextOrClose`, diet/ui/Inputs.kt:98 | Next on the last DietField leaves a text field focused (keyboard stays up). `moveFocus(FocusDirection.Next)` returns true from the last field (Compose wraps / finds another focus target), so `clearFocus()` never runs. Confirmed failing in ImeEdgeTest, Big, HindiBig (`nextOnTheLastFieldClosesTheKeyboard`, @Ignore). Real-phone check 65 promises the opposite. | Don't rely on moveFocus's return: give DietField a `last: Boolean` (or `imeAction` param) so the last field of a form uses ImeAction.Done → clearFocus, or put `focusProperties { next = FocusRequester.Cancel }` on the last field and keep nextOrClose for the rest. Un-ignore the test. |
| C2 | should-fix (minor in use) | Ime.kt:66 `bringIntoView(Rect(.. size.height + below))` | When field + sticky bar + 16dp gap is taller than the space left (landscape, 411dp phone, 200dp keyboard), the request is larger than the viewport and the field is left 21dp under the Save bar (field 309–477 px, bar top 414 px at 3×). `ImeLandscapeTest.measureWaist` @Ignore. Video link and plate name sheets pass in landscape. | Cap `below` so `size.height + below` fits the scroll viewport (drop the gap first, then part of the bar allowance), or let the sticky bar scroll inline when the viewport is shorter than ~2× bar height. |
| C3 | nit | Ime.kt:108 `subcompose(BarFrameSlot.CONTENT) { Box(... consumeWindowInsets(PaddingValues(bottom = barDp)) ...) }` | A new content lambda each measure pass forces the slot's root to recompose on every KtBarFrame measure (Scaffold does the same; cost is one Box, NavHost itself skips). Measured correctly in one pass: content and bar agree in the same frame (tested). | Optional: hoist `barDp` into a state and pass a remembered lambda, or leave as is. |
| C4 | nit | Ime.kt:53 `= composed {` | `composed` is discouraged (allocations per use, on every DietField). | Later: Modifier.Node. |
| C5 | nit | Controls.kt:246 `onSearch = { keyboard?.hide() }` | Search hides the keyboard but keeps focus (cursor keeps blinking; Back then leaves the screen as expected). | Also `focusManager.clearFocus()`. |
| C6 | info | KinetryApp.kt:607 `KtToastHost(... padding(bottom = 88.dp))` | On a tab with the keyboard up (Library search) a toast at 88dp sits under the keyboard. No toast fires while typing there today. | None now; if one is added, pad the toast host by imePadding too. |
| C7 | info | KtSheet (Surfaces.kt:88) | ModalBottomSheet's own window: inset path differs on API 28–29 (minSdk 28) from 30+; Robolectric tests run SDK 35 only. | Add an Android 9/10 phone to real-phone check 65 if one is available. |
| C8 | info | Inset handling overall | `imePadding()` once in KtScreen and KtSheet, consumed; KtBarFrame consumes the bar (incl. gesture bar) for tab content, so tab screens pad only by the keyboard above the bar and inner `navigationBarsPadding()` drops to 0 (tested: Food tab's Add food bar now ends exactly on the app bar, on main the inner navigationBarsPadding would add a gesture-bar gap above the app bar on a real phone; not visible in Robolectric shots, which have no nav insets). Edge-to-edge + adjustResize (manifest:74) is the right pairing. No other `imePadding`/`WindowInsets.ime` in main code, so no double padding. Frame-clock settle (80 ms of frames, collectLatest) re-scrolls once after the slide and after height changes (tested 320→400dp). | — |

Coverage of text fields (all call sites): DietField in BodyForms (weigh-in, tape readings, scale %, label), FormScreens (quick add, custom food), SetupScreen (birth year; hidden-weight field only via Profile), MoreScreens (custom kcal), Sheets (plate name, plate rename), BarcodeScreen (type number sheet); BasicTextField in FormVideo (video link sheet), PlanBuilderScreen (name); KtSearchField in LibraryScreen, PlanBuilderScreen LibraryPicker sheet, diet SearchScreen. ImeTest left out: barcode number sheet, plate rename, Library picker, food search — now covered by ImeEdgeTest (all pass). No AlertDialog has a text field (BodyForms:247/496, MoreScreens:194/502 are confirm dialogs), so no dialog case exists.

## UI/UX critique (screens/ime, 26)

| # | Sev | Screenshot | Finding | Fix |
|---|-----|-----------|---------|-----|
| U1 | minor (known leftover) | ime-11-video-link-sheet-big-text | At 1.6× Save is below the fold while typing (terms links fill the space). Done on the keyboard saves (tested), so it's reachable. | `keepInViewWhenFocused(extraBelow = ~72dp)` on the field, or put the two policy links under Save. |
| U2 | minor | Landscape (no shot) | See C2: field half under Save. | As C2; add a landscape screenshot to ScreenshotsTestIme. |
| U3 | nit | ime-13-library-search-big-text | Hint shortened to "Search" at 1.6× (pre-existing, not this branch). | — |
| U4 | pass | ime-01/02/03 (Rohit's bug) | Waist, neck, scale fields whole with label, Save bar flush on the keyboard, both sizes. | — |
| U5 | pass | ime-04..10, 12 | Fields and labels clear, sticky bars flush, one accent per screen, no gap bands. Targets inline Save visible (ime-09), plate sheet Save visible (ime-10). | — |

## Tests

Branch `wip/ime-tests` (from wip/ime), file `app/src/test/java/app/klabs/kinetry/ui/ImeEdgeTest.kt`; commits 36c478b3 (first run, 7 failures), 5df837c7 (CI green, run 51546094989). Tests only, no app code changed.

- ImeEdgeTest / ImeEdgeTestBig (1.6×) / ImeEdgeTestHindiBig (hi, 1.6×): 21 each, 20 pass, 1 ignored.
  - New screens/sheets: barcode Type-the-number sheet (field + Look up above the keyboard), plate rename (field + Save), Library picker search, food search.
  - Keyboard: grows 320→400dp (field re-scrolled clear), move to another field with the keyboard up, down then up again.
  - Actions: Next moves to the next field; Done saves custom kcal once and closes the keyboard; Done with no number saves nothing; Done on plate name (empty → nothing, typed → saved); Done on barcode looks up; Done on video link saves the ID.
  - KtBarFrame: keyboard down (content ends on the bar, no second nav padding, no ime padding), keyboard up (content ends on the keyboard), same-frame agreement when the bar grows; Food tab's Add food sticky bar ends exactly on the app bar.
  - Rotation (StateRestorationTester): waist reading kept and field clear again; video link text kept; plate rename (rename mode + typed name) kept.
- ImeTestHindiBig: all 14 ImeTest cases in Hindi 1.6× — pass.
- ImeLandscapeTest (w891dp-h411dp-land, keyboard 200dp): video link, plate name pass; Measure waist @Ignore.

| Test | Status | Bug |
|------|--------|-----|
| `nextOnTheLastFieldClosesTheKeyboard` (3 classes) | @Ignore, failed once | C1 |
| `ImeLandscapeTest.measureWaist` | @Ignore, failed once | C2 |
| `doneOnBarcodeLooksUp` | failed once, test timing (no frame between typing and Done; the sheet reads `Gtin.problem` at composition) — fixed in the test, not a bug | — |

Fixer: merge wip/ime-tests into wip/ime, fix C1 and C2, remove the two @Ignore lines, then recheck.

## Fix round 1 (2026-12-24, wip/ime 4c686d7b + c5903ece)

wip/ime-tests (5df837c7) merged; both @Ignore lines removed. CI run 51588397556 green (one rerun: Robolectric jar 429). ImeEdgeTest / Big / HindiBig 21/21, ImeLandscapeTest 3/3, 0 skipped.

| # | Fix |
|---|-----|
| C1 | Cause: in touch mode Compose's Next skips buttons/chips and wraps round to the first field, so `moveFocus` returns true. DietField has `last: Boolean`; the last field's key is Done and clears focus (keyboard closes). Marked: Quick add (fibre, or name when no numbers), My food (barcode, or serving g / serving label when the barcode is first), Measure (device label, or reading 3 when scale fields are hidden, both layouts), Weigh-in hidden weight, setup/Profile hidden weight, birth year (Profile: Next goes on to the hidden-weight field when shown). `nextOrClose` doc corrected. |
| C2 | `LocalImeViewport` (StickyBarLayout provides its content height; `ImeViewport{}` for sheets). `imeKeepRect`: when field + room below > viewport, the room shrinks to what fits but never under the sticky bar; if even field + bar don't fit, the field's bottom (text well) is kept. Landscape waist test passes; new picture ime-14-body-measure-waist-landscape-light. |
| C3 | Not changed: hoisting barDp into state would hand it over through a state write during measure, risking the tested same-frame agreement. Left in TODO. |
| C4 | Later (TODO). |
| C5 | Search: `keyboard.hide()` + `clearFocus()`. |
| C6 | Toast host `imePadding()` before its 88dp: above the keyboard when it is up, unchanged otherwise. |
| U1 | Video link sheet: notes + Save measured and passed as `extraBelow`, capped by the sheet's viewport. ime-11 big-text now shows field, notes and Save above the keyboard. |
| U2 | Landscape picture added (ScreenshotsTestImeLand). |

Screens: screens/ime refreshed (27, from ci-screens-wip-ime 4c686d7b). Pixel diff vs previous: only ime-11-video-link-sheet-big-text changed (Save now visible); ime-14 new. Test painter's keyboard label now shows its real height (c5903ece).

## Recheck 1 (self, 2026-12-24)

| # | Verdict |
|---|---------|
| C1 | Fixed. Test passes in 3 classes. Every DietField form checked for its last field, including conditional ones. Next between fields unchanged (nextMovesToTheNextField passes). |
| C2 | Fixed for the tested case: field ends above the Save bar. Honest limit: on a 411dp-tall landscape phone only the text wells show (labels scroll off) and the bar's 20dp fade overlaps the wells' lower edge; nothing more fits. Listed in TODO. |
| C3/C4 | Open nits, by choice (TODO). |
| C5, C6 | Fixed (C6 not covered by a test; no toast fires while typing today). |
| C7 | Open: Android 9/10 phone for check 65 (owner). |
| U1 | Fixed at 1.6× (picture checked). |
| U2 | Fixed. |
| New | KtSheet inherits LocalStickyBar from a sticky-bar screen (extra room below in sheets; harmless, pre-existing). TODO. |

Verdict: PASS. Ready to merge after CI on c5903ece is green (docs + test-only change).

## Recheck 2 (independent, 2026-12-24)

Diff 5964f449..c5903ece read in full (Ime.kt, StickyBar.kt, Controls.kt, KinetryApp.kt, FormVideo.kt, Inputs.kt and every DietField call site, tests). CI on c5903ece green (run 51592077286). Screens: all 27 viewed; screens/ime refreshed from ci-screens-wip-ime a396c542 (c5903ec), so ime-14 now carries the right "KEYBOARD (200dp)" label.

| # | Verdict |
|---|---------|
| C1 | Fixed. `last` puts Done + clearFocus on the true last field in every form, conditional orders included: Quick add (fibre / name in diary mode), My food (barcode last, or serving g / serving label when the barcode comes first), Measure (device label; reading 3 when Hide body fat), Weigh-in hidden weight, setup About you (birth year, default last), Profile (birth year hands Next on to the hidden-weight field only when it shows). onDone fields unchanged. Test `nextOnTheLastFieldClosesTheKeyboard` is real (asserts no text field focused) in 3 classes. |
| C2 | Fixed. `imeKeepRect` math checked: room = clamp(viewport − field, bar, below); bar ≤ below always, so the rect never ends under the sticky bar; when even field + bar exceed the viewport the field's lower part is kept. Viewport from StickyBarLayout (content height above the keyboard) and `ImeViewport` for sheets; effect re-keys on viewport. Landscape test asserts field bottom ≤ bar top and above the keyboard. ime-14: waist well clear of Save; labels scrolled off and bar fade over the wells' lower edge (known, in TODO). |
| C5 | Fixed: Search hides keyboard and clears focus. |
| C6 | Fixed: toast host `imePadding()` before 88dp; no change with the keyboard down. |
| U1 (video sheet) | Fixed: notes + Save measured (`onSizeChanged`, same layout) and kept below the field; ime-11 big text shows field, notes and Save above the keyboard; Remove stays outside (scrolls). |
| Regressions | None found. KtBarFrame untouched since 5964f449; StickyBar only adds LocalImeViewport; tab screens (ime-13 Library) unchanged; all other 25 pictures match the round-1 set. |
| Nits | No unit test for `imeKeepRect` itself (covered via landscape + sheet tests); C3, C4, KtSheet inherits LocalStickyBar, landscape labels: already in TODO. |

Verdict: PASS. Merge.
