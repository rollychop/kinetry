# Missing workouts: gap list (Dec 2026)

The owner noticed moves he expected weren't in the library. We compared the 151-exercise library
against what a rounded fitness app should cover. The reference points were the big strength
patterns (squat, hinge, lunge, push, pull, carry, core), common gym machines, home cardio, the
poses and breathing practices of India's Common Yoga Protocol, and everyday mobility drills.
Sources are in [research-sources.md](research-sources.md).

**Result:** 51 exercises and 6 plans added. The library now has 202 exercises (77 strength,
24 cardio, 63 yoga, 38 mobility) and 22 plans, with Hindi for everything. Every new move has
steps, cues, mistakes, a safety line and a stick figure. Yoga and mobility moves also have
modifications and breathing. 39 new figure archetypes were drawn (180 in all).

Already in the library, so not gaps: Bulgarian split squat, step-up, hip thrust, Romanian and
dumbbell RDL, good morning, bench, incline and overhead press, bench dip, chin-up, lat pulldown,
lateral raise, curls, triceps extension, calf raise, farmer's carry, kettlebell swing, goblet squat,
pike and close-grip push-up, wall sit, superman, hollow hold, dead bug, side plank, skater,
tuck jump, stair climb, pigeon, camel, bridge, half moon, Warrior III, reverse warrior,
extended side angle, low lunge, happy baby, fish, legs up the wall, corpse pose.

## Added

| Area | Added | Why it matters |
|---|---|---|
| Legs and glutes | Dumbbell sumo squat, side lunge, single-leg Romanian deadlift, side-lying leg raise, donkey kick | Wide-stance, side-to-side and one-leg work; glute moves for home with no bar |
| Gym machines | Leg press, leg extension, lying leg curl | The first machines most gym beginners use |
| Chest and shoulders | Decline push-up, standing band chest fly, dumbbell front raise, band face pull | A harder push-up step, a fly pattern, front delts, shoulder health |
| Arms and back | Dumbbell skull crusher, cable triceps pushdown, seated band row, renegade row | Triceps staples, a row you can do at home with a band, a plank row |
| Core | Crunch, reverse crunch, V-up, Russian twist, flutter kicks, lying leg raise, plank shoulder tap, band Pallof press | The core moves people ask for by name, plus anti-rotation |
| Cardio | Bear crawl, jumping lunge, sprint intervals, rowing machine, stationary bike, step touch | Gym cardio machines, sprints, a first dance-style step, crawling |
| Yoga flows | Sun salutation A, sun salutation B | Surya namaskar is the most asked-for yoga sequence (counted in rounds) |
| Yoga poses | Crow, wheel (advanced), lizard, thunderbolt (vajrasana), reverse tabletop, standing half wheel (ardha chakrasana), raised leg pose (uttanapadasana) | An arm balance, a full backbend, a hip opener and Common Yoga Protocol poses |
| Breathing | Belly breathing, alternate nostril breathing (nadi shodhana), humming bee breath (bhramari), skull-shining breath (kapalabhati) | Pranayama was missing completely. Kapalabhati has the protocol's cautions in its safety line |
| Mobility | Hip CARs, shoulder CARs, kneeling wrist rocks, standing roll-down, couch stretch, Cossack squat, inchworm, band pass-through | Joint circles, wrist prep for push-ups and yoga, hip flexors, hips and shoulders |

New plans: **Glutes and Legs** (intermediate, 2 days a week), **Upper Body Dumbbell** (beginner, push
and pull days), **Core Builder** (intermediate, 3 days), **Cardio Mix** (intermediate: machines,
a home circuit and sprints), **Yoga Flow 20** (beginner, 2 flows) and **Breath and Calm** (beginner,
10 minutes a day). Existing plans were left unchanged so nobody's running plan shifts.

## Deferred

