"""Stdlib tests for the breath pipeline (critique B1): python3 -I -m unittest discover -s tools/sounds/breath"""
import json
import math
import os
import random
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import process as P  # noqa: E402


def noise(n, seed=7, amp=0.1):
    r = random.Random(seed)
    return [r.gauss(0, amp) for _ in range(n)]


def sine(hz, rate, n, amp=0.5):
    return [amp * math.sin(2 * math.pi * hz * i / rate) for i in range(n)]


class Decimator(unittest.TestCase):
    def test_stopband_is_60_db_down_above_12_khz(self):
        taps = P.decimator_taps()
        for hz in range(12_000, 24_001, 250):
            self.assertLessEqual(P.response_db(taps, hz, P.SRC_RATE), -60.0, hz)

    def test_passband_is_flat_where_breath_lives(self):
        taps = P.decimator_taps()
        for hz in (100, 1_000, 2_000, 4_000, 8_000):
            self.assertAlmostEqual(P.response_db(taps, hz, P.SRC_RATE), 0.0, delta=0.1)

    def test_a_tone_keeps_its_level_and_halves_its_length(self):
        x = sine(1_000, P.SRC_RATE, 9_600)
        y = P.decimate2(x)
        self.assertEqual(len(y), 4_800)
        mid = y[1_000:3_800]
        rms = math.sqrt(sum(v * v for v in mid) / len(mid))
        self.assertAlmostEqual(P.db(rms), P.db(0.5 / math.sqrt(2)), delta=0.05)


class Loudness(unittest.TestCase):
    def test_a_weighting_is_0_db_at_1_khz_and_low_at_100_hz(self):
        for rate in (24_000, 48_000):
            a1k = P.loudest_db(P.a_weighted(sine(1_000, rate, rate), rate), rate)
            ref = P.loudest_db(sine(1_000, rate, rate), rate)
            self.assertAlmostEqual(a1k, ref, delta=0.1)
            a100 = P.loudest_db(P.a_weighted(sine(100, rate, rate), rate), rate)
            self.assertAlmostEqual(a100 - P.loudest_db(sine(100, rate, rate), rate), -19.1, delta=0.6)

    def test_normaliser_hits_the_target_within_0_2_db(self):
        src = [v * 0.2 for v in noise(48_000 * 2, amp=0.05)]
        cut = {"startMs": 100, "endMs": 1_900, "kind": "in"}
        y, gain = P.make_take(src, cut)
        self.assertAlmostEqual(P.loudest_a_db(y, P.OUT_RATE), P.TARGET_A_DB, delta=0.2)
        self.assertLessEqual(P.db(max(abs(v) for v in y)), P.PEAK_DB + 1e-9)


class Transients(unittest.TestCase):
    def test_finds_an_injected_click(self):
        x = noise(P.OUT_RATE * 2, amp=0.02)
        at = P.OUT_RATE  # 1000 ms
        for k in range(6):
            x[at + k] += 0.5 * (1 if k % 2 == 0 else -1)
        marks = P.transients(x, P.OUT_RATE)
        self.assertTrue(any(abs(m - 1_000) < 10 for m in marks), marks)

    def test_plain_noise_has_no_marks(self):
        self.assertEqual(P.transients(noise(P.OUT_RATE * 2, seed=3), P.OUT_RATE), [])


class Mono(unittest.TestCase):
    def test_correlated_pair_is_summed(self):
        x = noise(48_000)
        m, how, r = P.to_mono([x, [v * 0.9 for v in x]], 48_000)
        self.assertEqual(how, "sum")

    def test_inverted_pair_picks_one_channel(self):
        x = noise(48_000)
        m, how, r = P.to_mono([x, [-v * 0.5 for v in x]], 48_000)
        self.assertEqual(how, "left")
        self.assertLess(r, 0)


class Wav(unittest.TestCase):
    def test_24_bit_round_trip_and_audibility(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "a.wav")
            import struct
            vals = [int(v * 8_000_000) for v in noise(4_800)]
            body = b"".join(struct.pack("<i", v)[:3] for v in vals)
            with open(path, "wb") as f:
                f.write(b"RIFF" + struct.pack("<I", 36 + len(body)) + b"WAVE")
                f.write(b"fmt " + struct.pack("<IHHIIHH", 16, 1, 1, 48_000, 144_000, 3, 24))
                f.write(b"data" + struct.pack("<I", len(body)) + body)
            rate, ch = P.read_wav(path)
            self.assertEqual(rate, 48_000)
            self.assertAlmostEqual(ch[0][10], vals[10] / 8388608.0, places=9)

    def test_audibility_of_a_flat_take(self):
        x = P.fade(noise(P.OUT_RATE * 3, amp=0.05), P.OUT_RATE, 10, 10)
        onset, last, length = P.audibility(x, P.OUT_RATE)
        self.assertLess(onset, 100)
        self.assertGreater(last, length - 100)


class FixRound1(unittest.TestCase):
    def test_low_shelf_cuts_100_hz_by_3_db_and_leaves_2_khz(self):
        r = P.OUT_RATE
        for hz, want in ((100, -3.0), (2_000, 0.0)):
            x = sine(hz, r, r)
            y = P.low_shelf(x, r, P.LOW_SHELF_HZ, P.LOW_SHELF_DB)
            got = P.loudest_db(y[r // 2:], r) - P.loudest_db(x[r // 2:], r)
            self.assertAlmostEqual(got, want, delta=0.6, msg=hz)

    def test_hf_share_sees_hiss_and_not_breath_band(self):
        r = P.OUT_RATE
        self.assertLess(P.hf_share(sine(1_500, r, r), r), 0.01)
        self.assertGreater(P.hf_share(sine(9_000, r, r), r), 0.9)

    def test_page_text_finds_the_licence_across_tags(self):
        html = '<html><script>var x="CC0";</script><p>Licence: <b>CC0 (public domain)</b>:&nbsp;Free and\n royalty-free</p></html>'
        t = P.page_text(html)
        self.assertIn("CC0 (public domain) : Free and royalty-free", t)
        self.assertNotIn("var x", t)

    def test_exertion_takes_are_shelved_never_low_cut(self):
        for c in json.load(open(P.CUTS, encoding="utf-8"))["takes"]:
            if c["kind"] == "exert":
                self.assertNotIn("lowShelfDb", c)

    def test_inputs_hash_is_stable(self):
        self.assertEqual(P.inputs_hash(), P.inputs_hash())


class Files(unittest.TestCase):
    def test_sources_are_pinned_bigsoundbank_cc0_only(self):
        doc = json.load(open(P.SOURCES, encoding="utf-8"))
        for s in doc["sources"]:
            self.assertTrue(s["file"].startswith("https://bigsoundbank.com/UPLOAD/"), s["id"])
            self.assertIn("CC0", s["licence"])
            self.assertNotIn("freesound", json.dumps(s).lower())

    def test_cuts_are_well_formed(self):
        if not os.path.exists(P.CUTS):
            self.skipTest("no cuts yet")
        cuts = json.load(open(P.CUTS, encoding="utf-8"))
        ids = set()
        for c in cuts["takes"]:
            self.assertNotIn(c["id"], ids)
            ids.add(c["id"])
            self.assertIn(c["kind"], ("in", "out", "exert"))
            self.assertLess(c["startMs"], c["endMs"])
            self.assertIn(c.get("voice", "deeper"), ("deeper", "lighter"))


if __name__ == "__main__":
    unittest.main()
