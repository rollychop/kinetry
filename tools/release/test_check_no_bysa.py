"""Tester (M4) for check_no_bysa.py (R16: no CC BY-SA anatomy data in the APK or AAB).
python3 -I -m unittest discover -s tools/release -p 'test_*.py'

Builds small APK-like zips with and without anatomy data in every disguise the scanner claims to see (pack files,
renamed blobs by their magic, nested zips, structure names in UTF-8 and UTF-16, group table lines) and checks the
app's own files that do ship (the trimmed muscles manifest, the muscle names EN/HI, the licence text) pass.
"""
import bz2
import gzip
import io
import json
import lzma
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, HERE)
import check_no_bysa as cnb  # noqa: E402

KMUS = b"KMUS\x01\x00\x00\x00" + bytes(64) + b"KEND"


def zbytes(entries):
    b = io.BytesIO()
    with zipfile.ZipFile(b, "w", zipfile.ZIP_DEFLATED) as z:
        for n, d in entries.items():
            z.writestr(n, d)
    return b.getvalue()


def findings(entries):
    found = []
    with zipfile.ZipFile(io.BytesIO(zbytes(entries))) as z:
        for e in z.namelist():
            cnb.scan(f"app.apk!{e}", z.read(e), found)
    return found


def read(p):
    with open(p, "rb") as f:
        return f.read()


def structure_names():
    rows = [l.split(",") for l in read(cnb.GROUPS).decode("utf-8").splitlines() if not l.startswith("#")][1:]
    return [r for r in rows if len(r) >= 3]


