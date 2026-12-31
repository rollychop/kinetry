"""Packs P2 fix round 1: the content-files GC fails closed, keeps debug builds' files and, for a grace period, the
files of a signed index that was replaced (gc_files.py). No network: git and gh are faked."""
import base64
import datetime
import json
import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gc_files  # noqa: E402

NOW = datetime.datetime(2027, 3, 1, tzinfo=datetime.timezone.utc)


class _Done:
    def __init__(self, rc, out="", err=""):
        self.returncode, self.stdout, self.stderr = rc, out, err


def _payload(*files):
    return {"moves": [{"files": {"f": {"file": f}}} for f in files], "props": []}


def _envelope(p):
    return json.dumps({"payload": base64.b64encode(json.dumps(p).encode()).decode(), "sig": "x"}).encode()


class Fake:
    """A repo with tags and payloads at refs, and a content-index release with assets (name -> (bytes, created_at))."""

    def __init__(self, tags, at, assets=None, release=True, fail=None):
        self.tags, self.at, self.assets, self.release, self.fail = tags, at, assets or {}, release, fail or {}

    def run(self, cmd, *a, **k):
        key = " ".join(cmd[:3])
        if key in self.fail:
            return _Done(1, "", self.fail[key])
        if cmd[:3] == ["git", "tag", "-l"]:
            return _Done(0, "\n".join(self.tags) + "\n")
        if cmd[:2] == ["git", "rev-parse"]:
            ref = cmd[-1].split("^")[0]
            return _Done(0 if ref in self.tags or ref in ("HEAD", "origin/main") else 1, "", "fatal: bad ref")
        if cmd[:2] in (["git", "cat-file"], ["git", "show"]):
            ref, path = cmd[-1].split(":", 1)
            body = self.at.get((ref, path))
            if body is None:
                return _Done(128 if cmd[1] == "show" else 1, "", "fatal: path does not exist")
            return _Done(0, json.dumps(body))
        if cmd[:3] == ["gh", "release", "download"]:
            if not self.release:
                return _Done(1, "", "release not found")
            name = cmd[cmd.index("-p") + 1]; d = cmd[cmd.index("-D") + 1]
            if name not in self.assets:
                return _Done(1, "", f"no assets match the file pattern {name}")
            with open(os.path.join(d, name), "wb") as fh:
                fh.write(self.assets[name][0])
            return _Done(0)
        if cmd[:2] == ["gh", "api"]:
            if not self.release:
                return _Done(1, "", "gh: Not Found (HTTP 404)")
            return _Done(0, "\n".join(f"{n} {t}" for n, (_, t) in self.assets.items()) + "\n")
        return _Done(1, "", "unexpected: " + " ".join(cmd))


class GcFixRound1Test(unittest.TestCase):
    def setUp(self):
        self._run = gc_files.subprocess.run

    def tearDown(self):
        gc_files.subprocess.run = self._run

    def use(self, fake):
        gc_files.subprocess.run = fake.run

    PAY = "tools/content/index-payload.json"

    def test_debug_builds_keep_their_files(self):
        self.use(Fake(["release-23", "debug-460"], {("release-23", self.PAY): _payload("a.kmove"), ("debug-460", self.PAY): _payload("dbg.kmove")}, release=False))
        keep = gc_files.referenced(NOW)
        self.assertEqual("debug-460", keep[("content-files", "dbg.kmove")])
        self.assertIn(("content-files", "a.kmove"), keep)

    def test_no_release_tags_is_a_shallow_checkout_and_stops(self):
        self.use(Fake([], {}, release=False))
        with self.assertRaises(SystemExit):
            gc_files.referenced(NOW)

    def test_a_git_failure_stops(self):
        # cat-file says the path is there, but show fails: not "no such file"
        f = Fake(["release-23"], {("release-23", self.PAY): _payload("a.kmove")}, release=False)
        real = f.run

        def run(cmd, *a, **k):
            if cmd[:2] == ["git", "show"]:
                return _Done(128, "", "fatal: unable to read object")
            return real(cmd, *a, **k)
        gc_files.subprocess.run = run
        with self.assertRaises(SystemExit):
            gc_files.referenced(NOW)

    def test_a_broken_live_index_stops(self):
        self.use(Fake(["release-23"], {}, {"index.json": (b"{not json", "2027-02-01T00:00:00Z")}))
        with self.assertRaises(SystemExit):
            gc_files.referenced(NOW)

    def test_a_failed_listing_of_the_index_release_stops(self):
        self.use(Fake(["release-23"], {}, {"index.json": (_envelope(_payload("live.kmove")), "2027-02-01T00:00:00Z")},
                      fail={"gh api --paginate": "HTTP 502: Bad Gateway"}))
        with self.assertRaises(SystemExit):
            gc_files.referenced(NOW)

    def test_a_replaced_index_keeps_its_files_for_the_grace_period(self):
        assets = {
            "index.json": (_envelope(_payload("new.kmove")), "2027-02-25T00:00:00Z"),
            "history-stable-3.json": (_envelope(_payload("oldest.kmove")), "2027-01-01T00:00:00Z"),
            "history-stable-4.json": (_envelope(_payload("old.kmove")), "2027-01-20T00:00:00Z"),
            "history-stable-5.json": (_envelope(_payload("new.kmove")), "2027-02-25T00:00:00Z"),
        }
        self.use(Fake(["release-23"], {}, assets))
        keep = gc_files.referenced(NOW)
        self.assertIn(("content-files", "new.kmove"), keep)
        # seq 4 was replaced 4 days ago: kept; seq 3 was replaced 40 days ago: not
        self.assertIn(("content-files", "old.kmove"), keep)
        self.assertNotIn(("content-files", "oldest.kmove"), keep)

    def test_files_are_kept_on_the_release_each_ref_names(self):
        # release-23 bundles content-files-2; HEAD's baked list is on its index-src files_release, its candidate on
        # each entry's own release
        cand = {"moves": [{"release": "content-files-3", "files": {"f": {"file": "tree.kmove"}}}], "props": []}
        self.use(Fake(["release-23"], {
            ("release-23", self.PAY): {"moves": [{"release": "content-files-2", "files": {"f": {"file": "a.kmove"}}}], "props": []},
            ("HEAD", "tools/content/index-src.json"): {"files_release": "content-files-2"},
            ("HEAD", "tools/content/moves-src.json"): _payload("a.kmove"),
            ("HEAD", "tools/content/index-candidate.json"): cand,
        }, release=False))
        keep = gc_files.referenced(NOW)
        self.assertEqual({("content-files-2", "a.kmove"), ("content-files-3", "tree.kmove")}, set(keep))

    def test_a_listed_history_file_that_cannot_be_read_stops(self):
        assets = {
            "index.json": (_envelope(_payload("new.kmove")), "2027-02-25T00:00:00Z"),
            "history-stable-5.json": (_envelope(_payload("new.kmove")), "2027-02-25T00:00:00Z"),
        }
        f = Fake(["release-23"], {}, assets)
        real = f.run

        def run(cmd, *a, **k):
            if cmd[:3] == ["gh", "release", "download"] and "history-stable-5.json" in cmd:
                return _Done(1, "", "HTTP 503")
            return real(cmd, *a, **k)
        gc_files.subprocess.run = run
        with self.assertRaises(SystemExit):
            gc_files.referenced(NOW)


if __name__ == "__main__":
    unittest.main()
