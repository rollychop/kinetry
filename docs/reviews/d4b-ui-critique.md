# D4b photo suggestions (Beta) — UI/UX critique

Branch `wip/d4b` d90a71e. Screens: `screens/d4b/` (60: 15 states × light/dark/big-text/Hindi), compared with `screens/d4/` (barcode) and `screens/d2/` (diary), against `docs/design.md` B8–B10 and `docs/diet-plan.md` §2.7.

## Verdict: FAIL

Two must-fix items (M1, M2). The rest is good: Beta framing is honest and repeated where it matters, nothing is a number or a percentage, "you always choose" is everywhere, nothing logs before Add, no judgement words, the camera chrome is dark like barcode, and big text mostly reflows. Fix M1–M2 and the should-fix list, then recheck.

## Findings

### Must fix

**M1. "Doesn't look like food" sits on top of a "Close match".** `81i-food-photo-not-food-*`: the line says the photo isn't food, then lists Dal tadka — *Close match*. The two contradict each other and the user will trust the wrong one. `VisionScoring.score` sets `notFood` but leaves each `Match` from the dish-only softmax, which can be CLOSE when the photo isn't food.
Fix: when `notFood`, cap every suggestion at UNSURE (or drop CLOSE/POSSIBLE). Change the heading to "If it is food, maybe one of these:" (Hindi: "अगर यह खाना है, तो शायद इनमें से कोई:"), and put the not-food line in the error style (icon + text, B9.4). The tester added a test for this.

**M2. "Not here? Search" is used where nothing has been suggested.** It is the only or main button on ready (`81f`), looking (`81g`), model failed (`81j`), camera failed (`81k`) and permission (`81l`). "Not here?" only makes sense below a list. On `81j`/`81k` it is the filled primary button, so the user is offered "Not here?" when the problem is the camera. Hindi "यहाँ नहीं? खोजें" is just as confusing there.
Fix: "Not here? Search" only in RESULT. Everywhere else use "Search instead" / "इसकी जगह खोजें" (barcode uses "Type the number" the same way).

### Should fix

**S1. The heading "Estimates, not medical advice" sits over the wrong text.** `81*-settings-*` (all four): the body under it is the model's provenance (TinyCLIP, MIT, LAION-400M), not an estimates line. Fix: add a short estimates body ("Suggestions are guesses from a picture. Portions and calories are estimates.") and give the provenance its own row, "About the model".

**S2. The download sizes in the screenshots are stale, so check the shipped numbers.** `81b/81c` show "17.9 MB · FROM GITHUB" and `81d` shows "19.4 MB ON PHONE". `ScreenshotsTestPhoto.kt` hardcodes 17_912_334 / 19_402_116. The real vision-v1 manifest is 19.58 MB to download (19,199,379 + 375,911) and about 23.0 MB unpacked. The README and Play screenshots would understate the size. Fix: build the fixture from the bundled manifest (sum of `size`, sum of `unpackedSize`).

**S3. The Wi-Fi only switch is in the wrong place, and the "waiting" state has no screenshot.** In `81b`/`81c` it comes *after* the Download button, so the user taps Download before seeing the condition. It is still shown when it can't matter: installed (`81d`) and unavailable (`81e`). There is no screenshot of Wi-Fi only on mobile data (WAITING + "Use mobile data this time") or of the paused/failed download. `photo_model_paused` exists, but those states are never shown.
Fix: put Wi-Fi only inside or above the model card, before Download. Hide it when installed or unavailable. Add screenshots `81c2-waiting-for-wifi` and `81c3-paused`.

**S4. The unavailable state shows two problems at once and no way forward.** `81e`: "isn't ready for this version" plus a loose, uncarded line "Download it first in Food and body → Downloads", and the switch is still on. The food-data hint is plain ink text outside any card, with no button. Fix: when the model is unavailable, show only that card. Otherwise put the food-data hint in a card with an "Open Downloads" button (the Downloads row is listed as not built in TODO).

