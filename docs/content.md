# Content schema (v1)

Kinetry ships its library as two JSON files in `app/src/main/assets/content/`, read by
`app.klabs.kinetry.core.content.ContentRepository`. Both are generated; don't edit them by hand.

```
python3 -I tools/build_content.py            # rebuild from the research files
python3 -I tools/build_content.py --check    # exit 1 if the files on disk are stale
```

The script merges `strength-cardio.json` and `yoga-mobility.json` (vendored in `tools/research/`,
override with `--research DIR`), validates everything and
writes `exercises.json` (202 exercises) and `programs.json` (22 plans). Glyph archetypes and camera
checks are assigned in the script's `GLYPHS` and `CAMERA` tables.

## exercises.json

```json
{ "schema": 1, "exercises": [ Exercise, … ] }
```

| Field | Type | Notes |
|---|---|---|
| `id` | string | `[a-z0-9_]+`, unique |
| `name` | string | English display name |
| `sanskrit` | string \| null | yoga only |
| `discipline` | `strength` \| `cardio` \| `yoga` \| `mobility` | |
| `equipment` | Equipment[] | `none`, `mat`, `dumbbell`, `barbell`, `bench`, `pullup_bar`, `kettlebell`, `cable`, `machine`, `band`, `jump_rope`, `block`, `wall`, `strap`, `chair` |
| `primaryMuscles`, `secondaryMuscles` | Muscle[] | `quads`, `hamstrings`, `calves`, `glutes`, `adductors`, `hip_flexors`, `core`, `obliques`, `lower_back`, `upper_back`, `lats`, `chest`, `shoulders`, `triceps`, `biceps`, `forearms`, `full_body`, `cardio`. Each maps to one body region (CHEST, BACK, SHOULDERS, ARMS, CORE, HIPS, LEGS, FULL_BODY) for the Library filter |
| `level` | `beginner` \| `intermediate` \| `advanced` | |
| `measure` | `reps` \| `time` | how the set is logged |
| `defaultHoldSec` | int \| null | set for every `time` exercise (per side when `sides`) |
| `sides` | bool | done one side, then the other |
| `steps`, `cues`, `mistakes`, `modifications` | string[] | `modifications` is empty for strength/cardio |
| `safety` | string | one line |
| `breath` | string \| null | yoga/mobility |
| `alternativeId` | string \| null | easier or bodyweight swap (strength/cardio) |
| `glyph` | Glyph | see below |
| `camera` | Camera \| null | see below |

Sun salutations (`sun_salutation_a`, `sun_salutation_b`) are yoga moves with `measure: reps`, one rep
being one full round. The breathing practices (belly breathing, alternate nostril, humming bee,
kapalabhati) are timed yoga moves with `core` as their primary muscle (the diaphragm); they have no
camera check.

### Glyph

```json
{ "archetype": "squat",
  "overrides": [ { "frames": [1], "angles": { "l_shoulder": 80, "r_shoulder": 80 } } ] }
```

`archetype` names one of the 180 archetypes in `core/glyph/Archetypes.kt` (2–4 keyframes each); several exercises may share one.
`overrides` (optional) replace joint angles in degrees; `frames` lists keyframe indexes, or is
omitted for every keyframe. Later overrides win. Angle keys: `torso`, `neck`, `l_shoulder`,
`l_elbow`, `l_hip`, `l_knee`, `r_shoulder`, `r_elbow`, `r_hip`, `r_knee`, `lift`. Conventions are in
the KDoc of `GlyphPose`: side view faces +x with the left side drawn nearest; front view uses the
yoga convention (right leg front/lifted).

### Camera

```json
{ "id": "tree_pose", "kind": "hold", "view": "front", "variant": null,
  "targets": [ { "joint": "right_knee", "target": 60, "tolerance": 35,
                 "cueIfLow": "Lower your foot a little on the leg.",
                 "cueIfHigh": "Bend your lifted knee more and bring the foot higher." } ] }
```

