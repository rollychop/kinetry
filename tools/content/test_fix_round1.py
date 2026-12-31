"""Fix round 1 of the P0 review (reviews/3d-packs-p0-review.md): R-W1..R-W3 beyond the review's own checks.

The publish scripts run against a stub `gh` (a temp folder first on PATH) that plays a missing release, a server
error or a release with assets; the promote test makes a throwaway P-256 key with openssl in a temp folder.
python3 -I -m unittest discover -s tools/content
"""
import base64
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import build_index  # noqa: E402
import promote  # noqa: E402

WORKFLOW = os.path.join(ROOT, ".github", "workflows", "content-index.yml")
SIGN = os.path.join(HERE, "sign")
STAMP = "2026-12-30T21:00:00Z"

STUB = r"""#!/usr/bin/env bash
# stub gh: api repos/<r>/releases/tags/content-index | api -H ... repos/<r>/releases/assets/<id>
last="${@: -1}"
case "$last" in
  */releases/tags/content-index)
    case "$STUB_MODE" in
      none) echo "gh: Not Found (HTTP 404)" >&2; exit 1 ;;
      down) echo "gh: Server Error (HTTP 502)" >&2; exit 1 ;;
      *) cat "$STUB_DIR/release.json" ;;
    esac ;;
  */releases/assets/*)
    f="$STUB_DIR/asset-${last##*/}"
    [ -f "$f" ] || { echo "gh: Server Error (HTTP 500)" >&2; exit 1; }
    cat "$f" ;;
  *) echo "stub gh: unexpected $*" >&2; exit 9 ;;
esac
"""


def load(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def payload(**kw):
    return build_index.build(load(os.path.join(ROOT, "tools", "human3d", "human3d-manifest.json")),
                             load(os.path.join(ROOT, "tools", "human3d", "muscles3d-manifest.json")),
                             load(os.path.join(HERE, "index-src.json")),
                             moves=load(os.path.join(HERE, "moves-src.json")), **kw)


def fake_envelope(seq):
    return json.dumps({"v": 1, "kid": "k1", "alg": "ES256", "sig": "AA==",
                       "payload": base64.b64encode(payload(seq=seq)).decode()}).encode()


class StubGh(unittest.TestCase):
    def setUp(self):
        self.t = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.t, True)
        os.makedirs(os.path.join(self.t, "bin"))
        gh = os.path.join(self.t, "bin", "gh")
        with open(gh, "w") as f:
            f.write(STUB)
        os.chmod(gh, 0o755)
        self.stub = os.path.join(self.t, "stub")
        os.makedirs(self.stub)

    def release(self, assets):
        """assets: {name: bytes or None (listed, download fails)}; ids from 11."""
        listed = []
        for i, (name, data) in enumerate(assets.items()):
            listed.append({"name": name, "id": 11 + i})
            if data is not None:
                with open(os.path.join(self.stub, f"asset-{11 + i}"), "wb") as f:
                    f.write(data)
        with open(os.path.join(self.stub, "release.json"), "w") as f:
            json.dump({"tag_name": "content-index", "assets": listed}, f)

    def run_sh(self, script, *args, mode="ok"):
        env = dict(os.environ, PATH=os.path.join(self.t, "bin") + os.pathsep + os.environ["PATH"],
                   STUB_MODE=mode, STUB_DIR=self.stub)
        return subprocess.run(["bash", os.path.join(SIGN, script), *args], env=env, capture_output=True, text=True)


