#!/usr/bin/env python3
"""Kinetry's cue sounds, made from nothing but maths (Python standard library only).

Every cue is in one key, A major pentatonic (A, B, C#, E, F#; B is heard only as the bowl's in-key overtone), voiced with modal/additive synthesis:
inharmonic partials with their own decays, a 2-5 ms soft mallet transient, a slight pitch fall after the
strike and a short synthetic room tail. Each sound is normalised to a loudness target (BS.1770 K-weighted,
momentary maximum over 400 ms) with the true peak kept at or under -1.7 dBTP in the WAV, so the OGG still
decodes at or under -1 dBTP after Vorbis (encode() checks this). No "healing frequencies": every pitch is
a plain equal-tempered note of the key, and every strong overtone is one too.

    python3 -I tools/sounds/gen_sounds.py            # write the WAVs, the OGGs and the hash list
    python3 -I tools/sounds/gen_sounds.py --check    # CI: the WAVs still hash as committed, no cue clicks,
                                                     # and (with ffmpeg) the OGGs decode under the ceiling

The WAVs are bit-exact (seeded noise, no wall clock) on Linux/CI, so CI checks their SHA-256 against
tools/sounds/wav-sha256.txt. The OGG Vorbis files in app/src/main/res/raw are committed as made, because
Vorbis output differs between encoder versions; encoding needs ffmpeg with libvorbis, checking does not.
The sounds are ours (made by this script) and carry no third-party licence.

The hashes depend on libm's sin/exp rounding: regenerate on Linux (as CI runs), not on macOS or Windows.
"""

import hashlib
import math
import os
import shutil
import struct
import subprocess
import sys
import tempfile
import wave

RATE = 48_000
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RAW = os.path.join(ROOT, "app", "src", "main", "res", "raw")
HASHES = os.path.join(ROOT, "tools", "sounds", "wav-sha256.txt")

# The key: equal-tempered A major pentatonic.
A3, E4, A4, CS5, E5, FS5, A5, B5, CS6, E6 = 220.0, 329.628, 440.0, 554.365, 659.255, 739.989, 880.0, 987.767, 1108.731, 1318.510

# Timbres: (frequency ratio, amplitude, decay time constant in s).
WOOD = [(1.0, 1.0, 0.022), (2.32, 0.42, 0.011), (4.25, 0.18, 0.006)]
MARIMBA = [(1.0, 1.0, 0.16), (3.93, 0.32, 0.045), (9.61, 0.10, 0.012)]
BELL = [(1.0, 1.0, 0.42), (2.0, 0.38, 0.30), (2.76, 0.46, 0.22), (5.40, 0.20, 0.09), (8.93, 0.07, 0.05)]
SOFT_BELL = [(1.0, 1.0, 0.30), (2.0, 0.22, 0.20), (2.76, 0.26, 0.14), (5.40, 0.08, 0.06)]
# The bowl's strongest partial is the 3rd harmonic (a 12th up: A3 -> E5, E4 -> B5, both in the key), so on a
# phone speaker, which drops the fundamental, the heard pitch is still a note of the key. The inharmonic
# colour sits in weaker partials (<= 0.4).
BOWL = [(1.0, 0.55, 1.6), (3.0, 1.0, 1.1), (5.15, 0.3, 0.7), (8.43, 0.12, 0.45)]


class Rng:
    """A tiny seeded generator (xorshift32), so the noise is the same on every machine."""

    def __init__(self, seed):
        self.s = seed & 0xFFFFFFFF or 1

    def next(self):
        s = self.s
        s ^= (s << 13) & 0xFFFFFFFF
        s ^= s >> 17
        s ^= (s << 5) & 0xFFFFFFFF
        self.s = s
        return s / 0xFFFFFFFF * 2.0 - 1.0


def silence(seconds):
    return [0.0] * int(round(seconds * RATE))


# The notes (start, end in samples) of the cue being made, for the click check: mix_into() records each one.
NOTES = []


def mix_into(buf, sig, at_s, gain=1.0):
    start = int(round(at_s * RATE))
    NOTES.append((start, start + len(sig)))
    need = start + len(sig)
    if need > len(buf):
        buf.extend([0.0] * (need - len(buf)))
    for i, v in enumerate(sig):
        buf[start + i] += v * gain