class NoBySaTest(unittest.TestCase):
    def test_the_files_that_do_ship_pass(self):
        # the trimmed muscles manifest the app carries (as feature/human3d's CopyMusclesManifest writes it)
        m = json.loads(read(os.path.join(ROOT, "tools", "human3d", "muscles3d-manifest.json")))
        trimmed = {"release": m["release"], "gate_ok": m["gate_ok"], "bodies": {
            sx: {"zip": {k: b["zip"][k] for k in ("file", "sha256", "bytes", "urls")},
                 "lods": [{k: l[k] for k in ("file", "sha256", "bytes", "skin_sha256")} for l in b["lods"]]}
            for sx, b in m["bodies"].items()}}
        res = os.path.join(ROOT, "feature", "human3d", "src", "main", "res")
        entries = {
            "assets/human3d/muscles3d-manifest.json": json.dumps(trimmed),
            "res/values/strings.xml": read(os.path.join(res, "values", "strings.xml")),
            "res/values-hi/strings.xml": read(os.path.join(res, "values-hi", "strings.xml")),
            "assets/licenses/3d-muscles-CC-BY-SA-4.0.txt": read(os.path.join(ROOT, "app", "src", "main", "assets", "licenses", "3d-muscles-CC-BY-SA-4.0.txt")),
            "classes.dex": b"dex\n035\x00" + "Gluteus maximus".encode("utf-16-le") + b"rectus_femoris",
        }
        self.assertEqual([], findings(entries))

    def test_a_pack_file_by_its_name(self):
        for n in ("assets/muscles-f.zip", "assets/x/muscles-f-lod0.kmus", "assets/body.glb", "assets/groups.csv",
                  "assets/ecorche.structures.json", "ASSETS/MUSCLES-M.ZIP"):
            self.assertTrue(findings({n: b"x"}), n)

    def test_a_renamed_blob_by_its_magic(self):
        self.assertTrue(findings({"assets/data.bin": KMUS}))
        self.assertTrue(findings({"res/raw/a.png": b"\x89PNG" + b"glTF\x02\x00\x00\x00" + bytes(20)}))

    def test_a_pack_inside_nested_zips(self):
        inner = zbytes({"lod.dat": KMUS})
        self.assertTrue(findings({"assets/a.zip": inner}))
        self.assertTrue(findings({"assets/a.jar": zbytes({"b.zip": inner})}))
        # an AAB's module zip inside the bundle, then the asset
        self.assertTrue(findings({"base.zip": zbytes({"assets/m.zip": zbytes({"muscles-f-lod1.kmus": b"x"})})}))

    def test_structure_names_in_utf8_and_utf16_and_mirrored(self):
        rows = structure_names()
        self.assertGreater(len(rows), 150)
        left = next(r[0] for r in rows if r[0].startswith("Left ") and " " in r[0][5:])
        right = left.replace("Left ", "Right ")
        self.assertTrue(findings({"resources.arsc": b"\x02\x00" + left.encode("utf-16-le")}), left)
        self.assertTrue(findings({"classes.dex": right.encode("utf-8")}), right)
        line = ",".join(rows[0][:3])
        self.assertTrue(findings({"assets/t.txt": ("x\n" + line + "\n").encode()}), line)

    def test_the_command_line_fails_on_a_bad_bundle_and_passes_a_clean_one(self):
        with tempfile.TemporaryDirectory() as d:
            good = os.path.join(d, "good.apk"); bad = os.path.join(d, "bad.aab")
            with open(good, "wb") as f:
                f.write(zbytes({"classes.dex": b"dex"}))
            with open(bad, "wb") as f:
                f.write(zbytes({"base/assets/x.bin": KMUS}))
            ok = subprocess.run([sys.executable, "-I", os.path.join(HERE, "check_no_bysa.py"), good], capture_output=True, text=True)
            self.assertEqual(0, ok.returncode, ok.stdout + ok.stderr)
            self.assertIn("no anatomy data", ok.stdout)
            no = subprocess.run([sys.executable, "-I", os.path.join(HERE, "check_no_bysa.py"), good, bad], capture_output=True, text=True)
            self.assertNotEqual(0, no.returncode)
            self.assertIn("bad.aab!base/assets/x.bin", no.stdout)

    def test_a_compressed_copy_is_found(self):
        self.assertTrue(findings({"assets/data.bin.gz": gzip.compress(KMUS + bytes(4096))}))
        # xz and bzip2 too, and a gzip inside a zip inside the bundle
        self.assertTrue(findings({"assets/data.xz": lzma.compress(KMUS + bytes(4096))}))
        self.assertTrue(findings({"assets/data.bz2": bz2.compress(KMUS + bytes(4096))}))
        self.assertTrue(findings({"assets/a.zip": zbytes({"d": gzip.compress(KMUS)})}))

    def test_a_renamed_kmus_of_another_version_is_found(self):
        self.assertTrue(findings({"assets/data.bin": b"KMUS\x02\x00\x00\x00" + bytes(64) + b"KEND"}))
        self.assertTrue(findings({"assets/data2.bin": b"KMUS\x01\x00\x01\x00" + bytes(64) + b"KEND"}))

    def test_planted_files_every_way(self):
        # the positive control (code review B6): a kmus, a glb, a groups.csv line and a UTF-16 structure name planted
        # in nested zips are each found; a .kmrt fixture, glTF 1, a .gltf/.obj by name, a muscle render by name
        rows = structure_names()
        name = next(r[0] for r in rows if " " in r[0])
        planted = {
            "kmus": zbytes({"a.zip": zbytes({"x.dat": KMUS})}),
            "glb": zbytes({"b.jar": zbytes({"m.dat": b"glTF\x02\x00\x00\x00" + bytes(40)})}),
            "csv": zbytes({"c.zip": zbytes({"t.txt": (",".join(rows[5][:3]) + "\n").encode()})}),
            "utf16": zbytes({"d.zip": zbytes({"e.zip": zbytes({"r.arsc": name.encode("utf-16-le")})})}),
            "kmrt": b"KMRT\x03\x00" + bytes(40) + b"KEND",
            "gltf1": b"glTF\x01\x00\x00\x00" + bytes(20),
        }
        for k, v in planted.items():
            self.assertTrue(findings({f"assets/{k}.dat": v}), k)
        for n in ("assets/m.gltf", "assets/m.obj", "assets/f.kmrt", "res/drawable/h3d_poster_muscles.png",
                  "assets/mus-f-back-top.png", "assets/ecorche.bin"):
            self.assertTrue(findings({n: b"x"}), n)
        # ordinary files with those suffixes pass
        self.assertEqual([], findings({"DebugProbesKt.bin": b"x", "res/drawable/ic_squat.png": b"\x89PNG"}))

    def test_the_pattern_table_is_not_shrunk(self):
        self.assertGreater(len(cnb.NEEDLES), cnb.MIN_NEEDLES)


if __name__ == "__main__":
    unittest.main()
