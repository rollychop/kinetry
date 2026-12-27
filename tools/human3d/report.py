"""Bake-off report (markdown + json) from the four metrics.json files and the render reports.

python3 -I report.py --work work --out dist
"""
import argparse
import json
import os

KINDS = (("lbs", "LBS"), ("dm", "+delta mush"), ("dmc", "+delta mush +contact"))


def load(work, b):
    p = os.path.join(work, b, "metrics.json")
    if not os.path.exists(p):
        return None
    m = json.load(open(p))
    r = os.path.join(work, b, "png", "renders.json")
    if os.path.exists(r):
        m["lod0"] = json.load(open(r)).get("lod0")
    return m


def table(ms):
    names = [m["body"] for m in ms]
    lines = ["| Check | Limit | " + " | ".join(f"{n} {k}" for n in names for _, k in KINDS) + " |",
             "|---|---|" + "---|" * (len(names) * len(KINDS))]
    ids = list(ms[0]["sections"].keys())
    for i in ids:
        row = [i + (" (volume)" if ms[0]["sections"][i]["lbs"]["measure"] == "volume" else " (section)"), "≥ 0.85"]
        for m in ms:
            for k, _ in KINDS:
                v = m["sections"][i][k]["ratio"]
                row.append(f"{v:.2f}" + ("" if v >= 0.85 else " ✗"))
        lines.append("| " + " | ".join(row) + " |")
    for i in ms[0]["penetration"].keys():
        lim = ms[0]["limits"][ms[0]["penetration"][i]["limit"]]
        row = [i + " (mm)", f"≤ {lim:g}"]
        for m in ms:
            for k, _ in KINDS:
                v = m["penetration"][i][k]["max_mm"]
                row.append(f"{v:.1f}" + ("" if v <= lim else " ✗"))
        lines.append("| " + " | ".join(row) + " |")
    return "\n".join(lines)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--work", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    ms = [m for m in (load(a.work, b) for b in ("gnm-f", "mpfb-f", "gnm-m", "mpfb-m")) if m]
    out = ["# 3D human M0a bake-off (CI)", ""]
    out.append("| Body | Verts | Tris | Deform joints | Twist joints | Height m | Max infl. | 4-weight prune err mm | "
               "Correctives KB (10 keys) | LOD0 tris | Pass LBS / +DM / +DM+contact |")
    out.append("|---|---|---|---|---|---|---|---|---|---|---|")
    for m in ms:
        lod = m.get("lod0") or {}
        out.append(f"| {m['body']} | {m['verts']} | {m['tris']} | {m['bones']} | {len(m['twist_bones'])} | "
                   f"{m['height_m']} | {m.get('max_influences', '')} | {m.get('prune_err_mm')} | "
                   f"{m['corrective_bytes_est'] / 1024:.0f} | {lod.get('tris', '')} | "
                   f"{m['pass_lbs']} / {m['pass_dm']} / {m['pass_dmc']} |")
    for sex in ("f", "m"):
        sub = [m for m in ms if m["body"].endswith("-" + sex)]
        if sub:
            out += ["", f"## Deformation checks ({sex.upper()})", "", table(sub)]
    open(os.path.join(a.out, "bakeoff.md"), "w").write("\n".join(out) + "\n")
    json.dump(ms, open(os.path.join(a.out, "bakeoff.json"), "w"), indent=1)
    print("\n".join(out))


if __name__ == "__main__":
    main()
