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


# ---------------------------------------------------------------------------------------------------------------
# Clips: per-stride mean curves (101 points, from right heel strike) averaged over runners
# Lab frame of the Bath treadmill: X forward (the belt's front markers FR/FL), Y left, Z up, millimetres.

RUNNERS = {"F": ["P008", "P010", "P021", "P026", "P038"], "M": ["P022", "P025", "P032", "P035", "P036"]}   # P009's trials lack LSAJ
CUTOFF_HZ = {"walk": 6.0, "jog": 10.0}
KNEE_MED = 0.045   # knee centre this far medial of the lateral epicondyle marker (m; no medial markers in the set)
ANKLE_MED = 0.030  # ankle centre medial of the lateral malleolus


def lowpass(x, rate, fc):
    """Zero-phase low-pass along axis 0 (FFT, cosine roll-off from 0.8 fc to 1.2 fc); NaNs must be filled first."""
    n = len(x)
    m = 1 << int(np.ceil(np.log2(2 * n)))
    pad = np.concatenate([x, x[::-1]], 0)
    pad = np.concatenate([pad, np.repeat(pad[-1:], m - len(pad), 0)], 0)
    F = np.fft.rfft(pad, axis=0)
    f = np.fft.rfftfreq(m, 1 / rate)
    g = np.clip((1.2 * fc - f) / (0.4 * fc), 0, 1)
    g = 0.5 - 0.5 * np.cos(np.pi * g)
    return np.fft.irfft(F * g.reshape((-1,) + (1,) * (x.ndim - 1)), m, axis=0)[:n]


def fill_gaps(P, max_gap=50):
    """Missing samples (residual < 0 or all zero) linearly filled over gaps up to max_gap frames; longer gaps stay
    NaN (strides touching them are dropped)."""
    X = P[..., :3].copy()
    bad = (P[..., 3] < 0) | (np.abs(X).sum(-1) == 0)
    X[bad] = np.nan
    t = np.arange(len(X))
    for j in range(X.shape[1]):
        b = np.isnan(X[:, j, 0])
        if not b.any() or b.all():
            continue
        good = ~b
        for k in range(3):
            X[b, j, k] = np.interp(t[b], t[good], X[good, j, k])
        # restore long gaps
        edges = np.diff(np.concatenate([[0], b.astype(int), [0]]))
        for s0, s1 in zip(np.nonzero(edges == 1)[0], np.nonzero(edges == -1)[0]):
            if s1 - s0 > max_gap:
                X[s0:s1, j] = np.nan
    return X / 1000.0


def _u(v):
    return v / np.linalg.norm(v, axis=-1, keepdims=True)


