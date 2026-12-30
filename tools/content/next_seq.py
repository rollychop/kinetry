#!/usr/bin/env python3
"""The content index's next seq, and recording a published one (reviews/3d-packs-plan.md §3.4).

    python3 -I tools/content/next_seq.py tools/content/index-src.json [published-envelope ...]
        prints max(bundled seq, every published payload's seq) + 1; a missing envelope file is skipped,
        an unreadable one fails (look before publishing over it)
    python3 -I tools/content/next_seq.py --record SEQ tools/content/index-src.json
        sets the bundled seq to SEQ (never lower), so the next app bundles what was published

Apps refuse any index whose seq is not above the highest they have accepted, and prefer their bundled index on a
tie, so seq only ever goes up. Standard library only; reads the payload without checking the signature (the app
does that); the seq is only ever raised by what it finds.
"""
import base64
import json
import os
import sys


def published_seq(path):
    with open(path, "rb") as f:
        env = json.loads(f.read().decode("utf-8"))
    payload = json.loads(base64.b64decode(env["payload"], validate=True).decode("utf-8"))
    seq = payload["seq"]
    if not isinstance(seq, int) or seq < 1:
        raise ValueError(f"{path}: seq {seq!r}")
    return seq


def next_seq(src, envelopes):
    with open(src, encoding="utf-8") as f:
        seq = int(json.load(f)["seq"])
    for e in envelopes:
        if os.path.isfile(e):
            seq = max(seq, published_seq(e))
    return seq + 1


def record(seq, src):
    with open(src, encoding="utf-8") as f:
        s = json.load(f)
    if seq < int(s["seq"]):
        raise SystemExit(f"seq {seq} is below the bundled {s['seq']}")
    s["seq"] = seq
    with open(src, "w", encoding="utf-8") as f:
        f.write(json.dumps(s, indent=2, ensure_ascii=False) + "\n")


def main(argv):
    if argv[:1] == ["--record"]:
        record(int(argv[1]), argv[2])
        return 0
    if not argv:
        raise SystemExit(__doc__)
    print(next_seq(argv[0], argv[1:]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
