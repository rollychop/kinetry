# UI/UX critique: M-V (spoken yoga timer) and M-Y (form videos in a Chrome sheet)

Reviewer: strict UI/UX critic. Date: 2026-12-23. Branch `wip/voice-video` @ e5039a4.
Input: all 48 screenshots in `screens/voice-video/` (light, dark, big text, Hindi), `docs/design.md` (rule 11),
`reviews/media-sound-voice-critique.md` (R1-R20), and the source (`PlayerScreen.kt` HoldBody/HoldCaption/VoiceNotice,
`PlayerVoice.kt`, `FormVideo.kt`, `SettingsScreens.kt` voice speed sheet, `values/` + `values-hi/` strings incl. the
spoken `voice_yoga_*` lines).

## Verdict: **FAIL** (4 must-fix). The rest is close to shippable.

Good: the consent sheet is honest and calm ("Kinetry sends nothing"), both policy links are present in every place the
feature is offered, the link error is specific and helpful, the voice-fallback notice is compact and actionable, dark mode
contrast holds everywhere (accent-ink caption and error text stay readable), and the Hindi spoken lines from the earlier
critique (§21) are all in and sound natural. Big text no longer clips any sheet: every sheet scrolls and keeps Save/Done
reachable.

What fails: design rule 11 ("what is heard is what is shown") is broken in two places, the Hindi "next" line calls every
move an asana, and the Start button breaks badly at big text once the voice notice is on screen.

---

## Findings

Severity: **Must** (blocks merge), **Should** (fix this milestone), **Nice** (later).

### Player: captions under the timer

1. **Must. Lines said outside a hold screen have no caption (rule 11).** Screens: 36c (all). Captions render only in
   `HoldBody`. "And release. Next up: Push-up." is said when the next move is a strength or interval move (StrengthBody /
   IntervalBody show no caption), and "And release. Well done. Today's practice is complete." is said on Done, where the
   summary shows instead. Fix: move the caption into a shared slot every player body has (or a one-line strip above the
   bottom bar), and show the closing line on the summary's header for its length + 1.5 s.
2. **Must. The caption is cut at 2 lines, so long lines aren't shown word for word.** Screens: 36c-big-text (the short
   opening line already takes 2 lines). `HoldCaption` uses `maxLines = 2`; caps mono with wide tracking fits about 22
   characters a line at 1.6x, so "AND RELEASE. NEXT UP: SUPPORTED WARRIOR THREE." or any Hindi line with a long asana name
   is truncated. Fix: no line cap (let the screen scroll), or drop to sentence case body-S (finding 3) which fits about 2x
   the characters.
3. **Should. Sentences in all-caps mono read as shouting and are slow to read at arm's length.** Screens: 36c-light,
   36c-dark, 36c-big-text. AnnotationText is the label style (eyebrows, "HOLD · SIDE 1 OF 2"); a spoken sentence is
   not a label. Hindi (36c-hindi) has no case, so it already looks right, which shows the problem. Fix: sentence case,
   `bodyS` or `label` weight, accent ink kept; keep the caps style for the idle "OF 0:30".
4. **Nice. The screenshot stages the opening line at 0:18 of a 0:30 hold.** Screen: 36c (all). In the app the line
   shows only while said + 1.5 s (about 0:30 to 0:26). It misleads reviewers about how long captions stay. Fix: stage the
   capture at 0:28, or caption "Halfway." at 0:15.
5. **Nice. Red accent for a caption.** Screens: 36c-light/dark. The same red is used for the link error (16e) and the
   current-move tick. It reads as "something wrong" for a second. Acceptable as the brand accent, but consider ink with a
   small speaker glyph, so red stays for "now" and errors only.

### Player: voice fallback notice

6. **Must. At big text, Start wraps to "Start · / 0:30" with a dangling separator, and the hold's info is pushed off
   screen.** Screen: 36d-player-voice-missing-big-text. The notice takes 4 lines; the timer sits on the bottom bar, and
   "OF 0:30", the breath card and the next pose are all below the fold; the bottom bar's two-column split then squeezes
   the Start button. Fix: at large text stack the bar (Start full width, Skip as a text button above or below it) and
   never break inside "Start · 0:30" (non-breaking spaces around the dot, or drop the time from the label at 1.6x).
