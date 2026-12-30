"""The .kmus muscles format (little-endian): the anatomy layer of one body LOD, bound to that LOD's skin.
Written by anatomy.py, read by the app's KMuscles.kt and the tests. The data in a .kmus is adapted from Écorché
(CC BY-SA 4.0); this format description and code are ours
(the repository has no licence of its own yet).

Layout (version 1)
  header  'KMUS' u16 version=1 u16 flags=0 | u32 V | u32 I | u16 groups | u16 bones | u32 skin_V
          | u8 skin_sha256[32] (SHA-256 of the body .kmesh it is bound to) | f32 bbox_min[3] f32 bbox_max[3]
  vertex  i16 pos[3] (rest/bind space, quantised in the bbox) | i8 normal oct[2] | u8 joint[4] | u8 weight[4]
          (sum 255) | u16 anchor[3] (skin vertices) | u8 bary[2] (the third is 255 - both) | u8 transfer
          | u8 depth (bind-pose depth under the anchor, 0.25 mm units) | u8 group | u8 flags (bits 0-1 side 0 mid,
          1 left, 2 right; bit 2 bone; bit 3 fill; bits 4-5 layer 0..3 = structures over it in the source, which the
          renderer pushes back along the view ray; bits 6-7 zero) | u8 srgb[3]
  index   u16 * I (triangles)
  groups  per group: u8 len, key utf-8 | u8 kind ('m' muscle, 'b' bone, 'f' fill)
  trailer 'KEND'
Runtime (anatomy.runtime_muscles, MuscleDeformer.kt):
  posed = LBS(pos, joint, weight) + transfer/255 * sum_i bary_i * (skin_final[anchor_i] - skin_lbs[anchor_i])
  then the skin guard: with n the outward normal of the posed anchor triangle and o the anchor point on it,
  posed -= transfer/255 * max(0, (posed - o).n + max(GUARD, KEEP * depth)) * n
  normal = normalize(LBS rotation * normal)
where skin_lbs is the body's LBS with its own u8 weights and skin_final the full runtime (correctives, contact).
"""
import struct

import numpy as np

import kmesh

MAGIC = b"KMUS"
END = b"KEND"
VERSION = 1
VDT = np.dtype([("p", "<i2", 3), ("n", "i1", 2), ("j", "u1", 4), ("w", "u1", 4), ("a", "<u2", 3), ("b", "u1", 2),
                ("t", "u1"), ("d", "u1"), ("g", "u1"), ("f", "u1"), ("c", "u1", 3)])


def write(path, m, keys, kinds, skin_sha256, skin_v, bones):
    V = len(m["verts"])
    if V >= 65536:
        raise ValueError("too many vertices")
    lo, hi = m["verts"].min(0), m["verts"].max(0)
    q = np.round((m["verts"] - lo) / (hi - lo) * 65535 - 32768).astype(np.int16)
    vb = np.zeros(V, VDT)
    vb["p"], vb["n"], vb["j"], vb["w"] = q, kmesh.oct_encode(m["normals"]), m["joints"], m["weights"]
    vb["a"], vb["b"], vb["t"], vb["d"] = m["anchor"], m["bary"], m["transfer"], m["depth"]
    vb["g"], vb["f"], vb["c"] = m["group"], m["flags"], m["colour"]
    sha = bytes.fromhex(skin_sha256)
    b = bytearray(MAGIC + struct.pack("<HHIIHHI", VERSION, 0, V, m["tris"].size, len(keys), bones, skin_v))
    b += sha + struct.pack("<6f", *lo, *hi)
    b += vb.tobytes()
    b += m["tris"].astype("<u2").tobytes()
    for k in keys:
        t = k.encode()
        b += struct.pack("<B", len(t)) + t + kinds[k].encode()
    b += END
    with open(path, "wb") as f:
        f.write(bytes(b))
    return len(b)


def read(path):
    d = open(path, "rb").read()
    if d[:4] != MAGIC or d[-4:] != END:
        raise ValueError("not a kmus")
    ver, flags, V, I, ng, nb, sv = struct.unpack_from("<HHIIHHI", d, 4)
    if ver != VERSION or flags != 0:
        raise ValueError(f"kmus version {ver} flags {flags}")
    o = 4 + struct.calcsize("<HHIIHHI")
    sha = d[o:o + 32].hex()
    o += 32
    lo = np.array(struct.unpack_from("<3f", d, o))
    hi = np.array(struct.unpack_from("<3f", d, o + 12))
    o += 24
    vb = np.frombuffer(d, VDT, V, o)
    o += vb.nbytes
    tris = np.frombuffer(d, "<u2", I, o).reshape(-1, 3)
    o += 2 * I
    keys, kinds = [], {}
    for _ in range(ng):
        n = d[o]
        k = d[o + 1:o + 1 + n].decode()
        kinds[k] = chr(d[o + 1 + n])
        keys.append(k)
        o += 2 + n
    if d[o:o + 4] != END or o + 4 != len(d):
        raise ValueError("kmus: bad trailer")
    pos = (vb["p"].astype(np.float64) + 32768) / 65535 * (hi - lo) + lo
    return {"verts": pos, "normals": kmesh.oct_decode(vb["n"]), "joints": vb["j"], "weights": vb["w"],
            "anchor": vb["a"], "bary": vb["b"], "transfer": vb["t"], "depth": vb["d"], "group": vb["g"], "flags": vb["f"],
            "colour": vb["c"], "tris": tris, "keys": keys, "kinds": kinds, "skin_sha256": sha, "skin_v": sv,
            "bones": nb}
