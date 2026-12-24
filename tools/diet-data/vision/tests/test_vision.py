"""Vision pipeline tests (standard library only): python3 -I -m unittest discover -s tools/diet-data/vision/tests"""
import gzip
import hashlib
import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
VISION = os.path.dirname(HERE)
sys.path.insert(0, VISION)

import dishes  # noqa: E402
import index_file  # noqa: E402
import publish_vision as publish  # noqa: E402


class DishesTest(unittest.TestCase):
    def test_every_dish_is_a_recipe_and_unique(self):
        items = dishes.dish_prompts()
        ids = [i for i, _ in items]
        self.assertGreater(len(ids), 150)
        self.assertEqual(len(ids), len(set(ids)))
        self.assertTrue(all(i.startswith("kin:") for i in ids))
        self.assertNotIn("kin:ghee", ids)
        self.assertIn("kin:rajma", ids)

    def test_prompts_are_english_and_filled(self):
        for fid, ps in dishes.dish_prompts():
            self.assertGreaterEqual(len(ps), 3, fid)
            for p in ps:
                self.assertTrue(p.isascii(), p)
                self.assertNotIn("{", p)
                self.assertLess(len(p), 200)

    def test_names_move_brackets_out(self):
        r = {"name_en": "Lobia curry (black-eyed beans)", "aliases": ["lobia", "lobiya", "चवली"]}
        self.assertEqual(dishes.names(r, 2), ["lobia curry", "lobia curry, black-eyed beans", "lobia", "lobiya"])
        r = {"name_en": "Roti / chapati (plain)", "aliases": ["chapati", "phulka"]}
        self.assertEqual(dishes.names(r, 1), ["roti or chapati", "chapati"])

    def test_non_food(self):
        nf = dishes.non_food_prompts()
        self.assertEqual(len(nf), 20)


class IndexFileTest(unittest.TestCase):
    def test_round_trip(self):
        sha = hashlib.sha256(b"model").hexdigest()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "i.bin")
            index_file.write(p, sha, ["kin:a", "kin:दाल"], [[0.6, 0.8], [1.0, 0.0]], [[0.0, 1.0]])
            r = index_file.read(p)
            self.assertEqual(r["ids"], ["kin:a", "kin:दाल"])
            self.assertEqual(r["modelSha256"], sha)
            self.assertEqual(r["dim"], 2)
            self.assertAlmostEqual(r["dishes"][0][0], 0.6, places=3)
            self.assertEqual(r["nonFood"], [[0.0, 1.0]])
            # magic, version, dim, counts, hash, 2 ids, 3 x 2 halves
            self.assertEqual(os.path.getsize(p), 4 + 12 + 32 + (2 + 5) + (2 + len("kin:दाल".encode())) + 3 * 2 * 2)

    def test_rejects_bad_input(self):
        sha = hashlib.sha256(b"m").hexdigest()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "i.bin")
            with self.assertRaises(ValueError):
                index_file.write(p, sha, ["a"], [[1.0, 0.0], [0.0, 1.0]], [])
            with self.assertRaises(ValueError):
                index_file.write(p, sha, ["a"], [[1.0, 0.0]], [[1.0]])
            with self.assertRaises(ValueError):
                index_file.write(p, "abcd", ["a"], [[1.0]], [])

    def test_kotlin_reader_matches_the_layout(self):
        # The Kotlin reader's test fixture is written by this writer (core VisionIndexTest reads the same bytes).
        kt = os.path.join(publish.ROOT, "core", "src", "main", "kotlin", "app", "klabs", "kinetry", "core", "diet", "VisionIndex.kt")
        src = open(kt, encoding="utf-8").read()
        self.assertIn('"KVIX"', src)
        self.assertIn("VERSION = 1", src)


class PublishTest(unittest.TestCase):
    def test_manifest_and_pins(self):
        lock = json.load(open(os.path.join(VISION, "model.lock.json")))
        v = lock["visionVersion"]
        with tempfile.TemporaryDirectory() as d:
            for name, data in ((f"food-vision-v{v}.tflite.gz", b"model"), (f"food-vision-index-v{v}.bin.gz", b"index")):
                with gzip.open(os.path.join(d, name), "wb") as f:
                    f.write(data)
            check = {"chosen": "dyn-int8", "failures": [], "convert": {"dishes": 177},
                     "files": {"model": {"unpackedSize": 5, "unpackedSha256": "a" * 64},
                               "index": {"unpackedSize": 5, "unpackedSha256": "b" * 64}}}
            m = publish.manifest(d, lock, check, "1970-01-01T00:00:00Z")
            self.assertEqual(m["release"], f"vision-v{v}")
            self.assertEqual([p["id"] for p in m["packs"]], ["food-vision", "food-vision-index"])
            for p in m["packs"]:
                self.assertTrue(p["urls"][0].startswith(f"https://github.com/rollychop/kinetry/releases/download/vision-v{v}/"))
                self.assertTrue(p["file"].endswith(".gz"))
            kt = publish.pins_kt(m, "c" * 64)
            self.assertIn('MANIFEST_SHA256 = "' + "c" * 64 + '"', kt)
            self.assertIn(f'"food-vision-v{v}.tflite.gz" to', kt)

    def test_lock_is_pinned(self):
        lock = json.load(open(os.path.join(VISION, "model.lock.json")))
        self.assertRegex(lock["model"]["sha256"], "^[0-9a-f]{64}$")
        self.assertRegex(lock["code"]["commit"], "^[0-9a-f]{40}$")
        self.assertTrue(lock["model"]["url"].startswith("https://github.com/"))


if __name__ == "__main__":
    unittest.main()