def strike(freq, partials, dur, seed, attack_ms=3.0, fall_cents=-14.0, fall_s=0.06, click=0.10, beat_hz=0.0, glide_cents=0.0, release_ms=20.0):
    """One struck note: partials with their own decays, a raised-cosine attack, a pitch fall after the
    strike (or a slow glide), and a few ms of soft noise as the mallet's contact. The last [release_ms]
    fall away on a raised cosine (a damped bar, not a cut), so a note that still rings when it ends inside
    a longer cue doesn't click."""
    n = int(round(dur * RATE))
    out = [0.0] * n
    atk = max(1, int(attack_ms / 1000 * RATE))
    for k, (ratio, amp, tau) in enumerate(partials):
        phase = 0.0
        phase2 = 0.37 * k
        f0 = freq * ratio
        for i in range(n):
            t = i / RATE
            cents = fall_cents * math.exp(-t / fall_s) + glide_cents * min(1.0, t / max(dur, 1e-6))
            f = f0 * 2.0 ** (cents / 1200.0)
            phase += 2 * math.pi * f / RATE
            v = math.sin(phase)
            if beat_hz:
                # A second, slightly detuned partial: the slow "wah" of a bowl.
                phase2 += 2 * math.pi * (f + beat_hz * (1 + 0.3 * k)) / RATE
                v = 0.5 * (v + math.sin(phase2))
            env = math.exp(-t / tau)
            if i < atk:
                env *= 0.5 - 0.5 * math.cos(math.pi * i / atk)
            out[i] += amp * env * v
    if click:
        rng = Rng(seed)
        clen = int(0.004 * RATE)
        lp = 0.0
        for i in range(min(clen, n)):
            # One-pole low-passed noise under a raised-cosine window: a soft contact, not a hiss.
            lp += 0.35 * (rng.next() - lp)
            w = 0.5 - 0.5 * math.cos(2 * math.pi * i / clen)
            out[i] += click * w * lp
    rel = min(n, int(release_ms / 1000 * RATE))
    for i in range(rel):
        out[n - rel + i] *= 0.5 + 0.5 * math.cos(math.pi * (i + 1) / rel)
    return out


def room(sig, wet=0.14, decay=0.28, seed=7):
    """A short synthetic room: four damped combs into two allpasses (Schroeder), mixed under the dry note."""
    tail = int(decay * RATE * 1.2)
    x = sig + [0.0] * tail
    n = len(x)
    wet_buf = [0.0] * n
    for d_ms in (29.7, 37.1, 41.1, 43.7):
        d = int(d_ms / 1000 * RATE)
        g = 10 ** (-3 * d / (decay * RATE))
        buf = [0.0] * d
        lp = 0.0
        idx = 0
        for i in range(n):
            y = buf[idx]
            lp = 0.6 * y + 0.4 * lp
            buf[idx] = x[i] + g * lp
            idx = (idx + 1) % d
            wet_buf[i] += y * 0.25
    for d_ms, g in ((5.0, 0.7), (1.7, 0.7)):
        d = int(d_ms / 1000 * RATE)
        buf = [0.0] * d
        idx = 0
        for i in range(n):
            b = buf[idx]
            y = -g * wet_buf[i] + b
            buf[idx] = wet_buf[i] + g * y
            idx = (idx + 1) % d
            wet_buf[i] = y
    return [x[i] + wet * wet_buf[i] for i in range(n)]


def fit(sig, dur, fade_s=0.03):
    """Exactly [dur] seconds, with a raised-cosine fade at the end so nothing clicks."""
    n = int(round(dur * RATE))
    out = (sig + [0.0] * n)[:n]
    f = min(int(fade_s * RATE), n)
    for i in range(f):
        out[n - f + i] *= 0.5 + 0.5 * math.cos(math.pi * i / f)
    # A 1 ms fade-in too, against a DC step at the very start.
    for i in range(min(48, n)):
        out[i] *= i / 48
    return out


# ---------------------------------------------------------------- the cues

