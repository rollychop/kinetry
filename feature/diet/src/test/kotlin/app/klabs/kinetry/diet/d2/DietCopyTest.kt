package app.klabs.kinetry.diet.d2

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * docs/diet-plan.md §3.6: no moral words in the diet strings (diet_*, food_*, body_*), English and Hindi.
 * "Skinny fat" is allowed only in diet_insight_aka (D3).
 */
class DietCopyTest {
    private val en = listOf("good", "bad", "clean", "junk", "cheat", "guilt", "guilt-free", "sinful", "earn", "burn off", "obese", "overweight", "skinny fat", "over budget", "streak", "kcal left", "calories left")
    private val hi = listOf("बुरा", "गंदा", "मोटापा", "धोखा")

    private fun res(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "feature/diet/src/main/res").exists() && !File(dir, "src/main/res").exists()) dir = dir.parentFile
        val root = dir ?: error("res not found")
        return if (File(root, "feature/diet/src/main/res").exists()) File(root, "feature/diet/src/main/res/$path") else File(root, "src/main/res/$path")
    }

    private fun strings(file: File): Map<String, String> {
        val text = file.readText()
        val out = mutableMapOf<String, String>()
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        Regex("<plurals name=\"([^\"]+)\">(.*?)</plurals>", RegexOption.DOT_MATCHES_ALL).findAll(text).forEach { out[it.groupValues[1]] = it.groupValues[2] }
        return out.filterKeys { k -> k.startsWith("diet_") || k.startsWith("food_") || k.startsWith("body_") }
    }

    private fun check(file: File, words: List<String>) {
        val s = strings(file)
        assertTrue(s.size > 100, "read ${s.size} strings from $file")
        val bad = s.flatMap { (k, v) ->
            if (k == "diet_insight_aka") return@flatMap emptyList()
            words.filter { w -> Regex("(?<![\\p{L}])" + Regex.escape(w) + "(?![\\p{L}])", RegexOption.IGNORE_CASE).containsMatchIn(v) }.map { "$k: $it" }
        }
        assertTrue(bad.isEmpty(), "words §3.6 rules out: $bad")
    }

    @Test fun englishStrings() = check(res("values/strings.xml"), en)

    @Test fun hindiStrings() = check(res("values-hi/strings.xml"), hi + en)

    @Test fun everyEnglishStringHasAHindiOne() {
        val e = strings(res("values/strings.xml")).keys
        val h = strings(res("values-hi/strings.xml")).keys
        assertTrue((e - h).isEmpty(), "missing in Hindi: ${e - h}")
    }
}
