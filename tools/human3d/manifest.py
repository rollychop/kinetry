"""Joins the per-body pack reports into human3d-manifest.json (the pins the app will download by), with the input
pins, the licence gate result, tool versions and release URLs; checks the budgets (R5: <= 2.5 MB per body zip).

python3 -I manifest.py --packs dist/pack --lock inputs.lock.json --resolved dist/resolved.json --gate dist/gate.json \
    --out dist/pack/human3d-manifest.json
"""
import argparse
import json
import os
import sys

BUDGET_ZIP = 2_500_000
REPO = "https://github.com/rollychop/kinetry/releases/download"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--packs", required=True)
    ap.add_argument("--lock", required=True)
    ap.add_argument("--resolved", required=True)
    ap.add_argument("--gate", required=True)
    ap.add_argument("--blender-version", default="")
    ap.add_argument("--probe", help="studio probe .kprb (published next to the bodies)")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    lock = json.load(open(a.lock))
    res = json.load(open(a.resolved))
    gate = json.load(open(a.gate))
    v = lock["human3dVersion"]
    tag = f"human3d-v{v}"
    bodies = {}
    problems = []
    for sex in ("f", "m"):
        p = os.path.join(a.packs, f"body-{sex}.json")
        if not os.path.exists(p):
            problems.append(f"body-{sex} missing")
            continue
        b = json.load(open(p))
        b["zip"]["urls"] = [f"{REPO}/{tag}/{b['zip']['file']}"]
        for l in b["lods"]:
            if "fixtures" in l:
                l["fixtures"]["urls"] = [f"{REPO}/{tag}/{l['fixtures']['file']}"]
        for l in b["lods"]:
            for pn, e in (l.get("runtime_vs_full") or {}).items():
                # p99 is the format/quantisation check; max allows the few LOD vertices on a label seam inside a
                # crease (groin), where the full mesh folds between two neighbours and a decimated vertex cannot
                if e["p99_mm"] > 2.0 or e["max_mm"] > 10.0:
                    problems.append(f"body-{sex} {l['file']} {pn}: reference runtime off the full mesh by "
                                    f"{e['p99_mm']} mm (p99) / {e['max_mm']} mm (max); limits 2 / 10")
        if not b.get("textures"):
            problems.append(f"body-{sex} has no texture")
        if b["zip"]["bytes"] > BUDGET_ZIP:
            problems.append(f"body-{sex}.zip is {b['zip']['bytes']} B > {BUDGET_ZIP}")
        bodies[sex] = b
    if not gate.get("ok"):
        problems.append("licence gate failed")
    pick = lock.get("pick", "")
    man = {
        "human3dVersion": v, "release": tag, "pick": pick, "bodies": bodies,
        "licence": {"allowed": ["CC0-1.0", "Apache-2.0", "MIT"], "gate_ok": gate.get("ok"),
                    "files_checked": len(gate.get("files", [])),
                    "credits": ["GNM Body by Google, Apache License 2.0, modified (shape sampled, skin only, "
                                "decimated, re-rigged weights, baked correctives)",
                                "Skin detail from MakeHuman system assets, CC0 1.0 (no attribution required)",
                                "Studio light: Poly Haven studio_small_09, CC0 1.0 (no attribution required)"]},
        "inputs": {"gnmCode": lock["gnmCode"], "gnmModel": {**lock["gnmModel"], "revision":
                   res["gnmModel"]["revision"]}, "mhSystemAssets": {k: lock["mhSystemAssets"][k] for k in
                   ("file", "sha256", "licence", "use")}, "hdri": {k: lock["hdri"][k] for k in ("name", "file", "sha256",
                   "licence")}, "etc2comp": lock["etc2comp"],
                   "blender": {"version": res["blender"]["version"], "sha256": res["blender"]["sha256"]}},
        "pinned": bool(res.get("pinned")), "blender": a.blender_version.strip(),
    }
    if a.probe:
        import hashlib
        pb = open(a.probe, "rb").read()
        man["probe"] = {"file": os.path.basename(a.probe), "bytes": len(pb), "sha256": hashlib.sha256(pb).hexdigest(),
                        "urls": [f"{REPO}/{tag}/{os.path.basename(a.probe)}"]}
        if len(pb) > 40_000:
            problems.append(f"probe is {len(pb)} B > 40000")
    else:
        problems.append("no studio probe")
    json.dump(man, open(a.out, "w"), indent=1, sort_keys=True)
    print(json.dumps({k: man[k] for k in ("release", "pick", "pinned")}),
          {s: b["zip"]["bytes"] for s, b in bodies.items()})
    if problems:
        print("PROBLEMS:", *problems, sep="\n  ")
        sys.exit(1)


if __name__ == "__main__":
    main()
