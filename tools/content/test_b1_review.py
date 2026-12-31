"""Packs P3 batch B1 critical review (reviews/3d-b1-review.md): the sign path. No network.

R-S4 (should, before the first sign): content-index.yml signs tools/content/index-candidate.json without checking that
every file it names is on its files_release as pinned (the readers job reads the committed files in tools/content/moves,
not the published ones). A candidate whose content-files-<n> was never published, or a set rebaked without a new tag,
would be signed and every phone would get 404s or hash misses. The build (or readers) job should download each pinned
file from https://github.com/rollychop/kinetry/releases/download/<release>/<file> and check bytes + SHA-256 (as the
moves3d publish job's verify step does) before sign runs.
"""
import os
import re
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))


def job(text, name):
    """The text of job [name] in a workflow (from its '  name:' line to the next top-level job)."""
    m = re.search(rf"^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n|\Z)", text, re.S | re.M)
    return m.group(1) if m else ""


class B1ReviewSignPathTest(unittest.TestCase):
    @unittest.skip("B1 review R-S4: the sign path does not check the candidate's files are published as pinned")
    def test_the_candidate_files_are_checked_on_their_release_before_signing(self):
        wf = open(os.path.join(ROOT, ".github/workflows/content-index.yml"), encoding="utf-8").read()
        before_sign = job(wf, "build") + job(wf, "readers")
        steps = re.split(r"\n\s*- name: ", before_sign)
        self.assertTrue(any("releases/download/" in s and "sha256" in s for s in steps),
                        "no step before sign fetches the pinned files from their release and checks their SHA-256")


if __name__ == "__main__":
    unittest.main()
