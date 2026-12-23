#!/usr/bin/env python3
"""Size gate (docs/diet-plan.md D1 acceptance 6; D3 fix round 1). Standard library only.

  python3 -I tools/size/check_size.py APK AAB [LATEST_JSON]

Two checks on the release APK and AAB, both from tools/size/baseline.json:

1. Per change: at most change.budget_bytes (600 KB) over the latest release-N on main. LATEST_JSON, written by
   the workflow from the GitHub API, holds {"baseline": "release-N", "apk_bytes": .., "aab_bytes": ..}; when it is
   missing, empty or unreadable, the committed change baseline is used instead.
2. Hard cap: at most total.budget_bytes (3 MB) over release-6, the last release before the diet module.

The AAB is what Play serves from (split APKs are smaller still); the universal APK is checked too because it
is what GitHub releases carry. A signature from another key changes the size by a few bytes only.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def latest_or(fallback, path):
    """The latest release's sizes from [path], or [fallback] when the file can't give both sizes."""
    if not path:
        return fallback
    try:
        with open(path, encoding="utf-8") as f:
            got = json.load(f)
        if isinstance(got, dict) and isinstance(got.get("apk_bytes"), int) and isinstance(got.get("aab_bytes"), int) \
                and str(got.get("baseline", "")).startswith("release-"):
            return {**fallback, "baseline": got["baseline"], "apk_bytes": got["apk_bytes"], "aab_bytes": got["aab_bytes"]}
    except (OSError, ValueError):
        pass
    return fallback


def check_one(name, ref, apk, aab):
    budget = ref["budget_bytes"]
    errors, lines = [], []
    for label, path, base in (("APK", apk, ref["apk_bytes"]), ("AAB", aab, ref["aab_bytes"])):
        size = os.path.getsize(path)
        growth = size - base
        lines.append(f"{name} {label}: {size:,} B, {growth:+,} B over {ref['baseline']} (budget {budget:,} B)")
        if growth > budget:
            errors.append(f"{label} grew {growth:,} B over {ref['baseline']}, more than the {name} budget of {budget:,} B")
    return lines, errors


def check(baseline, apk, aab, latest_path=None):
    change = latest_or(baseline["change"], latest_path)
    l1, e1 = check_one("change", change, apk, aab)
    l2, e2 = check_one("total", baseline["total"], apk, aab)
    return l1 + l2, e1 + e2


def main(argv):
    if len(argv) not in (2, 3):
        print(__doc__)
        return 2
    with open(os.path.join(HERE, "baseline.json"), encoding="utf-8") as f:
        baseline = json.load(f)
    lines, errors = check(baseline, argv[0], argv[1], argv[2] if len(argv) == 3 else None)
    for line in lines:
        print(line)
    for e in errors:
        print("FAIL:", e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