def tick():
    s = strike(E6, WOOD, 0.09, seed=11, attack_ms=2.0, fall_cents=-25.0, fall_s=0.02, click=0.16)
    return fit(room(s, wet=0.08, decay=0.12), 0.09, fade_s=0.02)


def go():
    b = silence(0.0)
    mix_into(b, strike(A5, MARIMBA, 0.20, seed=21), 0.0, 0.8)
    mix_into(b, strike(E6, MARIMBA, 0.27, seed=22), 0.07, 1.0)
    # 340 ms, so the marimba's tail dies into the fade instead of being cut.
    return fit(room(b), 0.34, fade_s=0.06)


def rest_end():
    b = silence(0.0)
    for k, (f, at) in enumerate(((A4, 0.0), (CS5, 0.1), (E5, 0.2))):
        mix_into(b, strike(f, MARIMBA, 0.26, seed=31 + k), at, 0.8 + 0.1 * k)
    return fit(room(b), 0.48, fade_s=0.08)


def set_done():
    b = silence(0.0)
    mix_into(b, strike(A5, BELL, 0.5, seed=41, attack_ms=3.0, click=0.06), 0.0, 1.0)
    mix_into(b, strike(CS6, BELL, 0.48, seed=42, attack_ms=3.0, click=0.0), 0.012, 0.6)
    return fit(room(b, wet=0.16), 0.52, fade_s=0.06)


# A soft marimba-bell: rounder than wood, so the side switch never sounds like one more tick.
TURN = [(1.0, 1.0, 0.12), (2.0, 0.30, 0.08), (3.93, 0.16, 0.035)]


def side_switch():
    """A falling two-note "turn" (A5 -> F#5), 120 ms apart like its two haptic taps: its own timbre and
    contour, a soft attack (low crest, so the peak limiter leaves it its loudness)."""
    b = silence(0.0)
    mix_into(b, strike(A5, TURN, 0.20, seed=51, attack_ms=4.0, click=0.03), 0.0, 1.0)
    mix_into(b, strike(FS5, TURN, 0.20, seed=52, attack_ms=4.0, click=0.03), 0.12, 1.0)
    return fit(room(b, wet=0.12, decay=0.18), 0.32, fade_s=0.05)


def pr():
    """Bells from the first note, a fast 50 ms roll up from E5: within 100 ms it is not rest_end."""
    b = silence(0.0)
    for k, (f, at) in enumerate(((E5, 0.0), (A5, 0.05), (CS6, 0.10), (E6, 0.15))):
        mix_into(b, strike(f, BELL, 0.55, seed=61 + k, attack_ms=3.0, click=0.05 if k == 0 else 0.0), at, 0.7 + 0.08 * k)
    return fit(room(b, wet=0.16), 0.72, fade_s=0.08)


def finish():
    b = silence(0.0)
    for k, f in enumerate((A4, CS5, E5, A5)):
        mix_into(b, strike(f, BELL, 1.1, seed=71 + k, attack_ms=4.0, click=0.05 if k == 0 else 0.0), 0.025 * k, 0.8)
    return fit(room(b, wet=0.2, decay=0.4), 1.2, fade_s=0.15)


def halfway():
    s = strike(E5, SOFT_BELL, 0.40, seed=81, attack_ms=5.0, click=0.04)
    return fit(room(s, wet=0.16), 0.42, fade_s=0.06)


def inhale():
    """E4 bowl (heard as B5): it rises about 70 cents into its note over the first ~0.4 s."""
    s = strike(E4, BOWL, 1.5, seed=91, attack_ms=60.0, fall_cents=-70.0, fall_s=0.13, click=0.0, beat_hz=1.3)
    return fit(room(s, wet=0.2, decay=0.45), 1.5, fade_s=0.3)


def exhale():
    """A3 bowl (heard as E5): it falls about 70 cents into its note over the first ~0.4 s."""
    s = strike(A3, BOWL, 1.5, seed=101, attack_ms=60.0, fall_cents=70.0, fall_s=0.13, click=0.0, beat_hz=1.1)
    return fit(room(s, wet=0.2, decay=0.45), 1.5, fade_s=0.3)


