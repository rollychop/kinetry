"""Tester pass on update_priority.py and the release wiring around it.

python3 -I -m unittest discover -s tools/release -p 'test_*.py'
"""
import datetime as dt
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import update_priority as up  # noqa: E402

TODAY = dt.date(2026, 12, 23)


def rel(tag, days_ago, priority=None, prerelease=False, draft=False, body=None, published=None):
    if body is None:
        body = "Notes.\n" + (f"In-app update priority: {priority} (compulsory after x days on Play)\n" if priority is not None else "")
    day = TODAY - dt.timedelta(days=days_ago)
    return {"tag_name": tag, "published_at": published if published is not None else f"{day.isoformat()}T10:00:00Z",
            "prerelease": prerelease, "draft": draft, "body": body}


class PriorityBreakTest(unittest.TestCase):
    def test_every_choice_against_every_carried_priority(self):
        for value, chosen in up.DAYS_TO_PRIORITY.items():
            for carried in range(0, 6):
                h = [rel("release-9", 2, carried)]
                p, tag = up.decide(value, "", False, h, TODAY)
                self.assertEqual(max(chosen, carried), p, f"{value} carried {carried}")
                self.assertEqual("release-9" if carried > chosen else "", tag)

    def test_an_override_can_tighten_but_never_loosen_a_recent_strict_release(self):
        h = [rel("release-10", 1, 5)]
        self.assertEqual(5, up.decide("14", "14", False, h, TODAY)[0])
        self.assertEqual(5, up.decide("now", "7", False, h, TODAY)[0])

    def test_the_max_wins_not_the_latest(self):
        h = [rel("release-12", 1, 3), rel("release-11", 5, 5), rel("release-10", 9, 4)]
        self.assertEqual((5, "release-11"), up.decide("14", "", False, h, TODAY))

    def test_future_dated_and_undated_releases_dont_carry(self):
        h = [rel("release-12", -3, 5), rel("release-11", 0, 4, published=""), rel("release-10", 0, 4, published="garbage")]
        self.assertEqual(0, up.decide("14", "", False, h, TODAY)[0])
        self.assertEqual(5, up.decide("14", "", False, [rel("release-12", 0, 5)], TODAY)[0], "today counts")

    def test_only_a_real_priority_line_counts(self):
        bodies = [
            "In-app update priority: 50 (typo)\n",
            "In-app update priority: 9\n",
            "Text In-app update priority: 5 inline\n",
            "In-app update priority:5\n",
            "in-app update priority: 5\n",
            "",
        ]
        for b in bodies:
            self.assertEqual(0, up.decide("14", "", False, [rel("release-3", 1, body=b)], TODAY)[0], repr(b))
        # The line further down the notes still counts.
        self.assertEqual(4, up.decide("14", "", False, [rel("release-3", 1, body="a\nb\nIn-app update priority: 4 (x)\n")], TODAY)[0])

    def test_tags_that_only_look_like_releases_dont_carry(self):
        for t in ("release-", "release-7a", "Release-7", "release-7-hotfix", "debug-7", "data-v1", None, ""):
            self.assertEqual(0, up.decide("14", "", False, [rel(t, 1, 5)], TODAY)[0], repr(t))

    def test_bad_values_are_refused(self):
        for v in ("never", "0", "1", "30", "Now", " 7", "14 days"):
            with self.assertRaises(SystemExit, msg=v):
                up.decide(v, "", False, [], TODAY)
        with self.assertRaises(SystemExit):
            up.decide("14", "never", False, [], TODAY)

    def test_test_only_ignores_everything_including_a_bad_value(self):
        self.assertEqual((0, ""), up.decide("never", "garbage", True, [rel("release-1", 0, 5)], TODAY))

    def test_every_priority_maps_back_to_the_apps_table(self):
        # Must agree with UpdatePolicy.forceAfterDays (0-2 -> 14, 3 -> 7, 4 -> 3, 5 -> now).
        self.assertEqual({0: "14", 1: "14", 2: "14", 3: "7", 4: "3", 5: "now"}, up.PRIORITY_TO_DAYS)
        for days, p in up.DAYS_TO_PRIORITY.items():
            self.assertEqual(days, up.PRIORITY_TO_DAYS[p])

    def test_main_end_to_end(self):
        with tempfile.TemporaryDirectory() as d:
            policy = os.path.join(d, "p.properties")
            hist = os.path.join(d, "h.json")
            with open(policy, "w") as f:
                f.write("# comment\nforceAfterDays=7\n")
            with open(hist, "w") as f:
                json.dump([rel("release-4", 3, 5)], f)
            out = subprocess.run(
                [sys.executable, "-I", os.path.join(HERE, "update_priority.py"), "--policy", policy, "--history", hist,
                 "--today", TODAY.isoformat(), "--override", "  ", "--test-only", " FALSE ", "--history-complete", "true"],
                capture_output=True, text=True, check=True,
            ).stdout.splitlines()
            self.assertEqual(["priority=5", "force_after_days=now", "carried_from=release-4"], out)

    def test_policy_file_without_the_line_fails_loudly(self):
        # Including "forceAfterDays = 7" with spaces (valid .properties): the release run stops, it never guesses.
        for text in ("forceAfter=14\n", "forceAfterDays = 7\n", "#forceAfterDays=7\n"):
            with tempfile.TemporaryDirectory() as d:
                p = os.path.join(d, "p.properties")
                with open(p, "w") as f:
                    f.write(text)
                with self.assertRaises(SystemExit, msg=text):
                    up.read_policy(p)


