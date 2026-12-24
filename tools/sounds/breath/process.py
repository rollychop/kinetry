#!/usr/bin/env python3
"""Real breath takes from CC0 recordings (reviews/real-breath-critique.md items 1-10, step B1). Stdlib only.

    python3 -I tools/sounds/breath/process.py fetch   --dir SRC [--record]   # download pinned sources, check sha256
    python3 -I tools/sounds/breath/process.py propose --dir SRC --out OUT    # auto segmentation: proposals only
    python3 -I tools/sounds/breath/process.py build   --dir SRC --out OUT    # cuts.json -> 24 kHz 16-bit WAVs + checks
    python3 -I tools/sounds/breath/process.py encode  --out OUT              # pinned oggenc, -q 0 --serial 1
    python3 -I tools/sounds/breath/process.py publish --out OUT              # OGGs, manifest, BreathPins.kt into the app

Everything is float64 and seeded-free (no randomness at all), so two runs give the same bytes. The sources are
read only as data (a small RIFF parser; no third-party code runs on them).

What the takes must pass (CI fails otherwise):
- transients (item 5): no click, swallow or nostril flutter in the stretched middle (5 ms crest > 3x local median);
- audibility (item 9): -10 dB re the take's peak within ONSET_MS, above -20 dB until the unstretched tail;
- loudness (item 10): the loudest 400 ms, A-weighted, at TARGET_A_DB (shipped Air's weighted level), peak <= -1 dBFS;
- size: shipped OGGs <= 200 KB in all.
"""

import argparse
import hashlib
import json
import math
import operator
import os
import shutil
import struct
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(HERE)))
SOURCES = os.path.join(HERE, "sources.json")
CUTS = os.path.join(HERE, "cuts.json")

SRC_RATE = 48_000
OUT_RATE = 24_000

# The A-weighted level of shipped Air's loudest 400 ms (dBFS RMS), measured by the JVM test
# RealBreathTest.airWeightedLevelIsTheTarget; Kotlin's RealBreath.TARGET_A_DB is the same number.
TARGET_A_DB = -26.6
PEAK_DB = -1.0
FADE_MS = 10
# The renderer keeps these ends of a take untouched and stretches only the middle (RealBreath.ATTACK_MS/TAIL_MS).
ATTACK_MS = 250
TAIL_MS = 350
# Item 9 on a take: -10 dB re its peak within this, and above -20 dB until its tail. Fix round 1 (S1): 150 ms
# (was 300), so a rendered turn is heard within 350 ms at every preset.
ONSET_MS = 150
SUSTAIN_DB = -20.0
ONSET_DB = -10.0
# Item 5.
CLICK_RATIO = 3.0
CLICK_GUARD_MS = 20
SIZE_CAP = 200_000
# Fix round 1 (S2): calm takes get a -3 dB low shelf below 300 Hz (inside item 4's +-3 dB tilt): their 100-500 Hz
# rumble is lost on a phone speaker and reads as wind on earphones.
LOW_SHELF_HZ = 300.0
LOW_SHELF_DB = -3.0
# Fix round 1 (S6, item 13): the energy share above 5 kHz ("shh/hiss") is reported for every take; an exertion
# take over this fails.
HF_HZ = 5_000.0
HF_MAX_EXERT = 0.25
ENCODER_PINS = os.path.join(HERE, "encoder-pins.txt")
MANIFEST = os.path.join(HERE, "manifest.json")

APP_ASSETS = os.path.join(ROOT, "app", "src", "main", "assets", "breath")
DEBUG_ASSETS = os.path.join(ROOT, "app", "src", "debug", "assets", "breath-candidates")
PINS_KT = os.path.join(ROOT, "core", "src", "main", "kotlin", "app", "klabs", "kinetry", "core", "cue", "BreathPins.kt")
NOTICE = os.path.join(HERE, "NOTICE.md")


# ---------------------------------------------------------------- files

def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 16), b""):
            h.update(block)
    return h.hexdigest()


