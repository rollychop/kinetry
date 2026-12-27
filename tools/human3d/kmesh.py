"""The .kmesh body format (little-endian), written by pack.py and read by the app's parser (M1) and by tests.

Layout
  header   'KMSH' u16 version=1 u16 flags | u32 V | u32 I (index count) | u16 bones | u16 correctives
           f32 bbox_min[3] f32 bbox_max[3]
  vertex   i16 pos[3] (quantised in the bbox) | i8 normal oct[2] | u16 uv[2] (unorm) | u8 joint[4] | u8 weight[4]
           (weights sum to exactly 255)
  index    u16 * I (triangles)
  bones    per bone: u8 name_len, name utf-8 | i16 parent | i16 control | i16 twist_driver | f32 twist_fraction
           | f32 bind_pos[3]
  correct. per shape: u8 name_len, name | u8 driver_len, driver (logical joint, e.g. "knee_l") | u8 kind (0 = swing
           angle of the segment from its rest direction) | f32 angle_lo, angle_key, angle_hi (radians; weight ramps
           lo -> key -> hi, 0 outside) | f32 scale (metres per unit) | u32 n | u16 vertex[n] (ascending)
           | i16 delta[n][3] (bind space, * scale) | i8 normal_oct[n][2] (bind-space normal of the corrected mesh)
  trailer  'KEND'
"""
import struct

import numpy as np

MAGIC = b"KMSH"
END = b"KEND"
VERSION = 1


def oct_encode(n):
    n = n / np.maximum(np.abs(n).sum(axis=1, keepdims=True), 1e-12)
    x, y, z = n[:, 0], n[:, 1], n[:, 2]
    ox = np.where(z >= 0, x, (1 - np.abs(y)) * np.sign(x + (x == 0)))
    oy = np.where(z >= 0, y, (1 - np.abs(x)) * np.sign(y + (y == 0)))
    return np.clip(np.round(np.stack([ox, oy], 1) * 127), -127, 127).astype(np.int8)


def oct_decode(e):
    f = e.astype(np.float64) / 127
    x, y = f[:, 0], f[:, 1]
    z = 1 - np.abs(x) - np.abs(y)
    t = np.clip(-z, 0, None)
    x = x - np.sign(x + (x == 0)) * t
    y = y - np.sign(y + (y == 0)) * t
    v = np.stack([x, y, z], 1)
    return v / np.linalg.norm(v, axis=1, keepdims=True)


def quant_weights(idx, val):
    """Top-4 influences, u8 weights summing to exactly 255 (largest remainder)."""
    q = np.floor(val * 255).astype(np.int64)
    rem = 255 - q.sum(axis=1)
    frac = val * 255 - q
    order = np.argsort(-frac, axis=1)
    for k in range(4):
        add = rem > k
        q[np.arange(len(q))[add], order[add, k]] += 1
    return idx.astype(np.uint8), q.astype(np.uint8)


def _s(b, text):
    t = text.encode()
    b += struct.pack("<B", len(t)) + t


def write(path, verts, normals, uv, jidx, jw, tris, bones, correctives):
    V = len(verts)
    assert V < 65536 and len(bones) < 256
    lo, hi = verts.min(0), verts.max(0)
    q = np.round((verts - lo) / (hi - lo) * 65535 - 32768).astype(np.int16)
    nq = oct_encode(normals)
    uq = np.round(np.clip(uv, 0, 1) * 65535).astype(np.uint16)
    b = bytearray()
    b += MAGIC + struct.pack("<HHIIHH", VERSION, 0, V, tris.size, len(bones), len(correctives))
    b += struct.pack("<6f", *lo, *hi)
    vb = np.zeros(V, dtype=[("p", "<i2", 3), ("n", "i1", 2), ("t", "<u2", 2), ("j", "u1", 4), ("w", "u1", 4)])
    vb["p"], vb["n"], vb["t"], vb["j"], vb["w"] = q, nq, uq, jidx, jw
    b += vb.tobytes()
    b += tris.astype("<u2").tobytes()
    for bn in bones:
        _s(b, bn["name"])
        b += struct.pack("<hhhf3f", bn["parent"], bn["control"], bn["twist_driver"], bn["twist_fraction"],
                         *bn["bind"])
    for c in correctives:
        _s(b, c["name"])
        _s(b, c["driver"])
        b += struct.pack("<B4f", 0, c["lo"], c["key"], c["hi"], c["scale"])
        n = len(c["verts"])
        b += struct.pack("<I", n)
        b += np.asarray(c["verts"], "<u2").tobytes()
        b += np.asarray(c["delta"], "<i2").tobytes()
        b += np.asarray(c["normal"], "i1").tobytes()
    b += END
    with open(path, "wb") as f:
        f.write(bytes(b))
    return len(b)


def read(path):
    d = open(path, "rb").read()
    assert d[:4] == MAGIC and d[-4:] == END
    ver, flags, V, I, nb, nc = struct.unpack_from("<HHIIHH", d, 4)
    o = 4 + struct.calcsize("<HHIIHH")
    lo = np.array(struct.unpack_from("<3f", d, o))
    hi = np.array(struct.unpack_from("<3f", d, o + 12))
    o += 24
    vb = np.frombuffer(d, dtype=[("p", "<i2", 3), ("n", "i1", 2), ("t", "<u2", 2), ("j", "u1", 4), ("w", "u1", 4)],
                       count=V, offset=o)
    o += vb.nbytes
    tris = np.frombuffer(d, "<u2", I, o).reshape(-1, 3)
    o += 2 * I

    def s():
        nonlocal o
        n = d[o]
        t = d[o + 1:o + 1 + n].decode()
        o += 1 + n
        return t

    bones = []
    for _ in range(nb):
        name = s()
        p, c, td, tf, x, y, z = struct.unpack_from("<hhhf3f", d, o)
        o += struct.calcsize("<hhhf3f")
        bones.append({"name": name, "parent": p, "control": c, "twist_driver": td, "twist_fraction": tf,
                      "bind": [x, y, z]})
    cors = []
    for _ in range(nc):
        name, drv = s(), s()
        kind, lo_a, key, hi_a, scale = struct.unpack_from("<B4f", d, o)
        o += struct.calcsize("<B4f")
        n = struct.unpack_from("<I", d, o)[0]
        o += 4
        vi = np.frombuffer(d, "<u2", n, o)
        o += 2 * n
        dl = np.frombuffer(d, "<i2", 3 * n, o).reshape(-1, 3)
        o += 6 * n
        nm = np.frombuffer(d, "i1", 2 * n, o).reshape(-1, 2)
        o += 2 * n
        cors.append({"name": name, "driver": drv, "kind": kind, "lo": lo_a, "key": key, "hi": hi_a, "scale": scale,
                     "verts": vi, "delta": dl, "normal": nm})
    assert d[o:o + 4] == END, "trailing bytes"
    pos = (vb["p"].astype(np.float64) + 32768) / 65535 * (hi - lo) + lo
    return {"version": ver, "verts": pos, "normals": oct_decode(vb["n"]), "uv": vb["t"] / 65535.0,
            "joints": vb["j"], "weights": vb["w"], "tris": tris, "bones": bones, "correctives": cors}
