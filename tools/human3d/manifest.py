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
                                "decimated, re-rigged weights, baked correctives)"] if pick == "gnm" else
                    ["MakeHuman / MPFB assets, CC0 1.0 (no attribution required)"]},
        "inputs": {"gnmCode": lock["gnmCode"], "gnmModel": {**lock["gnmModel"], "revision":
                   res["gnmModel"]["revision"]}, "mpfb": lock["mpfb"],
                   "blender": {"version": res["blender"]["version"], "sha256": res["blender"]["sha256"]}},
        "pinned": bool(res.get("pinned")), "blender": a.blender_version.strip(),
    }
    json.dump(man, open(a.out, "w"), indent=1, sort_keys=True)
    print(json.dumps({k: man[k] for k in ("release", "pick", "pinned")}),
          {s: b["zip"]["bytes"] for s, b in bodies.items()})
    if problems:
        print("PROBLEMS:", *problems, sep="\n  ")
        sys.exit(1)


if __name__ == "__main__":
    main()
