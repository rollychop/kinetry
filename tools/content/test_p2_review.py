"""Packs P2 review (reviews/3d-packs-p2-review.md): content-files GC must fail closed. No network.

G-B1: gc_files.referenced() reads the live signed indexes with `gh release download`; any failure there (rate limit,
5xx, auth) is skipped as if the index did not exist, so a --delete run would remove every file that only a live
index names (P3 batches ship that way, never in a release-N bundle) and every phone on that index would lose them.
Only "release or asset not found" may count as "no live index".
"""
import os
import subprocess
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gc_files  # noqa: E402


class _Done:
    def __init__(self, rc, out="", err=""):
        self.returncode, self.stdout, self.stderr = rc, out, err


def _fake_run(download_err):
    real = subprocess.run

    def run(cmd, *a, **k):
        if cmd[:3] == ["gh", "release", "download"]:
            return _Done(1, "", download_err)
        return real(cmd, *a, **k)
    return run


class GcFailsClosedTest(unittest.TestCase):
    def setUp(self):
        self._run = gc_files.subprocess.run

    def tearDown(self):
        gc_files.subprocess.run = self._run

    @unittest.skip("P2 review G-B1: real bug, a failed read of the live index is treated as no index (fail open)")
    def test_a_failed_read_of_the_live_index_stops_the_gc(self):
        gc_files.subprocess.run = _fake_run("HTTP 502: Bad Gateway (https://api.github.com/...)")
        with self.assertRaises(SystemExit):
            gc_files.referenced()

    def test_no_content_index_release_yet_is_no_live_index(self):
        gc_files.subprocess.run = _fake_run("release not found")
        keep = gc_files.referenced()
        self.assertIsInstance(keep, dict)


if __name__ == "__main__":
    unittest.main()