class PublishedTest(StubGh):
    """R-W2: only "no release / no file yet" counts as nothing published; every other failure stops the publish."""

    def out(self):
        return os.path.join(self.t, "pub")

    def files(self):
        return sorted(os.listdir(self.out())) if os.path.isdir(self.out()) else []

    def test_no_release_yet_is_nothing_published(self):
        r = self.run_sh("published.sh", "rollychop/kinetry", self.out(), mode="none")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual([], self.files())

    def test_a_server_error_fails(self):
        r = self.run_sh("published.sh", "rollychop/kinetry", self.out(), mode="down")
        self.assertNotEqual(0, r.returncode)
        self.assertEqual([], self.files())

    def test_downloads_what_is_there(self):
        self.release({"index-beta.json": b"beta", "notes.txt": b"x"})
        r = self.run_sh("published.sh", "rollychop/kinetry", self.out())
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual(["index-beta.json"], self.files())
        self.release({"index.json": b"stable", "index-beta.json": b"beta"})
        self.assertEqual(0, self.run_sh("published.sh", "rollychop/kinetry", self.out()).returncode)
        with open(os.path.join(self.out(), "index.json"), "rb") as f:
            self.assertEqual(b"stable", f.read())

    def test_a_failed_asset_download_fails_and_leaves_no_file(self):
        self.release({"index.json": None})
        r = self.run_sh("published.sh", "rollychop/kinetry", self.out())
        self.assertNotEqual(0, r.returncode)
        self.assertEqual([], self.files())

    def test_an_old_download_is_never_reused(self):
        os.makedirs(self.out())
        with open(os.path.join(self.out(), "index.json"), "w") as f:
            f.write("stale")
        self.assertNotEqual(0, self.run_sh("published.sh", "rollychop/kinetry", self.out(), mode="down").returncode)
        self.assertEqual([], self.files())

    def test_an_asset_listed_twice_fails(self):
        with open(os.path.join(self.stub, "release.json"), "w") as f:
            json.dump({"assets": [{"name": "index.json", "id": 11}, {"name": "index.json", "id": 12}]}, f)
        self.assertNotEqual(0, self.run_sh("published.sh", "rollychop/kinetry", self.out()).returncode)

    def test_bad_repo_refused(self):
        for repo in ("x", "a/b/c", "a/b;rm", ""):
            self.assertEqual(2, self.run_sh("published.sh", repo, self.out()).returncode, repo)


class AboveLiveTest(StubGh):
    """R-W2: right before the upload, the seq must be above both live indexes."""

    def test_above_both_channels(self):
        self.release({"index.json": fake_envelope(7), "index-beta.json": fake_envelope(9)})
        for seq, ok in (("7", False), ("9", False), ("10", True)):
            r = self.run_sh("above_live.sh", "rollychop/kinetry", seq)
            self.assertEqual(ok, r.returncode == 0, (seq, r.stderr))

    def test_nothing_live_yet(self):
        self.assertEqual(0, self.run_sh("above_live.sh", "rollychop/kinetry", "1", mode="none").returncode)

    def test_an_unreadable_live_view_fails(self):
        self.assertNotEqual(0, self.run_sh("above_live.sh", "rollychop/kinetry", "99", mode="down").returncode)
        self.release({"index.json": b"{not json"})
        self.assertNotEqual(0, self.run_sh("above_live.sh", "rollychop/kinetry", "99").returncode)
        self.release({"index.json": json.dumps({"payload": base64.b64encode(b'{"seq":"9"}').decode()}).encode()})
        self.assertNotEqual(0, self.run_sh("above_live.sh", "rollychop/kinetry", "99").returncode)

    def test_bad_seq_refused(self):
        for seq in ("0", "-1", "abc", "1;x", "", "01"):
            self.assertEqual(2, self.run_sh("above_live.sh", "rollychop/kinetry", seq, mode="none").returncode, seq)


