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

`camera` is null for every new move. These could be judged later from one 2D view with the existing
coaches or a data-driven hold:

- **Rep counters, side view:** decline push-up (push-up coach), jumping lunge (lunge coach),
  single-leg RDL (hip angle), dumbbell front raise (shoulder angle), crunch and reverse crunch
  (hip angle), lying leg raise and V-up (hip angle), donkey kick (hip angle).
- **Rep counters, front view:** dumbbell sumo squat and side lunge (knee angle, like the squat
  coach), side-lying leg raise (hip angle with the body horizontal; needs a lying-down check).
- **Holds (yoga targets):** thunderbolt pose, reverse tabletop, standing half wheel, raised leg pose,
  lizard pose, crow pose, wheel pose; plank shoulder tap could reuse the plank hold.
- **Not suitable:** breathing practices, machines (the machine hides the body), bear crawl and
  sprints (the body leaves the frame), CARs and sun salutations (a sequence, not one angle).