- `id`: a built-in coach (`squat`, `push_up`, `lunge`, `plank`, `glute_bridge`, `jumping_jack`, and from
  the new-coaches pass `single_leg_rdl`, `crunch`, `reverse_crunch`, `leg_raise`, `v_up`, `donkey_kick`,
  `front_raise`, `sumo_squat`, `side_lunge`, `side_leg_raise`) or, for a data-driven yoga hold, the
  exercise id. 37 exercises have a camera check. Yoga targets come from the research file, plus
  `EXTRA_TARGETS` in `tools/build_content.py` (thunderbolt, reverse tabletop, raised leg pose).
- `kind`: `reps` or `hold`. `view`: `side` or `front`.
- `variant`: `knee` (knee push-up), `forearm` / `high` (plank), `arms_only` (step jack), `jump` (jump lunge).
  A built-in coach must be used with its own `kind`, `view` and one of its variants
  (`Coaches.problems` lists the table); a data-driven hold has no variant.
- The jumping jacks are `measure: time` (timed intervals in the plans) but their camera check counts
  reps; the camera result carries both the reps and the set's time.
- `targets` (yoga holds): joint ∈ `left_knee`, `right_knee`, `left_hip`, `right_hip`, `left_elbow`,
  `right_elbow`, `left_shoulder`, `right_shoulder`, `torso_lean`. Interior angles: knee = hip–knee–ankle,
  hip = shoulder–hip–knee, elbow = shoulder–elbow–wrist, shoulder = hip–shoulder–elbow;
  `torso_lean` = degrees from upright. Targets assume the right leg is front/lifted and are mirrored
  for the other side; in side view `left_*` means the side nearer the camera, so a side-view hold
  never names both `left_X` and `right_X`. `target` is 0–180 and `tolerance` is in (0, 90].

## programs.json

```json
{ "schema": 1, "programs": [ Program, … ] }
```

| Field | Type | Notes |
|---|---|---|
| `id`, `name` | string | |
| `disciplines` | Discipline[] | derived: most-used first |
| `level` | Level | |
| `goal` | string | `general`, `strength`, `muscle`, `conditioning`, `flexibility`, `mobility`, `relaxation`, `balance` |
| `daysPerWeek`, `weeks` | int | |
| `summary`, `progression` | string | |
| `days` | Day[] | rotated in order across sessions |

Day: `name`, `fromWeek`/`toWeek` (1-based inclusive, or null = every week), `items`. They come from
the day name ("Phase 1 (weeks 1-3)") or, where only the progression text phases the days, from the
script's `PHASES` table (`hips_lower_back`: A weeks 1–4, B weeks 3–4; `balance_builder`: A weeks 1–2,
B weeks 3–4). Every week must have at least one day.

Item: `exerciseId`, `sets`, `restSec`, and exactly one of
- `reps`: `"8"` or `"8-12"`, or
- `holdSec` (+ optional `holdSecMax` for a range such as `15-30s`);

plus `perSide` (the reps/hold are per side). `perSide` always equals the exercise's `sides`: a
one-sided move is done on each side for the given reps or time.

### How the two research files were unified

| Research | Shipped |
|---|---|
| `category` | `discipline` |
| `type: reps/time` | `measure` |
| `commonMistakes` | `mistakes` |
| strength item `reps: "30s"` / `"15-30s each side"` | `holdSec: 30` / `holdSec: 15, holdSecMax: 30, perSide: true` |
| strength item `reps: "8-10 each side"` | `reps: "8-10", perSide: true` |
| `bodyweightAlternative` | `alternativeId` |
| strength `time` moves without a hold | `defaultHoldSec` = most common hold in the plans, else 30 |
| strength `sides` (missing) | true for split squats, lunges (side lunge too), step-up, single-leg bridge and RDL, one-arm and renegade row, side plank, side-lying leg raise, donkey kick, Pallof press, dead bug, bird dog, or anything a plan marks "each side" |
| yoga `side_plank`, mobility `band_pull_apart` (id clash) | renamed `side_plank_pose`, `band_pull_apart_flow`, named "Side plank (yoga)" and "Band pull-apart flow" (`NAME_OVERRIDES`) |
| item `perSide` | the exercise's `sides` |
| burpee step wording ("feet back to your hands") | fixed in `TEXT_FIXES` ("feet forward to your hands") |
| `notes.cameraTargets` | copied into each exercise's `camera.targets` |
| `sanskrit: ""` | `null` |

