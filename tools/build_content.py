#!/usr/bin/env python3
"""Build Kinetry's shipped content from the research files.

Merges the strength/cardio and yoga/mobility research JSON into one schema
(documented in docs/content.md) and writes:

    app/src/main/assets/content/exercises.json
    app/src/main/assets/content/programs.json

Run from the repo root (isolated mode, no site packages needed):

    python3 -I tools/build_content.py [--research DIR] [--out DIR] [--check]

The research files are vendored in tools/research/ so the shipped JSON can be
checked anywhere. --check validates and compares with the files on disk without
writing, and exits non-zero if they differ (useful in CI).
"""

import argparse
import json
import os
import re
import sys
from collections import Counter

SCHEMA = 1
DEFAULT_RESEARCH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "research")

DISCIPLINES = {"strength", "cardio", "yoga", "mobility"}
LEVELS = {"beginner", "intermediate", "advanced"}
EQUIPMENT = {
    "none", "mat", "dumbbell", "barbell", "bench", "pullup_bar", "kettlebell", "cable",
    "machine", "band", "jump_rope", "block", "wall", "strap", "chair",
}
MUSCLES = {
    "quads", "glutes", "hamstrings", "calves", "adductors", "hip_flexors", "core", "obliques",
    "lower_back", "upper_back", "lats", "chest", "shoulders", "triceps", "biceps", "forearms",
    "full_body", "cardio",
}
GOALS = {"general", "strength", "muscle", "conditioning", "flexibility", "mobility", "relaxation", "balance"}
JOINTS = {
    "left_knee", "right_knee", "left_hip", "right_hip", "left_elbow", "right_elbow",
    "left_shoulder", "right_shoulder", "torso_lean",
}
# Must match app.klabs.kinetry.core.glyph.Archetypes (every archetype is used by an exercise).
ARCHETYPES = {
    "ankle_circles", "band_pull_apart", "bench_dip", "bench_press", "bench_press_db", "bicycle_crunch",
    "bird_dog", "boat", "bound_angle", "bow", "boxing", "bridge", "bridge_single", "burpee", "butt_kicks",
    "cable_row", "calf_raise", "calf_stretch", "camel", "cat_cow", "chair", "chair_ext", "chair_seated",
    "chair_twist", "chaturanga", "child", "cobra", "cross_body", "curl", "dancer", "dead_bug", "deadlift",
    "dolphin", "doorway", "down_dog", "eagle", "easy_pose", "farmer_carry", "figure_four", "fish",
    "forward_fold", "frog", "garland", "goddess", "good_morning", "half_moon", "halfway_lift",
    "hanging_knee_raise", "happy_baby", "head_to_knee", "high_knees", "high_lunge", "hinge", "hip_90_90",
    "hip_circles", "hip_thrust", "hollow", "incline_press_db", "inverted_row", "jump_jack", "jump_rope",
    "kb_swing", "knee_to_wall", "kneeling_lunge", "knees_chest_chin", "knees_to_chest", "lat_pulldown",
    "lateral_raise", "lateral_shuffle", "leg_swings", "legs_up_wall", "locust", "low_lunge", "lunge",
    "lunge_reverse", "lying_strap", "march", "mountain", "mountain_climber", "neck_side", "open_book",
    "overhead_press", "overhead_press_db", "overhead_triceps", "pelvic_tilt", "pigeon", "pike_push_up",
    "plank", "plank_high", "pull_up", "puppy", "push_up", "push_up_incline", "push_up_knees", "pyramid",
    "quad_stretch", "rdl", "rdl_db", "reverse_warrior", "row_barbell", "row_db", "run", "savasana",
    "seated_fold", "seated_twist", "shoulder_rolls", "side_angle", "side_bend", "side_plank",
    "side_plank_high", "skater", "sphinx", "split_squat", "split_squat_bench", "squat", "squat_back",
    "squat_front", "squat_goblet", "squat_jump", "staff", "stair_climb", "step_jack", "step_up", "superman",
    "supine_twist", "thread_needle", "tree", "triangle", "triceps_ext", "tuck_jump", "upward_dog", "walk",
    "wall_sit", "wall_slides", "warrior_1", "warrior_2", "warrior_3", "warrior_3_chair", "wgs", "wide_fold",
    "wrist_stretch",
    # Added with the missing-workouts pass.
    "bear_crawl", "bike", "chest_fly", "couch_stretch", "crow", "crunch", "donkey_kick", "face_pull",
    "flutter_kick", "front_raise", "hip_car", "inchworm", "leg_curl", "leg_extension", "leg_press",
    "leg_raise", "lizard", "lunge_lateral", "pallof", "push_up_decline", "pushdown", "quad_rock",
    "rdl_single", "renegade_row", "reverse_crunch", "reverse_table", "rower", "russian_twist", "shoulder_car",
    "shoulder_tap", "side_leg_raise", "skull_crusher", "squat_sumo", "standing_backbend", "sun_salutation_a",
    "sun_salutation_b", "v_up", "vajrasana", "wheel",
    # Distinct figures for the rc2 review.
    "band_row", "breath_belly", "breath_bhramari", "breath_nostril", "kapalabhati", "pass_through",
}
OVERRIDE_KEYS = {
    "torso", "neck", "l_shoulder", "l_elbow", "l_hip", "l_knee", "r_shoulder", "r_elbow", "r_hip", "r_knee", "lift",
}

