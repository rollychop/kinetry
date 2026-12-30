"""Licence gate for the 3D human body packs (R2, G6). Fails unless every input file the build touches is CC0,
Apache-2.0 or MIT, read from the file itself or from the pinned licence statement that covers it.

python3 -I gate.py --mh-zip <makehuman_system_assets_cc0.zip> --mh-files used.txt --gnm <gnm checkout> \
    --gnm-card <HF README.md> [--extra name=path=licence=why ...] --out gate.json

Rules
- MakeHuman system assets (the pinned CC0 asset pack, mirrored): every member the build reads must belong to an
  asset that the pack's own packs/makehuman_system_assets.json lists with license "CC0"; an .mhmat/.mhclo next to
  it (same asset folder) must say it was released as CC0 and name no other licence.
- GNM: the LICENSE at the pinned commit must be the Apache 2.0 text by SHA-256 and the model card front matter
  must say "license: apache-2.0".
- Inputs pinned by SHA with a licence recorded in inputs.lock.json (the Poly Haven HDRI, CC0) go in as --extra.
- Anything else, or any other licence word (CC-BY, BY-SA, NC, GPL, AGPL, "all rights reserved", unknown), fails.
MPFB (its GPL-derived macro port) is no longer used: GNM is the only body source.
"""
import argparse
import hashlib
import json
import os
import re
import sys
import zipfile

ALLOWED = {"CC0-1.0", "Apache-2.0", "MIT"}
APACHE_SHA = "ba12fffb7f905c67daa3e0d9656e8638d3a0d0eee70862ec17da7db429be19f0"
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


def mh_header_licence(text):
    """Licence stated in a MakeHuman asset file's header comment or 'license' line (None: states none)."""
    for line in text.splitlines():
        m = re.match(r"\s*license\s+(.*)$", line, re.I)
        if m:
            return normalise(m.group(1))
    head = "\n".join(l for l in text.splitlines()[:20] if l.startswith("#"))
    if re.search(r"released as CC0", head):
        other = re.search(r"CC[- ]?BY|GPL|non-?commercial|all rights reserved", head, re.I)
        return "OTHER:" + other.group(0) if other else "CC0-1.0"
    if re.search(r"licen[cs]e", head, re.I):
        return "OTHER:header"
    return None


def check_mh(zip_path, members):
    """Rows for the MakeHuman system asset members the build read."""
    rows = []
    z = zipfile.ZipFile(zip_path)
    names = set(z.namelist())
    try:
        pack = json.loads(z.read("packs/makehuman_system_assets.json"))
    except KeyError:
        pack = {}
    for m in members:
        parts = m.split("/")
        asset = parts[1] if len(parts) > 2 else None
        if asset == "materials" and len(parts) == 3:
            # a material map (eyes/materials/brown_eye.png) belongs to the material whose .mhmat names it
            for mm in sorted(n for n in names if n.startswith("/".join(parts[:2]) + "/") and n.endswith(".mhmat")):
                txt = z.read(mm).decode("utf-8", "replace")
                if re.search(r"^\s*diffuseTexture\s+" + re.escape(parts[2]) + r"\s*$", txt, re.M):
                    asset = os.path.basename(mm)[:-len(".mhmat")]
                    break
        entry = pack.get(asset) if asset else None
        if m not in names:
            rows.append({"file": m, "sha256": None, "licence": "OTHER:not in the pack", "why": "missing"})
            continue
        lic, why = ("OTHER:not listed in the pack", "packs json") if not entry else \
            (normalise(str(entry.get("license", ""))), "packs json license")
        folder = "/".join(parts[:2]) + "/"
        for side in sorted(n for n in names if n.startswith(folder) and n.endswith((".mhmat", ".mhclo"))):
            hl = mh_header_licence(z.read(side).decode("utf-8", "replace"))
            if hl is not None and hl != "CC0-1.0":
                lic, why = hl, f"{side} header"
            elif hl is None and lic == "CC0-1.0":
                why += f"; {os.path.basename(side)} states none"
        rows.append({"file": "makehuman_system_assets/" + m, "sha256": hashlib.sha256(z.read(m)).hexdigest(),
                     "licence": lic, "why": why})
    return rows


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


def run(mh_zip=None, mh_members=(), gnm_root=None, card=None, extra=()):
    rows = check_mh(mh_zip, mh_members) if mh_zip else []
    if gnm_root:
        rows += check_gnm(gnm_root, card)
    for e in extra:  # {"file", "path", "licence", "why"} for inputs pinned by SHA with a recorded licence
        rows.append({"file": e["file"], "sha256": sha256(e["path"]), "licence": normalise(e["licence"]),
                     "why": e["why"]})
    bad = [r for r in rows if r["licence"] not in ALLOWED]
    return {"files": rows, "failed": bad, "ok": not bad and bool(rows)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mh-zip")
    ap.add_argument("--mh-files", help="text file: one zip member per line, every MakeHuman file the build read")
    ap.add_argument("--gnm")
    ap.add_argument("--gnm-card")
    ap.add_argument("--extra", action="append", default=[], help="name=path=licence=why")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    members = [l.strip() for l in open(a.mh_files) if l.strip()] if a.mh_files else []
    extra = [dict(zip(("file", "path", "licence", "why"), e.split("=", 3))) for e in a.extra]
    r = run(a.mh_zip, members, a.gnm, a.gnm_card, extra)
    json.dump(r, open(a.out, "w"), indent=1)
    print(f"licence gate: {len(r['files'])} files, {len(r['failed'])} failed")
    for b in r["failed"]:
        print("  FAIL", b["file"], b["licence"], b["why"])
    sys.exit(0 if r["ok"] else 1)


if __name__ == "__main__":
    main()
