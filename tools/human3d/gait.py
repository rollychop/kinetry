"""Walk and jog clips from Carter et al. 2024 (University of Bath research data 1341, CC BY 4.0). CI only.

python3 -I gait.py --out dist/gait [--runners P002,P008,...] [--discover]

Licence: the record states Creative Commons Attribution 4.0 for every file (gait_discover.py read it). We keep only
derived per-stride averages of joint angles (no marker data, nothing that identifies a participant), credited
"Carter J, et al. (2024), University of Bath, CC BY 4.0" in the clip file and the app's credits.

What it does:
- fetches single trials out of the per-runner zips by HTTP range (central directory -> local header -> the deflated
  member, about 60 MB each): walk_fast_1 (5 km/h) for walk, flatrun_slow_1 (90 % of the runner's own speed, +1 %)
  for an easy jog;
- reads the C3D (header, parameters, 3D points; integer or float storage) with numpy only;
- --discover: writes what the trials hold (point labels, rates, frames, units, analog channel names) and stops.
Everything is read-only; nothing is downloaded except the named trials.
"""
import argparse
import io
import json
import os
import struct
import urllib.request
import zlib

import numpy as np

UA = {"User-Agent": "kinetry-ci-gait"}
BATH = "https://researchdata.bath.ac.uk/1341/"
CREDIT = "Carter J, et al. (2024). University of Bath research data 1341. CC BY 4.0."
TRIALS = {"walk": "walk_fast_1", "jog": "flatrun_slow_1"}


def get(url, rng=None):
    h = dict(UA)
    if rng:
        h["Range"] = f"bytes={rng[0]}-{rng[1]}"
    with urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=300) as r:
        return r.read()


def zip_member(url, member):
    """One member of a remote zip (stored or deflated), by range requests."""
    size = int(urllib.request.urlopen(urllib.request.Request(url, method="HEAD", headers=UA), timeout=60)
               .headers["Content-Length"])
    tail = get(url, (max(0, size - 65536), size - 1))
    i = tail.rfind(b"PK\x05\x06")
    cd_size, cd_off = struct.unpack_from("<II", tail, i + 12)
    z64 = tail.rfind(b"PK\x06\x06")
    if cd_off == 0xFFFFFFFF and z64 >= 0:
        cd_size, cd_off = struct.unpack_from("<QQ", tail, z64 + 40)
    cd = get(url, (cd_off, cd_off + cd_size - 1))
    o = 0
    while o < len(cd) and cd[o:o + 4] == b"PK\x01\x02":
        meth, = struct.unpack_from("<H", cd, o + 10)
        csize, usize = struct.unpack_from("<II", cd, o + 20)
        nl, el, kl = struct.unpack_from("<HHH", cd, o + 28)
        loff, = struct.unpack_from("<I", cd, o + 42)
        name = cd[o + 46:o + 46 + nl].decode("utf-8", "replace")
        extra = cd[o + 46 + nl:o + 46 + nl + el]
        if 0xFFFFFFFF in (csize, usize, loff):
            e = 0
            while e + 4 <= len(extra):
                tag, ln = struct.unpack_from("<HH", extra, e)
                if tag == 1:
                    vals = list(struct.unpack_from(f"<{ln // 8}Q", extra, e + 4))
                    if usize == 0xFFFFFFFF:
                        usize = vals.pop(0)
                    if csize == 0xFFFFFFFF:
                        csize = vals.pop(0)
                    if loff == 0xFFFFFFFF:
                        loff = vals.pop(0)
                e += 4 + ln
        if name == member or name.endswith("/" + member):
            head = get(url, (loff, loff + 29))
            n2, e2 = struct.unpack_from("<HH", head, 26)
            start = loff + 30 + n2 + e2
            data = get(url, (start, start + csize - 1))
            out = data if meth == 0 else zlib.decompress(data, -15)
            if len(out) != usize:
                raise ValueError(f"{member}: {len(out)} B, want {usize}")
            return out
        o += 46 + nl + el + kl
    raise KeyError(member)