# Two research files used the same id for different moves; the second one is renamed.
RENAMES = {
    ("yoga", "side_plank"): "side_plank_pose",
    ("mobility", "band_pull_apart"): "band_pull_apart_flow",
}

# Display names must be unique; these renamed ids also get a distinct name.
NAME_OVERRIDES = {
    "side_plank_pose": "Side plank (yoga)",
    "band_pull_apart_flow": "Band pull-apart flow",
}

# Words that keep their capital in sentence-case names: proper nouns and Roman numerals.
KEEP_CAPS = {"I", "II", "III", "IV", "HIIT", "RDL", "Romanian", "Bulgarian", "Russian", "Turkish", "Farmer's", "CARs", "Pallof", "A", "B"}


def sentence_case(name):
    """'Downward-Facing Dog' -> 'Downward-facing dog'; keeps proper nouns, numerals and acronyms.

    The research writes yoga and mobility names in Title Case and strength names in sentence case;
    the app uses sentence case everywhere (UI critique M1 minor 7, M2 minor 12).
    """
    if not name:
        return name
    parts = re.split(r"(\s+|-|/|:|\()", name)
    out, first = [], True
    for part in parts:
        if not part or re.fullmatch(r"\s+|-|/|:|\(", part):
            out.append(part)
            continue
        if first:
            out.append(part[0].upper() + part[1:])
            first = False
        elif part in KEEP_CAPS or (len(part) > 1 and part.isupper()):
            out.append(part)
        else:
            out.append(part[0].lower() + part[1:])
    return "".join(out)


def recase_in_text(text, renames):
    """Writes renamed moves the new way where the research text mentions them ('from Mountain Pose')."""
    if not text:
        return text
    for old, new in renames:
        text = re.sub(r"(?<![\w'])" + re.escape(old) + r"(?![\w])", new, text)
    return text


# Wording fixes to research text: id -> {field: {index: new text}}.
TEXT_FIXES = {
    "burpee": {"steps": {3: "Jump or step your feet forward to your hands."}},
    "step_back_burpee": {"steps": {2: "Step your feet forward, one at a time, to your hands."}},
}

# Plans whose progression text phases the days in (the day names don't say so):
# program id -> {day index: (fromWeek, toWeek)}. Every week needs at least one day.
PHASES = {
    # "Weeks 1-2 day A only; weeks 3-4 alternate A and B."
    "hips_lower_back": {0: (1, 4), 1: (3, 4)},
    # "Weeks 1-2 day A; weeks 3-4 move to day B."
    "balance_builder": {0: (1, 2), 1: (3, 4)},
}

# Strength/cardio moves done one side at a time (the research file has no `sides` field).
STRENGTH_SIDES = {
    "split_squat", "bulgarian_split_squat", "lunge", "reverse_lunge", "walking_lunge", "step_up",
    "single_leg_glute_bridge", "dumbbell_row", "side_plank", "dead_bug", "bird_dog",
    "lateral_lunge", "single_leg_rdl", "side_lying_leg_raise", "donkey_kick", "renegade_row", "pallof_press",
}

# Default hold for timed strength/cardio moves that no program uses.
DEFAULT_HOLD = 30

# id -> archetype, or (archetype, overrides). Overrides: list of {"frame": i | omitted for all, angles}.
def o(archetype, frames=None, **angles):
    """Override helper: angles apply to `frames` (list of indexes) or to every frame."""
    ov = {"angles": angles}
    if frames is not None:
        ov["frames"] = frames
    return (archetype, [ov])


