#!/usr/bin/env python3
"""Builds the 3D content index payload (schema 1, reviews/3d-packs-plan.md §4) from the pinned pack manifests.

    python3 -I tools/content/build_index.py            # writes tools/content/index-payload.json (bundled in the APK)
    python3 -I tools/content/build_index.py --check    # fails if the committed payload is stale (CI)
    python3 -I tools/content/build_index.py --seq 8 --channel beta --published 2027-01-10T08:00:00Z --out p.json

Inputs: tools/human3d/human3d-manifest.json and tools/human3d/muscles3d-manifest.json (written by the pack
publish jobs), tools/content/moves-src.json (the baked moves, our dumbbell, the exercise and archetype maps,
captions and credits: written by the move baker, tools/motion, packs P2) and tools/content/index-src.json (the
index's own seq, `files_release`: the content-files release the baked moves and props are published on, stamped on
each of them as `release`; any moves, props, maps or credits there are added after the baked ones, with their own
release). Only the keys the app reads go in, values copied as they are. No URL is written:
the app builds every URL itself from the release tag and the file name (ContentUrls). The output is canonical
(sorted keys, no spaces) so the same inputs always give the same bytes, which the publish job signs as they are.
Standard library only.
"""
import argparse
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SCHEMA = 1
REPO = "rollychop/kinetry"
MUSCLES_FORMAT = 1
CHANNELS = ("stable", "beta")
STAMP = re.compile(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ")
# ContentUrls.isFilesTag: the first release of move and prop files, or a later full set under a new tag
FILES_RELEASE = re.compile(r"content-files(-[1-9][0-9]{0,3})?")
FILE = ("file", "sha256", "bytes")


def pick(o, keys):
    return {k: o[k] for k in keys if k in o}


def human3d_section(m):
    bodies = {}
    for key, b in m["bodies"].items():
        out = {
            "sex": b["sex"], "height_m": b["height_m"], "zip": pick(b["zip"], FILE),
            "lods": [pick(l, ("file", "sha256", "bytes", "tris", "bones")) for l in b["lods"]],
            "parts": {k: pick(p, ("file", "sha256", "bytes", "texture")) for k, p in (b.get("parts") or {}).items() if k != "fit"},
            "textures": [pick(t, FILE) for t in b.get("textures") or []],
        }
        if b.get("skin") and "albedo_skin_srgb" in b["skin"]:
            out["skin"] = {"albedo_skin_srgb": b["skin"]["albedo_skin_srgb"]}
        bodies[key] = out
    return {
        "format": m["human3dVersion"], "minApp": 1, "release": m["release"], "bodies": bodies,
        "probe": pick(m["probe"], FILE), "credits": list(m["licence"].get("credits") or []),
    }


def muscles_section(m):
    if not m.get("gate_ok"):
        raise SystemExit("muscles3d-manifest.json: gate not passed")
    bodies = {k: {"zip": pick(b["zip"], FILE), "lods": [pick(l, ("file", "sha256", "bytes", "skin_sha256")) for l in b["lods"]]}
              for k, b in m["bodies"].items()}
    return {"format": MUSCLES_FORMAT, "minApp": 1, "release": m["release"], "bodies": bodies}


def merged(src, moves):
    """The baked pieces (moves-src.json) first, each stamped with index-src.json's files_release, then any listed in
    index-src.json."""
    moves = moves or {}
    rel = src.get("files_release")
    if rel is not None and not (isinstance(rel, str) and FILES_RELEASE.fullmatch(rel)):
        raise SystemExit(f"files_release {rel!r}: content-files or content-files-<n>")
    out = {}
    for k in ("props", "moves", "credits"):
        baked = list(moves.get(k, []))
        if rel is not None and k != "credits":
            baked = [dict(e, release=rel) for e in baked]
        out[k] = baked + list(src.get(k, []))
    for k in ("exercises", "archetypes"):
        d = dict(moves.get(k, {}))
        d.update(src.get(k, {}))
        out[k] = d
    return out


def build(human3d, muscles, src, seq=None, channel="stable", published=None, moves=None):
    if channel not in CHANNELS:
        raise SystemExit(f"channel {channel!r}")
    if published is not None and not STAMP.fullmatch(published):
        raise SystemExit("published: YYYY-MM-DDTHH:MM:SSZ")
    p = {
        "schema": SCHEMA, "seq": int(src["seq"] if seq is None else seq), "channel": channel, "repo": REPO,
        "human3d": [human3d_section(human3d)],
        "muscles": [muscles_section(muscles)] if muscles is not None else [],
    }
    p.update(merged(src, moves))
    if p["seq"] < 1:
        raise SystemExit("seq must be >= 1")
    if published:
        p["published"] = published
    return canonical(p)


def canonical(p):
    """The payload bytes the publish job signs: sorted keys, no spaces, UTF-8, one trailing newline."""
    return (json.dumps(p, sort_keys=True, separators=(",", ":"), ensure_ascii=False) + "\n").encode("utf-8")


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--human3d", default=os.path.join(ROOT, "tools", "human3d", "human3d-manifest.json"))
    ap.add_argument("--muscles", default=os.path.join(ROOT, "tools", "human3d", "muscles3d-manifest.json"))
    ap.add_argument("--src", default=os.path.join(HERE, "index-src.json"))
    ap.add_argument("--moves", default=os.path.join(HERE, "moves-src.json"))
    ap.add_argument("--out", default=os.path.join(HERE, "index-payload.json"))
    ap.add_argument("--seq", type=int)
    ap.add_argument("--channel", default="stable")
    ap.add_argument("--published")
    ap.add_argument("--check", action="store_true")
    a = ap.parse_args(argv)
    muscles = load(a.muscles) if os.path.isfile(a.muscles) else None
    moves = load(a.moves) if os.path.isfile(a.moves) else None
    data = build(load(a.human3d), muscles, load(a.src), a.seq, a.channel, a.published, moves)
    if a.check:
        have = open(a.out, "rb").read() if os.path.isfile(a.out) else b""
        if have != data:
            print(f"FAIL: {os.path.relpath(a.out, ROOT)} is stale: run python3 -I tools/content/build_index.py")
            return 1
        print("Content index payload is up to date.")
        return 0
    with open(a.out, "wb") as f:
        f.write(data)
    print(f"wrote {a.out} ({len(data)} bytes, seq {json.loads(data)['seq']})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
