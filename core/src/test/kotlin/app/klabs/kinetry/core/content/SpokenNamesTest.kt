package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.cue.HoldLines
import app.klabs.kinetry.core.testing.TestContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The spoken names and the spoken yoga timer's words (critique R15, M-V resource parity). */
class SpokenNamesTest {
    private val hiRepo by lazy {
        ContentRepository.load(
            TestContent.source,
            ContentOverride(File(TestContent.dir, "hi/exercises.json").readText(), File(TestContent.dir, "hi/programs.json").readText()),
        )
    }

    /** Moves the player can time as a hold. */
    private fun holds(repo: ContentRepository) =
        repo.exercises.filter { it.measure == Measure.TIME || it.discipline == Discipline.YOGA || it.discipline == Discipline.MOBILITY }

    @Test fun everyHoldHasASpokenNameWithoutBracketsInEnglishAndHindi() {
        val en = holds(TestContent.repo)
        assertTrue(en.size > 50)
        for (e in en) {
            val n = SpokenNames.of(e.id, e.name, "en")
            assertTrue("${e.id}: empty", n.isNotBlank())
            assertTrue("${e.id}: '$n'", n.none { it in "()[]" })
            assertTrue("${e.id}: Roman numeral in '$n'", !Regex("\\b(I|II|III|IV)\\b").containsMatchIn(n))
        }
        for (e in holds(hiRepo)) {
            val n = SpokenNames.of(e.id, e.name, "hi")
            assertTrue("${e.id}: empty", n.isNotBlank())
            assertTrue("${e.id}: '$n'", n.none { it in "()[]" })
            // A Hindi voice reads Latin letters badly: every Hindi spoken name is Devanagari (and digits).
            assertTrue("${e.id}: Latin letters in '$n'", n.none { it in 'A'..'Z' || it in 'a'..'z' })
        }
    }

    @Test fun stripDropsGlossesAndOverridesWin() {
        assertEquals("वृक्षासन", SpokenNames.of("tree_pose", "वृक्षासन (ट्री पोज़)", "hi"))
        assertEquals("Side plank", SpokenNames.of("side_plank_pose", "Side plank (yoga)", "en"))
        assertEquals("वीरभद्रासन दो", SpokenNames.of("warrior_2", "वीरभद्रासन II (वॉरियर II)", "hi"))
        assertEquals("A B", SpokenNames.strip("A (x (y) z) B [c]"))
        assertEquals("Plank", SpokenNames.strip("Plank"))
    }

    // ---------------------------------------------------------------- voice_yoga_* in values and values-hi

    private fun strings(dir: String): Map<String, String> {
        val res = System.getProperty("kinetry.res") ?: error("kinetry.res not set")
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            val n = nodes.item(i)
            n.attributes.getNamedItem("name").nodeValue to n.textContent.replace("\\'", "'").replace("\\\"", "\"")
        }
    }

    private fun placeholders(s: String) = Regex("%\\d\\$[sd]").findAll(s).map { it.value }.toList()

    @Test fun yogaVoiceLinesMatchInEnglishAndHindi() {
        val en = strings("values")
        val hi = strings("values-hi")
        val enKeys = en.keys.filter { it.startsWith("voice_yoga_") }.toSet()
        assertEquals(HoldLines.KEYS.toSet(), enKeys)
        assertEquals(enKeys, hi.keys.filter { it.startsWith("voice_yoga_") }.toSet())
        for (k in HoldLines.KEYS) {
            val e = en.getValue(k)
            val h = hi.getValue(k)
            assertEquals("$k placeholders", placeholders(e), placeholders(h))
            assertTrue("$k: brackets in '$h'", (e + h).none { it in "()[]" })
            // Digits stay digits (the voice reads them in its own language).
            assertTrue("$k: Devanagari digits in '$h'", h.none { it in '\u0966'..'\u096F' })
        }
        // The code's English fallback is the resource text, word for word.
        assertEquals(HoldLines.English, HoldLines.of(HoldLines.KEYS.map { en.getValue(it) }))
        // The critique's Hindi fixes (§21).
        assertTrue(hi.getValue("voice_yoga_hold_for").contains("इसी स्थिति में रहें"))
        assertTrue(hi.getValue("voice_yoga_release").contains("धीरे-धीरे वापस आएँ"))
        assertTrue(hi.getValue("voice_yoga_done").contains("आज का अभ्यास"))
        assertTrue(hi.values.none { it.contains("सत्र पूरा") || it.contains("अब छोड़ें") })
    }
}
