"""Tests for the content index scripts and the publish workflow's shape (python3 -I -m unittest discover -s tools/content).

The signing test makes a throwaway P-256 key in a temp folder with openssl (skipped without openssl) and deletes it.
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
import next_seq  # noqa: E402

WORKFLOW = os.path.join(ROOT, ".github", "workflows", "content-index.yml")


def load(p):
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def payload(**kw):
    return build_index.build(load(os.path.join(ROOT, "tools", "human3d", "human3d-manifest.json")),
                             load(os.path.join(ROOT, "tools", "human3d", "muscles3d-manifest.json")),
                             load(os.path.join(HERE, "index-src.json")),
                             moves=load(os.path.join(HERE, "moves-src.json")), **kw)


class BuildIndexTest(unittest.TestCase):
    def test_the_committed_payload_is_current_and_canonical(self):
        with open(os.path.join(HERE, "index-payload.json"), "rb") as f:
            self.assertEqual(f.read(), payload())
        self.assertEqual(payload(), payload())

    def test_no_url_and_only_pins(self):
        p = json.loads(payload())
        self.assertNotIn("urls", json.dumps(p))
        self.assertEqual(1, p["schema"])
        self.assertEqual("rollychop/kinetry", p["repo"])
        h = p["human3d"][0]
        self.assertTrue(h["release"].startswith("human3d-v"))
        for b in h["bodies"].values():
            self.assertEqual({"file", "sha256", "bytes"}, set(b["zip"]))
        self.assertEqual(1, len(p["muscles"]))
        self.assertLess(len(payload()), 384 * 1024)

    def test_publish_options(self):
        p = json.loads(payload(seq=9, channel="beta", published="2027-01-10T08:00:00Z"))
        self.assertEqual((9, "beta", "2027-01-10T08:00:00Z"), (p["seq"], p["channel"], p["published"]))
        for bad in (dict(channel="nightly"), dict(published="yesterday"), dict(seq=0)):
            with self.assertRaises(SystemExit):
                payload(**bad)


class NextSeqTest(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.src = os.path.join(self.d, "src.json")
        with open(self.src, "w") as f:
            json.dump({"seq": 3}, f)

    def tearDown(self):
        shutil.rmtree(self.d)

    def env(self, name, seq):
        p = os.path.join(self.d, name)
        body = base64.b64encode(json.dumps({"seq": seq}).encode()).decode()
        with open(p, "w") as f:
            json.dump({"v": 1, "kid": "k1", "alg": "ES256", "payload": body, "sig": "AA=="}, f)
        return p

    def test_above_everything_published_and_bundled(self):
        self.assertEqual(4, next_seq.next_seq(self.src, [os.path.join(self.d, "missing.json")]))
        self.assertEqual(8, next_seq.next_seq(self.src, [self.env("a.json", 7), self.env("b.json", 2)]))

    def test_record_never_goes_down(self):
        next_seq.record(5, self.src)
        self.assertEqual(5, load(self.src)["seq"])
        with self.assertRaises(SystemExit):
            next_seq.record(4, self.src)

    def test_a_broken_published_index_stops_the_publish(self):
        p = os.path.join(self.d, "bad.json")
        with open(p, "w") as f:
            f.write("{")
        with self.assertRaises(Exception):
            next_seq.next_seq(self.src, [p])


@unittest.skipUnless(shutil.which("openssl"), "openssl not installed")
class SignScriptTest(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()

    def tearDown(self):
        shutil.rmtree(self.d)

    def sh(self, *a):
        return subprocess.run(list(a), cwd=self.d, capture_output=True, text=True)

    def key(self, name):
        self.assertEqual(0, self.sh("openssl", "genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", name).returncode)
        self.assertEqual(0, self.sh("openssl", "pkey", "-in", name, "-pubout", "-out", name + ".pub").returncode)

    def test_signs_and_verifies_with_openssl(self):
        self.key("k.pem")
        p = os.path.join(self.d, "p.json")
        with open(p, "wb") as f:
            f.write(payload())
        script = os.path.join(HERE, "sign", "envelope.sh")
        r = self.sh("bash", script, p, "k1", "k.pem", "k.pem.pub")
        self.assertEqual(0, r.returncode, r.stderr)
        env = json.loads(r.stdout)
        self.assertEqual({"v", "kid", "alg", "payload", "sig"}, set(env))
        self.assertEqual((1, "k1", "ES256"), (env["v"], env["kid"], env["alg"]))
        with open(p, "rb") as f:
            self.assertEqual(f.read(), base64.b64decode(env["payload"]))
        with open(os.path.join(self.d, "s.der"), "wb") as f:
            f.write(base64.b64decode(env["sig"]))
        self.assertEqual(0, self.sh("openssl", "dgst", "-sha256", "-verify", "k.pem.pub", "-signature", "s.der", p).returncode)
        # another public key: refused, nothing printed
        self.key("o.pem")
        r = self.sh("bash", script, p, "k1", "k.pem", "o.pem.pub")
        self.assertNotEqual(0, r.returncode)
        self.assertEqual("", r.stdout)
        for kid in ("k1;rm", "x", "k1234", ""):
            self.assertNotEqual(0, self.sh("bash", script, p, kid, "k.pem", "k.pem.pub").returncode, kid)


class WorkflowTest(unittest.TestCase):
    """The publish workflow keeps the key in one small job (plan §3.2)."""

    def setUp(self):
        with open(WORKFLOW, encoding="utf-8") as f:
            self.text = f.read()
        self.jobs = {}
        cur = None
        for line in self.text.split("\njobs:\n", 1)[1].splitlines():
            m = re.match(r"^  ([a-z_]+):\s*$", line)
            if m:
                cur = m.group(1)
                self.jobs[cur] = []
            elif cur:
                self.jobs[cur].append(line)
        self.jobs = {k: "\n".join(v) for k, v in self.jobs.items()}

    def test_dispatch_only_from_main(self):
        on = self.text.split("\non:", 1)[1].split("\npermissions:", 1)[0]
        self.assertIn("workflow_dispatch", on)
        for t in ("push", "pull_request", "schedule", "workflow_run", "issue"):
            self.assertNotIn(t, on)
        self.assertNotIn("pull_request_target", self.text)
        self.assertIn("if: github.ref == 'refs/heads/main'", self.jobs["build"])

    def test_only_the_sign_job_sees_the_key(self):
        # readers (P2 fix round 1): the old-reader gate on the payload, before sign; no key, no write access
        self.assertEqual({"build", "readers", "sign", "record"}, set(self.jobs))
        self.assertIn("needs: [build, readers]", self.jobs["sign"])
        self.assertNotIn("permissions:", self.jobs["readers"])
        for name, body in self.jobs.items():
            if name != "sign":
                self.assertNotIn("secrets.", body, name)
                self.assertNotIn("environment:", body, name)
        s = self.jobs["sign"]
        self.assertIn("environment: content-publish", s)
        self.assertIn("if: github.ref == 'refs/heads/main' && vars.CONTENT_INDEX_KID != ''", s)
        self.assertIn("secrets.CONTENT_INDEX_KEY", s)
        self.assertNotIn("secrets.GITHUB_TOKEN", self.text)

    def test_the_sign_job_builds_and_installs_nothing(self):
        s = self.jobs["sign"]
        for banned in (r"\bgradle", r"\bpip\b", r"\bpython", r"\bnpm\b", r"setup-", r"blender", r"cache@", r"-artifact",
                       r"\bcurl\b", r"\bwget\b", r"\$\{\{ github\.event", r"\$\{\{ inputs"):
            self.assertIsNone(re.search(banned, s, re.IGNORECASE), banned)
        # its one checkout is sparse: the signing script and the public keys only
        self.assertEqual(1, s.count("actions/checkout@"))
        self.assertIn("sparse-checkout: |\n            tools/content/sign\n            tools/content/keys\n", s)
        self.assertIn("persist-credentials: false", s)
        # values reach scripts through env, never pasted into the script text
        for line in s.splitlines():
            if line.strip().startswith(("run:", "bash ", "printf", "echo", "gh ")):
                self.assertNotIn("${{", line, line)

    def test_actions_pinned_by_commit(self):
        for m in re.finditer(r"uses:\s*(\S+)", self.text):
            self.assertRegex(m.group(1), r"^[\w.-]+/[\w.-]+@[0-9a-f]{40}$")


class PinnedReleasesTest(unittest.TestCase):
    def test_lists_the_bundled_releases(self):
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "pinned_releases.py")], cwd=ROOT, capture_output=True, text=True)
        self.assertEqual(0, r.returncode, r.stderr)
        p = json.loads(payload())
        self.assertIn(p["human3d"][0]["release"] + ":", r.stdout)
        self.assertIn("content-index:", r.stdout)


if __name__ == "__main__":
    unittest.main()
