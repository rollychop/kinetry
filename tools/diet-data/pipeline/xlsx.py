"""A minimal XLSX reader (standard library only): sheet names and rows of cell values.

Enough for UK CoFID: shared strings, inline strings, numbers and booleans (formulas give their cached value).
Element names are matched by local name, so both transitional and strict OOXML namespaces work.
"""
import posixpath
import re
import xml.etree.ElementTree as ET
import zipfile


def _local(tag):
    return tag.rsplit("}", 1)[-1]


def _children(el, name):
    return [c for c in el if _local(c.tag) == name]


def _child(el, name):
    for c in el:
        if _local(c.tag) == name:
            return c
    return None


def _text(el):
    return "".join(t.text or "" for t in el.iter() if _local(t.tag) == "t")


def _col_index(ref):
    letters = re.match(r"[A-Z]+", ref).group(0)
    n = 0
    for ch in letters:
        n = n * 26 + (ord(ch) - 64)
    return n - 1


class Workbook:
    def __init__(self, path):
        self.zip = zipfile.ZipFile(path)
        self.shared = self._shared_strings()
        self.sheets = self._sheet_paths()

    def _shared_strings(self):
        name = next((n for n in self.zip.namelist() if n.lower() == "xl/sharedstrings.xml"), None)
        if not name:
            return []
        root = ET.fromstring(self.zip.read(name))
        return [_text(si) for si in root if _local(si.tag) == "si"]

    def _sheet_paths(self):
        wb = ET.fromstring(self.zip.read("xl/workbook.xml"))
        rels = ET.fromstring(self.zip.read("xl/_rels/workbook.xml.rels"))
        targets = {r.get("Id"): r.get("Target") for r in rels if _local(r.tag) == "Relationship"}
        out = {}
        for s in _child(wb, "sheets"):
            rid = next(v for k, v in s.attrib.items() if _local(k) == "id")
            t = targets[rid]
            path = t.lstrip("/") if t.startswith("/") else posixpath.normpath(posixpath.join("xl", t))
            out[s.get("name")] = path
        return out

    def rows(self, sheet):
        """Yields each row as a list of values (str, float or None), with empty cells as None."""
        root = ET.fromstring(self.zip.read(self.sheets[sheet]))
        data = _child(root, "sheetData")
        auto_row = 0
        for row in _children(data, "row"):
            vals = {}
            col = 0
            for c in _children(row, "c"):
                ref = c.get("r")
                idx = _col_index(ref) if ref else col
                col = idx + 1
                t = c.get("t")
                v = _child(c, "v")
                if t == "s" and v is not None:
                    vals[idx] = self.shared[int(v.text)]
                elif t == "inlineStr":
                    vals[idx] = _text(c)
                elif t == "b" and v is not None:
                    vals[idx] = v.text == "1"
                elif t in ("str", "e") and v is not None:
                    vals[idx] = v.text
                elif v is not None and v.text is not None:
                    try:
                        vals[idx] = float(v.text)
                    except ValueError:
                        vals[idx] = v.text
            auto_row += 1
            yield [vals.get(i) for i in range(max(vals) + 1)] if vals else []
