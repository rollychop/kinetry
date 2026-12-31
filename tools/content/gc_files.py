#!/usr/bin/env python3
"""Garbage collection of the content-files release (reviews/3d-packs-plan.md §3.5, packs P2).

    python3 -I tools/content/gc_files.py            # lists assets nothing names (needs gh + GH_TOKEN)
    python3 -I tools/content/gc_files.py --delete   # deletes them
    python3 -I tools/content/gc_files.py --names x  # tests: the asset names in file x instead of asking GitHub

A content-files asset (a baked move or a prop mesh, content named, never changed) is kept while anything could still
fetch it: the bundled content index of every shipped app (tools/content/index-payload.json at each git tag
release-N), the one at HEAD and on main, the baked list at HEAD (tools/content/moves-src.json), and the signed
indexes that are live on the content-index release (index.json, index-beta.json). Everything else is unreferenced.
Only content-files is ever touched; a release a shipped app pins is never deleted (pinned_releases.py). Warns at 800
assets (GitHub allows 1,000 per release). Standard library only.
"""
import base64
import json
import os
import re
import subprocess
import sys
import tempfile

TAG = "content-files"
REPO = os.environ.get("GITHUB_REPOSITORY", "rollychop/kinetry")
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)*")
WARN_AT = 800


def git(*a):
    return subprocess.run(["git", *a], capture_output=True, text=True, check=False)


def files_of(payload):
    """Every content-files name a payload (dict) lists: its moves' files and its props."""
    out = set()
    for m in payload.get("moves") or []:
        for f in (m.get("files") or {}).values():
            out.add(f["file"])
    for p in payload.get("props") or []:
        out.add(p["file"])
    return out


def referenced():
    refs = sorted(t for t in git("tag", "-l", "release-*").stdout.split() if re.fullmatch(r"release-\d+", t))
    keep = {}
    for ref in refs + ["HEAD", "origin/main"]:
        for path in ("tools/content/index-payload.json", "tools/content/moves-src.json"):
            r = git("show", f"{ref}:{path}")
            if r.returncode != 0:
                continue
            for f in files_of(json.loads(r.stdout)):
                keep.setdefault(f, ref)
    # the live signed indexes: their payload names files too (read as data, the signature is the app's business)
    with tempfile.TemporaryDirectory() as d:
        for name in ("index.json", "index-beta.json"):
            r = subprocess.run(["gh", "release", "download", "content-index", "-R", REPO, "-p", name, "-D", d],
                               capture_output=True, text=True)
            p = os.path.join(d, name)
            if r.returncode != 0 or not os.path.isfile(p):
                continue
            env = json.load(open(p, encoding="utf-8"))
            payload = json.loads(base64.b64decode(env["payload"]).decode("utf-8"))
            for f in files_of(payload):
                keep.setdefault(f, f"content-index/{name}")
    return keep


def assets(names_file=None):
    """(name, id) of every content-files asset."""
    if names_file:
        return [(n.strip(), 0) for n in open(names_file, encoding="utf-8") if n.strip()]
    r = subprocess.run(["gh", "api", "--paginate", f"repos/{REPO}/releases/tags/{TAG}", "--jq", ".assets[] | \"\\(.name) \\(.id)\""],
                       capture_output=True, text=True)
    if r.returncode != 0:
        if "Not Found" in r.stderr or "404" in r.stderr:
            return []
        raise SystemExit(f"FAIL: could not list {TAG}: {r.stderr.strip()[:200]}")
    out = []
    for line in r.stdout.split("\n"):
        if line.strip():
            n, i = line.rsplit(" ", 1)
            out.append((n, int(i)))
    return out


def plan(all_assets, keep):
    """The assets to delete: not named by anything in keep, and plain names only (anything odd is left alone)."""
    return [(n, i) for n, i in all_assets if n not in keep and NAME.fullmatch(n)]


def main(argv):
    names = argv[argv.index("--names") + 1] if "--names" in argv else None
    keep = referenced()
    have = assets(names)
    if len(have) >= WARN_AT:
        print(f"::warning::{TAG} has {len(have)} assets (GitHub allows 1,000 per release)")
    missing = sorted(f for f in keep if f not in {n for n, _ in have})
    gone = plan(have, keep)
    print(f"{TAG}: {len(have)} assets, {len(keep)} named, {len(gone)} unreferenced, {len(missing)} named but not published")
    for f in missing:
        print(f"  missing  {f}  (named by {keep[f]})")
    for n, _ in gone:
        print(f"  unused   {n}")
    if "--delete" in argv and gone:
        if names:
            raise SystemExit("--delete needs the real asset list")
        for n, i in gone:
            r = subprocess.run(["gh", "api", "-X", "DELETE", f"repos/{REPO}/releases/assets/{i}"], capture_output=True, text=True)
            if r.returncode != 0:
                raise SystemExit(f"FAIL: deleting {n}: {r.stderr.strip()[:200]}")
            print(f"  deleted  {n}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