## Translations (`content/<lang>/`)

`ContentRepository.load(base, override)` takes optional per-language files with the same top-level
shape but only the text to replace, matched by `id`:

```json
{ "exercises": [ { "id": "squat", "name": "…", "steps": ["…"], "cues": ["…"] } ] }
{ "programs":  [ { "id": "beginner_bodyweight_3day", "name": "…", "summary": "…", "dayNames": ["…", "…"] } ] }
```

Replaceable exercise fields: `name`, `sanskrit`, `steps`, `cues`, `mistakes`, `modifications`,
`safety`, `breath`. Plan fields: `name`, `summary`, `progression`, `dayNames` (by position). Missing
fields and ids fall back to English; other fields are ignored. A malformed override never stops the
app: a field of the wrong type (e.g. `steps` as a string, an empty `steps`), an entry without an id,
an unparsable file or text that fails validation is skipped, English is kept, and the problem is
reported in `ContentRepository.warnings` (and to the `onWarning` callback) for logging.

### Hindi (`content/hi/`)

v1 ships Hindi for all 202 exercises (name, steps, cues, mistakes, modifications, safety, breath) and
all 22 plans (name, summary, progression, day names). Translated names must stay unique, like the
English ones. `sanskrit` is not overridden: it stays romanised (Vṛkṣāsana), so the Hindi name carries
the Devanagari ("वृक्षासन (ट्री पोज़)") and Latin searches still work. Numbers, units and ids are
unchanged. `HindiContentTest` checks that the files load with no warnings, cover every id with the
same list lengths, and change nothing but text.

`ContentLoader` (app `data/AppContainer.kt`) reads `content/<lang>/` for the app's UI language
(`resources.configuration.locales[0]`, i.e. the per-app language on Android 13+, else the phone's);
`AppContainer.content` reloads when that language changes. Override warnings go to logcat.

Search normalises Hindi to one token per word without vowel signs (`स्क्वाट` → `सकवट`), so Hindi
queries match Hindi names and English queries still match ids, muscles and equipment.

`content/hi/cues.json` holds the yoga-hold camera cues (`camera.targets[].cueIfLow/High`), keyed by the
English text exactly as the coach shows it, including the left/right-swapped text for the mirrored
side: `{ "schema": 1, "poseCues": { "Straighten your left leg.": "बायाँ पैर सीधा करें।", … } }`. Look up
`Cue.text`, fall back to it when missing. (A key-based lookup can't work for these: the same
`pose.<id>.<joint>.<low|high>` key carries different text on each side, e.g. the standing vs lifted knee
in Tree Pose.) The fixed `CueKey` / `FramingStatus` cues are Android string resources
(`cue_<key>`, `framing_<key>`, dots as underscores).

## Validation

Both the script and `ContentRepository.validate` check: unique ids and display names; known enums;
non-empty steps, cues and safety text; every plan item points to an exercise; exactly one of
reps/holdSec; reps parse; positive holds and `holdSecMax ≥ holdSec`; `restSec ≥ 0`; `perSide` matches
the exercise's `sides`; week ranges ordered and inside the plan, with a day in every week; `time`
exercises have a hold; known glyph archetypes and angle keys; camera checks have a coach of the right
kind/view/variant, known joints, targets in 0–180 and positive tolerances. Glyph frame indexes are
checked against each archetype's keyframe count in Kotlin only. `ContentRepository.load` throws
`ContentException` on any problem in the shipped files.