# name -> (maker, length in ms, loudness target in LUFS, momentary maximum). Keep the lengths in step with
# CueSound in core/src/main/kotlin/app/klabs/kinetry/core/cue/CueSound.kt (a test compares them).
CUES = {
    "tick": (tick, 90, -21.5),
    "go": (go, 340, -14.0),
    "rest_end": (rest_end, 480, -15.0),
    "set_done": (set_done, 520, -15.0),
    "side_switch": (side_switch, 320, -15.5),
    "pr": (pr, 720, -15.0),
    "finish": (finish, 1200, -16.0),
    "halfway": (halfway, 420, -20.0),
    "inhale": (inhale, 1500, -21.0),
    "exhale": (exhale, 1500, -22.0),
}


# ---------------------------------------------------------------- loudness

def biquad(x, b, a):
    y = [0.0] * len(x)
    x1 = x2 = y1 = y2 = 0.0
    for i, v in enumerate(x):
        o = b[0] * v + b[1] * x1 + b[2] * x2 - a[1] * y1 - a[2] * y2
        x2, x1, y2, y1 = x1, v, y1, o
        y[i] = o
    return y


def momentary_max(sig, window_s=0.4):
    """BS.1770 K-weighted loudness, the loudest 400 ms window (100 ms hop); a short cue is measured in a
    400 ms window, as a meter would read it. [window_s] 0.1 is closer to how the ear hears a 90 ms tick."""
    k = biquad(sig, (1.53512485958697, -2.69169618940638, 1.19839281085285), (1.0, -1.69065929318241, 0.73248077421585))
    k = biquad(k, (1.0, -2.0, 1.0), (1.0, -1.99004745483398, 0.99007225036621))
    win, hop = int(window_s * RATE), int(min(0.1, window_s / 4) * RATE)
    k = k + [0.0] * max(0, win - len(k))
    sq = [v * v for v in k]
    best = 1e-12
    for start in range(0, len(sq) - win + 1, hop):
        best = max(best, sum(sq[start:start + win]) / win)
    return -0.691 + 10 * math.log10(best)


SINC_TAPS = 12

# The WAV's true-peak ceiling; Vorbis adds up to about 0.5 dB, and the decoded OGG must stay <= -1 dBTP.
WAV_CEILING_DBTP = -1.7
OGG_CEILING_DBTP = -1.0

# Structural cues that must sound above the tick right before them, on both the 100 ms and 400 ms metric.
ABOVE_TICK_LU = {"side_switch": 2.0, "go": 2.0, "rest_end": 2.0}


def true_peak(sig):
    """The peak between samples too: 4x oversampling with a Hann-windowed sinc."""
    peak = max(abs(v) for v in sig)
    n = len(sig)
    for phase in (0.25, 0.5, 0.75):
        taps = []
        for j in range(-SINC_TAPS + 1, SINC_TAPS + 1):
            x = j - phase
            w = 0.5 + 0.5 * math.cos(math.pi * x / SINC_TAPS)
            taps.append((j, w * (math.sin(math.pi * x) / (math.pi * x))))
        for i in range(n):
            acc = 0.0
            for j, c in taps:
                m = i + j
                if 0 <= m < n:
                    acc += sig[m] * c
            if abs(acc) > peak:
                peak = abs(acc)
    return peak


# ---------------------------------------------------------------- clicks

LPC_ORDER = 16
LPC_HISTORY = 480   # 10 ms of past samples to fit the predictor on
LPC_BLOCK = 48      # refit every 1 ms
ONSET_GUARD = int(0.006 * RATE)  # the mallet's own noise in the first 6 ms after a strike is meant to be there
END_WINDOW = int(0.004 * RATE)   # a note's end is checked from 4 ms before to 4 ms after it
STEP_LIMIT_END_DB = -45.0        # no step louder than this at a note's end, re the cue's peak
STEP_LIMIT_DB = -35.0            # nor anywhere else outside a strike (the room's echoes of a mallet sit near -40)


