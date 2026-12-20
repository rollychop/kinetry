# Content schema (v1)

Kinetry ships its library as two JSON files in `app/src/main/assets/content/`, read by
`app.klabs.kinetry.core.content.ContentRepository`. Both are generated; don't edit them by hand.

```
python3 -I tools/build_content.py            # rebuild from the research files
python3 -I tools/build_content.py --check    # exit 1 if the files on disk are stale
```

The script merges `strength-cardio.json` and `yoga-mobility.json` (default research folder
`/mnt/project-files/fitness-app/research`, override with `--research DIR`), validates everything and
writes `exercises.json` (151 exercises) and `programs.json` (16 plans). Glyph archetypes and camera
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

### Glyph

```json
{ "archetype": "squat",
  "overrides": [ { "frames": [1], "angles": { "l_shoulder": 80, "r_shoulder": 80 } } ] }
```

`archetype` names one of the 46 archetypes in `core/glyph/Archetypes.kt` (2–4 keyframes each).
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

- `id`: a built-in coach (`squat`, `push_up`, `lunge`, `plank`, `glute_bridge`, `jumping_jack`) or,
  for a data-driven yoga hold, the exercise id. 22 exercises have a camera check.
- `kind`: `reps` or `hold`. `view`: `side` or `front`.
- `variant`: `knee` (knee push-up), `forearm` / `high` (plank), `arms_only` (step jack).
- `targets` (yoga holds): joint ∈ `left_knee`, `right_knee`, `left_hip`, `right_hip`, `left_elbow`,
  `right_elbow`, `left_shoulder`, `right_shoulder`, `torso_lean`. Interior angles: knee = hip–knee–ankle,
  hip = shoulder–hip–knee, elbow = shoulder–elbow–wrist, shoulder = hip–shoulder–elbow;
  `torso_lean` = degrees from upright. Targets assume the right leg is front/lifted and are mirrored
  for the other side; in side view `left_*` means the side nearer the camera.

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

Day: `name`, `fromWeek`/`toWeek` (1-based inclusive, or null = every week; used by the phased
walk-to-jog plan), `items`.

Item: `exerciseId`, `sets`, `restSec`, and exactly one of
- `reps`: `"8"` or `"8-12"`, or
- `holdSec` (+ optional `holdSecMax` for a range such as `15-30s`);

plus `perSide` (the reps/hold are per side).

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
| strength `sides` (missing) | true for split squats, lunges, step-up, single-leg bridge, one-arm row, side plank, dead bug, bird dog, or anything a plan marks "each side" |
| yoga `side_plank`, mobility `band_pull_apart` (id clash) | renamed `side_plank_pose`, `band_pull_apart_flow` |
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
fields and ids fall back to English; other fields are ignored. v1 ships English only.

## Validation

Both the script and `ContentRepository.validate` check: unique ids; known enums; every plan item
points to an exercise; exactly one of reps/holdSec; reps parse; `time` exercises have a hold; known
glyph archetypes, angle keys and frame indexes; camera checks have a coach and known joints.
`ContentRepository.load` throws `ContentException` on any problem.