GLYPHS = {
    "squat": "squat",
    "back_squat": "squat_back",
    "front_squat": "squat_front",
    "goblet_squat": "squat_goblet",
    "split_squat": "split_squat",
    "bulgarian_split_squat": "split_squat_bench",
    "lunge": "lunge",
    "reverse_lunge": "lunge_reverse",
    "walking_lunge": "lunge",
    "step_up": "step_up",
    "wall_sit": "wall_sit",
    "calf_raise": "calf_raise",
    "hip_hinge": "hinge",
    "bodyweight_good_morning": "good_morning",
    "deadlift": "deadlift",
    "romanian_deadlift": "rdl",
    "dumbbell_romanian_deadlift": "rdl_db",
    "kettlebell_swing": "kb_swing",
    "glute_bridge": "bridge",
    "single_leg_glute_bridge": "bridge_single",
    "hip_thrust": "hip_thrust",
    "push_up": "push_up",
    "knee_push_up": "push_up_knees",
    "incline_push_up": "push_up_incline",
    "diamond_push_up": "push_up",
    "pike_push_up": "pike_push_up",
    "bench_dip": "bench_dip",
    "bench_press": "bench_press",
    "dumbbell_bench_press": "bench_press_db",
    "incline_dumbbell_press": "incline_press_db",
    "overhead_press": "overhead_press",
    "dumbbell_shoulder_press": "overhead_press_db",
    "lateral_raise": "lateral_raise",
    "triceps_extension": "triceps_ext",
    "pull_up": "pull_up",
    "negative_pull_up": "pull_up",
    "chin_up": "pull_up",
    "inverted_row": "inverted_row",
    "barbell_row": "row_barbell",
    "dumbbell_row": "row_db",
    "lat_pulldown": "lat_pulldown",
    "seated_cable_row": "cable_row",
    "band_pull_apart": "band_pull_apart",
    "dumbbell_curl": "curl",
    "farmer_carry": "farmer_carry",
    "plank": "plank",
    "side_plank": "side_plank",
    "dead_bug": "dead_bug",
    "bird_dog": "bird_dog",
    "hollow_hold": "hollow",
    "bicycle_crunch": "bicycle_crunch",
    "hanging_knee_raise": "hanging_knee_raise",
    "superman": "superman",
    "jumping_jack": "jump_jack",
    "low_impact_jack": "step_jack",
    "high_knees": "high_knees",
    "march_in_place": "march",
    "butt_kicks": "butt_kicks",
    "mountain_climber": "mountain_climber",
    "burpee": "burpee",
    "step_back_burpee": "burpee",
    "squat_jump": "squat_jump",
    "skater": "skater",
    "lateral_shuffle": "lateral_shuffle",
    "plank_jack": "plank_high",
    "jump_rope": "jump_rope",
    "shadow_boxing": "boxing",
    "tuck_jump": "tuck_jump",
    "brisk_walk": "walk",
    "jog": "run",
    "stair_climb": "stair_climb",
    "mountain_pose": "mountain",
    "tree_pose": "tree",
    "warrior_1": "warrior_1",
    "warrior_2": "warrior_2",
    "warrior_3": "warrior_3",
    "chair_pose": "chair",
    "triangle_pose": "triangle",
    "goddess_pose": "goddess",
    "standing_forward_fold": "forward_fold",
    "halfway_lift": "halfway_lift",
    "low_lunge": "low_lunge",
    "high_lunge": "high_lunge",
    "extended_side_angle": "side_angle",
    "reverse_warrior": "reverse_warrior",
    "wide_leg_forward_fold": "wide_fold",
    "pyramid_pose": "pyramid",
    "garland_pose": "garland",
    "eagle_pose": "eagle",
    "dancer_pose": "dancer",
    "half_moon": "half_moon",
    "warrior_3_chair": "warrior_3_chair",
    "plank_pose": "plank_high",
    "knees_chest_chin": "knees_chest_chin",
    "chaturanga": "chaturanga",
    "upward_dog": "upward_dog",
    "downward_dog": "down_dog",
    "cobra_pose": "cobra",
    "sphinx_pose": "sphinx",
    "locust_pose": "locust",
    "bow_pose": "bow",
    "child_pose": "child",
    "puppy_pose": "puppy",
    "dolphin_pose": "dolphin",
    "side_plank_pose": "side_plank_high",
    "camel_pose": "camel",
    "easy_pose": "easy_pose",
    "staff_pose": "staff",
    "seated_forward_fold": "seated_fold",
    "head_to_knee": "head_to_knee",
    "bound_angle": "bound_angle",
    "boat_pose": "boat",
    "seated_twist": "seated_twist",
    "pigeon_pose": "pigeon",
    "bridge_pose": "bridge",
    "supine_twist": "supine_twist",
    "happy_baby": "happy_baby",
    "knees_to_chest": "knees_to_chest",
    "legs_up_wall": "legs_up_wall",
    "fish_pose": "fish",
    "corpse_pose": "savasana",
    "cat_cow": "cat_cow",
    "worlds_greatest_stretch": "wgs",
    "hip_90_90": "hip_90_90",
    "kneeling_hip_flexor": "kneeling_lunge",
    "supine_hamstring_strap": "lying_strap",
    "standing_quad_stretch": "quad_stretch",
    "calf_stretch_wall": "calf_stretch",
    "ankle_circles": "ankle_circles",
    "knee_to_wall": "knee_to_wall",
    "thread_the_needle": "thread_needle",
    "open_book": "open_book",
    "seated_thoracic_extension": "chair_ext",
    "neck_rotation": "chair_seated",
    "neck_side_stretch": "neck_side",
    "shoulder_rolls": "shoulder_rolls",
    "cross_body_shoulder": "cross_body",
    "doorway_chest_stretch": "doorway",
    "band_pull_apart_flow": "band_pull_apart",
    "wall_slides": "wall_slides",
    "figure_four": "figure_four",
    "frog_stretch": "frog",
    "hip_circles": "hip_circles",
    "leg_swings": "leg_swings",
    "chair_spinal_twist": "chair_twist",
    "standing_side_bend": "side_bend",
    "overhead_triceps": "overhead_triceps",
    "wrist_stretch": "wrist_stretch",
    "pelvic_tilts": "pelvic_tilt",
    "butterfly_stretch": "bound_angle",
    "scapular_cat": "cat_cow",
    # Added with the missing-workouts pass (docs/missing-workouts.md).
    "sumo_squat": "squat_sumo",
    "lateral_lunge": "lunge_lateral",
    "single_leg_rdl": "rdl_single",
    "side_lying_leg_raise": "side_leg_raise",
    "donkey_kick": "donkey_kick",
    "leg_press": "leg_press",
    "leg_extension": "leg_extension",
    "lying_leg_curl": "leg_curl",
    "decline_push_up": "push_up_decline",
    "band_chest_fly": "chest_fly",
    "front_raise": "front_raise",
    "face_pull": "face_pull",
    "skull_crusher": "skull_crusher",
    "triceps_pushdown": "pushdown",
    "seated_band_row": "band_row",
    "renegade_row": "renegade_row",
    "crunch": "crunch",
    "reverse_crunch": "reverse_crunch",
    "v_up": "v_up",
    "russian_twist": "russian_twist",
    "flutter_kicks": "flutter_kick",
    "lying_leg_raise": "leg_raise",
    "plank_shoulder_tap": "shoulder_tap",
    "pallof_press": "pallof",
    "bear_crawl": "bear_crawl",
    "jump_lunge": "split_squat",
    "sprint_intervals": "run",
    "rowing_machine": "rower",
    "stationary_bike": "bike",
    # Step jack with bent, swinging arms.
    "step_touch": ("step_jack", [{"frames": [0], "angles": {"l_shoulder": 10, "l_elbow": 70, "r_shoulder": 10, "r_elbow": 70}},
                                 {"frames": [1], "angles": {"l_shoulder": 25, "l_elbow": 75, "r_shoulder": 25, "r_elbow": 75}}]),
    "sun_salutation_a": "sun_salutation_a",
    "sun_salutation_b": "sun_salutation_b",
    "crow_pose": "crow",
    "wheel_pose": "wheel",
    "lizard_pose": "lizard",
    "thunderbolt_pose": "vajrasana",
    "reverse_tabletop": "reverse_table",
    "standing_backbend": "standing_backbend",
    # Legs held about 30 degrees off the floor.
    "raised_leg_pose": o("leg_raise", frames=[1], l_hip=30, r_hip=30),
    "belly_breathing": "breath_belly",
    "alternate_nostril_breathing": "breath_nostril",
    "bhramari_breathing": "breath_bhramari",
    "kapalabhati": "kapalabhati",
    "hip_cars": "hip_car",
    # One arm circles; the far arm hangs.
    "shoulder_cars": o("shoulder_car", r_shoulder=-2, r_elbow=0),
    "wrist_rocks": "quad_rock",
    # Starts standing with the arms down, not overhead.
    "roll_down": o("forward_fold", frames=[0], l_shoulder=2, l_elbow=4, r_shoulder=-2, r_elbow=4),
    "couch_stretch": "couch_stretch",
    # Deeper than the side lunge, straight leg further out.
    "cossack_squat": o("lunge_lateral", frames=[1], torso=-14, l_hip=48, l_knee=0, r_hip=98, r_knee=84),
    "inchworm": "inchworm",
    "band_pass_through": "pass_through",
}