def angles(M, sg):
    """Per-frame kinematics of one trial. M: {label: (F, 3) metres}. Returns {curve: (F,)} for side-free curves and
    each side ('r', 'l')."""
    O = 0.5 * (M["LASIS"] + M["RASIS"])
    S = 0.5 * (M["LPSIS"] + M["RPSIS"])
    Yp = _u(M["LASIS"] - M["RASIS"])
    Xp = _u((O - S) - Yp * ((O - S) * Yp).sum(-1, keepdims=True))
    Zp = np.cross(Xp, Yp)
    PW = np.linalg.norm(M["LASIS"] - M["RASIS"], axis=-1)[:, None]
    mid = 0.5 * (O + S)
    neck = 0.5 * (M["SJN"] + M["CV7"])
    Yt = _u(M["LSAJ"] - M["RSAJ"])
    Zt = _u((neck - mid) - Yt * ((neck - mid) * Yt).sum(-1, keepdims=True))
    Xt = np.cross(Yt, Zt)
    up = np.array([0, 0, 1.0])
    out = {}
    trunk = _u(neck - mid)
    out["trunk_lean"] = np.degrees(np.arctan2(trunk[:, 0], trunk[:, 2]))           # + forward
    out["trunk_side"] = np.degrees(np.arctan2(trunk[:, 1], trunk[:, 2]))           # + toward the left
    out["pelvis_tilt"] = np.degrees(np.arcsin(np.clip(-Xp[:, 2], -1, 1)))          # + anterior (zero-meaned later)
    out["pelvis_obliquity"] = np.degrees(np.arcsin(np.clip(Yp[:, 2], -1, 1)))      # + left side up
    out["pelvis_rotation"] = np.degrees(np.arctan2(-Yp[:, 0], Yp[:, 1]))           # + left side forward (yaw)
    out["thorax_rotation"] = np.degrees(np.arctan2(-Yt[:, 0], Yt[:, 1])) - out["pelvis_rotation"]
    hjc = {}
    for side, s in (("l", 1.0), ("r", -1.0)):
        hjc[side] = O + PW * (-0.19 * Xp + s * 0.36 * Yp - 0.30 * Zp)              # Bell et al. 1990
    L = float(np.nanmean(0.5 * (hjc["l"][:, 2] + hjc["r"][:, 2])))
    out["pelvis_height"] = (0.5 * (hjc["l"][:, 2] + hjc["r"][:, 2])) / L               # x leg length
    out["pelvis_sway"] = mid[:, 1] / L
    out["pelvis_fore"] = mid[:, 0] / L
    for side, s in (("l", 1.0), ("r", -1.0)):
        S_ = side.upper()
        kjc = M[f"{S_}FLE"] - s * KNEE_MED * Yp
        ajc = M[f"{S_}FAL"] - s * ANKLE_MED * Yp
        th, sh = _u(kjc - hjc[side]), _u(ajc - kjc)
        out[f"hip_flex_{side}"] = np.degrees(np.arctan2((th * Xp).sum(-1), -(th * Zp).sum(-1)))
        out[f"hip_abd_{side}"] = np.degrees(np.arctan2((th * Yp).sum(-1) * s, -(th * Zp).sum(-1)))
        out[f"knee_flex_{side}"] = np.degrees(np.arccos(np.clip((th * sh).sum(-1), -1, 1)))
        toe = 0.5 * (M[f"{S_}HAL"] + M[f"{S_}5MTP"])
        f = toe - M[f"{S_}CAL"]
        out[f"foot_pitch_{side}"] = np.degrees(np.arctan2(f[:, 2], np.hypot(f[:, 0], f[:, 1])))
        out[f"heel_z_{side}"] = M[f"{S_}CAL"][:, 2] / L
        out[f"toe_z_{side}"] = toe[:, 2] / L
        out[f"heel_fore_{side}"] = (M[f"{S_}CAL"][:, 0] - mid[:, 0]) / L
        out[f"heel_side_{side}"] = (M[f"{S_}CAL"][:, 1] - mid[:, 1]) * s / L
        ua = _u(M[f"{S_}HLE"] - M[f"{S_}SAJ"])
        wr = 0.5 * (M[f"{S_}RSP"] + M[f"{S_}USP"])
        fa = _u(wr - M[f"{S_}HLE"])
        out[f"shoulder_flex_{side}"] = np.degrees(np.arctan2((ua * Xt).sum(-1), -(ua * Zt).sum(-1)))
        out[f"shoulder_abd_{side}"] = np.degrees(np.arctan2((ua * Yt).sum(-1) * s, -(ua * Zt).sum(-1)))
        out[f"elbow_flex_{side}"] = np.degrees(np.arccos(np.clip((ua * fa).sum(-1), -1, 1)))
    out["_heel_rel_r"] = M["RCAL"][:, 0] - S[:, 0]
    out["_toe_rel_r"] = 0.5 * (M["RHAL"] + M["R5MTP"])[:, 0] - S[:, 0]
    out["_heel_rel_l"] = M["LCAL"][:, 0] - S[:, 0]
    out["_toe_rel_l"] = 0.5 * (M["LHAL"] + M["L5MTP"])[:, 0] - S[:, 0]
    out["_L"] = L
    return out