**S5. "Long shot" is idiom.** `81h` (en): Indian English readers may not know it, and next to "Close match" it reads like a betting tip. Hindi "शायद ही" ("hardly") is clearer than the English. Fix: "Close match / Possible / **Unlikely**" (Hindi as is). The plan's line "Accuracy not yet measured" also sits uneasily with "Close match". Consider "**Looks most like**" for the top word in the Beta.

**S6. Hindi serving sheet button grammar.** `81m-…-hindi`: "दोपहर का खाना में जोड़ें". It should be "दोपहर के खाने में जोड़ें". The search top bar already uses the oblique form (`81n-hindi`: "दोपहर के खाने में जोड़ रहे हैं"). The bug is old (Sheets.kt:240 and :300, FormScreens.kt:84 use `slotLabel` with `food_add_to`), but D4b puts it on the main path. Fix: use the `food_slot_*_in` forms for `food_add_to`.

**S7. Error states are text only.** `81j`, `81k`: barcode's camera-failed (`d4/80h`) has an icon and the barcode permission screen has an illustration. Photo has plain text, and B9.4 asks for icon + text on errors. On `81j`, a one-off model failure gives no "Try again". Fix: an error icon on `81j`/`81k`/not-food, and "Try again" (re-prepare) on `81j`.

**S8. The permission screen is missing pieces.** `81l` has no Beta tag (every other photo screen has one) and no glyph/vector like barcode `d4/80j`. There is no screenshot of the denied / "Open settings" state (barcode has `80j`). Add the Beta tag, a framing vector and `81l2-permission-denied`.

### Nits

**N1.** Big text `81h-big-text`/`81i-big-text`: the last suggestion row is cut by the button bar (the scroll hairline shows, but the cut row looks clipped). At ≥1.3× shrink the square further (it already shrinks in RESULT) or drop the second header line.

**N2.** Big text `81f/81g`: the camera icon is dropped from "Take photo" but kept on "Take another" in normal text. Fine, but `81g` "Looking…" has no progress mark. A tick-ruler sweep (B10: no generic ring) would show that it isn't frozen.

**N3.** `81o` Settings row subtitle "On. You always choose." doesn't say whether the model is on the phone. Use "On · model not downloaded" / "On · ready".

**N4.** `81n`: camera and barcode icons sit side by side. The camera's label "Suggest from a photo" is right. Add "(Beta)" to the label so TalkBack users hear it too.

**N5.** TalkBack: the whole result panel (title + 3 rows) is one polite live region, so every state change reads the full list. Make only the status line (hint/looking/not-food/error) live and leave the rows out.

**N6.** Plan §2.7 says top-5; the code shows 3. Either is fine, but update the plan.

**N7.** No torch button (barcode has none either). Home meals are often in dim light. Consider one for D4c.

## What passes
- Beta in the title, on the camera chrome and on the Settings row. "Accuracy not yet measured; you always choose" on the switch and on the permission screen.
- Privacy wording is clear and the same in EN/HI ("looked at once … never saved, never sent").
- Strength in words only, no percentages. The serving sheet says "ESTIMATE", shows a kcal range (≈143–203) and Add is explicit.
- Dark camera chrome matches barcode. Accent use is limited to Beta + one primary button per viewport.
- Hindi strings are complete. Devanagari renders and there is no clipping in Hindi.
- Off by default (`DietSettings.photoBeta = false`). The camera icon is hidden until the switch is on, and the camera opens only once the model is installed (otherwise Settings).

## Fix round 1 (wip/d4b 3ce900a; screens refreshed in screens/d4b, 76 shots)

