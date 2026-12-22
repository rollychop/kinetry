# rc2 UI/UX critique (camera fixes + UI stream + 51 new exercises)

Reviewer: strict UI/UX critic, 22 Dec 2026. Branch wip/rc2 at 0ab7570.
Evidence: screens/cam2 (8), screens/ui2 (305; all 153 changed/new screens viewed, plus every -hindi and -big-text variant of them), glyph contact sheets rendered from rc2 (exercises-0..2, archetypes-0..3, hero, hero-big).

## Verdict: PASS (0 blockers, 0 majors, 19 minors, 5 nits)

The UI stays on spec: B1 to B10 hold, no instant fails. Before merging, re-render the screenshot set at rc2 HEAD (finding 1).

### What passed
- Camera: the angle pill sits beside the flagged ring and no longer covers it (52b, 57b, 57e). During setup the skeleton is clipped out of the chip, meter and card bands (51, 58b, 57d). In landscape the rail moves to the side away from the person (57e). The perf tag shows CPU/GPU. One cue at a time with the diamond. Chrome stays dark in a bright room.
- Hindi annotations at 13sp read cleanly on every Hindi screen (Today, Plans, Player, Progress, Settings, HC, Coach).
- The redrawn glyphs read as their poses: eagle, figure four, open book, seated twist, Warrior I, chair pose and the squat hero. The back-squat plate sits on the upper back (the figure faces right).
- First-run camera step: the top-down setup plan is clear. The last-session sentence counts sessions ("3 cardio sessions logged so far").
- At 1.6×, the rest dial and the -15/+15/Skip buttons fit in two rows (35, 35b), and the feel tiles stay whole (38).
- Camera form card (42c/42d): it has an insight sentence, its own-history framing, an accent only on the last point, and a table toggle. Hindi is complete.
- Health Connect rows (47d-47g): off by default, the write-only wording is clear, there is an install row, and the privacy page reads well in light, dark, big text and Hindi.

## Findings

### Minor
1. **Evidence gap at the merge (29b, 51/52b/55 -hindi and -big-text).** The ui2 set was rendered before the cam2 merge. 29b shows no Processing row. 51-coach-setup-hindi still shows the dashed skeleton running through the setup card and the flip button, which is the pre-fix state. The code at HEAD clips it (CoachScreen `clip`, bottomChrome is measured) and FitLabel should shrink "Automatic" in the 3-segment control at 1.6×, but neither has been seen. Fix: re-render 29b and the coach set (51, 51b, 52b, 55, 57*) at rc2 HEAD in light/dark/big-text/Hindi, and check the Processing row and the Hindi setup card.
2. **57d landscape setup: the ghost's head sits under the "VIDEO STAYS ON THIS PHONE" chip.** The skeleton is clipped, but the ghost layout box ignores SETUP_TOP_CHROME. Fix: pad the ghost box top by safeTop + SETUP_TOP_CHROME, or put the chip in the rail in landscape.
3. **57e landscape: the performance tag (bottom-right) covers the person's shin.** Fix: in landscape put the tag in the rail above the cue card, as portrait does, or on the side away from the person.
4. **42d big-text: the column header "COUNTED" is cut to "COUNT…"** (B9.3). Fix: rename it "REPS", or let the header wrap or use FitLabel.
5. **42c chart (light/dark/Hindi): the "40%" y tick collides with the "9 NOV" x tick** at the bottom-left. Fix: start x labels after the y-label gutter, or add 4dp of drop below the axis.
6. **Hyphenated titles at 1.6×:** "Meet the cam-era coach" (04 big), "Export every-thing as JSON" (47*, 29c big), "Show per-formance" (29b big). Fix: `hyphens = Hyphens.None` (LineBreak.Heading) on the headline/titleS styles.
7. **35/35b big-text set table:** the "KG REPS" headers run together and don't line up over their columns. Fix: give header and rows the same column weights, and let headers wrap.
8. **Hero angle label at 1.6× (01 big, 16 big, 16b big):** a stray short tick shows left of "KNEE 58°". Fix: clip the leader under the label plate, or end it at the plate edge.
9. **New glyph pallof_press looks the same as front_raise** (standing, arms straight forward, no band). Fix: add a band line to a side anchor and a split stance, or use a front view with the hands pressing out from the chest.
10. **New glyph face_pull doesn't read:** in side view the arm is hidden behind the torso (elbow 14°). Fix: use a front view with elbows high and wide at shoulder height, hands by the ears, and an anchor line.
11. **sun_salutation_b thumbnail uses keyframe #1:** a flat body hugging the floor, tiny in the tile, which reads as lying down. Fix: use chair (#0) or Warrior I (#3) as the thumbnail frame.
12. **belly_breathing, alternate_nostril_breathing and bhramari_breathing use identical glyphs.** Fix: alternate nostril with the right hand to the nose; bhramari with both hands to the ears; belly breathing with one hand on the belly.
13. **thunderbolt_pose (and kapalabhati, which shares it):** the folded thigh and shin lie on top of each other on the floor and read as sitting with legs out (like staff pose). Fix: lift the hips to heel height and show shin plus foot behind the hips.
14. **wrist_rocks: the support hand stops about 20dp above the floor** (floating). Fix: solve the shoulder angle so the hand lands on the ground line.
15. **band_pass_through shows one bent arm.** Fix: both arms straight overhead (elbow 180°) with a band line between the hands.
16. **band_chest_fly thumbnail shows the "hug" end** (arms in a diamond at the waist), which reads as hands on hips. Fix: use keyframe #0 (arms wide) for the thumbnail.
17. **stationary_bike reads as a knee lift from a tall stool:** there is no bar or pedal. Fix: add a minimal bike prop (seat post, handlebar, pedal circle).
18. **seated_band_row has a stray vertical prop line above the head.** Fix: anchor the band at foot level, or drop the line.
19. **standing_backbend:** a 162° hip with arms bent at the chest reads as standing upright. Fix: deepen it to about 145° with arms overhead.

### Nits
20. First-run/permission plan: label the top-down figure "YOU" to match "PHONE".
21. 09 permission (light): the header "WHAT IT CHECKS ON BODYWEIGHT SQUAT" wraps and its hairline floats on the second line. Shorten it to "WHAT IT CHECKS".
22. 57/57b fixtures: the legs run off the bottom of the frame while the meter says IN FRAME. Move the fixture person up.
23. 05/06 Hindi Today: the last session's title is the plan phase ("Phase 1 (weeks 1-3)"). Prefer the plan name plus the phase ("Walk to jog · Phase 1").
24. 51 portrait setup: two floor lines (the ghost's ground bracket and the camera floor band) about 250px apart. Align the ghost's ground with the floor band, or hide one of them.

### Other new glyphs: they read correctly
sumo_squat, lateral_lunge, single_leg_rdl, side_lying_leg_raise, donkey_kick, leg_press, leg_extension, lying_leg_curl, decline_push_up, skull_crusher, triceps_pushdown, renegade_row, crunch, reverse_crunch, v_up, russian_twist, flutter_kicks, lying_leg_raise, plank_shoulder_tap, bear_crawl, jump_lunge, sprint_intervals, rowing_machine, step_touch, sun_salutation_a, crow_pose, wheel_pose, lizard_pose, reverse_tabletop, raised_leg_pose, hip_cars, shoulder_cars, roll_down, couch_stretch, cossack_squat, inchworm.