def _lpc(x, order):
    """Autocorrelation-method linear prediction (Levinson-Durbin) on a Hann-windowed frame."""
    n = len(x)
    w = [x[i] * (0.5 - 0.5 * math.cos(2 * math.pi * (i + 0.5) / n)) for i in range(n)]
    r = [sum(w[i] * w[i + k] for i in range(n - k)) for k in range(order + 1)]
    if r[0] <= 1e-20:
        return None
    r[0] *= 1.0 + 1e-9
    a = [0.0] * (order + 1)
    err = r[0]
    for m in range(1, order + 1):
        acc = r[m] - sum(a[j] * r[m - j] for j in range(1, m))
        k = acc / err
        nxt = a[:]
        nxt[m] = k
        for j in range(1, m):
            nxt[j] = a[j] - k * a[m - j]
        a = nxt
        err *= 1.0 - k * k
        if err <= 1e-20:
            break
    return a


def steps(sig, notes):
    """Steps a smooth signal would not make: the residual of a short-term linear predictor fitted on the
    10 ms before each 1 ms block, in dB re the cue's peak. A note cut dead while it still rings shows up as a
    broadband spike. Returns (worst at a note's end, where; worst elsewhere, where), dB and seconds; the
    first 6 ms after each strike onset (and the file's start) are skipped, since a strike is a step on purpose."""
    peak = max(abs(v) for v in sig) or 1.0
    guard, ends = set(), set()
    for start, end in list(notes) + [(0, 0)]:
        guard.update(range(start, start + ONSET_GUARD))
        if 0 < end < len(sig):
            ends.update(range(end - END_WINDOW, end + END_WINDOW))
    worst = [0.0, 0.0, 0.0, 0.0]
    for b in range(LPC_HISTORY, len(sig), LPC_BLOCK):
        a = _lpc(sig[b - LPC_HISTORY:b], LPC_ORDER)
        if a is None:
            continue
        for n in range(b, min(b + LPC_BLOCK, len(sig))):
            if n in guard:
                continue
            e = abs(sig[n] - sum(a[k] * sig[n - k] for k in range(1, LPC_ORDER + 1)))
            j = 0 if n in ends else 2
            if e > worst[j]:
                worst[j], worst[j + 1] = e, n / RATE
    db = lambda e: 20 * math.log10(max(e, 1e-12) / peak)
    return db(worst[0]), worst[1], db(worst[2]), worst[3]


def normalise(sig, target_lufs):
    gain = 10 ** ((target_lufs - momentary_max(sig)) / 20)
    sig = [v * gain for v in sig]
    tp = true_peak(sig)
    ceiling = 10 ** (WAV_CEILING_DBTP / 20)
    if tp > ceiling:
        sig = [v * ceiling / tp for v in sig]
    return sig


def to_pcm(sig):
    return b"".join(struct.pack("<h", max(-32768, min(32767, int(round(v * 32767))))) for v in sig)


def write_wav(path, pcm):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(pcm)


def build(out_dir, report=False):
    """Writes every cue's WAV into [out_dir]; returns {name: sha256}."""
    hashes = {}
    loud = {}
    for name, (make, ms, lufs) in CUES.items():
        NOTES.clear()
        sig = make()
        assert len(sig) == ms * RATE // 1000, (name, len(sig))
        sig = normalise(sig, lufs)
        at_end, at_end_s, other, other_s = steps(sig, NOTES)
        if report:
            end_txt = f"{at_end:6.1f} dB at {at_end_s:.3f} s" if at_end > -200 else "  (no inner note end)"
            print(f"{name:12s} steps: note ends {end_txt}, elsewhere {other:6.1f} dB at {other_s:.3f} s")
        assert at_end <= STEP_LIMIT_END_DB, f"{name}: a note's end clicks ({at_end:.1f} dB re peak at {at_end_s:.3f} s)"
        assert other <= STEP_LIMIT_DB, f"{name}: a click ({other:.1f} dB re peak at {other_s:.3f} s)"
        pcm = to_pcm(sig)
        path = os.path.join(out_dir, name + ".wav")
        write_wav(path, pcm)
        hashes[name] = hashlib.sha256(pcm).hexdigest()
        if report or name in ABOVE_TICK_LU or name == "tick":
            back = [struct.unpack("<h", pcm[i:i + 2])[0] / 32767 for i in range(0, len(pcm), 2)]
            loud[name] = (momentary_max(back, 0.1), momentary_max(back))
            if report:
                print(f"{name:12s} {ms:5d} ms  {loud[name][1]:6.1f} LUFS(M max)  {loud[name][0]:6.1f} (100 ms)  "
                      f"{20 * math.log10(true_peak(back)):5.1f} dBTP")
    for name, lu in ABOVE_TICK_LU.items():
        for k, metric in enumerate(("100 ms", "400 ms")):
            assert loud[name][k] >= loud["tick"][k] + lu, f"{name} must be {lu} LU above tick ({metric})"
    return hashes


