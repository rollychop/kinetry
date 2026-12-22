"""Reads UK CoFID (McCance and Widdowson's, 2021 XLSX) into plain dicts per 100 g edible portion."""
import re

from xlsx import Workbook


def _num(v):
    """CoFID cells: numbers, 'Tr' (trace) -> 0, 'N' (not measured) -> None, '(1.2)' estimates -> 1.2."""
    if v is None:
        return None
    if isinstance(v, (int, float)):
        return float(v)
    s = str(v).strip().strip("()").replace(",", "")
    if s.lower() in ("tr", "trace"):
        return 0.0
    try:
        return float(s)
    except ValueError:
        return None


def _norm(c):
    return " ".join(str(c or "").split()).lower()


def _find_header(rows, sheet=""):
    for i, r in enumerate(rows[:40]):
        cells = [_norm(c) for c in r]
        if "food name" in cells:
            # The Inorganics sheet leaves the code column's header blank.
            if "food code" not in cells and cells.index("food name") > 0 and not cells[cells.index("food name") - 1]:
                cells[cells.index("food name") - 1] = "food code"
            if "food code" in cells:
                return i, cells
    dump = "\n".join(f"  row {i}: {[str(c)[:30] for c in r[:12]]}" for i, r in enumerate(rows[:8]))
    raise SystemExit(f"CoFID {sheet}: no header row with 'Food Code' and 'Food Name'. First rows:\n{dump}")


def _col(cells, *wanted, exclude=()):
    for w in wanted:
        for i, c in enumerate(cells):
            if c.startswith(w) and not any(x in c for x in exclude):
                return i
    return None


def _sheet(wb, *keywords):
    for name in wb.sheets:
        low = name.lower()
        if all(k in low for k in keywords):
            return name
    return None


def load(path, report=None):
    wb = Workbook(path)
    prox_name = _sheet(wb, "proximates")
    if prox_name is None:
        raise SystemExit(f"CoFID: no proximates sheet in {list(wb.sheets)}")
    rows = list(wb.rows(prox_name))
    print(f"CoFID sheets: {list(wb.sheets)}; proximates = {prox_name!r}, {len(rows)} rows")
    h, cells = _find_header(rows, prox_name)
    c_code, c_name = cells.index("food code"), cells.index("food name")
    c_group = _col(cells, "group")
    c_prot = _col(cells, "protein")
    c_fat = _col(cells, "fat", exclude=("fatty",))
    c_carb = _col(cells, "carbohydrate")
    c_kcal = _col(cells, "energy (kcal)")
    c_sugar = _col(cells, "total sugars")
    c_aoac = _col(cells, "aoac fibre")
    c_nsp = _col(cells, "nsp")
    c_water = _col(cells, "water")
    if report is not None:
        report.append(f"CoFID sheets: {list(wb.sheets)}")
        report.append(f"CoFID proximates header (row {h}): {cells[:40]}")
    sodium = {}
    inorg = _sheet(wb, "inorganics")
    if inorg:
        irows = list(wb.rows(inorg))
        ih, icells = _find_header(irows, inorg)
        ci_code, ci_na = icells.index("food code"), _col(icells, "sodium")
        for r in irows[ih + 1:]:
            if len(r) > max(ci_code, ci_na or 0) and r[ci_code]:
                sodium[str(r[ci_code]).strip()] = _num(r[ci_na]) if ci_na is not None else None
    code_re = re.compile(r"^\d{2,3}-\d{1,4}$")

    def at(r, i):
        return r[i] if i is not None and i < len(r) else None

    for r in rows[h + 1:]:
        code = str(at(r, c_code) or "").strip()
        if not code_re.match(code):
            continue
        prot, fat, carb, kcal = (_num(at(r, c)) for c in (c_prot, c_fat, c_carb, c_kcal))
        fibre = _num(at(r, c_aoac))
        if fibre is None:
            fibre = _num(at(r, c_nsp))
        yield {
            "id": f"cofid:{code}", "source": "CoFID", "sourceId": code, "description": str(at(r, c_name) or "").strip(),
            "category": str(at(r, c_group) or ""), "kcal": kcal, "protein": prot, "fat": fat, "carbs": carb,
            "fibre": fibre, "sugar": _num(at(r, c_sugar)), "sodium": sodium.get(code), "satfat": None,
            "water": _num(at(r, c_water)), "portions": [], "quality": 2,
        }
