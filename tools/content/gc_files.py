#!/usr/bin/env python3
"""Garbage collection of the move and prop file releases (content-files, content-files-<n>; reviews/3d-packs-plan.md
§3.5, packs P2; per release since P3).

    python3 -I tools/content/gc_files.py            # lists assets nothing names (needs gh + GH_TOKEN)
    python3 -I tools/content/gc_files.py --delete   # deletes them
    python3 -I tools/content/gc_files.py --names x  # tests: "<release> <asset>" lines in file x instead of asking GitHub

Every index entry names the release its file is on (`release`: content-files or content-files-<n>; none means
content-files), and an app fetches it from that release only, so a file is kept per release: an asset of release R is
kept while anything could still fetch it from R: the bundled content index of every shipped app
(tools/content/index-payload.json at each git tag release-N, and at each debug-N tag: test phones run those builds),
the one at HEAD and on main, the baked list there (tools/content/moves-src.json, on the files_release of that ref's
index-src.json), the unsigned candidate index there (tools/content/index-candidate.json: what the next signed index
will name, batches included), the signed indexes
that are live on the content-index release (index.json, index-beta.json), and for GRACE_DAYS after it was replaced each
earlier signed index (the history-<channel>-<seq>.json copies the publish job keeps: a phone holds its stored index
until its next check). Everything else is unreferenced. A files release that nothing names at all is left as it is
(reported, never emptied): deleting a whole release is the owner's call.

It fails closed (P2 review G-B1): any failure to read what keeps a file (git, the GitHub API, a download, a bad
JSON) stops the run before anything is deleted; only "the content-index release, or that asset, does not exist"
counts as nothing to keep. Only content-files and content-files-<n> releases are ever touched, and only their
assets; a release a shipped app pins is never deleted (pinned_releases.py). Warns at 800 assets per release (GitHub
allows 1,000). Standard library only.
"""
import base64
import json
import os
import re
import subprocess
import sys
import tempfile

TAG = "content-files"
FILES_TAG = re.compile(r"content-files(-[1-9][0-9]{0,3})?")
REPO = os.environ.get("GITHUB_REPOSITORY", "rollychop/kinetry")
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]*(\.[A-Za-z0-9_-]+)*")
WARN_AT = 800


def git(*a):
    return subprocess.run(["git", *a], capture_output=True, text=True, check=False)


def files_of(payload):
    """Every file name a payload (dict) lists: its moves' files and its props."""
    return {n for _, n in entries_of(payload)}


def entries_of(payload, release=None):
    """(release, name) of every move and prop file a payload (dict) lists: each on the release its entry names, else
    on [release] (a baked list carries none: its ref's files_release), else on content-files."""
    out = set()
    for m in payload.get("moves") or []:
        rel = m.get("release") or release or TAG
        for f in (m.get("files") or {}).values():
            out.add((rel, f["file"]))
    for p in payload.get("props") or []:
        out.add((p.get("release") or release or TAG, p["file"]))
    for rel, _ in out:
        if not FILES_TAG.fullmatch(rel):
            raise SystemExit(f"FAIL: odd files release {rel!r}")
    return out


INDEX_TAG = "content-index"
LIVE = ("index.json", "index-beta.json")
HISTORY = re.compile(r"history-(stable|beta)-(\d{1,12})\.json")
GRACE_DAYS = 30


def _git_ok(*a):
    r = git(*a)
    if r.returncode != 0:
        raise SystemExit(f"FAIL: git {' '.join(a)}: {r.stderr.strip()[:200]}")
    return r.stdout


def _not_found(err):
    """gh's words for a release or asset that isn't there (the only failure that means: nothing to keep)."""
    e = (err or "").lower()
    return "release not found" in e or "no assets match" in e or "http 404" in e or "not found (http 404)" in e


