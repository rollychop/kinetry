"""Licence gate for the 3D human body packs (R2, G6). Fails unless every input file the build touches is CC0,
Apache-2.0 or MIT, read from the file itself or from the pinned licence statement that covers it.

python3 -I gate.py --mpfb <mpfb checkout> --gnm <gnm checkout> --gnm-card <HF README.md> --files used.txt --out gate.json

Rules
- MakeHuman/MPFB assets: a file with its own licence line (.mhclo/.mhmat/.mhskel/.proxy "license ...", the base
  mesh header, the "license" key of a weights JSON) must say CC0. A file without one must sit under a data folder
  that section C of the pinned LICENSE.md names as an asset (base mesh, targets, rigs, textures, JSON mesh data),
  and LICENSE.ASSETS.md must be the CC0 text by SHA-256.
- GNM: the LICENSE at the pinned commit must be the Apache 2.0 text by SHA-256 and the model card front matter
  must say "license: apache-2.0".
- Anything else, or any other licence word (CC-BY, BY-SA, NC, GPL, AGPL, "all rights reserved", unknown), fails.
"""
import argparse
import hashlib
import json
import os
import re
import sys

ALLOWED = {"CC0-1.0", "Apache-2.0", "MIT"}
CC0_ASSETS_SHA = "f6089cba01cb570a24712b41ab8a586ccd3cc5ef53dc266ca50b95c288956d2c"
APACHE_SHA = "ba12fffb7f905c67daa3e0d9656e8638d3a0d0eee70862ec17da7db429be19f0"
MPFB_ASSET_DIRS = ("3dobjs", "targets", "rigs", "textures", "mesh_metadata", "uv_layers", "poses", "expressions")
LICENSED_EXT = (".mhclo", ".mhmat", ".mhskel", ".proxy", ".mhpxy", ".mhclo.txt")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def normalise(word):
    w = word.strip().strip('"').strip().lower()
    if not w:
        return None
    if w in ("cc0", "cc0 1.0", "cc0-1.0", "cc0 1.0 universal", "cc-0") or w.startswith("cc0"):
        return "CC0-1.0"
    if w in ("apache-2.0", "apache 2.0", "apache license 2.0", "apache license, version 2.0"):
        return "Apache-2.0"
    if w in ("mit", "mit license"):
        return "MIT"
    return "OTHER:" + word.strip()


def own_licence(path):
    """The licence a file states about itself, or None when it states none."""
    name = os.path.basename(path).lower()
    if name.endswith(".json"):
        try:
            d = json.load(open(path))
        except (ValueError, UnicodeDecodeError):
            return None
        if isinstance(d, dict) and "license" in d:
            return normalise(str(d["license"]))
        return None
    if name.endswith(LICENSED_EXT):
        with open(path, errors="replace") as f:
            for line in f:
                m = re.match(r"\s*license\s+(.*)$", line, re.I)
                if m:
                    return normalise(m.group(1))
        return "OTHER:no licence line"
    if name.endswith(".obj"):
        with open(path, errors="replace") as f:
            head = "".join(next(f, "") for _ in range(12))
        if re.search(r"released as CC0", head):
            return "CC0-1.0"
        if re.search(r"licen[cs]e", head, re.I):
            return "OTHER:obj header"
        return None
    return None


def mpfb_statement_ok(root):
    lic = os.path.join(root, "LICENSE.md")
    assets = os.path.join(root, "LICENSE.ASSETS.md")
    if not (os.path.exists(lic) and os.path.exists(assets)):
        return False, "LICENSE.md or LICENSE.ASSETS.md missing"
    if sha256(assets) != CC0_ASSETS_SHA:
        return False, "LICENSE.ASSETS.md is not the pinned CC0 text"
    t = open(lic).read()
    if "These assets have been released under CC0 1.0 Universal" not in t:
        return False, "LICENSE.md section C no longer says CC0"
    return True, "LICENSE.md section C + LICENSE.ASSETS.md (CC0 1.0)"


def check_mpfb_file(root, path, statement_ok):
    lic = own_licence(path)
    if lic is not None:
        return lic, "own licence line"
    rel = os.path.relpath(path, os.path.join(root, "src", "mpfb", "data"))
    if rel.startswith("..") or rel.split(os.sep)[0] not in MPFB_ASSET_DIRS:
        return "OTHER:not an MPFB asset folder", rel
    if not statement_ok:
        return "OTHER:no CC0 statement", rel
    return "CC0-1.0", "covered by LICENSE.md section C"


def check_gnm(gnm_root, card):
    out = []
    lp = os.path.join(gnm_root, "LICENSE")
    out.append({"file": "GNM/LICENSE", "sha256": sha256(lp) if os.path.exists(lp) else None,
                "licence": "Apache-2.0" if os.path.exists(lp) and sha256(lp) == APACHE_SHA else "OTHER:LICENSE text",
                "why": "pinned Apache 2.0 text"})
    lic = "OTHER:no model card"
    if card and os.path.exists(card):
        t = open(card, errors="replace").read()
        fm = t.split("---")[1] if t.startswith("---") else ""
        m = re.search(r"^license:\s*(\S+)", fm, re.M)
        lic = normalise(m.group(1)) if m else "OTHER:no license in front matter"
    out.append({"file": "gnm-v4 model card", "sha256": sha256(card) if card and os.path.exists(card) else None,
                "licence": lic, "why": "Hugging Face front matter"})
    return out


def run(mpfb_root, files, gnm_root=None, card=None, extra=()):
    rows = []
    ok_stmt, why = mpfb_statement_ok(mpfb_root) if mpfb_root else (False, "no MPFB")
    for p in files:
        lic, how = check_mpfb_file(mpfb_root, p, ok_stmt)
        rows.append({"file": os.path.relpath(p, mpfb_root), "sha256": sha256(p), "licence": lic, "why": how})
    if gnm_root:
        rows += check_gnm(gnm_root, card)
    for e in extra:  # {"file", "path", "licence", "why"} for inputs pinned by SHA with a recorded licence
        rows.append({"file": e["file"], "sha256": sha256(e["path"]), "licence": normalise(e["licence"]),
                     "why": e["why"]})
    bad = [r for r in rows if r["licence"] not in ALLOWED]
    return {"mpfb_statement": why, "files": rows, "failed": bad, "ok": not bad}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mpfb", help="MPFB checkout root")
    ap.add_argument("--files", help="text file: one path per line (absolute) of every MPFB file the build read")
    ap.add_argument("--gnm")
    ap.add_argument("--gnm-card")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    files = [l.strip() for l in open(a.files) if l.strip()] if a.files else []
    r = run(a.mpfb, files, a.gnm, a.gnm_card)
    json.dump(r, open(a.out, "w"), indent=1)
    print(f"licence gate: {len(r['files'])} files, {len(r['failed'])} failed ({r['mpfb_statement']})")
    for b in r["failed"]:
        print("  FAIL", b["file"], b["licence"], b["why"])
    sys.exit(0 if r["ok"] else 1)


if __name__ == "__main__":
    main()
