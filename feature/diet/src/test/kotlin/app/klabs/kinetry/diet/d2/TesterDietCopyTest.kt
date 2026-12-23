package app.klabs.kinetry.diet.d2

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Tester's wider sweep of docs/diet-plan.md §3.6 (no moral or shaming words): every string in the diet module, of
 * any name, plurals and arrays included, plus the app's own diet strings (tab, snackbar, settings rows), in English
 * and Hindi, against §3.6's list and a few more words of the same kind (BN §4.2).
 */
class TesterDietCopyTest {
    private val root: File = System.getProperty("kinetry.root")?.let(::File)
        ?: generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private val en = listOf(
        "good", "bad", "clean", "junk", "cheat", "guilt", "guilt-free", "sinful", "earn", "burn off", "obese", "overweight",
        "skinny fat", "over budget", "streak", "kcal left", "calories left",
        // BN §4.2 in other words: shame, punishment, failure, diet culture.
        "naughty", "indulge", "treat yourself", "punish", "fail", "failed", "lazy", "detox", "toxic", "fat-burning", "fat burning",
        "ideal body", "bikini", "slim down", "too much", "over your", "exceeded", "warning", "danger", "skip a meal", "skip meals", "fasting for weight",
    )
    private val hi = listOf("बुरा", "गंदा", "मोटापा", "धोखा", "पाप", "अपराधबोध", "जंक", "चीट", "ख़तरा", "खतरा", "चेतावनी", "आलसी", "सज़ा", "सजा")

    private fun entries(file: File): Map<String, String> {
        val text = file.readText()
        val out = mutableMapOf<String, String>()
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        Regex("<plurals name=\"([^\"]+)\"[^>]*>(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        Regex("<string-array name=\"([^\"]+)\"[^>]*>(.*?)</string-array>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        return out
    }

    private val appDiet = setOf("nav_food", "food_tab_hidden", "settings_diet", "settings_diet_row", "settings_diet_sub", "licences_data")

    private fun strings(lang: String): Map<String, String> {
        val dir = if (lang == "en") "values" else "values-$lang"
        val module = entries(File(root, "feature/diet/src/main/res/$dir/strings.xml"))
        val app = entries(File(root, "app/src/main/res/$dir/strings.xml")).filterKeys { it in appDiet || it.startsWith("diet_") || it.startsWith("food_") || it.startsWith("body_") }
        return module + app.mapKeys { "app:${it.key}" }
    }

    private fun bad(strings: Map<String, String>, words: List<String>): List<String> = strings.flatMap { (k, v) ->
        if (k == "diet_insight_aka") return@flatMap emptyList()
        words.filter { w -> Regex("(?<![\\p{L}\\p{M}])" + Regex.escape(w) + "(?![\\p{L}\\p{M}])", RegexOption.IGNORE_CASE).containsMatchIn(v) }.map { "$k: '$it' in \"${v.take(80)}\"" }
    }

    @Test fun english() {
        val s = strings("en")
        assertTrue(s.size > 300, "read ${s.size} strings")
        val found = bad(s, en)
        assertTrue(found.isEmpty(), "words §3.6 rules out: $found")
    }

    @Test fun hindi() {
        val s = strings("hi")
        assertTrue(s.size > 300, "read ${s.size} strings")
        val found = bad(s, hi + en)
        assertTrue(found.isEmpty(), "words §3.6 rules out: $found")
    }

    @Test fun everyModuleStringHasAHindiOneAndTheSamePlaceholders() {
        val e = entries(File(root, "feature/diet/src/main/res/values/strings.xml"))
        val h = entries(File(root, "feature/diet/src/main/res/values-hi/strings.xml"))
        assertTrue((e.keys - h.keys).isEmpty(), "missing in Hindi: ${e.keys - h.keys}")
        assertTrue((h.keys - e.keys).isEmpty(), "only in Hindi: ${h.keys - e.keys}")
        val ph = Regex("%\\d\\$[sd]")
        val mismatched = e.keys.filter { k -> ph.findAll(e.getValue(k)).map { it.value }.toSet() != ph.findAll(h.getValue(k)).map { it.value }.toSet() }
        assertTrue(mismatched.isEmpty(), "placeholders differ between English and Hindi: $mismatched")
    }

    @Test fun noRedAlarmWordsInTheOverTargetCopy() {
        // §3.6: over target is neutral text in the same colour; the only words for it are "above today's target".
        val s = strings("en").filterValues { it.contains("target", true) }
        val alarm = s.filterValues { v -> listOf("over target", "too many", "too much", "exceed", "limit reached").any { v.contains(it, true) } }
        assertTrue(alarm.isEmpty(), "$alarm")
    }
}
