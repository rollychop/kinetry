"""Resolves the inputs that inputs.lock.json leaves unpinned and checks the pinned ones (CI only, network).

python3 -I discover.py --lock inputs.lock.json --out resolved.json
- Blender: the newest blender-<series>.N-linux-x64.tar.xz on download.blender.org and its SHA-256 from Blender's own
  .sha256 file (pinned version: the same file must list the pinned SHA).
- GNM model: the Hugging Face revision (commit) of the model repo, the file's LFS SHA-256 at that revision (must
  equal the pinned SHA) and the model card at that revision.
"""
import argparse
import json
import re
import urllib.request


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "kinetry-human3d-ci"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def blender(lock):
    s = lock["series"]
    base = f"https://download.blender.org/release/Blender{s}/"
    listing = get(base).decode()
    vers = sorted({tuple(int(x) for x in m.split(".")) for m in re.findall(rf"blender-({re.escape(s)}\.\d+)-linux-x64\.tar\.xz", listing)})
    ver = lock["version"] or ".".join(map(str, vers[-1]))
    shafile = get(f"{base}blender-{ver}.sha256").decode()
    fname = f"blender-{ver}-linux-x64.tar.xz"
    sha = next(l.split()[0] for l in shafile.splitlines() if l.strip().endswith(fname))
    if lock["sha256"] and lock["sha256"] != sha:
        raise SystemExit(f"Blender {ver}: Blender's .sha256 says {sha}, lock says {lock['sha256']}")
    return {"version": ver, "file": fname, "url": base + fname, "sha256": sha, "newest": ".".join(map(str, vers[-1]))}


def gnm_model(lock):
    info = json.loads(get(f"https://huggingface.co/api/models/{lock['hfRepo']}?blobs=true"))
    rev = lock["revision"] or info["sha"]
    sib = {x["rfilename"]: x for x in info.get("siblings", [])}
    f = sib.get(lock["path"])
    lfs = (f or {}).get("lfs", {}).get("sha256")
    if lock["revision"] and lock["revision"] != info["sha"]:
        print(f"note: model repo moved on to {info['sha']} (pinned {lock['revision']})")
    if lfs and lfs != lock["sha256"]:
        raise SystemExit(f"{lock['path']}: HF LFS sha {lfs} != pinned {lock['sha256']}")
    return {"revision": rev, "url": f"https://huggingface.co/{lock['hfRepo']}/resolve/{rev}/{lock['path']}",
            "card": f"https://huggingface.co/{lock['hfRepo']}/raw/{rev}/README.md", "lfs_sha256": lfs,
            "cardData": info.get("cardData"), "files": sorted(sib)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lock", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    lock = json.load(open(a.lock))
    r = {"blender": blender(lock["blender"]), "gnmModel": gnm_model(lock["gnmModel"])}
    r["pinned"] = bool(lock["blender"]["version"] and lock["blender"]["sha256"] and lock["gnmModel"]["revision"])
    json.dump(r, open(a.out, "w"), indent=1)
    print(json.dumps(r, indent=1))


if __name__ == "__main__":
    main()