def decoded_true_peak(ffmpeg, ogg):
    decoded = subprocess.run([ffmpeg, "-v", "error", "-i", ogg, "-f", "s16le", "-ac", "1", "-"], check=True, capture_output=True).stdout
    back = [v / 32767 for v in struct.unpack(f"<{len(decoded) // 2}h", decoded)]
    return 20 * math.log10(true_peak(back))


def check_oggs():
    """With ffmpeg on the machine (CI has it), the committed OGGs must decode at or under the ceiling too."""
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        print("ffmpeg not found: decoded OGG peaks not checked", file=sys.stderr)
        return
    for name in CUES:
        tp = decoded_true_peak(ffmpeg, os.path.join(RAW, "cue_" + name + ".ogg"))
        if tp > OGG_CEILING_DBTP:
            sys.exit(f"cue_{name}.ogg decodes at {tp:.2f} dBTP, over {OGG_CEILING_DBTP}")
    print("Decoded OGG peaks are within the ceiling")


def encode(wav_dir):
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        print("ffmpeg not found: WAVs written, OGGs left as they are", file=sys.stderr)
        return
    os.makedirs(RAW, exist_ok=True)
    total = 0
    for name in CUES:
        out = os.path.join(RAW, "cue_" + name + ".ogg")
        subprocess.run(
            [ffmpeg, "-v", "error", "-y", "-i", os.path.join(wav_dir, name + ".wav"), "-map_metadata", "-1",
             "-fflags", "+bitexact", "-flags:a", "+bitexact", "-c:a", "libvorbis", "-q:a", "3", "-ar", str(RATE), "-ac", "1", out],
            check=True,
        )
        total += os.path.getsize(out)
        tp = decoded_true_peak(ffmpeg, out)
        print(f"  cue_{name}.ogg {os.path.getsize(out):6d} B  decoded {tp:5.1f} dBTP")
        if tp > OGG_CEILING_DBTP:
            sys.exit(f"cue_{name}.ogg decodes at {tp:.2f} dBTP, over {OGG_CEILING_DBTP}: lower WAV_CEILING_DBTP")
    print(f"OGG total: {total} bytes ({total / 1024:.1f} KB)")


def main():
    check = "--check" in sys.argv
    with tempfile.TemporaryDirectory() as tmp:
        hashes = build(tmp, report=not check)
        lines = "".join(f"{h}  {n}.wav\n" for n, h in hashes.items())
        if check:
            want = open(HASHES, encoding="utf-8").read()
            missing = [n for n in CUES if not os.path.exists(os.path.join(RAW, "cue_" + n + ".ogg"))]
            if want != lines or missing:
                print("Cue sounds differ from tools/sounds/wav-sha256.txt (run gen_sounds.py and commit):", file=sys.stderr)
                print(lines, file=sys.stderr)
                if missing:
                    print("Missing OGGs: " + ", ".join(missing), file=sys.stderr)
                sys.exit(1)
            print("Cue sounds match")
            check_oggs()
            return
        with open(HASHES, "w", encoding="utf-8") as f:
            f.write(lines)
        encode(tmp)
        if "--keep-wav" in sys.argv:
            keep = os.path.join(ROOT, "tools", "sounds", "build")
            os.makedirs(keep, exist_ok=True)
            for n in CUES:
                shutil.copy(os.path.join(tmp, n + ".wav"), keep)


if __name__ == "__main__":
    main()
