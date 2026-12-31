"""tools/content/gc_files.py: what the content-files GC keeps and deletes (packs P2). No network."""
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gc_files  # noqa: E402


class GcTest(unittest.TestCase):
    def test_every_move_file_and_prop_of_a_payload_counts(self):
        p = {"moves": [{"files": {"f": {"file": "squat-f-1.kmove"}, "f_lod1": {"file": "squat-f1-2.kmove"}}}],
             "props": [{"file": "dumbbell-3.kprop"}]}
        self.assertEqual({"squat-f-1.kmove", "squat-f1-2.kmove", "dumbbell-3.kprop"}, gc_files.files_of(p))
        self.assertEqual(set(), gc_files.files_of({}))

    def test_only_unreferenced_plain_names_are_deleted(self):
        have = [("squat-f-1.kmove", 1), ("old-f-9.kmove", 2), ("../x", 3), ("dumbbell-3.kprop", 4)]
        keep = {("content-files", "squat-f-1.kmove"): "HEAD", ("content-files", "dumbbell-3.kprop"): "release-23"}
        self.assertEqual([("old-f-9.kmove", 2)], gc_files.plan("content-files", have, keep))

    def test_a_file_is_kept_only_on_the_release_that_names_it(self):
        # the same content-named file on two releases: each release keeps it only while something names it there
        keep = {("content-files-2", "squat-f-1.kmove"): "release-23", ("content-files-3", "tree-f-2.kmove"): "HEAD"}
        have2 = [("squat-f-1.kmove", 1), ("old-f-9.kmove", 2)]
        have3 = [("squat-f-1.kmove", 3), ("tree-f-2.kmove", 4)]
        self.assertEqual([("old-f-9.kmove", 2)], gc_files.plan("content-files-2", have2, keep))
        self.assertEqual([("squat-f-1.kmove", 3)], gc_files.plan("content-files-3", have3, keep))

    def test_a_release_nothing_names_is_left_as_it_is(self):
        keep = {("content-files-2", "squat-f-1.kmove"): "release-23"}
        self.assertIsNone(gc_files.plan("content-files", [("squat-f-1.kmove", 1)], keep))

    def test_entries_are_on_their_own_release_or_the_given_one(self):
        p = {"moves": [{"release": "content-files-3", "files": {"f": {"file": "a.kmove"}}}, {"files": {"f": {"file": "b.kmove"}}}],
             "props": [{"file": "c.kprop"}]}
        self.assertEqual({("content-files-3", "a.kmove"), ("content-files", "b.kmove"), ("content-files", "c.kprop")},
                         gc_files.entries_of(p))
        self.assertEqual({("content-files-3", "a.kmove"), ("content-files-2", "b.kmove"), ("content-files-2", "c.kprop")},
                         gc_files.entries_of(p, "content-files-2"))
        with self.assertRaises(SystemExit):
            gc_files.entries_of({"moves": [{"release": "human3d-v7", "files": {"f": {"file": "a.kmove"}}}]})

    def test_the_committed_baked_files_are_all_named_at_head(self):
        import json
        named = set()
        for path in ["moves-src.json"] + [os.path.join("batches", n) for n in sorted(os.listdir(os.path.join(HERE, "batches")))
                                          if n.endswith(".json")] if os.path.isdir(os.path.join(HERE, "batches")) else ["moves-src.json"]:
            named |= gc_files.files_of(json.load(open(os.path.join(HERE, path), encoding="utf-8")))
        on_disk = set(os.listdir(os.path.join(HERE, "moves")))
        self.assertEqual(on_disk, named)


if __name__ == "__main__":
    unittest.main()
