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
        keep = {"squat-f-1.kmove": "HEAD", "dumbbell-3.kprop": "release-23"}
        self.assertEqual([("old-f-9.kmove", 2)], gc_files.plan(have, keep))

    def test_the_committed_baked_files_are_all_named_at_head(self):
        import json
        src = json.load(open(os.path.join(HERE, "moves-src.json"), encoding="utf-8"))
        named = gc_files.files_of(src)
        on_disk = set(os.listdir(os.path.join(HERE, "moves")))
        self.assertEqual(on_disk, named)


if __name__ == "__main__":
    unittest.main()
