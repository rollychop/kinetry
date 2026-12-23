"""Builds the India barcode pack from the Open Food Facts CSV export (docs/diet-plan.md §6.2, §8.1).

The export (about 1 GB gzipped) is streamed: hashed on the way in and checked against OFF's published
checksum when there is one (OFF's gz-sha256sum lists only its MongoDB dump; otherwise HTTPS and the gzip
CRC protect it and the SHA-256 is recorded in the pack), gunzipped, and only lines naming en:india are parsed. A product is kept when it has a valid
GTIN, a name, and energy, protein, carbohydrate and fat per 100 g that pass the checks (≤ 900 kcal, no
negatives, Atwater within ±20 %). The filtered rows are cached by export date for re-runs.

The result is a separate database under the ODbL 1.0 (never merged into the base pack), published with
LICENSE-ODbL.txt and BUILD.md, which points to this public script so anyone can rebuild it (ODbL §4.6).
"""
import datetime
import gzip
import hashlib
import io
import json
import os
import sys
import urllib.request

from sources import UA

CSV_URL = "https://static.openfoodfacts.org/data/en.openfoodfacts.org.products.csv.gz"
SUMS_URL = "https://static.openfoodfacts.org/data/gz-sha256sum"
FIELDS = ("code", "product_name", "brands", "quantity", "countries_tags", "serving_quantity", "energy-kcal_100g",
          "energy_100g", "proteins_100g", "carbohydrates_100g", "fat_100g", "fiber_100g", "sugars_100g",
          "sodium_100g", "labels_tags")


def gtin_ok(code):
    if not code.isdigit() or len(code) not in (8, 12, 13, 14):
        return False
    digits = [int(c) for c in code]
    body, check = digits[:-1], digits[-1]
    total = sum(d * (3 if i % 2 == 0 else 1) for i, d in enumerate(reversed(body)))
    return (10 - total % 10) % 10 == check


def _f(v):
    try:
        x = float(v)
    except (TypeError, ValueError):
        return None
    return x if x == x else None  # drop NaN


def product(row):
    """A product dict for the pack, or None when the row fails a check."""
    if "en:india" not in (row.get("countries_tags") or "").split(","):
        return None
    code = (row.get("code") or "").strip()
    name = " ".join((row.get("product_name") or "").split())
    if not gtin_ok(code) or not name:
        return None
    kcal = _f(row.get("energy-kcal_100g"))
    if kcal is None and _f(row.get("energy_100g")) is not None:
        kcal = _f(row.get("energy_100g")) / 4.184
    p, c, fat = _f(row.get("proteins_100g")), _f(row.get("carbohydrates_100g")), _f(row.get("fat_100g"))
    if None in (kcal, p, c, fat) or min(kcal, p, c, fat) < 0 or kcal > 900 or p + c + fat > 101:
        return None
    atwater = 4 * p + 4 * c + 9 * fat
    if (kcal >= 50 and abs(atwater - kcal) > 0.2 * kcal) or (kcal < 50 and abs(atwater - kcal) > 10):
        return None
    labels = (row.get("labels_tags") or "").split(",")
    diet = "NONVEG" if "en:non-vegetarian" in labels else ("VEG" if ("en:vegetarian" in labels or "en:vegan" in labels) else "UNKNOWN")
    na = _f(row.get("sodium_100g"))
    serving = _f(row.get("serving_quantity"))
    brand = " ".join((row.get("brands") or "").split(",")[0].split()) or None
    return {"code": code, "name": name[:120], "brand": brand[:60] if brand else None,
            "quantityLabel": (" ".join((row.get("quantity") or "").split()) or None),
            "kcal": round(kcal, 1), "proteinG": round(p, 2), "carbsG": round(c, 2), "fatG": round(fat, 2),
            "fibreG": _round(_f(row.get("fiber_100g")), 2), "sugarG": _round(_f(row.get("sugars_100g")), 2),
            "sodiumMg": _round(na * 1000 if na is not None else None, 0),
            "servingG": serving if serving and 0 < serving < 2000 else None, "dietTag": diet, "quality": 1}


