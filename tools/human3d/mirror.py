"""Mirrors the 3D human's data inputs as assets of the `human3d-inputs` GitHub release (R3, G1), so later builds and
local runs download from GitHub only. CI only (network). Nothing here goes into the APK/AAB.

python3 -I mirror.py --lock inputs.lock.json --resolved resolved.json --out mirror/

Mirrored (each licence allows redistribution):
- GNM Body v4 `gnm_body.npz` (Apache 2.0), the GNM LICENSE at the pinned commit and the model card at the pinned
  revision;
- MakeHuman system assets, CC0 pack (the zip as published; the build reads skins/eyes/eyebrows from it and the
  licence gate reads every file's own licence line);
- one hand-picked Poly Haven studio HDRI (CC0), the 1k .hdr (file CDN, the same file the site's download button
  gives; no API).
Blender (GPL) is not mirrored: it is a tool, downloaded from download.blender.org and checked against its pin.

Writes the files plus mirror.json {file: {sha256, bytes, source, licence}}. An input that is pinned in the lock
must match its pin; an unpinned one is printed for pinning.
"""
import argparse
import hashlib
import html.parser
import json
import os
import re
import shutil
import urllib.parse
import urllib.request

UA = {"User-Agent": "kinetry-human3d-ci"}
MH_PACKS = "https://static.makehumancommunity.org/assets/assetpacks/makehuman_system_assets.html"


def get(url, dst=None):
    req = urllib.request.Request(url, headers=UA)
    with urllib.request.urlopen(req, timeout=300) as r:
        if dst is None:
            return r.read()
        with open(dst, "wb") as f:
            shutil.copyfileobj(r, f, 1 << 20)
    return dst


def sha256(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


class Links(html.parser.HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            for k, v in attrs:
                if k == "href" and v:
                    self.links.append(v)


def mh_pack_url(lock):
    if lock.get("url"):
        return lock["url"]
    page = get(lock.get("page") or MH_PACKS).decode("utf-8", "replace")
    p = Links()
    p.feed(page)
    zips = [urllib.parse.urljoin(MH_PACKS, l) for l in p.links if l.lower().endswith(".zip")]
    print("MakeHuman system asset zips on the page:", *zips, sep="\n  ")
    cc0 = [z for z in zips if re.search(r"cc0", z, re.I)]
    if not cc0:
        raise SystemExit("no CC0 system-assets zip linked from " + MH_PACKS)
    return cc0[0]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lock", required=True)
    ap.add_argument("--resolved", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    lock = json.load(open(a.lock))
    res = json.load(open(a.resolved))
    os.makedirs(a.out, exist_ok=True)
    m = {}
    problems = []

    def add(name, url, licence, pin=None, path=None):
        dst = os.path.join(a.out, name)
        if path:
            shutil.copyfile(path, dst)
        else:
            get(url, dst)
        s = sha256(dst)
        m[name] = {"sha256": s, "bytes": os.path.getsize(dst), "source": url, "licence": licence}
        flag = ""
        if pin and pin != s:
            problems.append(f"{name}: {s} != pinned {pin}")
            flag = "  PIN MISMATCH"
        elif not pin:
            flag = "  (not pinned yet)"
        print(f"{name}: {s} {m[name]['bytes']} B{flag}")

    g = lock["gnmModel"]
    add("gnm_body.npz", res["gnmModel"]["url"], "Apache-2.0", g["sha256"])
    add("gnm-LICENSE", f"{lock['gnmCode']['repo']}/blob/{lock['gnmCode']['commit']}/LICENSE", "Apache-2.0",
        path="/tmp/src/gnm/LICENSE")
    card = os.path.join(os.path.dirname(a.resolved), "gnm-model-card.md")
    add("gnm-model-card.md", res["gnmModel"]["card"], "Apache-2.0 (model card)", path=card)
    mh = lock["mhSystemAssets"]
    url = mh_pack_url(mh)
    add(mh["file"], url, "CC0-1.0", mh.get("sha256"))
    h = lock["hdri"]
    add(h["file"], h["url"], "CC0-1.0", h.get("sha256"))
    json.dump(m, open(os.path.join(a.out, "mirror.json"), "w"), indent=1, sort_keys=True)
    if problems:
        raise SystemExit("\n".join(problems))


if __name__ == "__main__":
    main()
