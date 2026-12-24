#!/usr/bin/env python3
"""Checks that the debug update simulator is not in a release APK (docs/release-checklist.md "In-app updates").

Usage: python3 -I tools/release/check_release_strip.py app-release.apk mapping.txt

R8's mapping lists every class kept in the output (under its original name), so a kept simulator or Play's
FakeAppUpdateManager shows there even when renamed. The simulator's own screen text is also looked for in the
dex files, in case the mapping is missing. Python standard library only.
"""
import re
import sys
import zipfile

CLASSES = (
    "app.klabs.kinetry.update.UpdateSimulator",
    "app.klabs.kinetry.update.UpdateSimulatorKt",
    "com.google.android.play.core.appupdate.testing.FakeAppUpdateManager",
    # Real breath's Sound lab (debug only, real-breath critique B5).
    "app.klabs.kinetry.audio.SoundLab",
    "app.klabs.kinetry.audio.SoundLabKt",
    "app.klabs.kinetry.audio.LabPlayer",
    "app.klabs.kinetry.audio.ComposableSingletons$SoundLabKt",
)
# Text that only the simulator's screen holds (UpdateSimulator.kt).
STRINGS = (b"Accept the flow and start the download", b"The update simulator is for debug builds", b"The Sound lab is for debug builds")


def kept_classes(mapping_text):
    """Original names of the classes in R8's output (lines like 'a.b.C -> x.y:')."""
    return {m.group(1) for m in re.finditer(r"^(\S+) -> \S+:$", mapping_text, re.MULTILINE)}


def problems(apk_path, mapping_path):
    out = []
    with open(mapping_path, encoding="utf-8") as f:
        kept = kept_classes(f.read())
    if not kept:
        out.append(f"{mapping_path}: no classes (not an R8 mapping?)")
    for c in CLASSES:
        if c in kept or any(k.startswith(c + "$") for k in kept):
            out.append(f"kept in the release build: {c}")
    with zipfile.ZipFile(apk_path) as z:
        dexes = [n for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)]
        if not dexes:
            out.append(f"{apk_path}: no dex files")
        # The Sound lab's candidates live in src/debug/assets only.
        for n in z.namelist():
            if n.startswith("assets/breath-candidates/"):
                out.append(f"release APK holds a debug breath candidate: {n}")
                break
        for n in dexes:
            data = z.read(n)
            for s in STRINGS:
                if s in data:
                    out.append(f"{n} holds the simulator's text {s.decode()!r}")
    return out


def main(argv):
    if len(argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    found = problems(argv[0], argv[1])
    for p in found:
        print(p, file=sys.stderr)
    if not found:
        print("No update simulator in the release APK.")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
