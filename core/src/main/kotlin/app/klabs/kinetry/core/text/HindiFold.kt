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
     * An FTS4 MATCH expression for what the user typed: each word folded and turned into a prefix term
     * ("दाल तड़" → `"दाल"* "तड"*`). Characters FTS would read as syntax are dropped. Null when nothing is left.
     */
    fun ftsQuery(typed: String): String? {
        val words = fold(typed)
            .split(Regex("[\\s\\p{Punct}।॥]+"))
            .map { w -> w.filter { it.isLetterOrDigit() || it.code in 0x0900..0x097F } }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.joinToString(" ") { "$it*" }
    }
}