# Camera checks. Rep counters are written in Kotlin; yoga holds are driven by research targets.
CAMERA = {
    "squat": {"id": "squat", "kind": "reps", "view": "side"},
    "goblet_squat": {"id": "squat", "kind": "reps", "view": "side"},
    "push_up": {"id": "push_up", "kind": "reps", "view": "side"},
    "knee_push_up": {"id": "push_up", "kind": "reps", "view": "side", "variant": "knee"},
    "incline_push_up": {"id": "push_up", "kind": "reps", "view": "side"},
    "diamond_push_up": {"id": "push_up", "kind": "reps", "view": "side"},
    "lunge": {"id": "lunge", "kind": "reps", "view": "side"},
    "reverse_lunge": {"id": "lunge", "kind": "reps", "view": "side"},
    "split_squat": {"id": "lunge", "kind": "reps", "view": "side"},
    "plank": {"id": "plank", "kind": "hold", "view": "side", "variant": "forearm"},
    "plank_pose": {"id": "plank", "kind": "hold", "view": "side", "variant": "high"},
    "glute_bridge": {"id": "glute_bridge", "kind": "reps", "view": "side"},
    "jumping_jack": {"id": "jumping_jack", "kind": "reps", "view": "front"},
    "low_impact_jack": {"id": "jumping_jack", "kind": "reps", "view": "front", "variant": "arms_only"},
    # Added with the new-coaches pass (docs/missing-workouts.md#camera-candidates).
    "decline_push_up": {"id": "push_up", "kind": "reps", "view": "side"},
    "jump_lunge": {"id": "lunge", "kind": "reps", "view": "side", "variant": "jump"},
    "single_leg_rdl": {"id": "single_leg_rdl", "kind": "reps", "view": "side"},
    "crunch": {"id": "crunch", "kind": "reps", "view": "side"},
    "reverse_crunch": {"id": "reverse_crunch", "kind": "reps", "view": "side"},
    "lying_leg_raise": {"id": "leg_raise", "kind": "reps", "view": "side"},
    "v_up": {"id": "v_up", "kind": "reps", "view": "side"},
    "donkey_kick": {"id": "donkey_kick", "kind": "reps", "view": "side"},
    "front_raise": {"id": "front_raise", "kind": "reps", "view": "side"},
    "sumo_squat": {"id": "sumo_squat", "kind": "reps", "view": "front"},
    "lateral_lunge": {"id": "side_lunge", "kind": "reps", "view": "front"},
    "side_lying_leg_raise": {"id": "side_leg_raise", "kind": "reps", "view": "front"},
}