def _download(name, d):
    """(bytes, release_missing) of content-index asset [name]: bytes None when the release or the asset doesn't
    exist; anything else (rate limit, 5xx, auth, a missing file after success) stops the run."""
    r = subprocess.run(["gh", "release", "download", INDEX_TAG, "-R", REPO, "-p", name, "-D", d, "--clobber"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        if _not_found(r.stderr):
            return None, "release not found" in (r.stderr or "").lower()
        raise SystemExit(f"FAIL: could not read {INDEX_TAG}/{name}: {r.stderr.strip()[:200]}")
    p = os.path.join(d, name)
    if not os.path.isfile(p):
        raise SystemExit(f"FAIL: {INDEX_TAG}/{name} downloaded but not found")
    with open(p, "rb") as fh:
        return fh.read(), False


def _payload(raw, name):
    try:
        env = json.loads(raw.decode("utf-8"))
        return json.loads(base64.b64decode(env["payload"], validate=True).decode("utf-8"))
    except (ValueError, KeyError, TypeError) as e:
        raise SystemExit(f"FAIL: {INDEX_TAG}/{name} is not a readable index: {e}")


def _index_assets():
    """(name, created_at) of the content-index release's assets; [] when the release doesn't exist yet."""
    r = subprocess.run(["gh", "api", "--paginate", f"repos/{REPO}/releases/tags/{INDEX_TAG}", "--jq",
                        ".assets[] | \"\\(.name) \\(.created_at)\""], capture_output=True, text=True)
    if r.returncode != 0:
        if _not_found(r.stderr) or "Not Found" in r.stderr:
            return []
        raise SystemExit(f"FAIL: could not list {INDEX_TAG}: {r.stderr.strip()[:200]}")
    out = []
    for line in r.stdout.split("\n"):
        if line.strip():
            n, t = line.rsplit(" ", 1)
            out.append((n, t))
    return out


def _days_since(stamp, now):
    import datetime
    t = datetime.datetime.strptime(stamp, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc)
    return (now - t).total_seconds() / 86400


def referenced(now=None):
    import datetime
    now = now or datetime.datetime.now(datetime.timezone.utc)
    tags = git("tag", "-l").stdout.split()
    releases = sorted(t for t in tags if re.fullmatch(r"release-\d+", t))
    debug = sorted(t for t in tags if re.fullmatch(r"debug-\d+", t))
    # no release tag means a shallow or tagless checkout, not "no shipped app": stop (fetch-depth: 0)
    if not releases:
        raise SystemExit("FAIL: no release-N tags in this checkout (fetch the tags first)")
    keep = {}

    def read(ref, path):
        # an older app had no such file: None; any other git failure stops the run
        if git("cat-file", "-e", f"{ref}:{path}").returncode != 0:
            return None
        raw = _git_ok("show", f"{ref}:{path}")
        try:
            return json.loads(raw)
        except ValueError as e:
            raise SystemExit(f"FAIL: {ref}:{path}: {e}")

    for ref in releases + debug + ["HEAD", "origin/main"]:
        _git_ok("rev-parse", "--verify", "-q", f"{ref}^{{commit}}")
        src = read(ref, "tools/content/index-src.json") or {}
        rel = src.get("files_release")
        for path, on in (("tools/content/index-payload.json", None), ("tools/content/moves-src.json", rel),
                         ("tools/content/index-candidate.json", None)):
            payload = read(ref, path)
            if payload is None:
                continue
            for e in entries_of(payload, on):
                keep.setdefault(e, ref)
    # the live signed indexes, and the ones they replaced less than GRACE_DAYS ago (read as data, the signature is the
    # app's business)
    with tempfile.TemporaryDirectory() as d:
        missing = False
        for name in LIVE:
            raw, gone = _download(name, d)
            missing = missing or gone
            if raw is None:
                continue
            for e in entries_of(_payload(raw, name)):
                keep.setdefault(e, f"{INDEX_TAG}/{name}")
        # no content-index release at all: no signed index was ever published, so there is no history either
        listed = [] if missing else _index_assets()
        by_channel = {}
        for n, t in listed:
            m = HISTORY.fullmatch(n)
            if m:
                by_channel.setdefault(m.group(1), []).append((int(m.group(2)), n, t))
        for ch, hist in by_channel.items():
            hist.sort()
            for k, (_, n, _) in enumerate(hist):
                # the newest is the live one; an older one counts until GRACE_DAYS after its successor went up
                if k + 1 < len(hist) and _days_since(hist[k + 1][2], now) >= GRACE_DAYS:
                    continue
                raw, _ = _download(n, d)
                if raw is None:
                    raise SystemExit(f"FAIL: {INDEX_TAG}/{n} is listed but could not be downloaded")
                for e in entries_of(_payload(raw, n)):
                    keep.setdefault(e, f"{INDEX_TAG}/{n}")
    return keep


def files_releases():
    """Tags of every content-files / content-files-<n> release (drafts too: a draft holds assets)."""
    r = subprocess.run(["gh", "api", "--paginate", f"repos/{REPO}/releases", "--jq", ".[] | .tag_name"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        raise SystemExit(f"FAIL: could not list the releases: {r.stderr.strip()[:200]}")
    return sorted(t for t in r.stdout.split() if FILES_TAG.fullmatch(t))


def assets_of(tag):
    """(name, id) of every asset of release [tag]."""
    r = subprocess.run(["gh", "api", "--paginate", f"repos/{REPO}/releases/tags/{tag}", "--jq", ".assets[] | \"\\(.name) \\(.id)\""],
                       capture_output=True, text=True)
    if r.returncode != 0:
        raise SystemExit(f"FAIL: could not list {tag}: {r.stderr.strip()[:200]}")
    out = []
    for line in r.stdout.split("\n"):
        if line.strip():
            n, i = line.rsplit(" ", 1)
            out.append((n, int(i)))
    return out


def assets(names_file=None):
    """{release: [(name, id)]} of every files release: from GitHub, or for tests from [names_file] ("<release> <name>"
    lines; a bare name is on content-files)."""
    if names_file:
        out = {}
        for line in open(names_file, encoding="utf-8"):
            parts = line.split()
            if not parts:
                continue
            rel, n = (parts[0], parts[1]) if len(parts) > 1 else (TAG, parts[0])
            out.setdefault(rel, []).append((n, 0))
        return out
    return {t: assets_of(t) for t in files_releases()}


def plan(release, have, keep):
    """The assets of [release] to delete: not named on that release by anything in keep, and plain names only
    (anything odd is left alone). A release nothing names at all is left alone too (None)."""
    if not any(r == release for r, _ in keep):
        return None
    return [(n, i) for n, i in have if (release, n) not in keep and NAME.fullmatch(n)]


def main(argv):
    names = argv[argv.index("--names") + 1] if "--names" in argv else None
    keep = referenced()
    by_release = assets(names)
    gone_all = []
    for rel in sorted(set(by_release) | {r for r, _ in keep}):
        have = by_release.get(rel, [])
        if len(have) >= WARN_AT:
            print(f"::warning::{rel} has {len(have)} assets (GitHub allows 1,000 per release)")
        on = {n for n, _ in have}
        missing = sorted(n for r, n in keep if r == rel and n not in on)
        gone = plan(rel, have, keep)
        if gone is None:
            print(f"{rel}: {len(have)} assets, nothing names this release: left as it is (deleting a release is the owner's call)")
            continue
        named = sum(1 for r, _ in keep if r == rel)
        print(f"{rel}: {len(have)} assets, {named} named, {len(gone)} unreferenced, {len(missing)} named but not published")
        for f in missing:
            print(f"  missing  {f}  (named by {keep[(rel, f)]})")
        for n, _ in gone:
            print(f"  unused   {n}")
        gone_all += [(rel, n, i) for n, i in gone]
    if "--delete" in argv and gone_all:
        if names:
            raise SystemExit("--delete needs the real asset list")
        for rel, n, i in gone_all:
            r = subprocess.run(["gh", "api", "-X", "DELETE", f"repos/{REPO}/releases/assets/{i}"], capture_output=True, text=True)
            if r.returncode != 0:
                raise SystemExit(f"FAIL: deleting {rel}/{n}: {r.stderr.strip()[:200]}")
            print(f"  deleted  {rel}/{n}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
