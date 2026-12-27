"""Studio lighting probe for the 3D view (Plan v2, M0): one Poly Haven CC0 HDRI -> L2 spherical harmonics for the
diffuse light + a small prefiltered specular cube with mips, in one file of at most 40 KB. NumPy only.

python3 -I probe.py --hdr studio_small_09_1k.hdr --out studio-probe.kprb [--json probe.json] [--preview p.ppm]

No BLAS (einsum only), so every runner writes the same bytes (the verify job compares the SHA).

Frame: ours (+Y up, the body faces +Z, its left is +X). The HDRI is turned about +Y so that its strongest light
(the L1 band's direction) sits 30 deg to the body's front-left, above the horizon as in the image; the turn is
stored. Values are linear and scaled so the mean irradiance over all directions is pi (a white Lambert surface
averages 1.0); the scale is stored too, so M2 can set exposure from one number.

KPRB layout (little-endian):
  'KPRB' u16 version=1 u16 face_size u8 levels u8 pad[3]
  f32 yaw_deg f32 scale
  f32 sh[9][3]  irradiance coefficients, ready to use: E(n)/pi = sum_i sh[i] * Y_i(n), with the real SH basis
                Y00 = 0.282095; Y1-1 = 0.488603 y; Y10 = 0.488603 z; Y11 = 0.488603 x; Y2-2 = 1.092548 xy;
                Y2-1 = 1.092548 yz; Y20 = 0.315392 (3z^2 - 1); Y21 = 1.092548 xz; Y22 = 0.546274 (x^2 - y^2)
                (the cosine lobe and 1/pi are already applied, so diffuse = albedo * that sum)
  per level (size, size/2, ... 1), per face (+X, -X, +Y, -Y, +Z, -Z; GL cube order and GL face orientation),
  rows top to bottom: u32 RGB9E5 texel (GL_RGB9_E5 bit layout). Level i is GGX-prefiltered for roughness
  i / (levels - 1) (alpha = roughness^2), with N = V = R.
  'KEND'
"""
import argparse
import json
import struct

import numpy as np

FACE = 32
LEVELS = 6
SRC_W, SRC_H = 256, 128
KEY_YAW_DEG = 30.0


def read_hdr(path):
    d = open(path, "rb").read()
    i = 0
    header = []
    while True:
        j = d.index(b"\n", i)
        line = d[i:j]
        i = j + 1
        if not line.strip():
            break
        header.append(line)
    if not header[0].startswith(b"#?"):
        raise SystemExit("not a Radiance file")
    if not any(h.startswith(b"FORMAT=32-bit_rle_rgbe") for h in header):
        raise SystemExit("not RGBE")
    j = d.index(b"\n", i)
    res = d[i:j].split()
    i = j + 1
    if res[0] != b"-Y" or res[2] != b"+X":
        raise SystemExit(f"unsupported orientation {res}")
    H, W = int(res[1]), int(res[3])
    out = np.zeros((H, W, 4), np.uint8)
    for y in range(H):
        if d[i] == 2 and d[i + 1] == 2 and (d[i + 2] << 8 | d[i + 3]) == W:
            i += 4
            for c in range(4):
                x = 0
                while x < W:
                    n = d[i]
                    i += 1
                    if n > 128:
                        n -= 128
                        out[y, x:x + n, c] = d[i]
                        i += 1
                    else:
                        out[y, x:x + n, c] = np.frombuffer(d, np.uint8, n, i)
                        i += n
                    x += n
        else:
            out[y] = np.frombuffer(d, np.uint8, W * 4, i).reshape(W, 4)
            i += W * 4
    e = out[..., 3].astype(np.int32)
    f = np.where(e > 0, np.ldexp(1.0, e - 136), 0.0)
    return out[..., :3].astype(np.float64) * f[..., None]


def downsample(img, w, h):
    H, W, _ = img.shape
    fy, fx = H // h, W // w
    return img[:h * fy, :w * fx].reshape(h, fy, w, fx, 3).mean(axis=(1, 3))