# Yoga hold targets added after the research pass, in the research file's format. Side view: left_* is
# the side nearer the camera. Checked against the poses' stick figures (CoachPoses tests).
EXTRA_TARGETS = {
    "thunderbolt_pose": {
        "view": "side",
        "joints": [
            {"angle": "left_knee", "target": 30, "tolerance": 30,
             "cueIfLow": "Sit tall on your heels.", "cueIfHigh": "Sit back onto your heels."},
            {"angle": "left_hip", "target": 100, "tolerance": 25,
             "cueIfLow": "Sit up tall.", "cueIfHigh": "Sit back onto your heels."},
            {"angle": "torso_lean", "target": 5, "tolerance": 15,
             "cueIfLow": "Keep your chest lifted.", "cueIfHigh": "Sit up tall."},
        ],
    },
    "reverse_tabletop": {
        "view": "side",
        "joints": [
            {"angle": "left_hip", "target": 175, "tolerance": 15,
             "cueIfLow": "Lift your hips higher.", "cueIfHigh": "Lift your hips higher."},
            {"angle": "left_knee", "target": 90, "tolerance": 20,
             "cueIfLow": "Walk your feet a little further out.", "cueIfHigh": "Bring your feet closer to your hips."},
            {"angle": "left_elbow", "target": 175, "tolerance": 15,
             "cueIfLow": "Straighten your arms.", "cueIfHigh": "Straighten your arms."},
            {"angle": "left_shoulder", "target": 90, "tolerance": 25,
             "cueIfLow": "Place your hands under your shoulders.", "cueIfHigh": "Bring your hands in under your shoulders."},
        ],
    },
    "raised_leg_pose": {
        "view": "side",
        "joints": [
            {"angle": "left_hip", "target": 150, "tolerance": 15,
             "cueIfLow": "Lower your legs a little.", "cueIfHigh": "Lift your legs a little higher."},
            {"angle": "left_knee", "target": 175, "tolerance": 12,
             "cueIfLow": "Straighten your legs.", "cueIfHigh": "Straighten your legs."},
            {"angle": "torso_lean", "target": 90, "tolerance": 20,
             "cueIfLow": "Lie flat on your back.", "cueIfHigh": "Keep your hips on the mat."},
        ],
    },
}


class BuildError(Exception):
    pass


# Live (camera screen and voice) forms of the yoga target cues: 2-4 word imperatives (design B8).
# The full sentence stays for the exercise page and the summary. Hindi for both is in content/hi/cues.json.
CUE_SHORT = {
    'Straighten your left leg.': 'Straighten left leg',
    'Soften your left knee slightly.': 'Soften left knee',
    'Straighten your right leg.': 'Straighten right leg',
    'Soften your right knee slightly.': 'Soften right knee',
    'Stand tall; bring your hips under you.': 'Hips under you',
    'Stand upright.': 'Stand upright',
    'Lift your chest and stand upright.': 'Lift your chest',
    'Straighten your standing leg.': 'Straighten standing leg',
    'Soften your standing knee slightly.': 'Soften standing knee',
    'Lower your foot a little on the leg.': 'Foot a bit lower',
    'Bend your lifted knee more and bring the foot higher.': 'Lifted foot higher',
    'Let the lifted knee drop a bit lower.': 'Drop lifted knee',
    'Open the lifted knee out to the side.': 'Open knee out',
    'Bring your upper body back to center.': 'Back to center',
    'Ease up; your front knee is bending too far.': 'Ease the front knee',
    'Bend your front knee more.': 'Bend front knee more',
    'Straighten your back leg.': 'Straighten back leg',
    'Soften your back knee slightly.': 'Soften back knee',
    'Raise your left arm to shoulder height.': 'Left arm higher',
    'Lower your left arm to shoulder height.': 'Left arm lower',
    'Raise your right arm to shoulder height.': 'Right arm higher',
    'Lower your right arm to shoulder height.': 'Right arm lower',
    'Straighten your left arm.': 'Straighten left arm',
    'Straighten your right arm.': 'Straighten right arm',
    'Keep your upper body upright.': 'Stay upright',
    'Center your upper body between your legs.': 'Center your body',
    'Rise up a little; knees are too bent.': 'Rise up a little',
    'Bend your knees more.': 'Bend knees more',
    'Lift your chest a little.': 'Chest up a little',
    'Send your hips further back.': 'Hips further back',
    'Lean forward a little from the hips.': 'Lean forward slightly',
    'Lift your chest more upright.': 'Chest more upright',
    'Reach your arms higher.': 'Arms higher',
    'Bring your arms beside your ears.': 'Arms by your ears',
    'Straighten your arms.': 'Straighten your arms',
    'Straighten your legs a little more.': 'Straighten legs more',
    'Soften your knees a little.': 'Soften your knees',
    'Walk your feet back a little.': 'Feet back a little',
    'Lift your hips higher.': 'Hips higher',
    'Push the floor away and reach your chest toward your legs.': 'Chest toward legs',
    'Ease off; let your shoulders relax.': 'Relax your shoulders',
    'Keep a tiny bend in the elbows.': 'Soften your elbows',
    'Lift your chest a little higher.': 'Chest a bit higher',
    'Bend your elbows more and lower slightly.': 'Lower slightly',
    'Lift your chest a bit more.': 'Lift chest more',
    'Lower a little; ease the lower back.': 'Ease the lower back',
    'Stretch your legs straight along the mat.': 'Legs long on mat',
    'Bring your hands a little further forward.': 'Hands further forward',
    'Draw your elbows back by your ribs.': 'Elbows by your ribs',
    'Straighten your front leg.': 'Straighten front leg',
    'Soften your front knee slightly.': 'Soften front knee',
    'Tilt your upper body further over the front leg.': 'Lean over front leg',
    'Rise up a little and lengthen your side.': 'Lengthen your side',
    'Reach your top arm further up.': 'Top arm higher',
    'Line your top arm up with your shoulders.': 'Top arm in line',
    'Reach your lower arm toward your leg.': 'Lower arm to leg',
    'Line your lower arm up with your shoulders.': 'Lower arm in line',
    'Straighten your top arm.': 'Straighten top arm',
    'Rise up a little.': 'Rise up a little',
    'Sink your hips lower.': 'Sink hips lower',
    'Open your left elbow a little.': 'Open left elbow',
    'Bend your left elbow to a right angle.': 'Left elbow to 90°',
    'Open your right elbow a little.': 'Open right elbow',
    'Bend your right elbow to a right angle.': 'Right elbow to 90°',
    'Lift your chest upright.': 'Lift chest upright',
    'Sit back onto your heels.': 'Sit on your heels',
    'Sit up tall.': 'Sit up tall',
    'Sit tall on your heels.': 'Sit tall on heels',
    'Keep your chest lifted.': 'Chest lifted',
    'Bring your hands in under your shoulders.': 'Hands in closer',
    'Keep your hips on the mat.': 'Hips on the mat',
    'Walk your feet a little further out.': 'Feet further out',
    'Bring your feet closer to your hips.': 'Feet closer in',
    'Place your hands under your shoulders.': 'Hands under shoulders',
    'Lower your legs a little.': 'Legs a bit lower',
    'Lift your legs a little higher.': 'Legs a bit higher',
    'Straighten your legs.': 'Straighten your legs',
    'Lie flat on your back.': 'Lie flat',
}