def peaks(x, rate, min_gap_s, kind="max"):
    """Indices of local extrema at least min_gap_s apart (the strongest wins)."""
    y = x if kind == "max" else -x
    cand = np.nonzero((y[1:-1] > y[:-2]) & (y[1:-1] >= y[2:]))[0] + 1
    cand = cand[np.argsort(-y[cand])]
    gap = int(min_gap_s * rate)
    taken = []
    for c in cand:
        if all(abs(c - t) >= gap for t in taken):
            taken.append(c)
    return np.array(sorted(taken))


def contact_events(A, side, rate):
    """Foot contact from the markers' heights (v2): the lower of heel and toe within 2 % of a leg length (~18 mm) of
    the foot's own floor (2nd percentile); contacts shorter than 80 ms ignored. Returns (strikes, toe-offs).
    (Zeni's fore-aft rule found strikes fine but put running toe-off too late: stance 0.56 for an easy jog.)"""
    low = np.fmin(A[f"heel_z_{side}"], A[f"toe_z_{side}"])
    floor = np.nanpercentile(low, 2)
    c = (low < floor + 0.02).astype(int)
    e = np.diff(np.concatenate([[0], c, [0]]))
    on, off = np.nonzero(e == 1)[0], np.nonzero(e == -1)[0]
    keep = (off - on) >= int(0.08 * rate)
    return on[keep], off[keep]


def zeni_events(A, side, rate):
    """Zeni et al. 2008 (walking): strike = the heel furthest forward of the sacrum, toe-off = the toe furthest back."""
    return peaks(A[f"_heel_rel_{side}"], rate, 0.6), peaks(A[f"_toe_rel_{side}"], rate, 0.6, "min")


def strides(A, rate, kind):
    """Right foot strike to the next; strides off the median length by > 12 % are dropped. Walk: Zeni's events
    (the height rule cut walking stance to 0.55: a rolling heel and toe sit above 18 mm at the ends of stance);
    jog: contact from the marker heights (Zeni put running toe-off late). Returns the strides and each side's
    events."""
    ev = zeni_events if kind == "walk" else contact_events
    hs, to_r = ev(A, "r", rate)
    hs_l, to_l = ev(A, "l", rate)
    d = np.diff(hs)
    med = np.median(d)
    keep = [(a, b) for a, b in zip(hs[:-1], hs[1:]) if abs((b - a) - med) <= 0.12 * med]
    return keep, {"to_r": to_r, "to_l": to_l, "hs_l": hs_l}


def trial_curves(c3d, kind):
    rate = c3d["rate"]
    X = fill_gaps(c3d["points"])
    labels = c3d["labels"]
    need = ["SJN", "CV7", "LSAJ", "RSAJ", "LHLE", "RHLE", "LRSP", "LUSP", "RRSP", "RUSP", "RASIS", "LASIS", "RPSIS",
            "LPSIS", "RFLE", "LFLE", "RFAL", "LFAL", "RHAL", "LHAL", "RCAL", "LCAL", "R5MTP", "L5MTP"]
    M = {}
    for n in need:
        X_ = X[:, labels.index(n)]
        ok = ~np.isnan(X_[:, 0])
        Xf = X_.copy()
        if ok.any():
            t = np.arange(len(X_))
            for k in range(3):
                Xf[~ok, k] = np.interp(t[~ok], t[ok], X_[ok, k])
            Xf = lowpass(Xf, rate, CUTOFF_HZ[kind])
            Xf[~ok] = np.nan
        M[n] = Xf
    A = angles(M, 1.0)
    st, ev = strides(A, rate, kind)
    curves, durs, stance, phases = {}, [], [], {"to_r": [], "hs_l": [], "to_l": []}
    for a, b in st:
        seg = {k: v[a:b + 1] for k, v in A.items() if not k.startswith("_")}
        if any(np.isnan(v).any() for v in seg.values()):
            continue
        t = np.linspace(0, b - a, 101)
        for k, v in seg.items():
            curves.setdefault(k, []).append(np.interp(t, np.arange(b - a + 1), v))
        durs.append((b - a) / rate)
        for k in phases:
            x = ev[k][(ev[k] > a) & (ev[k] < b)]
            if len(x):
                phases[k].append((x[0] - a) / (b - a))
        tos = ev["to_r"][(ev["to_r"] > a) & (ev["to_r"] < b)]
        if len(tos):
            stance.append((tos[0] - a) / (b - a))
    cur = {k: np.mean(v, 0) for k, v in curves.items()}
    cur["_phases"] = {k: float(np.median(v)) for k, v in phases.items() if v}
    return cur, durs, stance, A["_L"]