| # | Status | Fix |
|---|---|---|
| M1 | Fixed | Not food caps rows at Unlikely; heading "If it is food, maybe one of these:" (HI "अगर यह खाना है, तो शायद इनमें से कोई:"); not-food line in the error style (icon + text) above it (81i). |
| M2 | Fixed | "Not here? Search" only in RESULT; "Search instead" / "इसकी जगह खोजें" on ready, looking, failed, no model, camera failed, permission. |
| S1 | Fixed | "Estimates, not medical advice" now has an estimates body; provenance moved to its own "About the model" row. |
| S2 | Fixed | Screenshot sizes read from the bundled vision-manifest.json: 19.6 MB download (81b/81c), unpacked size on 81d. |
| S3 | Fixed | Wi-Fi only sits before the model card's Download; hidden when installed or unavailable. New 81c2 waiting for Wi-Fi (with "Use mobile data this time"), 81c3 paused/failed. |
| S4 | Fixed | Unavailable shows only its card (81e); missing food data is a card with "Open Downloads" (81c4). |
| S5 | Fixed | "Long shot" → "Unlikely". "Looks most like" left as an owner taste call (TODO). |
| S6 | Fixed | `food_add_to` uses the oblique `food_slot_*_in` forms everywhere: "दोपहर के खाने में जोड़ें" (81m-hindi). |
| S7 | Fixed | Error icon + text on failed, camera failed, no model, not food; "Try again" (re-prepare / camera restart) on 81j/81k. |
| S8 | Fixed | Permission screen has the Beta tag and a plate-in-frame vector; new 81l2 denied / Open settings. |
| N1 | Fixed | Big text: smaller square and no second header line in RESULT; all three rows clear the buttons (81h/81i big-text). |
| N2 | Fixed | "Looking…" has a sweeping tick ruler (static with reduced motion). |
| N3 | Fixed | Settings row: "On · ready" / "On · model not downloaded". |
| N4 | Fixed | "Suggest from a photo (Beta)" (HI "(बीटा)"). |
| N5 | Fixed | Only the status line is a live region; rows are not. |
| N6 | Fixed | Plan says top-3. |
| N7 | Deferred | Torch button: D4c (TODO). |

## Recheck 1 (wip/d4b 3ce900a screens, 76 shots in screens/d4b: 19 states × light/dark/big-text/Hindi)

### Verdict: PASS

| # | Verdict | Seen |
|---|---|---|
| M1 | PASS | 81i: error-style not-food line (icon + text) on top, heading "If it is food, maybe one of these:" (HI "अगर यह खाना है, तो शायद इनमें से कोई:"), every row "Unlikely"/"शायद ही". No contradiction left. |
| M2 | PASS | "Not here? Search" only on 81h/81i; "Search instead"/"इसकी जगह खोजें" on 81f, 81g, 81j, 81k, 81l, 81l2. |
| S1 | PASS | Estimates row now has an estimates body; "About the model" is its own row (81, 81d, 81e). |
| S2 | PASS | 19.6 MB download (81b/81c/81c2/81c3/81c4), 23.0 MB on phone (81d). |
| S3 | PASS | Wi-Fi only sits above the model card; hidden on 81d/81e. 81c2 waiting (Cancel + "Use mobile data this time") and 81c3 paused exist in all four variants. |
| S4 | PASS | 81e shows only the unavailable card, switch still visible; 81c4 food-data card with "Open Downloads". |
| S5 | PASS | "Unlikely" (Hindi unchanged). |
| S6 | PASS | 81m-hindi "दोपहर के खाने में जोड़ें"; English "Add to Lunch" unchanged. |
| S7 | PASS | 81j/81k/81i: icon + text, "Try again" primary + "Search instead" outlined. |
| S8 | PASS | 81l/81l2: Beta tag, plate-in-frame vector, 81l2 "Open settings" + denied line. |
| N1–N6 | PASS | Big text 81h/81i: smaller square, all rows clear the buttons; 81g tick ruler; 81o "On · ready"; 81n header icons intact. |
| Big text | PASS | All 19 reflow; nothing clipped (long settings pages scroll; 81m oil row scrolls under the sticky kcal footer as before). |
| Hindi | PASS | Complete, no clipping, oblique forms right. |

### Nits (TODO, not blocking)
- 81c3: "It will continue when you're on Wi-Fi" next to a filled Download button reads as two instructions. Either "Download now" as the label, or drop the button while it will resume by itself.
- 81c2: Cancel and "Use mobile data this time" are both plain text; make "Use mobile data this time" the outlined button so the way forward stands out.
- Error rows use an info "i" glyph in the accent tint; an alert glyph would match B9.4 better (barcode's camera-failed uses the same family, so low priority).
