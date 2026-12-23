package app.klabs.kinetry.core.text

import java.text.Normalizer

/**
 * Folds Devanagari text so that spellings which keyboards and sources write differently search alike
 * (docs/diet-plan.md §6.2): Unicode NFC, then the nukta (U+093C) is removed, candrabindu (U+0901) becomes
 * anusvara (U+0902), and the joiners ZWJ (U+200D) and ZWNJ (U+200C) are dropped. Latin letters are
 * lower-cased; everything else is kept.
 *
 * NFC decomposes the precomposed nukta letters (ड़ U+095C and the rest are composition exclusions), so
 * "तड़का" typed either way folds to "तडका". The food-pack builder has a Python port
 * (tools/diet-data/pipeline/hindi_fold.py); both are tested against tools/diet-data/hindi_fold_vectors.tsv.
 */
object HindiFold {
    private const val NUKTA = '\u093C'
    private const val CANDRABINDU = '\u0901'
    private const val ANUSVARA = '\u0902'
    private const val ZWJ = '\u200D'
    private const val ZWNJ = '\u200C'

    fun fold(text: String): String {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC)
        val out = StringBuilder(nfc.length)
        for (c in nfc) {
            when (c) {
                NUKTA, ZWJ, ZWNJ -> Unit
                CANDRABINDU -> out.append(ANUSVARA)
                in 'A'..'Z' -> out.append(c + ('a' - 'A'))
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /**
     * The Hinglish spelling key of one folded Latin word (docs/diet-plan.md §6.2), so that the common ways of
     * writing a Hindi word in English letters search alike: "chh" → "ch"; "ph" → "f", "dh" → "d", "th" → "t";
     * "w" between vowels → "v"; long vowels "aa" → "a", "ee" → "i", "oo" → "u"; doubled letters → one.
     * daal, dhal, dhaal → dal; moong → mung; chapathi, chapatti → chapati; chawal → chaval; doodh → dud.
     * Words with anything but a–z and 0–9 (Devanagari, for example) are returned as they are. The food-pack
     * builder adds these keys to each food's search words, and search looks for both the typed word and its key.
     * Python port: tools/diet-data/pipeline/hindi_fold.py `hinglish`; shared vectors: hinglish_vectors.tsv.
     */
    fun hinglish(word: String): String {
        if (word.isEmpty() || word.any { it !in 'a'..'z' && it !in '0'..'9' }) return word
        var w = word.replace("chh", "ch").replace("ph", "f").replace("dh", "d").replace("th", "t")
        w = buildString {
            for (i in w.indices) {
                val c = w[i]
                val between = i > 0 && i < w.length - 1 && w[i - 1] in VOWELS && w[i + 1] in VOWELS
                append(if (c == 'w' && between) 'v' else c)
            }
        }
        w = w.replace("aa", "a").replace("ee", "i").replace("oo", "u")
        return buildString { for (c in w) if (isEmpty() || last() != c || c in '0'..'9') append(c) }
    }

    private const val VOWELS = "aeiou"

    /** The words of what the user typed: folded, FTS syntax dropped, one-letter words after the first dropped. */
    fun searchWords(typed: String): List<String> = fold(typed)
        .split(Regex("[\\s\\p{Punct}।॥]+"))
        .map { w -> w.filter { it.isLetterOrDigit() || it.code in 0x0900..0x097F } }
        .filter { it.isNotEmpty() }
        .filterIndexed { i, w -> i == 0 || w.length > 1 }

    /**
     * What food search needs for one typed text (docs/diet-plan.md §6.2):
     * - [match]: FTS4 prefix terms, each word OR its Hinglish key ("daal tad" → `daal* OR dal* tad*`; in FTS4
     *   OR binds tighter than the implicit AND, in both query syntaxes, so no brackets are needed);
     * - [whole]: the same words as whole-word terms, for ranking whole-word matches above prefix-only ones;
     * - [text]: the folded words joined by one space, for "the food's name is exactly this";
     * - [first]: the first word, for "the food's name starts with this".
     * All parts hold only letters, digits and spaces, so they are safe in LIKE patterns too.
     */
    data class Query(val match: String, val whole: String, val text: String, val first: String)

    fun query(typed: String): Query? {
        val words = searchWords(typed)
        if (words.isEmpty()) return null
        fun terms(star: String) = words.joinToString(" ") { w ->
            val key = hinglish(w)
            if (key != w) "$w$star OR $key$star" else "$w$star"
        }
        return Query(terms("*"), terms(""), words.joinToString(" "), words.first())
    }

    /** [query]'s FTS4 MATCH expression, or null when nothing searchable was typed. */
    fun ftsQuery(typed: String): String? = query(typed)?.match
}