def equirect_dirs(w, h, yaw):
    """Directions of equirect texel centres in our frame (u = 0.5 looks toward -Z before the yaw), solid angles."""
    u = (np.arange(w) + 0.5) / w
    v = (np.arange(h) + 0.5) / h
    phi = (u - 0.5) * 2 * np.pi + yaw          # azimuth
    th = v * np.pi                              # from +Y
    P, T = np.meshgrid(phi, th)
    D = np.stack([np.sin(T) * np.sin(P), np.cos(T), -np.sin(T) * np.cos(P)], -1)
    dw = (2 * np.pi / w) * (np.pi / h) * np.sin(T)
    return D.reshape(-1, 3), dw.reshape(-1)


def sh_basis(D):
    x, y, z = D[:, 0], D[:, 1], D[:, 2]
    return np.stack([0.282095 * np.ones_like(x), 0.488603 * y, 0.488603 * z, 0.488603 * x, 1.092548 * x * y,
                     1.092548 * y * z, 0.315392 * (3 * z * z - 1), 1.092548 * x * z, 0.546274 * (x * x - y * y)], 1)


def cube_dirs(n, face):
    a = (np.arange(n) + 0.5) / n * 2 - 1
    s, t = np.meshgrid(a, a)  # s right, t down (rows top to bottom)
    one = np.ones_like(s)
    # GL cube map face conventions (sc, tc, ma)
    d = {0: (one, -t, -s), 1: (-one, -t, s), 2: (s, one, t), 3: (s, -one, -t), 4: (s, -t, one), 5: (-s, -t, -one)}[face]
    D = np.stack(d, -1).reshape(-1, 3)
    return D / np.linalg.norm(D, axis=1, keepdims=True)


def rgb9e5(c):
    c = np.clip(c, 0, 65408.0)
    m = c.max(axis=1)
    e = np.maximum(-16, np.floor(np.log2(np.maximum(m, 1e-30)))) + 1 + 15
    e = np.clip(e, 0, 31)
    denom = np.ldexp(1.0, (e - 15 - 9).astype(int))
    mx = np.floor(m / denom + 0.5)
    e = np.where(mx == 512, e + 1, e)
    denom = np.ldexp(1.0, (e - 15 - 9).astype(int))
    q = np.clip(np.floor(c / denom[:, None] + 0.5), 0, 511).astype(np.uint32)
    return q[:, 0] | (q[:, 1] << 9) | (q[:, 2] << 18) | (e.astype(np.uint32) << 27)


def rgb9e5_decode(u):
    u = np.asarray(u, np.uint32)
    e = (u >> 27).astype(int)
    s = np.ldexp(1.0, e - 15 - 9)
    return np.stack([(u & 511), (u >> 9) & 511, (u >> 18) & 511], 1) * s[:, None]


def build(path):
    img = read_hdr(path)
    small = downsample(img, SRC_W, SRC_H)
    lum = np.einsum("hwc,c->hw", small, np.array([0.2126, 0.7152, 0.0722]))
    # strongest light direction from the L1 band (no yaw yet)
    D0, dw = equirect_dirs(SRC_W, SRC_H, 0.0)
    l1 = np.einsum("m,mc->c", lum.reshape(-1) * dw, D0)
    az = np.arctan2(l1[0], l1[2])               # azimuth of the key, 0 = +Z (front), +X = left
    yaw = np.radians(KEY_YAW_DEG) - az
    D, dw = equirect_dirs(SRC_W, SRC_H, yaw)
    L = small.reshape(-1, 3)
    Y = sh_basis(D)
    sh = np.einsum("mi,mc->ic", Y * dw[:, None], L)  # radiance SH (9, 3)
    A = np.array([np.pi] + [2 * np.pi / 3] * 3 + [np.pi / 4] * 5)
    irr = sh * A[:, None] / np.pi                # E/pi coefficients
    mean_e_over_pi = irr[0] * 0.282095           # average of E/pi over the sphere
    scale = 1.0 / float(mean_e_over_pi @ np.array([0.2126, 0.7152, 0.0722]))
    irr *= scale
    L = L * scale
    levels = []
    for lv in range(LEVELS):
        n = FACE >> lv
        r = max(lv / (LEVELS - 1), 0.06)
        a2 = (r * r) ** 2
        faces = []
        for f in range(6):
            N = cube_dirs(n, f)
            out = np.zeros((len(N), 3))
            for i in range(0, len(N), 256):
                Nc = N[i:i + 256]
                nl = np.einsum("nc,mc->nm", Nc, D)
                Hh = Nc[:, None, :] + D[None, :, :]
                Hh /= np.maximum(np.linalg.norm(Hh, axis=2, keepdims=True), 1e-9)
                nh = np.einsum("nc,nmc->nm", Nc, Hh)
                Dg = a2 / (np.pi * (nh * nh * (a2 - 1) + 1) ** 2)
                w = np.where(nl > 0, Dg * nl, 0) * dw[None, :]
                out[i:i + 256] = np.einsum("nm,mc->nc", w, L) / np.maximum(w.sum(1, keepdims=True), 1e-12)
            faces.append(out)
        levels.append(faces)
    return {"irr": irr, "levels": levels, "yaw_deg": float(np.degrees(yaw)), "scale": scale,
            "key_azimuth_src_deg": float(np.degrees(az))}


