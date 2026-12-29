"""Writes the reference runtime's output for a published pack, for the app's JVM parity test (M1, R11a).

python3 -I runtime_fixture.py --kmesh body-f-lod0.kmesh --kfix body-f-lod0.kfix --out body-f-lod0.krt

For every pose in the .kfix, runtime.pose(kmesh, M) (LBS with the file's u8 weights, the corrective shapes and the
contact step) is written as
  'KRTF' u16 poses u32 V u16 shapes | per pose: u8 len, name, f32 pos[V][3], f32 shape_weight[shapes] | 'KEND'
Numpy only; nothing here is shipped.
"""
import argparse
import os
import struct
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import kmesh  # noqa: E402
import runtime  # noqa: E402


def read_kfix(path):
    d = open(path, "rb").read()
    if d[:4] != b"KFIX" or d[-4:] != b"KEND":
        raise SystemExit(f"{path}: not a kfix")
    n, V, B = struct.unpack_from("<HIH", d, 4)
    o = 12
    out = []
    for _ in range(n):
        ln = d[o]
        name = d[o + 1:o + 1 + ln].decode()
        o += 1 + ln
        M = np.frombuffer(d, "<f4", B * 12, o).reshape(B, 3, 4).astype(np.float64)
        o += B * 48
        P = np.frombuffer(d, "<f4", V * 3, o).reshape(V, 3).astype(np.float64)
        o += V * 12
        out.append((name, M, P))
    if d[o:o + 4] != b"KEND":
        raise SystemExit(f"{path}: trailing bytes")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--kmesh", required=True)
    ap.add_argument("--kfix", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    km = kmesh.read(a.kmesh)
    fx = read_kfix(a.kfix)
    V = len(km["verts"])
    nc = len(km["correctives"])
    b = bytearray(b"KRTF" + struct.pack("<HIH", len(fx), V, nc))
    J = None
    for name, M, _ in fx:
        P = runtime.pose(km, M)
        J = runtime._logical(km, M)
        w = [runtime.shape_weight(c, J) for c in km["correctives"]]
        t = name.encode()
        b += struct.pack("<B", len(t)) + t + P.astype("<f4").tobytes() + np.asarray(w, "<f4").tobytes()
    b += b"KEND"
    open(a.out, "wb").write(bytes(b))
    print(f"{a.out}: {len(fx)} poses, {V} verts, {nc} shapes")


if __name__ == "__main__":
    main()
