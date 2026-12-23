"""Matches the recipe ingredient registry (recipes/ingredients.toml) to source foods (SCHEMA.md).

Each ingredient's `fdc_query` is looked up as an exact description (case and spacing ignored) in its named
source, then in the other sources (SR Legacy, Foundation, FNDDS, CoFID). Entries already verified
(`needs_match = false` with `fdc_id` / `cofid_code`) use that id. The decisions are written to
`matches.toml`, which is committed for review; a decision there (`id = "usda:…"`) wins over a new lookup, so
a human can fix one by editing that file. An ingredient with no exact match gets close suggestions in the
report and stops the build, and so does a manual or reviewed id that is no longer in the source files.
"""
import difflib
import re

SOURCE_ORDER = {"usda_sr": ["sr", "foundation", "fndds", "cofid"],
                "usda_foundation": ["foundation", "sr", "fndds", "cofid"],
                "usda_fndds": ["fndds", "sr", "foundation", "cofid"],
                "cofid": ["cofid", "sr", "foundation", "fndds"]}


def norm(s):
    return re.sub(r"\s+", " ", (s or "").strip().lower())


class Index:
    def __init__(self, foods_by_source):
        """foods_by_source: {'sr'|'foundation'|'fndds'|'cofid': [food dict]}"""
        self.by_id = {}
        self.by_desc = {}
        for src, foods in foods_by_source.items():
            d = {}
            for f in foods:
                self.by_id[f["id"]] = f
                d.setdefault(norm(f["description"]), f)
            self.by_desc[src] = d

    def exact(self, query, order):
        q = norm(query)
        for src in order:
            f = self.by_desc.get(src, {}).get(q)
            if f is not None:
                return f, src
        return None, None

    def suggest(self, query, order, n=6):
        """Closest descriptions by shared words (then by spelling), for the review report."""
        words = set(re.findall(r"[a-z0-9]+", norm(query)))
        scored = []
        for src in order:
            for k, f in self.by_desc.get(src, {}).items():
                kw = set(re.findall(r"[a-z0-9]+", k))
                if not kw or not words:
                    continue
                overlap = len(words & kw) / len(words | kw)
                if overlap > 0.3:
                    scored.append((-overlap, -difflib.SequenceMatcher(None, norm(query), k).ratio(), f["id"], f["description"]))
        scored.sort()
        return [f"{i} {d}" for _a, _b, i, d in scored[:n]]


def match_registry(registry, index, previous):
    """Returns (matches {key: food dict or None}, decisions {key: dict}, problems [str])."""
    matches, decisions, problems = {}, {}, []
    for key, e in sorted(registry.items()):
        if e.get("source") == "none":
            matches[key] = None
            decisions[key] = {"how": "none"}
            continue
        prev = previous.get(key) or {}
        food = None
        how = None
        if prev.get("id") and prev.get("how") in ("reviewed", "manual"):
            food = index.by_id.get(prev["id"])
            how = prev["how"]
            if food is None:
                # A human decision whose food is gone (source update, typo): stop loudly and keep the entry as
                # written, so the fix is never silently replaced by the exact lookup.
                problems.append(f"{key}: {how} id {prev['id']} is not in the source files; fix it in matches.toml")
                decisions[key] = {k: prev[k] for k in ("how", "id", "source", "description") if k in prev}
                matches[key] = None
                continue
        if food is None and not e.get("needs_match", True):
            fid = f"usda:{e['fdc_id']}" if e.get("fdc_id") else f"cofid:{e.get('cofid_code')}"
            food = index.by_id.get(fid)
            how = "verified"
        if food is None:
            food, _src = index.exact(e.get("fdc_query", ""), SOURCE_ORDER.get(e.get("source"), SOURCE_ORDER["usda_sr"]))
            how = "exact"
        if food is None:
            sugg = index.suggest(e.get("fdc_query", ""), SOURCE_ORDER.get(e.get("source"), SOURCE_ORDER["usda_sr"]))
            problems.append(f"{key}: no exact match for {e.get('fdc_query')!r}; close: {sugg}")
            decisions[key] = {"how": "unmatched", "query": e.get("fdc_query", ""), "suggestions": sugg}
            matches[key] = None
            continue
        matches[key] = food
        decisions[key] = {"how": how, "id": food["id"], "description": food["description"], "source": food["source"]}
    return matches, decisions, problems


def write_toml(path, decisions):
    def q(s):
        return '"' + str(s).replace("\\", "\\\\").replace('"', '\\"') + '"'
    lines = ["# Ingredient -> source food decisions, written by the food-data pipeline (tools/diet-data/pipeline/match.py).",
             "# Review these. To fix one, set how = \"manual\" and the right id (usda:<fdcId> or cofid:<code>); the next",
             "# build keeps it. how: exact (description matched), verified (id in ingredients.toml), reviewed/manual",
             "# (kept as written here), none (water), unmatched (stops the build).", ""]
    for key in sorted(decisions):
        d = decisions[key]
        lines.append(f"[{key}]")
        for k in ("how", "id", "source", "description", "query"):
            if k in d:
                lines.append(f"{k} = {q(d[k])}")
        if d.get("suggestions"):
            lines.append("suggestions = [" + ", ".join(q(s) for s in d["suggestions"]) + "]")
        lines.append("")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
