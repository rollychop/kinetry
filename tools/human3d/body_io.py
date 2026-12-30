"""The common body file both exporters write (.npz, no pickles): rest mesh, rig, weights, posed meshes."""
import json
from dataclasses import dataclass, field

import numpy as np

import poses


@dataclass
class Body:
    source: str
    sex: str
    verts: np.ndarray          # (V, 3) rest, metres
    tris: np.ndarray           # (T, 3)
    corner_uv: np.ndarray      # (T, 3, 2) or empty
    joint_names: list
    parents: np.ndarray        # (J,)
    joints: np.ndarray         # (J, 3) rest joint (head) positions
    tails: np.ndarray          # (J, 3) or empty
    widx: np.ndarray           # (V, K) skinning joint index (deformation joints)
    wval: np.ndarray           # (V, K)
    segs: np.ndarray           # (V,) logical segment of each vertex ("thigh_l", "torso", ...)
    logical: dict              # logical joint -> joint index
    extra: dict = field(default_factory=dict)
    poses: dict = field(default_factory=dict)   # name -> {"lbs": (V,3), "Bm": (V,3,4), "joints": {logical: (3,)}}
    eyes_verts: np.ndarray = None   # optional separate eye mesh (rest)
    eyes_tris: np.ndarray = None


def _jsonable(o):
    if isinstance(o, np.ndarray):
        return o.tolist()
    if isinstance(o, (np.floating, np.integer)):
        return o.item()
    if isinstance(o, dict):
        return {k: _jsonable(v) for k, v in o.items()}
    if isinstance(o, (list, tuple)):
        return [_jsonable(v) for v in o]
    return o


def save(b, path):
    arr = {
        "verts": b.verts, "tris": b.tris, "corner_uv": b.corner_uv, "parents": b.parents, "joints": b.joints,
        "tails": b.tails if b.tails is not None else np.zeros((0, 3)), "widx": b.widx, "wval": b.wval,
        "segs": b.segs.astype("U16"),
        "meta": np.array(json.dumps({"source": b.source, "sex": b.sex, "joint_names": list(b.joint_names),
                                     "logical": b.logical, "extra": _jsonable(b.extra),
                                     "poses": sorted(b.poses)})),
    }
    if b.eyes_verts is not None:
        arr["eyes_verts"] = b.eyes_verts
        arr["eyes_tris"] = b.eyes_tris
    for n, p in b.poses.items():
        arr[f"pose_{n}_lbs"] = p["lbs"].astype(np.float32)
        arr[f"pose_{n}_Bm"] = p["Bm"].astype(np.float32)
        arr[f"pose_{n}_joints"] = np.array([p["joints"][k] for k in poses.NAMES])
        if "eyes" in p:
            arr[f"pose_{n}_eyes"] = p["eyes"].astype(np.float32)
        if "M" in p:
            arr[f"pose_{n}_M"] = p["M"].astype(np.float64)
    np.savez_compressed(path, **arr)


def load(path):
    z = np.load(path, allow_pickle=False)
    meta = json.loads(str(z["meta"]))
    b = Body(source=meta["source"], sex=meta["sex"], verts=z["verts"].astype(np.float64), tris=z["tris"],
             corner_uv=z["corner_uv"], joint_names=meta["joint_names"], parents=z["parents"], joints=z["joints"],
             tails=z["tails"], widx=z["widx"], wval=z["wval"].astype(np.float64), segs=z["segs"],
             logical={k: int(v) for k, v in meta["logical"].items()}, extra=meta["extra"])
    if "eyes_verts" in z:
        b.eyes_verts = z["eyes_verts"]
        b.eyes_tris = z["eyes_tris"]
    for n in meta["poses"]:
        p = {"lbs": z[f"pose_{n}_lbs"].astype(np.float64), "Bm": z[f"pose_{n}_Bm"].astype(np.float64),
             "joints": dict(zip(poses.NAMES, z[f"pose_{n}_joints"]))}
        if f"pose_{n}_eyes" in z:
            p["eyes"] = z[f"pose_{n}_eyes"]
        if f"pose_{n}_M" in z:
            p["M"] = z[f"pose_{n}_M"]
        b.poses[n] = p
    return b
