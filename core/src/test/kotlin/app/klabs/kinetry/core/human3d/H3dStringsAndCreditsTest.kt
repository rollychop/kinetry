package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Tester (M2): the 3D view's English and Hindi strings (same keys, same placeholders, nothing left in English
 * but the "3D" label), and the gait clips' CC BY 4.0 credit: every clip carries it, and the app only plays
 * clips whose credit it shows.
 */
class H3dStringsAndCreditsTest {
    private val root = File(System.getProperty("kinetry.res") ?: "app/src/main/res").absoluteFile.parentFile.parentFile.parentFile.parentFile
    private val res = File(root, "feature/human3d/src/main/res")

    private fun strings(dir: String): Map<String, String> {
        val text = File(res, "$dir/strings.xml").readText()
        return Regex("<string name=\"([a-z0-9_]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(text)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    private fun placeholders(s: String) = Regex("%(\\d+\\$)?[sdf]").findAll(s).map { it.value }.sorted().toList()

    @Test fun hindiHasEveryKeyWithTheSamePlaceholders() {
        val en = strings("values"); val hi = strings("values-hi")
        assertTrue(en.size >= 70, "${en.size} English strings")
        assertEquals(en.keys, hi.keys, "keys differ: only EN ${en.keys - hi.keys}, only HI ${hi.keys - en.keys}")
        for ((k, v) in en) {
            assertEquals(placeholders(v), placeholders(hi.getValue(k)), "placeholders of $k")
            assertTrue(hi.getValue(k).isNotBlank(), "$k is blank in Hindi")
        }
        val same = en.keys.filter { en[it] == hi[it] }.toSet()
        assertEquals(setOf("h3d_tab_3d"), same, "left in English")
        // every Hindi line (but the symbol-only ones) has Devanagari in it
        for ((k, v) in hi) if (k !in same) assertTrue(v.any { it in '\u0900'..'\u097F' }, "$k has no Hindi: $v")
    }

    @Test fun everyStringTheCodeUsesExists() {
        val en = strings("values").keys
        val src = File(root, "feature/human3d/src/main/kotlin").walk().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val used = Regex("R\\.string\\.([a-z0-9_]+)").findAll(src).map { it.groupValues[1] }.toSet()
        assertTrue(used.isNotEmpty())
        assertEquals(emptySet(), used - en, "strings used but not defined")
    }

    @Test fun theCreditsNameEverySourceTheManifestCredits() {
        val en = strings("values"); val hi = strings("values-hi")
        val credits = en.filterKeys { it.startsWith("h3d_credit_") }.values.joinToString(" ")
        val hiCredits = hi.filterKeys { it.startsWith("h3d_credit_") }.values.joinToString(" ")
        val m = Human3dManifest.parse(File(root, "tools/human3d/human3d-manifest.json").readText())
        for (name in listOf("GNM", "MakeHuman", "Poly Haven")) {
            assertTrue(m.credits.any { name in it }, "manifest credits $name")
            assertTrue(name in credits, "English credits name $name")
            assertTrue(name in hiCredits, "Hindi credits name $name")
        }
        assertTrue("Apache" in credits && "CC0" in credits)
    }

    @Test fun everyGaitClipCarriesItsCcByCredit() {
        for (id in listOf("walk", "jog")) {
            val g = GaitClip.load(id)
            assertTrue(g.credit.startsWith(GaitClip.CREDIT_PREFIX) && "CC BY 4.0" in g.credit, g.credit)
        }
        val walk = GaitClip::class.java.getResourceAsStream("/human3d/gait-walk.json")!!.use { it.readBytes().decodeToString() }
        assertFailsWith<IllegalArgumentException> { GaitClip.parse(walk.replace(GaitClip.CREDIT_PREFIX, "Someone")) }
        assertFailsWith<IllegalArgumentException> { GaitClip.parse(walk.replace("CC BY 4.0", "CC0")) }
    }

    /** A gait clip read without one of its events, or with an event outside the stride, is refused like the rest. */
    @Test fun aGaitClipWithBrokenEventsIsRefusedAsAFormatError() {
        val walk = GaitClip::class.java.getResourceAsStream("/human3d/gait-walk.json")!!.use { it.readBytes().decodeToString() }
        val noEvent = Regex("\"to_r\"\\s*:\\s*[0-9.eE+-]+\\s*,?").replace(walk, "")
        assertTrue(noEvent != walk)
        val e = runCatching { GaitClip.parse(noEvent) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException, "a missing event: ${e?.javaClass?.simpleName}")
        val outside = Regex("\"to_r\"\\s*:\\s*[0-9.eE+-]+").replace(walk, "\"to_r\": 1.7")
        assertTrue(outside != walk)
        assertFailsWith<IllegalArgumentException>("toe-off at 1.7 strides") { GaitClip.parse(outside) }
    }

    /**
     * The app's 3D view plays only moves whose credit it shows: a walk or jog (Carter et al. 2024, CC BY 4.0) needs the
     * gait credit in both languages, in the view (Human3dUi shows it under the view and in full screen) and on the
     * Licences screen.
     */
    @Test fun noGaitClipPlaysWithoutItsCreditOnScreen() {
        val exercises = File(root, "app/src/main/assets/content/exercises.json").readText()
        val ids = Regex("\"id\"\\s*:\\s*\"([a-z0-9_]+)\"").findAll(exercises).map { it.groupValues[1] }.toSet()
        val archetypes = Regex("\"archetype\"\\s*:\\s*\"([a-z0-9_]+)\"").findAll(exercises).map { it.groupValues[1] }.toSet()
        assertTrue(archetypes.size > 20 && ids.size > 150)
        for (id in Moves3d.EXERCISE_IDS) assertTrue(id in ids, "$id is an exercise")
        val gait = { m: String -> "Carter" in m && "CC BY 4.0" in m }
        assertTrue(strings("values")["h3d_credit_gait"]?.let(gait) == true, "English gait credit")
        assertTrue(strings("values-hi")["h3d_credit_gait"]?.let(gait) == true, "Hindi gait credit")
        val ui = File(root, "feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/Human3dUi.kt").readText()
        assertTrue(Regex("R\\.string\\.h3d_credit_gait").findAll(ui).count() >= 2, "the credit shows in the view and in full screen")
        val licences = File(root, "app/src/main/java/app/klabs/kinetry/ui/Licences.kt").readText()
        assertTrue("Carter J" in licences && "CC_BY_4" in licences, "Licences screen row")
        var credited = 0
        for (id in Moves3d.EXERCISE_IDS) {
            val m = Moves3d.forExercise(id, null) ?: continue
            val c = m.credit ?: continue
            assertTrue(gait(c), "$id plays ${m.id} with credit $c")
            credited++
        }
        assertTrue(credited == 2, "walk and jog carry the credit")
    }
}
