"""Move and prop files on a new release (content-files-<n>): the index names it, publish only creates it. No network."""
import json
import os
import re
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import build_index  # noqa: E402

MOVES3D = os.path.join(ROOT, ".github", "workflows", "moves3d.yml")


def load(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def payload(src):
    return json.loads(build_index.build(load(os.path.join(ROOT, "tools", "human3d", "human3d-manifest.json")),
                                        load(os.path.join(ROOT, "tools", "human3d", "muscles3d-manifest.json")),
                                        src, moves=load(os.path.join(HERE, "moves-src.json"))))


class FilesReleaseTest(unittest.TestCase):
    def test_every_baked_move_and_prop_names_the_committed_files_release(self):
        rel = load(os.path.join(HERE, "index-src.json"))["files_release"]
        self.assertRegex(rel, r"^content-files-[1-9][0-9]{0,3}$")
        p = load(os.path.join(HERE, "index-payload.json"))
        self.assertEqual({rel}, {e.get("release") for e in p["moves"] + p["props"]})
        # the bodies keep their own releases
        self.assertTrue(p["human3d"][0]["release"].startswith("human3d-v"))

    def test_no_files_release_writes_none_and_a_bad_one_stops_the_build(self):
        src = dict(load(os.path.join(HERE, "index-src.json")))
        src.pop("files_release")
        p = payload(src)
        self.assertTrue(all("release" not in e for e in p["moves"] + p["props"]))
        for bad in ("human3d-v7", "content-index", "content-files-0", "content-files-2/..", "", 2):
            with self.assertRaises(SystemExit, msg=repr(bad)):
                payload(dict(src, files_release=bad))

    def test_an_entry_listed_in_index_src_keeps_its_own_release(self):
        src = dict(load(os.path.join(HERE, "index-src.json")))
        mine = {"id": "x", "format": 1, "release": "content-files-3", "files": {}}
        p = payload(dict(src, moves=[mine]))
        self.assertEqual("content-files-3", p["moves"][-1]["release"])

    def test_publish_creates_a_new_release_and_never_writes_to_one_that_exists(self):
        with open(MOVES3D, encoding="utf-8") as f:
            w = f.read()
        job = w[w.index("\n  publish:\n    needs"):w.index("\n  gc:\n    if:")]
        self.assertNotIn("gh release upload", job)
        self.assertNotIn("gh release delete", job)
        self.assertNotIn("--clobber", job)
        self.assertNotIn("TAG=content-files\n", job)
        self.assertIn("releases/tags/$TAG", job)
        self.assertIn("git/ref/tags/$TAG", job)
        self.assertIn('content-files-[1-9][0-9]{0,3}', job)
        self.assertEqual(1, len(re.findall(r"gh release create", job)))
        # the verify step reads the tag the plan step chose, not a fixed one
        self.assertIn('releases/download/" + tag + "/"', job)


if __name__ == "__main__":
    unittest.main()