class ReleaseWiringTest(unittest.TestCase):
    """The workflow around the script: what a typo there would silently break."""

    def setUp(self):
        with open(os.path.join(ROOT, ".github", "workflows", "release-build.yml"), encoding="utf-8") as f:
            self.wf = f.read()

    def test_notes_line_matches_what_the_script_reads(self):
        m = re.search(r'echo "(In-app update priority: \$\{PRIORITY\}[^"]*)"', self.wf)
        self.assertIsNotNone(m, "release notes must carry the priority line")
        line = m.group(1).replace("${PRIORITY}", "4").replace("${FORCE_AFTER}", "3")
        self.assertIsNotNone(up.LINE.search(line), line)

    def test_version_json_fields_match_the_apps_schema(self):
        m = re.search(r"printf '(\{[^']*\})", self.wf)
        self.assertIsNotNone(m)
        keys = re.findall(r'"(\w+)":', m.group(1))
        self.assertEqual(["schema", "versionCode", "versionName", "tag", "certSha256"], keys)
        self.assertIn('"schema":1', m.group(1))
        self.assertIn('"tag":"release-%d"', m.group(1))

    def test_published_as_draft_first_then_latest(self):
        create = self.wf.index("gh release create")
        upload = self.wf.index("gh release upload")
        publish = self.wf.index("--draft=false --latest")
        self.assertIn("--draft", self.wf[create:upload])
        self.assertLess(create, upload)
        self.assertLess(upload, publish)

    def test_history_read_is_large_enough(self):
        # Carry-forward looks 14 days back. Debug and data prereleases share the list, so it is read page by page
        # until it reaches past the window, and the script is told whether the list ended.
        m = re.search(r"releases\?per_page=(\d+)&page=\$\{PAGE\}", self.wf)
        self.assertIsNotNone(m)
        self.assertGreaterEqual(int(m.group(1)), 50)
        self.assertIn('--history-complete "$COMPLETE"', self.wf)

    def test_play_action_is_pinned_and_its_job_least_privileged(self):
        m = re.search(r"uses: r0adkll/upload-google-play@(\S+)", self.wf)
        self.assertIsNotNone(m)
        self.assertRegex(m.group(1), r"^[0-9a-f]{40}$", "pinned to a full commit, not a movable tag")
        job = self.wf[self.wf.index("  play-upload:"):]
        self.assertIn("contents: read", job)
        self.assertNotIn("secrets.PLAY_SERVICE_ACCOUNT_JSON", self.wf[:self.wf.index("  play-upload:")], "the secret is read only in its job")
        self.assertIn("permissions: {}", self.wf)
        self.assertIn("cancel-in-progress: false", self.wf)


