"""A minimal XLSX reader (standard library only): sheet names and rows of cell values.

Enough for UK CoFID: shared strings, inline strings, numbers and booleans. Formulas give their cached value.
"""
import re
import xml.etree.ElementTree as ET
import zipfile

NS = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
      "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
      "rel": "http://schemas.openxmlformats.org/package/2006/relationships"}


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
        try:
            root = ET.fromstring(self.zip.read("xl/sharedStrings.xml"))
        except KeyError:
            return []
        out = []
        for si in root.findall("m:si", NS):
            out.append("".join(t.text or "" for t in si.iter("{%s}t" % NS["m"])))
        return out

    def _sheet_paths(self):
        wb = ET.fromstring(self.zip.read("xl/workbook.xml"))
        rels = ET.fromstring(self.zip.read("xl/_rels/workbook.xml.rels"))
        targets = {r.get("Id"): r.get("Target") for r in rels.findall("rel:Relationship", NS)}
        out = {}
        for s in wb.find("m:sheets", NS).findall("m:sheet", NS):
            rid = s.get("{%s}id" % NS["r"])
            t = targets[rid].lstrip("/")
            out[s.get("name")] = t if t.startswith("xl/") else "xl/" + t
        return out

    def rows(self, sheet):
        """Yields each row as a list of values (str, float or None), with empty cells as None."""
        root = ET.fromstring(self.zip.read(self.sheets[sheet]))
        data = root.find("m:sheetData", NS)
        for row in data.findall("m:row", NS):
            vals = {}
            for c in row.findall("m:c", NS):
                idx = _col_index(c.get("r"))
                t = c.get("t")
                v = c.find("m:v", NS)
                if t == "s" and v is not None:
                    vals[idx] = self.shared[int(v.text)]
                elif t == "inlineStr":
                    vals[idx] = "".join(x.text or "" for x in c.iter("{%s}t" % NS["m"]))
                elif t == "b" and v is not None:
                    vals[idx] = v.text == "1"
                elif t == "str" and v is not None:
                    vals[idx] = v.text
                elif v is not None and v.text is not None:
                    try:
                        vals[idx] = float(v.text)
                    except ValueError:
                        vals[idx] = v.text
            if vals:
                width = max(vals) + 1
                yield [vals.get(i) for i in range(width)]
            else:
                yield []