def c3d_read(b):
    """C3D (Intel/DEC/MIPS processor types; integer or float points). Returns {params, labels, rate, points
    (frames, n, 4: x, y, z, residual), units}."""
    pblock = b[0]
    first_param = 512 * (pblock - 1)
    proc = b[first_param + 3] - 83
    if proc not in (1, 2, 3):
        raise ValueError(f"processor type {proc}")
    end = ">" if proc == 3 else "<"

    def f32(x, o):
        if proc == 2:  # DEC
            v = np.frombuffer(x[o:o + 4], dtype="<f4")[0]
            return float(v) / 4.0
        return struct.unpack_from(end + "f", x, o)[0]

    params = {}
    o = first_param + 4
    groups = {}
    while True:
        nlen = struct.unpack_from("b", b, o)[0]
        gid = struct.unpack_from("b", b, o + 1)[0]
        if nlen == 0:
            break
        name = b[o + 2:o + 2 + abs(nlen)].decode("ascii", "replace").upper()
        p = o + 2 + abs(nlen)
        nxt = struct.unpack_from(end + "h", b, p)[0]
        if gid < 0:
            groups[-gid] = name
        else:
            t = struct.unpack_from("b", b, p + 2)[0]
            nd = b[p + 3]
            dims = list(b[p + 4:p + 4 + nd])
            q = p + 4 + nd
            cnt = int(np.prod(dims)) if dims else 1
            if t == -1:
                raw = b[q:q + cnt]
                if len(dims) >= 2:
                    w = dims[0]
                    val = [raw[i * w:(i + 1) * w].decode("latin-1").strip() for i in range(cnt // w)]
                else:
                    val = raw.decode("latin-1").strip()
            elif t == 1:
                val = list(struct.unpack_from(f"{cnt}b", b, q))
            elif t == 2:
                val = list(struct.unpack_from(end + f"{cnt}h", b, q))
            else:
                val = [f32(b, q + 4 * i) for i in range(cnt)]
            params[(gid, name)] = val
        if nxt == 0:
            break
        o = p + nxt
    P = {f"{groups.get(g, g)}:{n}": v for (g, n), v in params.items()}

    def one(k, d=None):
        v = P.get(k, d)
        return v[0] if isinstance(v, list) and len(v) == 1 else v

    n = struct.unpack_from(end + "H", b, 2)[0]
    first, last = struct.unpack_from(end + "HH", b, 6)
    scale = f32(b, 12)
    dstart = struct.unpack_from(end + "H", b, 16)[0]
    rate = f32(b, 20)
    analog_per_frame = struct.unpack_from(end + "H", b, 4)[0]
    frames = last - first + 1
    if isinstance(one("POINT:FRAMES"), (int, float)) and one("POINT:FRAMES") and one("POINT:FRAMES") > 0:
        frames = max(frames, int(one("POINT:FRAMES")) if one("POINT:FRAMES") >= 0 else frames)
    labels = P.get("POINT:LABELS", [])
    if isinstance(labels, str):
        labels = [labels]
    for extra in ("POINT:LABELS2", "POINT:LABELS3"):
        more = P.get(extra)
        if more:
            labels = labels + (more if isinstance(more, list) else [more])
    is_float = scale < 0
    pw = 4 if is_float else 2
    per_frame = n * 4 * pw + analog_per_frame * pw
    base = 512 * (dstart - 1)
    pts = np.zeros((frames, n, 4))
    dt = np.dtype(end + ("f4" if is_float else "i2"))
    for f in range(frames):
        o = base + f * per_frame
        raw = np.frombuffer(b, dtype=dt, count=n * 4, offset=o).astype(np.float64).reshape(n, 4)
        if not is_float:
            raw[:, :3] *= scale
        pts[f] = raw
    return {"params": P, "labels": [l for l in labels][:n], "rate": rate, "points": pts,
            "units": one("POINT:UNITS"), "analog_channels": analog_per_frame, "frames": frames}


def discover(runner, out):
    url = None
    listing = json.load(open(os.path.join(os.path.dirname(__file__), "gait_runners.json")))
    url = listing["zips"][runner]
    rep = {"runner": runner, "zip": url, "trials": {}}
    for kind, trial in TRIALS.items():
        data = zip_member(url, f"{runner}_{trial}.c3d")
        c = c3d_read(data)
        P = c["points"]
        rep["trials"][kind] = {
            "bytes": len(data), "rate": c["rate"], "frames": c["frames"], "units": c["units"],
            "labels": c["labels"], "analog_channels_per_frame": c["analog_channels"],
            "param_keys": sorted(c["params"])[:300],
            "label_ranges": {l: [round(float(np.nanmin(P[:, i, k])), 1) for k in range(3)] +
                             [round(float(np.nanmax(P[:, i, k])), 1) for k in range(3)]
                             for i, l in enumerate(c["labels"][:80])}}
    json.dump(rep, open(os.path.join(out, f"discover-{runner}.json"), "w"), indent=1)
    return rep


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--runners", default="P002")
    ap.add_argument("--discover", action="store_true")
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    if a.discover:
        for r in a.runners.split(","):
            rep = discover(r, a.out)
            for k, t in rep["trials"].items():
                print(r, k, t["rate"], t["frames"], t["units"], len(t["labels"]), t["labels"][:60])
        return
    raise SystemExit("clip building: see gait_clips (next step)")


if __name__ == "__main__":
    main()
