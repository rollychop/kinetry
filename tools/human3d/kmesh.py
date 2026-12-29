"""The .kmesh body format (little-endian), written by pack.py and read by the app's parser (M1) and by tests.

Layout (version 3; v2 = human3d-v1, see the end of this note)
  header   'KMSH' u16 version=3 u16 flags | u32 V | u32 I (index count) | u16 bones | u16 correctives
           f32 bbox_min[3] f32 bbox_max[3]
  vertex   i16 pos[3] (quantised in the bbox) | i8 normal oct[2] | u16 uv[2] (unorm) | u8 joint[4] | u8 weight[4]
           (weights sum to exactly 255)
  index    u16 * I (triangles)
  segments u8 * V: contact segment of each vertex (SEGMENTS index; 0 = none: head, hands, feet)
  cweight  u8 * V: contact weight / 255 (correctives.contact_weight: 0 on a seam between two contact segments,
           255 from 1.5 cm away; the lower torso also fades out to the side of the hips); the contact step's push
           is scaled by it
  bones    per bone: u8 name_len, name utf-8 | i16 parent | i16 control | i16 twist_driver | f32 twist_fraction
           | f32 bind_pos[3]
  logical  u8 n | per joint: u8 name_len, name (correctives.py / poses.NAMES, e.g. "knee_l") | i16 bone. The joint's
           posed position is that bone's matrix applied to its bind_pos.
  contact  u8 n | f32 value[n] in CONTACT_FIELDS order (the runtime contact step, correctives.runtime_contact;
           v3 adds smooth_rounds and smooth_lambda: the first pass's push is smoothed over the mesh's edges on the
           contact-segment vertices that many rounds, then the step runs once more from the smoothed result)
  correct. per shape: u8 name_len, name | u8 driver_len, driver (e.g. "knee_l") | u8 kind | i16 frame_a, frame_b
           (bones; the delta is in their half-way frame: R_mid = slerp(R_a, R_b, 0.5), posed += w * R_mid * delta)
           | f32 scale (metres per unit) |
           kind 0 (hinge): f32 lo, key, hi (bend angle in radians, 0 = straight; weight ramps lo -> key -> hi)
                           u8 hold (1: the weight stays 1 beyond key, hi unused)
           kind 1 (swing): f32 sigma | u8 n | f32 sample[n][3] (child segment direction in the parent frame,
                           correctives.frame) | f32 coef[n]; weight = clamp(sum coef_i exp(-(angle(d, s_i)/sigma)^2),
                           0, 1)
           | u32 n | u16 vertex[n] (ascending) | i16 delta[n][3] (* scale) | i8 normal_oct[n][2] (normal of the
           rest mesh + delta; M1 decides the blend)
  trailer  'KEND'
After skinning and the shapes, the app runs the contact step (correctives.runtime_contact) on the contact segments.
"""
import struct

import numpy as np

MAGIC = b"KMSH"
END = b"KEND"
VERSION = 3
READ_VERSIONS = (2, 3)
SEGMENTS = ["", "torso", "thigh_l", "thigh_r", "shin_l", "shin_r", "upperarm_l", "upperarm_r", "forearm_l",
            "forearm_r"]
CONTACT_FIELDS = ["soft", "margin", "arm_plane", "hip_torso_radius", "hinge_in0", "hinge_in1", "hinge_fade0_deg",
                  "hinge_fade1_deg", "armpit_fade0_deg", "armpit_fade1_deg", "armpit_along0", "armpit_along1",
                  "armpit_along2", "armpit_along3", "armpit_across0", "armpit_across1", "hip_mid0", "hip_mid1",
                  "hip_fade", "seam0", "seam1", "lateral0", "lateral1", "arm_radius_l", "arm_radius_r",
                  "smooth_rounds", "smooth_lambda"]
CONTACT_FIELDS_V2 = CONTACT_FIELDS[:25]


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


