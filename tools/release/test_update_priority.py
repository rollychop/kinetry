"""Tests for update_priority.py: python3 -I -m unittest discover -s tools/release -p 'test_*.py'"""
import datetime as dt
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import update_priority as up  # noqa: E402

TODAY = dt.date(2026, 12, 23)


def rel(tag, days_ago, priority=None, prerelease=False, draft=False):
    body = "Signed with the test key.\n" + (f"In-app update priority: {priority} (compulsory after x days)\n" if priority is not None else "")
    day = TODAY - dt.timedelta(days=days_ago)
    return {"tag_name": tag, "published_at": f"{day.isoformat()}T10:00:00Z", "prerelease": prerelease, "draft": draft, "body": body}


class PriorityTest(unittest.TestCase):
    def test_policy_values_map_to_priorities(self):
        self.assertEqual([0, 3, 4, 5], [up.decide(v, "", False, [], TODAY)[0] for v in ("14", "7", "3", "now")])

    def test_override_wins_over_the_file(self):
        self.assertEqual(4, up.decide("14", "3", False, [], TODAY)[0])

    def test_never_is_refused(self):
        with self.assertRaises(SystemExit):
            up.decide("never", "", False, [], TODAY)

    def test_carry_forward_takes_the_max_over_14_days(self):
        h = [rel("release-10", 3, 5), rel("release-9", 10, 3)]
        self.assertEqual((5, "release-10"), up.decide("14", "", False, h, TODAY))
        # A stricter choice now beats the history.
        self.assertEqual((5, ""), up.decide("now", "", False, [rel("release-9", 1, 3)], TODAY))

    def test_day_14_counts_day_15_doesnt(self):
        self.assertEqual(3, up.decide("14", "", False, [rel("release-8", 14, 3)], TODAY)[0])
        self.assertEqual(0, up.decide("14", "", False, [rel("release-8", 15, 3)], TODAY)[0])

    def test_prereleases_drafts_and_other_tags_dont_carry(self):
        h = [rel("debug-99", 1, 5, prerelease=True), rel("release-7", 1, 5, draft=True), rel("data-v3", 1, 5), rel("release-6", 1)]
        self.assertEqual(0, up.decide("14", "", False, h, TODAY)[0])

    def test_test_only_builds_are_always_0(self):
        self.assertEqual((0, ""), up.decide("now", "now", True, [rel("release-10", 1, 5)], TODAY))

    def test_reads_the_policy_file(self):
        root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
        self.assertIn(up.read_policy(os.path.join(root, "release", "update-policy.properties")), up.DAYS_TO_PRIORITY)


if __name__ == "__main__":
    unittest.main()
