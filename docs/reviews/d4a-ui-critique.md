# D4a barcode scan: UI/UX critique

Branch `wip/d4` at 6e01140. Screens: `screens/d4/80`–`80p` (light, dark, big-text 1.6×, Hindi), compared with `screens/d2/` (66 search, 67 serving sheet, 69 custom food, 75b downloads) and `docs/design.md` (B2, B9, B10).

## Verdict: FAIL (3 major, then recheck)

The flow is well built: the always-dark camera chrome, a clear guide box with one accent scan line, the privacy line, a permission screen that explains frames are dropped, Type the number on every state, Add as my food with the barcode prefilled first, ODbL credit on the sheet, Remove for the barcode pack only. Hide calories (80l) drops kcal and keeps the rest. No B10 instant fail. Three things block it: the typed-number error breaks the error rule, the source label "Community · OFF" reads as "switched off", and at 1.6× text the scanner panel hides its own actions.

## Findings

### Major

1. **The typed-number error is grey text with no icon** (80g, all four). `BarcodeScreen.kt:230` passes the problem as `DietField(note = …)`, which renders in `inkMuted` (`Inputs.kt:85`). The field border doesn't change, and Look up stays an accent button. Design B2 (`error` token: "always with an icon and words") and B9 item 4 ("errors have an icon + text") are MUST rules.
   Fix: add an `error: String?` to `DietField`. Show it in `c.error` with `Icons.Outlined.Info` (20dp) and an `outline` → `error` border. Make it a polite live region so TalkBack reads it once. Keep `note` for plain help text.

2. **"Community · OFF" reads as "switched off"** (80k, 80l; Hindi "कम्युनिटी · OFF"). `strings.xml:86` `food_source_off`. In the uppercase annotation style, `COMMUNITY · OFF` looks like a setting state, and a user won't know OFF means Open Food Facts. The next line already says "Data from Open Food Facts, ODbL".
   Fix: use `COMMUNITY DATA` (HI "कम्युनिटी डेटा"), or `COMMUNITY · OPEN FOOD FACTS` with the credit line shortened to "ODbL licence". Never show the bare "OFF".

3. **At 1.6× text the scanner panel hides its actions** (80b, 80c, 80e big-text). The panel is capped at 55 % and scrolls (`BarcodeScreen.kt:117,135`). In 80b, Download and Type the number are both below the fold. In 80c, Cancel and Type the number are. In 80e, Scan again is, and Download is cut in half. Nothing shows that the panel scrolls. This fails B9 item 3 ("no clipped or truncated critical text"), and the main action of the state can't be seen.
   Fix: pin the action row (Download or Cancel, plus Type the number) under the scroll area, so only the body text scrolls. Add a hairline or fade at the scroll edge. At font scale 1.3× or above, drop the second paragraph ("Nothing is uploaded…") from the scanner card. Downloads (80p) keeps it.

### Minor

4. **The guide box moves between states.** The box top is at about y 360 in 80 and 80f, 195 in 80b, 245 in 80d and 160 in big-text 80b. The box jumps when a card appears, so the user has to re-aim. It also links to code-review #3 (the analysis band is a fixed centre band, not the box). Fix: put the box at one fixed place (upper third, below the top bar) in every state. The panel then only covers what is below it. Map the band to that rect.

5. **The scanner has no screen name.** The top bar of 80–80h shows only `LOOKED UP ON THIS PHONE`. That line is a privacy note, not a title. TalkBack users hear it as the heading, and in 80h (camera failed) nothing is being looked up. The permission screen (80i) uses `SCAN A BARCODE`. Fix: top bar `SCAN A BARCODE`. Put "Looked up on this phone" under the hint line in `bodyS` muted, or in the annotation as `SCAN A BARCODE · ON THIS PHONE`.

