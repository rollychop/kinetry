"""Writes the muscles' reference runtime output for a published muscles pack (M4 parity test of MuscleDeformer.kt).

python3 -I muscles_fixture.py --kmesh body-f-lod0.kmesh --kmus muscles-f-lod0.kmus --kfix body-f-lod0.kfix --out x.kmrt

For every pose of the body's .kfix, anatomy.runtime_muscles (LBS with the file's weights, the skin's own pose offset
at each anchor, the skin guard) is written as
  'KMRT' u16 poses u32 V | per pose: u8 len, name, f32 pos[V][3] | 'KEND'
Numpy only; nothing here is shipped.
"""
import argparse
import os
import struct
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import anatomy  # noqa: E402
import kmesh  # noqa: E402
import kmus  # noqa: E402
import runtime_fixture  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--kmesh", required=True)
    ap.add_argument("--kmus", required=True)
    ap.add_argument("--kfix", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    km = kmesh.read(a.kmesh)
    mu = kmus.read(a.kmus)
    fx = runtime_fixture.read_kfix(a.kfix)
    b = bytearray(b"KMRT" + struct.pack("<HI", len(fx), len(mu["verts"])))
    for name, M, _ in fx:
        P, _ = anatomy.runtime_muscles(mu, km, M)
        t = name.encode()
        b += struct.pack("<B", len(t)) + t + P.astype("<f4").tobytes()
    b += b"KEND"
    with open(a.out, "wb") as f:
        f.write(bytes(b))
    print(f"{a.out}: {len(fx)} poses, {len(mu['verts'])} muscle verts")


if __name__ == "__main__":
    main()