def write(p, path):
    b = bytearray(b"KPRB" + struct.pack("<HHB3x", 1, FACE, LEVELS))
    b += struct.pack("<2f", p["yaw_deg"], p["scale"])
    b += p["irr"].astype("<f4").tobytes()
    for faces in p["levels"]:
        for f in faces:
            b += rgb9e5(f).astype("<u4").tobytes()
    b += b"KEND"
    open(path, "wb").write(bytes(b))
    return len(b)


def read(path):
    d = open(path, "rb").read()
    assert d[:4] == b"KPRB" and d[-4:] == b"KEND"
    ver, face, levels = struct.unpack_from("<HHB", d, 4)
    o = 12
    yaw, scale = struct.unpack_from("<2f", d, o)
    o += 8
    irr = np.frombuffer(d, "<f4", 27, o).reshape(9, 3)
    o += 108
    out = []
    for lv in range(levels):
        n = face >> lv
        fs = []
        for _ in range(6):
            fs.append(rgb9e5_decode(np.frombuffer(d, "<u4", n * n, o)))
            o += 4 * n * n
        out.append(fs)
    assert o == len(d) - 4
    return {"version": ver, "face": face, "yaw_deg": yaw, "scale": scale, "irr": irr, "levels": out}


def irradiance(irr, n):
    return sh_basis(np.atleast_2d(n)) @ irr


def preview(p, path):
    """PPM strip: level 0..5 cross layouts side by side (tone-mapped), for a look in the report."""
    rows = []
    for faces in p["levels"]:
        n = int(np.sqrt(len(faces[0])))
        t = [np.repeat(np.repeat(f.reshape(n, n, 3), FACE // n, 0), FACE // n, 1) for f in faces]
        z = np.zeros_like(t[0])
        cross = np.concatenate([np.concatenate([z, t[2], z, z], 1), np.concatenate([t[1], t[4], t[0], t[5]], 1),
                                np.concatenate([z, t[3], z, z], 1)], 0)
        rows.append(cross)
    im = np.concatenate(rows, 1)
    im = (np.clip(im / (1 + im), 0, 1) ** (1 / 2.2) * 255).astype(np.uint8)
    with open(path, "wb") as f:
        f.write(f"P6 {im.shape[1]} {im.shape[0]} 255\n".encode() + im.tobytes())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--hdr", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--json")
    ap.add_argument("--preview")
    a = ap.parse_args()
    p = build(a.hdr)
    size = write(p, a.out)
    if size > 40_000:
        raise SystemExit(f"probe is {size} B > 40,000")
    r = read(a.out)
    err = max(float(np.abs(x - y).max() / max(np.abs(y).max(), 1e-9)) for lf, lo in zip(r["levels"], p["levels"])
              for x, y in zip(lf, lo))
    info = {"bytes": size, "face": FACE, "levels": LEVELS, "yaw_deg": round(p["yaw_deg"], 3),
            "scale": p["scale"], "key_azimuth_src_deg": round(p["key_azimuth_src_deg"], 2),
            "rgb9e5_rel_err": round(err, 5),
            "irradiance_front_side_back_up_down": [irradiance(r["irr"], n)[0].round(3).tolist() for n in
                                                    ([0, 0, 1], [1, 0, 0], [0, 0, -1], [0, 1, 0], [0, -1, 0])]}
    if a.json:
        json.dump(info, open(a.json, "w"), indent=1)
    if a.preview:
        preview(p, a.preview)
    print(json.dumps(info))


if __name__ == "__main__":
    main()
