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
# Must match app.klabs.kinetry.core.glyph.Archetypes.
ARCHETYPES = {
    "stand", "squat", "hinge", "lunge", "split_squat", "push_up", "plank", "side_plank", "row_bent",
    "overhead_press", "pull_up", "bridge", "crunch", "leg_raise", "jump_jack", "burpee", "run",
    "mountain_climber", "warrior_1", "warrior_2", "tree", "triangle", "down_dog", "cobra", "child",
    "seated_fold", "forward_fold", "chair", "goddess", "cat_cow", "supine_twist", "boat", "bird_dog",
    "pigeon", "lying_stretch", "curl", "lateral_raise", "seated", "prone", "kneeling_lunge",
    "balance_t", "side_bend", "bench_press", "dead_bug", "quad_stretch", "push_up_knees",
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
    # strength: legs
    "squat": "squat",
    "back_squat": o("squat", l_shoulder=40, l_elbow=150, r_shoulder=40, r_elbow=150),
    "front_squat": o("squat", frames=[0], l_shoulder=80, l_elbow=150, r_shoulder=80, r_elbow=150),
    "goblet_squat": o("squat", l_shoulder=40, l_elbow=140, r_shoulder=40, r_elbow=140),
    "split_squat": "split_squat",
    "bulgarian_split_squat": o("split_squat", r_hip=-40, r_knee=100),
    "lunge": "lunge",
    "reverse_lunge": "lunge",
    "walking_lunge": "lunge",
    "step_up": o("lunge", frames=[1], l_hip=80, l_knee=80, r_hip=-5, r_knee=10),
    "wall_sit": "chair",
    "calf_raise": "stand",
    "hip_hinge": "hinge",
    "bodyweight_good_morning": o("hinge", l_shoulder=150, l_elbow=150, r_shoulder=150, r_elbow=150),
    "deadlift": o("hinge", frames=[1], l_knee=45, r_knee=45, l_hip=95, r_hip=95),
    "romanian_deadlift": "hinge",
    "dumbbell_romanian_deadlift": "hinge",
    "kettlebell_swing": "hinge",
    "glute_bridge": "bridge",
    "single_leg_glute_bridge": o("bridge", r_hip=150, r_knee=0),
    "hip_thrust": "bridge",
    # strength: push
    "push_up": "push_up",
    "knee_push_up": "push_up_knees",
    "incline_push_up": "push_up",
    "diamond_push_up": "push_up",
    "pike_push_up": o("down_dog", frames=[1], l_elbow=80, r_elbow=80),
    "bench_dip": o("seated", l_shoulder=-40, l_elbow=0, r_shoulder=-40, r_elbow=0, l_hip=90, r_hip=90, l_knee=90, r_knee=90),
    "bench_press": "bench_press",
    "dumbbell_bench_press": "bench_press",
    "incline_dumbbell_press": "bench_press",
    "overhead_press": "overhead_press",
    "dumbbell_shoulder_press": "overhead_press",
    "lateral_raise": "lateral_raise",
    "triceps_extension": o("curl", l_shoulder=170, r_shoulder=170),
    # strength: pull
    "pull_up": "pull_up",
    "negative_pull_up": "pull_up",
    "chin_up": "pull_up",
    "inverted_row": o("bench_press", torso=-75),
    "barbell_row": "row_bent",
    "dumbbell_row": "row_bent",
    "lat_pulldown": o("pull_up", l_hip=90, r_hip=90, l_knee=90, r_knee=90),
    "seated_cable_row": o("seated", l_shoulder=90, r_shoulder=90, l_hip=90, r_hip=90, l_knee=20, r_knee=20),
    "band_pull_apart": "lateral_raise",
    "dumbbell_curl": "curl",
    "farmer_carry": "stand",
    # strength: core
    "plank": "plank",
    "side_plank": "side_plank",
    "dead_bug": "dead_bug",
    "bird_dog": "bird_dog",
    "hollow_hold": "boat",
    "bicycle_crunch": "crunch",
    "hanging_knee_raise": "leg_raise",
    "superman": "prone",
    # cardio
    "jumping_jack": "jump_jack",
    "low_impact_jack": "jump_jack",
    "high_knees": "run",
    "march_in_place": "run",
    "butt_kicks": "run",
    "mountain_climber": "mountain_climber",
    "burpee": "burpee",
    "step_back_burpee": "burpee",
    "squat_jump": "squat",
    "skater": "lunge",
    "lateral_shuffle": "squat",
    "plank_jack": "plank",
    "jump_rope": "run",
    "shadow_boxing": o("stand", l_shoulder=60, l_elbow=120, r_shoulder=90, r_elbow=10),
    "tuck_jump": "squat",
    "brisk_walk": "run",
    "jog": "run",
    "stair_climb": "lunge",
    # yoga
    "mountain_pose": "stand",
    "tree_pose": "tree",
    "warrior_1": "warrior_1",
    "warrior_2": "warrior_2",
    "warrior_3": "balance_t",
    "chair_pose": "chair",
    "triangle_pose": "triangle",
    "goddess_pose": "goddess",
    "standing_forward_fold": "forward_fold",
    "halfway_lift": o("forward_fold", frames=[1], torso=95, l_hip=95, r_hip=95, l_shoulder=95, r_shoulder=95),
    "low_lunge": "kneeling_lunge",
    "high_lunge": o("lunge", frames=[1], l_shoulder=175, r_shoulder=175),
    "extended_side_angle": o("warrior_2", frames=[1], torso=-55, l_hip=-6, r_hip=125, l_shoulder=165, r_shoulder=65),
    "reverse_warrior": o("warrior_2", frames=[1], torso=25, l_hip=74, r_hip=45, r_shoulder=175, l_shoulder=55),
    "wide_leg_forward_fold": "forward_fold",
    "pyramid_pose": o("forward_fold", frames=[1], l_hip=155, r_hip=105),
    "garland_pose": o("squat", frames=[1], torso=20, l_knee=150, r_knee=150, l_hip=140, r_hip=140),
    "eagle_pose": o("chair", l_shoulder=90, r_shoulder=90, l_elbow=100, r_elbow=100),
    "dancer_pose": "balance_t",
    "half_moon": "balance_t",
    "warrior_3_chair": "balance_t",
    "plank_pose": o("push_up", frames=[1], l_elbow=0, r_elbow=0, torso=78, l_shoulder=78, r_shoulder=78),
    "knees_chest_chin": o("push_up_knees", frames=[1], torso=80),
    "chaturanga": "push_up",
    "upward_dog": "cobra",
    "downward_dog": "down_dog",
    "cobra_pose": "cobra",
    "sphinx_pose": o("cobra", l_elbow=90, r_elbow=90),
    "locust_pose": "prone",
    "bow_pose": o("prone", l_knee=120, r_knee=120, l_shoulder=-30, r_shoulder=-30),
    "child_pose": "child",
    "puppy_pose": o("child", frames=[1], l_hip=90, r_hip=90),
    "dolphin_pose": o("down_dog", l_elbow=90, r_elbow=90),
    "side_plank_pose": "side_plank",
    "camel_pose": ("kneeling_lunge", [
        {"frames": [0], "angles": {"torso": 0, "l_hip": 0, "r_hip": 0, "l_knee": 90, "r_knee": 90, "l_shoulder": 8, "r_shoulder": 8}},
        {"frames": [1], "angles": {"torso": -40, "l_hip": -40, "r_hip": -40, "l_knee": 90, "r_knee": 90, "l_shoulder": -60, "r_shoulder": -60}},
    ]),
    "easy_pose": "seated",
    "staff_pose": o("seated_fold", frames=[0]),
    "seated_forward_fold": "seated_fold",
    "head_to_knee": o("seated_fold", r_hip=60, r_knee=150),
    "bound_angle": "seated",
    "boat_pose": "boat",
    "seated_twist": o("seated", r_hip=100, r_knee=120),
    "pigeon_pose": "pigeon",
    "bridge_pose": "bridge",
    "supine_twist": "supine_twist",
    "happy_baby": o("lying_stretch", l_hip=140, l_knee=100, r_hip=140, r_knee=100),
    "knees_to_chest": o("lying_stretch", l_hip=140, l_knee=130, r_hip=140, r_knee=130),
    "legs_up_wall": o("lying_stretch", l_hip=90, l_knee=0, r_hip=90, r_knee=0),
    "fish_pose": o("lying_stretch", r_hip=0, r_knee=0, l_hip=0, l_knee=0),
    "corpse_pose": o("lying_stretch", r_hip=0, r_knee=0, l_hip=0, l_knee=0),
    # mobility
    "cat_cow": "cat_cow",
    "worlds_greatest_stretch": o("lunge", frames=[1], l_shoulder=170, r_shoulder=80),
    "hip_90_90": o("seated", l_hip=90, l_knee=90, r_hip=-90, r_knee=90),
    "kneeling_hip_flexor": "kneeling_lunge",
    "supine_hamstring_strap": "lying_stretch",
    "standing_quad_stretch": "quad_stretch",
    "calf_stretch_wall": o("lunge", frames=[1], torso=15, l_hip=40, l_knee=40, r_hip=-20, r_knee=0, l_shoulder=95, r_shoulder=95),
    "ankle_circles": "stand",
    "knee_to_wall": o("lunge", frames=[1], l_hip=60, l_knee=110),
    "thread_the_needle": "cat_cow",
    "open_book": "supine_twist",
    "seated_thoracic_extension": "seated",
    "neck_rotation": "seated",
    "neck_side_stretch": "seated",
    "shoulder_rolls": "stand",
    "cross_body_shoulder": o("stand", l_shoulder=90, l_elbow=0, r_shoulder=60, r_elbow=110),
    "doorway_chest_stretch": o("stand", l_shoulder=-60, l_elbow=90),
    "band_pull_apart_flow": "lateral_raise",
    "wall_slides": "overhead_press",
    "figure_four": o("lying_stretch", l_hip=90, l_knee=90, r_hip=110, r_knee=120),
    "frog_stretch": "child",
    "hip_circles": "stand",
    "leg_swings": o("run", l_shoulder=0, r_shoulder=0),
    "chair_spinal_twist": "seated",
    "standing_side_bend": "side_bend",
    "overhead_triceps": o("curl", l_shoulder=170, r_shoulder=170),
    "wrist_stretch": o("stand", l_shoulder=90, l_elbow=0),
    "pelvic_tilts": "bridge",
    "butterfly_stretch": "seated",
    "scapular_cat": "cat_cow",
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
}


class BuildError(Exception):
    pass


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
    targets = ym["notes"]["cameraTargets"]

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
