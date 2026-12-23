"""Fetches the source datasets listed in tools/diet-data/sources.lock.json (docs/diet-plan.md §8.1 step 1).

Each locked source has a URL and SHA-256; a changed upstream file fails the run until the lock is updated
(deterministic builds). A source missing from the lock is discovered (download page links, else known file
names), downloaded, and added to the lock, which the workflow commits for review.

Open Food Facts is not locked: its export changes every night and OFF publishes no checksum for the CSV, so
it relies on HTTPS and the gzip CRC; its SHA-256 is recorded in the pack and LICENSE-ODbL.txt, and its version
is the export date (see barcode.py).
"""
import hashlib
import json
import os
import re
import sys
import urllib.request

UA = "Kinetry-food-data-pipeline/1 (+https://github.com/rollychop/kinetry)"

# Known file names, newest first, tried when the download page can't be read (it is a JavaScript app).
FDC_BASE = "https://fdc.nal.usda.gov/fdc-datasets/"
FDC_CANDIDATES = {
    "fdc_foundation": ["FoodData_Central_foundation_food_json_2025-12-18.zip", "FoodData_Central_foundation_food_json_2025-04-24.zip",
                       "FoodData_Central_foundation_food_json_2024-10-31.zip", "FoodData_Central_foundation_food_json_2024-04-18.zip"],
    "fdc_sr_legacy": ["FoodData_Central_sr_legacy_food_json_2018-04.zip", "FoodData_Central_sr_legacy_food_json_2021-10-28.zip"],
    "fdc_fndds": ["FoodData_Central_survey_food_json_2024-10-31.zip", "FoodData_Central_survey_food_json_2022-10-28.zip"],
}
FDC_PATTERNS = {
    "fdc_foundation": r"FoodData_Central_foundation_food_json_[0-9-]+\.zip",
    "fdc_sr_legacy": r"FoodData_Central_sr_legacy_food_json_[0-9-]+\.zip",
    "fdc_fndds": r"FoodData_Central_survey_food_json_[0-9-]+\.zip",
}
COFID_PAGES = [
    "https://www.gov.uk/government/publications/composition-of-foods-integrated-dataset-cofid",
    "https://www.gov.uk/api/content/government/publications/composition-of-foods-integrated-dataset-cofid",
]
LICENCES = {"fdc_foundation": "CC0-1.0", "fdc_sr_legacy": "CC0-1.0", "fdc_fndds": "CC0-1.0", "cofid": "OGL-UK-3.0"}


def http_get(url, timeout=120):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    return urllib.request.urlopen(req, timeout=timeout)


def exists(url):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": UA}, method="HEAD")
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status == 200
    except Exception:
        return False


def download(url, dest):
    """Streams url to dest; returns (sha256, size)."""
    tmp = dest + ".part"
    h = hashlib.sha256()
    size = 0
    with http_get(url, timeout=300) as r, open(tmp, "wb") as out:
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            h.update(b)
            size += len(b)
            out.write(b)
    os.replace(tmp, dest)
    return h.hexdigest(), size


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def _version_of(name):
    m = re.search(r"(\d{4}-\d{2}(?:-\d{2})?)", name)
    return m.group(1) if m else ""


def discover_fdc(key):
    names = set()
    for page in ("https://fdc.nal.usda.gov/download-datasets", "https://fdc.nal.usda.gov/download-datasets.html"):
        try:
            with http_get(page, timeout=60) as r:
                names |= set(re.findall(FDC_PATTERNS[key], r.read().decode("utf-8", "replace")))
        except Exception as e:  # noqa: BLE001 - report and fall back
            print(f"  {page}: {e}", file=sys.stderr)
    ordered = sorted(names, key=_version_of, reverse=True) + FDC_CANDIDATES[key]
    for n in ordered:
        if exists(FDC_BASE + n):
            return FDC_BASE + n, _version_of(n)
    raise SystemExit(f"Could not find a {key} download (tried {ordered})")


def discover_cofid():
    for page in COFID_PAGES:
        try:
            with http_get(page, timeout=60) as r:
                text = r.read().decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001
            print(f"  {page}: {e}", file=sys.stderr)
            continue
        links = re.findall(r"https://assets\.publishing\.service\.gov\.uk/[^\"'\s<>]+?\.xlsx", text)
        main = [l for l in links if "old" not in l.lower()] or links
        if main:
            return main[0], "2021"
    raise SystemExit("Could not find the CoFID XLSX link")


def ensure_sources(lock_path, cache_dir, keys):
    """Returns {key: local path}; downloads into cache_dir and updates the lock for discovered sources."""
    os.makedirs(cache_dir, exist_ok=True)
    lock = {"sources": {}}
    if os.path.exists(lock_path):
        with open(lock_path, encoding="utf-8") as f:
            lock = json.load(f)
    changed = False
    out = {}
    for key in keys:
        entry = lock["sources"].get(key)
        if entry is None:
            url, version = discover_cofid() if key == "cofid" else discover_fdc(key)
            entry = {"url": url, "version": version, "licence": LICENCES[key]}
            lock["sources"][key] = entry
            changed = True
        name = entry["url"].rsplit("/", 1)[-1]
        path = os.path.join(cache_dir, name)
        if os.path.exists(path) and entry.get("sha256") and sha256_file(path) == entry["sha256"]:
            out[key] = path
            continue
        print(f"Downloading {key}: {entry['url']}", file=sys.stderr)
        sha, size = download(entry["url"], path)
        if entry.get("sha256") and entry["sha256"] != sha:
            raise SystemExit(f"{key}: upstream file changed (sha256 {sha} != locked {entry['sha256']}). "
                             "Update tools/diet-data/sources.lock.json on purpose.")
        if not entry.get("sha256"):
            entry["sha256"], entry["size"] = sha, size
            changed = True
        out[key] = path
    if changed:
        with open(lock_path, "w", encoding="utf-8") as f:
            json.dump(lock, f, indent=2, sort_keys=True)
            f.write("\n")
    return out, lock
