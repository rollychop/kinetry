"""Gait data discovery for the walk/jog clips (Plan v2 M1, licence rule G6). CI only (the sandbox can't reach these).

python3 -I gait_discover.py --out dist/gait

Reads, and only reads:
- the Bath record of Carter et al. 2024 (researchdata.bath.ac.uk/1341, licence stated per file as CC BY 4.0):
  the file list with sizes and the licence text the page shows next to each file;
- figshare's public API for the two walk datasets whose licence the plan could not read (Van Criekinge et al. 2023,
  Fukuchi et al. 2017): title, DOI, licence name and URL, and the file list of each hit.
Writes gait-discovery.json and .md. Downloads no data files; no data is used until a person has read this report.
"""
import argparse
import html
import json
import os
import re
import urllib.request

UA = {"User-Agent": "kinetry-ci-gait-discovery"}
BATH = "https://researchdata.bath.ac.uk/1341/"
FIGSHARE_SEARCH = "https://api.figshare.com/v2/articles/search"
QUERIES = {"van_criekinge_2023": "Van Criekinge full-body gait 138 able-bodied",
           "fukuchi_2017": "Fukuchi public dataset overground treadmill walking kinematics kinetics"}


def get(url, data=None):
    req = urllib.request.Request(url, data=data, headers={**UA, **({"Content-Type": "application/json"} if data else {})})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def bath():
    out = {"page": BATH}
    try:
        page = get(BATH).decode("utf-8", "replace")
    except Exception as e:  # report, don't fail: the report says what could not be read
        out["error"] = f"{type(e).__name__}: {e}"
        return out
    out["licence_mentions"] = sorted(set(re.findall(r"Creative Commons[^<\n]{0,60}", page)))[:20]
    files = []
    for m in re.finditer(r'href="([^"]+/1341/[^"]+\.(?:zip|c3d|mat|csv|txt|pdf|xlsx|tsv))"', page, re.I):
        url = html.unescape(m.group(1))
        if url.startswith("/"):
            url = "https://researchdata.bath.ac.uk" + url
        files.append(url)
    out["files"] = []
    for url in sorted(set(files)):
        size = None
        try:
            req = urllib.request.Request(url, method="HEAD", headers=UA)
            with urllib.request.urlopen(req, timeout=60) as r:
                size = int(r.headers.get("Content-Length") or 0)
        except Exception as e:
            size = f"{type(e).__name__}"
        out["files"].append({"url": url, "bytes": size})
    return out


def figshare():
    res = {}
    for key, q in QUERIES.items():
        try:
            hits = json.loads(get(FIGSHARE_SEARCH, json.dumps({"search_for": q, "page_size": 5}).encode()))
        except Exception as e:
            res[key] = {"error": f"{type(e).__name__}: {e}"}
            continue
        items = []
        for h in hits[:5]:
            try:
                d = json.loads(get(f"https://api.figshare.com/v2/articles/{h['id']}"))
            except Exception as e:
                items.append({"id": h.get("id"), "error": f"{type(e).__name__}"})
                continue
            items.append({"id": d.get("id"), "title": d.get("title"), "doi": d.get("doi"),
                          "license": (d.get("license") or {}).get("name"), "license_url": (d.get("license") or {}).get("url"),
                          "files": [{"name": f.get("name"), "bytes": f.get("size")} for f in d.get("files", [])][:40]})
        res[key] = {"query": q, "hits": items}
    return res


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    rep = {"carter_2024_bath": bath(), "figshare": figshare()}
    json.dump(rep, open(os.path.join(a.out, "gait-discovery.json"), "w"), indent=1)
    md = ["# Gait data discovery (read only)", "", "## Carter et al. 2024 (Bath 1341)", ""]
    b = rep["carter_2024_bath"]
    md += [f"- error: {b['error']}"] if "error" in b else \
        [f"- licence text on the page: {', '.join(b['licence_mentions']) or 'none found'}"] + \
        [f"- {f['url']} ({f['bytes']} B)" for f in b["files"]]
    for key, r in rep["figshare"].items():
        md += ["", f"## {key} (figshare search)", ""]
        if "error" in r:
            md.append(f"- error: {r['error']}")
            continue
        for h in r["hits"]:
            md.append(f"- {h.get('title')} | DOI {h.get('doi')} | licence {h.get('license')} | {len(h.get('files') or [])} files")
    open(os.path.join(a.out, "gait-discovery.md"), "w").write("\n".join(md) + "\n")
    print("\n".join(md))


if __name__ == "__main__":
    main()