7. **Should. The icon contradicts the words.** Screens: 36d (all). A speaker-with-waves icon next to "No voice on this
   phone can speak the cues" says "sound on". Fix: a voice-off or info glyph.
8. **Should. The notice can't be dismissed, and repeats before every hold in Ready.** Screens: 36d. A user who has
   accepted tones sees it at every pose in every session. Fix: an "OK" / close that hides it for the session (or for
   good, with the status still in Settings → More → Voice on this phone).
9. **Nice. Hindi notice says "आपकी भाषा" (your language).** Screen: 36d-player-voice-english-hindi. Clearer: "इस फ़ोन में
   हिंदी की आवाज़ नहीं है, इसलिए संकेत अंग्रेज़ी में बोले जाएँगे।"

### Settings: Sound & voice, More, Voice speed sheet

10. **Should. You can't hear the speed you pick.** Screens: 29k (all). Choosing a voice speed blind is guesswork, more so
    for a calm yoga voice. Fix: a "Play sample" button that says one real line ("Tree pose. Hold for 30 seconds.") at the
    chosen yoga rate, in the session's language.
11. **Should. The step buttons say "−5% / +5%" but the value is in ×.** Screens: 29k (all). −5% of 0.9× could be read
    as 0.855×. Fix: "−0.05×" / "+0.05×", or "Slower" / "Faster".
12. **Should. At big text the ruler drops the 1× label, the one reference the subtitle names.** Screen: 29k-big-text
    shows 0.7×, 0.9×, 1.1×, 1.3×. Fix: always label 1× (and the ends), skip others.
13. **Should. "Yoga holds start a little slower" is ambiguous.** Screens: 29i (all). It reads as "holds start slower".
    It means the yoga voice runs at a calmer base pace. Fix: "Yoga holds use a calmer pace." Hindi: "योग में आवाज़ थोड़ी
    धीमी रहती है।" (drop "शुरू से").
14. **Should. Guided promises "breathing on holds", but breath words stop after 3 cycles.** Screens: 29f, 29g (all). The
    owner asked for full guidance so the user needn't look at the screen; after 30 s only tones remain. Either say so
    ("Guided: adds breathing words for the first breaths, then tones") or add an option to keep breath words for the whole
    hold.
15. **Nice. At big text "Cues are haptic and on screen only." is squeezed beside "Haptics →".** Screen:
    29g-big-text (3 lines in a narrow column). Fix: stack the link under the sentence at large text, as the voice notice
    already does.
16. **Nice. Hindi "आवाज़ कितना बताए" (Voice detail) is awkward.** Screen: 29f-hindi. Use "आवाज़ में कितना बताया जाए" or
    "बोलने का स्तर".

### Exercise page: form video

17. **Should. "Add a YouTube link" is a full-width outlined button at the top of every exercise.** Screens: 16c (all).
    With Form videos on, all 202 exercises lead with a third-party action above Kinetry's own How/Cues tabs. It's an
    optional extra and should look like one. Fix: a quiet text row ("+ Add your form video") below the tabs' content or
    beside the figure, and the privacy line only once a link exists or inside the link sheet.
