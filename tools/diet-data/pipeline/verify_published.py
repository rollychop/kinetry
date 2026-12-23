#!/usr/bin/env python3
"""Downloads every file a data manifest lists, from its first URL (as the app does), and checks size and SHA-256.

  python3 -I tools/diet-data/pipeline/verify_published.py tools/diet-data/dist/manifest.json

Also checks that every redirect stays on core/net/allowed-hosts.txt (the app refuses other hosts) and that
the published manifest.json equals the local one byte for byte.
"""
import hashlib
import json
import os
import sys
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(HERE)))
UA = "Kinetry-food-data-pipeline/1"


class Recorder(urllib.request.HTTPRedirectHandler):
    def __init__(self):
        self.hosts = []

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        self.hosts.append(urllib.parse.urlparse(newurl).hostname)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch(url):
    rec = Recorder()
    opener = urllib.request.build_opener(rec)
    with opener.open(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=300) as r:
        data = r.read()
    return data, [urllib.parse.urlparse(url).hostname] + rec.hosts


def main(path):
    with open(os.path.join(ROOT, "core", "net", "allowed-hosts.txt"), encoding="utf-8") as f:
        allowed = {l.strip() for l in f if l.strip() and not l.startswith("#")}
    with open(path, "rb") as f:
        local = f.read()
    m = json.loads(local)
    errors = []
    published, hosts = fetch(f"https://github.com/rollychop/kinetry/releases/download/{m['release']}/manifest.json")
    if published != local:
        errors.append("published manifest.json differs from the local one")
    for p in m["packs"]:
        data, hosts = fetch(p["urls"][0])
        sha = hashlib.sha256(data).hexdigest()
        print(f"{p['file']}: {len(data)} bytes via {' -> '.join(hosts)}")
        if len(data) != p["size"] or sha != p["sha256"]:
            errors.append(f"{p['file']}: size/hash mismatch")
        off = [h for h in hosts if h not in allowed]
        if off:
            errors.append(f"{p['file']}: redirect host(s) not allowed in the app: {off}")
    for e in errors:
        print("FAIL:", e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
