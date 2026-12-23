package app.klabs.kinetry.core.content

/**
 * The name a voice says for an exercise (critique R15). Shown names carry glosses in brackets
 * ("वृक्षासन (ट्री पोज़)", "Side plank (yoga)") and Roman numerals ("Warrior II") that a voice reads badly,
 * so the spoken name drops every bracketed part, and a few moves have a written-out override.
 */
object SpokenNames {
    /** Per language: exercise id → spoken name. */
    private val OVERRIDES: Map<String, Map<String, String>> = mapOf(
        "en" to mapOf(
            "warrior_1" to "Warrior one",
            "warrior_2" to "Warrior two",
            "warrior_3" to "Warrior three",
            "warrior_3_chair" to "Supported warrior three",
            "hip_cars" to "Hip circles",
            "shoulder_cars" to "Shoulder circles",
        ),
        "hi" to mapOf(
            "warrior_1" to "वीरभद्रासन एक",
            "warrior_2" to "वीरभद्रासन दो",
            "warrior_3" to "वीरभद्रासन तीन",
            "warrior_3_chair" to "सहारे वाला वीरभद्रासन तीन",
            "sun_salutation_a" to "सूर्य नमस्कार ए",
            "sun_salutation_b" to "सूर्य नमस्कार बी",
            "hip_cars" to "कूल्हे के नियंत्रित घेरे",
            "shoulder_cars" to "कंधे के नियंत्रित घेरे",
        ),
    )

    /** The spoken name of [id], shown as [shown], in [language] ("en", "hi"). */
    fun of(id: String, shown: String, language: String): String =
        OVERRIDES[language]?.get(id) ?: strip(shown)

    /** [name] without its bracketed parts and the spaces they leave. */
    fun strip(name: String): String {
        val sb = StringBuilder()
        var depth = 0
        for (ch in name) {
            when (ch) {
                '(', '[' -> depth++
                ')', ']' -> if (depth > 0) depth--
                else -> if (depth == 0) sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim().trimEnd(',', '-', '·').trim()
    }
}