18. **Should. "Opens in Chrome or YouTube" isn't true on every phone.** Screens: 16c-16f, 29l (all). The code opens the
    default Custom Tabs browser (Firefox, Samsung Internet, Edge…) and, without one, any browser. The consent body says
    "in Chrome (a sheet over Kinetry)". Fix: "Opens in your browser or the YouTube app" (Hindi: "आपके ब्राउज़र या YouTube ऐप में
    खुलता है"), and "(a sheet over Kinetry, if your browser supports it)" in the consent.
19. **Should. The privacy line appears three times on one screen.** Screen: 16e (page note under the button, then the
    sheet repeats it with both links). Keep it once in the sheet; the page needs it only on the "Watch" row.
20. **Nice. The two policy links have a large gap at 1.0x and none at big text.** Screens: 29l-light vs
    29l-big-text, 16e-light vs 16e-big-text. The 48 dp min height makes the 1.0x pair look loose and unrelated; at 1.6x
    they sit flush under the paragraph. Fix: 8 dp spacing above the FlowRow in both, and 0 vertical gap between links
    (the touch targets already give the room).
21. **Nice. No "Remove link" screenshot.** The pencil (16d) opens the link sheet with Remove, but no screenshot covers
    the edit state. Add 16g edit (light + big text) so its layout is reviewed.

### Hindi naturalness

22. **Must. "अगला आसन: %s" is said for any next move, not only asanas.** Source: `voice_yoga_next_up` (values-hi);
    `afterHold` names the next move whatever its kind. A yoga hold followed by a mobility drill or a plank says
    "अगला आसन: कूल्हे के नियंत्रित घेरे" or "अगला आसन: बारबेल स्क्वाट". Fix: "अब अगला: %1$s।" (neutral), or keep
    "अगला आसन" only when the next move is yoga.
23. **Should. One word for "exercise".** Screens: 29l-hindi, 16c-hindi ("एक्सरसाइज़") vs the player ("कसरत 3/8", "यह
    कसरत छोड़ें"). Pick one (कसरत or एक्सरसाइज़) across the app.
24. **Nice. "वाइब्रेशन" vs "कंपन".** `settings_voice_status_none` says "वाइब्रेशन"; the More sheet (29i-hindi) and Haptics
    say "कंपन". Use "कंपन".
25. **Nice. Consent: "अगर आप वहाँ साइन इन हैं".** Screen: 16f-hindi. More natural: "अगर आपने वहाँ साइन इन किया है".
    Everything else in the consent reads naturally.

Spoken lines checked and fine: "%s।", "%d सेकंड इसी स्थिति में रहें।", "आधा समय पूरा।", "बस 10 सेकंड और।", "अब दूसरी तरफ़
से करें।", "दूसरी तरफ़।", "धीरे-धीरे वापस आएँ।", "साँस लें।", "साँस छोड़ें।", "बहुत बढ़िया। आज का अभ्यास पूरा हुआ।",
and the spoken names ("वीरभद्रासन एक", "सहारे वाला वीरभद्रासन तीन"). English lines are natural and warm.

### Accessibility

26. **Should. With TalkBack on and the voice off, nothing announces a hold's progress.** The caption is
    `clearAndSetSemantics {}` (right while our voice speaks), but the hold numeral has no live region at all; only the
    rest dial does. Not new in this milestone, but M-V's R19 contract should cover holds: polite live region on the hold
    timer at 10 s / halfway when our voice is off.
27. **Nice. The speed ruler's tick labels are in mono "0.7×" with tight spacing.** Screen: 29k-light. Fine at 1.0x; make
    sure the ruler has a semantic `stateDescription` ("0.9 times") rather than "zero point nine multiplication sign".

### Distinctiveness

28. **Pass.** The caption-as-annotation, the breath curve and the stick figure keep the player recognisably Kinetry; the
    consent sheet's plain-language copy is better than most apps' "Open in YouTube?" dialogs. Keep it.

---

## Must-fix list (for the implementer)

1. Captions for every spoken line on every player screen, including the next move's body and Done (#1).
2. No 2-line cap on captions (#2), ideally with sentence case (#3).
3. Big-text bottom bar: no wrap inside "Start · 0:30"; keep the hold readable with the voice notice (#6).
4. Hindi `voice_yoga_next_up` neutral for non-asanas (#22).

Re-check after fixes: 36c (all), 36d-big-text, a new screenshot of a hold followed by a strength move with the release
caption, and the Done summary with the closing caption.

---

## Recheck 1 (wip/voice-video @ fb1a2bc; screens `ci-screens-wip-voice-video` d655f7a)

Critic recheck, 2026-12-23. Inputs: 36c (all), 36d (big text, Hindi), new 36e (release caption) and 36f (Done caption), 29g, 29k, 16c, 16e and new 16g, plus the source diff. There was no "Fix round 1" table, so the fixes were mapped from commits 031cb47 and fb1a2bc.

### Verdict: **PASS**. All 4 must-fix and all Should items are done or recorded.

| # | Verdict | Evidence |
|---|---|---|
| 1 Must: captions on every screen | PASS | 36e: the release line sits in a strip above the bar on a strength move (EN, big text, HI). 36f: the closing line is on the Finish header while it is said. `CaptionStrip` covers non-hold bodies and Done. |
| 2 Must: no 2-line cap | PASS | 36c-big-text: "Warrior two. Hold for 1 minute 30 seconds." wraps in full. `SpokenLine` has no `maxLines`. |
| 3 Should: sentence case | PASS | `bodyS` in accent ink; "OF 0:30" keeps the label style. |
| 4 Nice: capture timing | PASS | Staged at 0:28. |
| 6 Must: big-text Start | PASS | 36d-big-text: Start is full width as "Start · 0:30" (NBSP, no wrap), Skip sits under it, and the notice moved below the timer so "OF 0:30" stays visible. |
| 7 Should: notice icon | PASS | VoiceOff for TONES; Voice for ENGLISH (it still speaks). |
| 8 Should: dismiss | PASS | "OK" / "ठीक है" hides the notice for the session (test `okHidesTheNoticeForTheSession`). |
| 9 Nice: Hindi notice | PASS | "इस फ़ोन में हिंदी की आवाज़ नहीं है…" |
| 10 Should: speed sample | PASS | 29k: "Play sample" / "नमूना सुनें" says the pose and 30 s line at the yoga rate of the voice that will speak. |
| 11 Should: step labels | PASS | Slower / Faster (धीमा / तेज़). |
| 12 Should: 1× label | PASS | 29k-big-text shows 0.7×, 1× and 1.3×. |
| 13 Should: "start slower" | PASS | "Yoga holds use a calmer pace." / "योग में आवाज़ थोड़ी धीमी रहती है।" |
| 14 Should: Guided promise | PASS | The copy now says "breathing words for the first breaths of a hold, then tones". The whole-hold option is in TODO. (Covers code L6.) |
| 15 Nice: silent note at big text | PASS | 29g-big-text: "Haptics →" is stacked under the sentence. |
| 16 Nice: voice detail label | PASS | "बोलने का स्तर". |
| 17 Should: quiet add row | PASS | 16c: "+ Add a YouTube link" is a text row under the tab content (EN, big text, HI). |
| 18 Should: "Chrome" copy | PASS | "Opens in your browser or the YouTube app" (HI too); the consent adds "if your browser supports it". |
| 19 Should: privacy line ×3 | PASS | 16e: the line appears once, in the sheet. The page shows it only with a link (16d). |
| 20 Nice: link spacing | PASS (minor) | 8 dp above the links, 0 between rows. At 1.0x (16e) the stacked 48 dp targets still look a little loose; acceptable. |
| 21 Nice: edit screenshot | PASS | 16g (light, dark, big text) shows Remove link. |
| 22 Must: Hindi "next" | PASS | Neutral "अगला: %s।"; "अगला आसन" only when the next move is yoga (36e-hindi: "अगला: बारबेल स्क्वाट।"). |
| 23 Should: one word for exercise | Deferred (recorded) | In TODO for the Hindi read-through. The form-video strings now use कसरत. |
| 24, 25 Nice: Hindi wording | PASS | "कंपन"; "अगर आपने वहाँ साइन इन किया है". |
| 26 Should: TalkBack hold progress | PASS | `HoldMilestone` is a polite live region for halfway and 10 s left, active when `liveTimer` is set. |
| 27 Nice: ruler semantics | PASS | `spokenValue` reads "0.9 times" / "0.9 गुना". |

Big text and dark mode: no clipping or contrast issues in the sheets or player screens checked. Hindi reads naturally, and the minutes line "1 मिनट 30 सेकंड इसी स्थिति में रहें।" is good.

### Remaining (Nice, none block)
- **N1. 36c fixture mismatch.** The screen shows Warrior I and a 0:30 hold, but the caption says "Warrior two. Hold for 1 minute 30 seconds." This misleads reviewers. *Fix:* give the fixture a 90 s Warrior II hold, or caption "Warrior one. Hold for 30 seconds." and add a separate long-hold shot.
- **N2. 36e staging.** The screen shows Back squat set 3 of 3, yet the caption says "Next up: Back squat". *Fix:* stage it at the squat's first set, right after a hold.
- **N3. Disabled Play sample has no reason.** In 29k (no engine in CI) the button is greyed with no explanation. *Fix:* add a one-line reason under it when the engine failed (same as code Nit R4).
