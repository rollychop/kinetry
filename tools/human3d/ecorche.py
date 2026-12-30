"""Reads the pinned Écorché model (model/ecorche.glb, CC BY-SA 4.0, github.com/Charleeh/ecorche) for anatomy.py.

The file is glTF 2.0 binary with KHR_mesh_quantization: one node per structure under a root scaled by 0.0001 (int16
positions in units of 0.1 mm), int8 normalised normals, u8 RGBA vertex colours (tissue tint and baked AO), u16
indices. Frame: metres, +Y up, the figure faces +Z, soles on y = 0 (the same frame as rigmath; the figure's left is
+X). Numpy only. This module is ours (the repository has no licence of its own yet); the data it reads stays CC BY-SA 4.0.
"""
import json
import struct

import numpy as np

COMPONENT = {5120: np.int8, 5121: np.uint8, 5122: np.int16, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}
WIDTH = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}


def _accessor(j, blob, i):
    a = j["accessors"][i]
    v = j["bufferViews"][a["bufferView"]]
    dt = np.dtype(COMPONENT[a["componentType"]]).newbyteorder("<")
    w = WIDTH[a["type"]]
    n = a["count"]
    stride = v.get("byteStride", dt.itemsize * w)
    off = v.get("byteOffset", 0) + a.get("byteOffset", 0)
    raw = np.frombuffer(blob, np.uint8, count=stride * (n - 1) + dt.itemsize * w, offset=off)
    out = np.lib.stride_tricks.as_strided(raw, shape=(n, stride), strides=(stride, 1))[:, :dt.itemsize * w]
    arr = np.ascontiguousarray(out).view(dt).reshape(n, w)
    if a.get("normalized"):
        if dt == np.int8:
            arr = np.maximum(arr.astype(np.float64) / 127.0, -1.0)
        elif dt == np.uint8:
            arr = arr.astype(np.float64) / 255.0
        elif dt == np.int16:
            arr = np.maximum(arr.astype(np.float64) / 32767.0, -1.0)
        elif dt == np.uint16:
            arr = arr.astype(np.float64) / 65535.0
    return arr if w > 1 else arr[:, 0]


def _matrix(node):
    if "matrix" in node:
        return np.array(node["matrix"], float).reshape(4, 4).T
    M = np.eye(4)
    if "scale" in node:
        M = np.diag(list(node["scale"]) + [1.0]) @ M
    if "rotation" in node:
        x, y, z, w = node["rotation"]
        R = np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
                      [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
                      [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]])
        R4 = np.eye(4)
        R4[:3, :3] = R
        M = R4 @ M
    if "translation" in node:
        T = np.eye(4)
        T[:3, 3] = node["translation"]
        M = T @ M
    return M


def read(path):
    """Returns (asset copyright line, [structure dict]) with name, layer, side, source, group, tissue, and the
    mesh in metres: verts (V, 3) float64, normals (V, 3), colour (V, 4) in 0..1, tris (T, 3) int64."""
    d = open(path, "rb").read()
    magic, ver, total = struct.unpack_from("<4sII", d, 0)
    if magic != b"glTF" or ver != 2 or total != len(d):
        raise ValueError("not a glTF 2.0 binary")
    jl, jt = struct.unpack_from("<I4s", d, 12)
    if jt != b"JSON":
        raise ValueError("glb: first chunk is not JSON")
    j = json.loads(d[20:20 + jl])
    o = 20 + jl
    bl, bt = struct.unpack_from("<I4s", d, o)
    if bt != b"BIN\x00":
        raise ValueError("glb: no BIN chunk")
    blob = d[o + 8:o + 8 + bl]
    nodes = j["nodes"]
    world = [None] * len(nodes)

    def walk(i, parent):
        world[i] = parent @ _matrix(nodes[i])
        for c in nodes[i].get("children", []):
            walk(c, world[i])

    for r in j["scenes"][j.get("scene", 0)]["nodes"]:
        walk(r, np.eye(4))
    out = []
    for i, n in enumerate(nodes):
        if "mesh" not in n:
            continue
        if world[i] is None:
            raise ValueError(f"glb: node {n.get('name')} is not in the scene")
        prims = j["meshes"][n["mesh"]]["primitives"]
        if len(prims) != 1 or prims[0].get("mode", 4) != 4:
            raise ValueError(f"glb: {n.get('name')}: expected one triangle primitive")
        p = prims[0]
        A = p["attributes"]
        W = world[i]
        v = _accessor(j, blob, A["POSITION"]).astype(np.float64) @ W[:3, :3].T + W[:3, 3]
        nr = _accessor(j, blob, A["NORMAL"]).astype(np.float64) @ np.linalg.inv(W[:3, :3])
        nr /= np.maximum(np.linalg.norm(nr, axis=1, keepdims=True), 1e-12)
        col = _accessor(j, blob, A["COLOR_0"]) if "COLOR_0" in A else np.ones((len(v), 4))
        if col.shape[1] == 3:
            col = np.concatenate([col, np.ones((len(v), 1))], 1)
        tri = _accessor(j, blob, p["indices"]).astype(np.int64).reshape(-1, 3)
        ex = n.get("extras", {})
        out.append({"name": ex.get("name", n.get("name")), "layer": ex.get("layer"), "side": ex.get("side"),
                    "source": ex.get("source"), "group": ex.get("group"), "tissue": ex.get("tissue"),
                    "verts": v, "normals": nr, "colour": np.asarray(col, float), "tris": tri})
    return j["asset"].get("copyright", ""), out
