"""Model-agnostic pose keys on a logical skeleton (R1 corrective keys + the R13 metric poses + look-sheet poses).

A body exporter passes the rest positions of the logical joints (frame of rigmath: +Y up, faces +Z, left is +X)
and gets {logical joint: 3x3 global rotation of the segment distal to that joint}. Joints it doesn't name inherit
their parent's rotation. Angles are anatomical: measured from the straight limb / the arm at the side, not from
the model's own rest pose, so both bodies are posed the same way although their rest poses differ.
"""
import numpy as np

from rigmath import rodrigues, swing

LOGICAL = [
    ("pelvis", None), ("spine1", "pelvis"), ("spine2", "spine1"), ("spine3", "spine2"), ("neck", "spine3"),
    ("head", "neck"),
    ("clav_l", "spine3"), ("arm_l", "clav_l"), ("elbow_l", "arm_l"), ("wrist_l", "elbow_l"),
    ("clav_r", "spine3"), ("arm_r", "clav_r"), ("elbow_r", "arm_r"), ("wrist_r", "elbow_r"),
    ("hip_l", "pelvis"), ("knee_l", "hip_l"), ("ankle_l", "knee_l"), ("toe_l", "ankle_l"),
    ("hip_r", "pelvis"), ("knee_r", "hip_r"), ("ankle_r", "knee_r"), ("toe_r", "ankle_r"),
]
NAMES = [n for n, _ in LOGICAL]

X = np.array([1.0, 0, 0])
Y = np.array([0, 1.0, 0])
Z = np.array([0, 0, 1.0])
DOWN = -Y

# R1: the ten corrective keys (both sides at once; the deltas are local to each joint).
CORRECTIVE_KEYS = ["knee90", "knee145", "hipflex90", "hipflex125", "hipabd45", "elbow90", "elbow145",
                   "shabd90", "shabd170", "shflex170"]
# R13 metric poses that are not keys, and look-sheet poses.
METRIC_POSES = ["pron90", "squat", "armsdown", "knee0", "elbow0"]
ALL_POSES = CORRECTIVE_KEYS + METRIC_POSES


def _dir(rest, a, b):
    d = rest[b] - rest[a]
    return d / np.linalg.norm(d)


def _side(s):
    return 1.0 if s == "l" else -1.0


def pose(name, rest):
    """rest: {logical name: (3,) position}. Returns {logical name: 3x3 global rotation}."""
    G = {}
    deg = np.pi / 180
    for s in ("l", "r"):
        sg = _side(s)
        thigh = _dir(rest, f"hip_{s}", f"knee_{s}")
        shin = _dir(rest, f"knee_{s}", f"ankle_{s}")
        upper = _dir(rest, f"arm_{s}", f"elbow_{s}")
        fore = _dir(rest, f"elbow_{s}", f"wrist_{s}")
        if name in ("knee90", "knee145"):
            th = (90 if name == "knee90" else 145) * deg
            # straighten the thigh to vertical, then bend the shin back (+ about +X moves 'down' toward -Z)
            G[f"hip_{s}"] = swing(thigh, DOWN)
            G[f"knee_{s}"] = swing(shin, rodrigues(X, th) @ DOWN)
        elif name == "knee0":
            G[f"hip_{s}"] = swing(thigh, DOWN)
            G[f"knee_{s}"] = swing(shin, DOWN)
        elif name == "elbow0":
            G[f"elbow_{s}"] = swing(fore, upper)
        elif name in ("hipflex90", "hipflex125"):
            th = (90 if name == "hipflex90" else 125) * deg
            G[f"hip_{s}"] = swing(thigh, rodrigues(X, -th) @ DOWN)
        elif name == "hipabd45":
            th = 45 * deg
            G[f"hip_{s}"] = swing(thigh, np.array([sg * np.sin(th), -np.cos(th), 0]))
        elif name in ("elbow90", "elbow145"):
            th = (90 if name == "elbow90" else 145) * deg
            axis = np.cross(upper, Z)
            G[f"elbow_{s}"] = swing(fore, rodrigues(axis, th) @ upper)
        elif name in ("shabd90", "shabd170", "armsdown"):
            th = {"shabd90": 90, "shabd170": 170, "armsdown": 4}[name] * deg
            target = np.array([sg * np.sin(th), -np.cos(th), 0])
            G[f"arm_{s}"] = swing(upper, target)
            # keep the forearm in line with the upper arm
            G[f"elbow_{s}"] = swing(fore, target)
        elif name == "shflex170":
            th = 170 * deg
            target = rodrigues(X, -th) @ DOWN
            G[f"arm_{s}"] = swing(upper, target)
            G[f"elbow_{s}"] = swing(fore, target)
        elif name == "pron90":
            G[f"wrist_{s}"] = rodrigues(fore, sg * 90 * deg)
        elif name == "squat":
            # Squat bottom: thigh 10 deg below parallel (knee above hip), shin 35 deg forward, toe-out 15 deg,
            # torso lean 40 deg spread pelvis/spine/chest, head level, arms forward.
            yaw = rodrigues(Y, sg * 15 * deg)
            th_t = yaw @ (rodrigues(X, -100 * deg) @ DOWN)
            sh_t = yaw @ np.array([0, -np.cos(35 * deg), -np.sin(35 * deg)])
            G[f"hip_{s}"] = swing(thigh, th_t)
            G[f"knee_{s}"] = swing(shin, sh_t)
            G[f"ankle_{s}"] = yaw
            G[f"arm_{s}"] = swing(upper, Z)
            G[f"elbow_{s}"] = swing(fore, Z)
        elif name != "rest":
            raise KeyError(name)
    if name == "squat":
        G["pelvis"] = rodrigues(X, 20 * deg)
        G["spine1"] = rodrigues(X, 32 * deg)
        G["spine2"] = rodrigues(X, 40 * deg)
        G["spine3"] = rodrigues(X, 40 * deg)
        G["neck"] = rodrigues(X, 15 * deg)
        G["head"] = np.eye(3)
    return G


def section_specs():
    """R13 cross-sections: (metric id, pose, rest pose for the ratio, joint, parent joint, child joint, segments)."""
    out = []
    for s in ("l", "r"):
        out.append((f"knee145_{s}", "knee145", "knee0", f"knee_{s}", f"hip_{s}", f"ankle_{s}", ("thigh", "shin")))
        out.append((f"elbow145_{s}", "elbow145", "elbow0", f"elbow_{s}", f"arm_{s}", f"wrist_{s}", ("upperarm", "forearm")))
        out.append((f"pron90_{s}", "pron90", "rest", f"wrist_{s}", f"elbow_{s}", f"wrist_{s}", ("forearm", "hand")))
    return out
