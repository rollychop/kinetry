"""Packs P2 review (reviews/3d-packs-p2-review.md): content-files GC must fail closed. No network.

G-B1: gc_files.referenced() reads the live signed indexes with `gh release download`; any failure there (rate limit,
5xx, auth) is skipped as if the index did not exist, so a --delete run would remove every file that only a live
index names (P3 batches ship that way, never in a release-N bundle) and every phone on that index would lose them.
Only "release or asset not found" may count as "no live index".
"""
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gc_files  # noqa: E402


class _Done:
    def __init__(self, rc, out="", err=""):
        self.returncode, self.stdout, self.stderr = rc, out, err


def _fake_run(download_err):
    """gh release download fails with [download_err]; git is a tiny repo (one release tag, no payloads), so the test
    needs no tags in the checkout (CI clones shallow) and no network."""
    def run(cmd, *a, **k):
        if cmd[:3] == ["gh", "release", "download"]:
            return _Done(1, "", download_err)
        if cmd[:2] == ["gh", "api"]:
            return _Done(1, "", "unexpected API call in this test")
        if cmd[:3] == ["git", "tag", "-l"]:
            return _Done(0, "release-1\n", "")
        if cmd[:2] == ["git", "rev-parse"]:
            return _Done(0, "0" * 40 + "\n", "")
        if cmd[:2] == ["git", "cat-file"]:
            return _Done(1, "", "fatal: path does not exist")
        return _Done(1, "", "unexpected command in this test: " + " ".join(cmd))
    return run


class GcFailsClosedTest(unittest.TestCase):
    def setUp(self):
        self._run = gc_files.subprocess.run

    def tearDown(self):
        gc_files.subprocess.run = self._run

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
