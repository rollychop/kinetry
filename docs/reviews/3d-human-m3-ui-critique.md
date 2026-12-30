# 3D human M3: UI/UX + motion critique (wip/3d-m3 c86cbb9d)

Critic, independent. Looked at every still in screens/3d-m3/sheets (f/m 0–3), renders (still + start, three-quarter + side, dark), and ui 80–86d (light, dark, big text, Hindi). No video of the new clips exists in screens/3d-m3, so smoothness was judged from stills + the tester's numeric checks (reviews/3d-human-m3-tests.md).

## Verdict: FAIL

Goblet and sumo teach the wrong hold, the "Close-grip push-up" plays a diamond its steps don't describe, and the full-screen view hides the feet at big text. Everything else is close; lunges, split squat, push-up line, both planks, raises and the walk are good. Numbers below are measured by the tester (M3BreakTest), not read off the stills.

## Findings

| # | Sev | Image | Finding | Fix |
|---|---|---|---|---|
| 1 | Blocker | renders/f-squat_goblet-still-side, m-squat_goblet-still-three_quarter, sheets f-3 row 1 | Goblet "hold at the chest" is not a goblet hold. Standing, the hands pinch the top of the handle with fingers spread and the bell hangs at the navel; at the bottom the arms drop with the torso and the bell ends **between the knees / at the lap** (24.9 cm F / 25.2 cm M below spine3), one hand open flat on top. The app's own steps say "keeping the weight close to your chest". A coach would stop this rep. | Cup the top bell with both palms (thumbs hooked under the upper head), bell vertical against the sternum, elbows down and inside the knees at the bottom. Keep the hand target on the chest frame (sternum + ~8 cm forward) for the whole clip, not on the arm chain. Test `gobletBellStaysAtTheChestAllRep` (≤ 15 cm below spine3). |
| 1b | Major | renders/m-squat_sumo-still-side, sheets f-3 row 2 | Sumo squat holds the bell at the chest, but its steps say "Hold one dumbbell by the top end with both hands, arms hanging between your legs" (bell middle 20 cm above the pelvis). The view contradicts the text under it. | Play the sumo hang (arms long, bell between the legs, top head in both hands); test `sumoSquatHoldMatchesItsSteps`. |
| 2 | Minor | renders/f-curl-still-side, m-curl-still-side, ui/86b-* | Curl top **reads** as the bell at the mouth in side view and the inner heads look like they clash from the front. Measured: 6.8 / 7.6 cm between the head and the bell, bell middle 5–7 cm above the shoulder joints, no overlap between the two bells, upper arm 12° forward: the form is fine; it's the look from the two default angles. | Optional: top at elbow ~130° and hands ~2 cm wider so the side view shows air between bell and chin. |
| 3 | Major | renders/f-jog-still-side, m-jog-still-three_quarter, sheets f-0 row 4 | Jog hands are open with palms up ("tray" hands; grip 0.0), so in side view the hands look like they meet in front of the belly. Measured: arms do swing opposite the legs (correlation −0.78…−0.83) and stay ≥ 21 cm off the midline, so it's the hands, not the swing. Swing is small (10 cm). | Loose fists (finger curl 0.6–0.7, thumb on index), palms facing in; swing a little more (hip → lower chest). Test `jogCarriesLooseFists`. |
| 4 | Major | ui/86d-h3d-walk-full-big-text | Full screen at big text: preset row + control row sit **over the feet**. The block is measured (≈ 43 % of the height) but `OrbitCamera.MAX_INSET = 0.35` clamps it. | Raise the clamp (e.g. 0.5) or shrink the framing when the band is small; shorten the credit (finding 7). Test `bigTextFullScreenInsetIsNotClamped`. |
| 5 | Minor | renders/m-walk-still-side, ui/86c-*, 86d-* | Walk arms: forward hand turns palm-up with ~70° elbow bend; the female's back hand presses into the hip with spread fingers (looks like a hand in a pocket / skin touch). | Walking arm: ~15–25° elbow bend, palm toward the thigh, relaxed half-curl; add 2–3 cm lateral clearance from the hip. |
| 6 | Minor | renders/f-plank-still-three_quarter, sheets f-1 row 4 | Forearm plank: forearms splay into a V with hands wider than elbows, fingers spread and clawed; head drops low (face near the forearm). | Forearms parallel (or hands lightly together), palms flat, relaxed fingers; neck neutral (head in line with the spine, gaze ~30 cm ahead of the hands). |
| 7 | Minor | ui/86c-h3d-walk-big-text, 86d-* | Credit line is right (under the view, inline and full screen, EN/HI, own line), but at big text it is 4 lines and pushes the title below the fold. | Short credit under the view: "Walk/jog data: Carter et al. 2024, Univ. of Bath, CC BY 4.0" (+ "Licences" link); full text stays on the Licences screen. CC BY needs attribution, not the full sentence. |
| 8 | Minor | renders/*push_up*, *plank_high* side | Neck flexed on push-ups/high plank (head hangs, gaze at the toes of the hands). Body line itself is straight; push-up elbows ~45°: good. | Neck neutral: head pitch +10–15° relative to the current clip. |
| 9 | Major | renders/*diamond_push_up* | Exercise `diamond_push_up` is named **"Close-grip push-up"** and its steps say "hands under or just inside the shoulders … elbows tucked". The 3D plays a diamond (hands together under the chest, wrists 0.42× the shoulder spacing, fingers turned in) with elbows flaring. | Either play a close grip (wrists ≥ 0.7× shoulder spacing, fingers forward, elbows ≤ 30° out) or rename/re-text the exercise as a diamond push-up. Test `closeGripPushUpPutsTheHandsWhereItsStepsSay`. |
| 10 | Minor | all prone stills (plank, push-ups) | Ponytail sticks out horizontally from the head when prone (rigid hair on the head bone ignores gravity). | Known (hair sway TODO); at least a prone "hang" pose for the ponytail card or a gravity-based bend. |
| 11 | Minor | ui/86b-h3d-curl-dark | Black dumbbells on the dark stage read as a blob. | Lift dumbbell rubber albedo to ~0.08 and add a little rim/spec on the hex edges in dark theme. |
| 12 | Nit | renders/m-push_up_knees-* | Knee push-up feet spread wide in a V. | Ankles together or crossed. |
| 13 | Nit | sheets f-1 row 1, renders lateral raise | Lateral raise shadow spreads wide at the top (noted by implementer). OK as physics; consider a slightly higher key so the arms' shadow stays near the feet. |

## What is good
- Lunge / reverse lunge / split squat: front knee over the ankle, torso upright, back knee just above the floor, rear heel up. PASS as coached.
- Push-up / high plank / forearm plank: straight line ankle–hip–shoulder, no sag or pike; push-up elbows ~45°; high plank hands under shoulders. Knee push-up: line knee–shoulder straight.
- Front raise to shoulder height, lateral raise to shoulder height with soft elbows, palms down: PASS.
- Walk/jog read as human gait, heel strike visible; arms swing opposite their legs (walk −0.94, jog −0.8 correlation), no midline crossing.
- Dumbbell mesh: reads as a hex dumbbell, fingers wrap the handle in curl/raises. No "without the weight" note where a prop shows: correct.
- Hindi: labels and credit read naturally (चलना और जॉग … औसत लिया गया); nothing clipped. Big text: inline layout holds; buttons stack correctly.

## Smoothness (from the tester's numbers)
No pops at the loop or at keys at 1× or ½× (wrap frame ≤ the normal frame step on every clip), poses periodic, contacts hold at 480 samples incl. across the wrap. Walk slide on the male is 1.99 mm against the 2 mm gate: inside, no margin.

## Recheck needs
New stills for goblet/sumo (side, bottom), curl (side + front, top), jog (side + front), full screen at big text; an mp4 of each new clip at 1× and ½× for the motion check.

## Fix round 1 (wip/3d-m3, fixer)

New stills, side goldens and 1×/½× clips of every move: screens/3d-m3 (re-shot; clips/ from the render CI). All commits Rohit/Rohit.

| # | Fix | Result |
|---|---|---|
| 1 | Done. Bell upright against the sternum all rep (follows 0.35 of the chest's lean), both palms cupped under the top head's front half, fingers curled up round it, elbows down and inside the knees. | Middle ≤ 13.6 cm below spine3 (B1 passes, gate 15); top within 5 cm of it; hands not in the steel; ≥ 2.4 cm off the thighs. |
| 1b | Done. Sumo plays the hang: arms long (elbows 10°), the palms on the top head's flat sides, fingers hooked under it, bell between the legs. | B2 passes: middle 10–13 cm below the pelvis, ≥ 6.4 cm off the thighs, ≥ 11 cm off the floor. |
| 2 | Done (optional). Curl top at 132° with 2.5° more abduction. | Head to bell 9.2/9.9 cm; bells 4.7/10.3 cm apart. |
| 3 | Done. Jog: loose fists (grip 0.8, thumb over), palms facing in, swing ×1.35. | B4 passes; swing 15 cm, arm/leg −0.82…−0.86. |
| 4 | Done. Bottom inset may reach 0.5 (top stays 0.35); the credit is shorter (finding 7). | B6 passes. ui/86d-h3d-walk-full-big-text: feet clear above the chips (its poster is framed at the 0.44 inset; the live camera takes the measured one). |
| 5 | Done. Walk: elbows ×0.7 of the averages (16–37°), 5° more abduction (hands ≥ 33 cm apart at the midline check), palms toward the thighs, half curl. | |
| 6 | Done. Forearms parallel (hands 2 cm inside the shoulders, fingers turned in 6°), neck neutral (finding 8). Fingers are the pack's relaxed hand (no finger bones). | |
| 7 | Done. "Walk/jog: averaged from Carter et al. 2024, Univ. of Bath data 1341, CC BY 4.0." (EN/HI); the full credit stays in Settings and Licences. A Licences link is not added (the screen lives in the app module). | |
| 8 | Done. Neck 6° and head 14° lifted from the body line in every plank and push-up. | |
| 9 | Done (as the catalog): close grip, see code review #3. | B3 passes (0.80×). |
| 10 | Done. The ponytail hangs toward gravity (HairSag: cards behind the skull turn 0.75 of the head's tilt about a root at the back of the head, in the hair vertex shader). Its floor shadow and the tap test still use the rigid cards. | |
| 11 | Done. Rubber albedo 0.075 (was 0.035) with a little sheen on the hex faces (both themes). | |
| 12 | Done. Knee push-up shins turned in 10°: ankles together behind. | |
| 13 | Kept (physics). | |

## Recheck 1 (independent, wip/3d-m3 af37d2a5)

**Verdict: PASS.** Looked at screens/3d-m3 as re-shot: sheets f/m 0–3, renders (goblet/sumo/curl side + three-quarter + dark), ui 85–86d (light, dark, big text, Hindi), and the 1× clips (contact strips of walk, jog, goblet; frame-to-frame difference over every 1× clip).

| # | Recheck |
|---|---|
| 1 | PASS. Goblet bell upright at lower-chest height through the rep, palms under the top head, elbows down inside the knees; no longer at the lap. |
| 1b | PASS. Sumo hangs between the legs, arms long, matches its steps. |
| 2 | PASS (look): side still reads close to the chin, measured 9 cm clear. |
| 3, 5 | PASS. Jog loose fists, palms in, bigger swing; walk arms relaxed, hands off the hips. Gait reads natural at 1×: heel strike, toe-off, arms opposite the legs; the 9–13° joint gap is the known follow-up (wip/3d-m3-gait). |
| 4, 7 | PASS. 86d big text: feet clear above the chips; short credit 3 lines, EN/HI; "Shown in place, as on a treadmill." under walk/jog. |
| 6, 8, 12 | PASS. Forearms parallel, neck neutral on planks/push-ups, knee push-up ankles together. |
| 9 | PASS (close grip). |
| 10, 11 | PASS. Ponytail hangs when prone; dumbbells read on the dark stage (86b dark). |
| Drag (Rohit) | PASS by code + tests (see code review Recheck 1): the body's front follows the finger in both views, fling continues that way, TalkBack Turn left/right agree. Not seen on a phone here: real-phone item. |
| Smoothness | No pops: every 1× clip's largest frame-to-frame change is a smooth peak (lunge step 5.3 vs median 0.9, neighbours 4.4–5.1), loop wraps ≤ the normal step (static) or about one step (walk 3.4 vs 2.9, jog 6.8 vs 4.2: the clip's own wrap frame). |

Non-blocking (TODO):
- R1-1 (Minor): goblet hands read as open trays (fingers spread, no finger bones) and the bell sits a few cm off the chest in side view; a tighter cup and ~3 cm closer would read more like "close to your chest".
- R1-2 (Nit): curl top from the side still overlaps the chin's silhouette; a few degrees less elbow at the top or a default angle nudge.