class HistoryWindowTest(unittest.TestCase):
    """Fail closed when the release history may be cut off inside the 14-day window."""

    def _run(self, history, complete, lines=False):
        with tempfile.TemporaryDirectory() as d:
            policy = os.path.join(d, "p.properties")
            hist = os.path.join(d, "h.json")
            with open(policy, "w") as f:
                f.write("forceAfterDays=14\n")
            with open(hist, "w") as f:
                if lines:
                    f.write("".join(json.dumps(r) + "\n" for r in history))
                else:
                    json.dump(history, f)
            return subprocess.run(
                [sys.executable, "-I", os.path.join(HERE, "update_priority.py"), "--policy", policy, "--history", hist,
                 "--today", TODAY.isoformat(), "--history-complete", complete],
                capture_output=True, text=True,
            )

    def test_a_cut_off_list_fails_closed(self):
        # 100 debug prereleases from the last 3 days, and nothing older: release-9 (priority 5) may be on page 2.
        page = [rel(f"debug-{i}", i % 3, prerelease=True) for i in range(100)]
        r = self._run(page, "false")
        self.assertEqual(1, r.returncode, r.stdout)
        self.assertNotIn("priority=", r.stdout)

    def test_a_list_that_reaches_past_the_window_is_enough(self):
        h = [rel("debug-5", 1, prerelease=True), rel("release-9", 4, 5), rel("debug-1", 20, prerelease=True)]
        r = self._run(h, "false", lines=True)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("priority=5", r.stdout)

    def test_a_complete_list_is_enough_even_if_short(self):
        r = self._run([rel("release-9", 2, 3)], "true", lines=True)
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("priority=3", r.stdout)

    def test_an_empty_complete_list_gives_the_policy(self):
        r = self._run([], "true")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("priority=0", r.stdout)


class NoUpdateSimulatorInReleaseTest(unittest.TestCase):
    """The debug update simulator (FakeAppUpdateManager) must never be reachable in a release build."""

    MAIN = os.path.join(ROOT, "app", "src", "main", "java")

    def _sources(self):
        for d, _, files in os.walk(self.MAIN):
            for n in files:
                if n.endswith(".kt"):
                    p = os.path.join(d, n)
                    with open(p, encoding="utf-8") as f:
                        yield p, f.read().splitlines()

    def test_fake_manager_only_in_the_simulator(self):
        for p, lines in self._sources():
            if os.path.basename(p) == "UpdateSimulator.kt":
                continue
            for i, l in enumerate(lines):
                self.assertNotIn("FakeAppUpdateManager", l, f"{p}:{i + 1}")

    def test_every_route_to_the_simulator_is_behind_build_config_debug(self):
        # A use of the simulator object or screen, or a navigation to its route (a nullable callback parameter that
        # callers leave null is not a route).
        use = re.compile(r"\bUpdateSimulator(Screen)?\b|\bRoutes\.DEV_UPDATES\b")
        for p, lines in self._sources():
            if os.path.basename(p) == "UpdateSimulator.kt":
                continue
            for i, l in enumerate(lines):
                code = l.split("//")[0]
                if not use.search(code) or code.strip().startswith(("*", "/*")):
                    continue
                window = "\n".join(lines[max(0, i - 2):i + 1])
                self.assertIn("BuildConfig.DEBUG", window, f"{p}:{i + 1}: {l.strip()}")

    def test_the_simulator_refuses_to_run_outside_debug(self):
        p = os.path.join(self.MAIN, "app", "klabs", "kinetry", "update", "UpdateSimulator.kt")
        with open(p, encoding="utf-8") as f:
            src = f.read()
        self.assertIn("check(BuildConfig.DEBUG)", src)

    def test_release_build_has_no_debug_source_set_leak(self):
        # The simulator lives in main/ behind BuildConfig.DEBUG (R8 drops it). Nothing under release/ may add it back.
        rel = os.path.join(ROOT, "app", "src", "release")
        if os.path.isdir(rel):
            for d, _, files in os.walk(rel):
                for n in files:
                    with open(os.path.join(d, n), encoding="utf-8", errors="ignore") as f:
                        self.assertNotIn("UpdateSimulator", f.read(), n)


if __name__ == "__main__":
    unittest.main()