def write(path, verts, normals, uv, jidx, jw, tris, bones, correctives, segs, logical, contact, seam):
    V = len(verts)
    if not (V < 65536 and len(bones) < 256):
        raise ValueError("too many vertices or bones")
    if any(c["kind"] not in (0, 2) for c in correctives):
        raise ValueError("v3 writes hinge (0) and normalised swing (2) shapes only")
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
    b += np.asarray(segs, np.uint8).tobytes()
    b += np.round(np.clip(seam, 0, 1) * 255).astype(np.uint8).tobytes()
    for bn in bones:
        _s(b, bn["name"])
        b += struct.pack("<hhhf3f", bn["parent"], bn["control"], bn["twist_driver"], bn["twist_fraction"],
                         *bn["bind"])
    b += struct.pack("<B", len(logical))
    for name, bone in logical:
        _s(b, name)
        b += struct.pack("<h", bone)
    b += struct.pack("<B", len(CONTACT_FIELDS))
    b += struct.pack(f"<{len(CONTACT_FIELDS)}f", *[contact[k] for k in CONTACT_FIELDS])
    for c in correctives:
        _s(b, c["name"])
        _s(b, c["driver"])
        b += struct.pack("<Bhhf", c["kind"], c["frame"][0], c["frame"][1], c["scale"])
        if c["kind"] == 0:
            b += struct.pack("<3fB", c["lo"], c["key"], c["hi"], int(c["hold"]))
        else:
            S, A = np.asarray(c["samples"], "<f4"), np.asarray(c["coef"], "<f4")
            b += struct.pack("<fB", c["sigma"], len(S)) + S.tobytes() + A.tobytes()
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
    if d[:4] != MAGIC or d[-4:] != END:
        raise ValueError("not a kmesh")
    ver, flags, V, I, nb, nc = struct.unpack_from("<HHIIHH", d, 4)
    if ver not in READ_VERSIONS:
        raise ValueError(f"kmesh version {ver}")
    if flags != 0:
        raise ValueError(f"kmesh flags {flags}")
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

    segs = np.frombuffer(d, np.uint8, V, o)
    o += V
    seam = np.frombuffer(d, np.uint8, V, o)
    o += V
    bones = []
    for _ in range(nb):
        name = s()
        p, c, td, tf, x, y, z = struct.unpack_from("<hhhf3f", d, o)
        o += struct.calcsize("<hhhf3f")
        bones.append({"name": name, "parent": p, "control": c, "twist_driver": td, "twist_fraction": tf,
                      "bind": [x, y, z]})
    logical = []
    o_n = d[o]
    o += 1
    for _ in range(o_n):
        name = s()
        logical.append((name, struct.unpack_from("<h", d, o)[0]))
        o += 2
    nf = d[o]
    o += 1
    if nf != (len(CONTACT_FIELDS) if ver == 3 else len(CONTACT_FIELDS_V2)):
        raise ValueError(f"kmesh v{ver}: {nf} contact fields")
    contact = dict(zip(CONTACT_FIELDS, struct.unpack_from(f"<{nf}f", d, o)))
    if ver == 2:
        contact.update(smooth_rounds=0.0, smooth_lambda=0.0)
    o += 4 * nf
    cors = []
    for _ in range(nc):
        name, drv = s(), s()
        kind, fa, fb, scale = struct.unpack_from("<Bhhf", d, o)
        o += struct.calcsize("<Bhhf")
        c = {"name": name, "driver": drv, "kind": kind, "frame": (fa, fb), "scale": scale}
        if kind == 0:
            lo_a, key, hi_a, hold = struct.unpack_from("<3fB", d, o)
            o += struct.calcsize("<3fB")
            c.update(lo=lo_a, key=key, hi=hi_a, hold=bool(hold))
        elif kind == (1 if ver == 2 else 2):
            sigma, ns = struct.unpack_from("<fB", d, o)
            o += 5
            c["sigma"] = sigma
            c["samples"] = np.frombuffer(d, "<f4", 3 * ns, o).reshape(-1, 3).astype(np.float64)
            o += 12 * ns
            c["coef"] = np.frombuffer(d, "<f4", ns, o).astype(np.float64)
            o += 4 * ns
        else:
            raise ValueError(f"kmesh v{ver}: corrective kind {kind}")
        n = struct.unpack_from("<I", d, o)[0]
        o += 4
        c["verts"] = np.frombuffer(d, "<u2", n, o)
        o += 2 * n
        c["delta"] = np.frombuffer(d, "<i2", 3 * n, o).reshape(-1, 3)
        o += 6 * n
        c["normal"] = np.frombuffer(d, "i1", 2 * n, o).reshape(-1, 2)
        o += 2 * n
        cors.append(c)
    if d[o:o + 4] != END or o + 4 != len(d):
        raise ValueError("kmesh: bad trailer or trailing bytes")
    pos = (vb["p"].astype(np.float64) + 32768) / 65535 * (hi - lo) + lo
    return {"version": ver, "verts": pos, "normals": oct_decode(vb["n"]), "uv": vb["t"] / 65535.0,
            "joints": vb["j"], "weights": vb["w"], "tris": tris, "bones": bones, "correctives": cors,
            "segs": segs, "cweight": seam, "logical": logical, "contact": contact}
