#!/usr/bin/env python3
"""Freezes the app's content reader (packs P2 review: the old-reader gate) as a small jar.

    python3 -I tools/content/readers/freeze.py <compiled :core classes dir> <release-N> [--commit <sha>]

Takes ContentIndex (with ContentFormats), KMove and KProp and every app.klabs.kinetry.core class they reach (read from
the class files' constant pools), and writes tools/content/readers/reader-<release-N>.jar with fixed timestamps (the
same classes give the same bytes) plus reader-<release-N>.txt (what it holds and where from). Kotlin's standard library
and kotlinx.serialization are not in it: the gate (tools/motion OldReadersTest) loads the jar in a class loader of its
own with those libraries only, so the frozen classes never see the current ones.

Freeze a release's reader once, when that release ships, and never change the jar: every later index and move file
must still parse in it (an older app keeps its reader). Standard library only.
"""
import hashlib
import os
import struct
import sys
import zipfile

ROOTS = ["app/klabs/kinetry/core/packs/ContentIndex", "app/klabs/kinetry/core/human3d/KMove", "app/klabs/kinetry/core/render3d/KProp"]
PREFIX = "app/klabs/kinetry/core/"
STAMP = (2026, 1, 1, 0, 0, 0)


def class_refs(data):
    """Internal names of the classes a class file names (its CONSTANT_Class entries and descriptors)."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SystemExit("not a class file")
    n = struct.unpack(">H", data[8:10])[0]
    i, k = 10, 1
    utf, classes = {}, []
    while k < n:
        tag = data[i]
        if tag == 1:
            ln = struct.unpack(">H", data[i + 1:i + 3])[0]
            utf[k] = data[i + 3:i + 3 + ln].decode("utf-8", "replace")
            i += 3 + ln
        elif tag in (7, 8, 16, 19, 20):
            if tag == 7:
                classes.append(struct.unpack(">H", data[i + 1:i + 3])[0])
            i += 3
        elif tag == 15:
            i += 4
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            i += 5
        elif tag in (5, 6):
            i += 9
            k += 1
        else:
            raise SystemExit(f"constant pool tag {tag}")
        k += 1
    out = set()
    for c in classes:
        out.add(utf[c].lstrip("[").removeprefix("L").removesuffix(";"))
    # descriptors (field and method types) name classes too
    for s in utf.values():
        j = 0
        while True:
            j = s.find("L" + PREFIX, j)
            if j < 0:
                break
            e = s.find(";", j)
            if e < 0:
                break
            out.add(s[j + 1:e])
            j = e
    return {c for c in out if c.startswith(PREFIX)}


def closure(classes_dir):
    todo, seen = list(ROOTS), set()
    while todo:
        c = todo.pop()
        if c in seen:
            continue
        p = os.path.join(classes_dir, c + ".class")
        if not os.path.isfile(p):
            raise SystemExit(f"missing {p}")
        seen.add(c)
        # nested and companion classes of a class it reaches come along (Kotlin puts members there)
        d = os.path.dirname(p); base = os.path.basename(c)
        for f in os.listdir(d):
            if f.startswith(base + "$") and f.endswith(".class"):
                todo.append(os.path.dirname(c) + "/" + f[:-6])
        with open(p, "rb") as fh:
            todo.extend(class_refs(fh.read()) - seen)
    return sorted(seen)


def main(argv):
    if len(argv) < 2:
        raise SystemExit(__doc__)
    classes_dir, release = argv[0], argv[1]
    commit = argv[argv.index("--commit") + 1] if "--commit" in argv else "?"
    names = closure(classes_dir)
    here = os.path.dirname(os.path.abspath(__file__))
    jar = os.path.join(here, f"reader-{release}.jar")
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
        for n in names:
            zi = zipfile.ZipInfo(n + ".class", STAMP)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            with open(os.path.join(classes_dir, n + ".class"), "rb") as fh:
                z.writestr(zi, fh.read())
    sha = hashlib.sha256(open(jar, "rb").read()).hexdigest()
    with open(os.path.join(here, f"reader-{release}.txt"), "w", encoding="utf-8") as fh:
        fh.write(f"reader-{release}.jar  sha256 {sha}\n")
        fh.write(f"frozen from commit {commit} ({len(names)} classes; roots: {', '.join(r.rsplit('/', 1)[1] for r in ROOTS)})\n")
        fh.write("Never edit: every later content index and move/prop file must still parse in it.\n")
        for n in names:
            fh.write(n + "\n")
    print(f"wrote {jar} ({len(names)} classes, sha256 {sha})")


if __name__ == "__main__":
    main(sys.argv[1:])