6. **Camera failed (80h): the only action is outlined.** The screen is also an empty black void. Fix: make Type the number the filled primary when it is the only path. Show the 80i barcode glyph (dimmed) in the empty area, so the screen doesn't look broken.

7. **The torch icon is inconsistent.** In 80 and 80b the "off" glyph reads as a struck-out torch ("no torch"). The torch then disappears in 80c, 80d and 80e while the camera is still live. Fix: show an unlit torch outline for off and a lit one (with rays) for on. Keep it visible whenever the preview runs and the device has a torch.

8. **The Type the number sheet repeats its label** (80f). The title "Barcode number" sits over a field label `BARCODE NUMBER`. Fix: make the title "Type the barcode number" and drop the field label, or keep the label and drop the title. The placeholder already explains the digits.

9. **Scanner copy borrowed from Downloads** (80b, 80c, 80o, 80p): "…and nothing is checked automatically". That clause is about updates and is noise mid-scan. Fix: the scanner card says only "Nothing is uploaded." Downloads keeps the full line.

10. **The no-data Not found title is long, with a double negative** (80e). "None of your own foods has this barcode, and barcode data isn't on this phone yet." takes 5 lines at 1.6×. Fix: "Not in your foods, and barcode data isn't downloaded yet." (HI: "आपके खानों में नहीं है, और बारकोड डेटा अभी डाउनलोड नहीं हुआ।").

11. **Add my food from a scan gives no context** (80m). The barcode arrives prefilled, but nothing says why or what it does. Code-review #13 (moving a barcode off another of your foods) needs a place too. Fix: helper text under the barcode field: "From your scan. The next scan finds this food." When the code is already on another food, show "Now on 'X'. Saving moves it here." in error-free muted text with the Info icon.

### Nits

12. 80k, big text: the selected Snacks chip touches the divider above the totals (no gap). Add 8dp before the divider.
13. 80k: the serving ruler runs 50–450 g for a 25 g serving, so the marker sits left of the first label. This is a shared D2 component: let the ruler range follow the serving (for example 0–100 g when the serving is 50 g or less). Not a D4 blocker. Add it to TODO.
14. 80k, Hindi: the macro short form "का" for carbs reads as the word "of". The same issue is in D2 (67). Add it to the Hindi read-through list.
15. 80i, big text: the camera icon is dropped from Allow camera, while the other variants keep it. Keep the icon, or accept it and note that it is intended.
16. 80o/80p: Check for updates sits between Food data and Barcode data, so it is unclear which pack it checks. Move it below both pack cards.

## Checked and OK
- Camera chrome is always dark (B9.6), including the serving sheet over the camera in the light variant. It is the same sheet layout as D2 67, and Add to <meal> is the one accent.
- One accent per region: the scan line in the box, and one filled CTA in the panel.
- Touch targets (Type the number, Scan again, chips, steppers) look ≥ 48dp. The search barcode icon has a label (`food_barcode`).
- Hindi: every screen is translated with no clipping. The Devanagari annotation falls back to Instrument Sans as before.
- Hide calories (80l): kcal is gone, macros stay, and the credit stays.
- Permission (80i/80j): explains what happens to frames, and Open settings replaces Allow after denial. Type the number is always offered.
- Downloads (80o/80p): the barcode pack shows version, size, source and licence, with its own Remove and Download.

## Fix round 1 (wip/d4)

