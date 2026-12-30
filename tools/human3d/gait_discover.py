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
QUERIES = {"van_criekinge_2023": "Van Criekinge gait",
           "fukuchi_2017": "Fukuchi walking"}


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


def zip_listing(url, limit=400):
    """Names and sizes inside a remote zip, from its central directory only (HTTP range requests, a few KB)."""
    import struct
    head = urllib.request.Request(url, method="HEAD", headers=UA)
    with urllib.request.urlopen(head, timeout=60) as r:
        size = int(r.headers["Content-Length"])
    def rng(a, b):
        req = urllib.request.Request(url, headers={**UA, "Range": f"bytes={a}-{b}"})
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.read()
    tail = rng(max(0, size - 65558), size - 1)
    e = tail.rfind(b"PK\x05\x06")
    if e < 0:
        return {"error": "no end of central directory"}
    n, cd_size, cd_off = struct.unpack_from("<HII", tail, e + 10)
    cd = rng(cd_off, cd_off + cd_size - 1)
    out, o = [], 0
    while o + 46 <= len(cd) and len(out) < limit:
        if cd[o:o + 4] != b"PK\x01\x02":
            break
        csize, usize = struct.unpack_from("<II", cd, o + 20)
        ln, le, lc = struct.unpack_from("<HHH", cd, o + 28)
        out.append({"name": cd[o + 46:o + 46 + ln].decode("utf-8", "replace"), "bytes": usize})
        o += 46 + ln + le + lc
    return {"entries": n, "listed": out}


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
    b = rep["carter_2024_bath"]
    # the two small text files (read in full) and one participant zip's file list (central directory only)
    for f in b.get("files", []):
        if f["url"].endswith((".txt", ".csv")) and "/cgi/" not in f["url"]:
            try:
                f["text"] = get(f["url"]).decode("utf-8", "replace")[:4000]
            except Exception as e:
                f["text"] = f"{type(e).__name__}"
    first = next((f["url"] for f in b.get("files", []) if f["url"].endswith("/P002.zip")), None)
    if first:
        try:
            b["zip_P002"] = zip_listing(first)
        except Exception as e:
            b["zip_P002"] = {"error": f"{type(e).__name__}: {e}"}
    json.dump(rep, open(os.path.join(a.out, "gait-discovery.json"), "w"), indent=1)
    md = ["# Gait data discovery (read only)", "", "## Carter et al. 2024 (Bath 1341)", ""]
    b = rep["carter_2024_bath"]
    md += [f"- error: {b['error']}"] if "error" in b else \
        [f"- licence text on the page: {', '.join(b['licence_mentions']) or 'none found'}"] + \
        [f"- {f['url']} ({f['bytes']} B)" for f in b["files"]]
    for f in b.get("files", []):
        if "text" in f:
            md += ["", f"### {f['url'].rsplit('/', 1)[-1]}", "", "```", f["text"], "```"]
    z = b.get("zip_P002")
    if z:
        md += ["", "### P002.zip contents (central directory)", ""]
        md += [f"- error: {z['error']}"] if "error" in z else \
            [f"- {z['entries']} entries"] + [f"- {e['name']} ({e['bytes']} B)" for e in z["listed"]]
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
