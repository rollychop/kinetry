#!/usr/bin/env python3
"""Picks the Play in-app update priority for a release (docs/release-checklist.md "In-app updates").

Usage (from the repository root):
  python3 -I tools/release/update_priority.py --policy release/update-policy.properties \
      [--override 14|7|3|now|''] [--test-only true|false] --history releases.json [--history-complete true|false] \
      --today YYYY-MM-DD

- The chosen value is --override when given, else forceAfterDays in the policy file: 14 -> 0, 7 -> 3, 3 -> 4,
  now -> 5 (the installed app maps 0-2 to 14 days, 3 to 7, 4 to 3, 5 to the next safe moment).
- Carry-forward: Play doesn't say how it combines priorities across skipped versions (max or latest), so a
  production release takes the max of its chosen value and the priority of every production release published in
  the last 14 days. Under either rule, a stricter release then can't be cancelled by a later default one.
  History is the GitHub releases list (gh api repos/<repo>/releases): non-draft, non-prerelease `release-<n>`
  tags whose notes carry a line "In-app update priority: <p>".
- The history is a JSON list or one release per line (gh api --jq '.[]', page after page). It must cover the
  whole window: fails closed (exit 1) unless --history-complete true (the list ended) or some release in it is older
  than the window (the pages, newest first, reached past it). A cut-off list could drop a strict release and let a
  later default one cancel it.
- --test-only true (an internal-only test build) always gives 0: priority is sticky across tracks.

Prints `priority=<p>`, `force_after_days=<d>` and `carried_from=<tag or empty>` lines (for $GITHUB_OUTPUT), and
a readable line on stderr. Python standard library only.
"""
import argparse
import datetime as dt
import json
import re
import sys

DAYS_TO_PRIORITY = {"14": 0, "7": 3, "3": 4, "now": 5}
PRIORITY_TO_DAYS = {0: "14", 1: "14", 2: "14", 3: "7", 4: "3", 5: "now"}
CARRY_DAYS = 14
TAG = re.compile(r"^release-[0-9]+$")
LINE = re.compile(r"^In-app update priority: ([0-5])\b", re.MULTILINE)


def read_policy(path):
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line.startswith("forceAfterDays="):
                return line.split("=", 1)[1].strip()
    raise SystemExit(f"{path}: no forceAfterDays line")


def chosen_priority(value):
    if value not in DAYS_TO_PRIORITY:
        raise SystemExit(f"forceAfterDays must be one of {sorted(DAYS_TO_PRIORITY)}, got {value!r}")
    return DAYS_TO_PRIORITY[value]


def carried(history, today):
    """The highest priority (and its tag) of production releases published in the last CARRY_DAYS days."""
    best, tag = 0, ""
    for r in history:
        if r.get("draft") or r.get("prerelease") or not TAG.match(r.get("tag_name") or ""):
            continue
        published = (r.get("published_at") or "")[:10]
        try:
            day = dt.date.fromisoformat(published)
        except ValueError:
            continue
        if not (0 <= (today - day).days <= CARRY_DAYS):
            continue
        m = LINE.search(r.get("body") or "")
        if m and int(m.group(1)) > best:
            best, tag = int(m.group(1)), r["tag_name"]
    return best, tag


def release_day(r):
    """The day a release was published (or created, for drafts), or None."""
    for key in ("published_at", "created_at"):
        try:
            return dt.date.fromisoformat((r.get(key) or "")[:10])
        except ValueError:
            continue
    return None


def covers_window(history, today, complete):
    """True when the history can hold every release of the last CARRY_DAYS days."""
    if complete:
        return True
    days = [d for d in (release_day(r) for r in history) if d is not None]
    return any((today - d).days > CARRY_DAYS for d in days)


def read_history(path):
    """A JSON list, or one JSON object per line."""
    with open(path, encoding="utf-8") as f:
        text = f.read()
    stripped = text.strip()
    if not stripped:
        return []
    if stripped.startswith("["):
        return json.loads(stripped)
    return [json.loads(line) for line in stripped.splitlines() if line.strip()]


def decide(policy_value, override, test_only, history, today):
    if test_only:
        return 0, ""
    value = override if override else policy_value
    p = chosen_priority(value)
    c, tag = carried(history, today)
    return (c, tag) if c > p else (p, "")


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--policy", required=True)
    ap.add_argument("--override", default="")
    ap.add_argument("--test-only", default="false")
    ap.add_argument("--history", required=True)
    ap.add_argument("--history-complete", default="false")
    ap.add_argument("--today", required=True)
    a = ap.parse_args(argv)
    history = read_history(a.history)
    today = dt.date.fromisoformat(a.today)
    test_only = a.test_only.strip().lower() == "true"
    if not test_only and not covers_window(history, today, a.history_complete.strip().lower() == "true"):
        print(f"The release history doesn't reach {CARRY_DAYS} days back: refusing to guess the priority.", file=sys.stderr)
        return 1
    p, tag = decide(read_policy(a.policy), a.override.strip(), a.test_only.strip().lower() == "true", history, today)
    print(f"priority={p}")
    print(f"force_after_days={PRIORITY_TO_DAYS[p]}")
    print(f"carried_from={tag}")
    note = f" (carried from {tag})" if tag else ""
    print(f"In-app update priority {p}: compulsory after {PRIORITY_TO_DAYS[p]} days{note}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
