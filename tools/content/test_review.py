"""P0 code review checks on the publish workflow (reviews/3d-packs-p0-review.md). Skipped tests show should-fix items;
the fixer removes the skip. python3 -I -m unittest discover -s tools/content
"""
import os
import re
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
WORKFLOW = os.path.join(ROOT, ".github", "workflows", "content-index.yml")


def text():
    with open(WORKFLOW, encoding="utf-8") as f:
        return f.read()


def job(name):
    t = text()
    m = re.search(rf"^  {name}:\n(.*?)(?=^  [a-z][a-z0-9_-]*:\n|\Z)", t, re.M | re.S)
    assert m, name
    return m.group(1)


class PublishReviewTest(unittest.TestCase):
    def test_no_pull_request_or_target_triggers(self):
        head = text().split("jobs:", 1)[0]
        self.assertNotIn("pull_request", head)
        self.assertNotIn("push:", head)
        self.assertNotIn("schedule:", head)

    def test_the_key_is_only_named_in_the_sign_job(self):
        for j in ("build", "record"):
            self.assertNotIn("CONTENT_INDEX_KEY", job(j), j)
        self.assertIn("environment: content-publish", job("sign"))

    def test_the_key_is_never_echoed(self):
        s = job("sign")
        self.assertNotIn("set -x", s)
        for line in s.splitlines():
            if "$KEY" in line:
                self.assertTrue(re.search(r'\[ -z "\$KEY" \]|printf .%s\\n. "\$KEY" >', line), line)

    @unittest.skip("R-W1 should-fix: the sign job does not repeat the main-only check (relies on build being skipped + the environment's branch rule)")
    def test_sign_job_checks_main_itself(self):
        self.assertIn("refs/heads/main", job("sign").split("steps:", 1)[0])

    @unittest.skip("R-W2 should-fix: a failed download of the published index is swallowed (|| true), so the next seq can be at or below the live one")
    def test_next_seq_does_not_swallow_a_failed_download(self):
        self.assertNotRegex(job("build"), r"gh release download content-index[^\n]*\|\| true")


if __name__ == "__main__":
    unittest.main()
