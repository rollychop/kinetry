package app.klabs.kinetry.core.content

import java.text.Normalizer
import java.util.Locale

/** Text normalisation and scoring for [ContentRepository.search]. */
internal object SearchIndex {
    // All combining marks, not just non-spacing ones: Devanagari vowel signs (ा, ि, ो) are spacing
    // marks (Mc) and would otherwise split a Hindi word ("स्क्वाट") into pieces.
    private val marks = Regex("\\p{M}+")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /**
     * Lower-case, accent-free, words separated by single spaces ("Vṛkṣāsana" → "vrksasana").
     * Hindi keeps one token per word, without vowel signs ("स्क्वाट" → "सकवट"), so spelling
     * variants of vowels and nuktas still match.
     */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase(Locale.ROOT)
            .replace(nonWord, " ")
            .trim()

    private fun words(text: String): List<String> {
        val n = normalize(text)
        if (n.isEmpty()) return emptyList()
        val parts = n.split(' ')
        // Also index the joined form so "pushup" finds "Push-up" and "pull up" finds "pullup_bar".
        return if (parts.size > 1) parts + parts.joinToString("") else parts
    }

    class Entry(val exercise: Exercise) {
        private val name = words(exercise.name) + words(exercise.id)
        private val sanskrit = exercise.sanskrit?.let(::words).orEmpty()
        private val other = buildList {
            (exercise.primaryMuscles + exercise.secondaryMuscles).forEach {
                addAll(words(it.name)); addAll(words(it.region.name))
            }
            exercise.equipment.forEach { addAll(words(it.name)) }
            addAll(words(exercise.discipline.name))
        }
        private val fullName = normalize(exercise.name)

        /** Score for these query tokens, or null if some token matches nothing. */
        fun score(tokens: List<String>): Int? {
            var score = 0
            for (t in tokens) {
                score += when {
                    name.any { it.startsWith(t) } -> 4
                    sanskrit.any { it.startsWith(t) } -> 3
                    other.any { it.startsWith(t) } -> 1
                    else -> return null
                }
            }
            if (fullName.startsWith(tokens.joinToString(" "))) score += 3
            if (fullName == tokens.joinToString(" ")) score += 3
            return score
        }
    }
}
