#!/usr/bin/env python3
"""Builds the 3D content index payload (schema 1, reviews/3d-packs-plan.md §4) from the pinned pack manifests.

    python3 -I tools/content/build_index.py            # writes tools/content/index-payload.json (bundled in the APK)
    python3 -I tools/content/build_index.py --check    # fails if the committed payload is stale (CI)
    python3 -I tools/content/build_index.py --seq 8 --channel beta --published 2027-01-10T08:00:00Z --out p.json
    python3 -I tools/content/build_index.py --candidate          # writes tools/content/index-candidate.json (unsigned)
    python3 -I tools/content/build_index.py --candidate --check  # fails if the committed candidate is stale (CI)
    python3 -I tools/content/build_index.py --candidate --seq 8 --channel beta --published ... --out p.json  # the signer

--candidate (packs P3): the index the next signed publish will carry, unsigned, committed for review. It is the bundled
payload plus every content batch listed in tools/content/candidate-src.json (tools/content/batches/<b>.json: moves
baked like motion pack v1's, kept out of the bundled index so the app needs no update), with every move and prop
stamped with candidate-src.json's files_release (one new content-files-<n> release holds every file it names; the
moves3d publish job makes it). The bundled payload itself is never changed by a batch.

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


def with_batches(moves, cand, batches):
    """The baked pieces plus each batch (in candidate-src.json's order), every move and prop on the candidate's
    files_release; a move or exercise listed twice is refused."""
    rel = cand.get("files_release")
    if not (isinstance(rel, str) and FILES_RELEASE.fullmatch(rel)):
        raise SystemExit(f"candidate-src.json files_release {rel!r}: content-files or content-files-<n>")
    out = {k: list((moves or {}).get(k, [])) for k in ("props", "moves", "credits")}
    out.update({k: dict((moves or {}).get(k, {})) for k in ("exercises", "archetypes")})
    for b in batches:
        for k in ("props", "moves", "credits"):
            have = {e["id"] for e in out[k]}
            for e in b.get(k, []):
                if e["id"] in have:
                    raise SystemExit(f"{k[:-1]} {e['id']} listed twice")
                out[k].append(e)
        for k in ("exercises", "archetypes"):
            for key, v in b.get(k, {}).items():
                if key in out[k]:
                    raise SystemExit(f"{k[:-1]} {key} mapped twice")
                out[k][key] = v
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
    ap.add_argument("--candidate", action="store_true")
    ap.add_argument("--candidate-src", default=os.path.join(HERE, "candidate-src.json"))
    a = ap.parse_args(argv)
    muscles = load(a.muscles) if os.path.isfile(a.muscles) else None
    moves = load(a.moves) if os.path.isfile(a.moves) else None
    src = load(a.src)
    if a.candidate:
        cand = load(a.candidate_src)
        batches = [load(os.path.join(HERE, "batches", f"{b}.json")) for b in cand.get("batches", [])]
        moves = with_batches(moves, cand, batches)
        # every baked move and prop goes on the candidate's release; index-src's own extras keep theirs
        src = dict(src, files_release=cand["files_release"])
        if a.out == os.path.join(HERE, "index-payload.json"):
            a.out = os.path.join(HERE, "index-candidate.json")
    data = build(load(a.human3d), muscles, src, a.seq, a.channel, a.published, moves)
    if a.check:
        have = open(a.out, "rb").read() if os.path.isfile(a.out) else b""
        if have != data:
            print(f"FAIL: {os.path.relpath(a.out, ROOT)} is stale: run python3 -I tools/content/build_index.py{' --candidate' if a.candidate else ''}")
            return 1
        print(f"Content index {'candidate' if a.candidate else 'payload'} is up to date.")
        return 0
    with open(a.out, "wb") as f:
        f.write(data)
    print(f"wrote {a.out} ({len(data)} bytes, seq {json.loads(data)['seq']})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