def build_clips(out, runners=None):
    info = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gait_runners.json")))
    who = runners or RUNNERS["F"] + RUNNERS["M"]
    clips = {}
    for kind, trial in TRIALS.items():
        per, durs, duty, legs, used = [], [], [], [], []
        for r in who:
            try:
                c = c3d_read(zip_member(info["zips"][r], f"{r}_{trial}.c3d"))
                cur, d, stn, L = trial_curves(c, kind)
            except Exception as e:  # a runner's trial that can't be read or has no clean strides is left out
                print(f"{r} {kind}: skipped ({type(e).__name__}: {e})")
                continue
            if len(d) < 10:
                print(f"{r} {kind}: only {len(d)} clean strides, skipped")
                continue
            per.append(cur)
            durs.append(float(np.median(d)))
            duty += stn
            legs.append(L)
            used.append(r)
            print(f"{r} {kind}: {len(d)} strides, stride {np.median(d):.3f} s, stance {np.mean(stn) if stn else 0:.3f}")
        if not per:
            raise SystemExit(f"{kind}: no runner gave clean strides")
        ph = {k: round(float(np.mean([p["_phases"][k] for p in per if k in p["_phases"]])), 4)
              for k in ("to_r", "hs_l", "to_l")}
        keys = sorted(k for k in per[0] if not k.startswith("_"))
        mean = {k: np.mean([p[k] for p in per], 0) for k in keys}
        sd = {k: np.std([p[k] for p in per], 0) for k in keys}
        for k in ("pelvis_tilt", "pelvis_obliquity", "pelvis_rotation", "thorax_rotation", "pelvis_sway",
                  "pelvis_fore", "pelvis_height"):
            mean[k] = mean[k] - mean[k].mean()   # dynamics only; the rig keeps its own neutral posture
        stride = float(np.mean(durs))
        clips[kind] = {
            "id": kind, "credit": CREDIT, "trial": trial, "runners": used, "n_runners": len(used),
            "stride_s": round(stride, 4), "cadence_spm": round(120.0 / stride, 2),
            "stance_fraction": round(float(np.mean(duty)), 4) if duty else None,
            "events": {"hs_r": 0.0, **ph},
            "leg_length_m": round(float(np.mean(legs)), 4),
            "note": "per-stride means from right foot strike (101 points), averaged over runners; angles in degrees, "
                    "lengths in leg lengths; pelvis/thorax angles and pelvis position as deviations from their mean; "
                    "events as fractions of the stride (foot contact from marker heights)",
            "curves": {k: [round(float(x), 3) for x in v] for k, v in mean.items()},
            "sd": {k: round(float(np.mean(v)), 3) for k, v in sd.items()},
        }
        json.dump(clips[kind], open(os.path.join(out, f"gait-{kind}.json"), "w"), indent=0, separators=(",", ":"))
    return clips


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
    clips = build_clips(a.out, a.runners.split(",") if a.runners != "P002" else None)
    for k, c in clips.items():
        print(k, c["n_runners"], "runners, stride", c["stride_s"], "s, cadence", c["cadence_spm"], "stance",
              c["stance_fraction"])


if __name__ == "__main__":
    main()