SHORT_MAX_WORDS = 4
SHORT_MAX_CHARS = 24


def fail(msg):
    raise BuildError(msg)


def clean_text(s):
    s = (s or "").strip()
    return re.sub(r"\s+", " ", s)


def parse_reps(raw):
    """Research program `reps` string -> (reps, holdSec, holdSecMax, perSide)."""
    s = raw.strip().lower()
    per_side = False
    if s.endswith("each side"):
        per_side = True
        s = s[: -len("each side")].strip()
    m = re.fullmatch(r"(\d+)(?:-(\d+))?s", s)
    if m:
        lo = int(m.group(1))
        hi = int(m.group(2)) if m.group(2) else None
        return None, lo, hi, per_side
    m = re.fullmatch(r"(\d+)(?:-(\d+))?", s)
    if m:
        lo, hi = int(m.group(1)), m.group(2)
        if hi is not None and int(hi) < lo:
            fail(f"bad rep range {raw!r}")
        return (f"{lo}-{hi}" if hi else str(lo)), None, None, per_side
    fail(f"cannot parse reps {raw!r}")


def week_range(day_name):
    m = re.search(r"weeks?\s+(\d+)\s*-\s*(\d+)", day_name.lower())
    return (int(m.group(1)), int(m.group(2))) if m else (None, None)


def glyph_for(eid):
    g = GLYPHS.get(eid)
    if g is None:
        fail(f"no glyph archetype for exercise {eid}")
    if isinstance(g, str):
        return {"archetype": g}
    archetype, overrides = g
    return {"archetype": archetype, "overrides": overrides}


def short_cue(text):
    """The live form of a yoga cue (CUE_SHORT), checked: at most 4 words and 24 characters, no punctuation."""
    long = clean_text(text)
    short = CUE_SHORT.get(long)
    if short is None:
        fail(f"no short (live) form for cue {long!r}: add it to CUE_SHORT")
    if len(short.split()) > SHORT_MAX_WORDS or len(short) > SHORT_MAX_CHARS or re.search(r"[.,;:!?]", short):
        fail(f"short cue {short!r} must be at most {SHORT_MAX_WORDS} words, {SHORT_MAX_CHARS} characters, no punctuation")
    return short


def camera_for(eid, targets):
    if eid in CAMERA:
        spec = dict(CAMERA[eid])
        spec.setdefault("variant", None)
        spec["targets"] = []
        return spec
    t = targets.get(eid)
    if t is None:
        return None
    joints = []
    for j in t["joints"]:
        joints.append({
            "joint": j["angle"],
            "target": j["target"],
            "tolerance": j["tolerance"],
            "cueIfLow": clean_text(j["cueIfLow"]),
            "cueIfHigh": clean_text(j["cueIfHigh"]),
            "cueShortIfLow": short_cue(j["cueIfLow"]),
            "cueShortIfHigh": short_cue(j["cueIfHigh"]),
        })
    return {"id": eid, "kind": "hold", "view": t["view"], "variant": None, "targets": joints}


def hold_usage(programs):
    usage = {}
    for p in programs:
        for d in p["days"]:
            for it in d["items"]:
                if it.get("holdSec") is not None:
                    usage.setdefault(it["exerciseId"], Counter())[it["holdSec"]] += 1
    return usage


