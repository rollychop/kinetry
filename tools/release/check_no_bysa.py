"""R16 (M4): no CC BY-SA anatomy data in the app. Scans an APK or AAB (and every zip, gzip, xz or bzip2 stream inside
it) and fails if any entry is a muscles-pack file, an Écorché model or our group table, an image named for muscles
(a render of the muscles is adapted material too), or if any file's bytes hold the .kmus magic (any version or flags,
with its KEND trailer), a .kmrt fixture, the glTF magic (version 1 or 2), a line of tools/human3d/anatomy/groups.csv,
or one of Écorché's structure names from that table (UTF-8 or UTF-16).
The muscles pack (CC BY-SA 4.0) is only ever downloaded by the app from its GitHub release, so the Play bundle
carries none of it and adds no terms or technical measures to it.

python3 -I tools/release/check_no_bysa.py app/build/outputs/apk/release/app-release.apk [more.aab ...]
Gradle runs it after every assembleRelease / bundleRelease (the app's checkNoBySa tasks), CI on every debug and
release build, and docs/release-checklist.md before any upload.
"""
import bz2
import csv
import gzip
import io
import lzma
import os
import re
import sys
import zipfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
GROUPS = os.path.join(ROOT, "tools", "human3d", "anatomy", "groups.csv")
# .kmus: 'KMUS' u16 version u16 flags ... 'KEND' (tools/human3d/kmus.py); any version below 256, any flags
KMUS_RE = re.compile(rb"KMUS[\x01-\xff]\x00", re.DOTALL)
# the muscles runtime fixture (tools/human3d/muscles_fixture.py): 'KMRT' u16 poses u32 V ... 'KEND'
KMRT_RE = re.compile(rb"KMRT[\x01-\xff]\x00", re.DOTALL)
# glTF binary, version 1 or 2
GLTF_RE = re.compile(rb"glTF[\x01\x02]\x00\x00\x00", re.DOTALL)
BAD_SUFFIX = (".kmus", ".kmrt", ".glb", ".gltf", ".obj", ".fbx", ".blend", "groups.csv", "ecorche.structures.json")
IMAGE_SUFFIX = (".png", ".jpg", ".jpeg", ".webp", ".gif", ".mp4")
# the group table must give the scan most of its patterns: a shrunken table would quietly weaken it
MIN_NEEDLES = 300
MAX_DEPTH = 4


def needles():
    lines = [l.rstrip("\n") for l in open(GROUPS, encoding="utf-8") if not l.startswith("#")]
    rows = list(csv.DictReader(io.StringIO("\n".join(lines))))
    out = set()
    for r in rows:
        name = r["structure"]
        # whole structure names (the left side's as in the table, and the mirrored right side's)
        for n in {name, name.replace("Left ", "Right ").replace(" left ", " right ")}:
            if " " in n:  # one-word bone names ("Sacrum", "Atlas") are ordinary words
                out.add(n.encode("utf-8"))
                out.add(n.encode("utf-16-le"))
        out.add(f"{r['structure']},{r['group']},{r['kind']}".encode("utf-8"))
    return out


def anatomy_name(low):
    base = os.path.basename(low)
    if low.endswith(BAD_SUFFIX):
        return "anatomy file"
    if base.startswith("muscles-") and low.endswith(".zip"):
        return "muscles pack"
    # a .bin is ordinary (DebugProbesKt.bin), unless it is named for the anatomy
    if low.endswith(".bin") and any(w in base for w in ("ecorche", "muscle", "anatomy")):
        return "anatomy buffer"
    # renders of the muscles (posters, goldens, screenshots) are CC BY-SA adaptations: never in the bundle
    if low.endswith(IMAGE_SUFFIX) and any(w in base for w in ("muscle", "mus-", "ecorche", "anatomy")):
        return "muscle render"
    return None


def has_magic(data):
    for rx in (KMUS_RE, KMRT_RE):
        m = rx.search(data)
        if m and data.find(b"KEND", m.end()) >= 0:
            return m.group(0)[:4]
    m = GLTF_RE.search(data)
    return m.group(0)[:4] if m else None


def unpacked(data):
    """The bytes inside a gzip, xz/lzma or bzip2 stream (one level), or None."""
    try:
        if data[:2] == b"\x1f\x8b":
            return gzip.decompress(data)
        if data[:6] == b"\xfd7zXZ\x00" or data[:3] == b"\x5d\x00\x00":
            return lzma.decompress(data)
        if data[:3] == b"BZh":
            return bz2.decompress(data)
    except (OSError, EOFError, lzma.LZMAError, ValueError):
        return None
    return None


def scan(name, data, found, depth=0):
    why = anatomy_name(name.lower())
    if why:
        found.append(f"{name}: {why} in the bundle")
    magic = has_magic(data)
    if magic:
        found.append(f"{name}: holds the {magic.decode()} magic")
    else:
        for n in NEEDLES:
            if n in data:
                found.append(f"{name}: holds {n[:40]!r}")
                break
    if depth >= MAX_DEPTH:
        return
    if data[:4] == b"PK\x03\x04":
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                for e in z.namelist():
                    scan(f"{name}!{e}", z.read(e), found, depth + 1)
        except zipfile.BadZipFile:
            pass
        return
    inner = unpacked(data)
    if inner is not None:
        scan(f"{name}(unpacked)", inner, found, depth + 1)


NEEDLES = needles()
if len(NEEDLES) < MIN_NEEDLES:
    raise SystemExit(f"check_no_bysa: only {len(NEEDLES)} patterns from {GROUPS} (expected at least {MIN_NEEDLES})")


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
    print(f"no anatomy data in {len(sys.argv) - 1} file(s) ({len(NEEDLES)} patterns, magics kmus/kmrt/glTF, zip/gzip/xz/bzip2)")


if __name__ == "__main__":
    main()