| Move | Why not now |
|---|---|
| Parallel-bar dip | No dip-bar equipment in the filter list; bench dip covers the pattern |
| Shrug | A stick figure can't show the shoulders rising; low value next to rows and carries |
| Dumbbell fly on a bench, rear-delt fly | Arms move toward the viewer in a side view. The band chest fly and face pull cover these muscles |
| Kettlebell clean, Turkish get-up, landmine press | Need coached technique or a landmine attachment |
| Jefferson curl (loaded) | Loaded spinal flexion needs coaching; the unloaded standing roll-down is in instead |
| Plow, shoulder stand, headstand, lotus | Heavy neck or knee loading; better learnt with a teacher. Legs up the wall is the gentle option |
| Side crow, firefly and other advanced arm balances | Crow pose comes first |
| Nordic curl | Advanced and needs a partner or anchor; lying leg curl covers the hamstrings |
| Hammer curl, single-leg calf raise, arnold press, box breathing | Small variants of moves already in; could come later as alternatives |
| Foam rolling | No foam-roller equipment type yet |
| Swimming, elliptical, outdoor cycling | Nothing to coach step by step; logging free cardio is a separate feature |

## Camera candidates

Done on branch `wip/new-coaches`: 15 of the new moves now have a camera check (37 camera exercises in
all). Thresholds are starting values in `CoachThresholds`, to be tuned on real reps
([real-phone-tests.md](real-phone-tests.md) checks 23–25).

| Move | Coach | View | What it judges |
|---|---|---|---|
| Decline push-up | `push_up` | side | Elbow depth and lockout, hips sagging or piking (the push-up coach; the feet-up line is still within its "lying" gate) |
| Jump lunge | `lunge`, variant `jump` | side | Each landing, per front leg; rest at 150° (knees only straighten that far in the air), 1-frame dwell |
| Single-leg RDL | `single_leg_rdl` | side | Standing leg's hip angle 160° → 120°, per standing leg; needs the free foot up and the torso leaning, so a two-footed bend or a march never counts (with a foot unseen: the hips 30° apart and the standing knee straight instead); squatting and a short back leg are cued |
| Crunch | `crunch` | side | Shoulder lift 10° → 25° (hip→shoulder line from flat, signed, so a glute bridge isn't a curl); a sit-up past 60° is cued |
| Reverse crunch | `reverse_crunch` | side | Hip angle from knees over hips (80°) to knees at the chest (58°) |
| Lying leg raise | `leg_raise` | side | Hip angle 150° → 105°; bent knees cued; must be lying down, with the legs lifting off the floor (20°) |
| V-up | `v_up` | side | Hip angle 150° → 85°; lying checked between reps, and the legs must lift (25°), so a sit-up or sitting on a chair never counts |
| Donkey kick | `donkey_kick` | side | Kicking leg's hip extension 110° → 155° per leg, on all fours; past the line (arching) is a safety cue |
| Dumbbell front raise | `front_raise` | side | Shoulder angle 25° → 80°; above 115° and leaning back are cued |
| Dumbbell sumo squat | `sumo_squat` | front | Mean knee angle face-on 155° → 115° from a wide stance; knees caving in is cued |
| Side lunge | `side_lunge` | front | The bent knee 155° → 110°, per leg; needs a step out and the other knee straight (a wide squat isn't counted) |
| Side-lying leg raise | `side_leg_raise` | front | Top leg's hip angle from the body line, signed (noise averages out), 165° → 145°, per leg, lying on the side across the picture facing the phone |
| Thunderbolt pose | hold | side | Knees folded, thighs level (hip 100° ± 25°), torso upright |
| Reverse tabletop | hold | side | Hips level (175°), knees 90°, arms straight and under the shoulders (so a glute bridge doesn't pass) |
| Raised leg pose | hold | side | Straight legs at about 30° (hip 150° ± 15°), lying flat |

**Skipped, with the reason:**

- **Standing half wheel:** a backward lean and a forward lean give the same 2D angles; the data-driven
  hold has no signed lean or facing check, so a forward bend would pass.
- **Lizard pose:** a one-sided side-view hold; the data-driven hold reads only the near leg, so it fails
  whenever the far leg is in front, and the forearms on the floor hide the hip.
- **Crow pose:** feet lifted can't be told from the squatting set-up with the hands down, and the knees
  pressed on the arms mix up the arm and leg landmarks.
- **Wheel pose:** upside down with the head near the floor, where BlazePose tracks poorly; an advanced
  pose where a wrong "good" is a risk.
- **Plank shoulder tap:** counted in taps, which the plank hold would time instead of count; in a side
  view the far hand's taps are hidden behind the body.
- **Not suitable (unchanged):** breathing practices, machines (the machine hides the body), bear crawl
  and sprints (the body leaves the frame), CARs and sun salutations (a sequence, not one angle).
