"""Packs P3: the candidate signed index (build_index.py --candidate) is the bundled index plus the content batches, on
one new files release, and the bundled index itself never carries a batch. No network."""
import json
import os
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_index  # noqa: E402


def load(p):
    with open(os.path.join(HERE, p), encoding="utf-8") as f:
        return json.load(f)


class CandidateTest(unittest.TestCase):
    def test_the_candidate_is_the_bundled_index_plus_the_batches(self):
        bundled = load("index-payload.json"); cand = load("index-candidate.json"); src = load("candidate-src.json")
        batch_ids = [m["id"] for b in src["batches"] for m in load(f"batches/{b}.json")["moves"]]
        self.assertTrue(batch_ids)
        self.assertEqual([m["id"] for m in bundled["moves"]] + batch_ids, [m["id"] for m in cand["moves"]])
        # the bundled index never carries a batch move, and keeps its own files release
        self.assertFalse(set(batch_ids) & {m["id"] for m in bundled["moves"]})
        self.assertEqual({"content-files-2"}, {e["release"] for e in bundled["moves"] + bundled["props"]})
        # every candidate file on the one new release; the same file pins otherwise
        self.assertEqual({src["files_release"]}, {e["release"] for e in cand["moves"] + cand["props"]})
        self.assertNotEqual(src["files_release"], "content-files-2")
        for a, b in zip(bundled["moves"], cand["moves"]):
            self.assertEqual(a["files"], b["files"])
        for k in ("human3d", "muscles", "credits", "repo", "schema"):
            self.assertEqual(bundled[k], cand[k], k)
        # every batch exercise maps to a batch move; the bundled maps stay
        for ex, v in bundled["exercises"].items():
            self.assertEqual(v, cand["exercises"][ex])
        for b in src["batches"]:
            for ex, v in load(f"batches/{b}.json")["exercises"].items():
                self.assertEqual(v, cand["exercises"][ex])
                self.assertIn(v["move"], batch_ids)
        orders = [m["order"] for m in cand["moves"]]
        self.assertEqual(sorted(set(orders)), orders)

    def test_a_batch_move_or_exercise_listed_twice_is_refused(self):
        moves = {"moves": [{"id": "a"}], "props": [], "credits": [], "exercises": {"x": {"move": "a"}}, "archetypes": {}}
        cand = {"files_release": "content-files-3"}
        with self.assertRaises(SystemExit):
            build_index.with_batches(moves, cand, [{"moves": [{"id": "a"}]}])
        with self.assertRaises(SystemExit):
            build_index.with_batches(moves, cand, [{"moves": [{"id": "b"}], "exercises": {"x": {"move": "b"}}}])
        with self.assertRaises(SystemExit):
            build_index.with_batches(moves, {"files_release": "human3d-v7"}, [])

    def test_the_committed_candidate_and_payload_are_up_to_date(self):
        for args in ([], ["--candidate"]):
            r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "build_index.py"), "--check", *args], capture_output=True, text=True)
            self.assertEqual(0, r.returncode, r.stdout + r.stderr)


if __name__ == "__main__":
    unittest.main()
