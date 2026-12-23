"""Tests for check_release_strip.py: python3 -I -m unittest discover -s tools/release -p 'test_*.py'"""
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_release_strip as crs  # noqa: E402


class StripTest(unittest.TestCase):
    def _files(self, d, mapping, dex=b"dex\n"):
        apk = os.path.join(d, "a.apk")
        with zipfile.ZipFile(apk, "w") as z:
            z.writestr("classes.dex", dex)
        m = os.path.join(d, "mapping.txt")
        with open(m, "w") as f:
            f.write(mapping)
        return apk, m

    def test_clean_release(self):
        with tempfile.TemporaryDirectory() as d:
            apk, m = self._files(d, "app.klabs.kinetry.MainActivity -> app.klabs.kinetry.MainActivity:\n    void onCreate() -> onCreate\n")
            self.assertEqual([], crs.problems(apk, m))

    def test_a_kept_simulator_fails(self):
        with tempfile.TemporaryDirectory() as d:
            apk, m = self._files(d, "app.klabs.kinetry.update.UpdateSimulator -> a.b:\ncom.google.android.play.core.appupdate.testing.FakeAppUpdateManager -> c.d:\n")
            self.assertEqual(2, len(crs.problems(apk, m)))

    def test_the_simulators_text_in_the_dex_fails(self):
        with tempfile.TemporaryDirectory() as d:
            apk, m = self._files(d, "a.B -> a.B:\n", dex=b"xx Accept the flow and start the download yy")
            self.assertEqual(1, len(crs.problems(apk, m)))

    def test_an_empty_mapping_fails(self):
        with tempfile.TemporaryDirectory() as d:
            apk, m = self._files(d, "")
            self.assertTrue(crs.problems(apk, m))


if __name__ == "__main__":
    unittest.main()
