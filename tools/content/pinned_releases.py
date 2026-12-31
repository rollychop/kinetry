#!/usr/bin/env python3
"""The pack releases that shipped apps download from, which must never be deleted (reviews/3d-packs-plan.md §3.5).

    python3 -I tools/content/pinned_releases.py           # lists them, with the app releases that pin each
    python3 -I tools/content/pinned_releases.py --check   # also fails if one of them is gone (needs gh + GH_TOKEN)

Reads, at every git tag release-N and at HEAD: the bundled content index payload (tools/content/index-payload.json)
when the tag has one, else the pin manifests it was built from (tools/human3d/human3d-manifest.json,
muscles3d-manifest.json). An app keeps using its bundled pins for as long as it is installed, so each release named
there stays, and from packs P2 every content-files asset (baked move, prop mesh) a shipped app's bundled index names.
content-index (the signed index itself) always stays. Standard library only.
"""
import json
import re
import subprocess
import sys

TAG = re.compile(r"(human3d|muscles3d)-v[1-9][0-9]{0,3}|content-files")


def git(*a):
    return subprocess.run(["git", *a], capture_output=True, text=True, check=False)


def show(ref, path):
    r = git("show", f"{ref}:{path}")
    return r.stdout if r.returncode == 0 else None


def files_at(ref):
    """The content-files assets (baked moves, prop meshes) the bundled index at ref names (packs P2)."""
    p = show(ref, "tools/content/index-payload.json")
    if p is None:
        return set()
    d = json.loads(p)
    out = {p["file"] for p in d.get("props") or []}
    for m in d.get("moves") or []:
        out |= {f["file"] for f in (m.get("files") or {}).values()}
    return out


def releases_at(ref):
    out = set()
    p = show(ref, "tools/content/index-payload.json")
    if p is not None:
        d = json.loads(p)
        for k in ("human3d", "muscles"):
            for s in d.get(k) or []:
                out.add(s["release"])
        if files_at(ref):
            out.add("content-files")
        return out
    for path in ("tools/human3d/human3d-manifest.json", "tools/human3d/muscles3d-manifest.json"):
        t = show(ref, path)
        if t is not None:
            out.add(json.loads(t)["release"])
    return out


def pinned():
    refs = sorted(t for t in git("tag", "-l", "release-*").stdout.split() if re.fullmatch(r"release-\d+", t))
    by = {"content-index": ["(the index)"]}
    for ref in refs + ["HEAD"]:
        for rel in releases_at(ref):
            if not TAG.fullmatch(rel):
                raise SystemExit(f"{ref}: odd release name {rel!r}")
            by.setdefault(rel, []).append(ref)
    return by


def main(argv):
    by = pinned()
    missing = []
    for rel in sorted(by):
        print(f"{rel}: {', '.join(by[rel][:3])}{' ...' if len(by[rel]) > 3 else ''}")
        if "--check" in argv and rel != "content-index":
            if subprocess.run(["gh", "release", "view", rel], capture_output=True).returncode != 0:
                missing.append(rel)
    if "--check" in argv and "content-files" in by and "content-files" not in missing:
        # every move and prop file a shipped app's bundled index names must still be there (never GC'd)
        refs = sorted(t for t in git("tag", "-l", "release-*").stdout.split() if re.fullmatch(r"release-\d+", t))
        named = set()
        for ref in refs:
            named |= files_at(ref)
        r = subprocess.run(["gh", "api", "--paginate", "repos/{owner}/{repo}/releases/tags/content-files", "--jq", ".assets[].name"],
                           capture_output=True, text=True)
        have = set(r.stdout.split()) if r.returncode == 0 else set()
        gone = sorted(named - have)
        if gone:
            missing.append("content-files: " + ", ".join(gone[:5]) + (" ..." if len(gone) > 5 else ""))
    if missing:
        print("FAIL: releases that shipped apps pin are gone:", ", ".join(missing))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
