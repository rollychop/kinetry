#!/usr/bin/env python3
"""Size gate (docs/diet-plan.md D1 acceptance 6): the release APK and AAB may grow at most budget_bytes over
the committed baseline (tools/size/baseline.json). Standard library only.

  python3 -I tools/size/check_size.py APK AAB

The AAB is what Play serves from (split APKs are smaller still); the universal APK is checked too because it
is what GitHub releases carry. A signature from another key changes the size by a few bytes only.
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def check(baseline, apk, aab):
    budget = baseline["budget_bytes"]
    errors, lines = [], []
    for label, path, base in (("APK", apk, baseline["apk_bytes"]), ("AAB", aab, baseline["aab_bytes"])):
        size = os.path.getsize(path)
        growth = size - base
        lines.append(f"{label}: {size:,} B, {growth:+,} B over {baseline['baseline']} (budget {budget:,} B)")
        if growth > budget:
            errors.append(f"{label} grew {growth:,} B over {baseline['baseline']}, more than the {budget:,} B budget")
    return lines, errors


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    with open(os.path.join(HERE, "baseline.json"), encoding="utf-8") as f:
        baseline = json.load(f)
    lines, errors = check(baseline, argv[0], argv[1])
    for line in lines:
        print(line)
    for e in errors:
        print("FAIL:", e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