def read_wav(path):
    """(rate, [channel samples in -1..1]) from a PCM (16/24/32-bit) or float WAV, plain or extensible."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:4] != b"RIFF" or data[8:12] != b"WAVE":
        raise ValueError("not a WAV")
    pos, fmt, body = 12, None, None
    while pos + 8 <= len(data):
        cid, size = data[pos:pos + 4], struct.unpack("<I", data[pos + 4:pos + 8])[0]
        chunk = data[pos + 8:pos + 8 + size]
        if cid == b"fmt ":
            fmt = chunk
        elif cid == b"data":
            body = chunk
        pos += 8 + size + (size & 1)
    if fmt is None or body is None:
        raise ValueError("WAV without fmt or data")
    tag, ch, rate, _, align, bits = struct.unpack("<HHIIHH", fmt[:16])
    if tag == 0xFFFE and len(fmt) >= 26:
        tag = struct.unpack("<H", fmt[24:26])[0]
    if tag not in (1, 3) or ch < 1:
        raise ValueError(f"unsupported WAV format {tag}")
    width = bits // 8
    frames = len(body) // align
    out = [[0.0] * frames for _ in range(ch)]
    if tag == 3 and bits == 32:
        vals = struct.unpack(f"<{frames * ch}f", body[:frames * align])
        for c in range(ch):
            out[c] = list(vals[c::ch])
    elif bits == 16:
        vals = struct.unpack(f"<{frames * ch}h", body[:frames * align])
        for c in range(ch):
            out[c] = [v / 32768.0 for v in vals[c::ch]]
    elif bits == 24:
        for c in range(ch):
            col = out[c]
            for i in range(frames):
                o = i * align + c * 3
                v = body[o] | (body[o + 1] << 8) | (body[o + 2] << 16)
                if v & 0x800000:
                    v -= 0x1000000
                col[i] = v / 8388608.0
    elif bits == 32:
        vals = struct.unpack(f"<{frames * ch}i", body[:frames * align])
        for c in range(ch):
            out[c] = [v / 2147483648.0 for v in vals[c::ch]]
    else:
        raise ValueError(f"unsupported bit depth {bits}")
    return rate, out


def to_pcm16(x):
    return [max(-32768, min(32767, int(round(v * 32767.0)))) for v in x]


def write_wav16(path, rate, x):
    pcm = to_pcm16(x)
    body = struct.pack(f"<{len(pcm)}h", *pcm)
    with open(path, "wb") as f:
        f.write(b"RIFF" + struct.pack("<I", 36 + len(body)) + b"WAVE")
        f.write(b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, rate, rate * 2, 2, 16))
        f.write(b"data" + struct.pack("<I", len(body)) + body)


# ---------------------------------------------------------------- DSP

def db(v):
    return 20 * math.log10(max(v, 1e-12))


def correlation(a, b):
    ma, mb = sum(a) / len(a), sum(b) / len(b)
    sab = sum((x - ma) * (y - mb) for x, y in zip(a, b))
    saa = sum((x - ma) ** 2 for x in a)
    sbb = sum((y - mb) ** 2 for y in b)
    return sab / math.sqrt(saa * sbb) if saa > 0 and sbb > 0 else 0.0


def to_mono(chans, rate):
    """Item 3: sum a stereo pair only when its loud part correlates (>= 0.7); else keep the louder channel."""
    if len(chans) == 1:
        return chans[0], "mono", 1.0
    a, b = chans[0], chans[1]
    frame = max(1, rate // 20)
    energies = []
    for s in range(0, len(a) - frame + 1, frame):
        energies.append((sum(v * v for v in a[s:s + frame]) + sum(v * v for v in b[s:s + frame]), s))
    energies.sort(reverse=True)
    loud = energies[:max(1, len(energies) * 3 // 10)]
    la, lb = [], []
    for _, s in sorted(loud, key=lambda e: e[1]):
        la += a[s:s + frame]
        lb += b[s:s + frame]
    r = correlation(la, lb)
    if r >= 0.7:
        return [(x + y) * 0.5 for x, y in zip(a, b)], "sum", r
    ea, eb = sum(v * v for v in la), sum(v * v for v in lb)
    return (a if ea >= eb else b), ("left" if ea >= eb else "right"), r


def bessel_i0(x):
    s, term, k = 1.0, 1.0, 1
    while term > 1e-12 * s:
        term *= (x / (2 * k)) ** 2
        s += term
        k += 1
    return s


DECIM_TAPS = 127
DECIM_CUTOFF_HZ = 10_800.0
DECIM_BETA = 7.0


def decimator_taps():
    """A Kaiser-windowed sinc low-pass for 48 -> 24 kHz: flat to ~9.5 kHz, <= -60 dB from 12 kHz up."""
    n, mid = DECIM_TAPS, (DECIM_TAPS - 1) / 2
    fc = DECIM_CUTOFF_HZ / SRC_RATE
    i0b = bessel_i0(DECIM_BETA)
    taps = []
    for i in range(n):
        t = i - mid
        sinc = 2 * fc if t == 0 else math.sin(2 * math.pi * fc * t) / (math.pi * t)
        w = bessel_i0(DECIM_BETA * math.sqrt(max(0.0, 1 - (t / mid) ** 2))) / i0b
        taps.append(sinc * w)
    s = sum(taps)
    return [v / s for v in taps]


def response_db(taps, hz, rate):
    re = sum(t * math.cos(2 * math.pi * hz / rate * i) for i, t in enumerate(taps))
    im = sum(t * math.sin(2 * math.pi * hz / rate * i) for i, t in enumerate(taps))
    return db(math.hypot(re, im))


def decimate2(x):
    """48 -> 24 kHz in one pass (every other output of the FIR), zero-padded at the ends."""
    taps = decimator_taps()
    half = DECIM_TAPS // 2
    pad = [0.0] * half
    xp = pad + list(x) + pad
    rt = taps[::-1]
    mul = operator.mul
    return [math.fsum(map(mul, rt, xp[i:i + DECIM_TAPS])) for i in range(0, len(x), 2)]


def biquad(x, b, a):
    y = [0.0] * len(x)
    x1 = x2 = y1 = y2 = 0.0
    b0, b1, b2 = b
    _, a1, a2 = a
    for i, v in enumerate(x):
        o = b0 * v + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2, x1, y2, y1 = x1, v, y1, o
        y[i] = o
    return y


def highpass(x, rate, hz=80.0, q=1 / math.sqrt(2)):
    w = 2 * math.pi * hz / rate
    al = math.sin(w) / (2 * q)
    c = math.cos(w)
    a0 = 1 + al
    b = ((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0)
    a = (1.0, -2 * c / a0, (1 - al) / a0)
    return biquad(x, b, a)


def high_shelf(x, rate, hz, gain_db):
    """RBJ high shelf (S = 1): [gain_db] above [hz] (item 13: the exertion exhale's > 5 kHz cut)."""
    if gain_db == 0:
        return list(x)
    A = 10 ** (gain_db / 40)
    w = 2 * math.pi * hz / rate
    c, s = math.cos(w), math.sin(w)
    al = s / 2 * math.sqrt(2)
    sa = 2 * math.sqrt(A) * al
    b0 = A * ((A + 1) + (A - 1) * c + sa)
    b1 = -2 * A * ((A - 1) + (A + 1) * c)
    b2 = A * ((A + 1) + (A - 1) * c - sa)
    a0 = (A + 1) - (A - 1) * c + sa
    a1 = 2 * ((A - 1) - (A + 1) * c)
    a2 = (A + 1) - (A - 1) * c - sa
    return biquad(x, (b0 / a0, b1 / a0, b2 / a0), (1.0, a1 / a0, a2 / a0))


def low_shelf(x, rate, hz, gain_db):
    """RBJ low shelf (S = 1): [gain_db] below [hz] (fix round 1, S2)."""
    if gain_db == 0:
        return list(x)
    A = 10 ** (gain_db / 40)
    w = 2 * math.pi * hz / rate
    c, s = math.cos(w), math.sin(w)
    al = s / 2 * math.sqrt(2)
    sa = 2 * math.sqrt(A) * al
    b0 = A * ((A + 1) - (A - 1) * c + sa)
    b1 = 2 * A * ((A - 1) - (A + 1) * c)
    b2 = A * ((A + 1) - (A - 1) * c - sa)
    a0 = (A + 1) + (A - 1) * c + sa
    a1 = -2 * ((A - 1) + (A + 1) * c)
    a2 = (A + 1) + (A - 1) * c - sa
    return biquad(x, (b0 / a0, b1 / a0, b2 / a0), (1.0, a1 / a0, a2 / a0))


def hf_share(x, rate, hz=HF_HZ):
    """The share of [x]'s energy above [hz] (two 2nd-order high-passes): item 13's hiss check."""
    total = sum(v * v for v in x)
    if total <= 0:
        return 0.0
    y = highpass(highpass(x, rate, hz), rate, hz)
    return sum(v * v for v in y) / total


# A-weighting (IEC 61672 poles), bilinear transform without prewarp, 0 dB at 1 kHz. RealBreath.aWeighting is
# the same design, so Python and Kotlin measure the same number.
A_POLES_HZ = (20.598997, 107.65265, 737.86223, 12194.217)


def a_weighting(rate):
    """Three biquads (b, a) and a gain."""
    def pz(hz):
        k = 2 * math.pi * hz / (2 * rate)
        return (1 - k) / (1 + k)
    p1, p2, p3, p4 = (pz(h) for h in A_POLES_HZ)
    secs = [
        ((1.0, -2.0, 1.0), (1.0, -2 * p1, p1 * p1)),
        ((1.0, -2.0, 1.0), (1.0, -2 * p4, p4 * p4)),
        ((1.0, 2.0, 1.0), (1.0, -(p2 + p3), p2 * p3)),
    ]
    w = 2 * math.pi * 1000.0 / rate
    z1 = complex(math.cos(w), -math.sin(w))
    h = 1 + 0j
    for b, a in secs:
        h *= (b[0] + b[1] * z1 + b[2] * z1 * z1) / (a[0] + a[1] * z1 + a[2] * z1 * z1)
    return secs, 1.0 / abs(h)


def a_weighted(x, rate):
    secs, g = a_weighting(rate)
    y = [v * g for v in x]
    for b, a in secs:
        y = biquad(y, b, a)
    return y


def loudest_db(x, rate, window_ms=400):
    """RMS of the loudest [window_ms] window, dBFS (full scale 1.0)."""
    w = max(1, rate * window_ms // 1000)
    if len(x) <= w:
        return 10 * math.log10(max(1e-24, sum(v * v for v in x) / max(1, len(x))))
    s = sum(v * v for v in x[:w])
    best = s
    for i in range(w, len(x)):
        s += x[i] * x[i] - x[i - w] * x[i - w]
        if s > best:
            best = s
    return 10 * math.log10(max(1e-24, best / w))


def loudest_a_db(x, rate):
    return loudest_db(a_weighted(x, rate), rate)


def fade(x, rate, in_ms, out_ms):
    y = list(x)
    n_in, n_out = int(rate * in_ms / 1000), int(rate * out_ms / 1000)
    for i in range(min(n_in, len(y))):
        y[i] *= math.sin(math.pi / 2 * i / n_in) ** 2
    for i in range(min(n_out, len(y))):
        y[len(y) - 1 - i] *= math.sin(math.pi / 2 * i / n_out) ** 2
    return y


def envelope(x, rate, win_ms=50, hop_ms=10):
    """[(centre ms, dB)] of [win_ms] RMS windows every [hop_ms]."""
    w, h = max(1, rate * win_ms // 1000), max(1, rate * hop_ms // 1000)
    out = []
    for s in range(0, max(1, len(x) - w + 1), h):
        seg = x[s:s + w]
        out.append(((s + len(seg) / 2) * 1000 / rate, 10 * math.log10(max(1e-24, sum(v * v for v in seg) / len(seg)))))
    return out


def audibility(x, rate):
    """Item 9 on a take: (onset ms to -10 dB re peak, last ms above -20 dB, length ms)."""
    env = envelope(x, rate)
    peak = max(e for _, e in env)
    onset = next((t for t, e in env if e >= peak + ONSET_DB), None)
    last = max((t for t, e in env if e >= peak + SUSTAIN_DB), default=0.0)
    return onset, last, len(x) * 1000 / rate


def transients(x, rate, ratio=CLICK_RATIO):
    """Item 5: ms of 5 ms windows whose crest (their peak over the median 5 ms RMS within +-100 ms) is more than
    [ratio] x the median crest there. A click's peak stands far above the breath noise around it."""
    w = max(1, rate * 5 // 1000)
    h = max(1, w // 2)
    rmss, peaks, starts = [], [], []
    for s in range(0, len(x) - w + 1, h):
        seg = x[s:s + w]
        rmss.append(math.sqrt(sum(v * v for v in seg) / w))
        peaks.append(max(abs(v) for v in seg))
        starts.append(s)
    span = max(1, int(0.1 * rate / h))

    def local(values, i):
        part = sorted(values[max(0, i - span):min(len(values), i + span + 1)])
        return part[len(part) // 2]
    crests = []
    for i in range(len(peaks)):
        m = local(rmss, i)
        crests.append(peaks[i] / m if m > 1e-9 else 0.0)
    marks = []
    for i, c in enumerate(crests):
        med = local(crests, i)
        if med > 0 and c > ratio * med:
            marks.append((starts[i] + w / 2) * 1000 / rate)
    return marks


# ---------------------------------------------------------------- fetch

def load_sources():
    with open(SOURCES, encoding="utf-8") as f:
        return json.load(f)


def fetch(src_dir, record):
    os.makedirs(src_dir, exist_ok=True)
    doc = load_sources()
    changed = False
    for s in doc["sources"]:
        path = os.path.join(src_dir, f"{s['id']}.wav")
        if not os.path.exists(path):
            last = None
            for attempt in range(3):
                try:
                    req = urllib.request.Request(s["file"], headers={"User-Agent": "kinetry-ci-breath/1"})
                    with urllib.request.urlopen(req, timeout=120) as r, open(path + ".part", "wb") as f:
                        shutil.copyfileobj(r, f)
                    os.replace(path + ".part", path)
                    last = None
                    break
                except OSError as e:
                    last = e
                    time.sleep(5 * (attempt + 1))
            if last is not None:
                raise SystemExit(f"{s['id']}: download failed: {last}")
        with open(path, "rb") as f:
            if f.read(4) != b"RIFF":
                os.remove(path)
                raise SystemExit(f"{s['id']}: {s['file']} is not a WAV (the pinned URL must be a direct file)")
        got = sha256_of(path)
        if s.get("sha256") is None:
            if not record:
                raise SystemExit(f"{s['id']}: no sha256 pin (run with --record once)")
            s["sha256"] = got
            changed = True
            print(f"{s['id']}: recorded {got}")
        elif s["sha256"] != got:
            raise SystemExit(f"{s['id']}: sha256 {got} != pinned {s['sha256']}")
        rate, ch = read_wav(path)
        print(f"{s['id']}: {rate} Hz, {len(ch)} ch, {len(ch[0]) / rate:.2f} s, sha256 ok")
    if changed:
        with open(SOURCES, "w", encoding="utf-8") as f:
            json.dump(doc, f, indent=2, ensure_ascii=False)
            f.write("\n")


def page_text(html):
    """A page's visible text: tags and scripts dropped, entities decoded, spaces collapsed (stdlib only)."""
    import html as h
    import re
    html = re.sub(r"(?is)<(script|style)[^>]*>.*?</\1>", " ", html)
    text = h.unescape(re.sub(r"(?s)<[^>]+>", " ", html))
    return re.sub(r"\s+", " ", text).strip()


def licence_check(strict):
    """Fix round 1 (L2): every source page must still state its pinned licence string, word for word (spaces and
    tags aside). Prints the matching line; a page without it warns, or fails with [strict] (publish)."""
    missing = []
    for s in load_sources()["sources"]:
        try:
            req = urllib.request.Request(s["page"], headers={"User-Agent": "kinetry-ci-breath/1"})
            with urllib.request.urlopen(req, timeout=60) as r:
                text = page_text(r.read().decode("utf-8", "replace"))
        except OSError as e:
            print(f"{s['id']}: {s['page']} unreachable: {e}")
            missing.append(s["id"])
            continue
        want = " ".join(s["licence"].split())
        at = text.find(want)
        if at < 0:
            # The page may split the string over two elements: both halves, in order, within 200 characters.
            head, _, tail = want.partition(": ")
            i = text.find(head)
            j = text.find(tail, i + len(head)) if i >= 0 and tail else -1
            if i >= 0 and 0 <= j - i <= 200:
                at = i
        if at < 0:
            print(f"{s['id']}: licence string NOT found on {s['page']}: {want!r}")
            missing.append(s["id"])
        else:
            print(f"{s['id']}: licence ok on {s['page']} ({time.strftime('%Y-%m-%d', time.gmtime())}): "
                  f"...{text[max(0, at - 60):at + len(want) + 60]}...")
    if missing and strict:
        raise SystemExit(f"licence check failed for {missing}")


def source_mono(src_dir, sid):
    rate, ch = read_wav(os.path.join(src_dir, f"{sid}.wav"))
    if rate != SRC_RATE:
        raise SystemExit(f"{sid}: {rate} Hz, expected {SRC_RATE}")
    x, how, r = to_mono(ch, rate)
    return x, how, r


# ---------------------------------------------------------------- propose (auto segmentation, never shipped as is)

def segments(x, rate, frame_ms=20, on_db=12.0, off_db=6.0, min_ms=300, gap_ms=120):
    f = rate * frame_ms // 1000
    lv = []
    for s in range(0, len(x) - f + 1, f):
        seg = x[s:s + f]
        lv.append(10 * math.log10(max(1e-24, sum(v * v for v in seg) / f)))
    floor = sorted(lv)[len(lv) // 10]
    segs, cur = [], None
    for i, v in enumerate(lv):
        if cur is None and v > floor + on_db:
            cur = [i, i]
        elif cur is not None:
            if v > floor + off_db:
                cur[1] = i
            else:
                segs.append(cur)
                cur = None
    if cur:
        segs.append(cur)
    merged = []
    for s in segs:
        if merged and (s[0] - merged[-1][1]) * frame_ms < gap_ms:
            merged[-1][1] = s[1]
        else:
            merged.append(list(s))
    out = []
    for a, b in merged:
        if (b - a + 1) * frame_ms < min_ms:
            continue
        e = [10 ** (lv[i] / 10) for i in range(a, b + 1)]
        tot = sum(e)
        centroid = sum(k * v for k, v in enumerate(e)) / tot / max(1, len(e) - 1)
        out.append({"startMs": a * frame_ms, "endMs": (b + 1) * frame_ms, "peakDb": round(max(lv[a:b + 1]), 1),
                    "centroid": round(centroid, 3)})
    return out, floor


def propose(src_dir, out_dir):
    os.makedirs(os.path.join(out_dir, "proposals"), exist_ok=True)
    report = {}
    for s in load_sources()["sources"]:
        x, how, r = source_mono(src_dir, s["id"])
        x = highpass(x, SRC_RATE)
        segs, floor = segments(x, SRC_RATE)
        # Alternation: pick the in/out parity that best fits "an inhale peaks late, an exhale early".
        score = sum((g["centroid"] - 0.5) * (1 if k % 2 == 0 else -1) for k, g in enumerate(segs))
        for k, g in enumerate(segs):
            g["guess"] = ("in" if (k % 2 == 0) == (score >= 0) else "out")
            seg = x[g["startMs"] * SRC_RATE // 1000:g["endMs"] * SRC_RATE // 1000]
            write_wav16(os.path.join(out_dir, "proposals", f"{s['id']}-{k:02d}-{g['guess']}.wav"), SRC_RATE, seg)
        report[s["id"]] = {"mono": how, "lr": round(r, 3), "floorDb": round(floor, 1), "segments": segs}
        print(f"{s['id']}: {len(segs)} segments, floor {floor:.1f} dB")
    with open(os.path.join(out_dir, "proposals.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, indent=1)


# ---------------------------------------------------------------- build

def load_cuts():
    with open(CUTS, encoding="utf-8") as f:
        return json.load(f)


def make_take(x48, cut):
    """One take: cut (with pre-roll for the filters), HPF 80 Hz, 48 -> 24 kHz, shelf, fades, A-normalised."""
    pre = SRC_RATE * 300 // 1000
    a = cut["startMs"] * SRC_RATE // 1000
    b = cut["endMs"] * SRC_RATE // 1000
    lo = max(0, a - pre)
    seg = highpass(x48[lo:b + DECIM_TAPS], SRC_RATE)
    y = decimate2(seg)
    skip = (a - lo) // 2
    y = y[skip:skip + (b - a) // 2]
    y = high_shelf(y, OUT_RATE, 5000.0, cut.get("shelfDb", 0.0))
    y = low_shelf(y, OUT_RATE, LOW_SHELF_HZ, cut.get("lowShelfDb", 0.0 if cut["kind"] == "exert" else LOW_SHELF_DB))
    y = fade(y, OUT_RATE, cut.get("fadeInMs", FADE_MS), cut.get("fadeOutMs", FADE_MS))
    gain_db = TARGET_A_DB - loudest_a_db(y, OUT_RATE)
    pk = max(abs(v) for v in y)
    if db(pk) + gain_db > PEAK_DB:
        gain_db = PEAK_DB - db(pk)
    g = 10 ** (gain_db / 20)
    return [v * g for v in y], gain_db


def check_take(y, cut):
    """The CI checks of one take; returns (problems, facts)."""
    problems = []
    onset, last, length = audibility(y, OUT_RATE)
    middle = [m for m in transients(y, OUT_RATE) if ATTACK_MS <= m <= length - TAIL_MS]
    if cut["kind"] != "exert":
        if onset is None or onset > ONSET_MS:
            problems.append(f"onset {onset} ms > {ONSET_MS}")
        if last < length - TAIL_MS:
            problems.append(f"below {SUSTAIN_DB} dB from {last:.0f} ms (< {length - TAIL_MS:.0f})")
    if middle:
        problems.append(f"transients in the middle at {[round(m) for m in middle]} ms")
    hf = hf_share(y, OUT_RATE)
    if cut["kind"] == "exert" and hf > HF_MAX_EXERT:
        problems.append(f"{hf:.0%} of the energy above {HF_HZ:.0f} Hz (> {HF_MAX_EXERT:.0%}: hiss)")
    level = loudest_a_db(y, OUT_RATE)
    if abs(level - TARGET_A_DB) > 0.2 and db(max(abs(v) for v in y)) < PEAK_DB - 0.01:
        problems.append(f"level {level:.2f} dB(A) != {TARGET_A_DB}")
    facts = {"lengthMs": round(length), "onsetMs": None if onset is None else round(onset), "sustainMs": round(last),
             "levelA": round(level, 2), "peakDb": round(db(max(abs(v) for v in y)), 2), "transients": len(middle),
             "hf5k": round(hf, 4)}
    return problems, facts


def build(src_dir, out_dir):
    cuts = load_cuts()
    wav_dir = os.path.join(out_dir, "wav")
    os.makedirs(wav_dir, exist_ok=True)
    cache = {}
    report, bad = [], []
    for cut in cuts["takes"]:
        sid = cut["source"]
        if sid not in cache:
            cache[sid] = source_mono(src_dir, sid)[0]
        y, gain = make_take(cache[sid], cut)
        problems, facts = check_take(y, cut)
        write_wav16(os.path.join(wav_dir, f"{cut['id']}.wav"), OUT_RATE, y)
        facts.update({"id": cut["id"], "gainDb": round(gain, 2), "problems": problems})
        report.append(facts)
        print(f"{cut['id']}: {facts}")
        if problems:
            bad.append(cut["id"])
    with open(os.path.join(out_dir, "build-report.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, indent=1)
    if bad:
        raise SystemExit(f"takes failing the checks: {bad}")


def encode(out_dir, oggenc="oggenc"):
    wav_dir, ogg_dir = os.path.join(out_dir, "wav"), os.path.join(out_dir, "ogg")
    os.makedirs(ogg_dir, exist_ok=True)
    ver = subprocess.run([oggenc, "--version"], check=True, capture_output=True, text=True).stdout.strip()
    total = 0
    cuts = load_cuts()
    for cut in cuts["takes"]:
        src, dst = os.path.join(wav_dir, f"{cut['id']}.wav"), os.path.join(ogg_dir, f"{cut['id']}.ogg")
        subprocess.run([oggenc, "-Q", "-q", "0", "--serial", "1", "-o", dst, src], check=True)
        if cut.get("ship"):
            total += os.path.getsize(dst)
    libs = " ".join(l.strip() for l in open(ENCODER_PINS, encoding="utf-8") if l.strip() and not l.startswith("#"))
    with open(os.path.join(out_dir, "encoder.txt"), "w", encoding="utf-8") as f:
        f.write(f"{ver} ({libs})\n")
    print(f"{ver}; shipped OGGs {total} B (cap {SIZE_CAP})")
    if total > SIZE_CAP:
        raise SystemExit(f"shipped OGGs {total} B > {SIZE_CAP}")


def hashes(out_dir):
    res = {}
    for sub in ("wav", "ogg"):
        d = os.path.join(out_dir, sub)
        if os.path.isdir(d):
            for name in sorted(os.listdir(d)):
                res[f"{sub}/{name}"] = sha256_of(os.path.join(d, name))
    return res


def inputs_hash():
    """What the shipped bytes are built from (cuts, sources, this script, the encoder pins): fix round 1 (S3)."""
    h = hashlib.sha256()
    for path in (CUTS, SOURCES, os.path.abspath(__file__), ENCODER_PINS):
        with open(path, "rb") as f:
            h.update(os.path.basename(path).encode() + b"\0" + f.read() + b"\0")
    return h.hexdigest()


def pinned():
    """(INPUTS, {id: sha256}) from BreathPins.kt as last published."""
    import re
    kt = open(PINS_KT, encoding="utf-8").read()
    m = re.search(r'const val INPUTS = "([0-9a-f]*)"', kt)
    pins = dict(re.findall(r'BreathTake\("([^"]+)", [^)]*?"([0-9a-f]{64})"\)', kt))
    return (m.group(1) if m else None), pins


def verify(out_dir):
    """Fix round 1 (S3): with the inputs last published (BreathPins.INPUTS), the rebuilt shipped OGGs must be
    byte-identical to the pins; else fail (only a publish may re-pin). Changed inputs just say so."""
    inputs, pins = pinned()
    now = inputs_hash()
    if inputs != now:
        print(f"inputs changed since the last publish ({inputs} -> {now}): publish re-pins")
        return
    bad = []
    for cut in load_cuts()["takes"]:
        if not cut.get("ship"):
            continue
        got = sha256_of(os.path.join(out_dir, "ogg", f"{cut['id']}.ogg"))
        if pins.get(cut["id"]) != got:
            bad.append(f"{cut['id']}: {got} != pinned {pins.get(cut['id'])}")
    if bad:
        raise SystemExit("the build no longer reproduces the shipped takes:\n" + "\n".join(bad))
    print(f"reproduces the {len(pins)} shipped pins")


# ---------------------------------------------------------------- publish (into the app)

def kt_str(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def publish(out_dir):
    cuts = load_cuts()
    sources = {s["id"]: s for s in load_sources()["sources"]}
    report = {r["id"]: r for r in json.load(open(os.path.join(out_dir, "build-report.json"), encoding="utf-8"))}
    ogg_dir = os.path.join(out_dir, "ogg")
    for d in (APP_ASSETS, DEBUG_ASSETS):
        if os.path.isdir(d):
            shutil.rmtree(d)
        os.makedirs(d)
    shipped, candidates = [], []
    for cut in cuts["takes"]:
        src = os.path.join(ogg_dir, f"{cut['id']}.ogg")
        dst = os.path.join(APP_ASSETS if cut.get("ship") else DEBUG_ASSETS, f"{cut['id']}.ogg")
        shutil.copyfile(src, dst)
        r = report[cut["id"]]
        entry = {"id": cut["id"], "kind": cut["kind"], "voice": cut.get("voice", "deeper"), "source": cut["source"],
                 "cutMs": [cut["startMs"], cut["endMs"]], "lengthMs": r["lengthMs"], "levelA": r["levelA"],
                 "peakDb": r["peakDb"], "gainDb": r["gainDb"], "bytes": os.path.getsize(dst), "sha256": sha256_of(dst),
                 "shipped": bool(cut.get("ship")), "note": cut.get("note", "")}
        (shipped if cut.get("ship") else candidates).append(entry)
    # Fix round 1 (N4): the manifest is read by nothing on the phone (BreathPins has it all), so it stays here.
    with open(MANIFEST, "w", encoding="utf-8") as f:
        json.dump({"takes": shipped}, f, indent=1)
        f.write("\n")
    with open(os.path.join(DEBUG_ASSETS, "candidates.json"), "w", encoding="utf-8") as f:
        json.dump({"takes": shipped + candidates}, f, indent=1)
        f.write("\n")
    lines = [
        "// Generated by tools/sounds/breath/process.py publish (CI, breath-sounds.yml). Do not edit by hand.",
        "package app.klabs.kinetry.core.cue",
        "",
        "/** The shipped Real breath takes (assets/breath/<id>.ogg, 24 kHz mono Vorbis) and their SHA-256 pins. */",
        "object BreathPins {",
        f"    const val ENCODER = {kt_str(open(os.path.join(out_dir, 'encoder.txt'), encoding='utf-8').read().strip())}",
        "",
        "    /** SHA-256 of what these bytes were built from (cuts, sources, process.py, encoder pins): CI's verify step. */",
        f"    const val INPUTS = {kt_str(inputs_hash())}",
        "",
        "    val TAKES: List<BreathTake> = listOf(",
    ]
    for e in shipped:
        kind = {"in": "IN", "out": "OUT", "exert": "EXERT"}[e["kind"]]
        lines.append(f"        BreathTake({kt_str(e['id'])}, BreathTake.Kind.{kind}, BreathVoice.{e['voice'].upper()}, "
                     f"{e['lengthMs']}L, {kt_str(e['sha256'])}),")
    lines += ["    )", "}", ""]
    with open(PINS_KT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    notice = ["# Real breath takes: provenance (generated)", "",
              "Every take is cut from a recording by Joseph Sardin on BigSoundBank, CC0 (public domain): "
              "\"Free and royalty-free\". No voice, words or names; adults only.", "",
              "| Take | Shipped | Source | Page | Cut (ms) | Licence |", "|---|---|---|---|---|---|"]
    for e in shipped + candidates:
        s = sources[e["source"]]
        notice.append(f"| {e['id']} | {'yes' if e['shipped'] else 'debug only'} | {s['title']} ({s['author']}) | "
                      f"{s['page']} | {e['cutMs'][0]}-{e['cutMs'][1]} | {s['licence']} |")
    with open(NOTICE, "w", encoding="utf-8") as f:
        f.write("\n".join(notice) + "\n")
    print(f"published {len(shipped)} shipped, {len(candidates)} candidates")


def main(argv=None):
    p = argparse.ArgumentParser()
    p.add_argument("cmd", choices=["fetch", "licence", "propose", "build", "encode", "hashes", "verify", "publish"])
    p.add_argument("--dir", default=os.path.join(HERE, ".src"))
    p.add_argument("--out", default=os.path.join(HERE, "out"))
    p.add_argument("--record", action="store_true")
    p.add_argument("--strict", action="store_true")
    a = p.parse_args(argv)
    if a.cmd == "fetch":
        fetch(a.dir, a.record)
    elif a.cmd == "licence":
        licence_check(a.strict)
    elif a.cmd == "verify":
        verify(a.out)
    elif a.cmd == "propose":
        propose(a.dir, a.out)
    elif a.cmd == "build":
        build(a.dir, a.out)
    elif a.cmd == "encode":
        encode(a.out)
    elif a.cmd == "hashes":
        json.dump(hashes(a.out), sys.stdout, indent=1, sort_keys=True)
        print()
    elif a.cmd == "publish":
        publish(a.out)


if __name__ == "__main__":
    main()