def build(research_dir):
    with open(os.path.join(research_dir, "strength-cardio.json"), encoding="utf-8") as f:
        sc = json.load(f)
    with open(os.path.join(research_dir, "yoga-mobility.json"), encoding="utf-8") as f:
        ym = json.load(f)
    targets = dict(ym["notes"]["cameraTargets"])
    for tid, t in EXTRA_TARGETS.items():
        if tid in targets or tid in CAMERA:
            fail(f"camera target for {tid} given twice")
        targets[tid] = t

    # Rename clashing ids per source file before anything else uses them.
    def rename_map(src):
        m = {}
        for e in src["exercises"]:
            new = RENAMES.get((e["category"], e["id"]))
            if new:
                m[e["id"]] = new
        return m

    sc_ren, ym_ren = rename_map(sc), rename_map(ym)

    # Normalise programs first (we need them to infer hold defaults).
    programs = []
    for src, ren in ((sc, sc_ren), (ym, ym_ren)):
        for p in src["programs"]:
            days = []
            for d in p["days"]:
                items = []
                for it in d["items"]:
                    eid = ren.get(it["exerciseId"], it["exerciseId"])
                    reps, hold, hold_max, per_side = None, None, None, False
                    if "reps" in it:
                        reps, hold, hold_max, per_side = parse_reps(it["reps"])
                    if it.get("holdSec") is not None:
                        hold = int(it["holdSec"])
                    items.append({
                        "exerciseId": eid,
                        "sets": int(it["sets"]),
                        "reps": reps,
                        "holdSec": hold,
                        "holdSecMax": hold_max,
                        "perSide": per_side,
                        "restSec": int(it["restSec"]),
                    })
                fw, tw = week_range(d["name"])
                phase = PHASES.get(p["id"], {}).get(len(days))
                if phase:
                    fw, tw = phase
                days.append({"name": clean_text(d["name"]), "fromWeek": fw, "toWeek": tw, "items": items})
            programs.append({
                "id": p["id"],
                "name": clean_text(p["name"]),
                "disciplines": [],
                "level": p["level"],
                "goal": p["goal"],
                "daysPerWeek": int(p["daysPerWeek"]),
                "weeks": int(p["weeks"]),
                "summary": clean_text(p["summary"]),
                "progression": clean_text(p["progression"]),
                "days": days,
            })

    usage = hold_usage(programs)
    per_side_used = {it["exerciseId"] for p in programs for d in p["days"] for it in d["items"] if it["perSide"]}

    exercises = []
    for src, ren in ((sc, sc_ren), (ym, ym_ren)):
        for e in src["exercises"]:
            eid = ren.get(e["id"], e["id"])
            measure = {"reps": "reps", "time": "time"}[e["type"]]
            hold = e.get("defaultHoldSec")
            if measure == "time" and hold is None:
                hold = usage[eid].most_common(1)[0][0] if eid in usage else DEFAULT_HOLD
            if measure == "reps":
                hold = None
            sides = e.get("sides")
            if sides is None:
                sides = eid in STRENGTH_SIDES or eid in per_side_used
            alt = e.get("bodyweightAlternative")
            alt = sc_ren.get(alt, alt) if alt else None
            exercises.append({
                "id": eid,
                "name": NAME_OVERRIDES.get(eid, clean_text(e["name"])),
                "sanskrit": clean_text(e.get("sanskrit")) or None,
                "discipline": e["category"],
                "equipment": list(e["equipment"]),
                "primaryMuscles": list(e["primaryMuscles"]),
                "secondaryMuscles": list(e["secondaryMuscles"]),
                "level": e["level"],
                "measure": measure,
                "defaultHoldSec": hold,
                "sides": bool(sides),
                "steps": [clean_text(x) for x in e["steps"]],
                "cues": [clean_text(x) for x in e["cues"]],
                "mistakes": [clean_text(x) for x in e["commonMistakes"]],
                "modifications": [clean_text(x) for x in e.get("modifications", [])],
                "safety": clean_text(e["safety"]),
                "breath": clean_text(e.get("breath")) or None,
                "alternativeId": alt,
                "glyph": glyph_for(eid),
                "camera": camera_for(eid, targets),
            })

    for e in exercises:
        for field, fixes in TEXT_FIXES.get(e["id"], {}).items():
            for i, text in fixes.items():
                e[field][i] = text

    # Sentence case for every move and plan name, and for the names where the text mentions them.
    renames = []
    for e in exercises:
        new = sentence_case(e["name"])
        if new != e["name"]:
            renames.append((e["name"], new))
            e["name"] = new
    for p in programs:
        new = sentence_case(p["name"])
        if new != p["name"]:
            renames.append((p["name"], new))
            p["name"] = new
    renames.sort(key=lambda r: -len(r[0]))  # "Supported Warrior III" before "Warrior III"
    for e in exercises:
        for field in ("steps", "cues", "mistakes"):
            e[field] = [recase_in_text(x, renames) for x in e[field]]
        e["safety"] = recase_in_text(e["safety"], renames)
        if e.get("breath"):
            e["breath"] = recase_in_text(e["breath"], renames)
    for p in programs:
        p["summary"] = recase_in_text(p["summary"], renames)
        p["progression"] = recase_in_text(p["progression"], renames)
        for d in p["days"]:
            d["name"] = recase_in_text(d["name"], renames)

    by_id = {e["id"]: e for e in exercises}
    # "reps/hold per side" follows the exercise: a one-sided move is always planned per side.
    for p in programs:
        for d in p["days"]:
            for it in d["items"]:
                ex = by_id.get(it["exerciseId"])
                if ex is not None:
                    it["perSide"] = bool(ex["sides"])
    for p in programs:
        counts = Counter(by_id[it["exerciseId"]]["discipline"] for d in p["days"] for it in d["items"] if it["exerciseId"] in by_id)
        p["disciplines"] = [k for k, _ in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))]

    validate(exercises, programs, targets)
    return exercises, programs


