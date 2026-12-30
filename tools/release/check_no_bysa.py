"""R16 (M4): no CC BY-SA anatomy data in the app. Scans an APK or AAB (and every zip inside it) and fails if any entry
is a muscles-pack file, an Écorché model or our group table, or if any file's bytes hold the .kmus or glTF magic, a
line of tools/human3d/anatomy/groups.csv, or one of Écorché's structure names from that table (UTF-8 or UTF-16).
The muscles pack (CC BY-SA 4.0) is only ever downloaded by the app from its GitHub release, so the Play bundle
carries none of it and adds no terms or technical measures to it.

python3 -I tools/release/check_no_bysa.py app/build/outputs/apk/release/app-release.apk [more.aab ...]
"""
import csv
import io
import os
import sys
import zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
GROUPS = os.path.join(ROOT, "tools", "human3d", "anatomy", "groups.csv")
MAGICS = [b"KMUS\x01\x00\x00\x00", b"glTF\x02\x00\x00\x00"]
BAD_SUFFIX = (".kmus", ".glb", "groups.csv", "ecorche.structures.json")


def needles():
    lines = [l.rstrip("\n") for l in open(GROUPS, encoding="utf-8") if not l.startswith("#")]
    rows = list(csv.DictReader(io.StringIO("\n".join(lines))))
    out = set(MAGICS)
    for r in rows:
        name = r["structure"]
        # whole structure names (the left side's as in the table, and the mirrored right side's)
        for n in {name, name.replace("Left ", "Right ").replace(" left ", " right ")}:
            if " " in n:  # one-word bone names ("Sacrum", "Atlas") are ordinary words
                out.add(n.encode("utf-8"))
                out.add(n.encode("utf-16-le"))
        out.add(f"{r['structure']},{r['group']},{r['kind']}".encode("utf-8"))
    return out


def scan(name, data, found, depth=0):
    low = name.lower()
    if low.endswith(BAD_SUFFIX) or (os.path.basename(low).startswith("muscles-") and low.endswith(".zip")):
        found.append(f"{name}: anatomy file in the bundle")
    for n in NEEDLES:
        if n in data:
            found.append(f"{name}: holds {n[:40]!r}")
            break
    if depth < 3 and data[:4] == b"PK\x03\x04":
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                for e in z.namelist():
                    scan(f"{name}!{e}", z.read(e), found, depth + 1)
        except zipfile.BadZipFile:
            pass


NEEDLES = needles()


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    found = []
    for p in sys.argv[1:]:
        with zipfile.ZipFile(p) as z:
            for e in z.namelist():
                scan(f"{os.path.basename(p)}!{e}", z.read(e), found)
        print(f"{p}: scanned")
    if found:
        print("\n".join(found[:50]))
        raise SystemExit(f"{len(found)} CC BY-SA anatomy item(s) in the app bundle (R16)")
    print(f"no anatomy data in {len(sys.argv) - 1} file(s) ({len(NEEDLES)} patterns)")


if __name__ == "__main__":
    main()