| # | Finding | Fix |
|---|---|---|
| 1 | Typed-number error grey, no icon | `DietField(error = …)`: error colour, Info icon 20dp, 2dp error edge, `error()` semantics and a polite live region. Also used for a bad barcode on the custom food form |
| 2 | "Community · OFF" | `COMMUNITY DATA` / "कम्युनिटी डेटा"; the credit line keeps "Data from Open Food Facts, ODbL" |
| 3 | 1.6× hides actions | Panel split: text scrolls, buttons pinned under it (Download or Cancel + Type the number; Add as my food + Download + Scan again), hairline when the text scrolls; at font scale ≥ 1.3 the scanner card drops its privacy line |
| 4 | Box moves | Box at one fixed place below the top bar in every state (fixed-height area); the band follows it (code #3) |
| 5 | No screen name | Top bar `SCAN A BARCODE`; "Looked up on this phone" under the hint in bodyS muted |
| 6 | Camera failed | Type the number is the filled primary when it is the only path; dimmed barcode glyph in the box area |
| 7 | Torch icon | Off = unlit outline (no strike), on = filled with rays; shown in every live state (screenshots now pass hasTorch) |
| 8 | Repeated label | Sheet title "Type the barcode number"; field label hidden (still read by TalkBack) |
| 9 | Downloads copy mid-scan | Scanner card says only "Nothing is uploaded."; Downloads keeps the full line |
| 10 | Long no-data title | "Not in your foods, and barcode data isn't downloaded yet." (HI as suggested) |
| 11 | Add my food context | "From your scan. The next scan finds this food." under the barcode; "Now on “X”. Saving moves it here." with the Info icon when it is on another food |
| 12 | Chip touches divider | 20dp before the pinned hairline |
| 13 | Ruler range | Shared D2 component: in docs/TODO.md (D4a leftovers) |
| 14 | Hindi "का" | Added to the Hindi read-through item in TODO |
| 15 | Allow camera icon at big text | Kit behaviour (KtButton drops icons at big text), accepted and noted in TODO |
| 16 | Check for updates position | Moved under both pack cards; it checks both |

## Recheck 1 (wip/d4 2db9a44, screens/d4/ 80–80r, 72 files, all viewed)

## Verdict: PASS (minors to TODO)

| # | Finding | Result |
|---|---|---|
| 1 (major) | Typed error | Fixed (80g): error colour, Info icon, red edge, all four variants; Hindi fits on one line |
| 2 (major) | "Community · OFF" | Fixed (80k, 80l): `COMMUNITY DATA` / "कम्युनिटी डेटा"; credit line kept |
| 3 (major) | 1.6× hides actions | Fixed (80b, 80c, 80d, 80e, 80r big text): buttons pinned; 80c shows the hairline where the text scrolls; privacy line dropped at big text |
| 4 | Box moves | Fixed: box top at the same place in every live state (80–80g, 80r) |
| 5 | Screen name | Fixed: `SCAN A BARCODE` / "बारकोड स्कैन करें"; "Looked up on this phone" under the hint |
| 6 | Camera failed | Fixed (80h): filled Type the number, dimmed barcode glyph; no torch shown (right) |
| 7 | Torch | Fixed: unlit outline, shown in every live state |
| 8 | Repeated label | Fixed (80f) |
| 9 | Copy mid-scan | Fixed: "Nothing is uploaded." on the scanner; Downloads keeps the full line (80p) |
| 10 | Long title | Fixed (80e, 80r), HI as suggested |
| 11 | Add my food context | Fixed (80m "From your scan…", 80q "Now on “Glucose biscuits”…" with the icon), EN and HI |
| 12–16 | Nits | Done or in TODO as tabled; Check for updates now under both packs (80o, 80p) |

Big text and Hindi: no clipped critical text; every action in view on every scanner state.

### New minors (TODO, not blocking)
- M1: Not found (80d, 80e, 80r): "Saved with this barcode, so the next scan finds it." now sits in the card under the title, away from Add as my food, and can read as if something was already saved. Move it under the button, or say "Add it as your food and the next scan finds it." (HI to match).
- M2: Found sheet at 1.6× (80k, 80l big text): the meal chips are cut by the pinned totals' hairline on first open. It scrolls and the hairline marks it, so it is acceptable; a short fade at that edge would make it clearer (shared D2 sheet).
- M3: 80r: two ghost buttons stacked (Use mobile data this time, Scan again) with the same weight; fine, but a little more gap after the WAITING line would group the download pair.