def validate(exercises, programs, targets):
    errors = []
    ids = Counter(e["id"] for e in exercises)
    errors += [f"duplicate exercise id {i}" for i, n in ids.items() if n > 1]
    pids = Counter(p["id"] for p in programs)
    errors += [f"duplicate program id {i}" for i, n in pids.items() if n > 1]
    known = set(ids)
    by_id = {e["id"]: e for e in exercises}
    for e in exercises:
        where = f"exercise {e['id']}"
        if not re.fullmatch(r"[a-z0-9_]+", e["id"]):
            errors.append(f"{where}: bad id")
        if e["discipline"] not in DISCIPLINES:
            errors.append(f"{where}: discipline {e['discipline']}")
        if e["level"] not in LEVELS:
            errors.append(f"{where}: level {e['level']}")
        errors += [f"{where}: equipment {x}" for x in e["equipment"] if x not in EQUIPMENT]
        errors += [f"{where}: muscle {x}" for x in e["primaryMuscles"] + e["secondaryMuscles"] if x not in MUSCLES]
        if not e["primaryMuscles"]:
            errors.append(f"{where}: no primary muscles")
        if not e["name"] or not e["steps"] or not e["cues"] or not e["safety"]:
            errors.append(f"{where}: missing text")
        if e["measure"] == "time" and not e["defaultHoldSec"]:
            errors.append(f"{where}: time measure without defaultHoldSec")
        if e["alternativeId"] and e["alternativeId"] not in known:
            errors.append(f"{where}: unknown alternative {e['alternativeId']}")
        g = e["glyph"]
        if g["archetype"] not in ARCHETYPES:
            errors.append(f"{where}: unknown archetype {g['archetype']}")
        for ov in g.get("overrides", []):
            bad = set(ov["angles"]) - OVERRIDE_KEYS
            if bad:
                errors.append(f"{where}: bad override keys {sorted(bad)}")
            # The upper bound depends on the archetype's keyframe count; the Kotlin validator checks it.
            for fr in ov.get("frames", []):
                if not isinstance(fr, int) or fr < 0:
                    errors.append(f"{where}: bad override frame {fr}")
        c = e["camera"]
        if c:
            if c["view"] not in ("side", "front") or c["kind"] not in ("reps", "hold"):
                errors.append(f"{where}: bad camera spec")
            for t in c["targets"]:
                if t["joint"] not in JOINTS:
                    errors.append(f"{where}: camera joint {t['joint']}")
                if not (0 <= t["target"] <= 180) or not (0 < t["tolerance"] <= 90):
                    errors.append(f"{where}: camera target out of range")
    names = Counter(e["name"].strip().lower() for e in exercises)
    errors += [f"exercise name {n!r} used {k} times" for n, k in names.items() if k > 1]
    for tid in targets:
        if tid not in known:
            errors.append(f"camera target for unknown exercise {tid}")
    for p in programs:
        where = f"program {p['id']}"
        if p["level"] not in LEVELS:
            errors.append(f"{where}: level")
        if p["goal"] not in GOALS:
            errors.append(f"{where}: goal {p['goal']}")
        if not (1 <= p["daysPerWeek"] <= 7) or p["weeks"] < 1 or not p["days"]:
            errors.append(f"{where}: bad schedule")
        for d in p["days"]:
            if (d["fromWeek"] is None) != (d["toWeek"] is None):
                errors.append(f"{where}: half week range")
            if d["toWeek"] is not None and not (1 <= d["fromWeek"] <= d["toWeek"] <= p["weeks"]):
                errors.append(f"{where}: week range outside plan")
            if not d["items"]:
                errors.append(f"{where}: empty day {d['name']}")
            for it in d["items"]:
                ex = it["exerciseId"]
                if ex not in known:
                    errors.append(f"{where}: unknown exercise {ex}")
                    continue
                if it["sets"] < 1 or it["restSec"] < 0:
                    errors.append(f"{where}: bad sets/rest for {ex}")
                if (it["reps"] is None) == (it["holdSec"] is None):
                    errors.append(f"{where}: {ex} needs exactly one of reps/holdSec")
                if it["holdSec"] is not None and it["holdSec"] <= 0:
                    errors.append(f"{where}: {ex} hold must be positive")
                if it["holdSecMax"] is not None and (it["holdSec"] is None or it["holdSecMax"] < it["holdSec"]):
                    errors.append(f"{where}: {ex} bad hold range")
                if it["perSide"] != by_id[ex]["sides"]:
                    errors.append(f"{where}: {ex} perSide does not match the exercise's sides")
        for w in range(1, p["weeks"] + 1):
            if not any((d["fromWeek"] is None or d["fromWeek"] <= w) and (d["toWeek"] is None or w <= d["toWeek"]) for d in p["days"]):
                errors.append(f"{where}: no day in week {w}")
    if errors:
        fail("content validation failed:\n  " + "\n  ".join(errors))


def dump(obj):
    return json.dumps(obj, ensure_ascii=False, indent=1) + "\n"


def main(argv):
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--research", default=DEFAULT_RESEARCH)
    ap.add_argument("--out", default=os.path.join(here, "..", "app", "src", "main", "assets", "content"))
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args(argv)
    try:
        exercises, programs = build(args.research)
    except BuildError as e:
        print(e, file=sys.stderr)
        return 1
    files = {
        "exercises.json": dump({"schema": SCHEMA, "exercises": exercises}),
        "programs.json": dump({"schema": SCHEMA, "programs": programs}),
    }
    if args.check:
        stale = []
        for name, text in files.items():
            path = os.path.join(args.out, name)
            if not os.path.exists(path) or open(path, encoding="utf-8").read() != text:
                stale.append(name)
        if stale:
            print("out of date: " + ", ".join(stale), file=sys.stderr)
            return 1
        print("content up to date")
        return 0
    os.makedirs(args.out, exist_ok=True)
    for name, text in files.items():
        with open(os.path.join(args.out, name), "w", encoding="utf-8") as f:
            f.write(text)
    d = Counter(e["discipline"] for e in exercises)
    cam = sum(1 for e in exercises if e["camera"])
    arch = len({e["glyph"]["archetype"] for e in exercises})
    print(f"{len(exercises)} exercises {dict(d)}, {len(programs)} programs, {cam} camera, {arch} archetypes used")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
