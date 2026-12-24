"""Writes a hash-locked requirements file from a `pip freeze` (standard library only; run by hand, not in CI).

    python3 -I tools/diet-data/vision/lock_hashes.py <freeze.txt> <out.lock> [--python cp311]

For every `name==version` line it asks PyPI's JSON API for that release's files and keeps the SHA-256 of each
file pip could pick on the CI runner (Linux x86_64 or pure-Python wheels, and the sdist). CI installs the lock
with `pip install --require-hashes`, so a changed or substituted file on PyPI fails the build. Packages from
other indexes (the +cpu torch builds) can't be locked this way; requirements-convert.txt pins those by version.
"""
import argparse
import json
import re
import sys
import urllib.request


def keep(filename, py):
    if filename.endswith((".tar.gz", ".zip")):
        return True
    if not filename.endswith(".whl"):
        return False
    tags = filename[:-4].split("-")[-3:]
    pytag, abi, plat = tags
    if plat != "any" and not ("linux" in plat and "x86_64" in plat):
        return False
    return any(t in ("py3", "py2.py3", py) or t.startswith("py3") for t in pytag.split(".")) or abi == "abi3" or py in pytag


def hashes(name, version, py):
    with urllib.request.urlopen(f"https://pypi.org/pypi/{name}/{version}/json", timeout=60) as r:
        data = json.load(r)
    out = sorted({f["digests"]["sha256"] for f in data["urls"] if keep(f["filename"], py)})
    if not out:
        raise SystemExit(f"{name}=={version}: no file for this runner on PyPI")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("freeze")
    ap.add_argument("out")
    ap.add_argument("--python", default="cp311")
    args = ap.parse_args()
    lines = ["# Hash-locked by tools/diet-data/vision/lock_hashes.py from a CI `pip freeze`. Do not edit by hand.", ""]
    for raw in open(args.freeze, encoding="utf-8"):
        raw = raw.strip()
        if not raw or raw.startswith("#"):
            continue
        m = re.fullmatch(r"([A-Za-z0-9_.\-]+)==([^\s;]+)", raw)
        if not m:
            raise SystemExit(f"not a name==version line: {raw}")
        name, version = m.groups()
        hs = hashes(name, version, args.python)
        lines.append(f"{name}=={version} \\")
        lines += [f"    --hash=sha256:{h}" + (" \\" if i < len(hs) - 1 else "") for i, h in enumerate(hs)]
        print(name, version, len(hs), file=sys.stderr)
    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