@unittest.skipUnless(shutil.which("openssl"), "openssl not installed")
class PromoteTest(unittest.TestCase):
    """R-W3: stable is the checked beta payload, re-signed with only seq, channel and published changed."""

    def setUp(self):
        self.t = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.t, True)
        self.keys = os.path.join(self.t, "keys")
        os.makedirs(self.keys)
        self.key = os.path.join(self.t, "k.pem")
        subprocess.run(["openssl", "genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", self.key],
                       check=True, capture_output=True)
        subprocess.run(["openssl", "pkey", "-in", self.key, "-pubout", "-out", os.path.join(self.keys, "k1.pub.pem")],
                       check=True, capture_output=True)

    def sign(self, data, kid="k1"):
        p = os.path.join(self.t, "p.json")
        with open(p, "wb") as f:
            f.write(data)
        r = subprocess.run(["bash", os.path.join(SIGN, "envelope.sh"), p, kid, self.key, os.path.join(self.keys, "k1.pub.pem")],
                           capture_output=True, check=True)
        return r.stdout

    def test_promotes_the_same_payload(self):
        beta = payload(seq=5, channel="beta", published="2026-12-29T08:00:00Z")
        out, _, changed = promote.promote(self.sign(beta), self.keys, 6, STAMP)
        self.assertEqual(payload(seq=6, channel="stable", published=STAMP), out)
        self.assertEqual({"seq", "channel", "published"}, changed)
        # as the workflow runs it
        envp = os.path.join(self.t, "index-beta.json")
        with open(envp, "wb") as f:
            f.write(self.sign(beta))
        o = os.path.join(self.t, "out.json")
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "promote.py"), envp, "--keys", self.keys, "--seq", "6",
                            "--published", STAMP, "--out", o], capture_output=True, text=True)
        self.assertEqual(0, r.returncode, r.stdout + r.stderr)
        with open(o, "rb") as f:
            self.assertEqual(out, f.read())

    def test_a_beta_not_built_from_main_still_promotes_as_it_is(self):
        # main has moved on since the beta was checked: the stable payload is still the beta's, not main's
        p = json.loads(payload(seq=5, channel="beta"))
        p["credits"] = [{"id": "x", "en": "Checked on beta", "hi": "Checked on beta", "licence": "CC0-1.0"}]
        beta = build_index.canonical(p)
        out, _, _ = promote.promote(self.sign(beta), self.keys, 6, STAMP)
        self.assertEqual("Checked on beta", json.loads(out)["credits"][0]["en"])
        self.assertNotEqual(payload(seq=6, channel="stable", published=STAMP), out)

    def test_refusals(self):
        beta = payload(seq=5, channel="beta")
        good = self.sign(beta)
        env = json.loads(good)
        tampered = dict(env, payload=base64.b64encode(beta.replace(b'"seq":5', b'"seq":4')).decode())
        cases = {
            "tampered payload": json.dumps(tampered).encode(),
            "stable source": self.sign(payload(seq=5, channel="stable")),
            "not canonical": self.sign(json.dumps(json.loads(beta), indent=1).encode()),
            "unknown key": self.sign(beta).replace(b'"kid":"k1"', b'"kid":"k2"'),
            "kid with a path": json.dumps(dict(env, kid="../k1")).encode(),
            "extra field": json.dumps(dict(env, x=1)).encode(),
            "v true": json.dumps(dict(env, v=True)).encode(),
            "not json": b"{",
        }
        for what, e in cases.items():
            with self.assertRaises(promote.PromoteError, msg=what):
                promote.promote(e, self.keys, 6, STAMP)
        for seq in (5, 4, 0, True, 2 ** 53 + 1):
            with self.assertRaises(promote.PromoteError, msg=repr(seq)):
                promote.promote(good, self.keys, seq, STAMP)
        with self.assertRaises(promote.PromoteError):
            promote.promote(good, self.keys, 6, "today")

    def test_no_live_beta_fails(self):
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "promote.py"), os.path.join(self.t, "none.json"),
                            "--keys", self.keys, "--seq", "6", "--published", STAMP, "--out", os.path.join(self.t, "o")],
                           capture_output=True, text=True)
        self.assertNotEqual(0, r.returncode)
        self.assertFalse(os.path.exists(os.path.join(self.t, "o")))


class WorkflowFixTest(unittest.TestCase):
    def setUp(self):
        with open(WORKFLOW, encoding="utf-8") as f:
            self.text = f.read()

    def job(self, name):
        m = re.search(rf"^  {name}:\n(.*?)(?=^  [a-z][a-z0-9_-]*:\n|\Z)", self.text, re.M | re.S)
        self.assertIsNotNone(m, name)
        return m.group(1)

    def test_every_job_checks_main(self):
        for j in ("build", "sign", "record"):
            head = self.job(j).split("steps:", 1)[0]
            self.assertRegex(head, r"(?m)^    if: github\.ref == 'refs/heads/main'", j)

    def test_no_failure_is_swallowed_around_the_live_index(self):
        self.assertNotRegex(self.text, r"\|\|\s*true")
        self.assertNotIn("gh release download", self.text)
        self.assertIn('bash tools/content/sign/published.sh "$GITHUB_REPOSITORY" /tmp/pub', self.job("build"))

    def test_the_upload_rechecks_the_live_seq_first(self):
        s = self.job("sign")
        i = s.index('bash tools/content/sign/above_live.sh "$GITHUB_REPOSITORY" "$SEQ"')
        self.assertLess(i, s.index("gh release upload"))
        self.assertIn("SEQ: ${{ needs.build.outputs.seq }}", s)

    def test_promote_is_stable_only_and_uses_the_live_beta(self):
        on = self.text.split("\njobs:\n", 1)[0]
        self.assertRegex(on, r"promote:\n\s+description: [^\n]+\n\s+type: boolean\n\s+default: false")
        b = self.job("build")
        self.assertIn('[ "$CHANNEL" = stable ] ||', b)
        self.assertIn("python3 -I tools/content/promote.py /tmp/pub/index-beta.json --keys tools/content/keys", b)

    def test_the_sign_job_scripts_build_nothing(self):
        for name in ("published.sh", "above_live.sh"):
            with open(os.path.join(SIGN, name), encoding="utf-8") as f:
                t = f.read()
            for banned in (r"\bpython", r"\bpip\b", r"\bcurl\b", r"\bwget\b", r"\bgradle", r"\bnpm\b", r"\beval\b", r"set -x"):
                self.assertIsNone(re.search(banned, t), (name, banned))


if __name__ == "__main__":
    unittest.main()