def _round(v, n):
    return None if v is None else round(v, n)


class _Hashing(io.RawIOBase):
    def __init__(self, raw):
        self.raw, self.h, self.n = raw, hashlib.sha256(), 0

    def readable(self):
        return True

    def readinto(self, b):
        data = self.raw.read(len(b))
        self.h.update(data)
        self.n += len(data)
        b[: len(data)] = data
        return len(data)


def published_sha(log=print):
    """OFF's published SHA-256 of the CSV export, or None when it publishes none (it lists only some files)."""
    for url in (SUMS_URL, SUMS_URL.replace("gz-sha256sum", "sha256sum")):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=60) as r:
                text = r.read().decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001 - a missing checksum file is not fatal
            log(f"OFF: {url}: {e}")
            continue
        for line in text.splitlines():
            parts = line.replace("*", " ").split()
            if len(parts) >= 2 and parts[-1].rsplit("/", 1)[-1] == "en.openfoodfacts.org.products.csv.gz":
                return parts[0].lower()
    log("OFF: no published checksum for the CSV export; relying on HTTPS and the gzip CRC, and recording its SHA-256")
    return None


def stream_india(log=print):
    """Yields raw row dicts of Indian products from the live export, after checking its hash."""
    expected = published_sha(log)
    req = urllib.request.Request(CSV_URL, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=600) as r:
        last_modified = r.headers.get("Last-Modified", "")
        hashing = _Hashing(r)
        rows = []
        with gzip.GzipFile(fileobj=io.BufferedReader(hashing, 1 << 20)) as gz:
            text = io.TextIOWrapper(gz, encoding="utf-8", errors="replace", newline="\n")
            header = text.readline().rstrip("\n").split("\t")
            idx = {f: header.index(f) for f in FIELDS if f in header}
            missing = [f for f in ("code", "product_name", "countries_tags", "proteins_100g") if f not in idx]
            if missing:
                raise SystemExit(f"OFF: CSV header lacks {missing}")
            total = 0
            for line in text:
                total += 1
                if "en:india" not in line:
                    continue
                cells = line.rstrip("\n").split("\t")
                if len(cells) != len(header):
                    continue
                rows.append({f: cells[i] for f, i in idx.items()})
        while hashing.readinto(bytearray(1 << 20)):
            pass
    got = hashing.h.hexdigest()
    if expected and got != expected:
        raise SystemExit(f"OFF: export sha256 {got} != published {expected} (file changed during download?)")
    log(f"OFF: {total} lines, {len(rows)} naming en:india, {hashing.n / 1e6:.0f} MB, Last-Modified {last_modified}")
    return rows, {"sha256": got, "size": hashing.n, "lastModified": last_modified, "checksumPublished": bool(expected)}


def india_products(cache_dir, log=print):
    """Products from the cache for today's export, else from the live export."""
    os.makedirs(cache_dir, exist_ok=True)
    today = datetime.date.today().isoformat()
    cache = os.path.join(cache_dir, f"off-india-{today}.json")
    if os.path.exists(cache):
        with open(cache, encoding="utf-8") as f:
            data = json.load(f)
        return data["products"], data["meta"]
    rows, meta = stream_india(log)
    meta["date"] = today
    by_code = {}
    for row in rows:
        p = product(row)
        if p:
            by_code[p["code"]] = p
    products = [by_code[c] for c in sorted(by_code)]
    meta["rowsIndia"] = len(rows)
    with open(cache, "w", encoding="utf-8") as f:
        json.dump({"products": products, "meta": meta}, f)
    log(f"OFF: {len(products)} Indian products kept")
    return products, meta


if __name__ == "__main__":
    ps, m = india_products(sys.argv[1] if len(sys.argv) > 1 else ".cache")
    print(len(ps), m)
