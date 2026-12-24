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

    def test_an_index_only_release_keeps_the_pinned_model(self):
        # Plan §11 D4 acceptance 2: a new dish index must not make phones download the model again.
        lock = dict(json.load(open(os.path.join(VISION, "model.lock.json"))), visionVersion=7)
        pinned = {"id": "food-vision", "version": 1, "file": "food-vision-v1.tflite.gz", "size": 9, "sha256": "d" * 64,
                  "unpackedSize": 11, "unpackedSha256": "a" * 64, "licence": "MIT", "rows": 0,
                  "urls": ["https://github.com/rollychop/kinetry/releases/download/vision-v1/food-vision-v1.tflite.gz"]}
        with tempfile.TemporaryDirectory() as d:
            with gzip.open(os.path.join(d, "food-vision-index-v7.bin.gz"), "wb") as f:
                f.write(b"index")
            check = {"chosen": "pinned", "failures": [], "convert": {"dishes": 180},
                     "files": {"model": {"unpackedSize": 11, "unpackedSha256": "a" * 64, "reused": True},
                               "index": {"unpackedSize": 5, "unpackedSha256": "b" * 64}}}
            m = publish.manifest(d, lock, check, "1970-01-01T00:00:00Z", pinned=pinned)
            self.assertEqual(m["release"], "vision-v7")
            self.assertEqual(m["packs"][0], pinned, "the model entry is copied unchanged")
            self.assertEqual(m["packs"][1]["version"], 7)
            self.assertEqual(publish.release_files(m), ["food-vision-index-v7.bin.gz"])
            with self.assertRaises(SystemExit):
                publish.manifest(d, lock, dict(check, files=dict(check["files"], model={"unpackedSha256": "e" * 64})),
                                 "1970-01-01T00:00:00Z", pinned=pinned)
            with self.assertRaises(SystemExit):
                publish.manifest(d, lock, check, "1970-01-01T00:00:00Z", pinned=None)

    def test_a_new_model_release_uploads_both_files(self):
        lock = json.load(open(os.path.join(VISION, "model.lock.json")))
        v = lock["visionVersion"]
        with tempfile.TemporaryDirectory() as d:
            for name in (f"food-vision-v{v}.tflite.gz", f"food-vision-index-v{v}.bin.gz"):
                with gzip.open(os.path.join(d, name), "wb") as f:
                    f.write(b"x")
            check = {"chosen": "mixed", "failures": [], "convert": {"dishes": 1},
                     "files": {"model": {"unpackedSize": 1, "unpackedSha256": "a" * 64},
                               "index": {"unpackedSize": 1, "unpackedSha256": "b" * 64}}}
            m = publish.manifest(d, lock, check, "1970-01-01T00:00:00Z")
            self.assertEqual(publish.release_files(m), [f"food-vision-v{v}.tflite.gz", f"food-vision-index-v{v}.bin.gz"])

    def test_check_needs_both_image_sets(self):
        src = open(os.path.join(VISION, "check.py"), encoding="utf-8").read()
        # check.py imports numpy at the top (CI venv only); test its gate rule from the source text.
        ns = {}
        start = src.index("def passes(")
        exec(src[start:src.index("\n\n\n", start)], ns)
        g = {"cosineInt8": 0.98, "maxModelBytes": 100}
        ok = {"bytes": 10, "minCos": 0.99, "heldOutMinCos": 0.985}
        self.assertTrue(ns["passes"](ok, g, True))
        self.assertFalse(ns["passes"](dict(ok, heldOutMinCos=0.9), g, True), "tuned on its own images only")
        self.assertFalse(ns["passes"]({"bytes": 10, "minCos": 0.99}, g, True), "held-out not measured")
        self.assertTrue(ns["passes"]({"bytes": 10, "minCos": 0.99}, g, False))
        self.assertFalse(ns["passes"](dict(ok, bytes=101), g, True))
        self.assertFalse(ns["passes"]({"error": "x"}, g, True))

    def test_the_app_softmax_matches_the_model_logit_scale(self):
        # reviews/d4b-code-review.md F10: T must be 1 / the checkpoint's logit scale (TinyCLIP's is 50, not CLIP's 100).
        src = open(os.path.join(VISION, "check.py"), encoding="utf-8").read()
        ns = {"os": os}
        for name in ("def app_temperature(", "def scale_matches("):
            start = src.index(name)
            exec(src[start:src.index("\n\n\n", start)], ns)
        t = ns["app_temperature"](publish.ROOT)
        lock = json.load(open(os.path.join(VISION, "model.lock.json")))
        self.assertTrue(ns["scale_matches"](lock["model"]["logitScale"], t), f"T={t}, scale={lock['model']['logitScale']}")
        self.assertFalse(ns["scale_matches"](100.0, 0.02))
        self.assertFalse(ns["scale_matches"](None, 0.02))
        self.assertTrue(ns["scale_matches"](50.004, 0.02))

    def test_requirements_are_pinned_and_hash_locked(self):
        for name in ("requirements-convert.txt", "requirements-check.txt", "requirements-meta.txt", "constraints-convert.txt"):
            for line in open(os.path.join(VISION, name), encoding="utf-8"):
                line = line.strip()
                if line and not line.startswith("#"):
                    self.assertRegex(line, r"^[A-Za-z0-9_.\-]+==\S+$", f"{name}: {line}")
        for name in ("requirements-check.lock", "requirements-meta.lock", "requirements-pip.lock"):
            text = open(os.path.join(VISION, name), encoding="utf-8").read()
            reqs = [l for l in text.splitlines() if "==" in l]
            self.assertTrue(reqs, name)
            self.assertEqual(text.count("==") <= text.count("--hash=sha256:"), True, name)
        wf = open(os.path.join(publish.ROOT, ".github", "workflows", "food-vision.yml"), encoding="utf-8").read()
        self.assertNotIn("--upgrade pip", wf)
        self.assertIn("--require-hashes -r tools/diet-data/vision/requirements-check.lock", wf)
        self.assertIn("--require-hashes -r tools/diet-data/vision/requirements-meta.lock", wf)
        self.assertIn("-c tools/diet-data/vision/constraints-convert.txt", wf)

    def test_lock_is_pinned(self):
        lock = json.load(open(os.path.join(VISION, "model.lock.json")))
        self.assertRegex(lock["model"]["sha256"], "^[0-9a-f]{64}$")
        self.assertRegex(lock["code"]["commit"], "^[0-9a-f]{40}$")
        self.assertTrue(lock["model"]["url"].startswith("https://github.com/"))


if __name__ == "__main__":
    unittest.main()
