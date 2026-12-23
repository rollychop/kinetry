"""Port of core/text/HindiFold.kt. Both are tested against tools/diet-data/hindi_fold_vectors.tsv."""
import re
import unicodedata

_DROP = {"\u093C", "\u200D", "\u200C"}


def fold(text):
    """NFC, drop nukta and joiners, candrabindu -> anusvara, ASCII lower case."""
    out = []
    for c in unicodedata.normalize("NFC", text or ""):
        if c in _DROP:
            continue
        if c == "\u0901":
            out.append("\u0902")
        elif "A" <= c <= "Z":
            out.append(c.lower())
        else:
            out.append(c)
    return "".join(out)


_DEVANAGARI = re.compile(r"[\u0900-\u097F]")


def has_devanagari(text):
    return bool(_DEVANAGARI.search(text or ""))


def read_vectors(path):
    def unescape(s):
        return re.sub(r"\\u([0-9A-Fa-f]{4})", lambda m: chr(int(m.group(1), 16)), s)
    rows = []
    with open(path, encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\n")
            if not line.strip() or line.startswith("#"):
                continue
            a, b = line.split("\t")
            rows.append((unescape(a), unescape(b)))
    return rows


_LATIN_WORD = re.compile(r"^[a-z0-9]+$")
_VOWELS = "aeiou"


def hinglish(word):
    """Port of HindiFold.hinglish (Kotlin): the Hinglish spelling key of one folded Latin word.

    chh -> ch; ph -> f, dh -> d, th -> t; w between vowels -> v; aa -> a, ee -> i, oo -> u; doubled letters -> one.
    Anything that isn't only a-z and 0-9 comes back unchanged. Shared vectors: hinglish_vectors.tsv.
    """
    if not word or not _LATIN_WORD.match(word):
        return word
    w = word.replace("chh", "ch").replace("ph", "f").replace("dh", "d").replace("th", "t")
    w = "".join("v" if c == "w" and 0 < i < len(w) - 1 and w[i - 1] in _VOWELS and w[i + 1] in _VOWELS else c
                for i, c in enumerate(w))
    w = w.replace("aa", "a").replace("ee", "i").replace("oo", "u")
    out = []
    for c in w:
        if not out or out[-1] != c or c.isdigit():
            out.append(c)
    return "".join(out)
