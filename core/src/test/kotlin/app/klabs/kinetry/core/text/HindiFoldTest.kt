package app.klabs.kinetry.core.text

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HindiFoldTest {
    /** The vector file the Python builder's tests read too, found by walking up from the working directory. */
    private fun vectors(name: String = "hindi_fold_vectors.tsv"): List<Pair<String, String>> {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "tools/diet-data/$name").exists()) dir = dir.parentFile
        val f = File(dir ?: error("$name not found"), "tools/diet-data/$name")
        return f.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val (a, b) = line.split('\t')
            unescape(a) to unescape(b)
        }
    }

    private fun unescape(s: String) = Regex("\\\\u([0-9A-Fa-f]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }

    @Test
    fun sharedVectors() {
        val v = vectors()
        assertTrue(v.size >= 10)
        for ((input, expected) in v) assertEquals(expected, HindiFold.fold(input), "fold($input)")
    }

    @Test
    fun bothTadkaEncodingsFoldAlike() {
        assertEquals(HindiFold.fold("\u0924\u095C\u0915\u093E"), HindiFold.fold("\u0924\u0921\u093C\u0915\u093E"))
    }

    @Test
    fun ftsQueryMakesPrefixTerms() {
        assertEquals("दाल* तडका*", HindiFold.ftsQuery("दाल तड़का"))
        assertEquals("rice* white*", HindiFold.ftsQuery("  Rice, white "))
        assertEquals("dal*", HindiFold.ftsQuery("dal\"*"))
        assertNull(HindiFold.ftsQuery(" \"*( "))
        assertNull(HindiFold.ftsQuery(""))
    }

    @Test
    fun hinglishSharedVectors() {
        val v = vectors("hinglish_vectors.tsv")
        assertTrue(v.size >= 20)
        for ((input, expected) in v) assertEquals(expected, HindiFold.hinglish(input), "hinglish($input)")
    }

    @Test
    fun queryOrsEachWordWithItsHinglishKey() {
        val q = HindiFold.query("Daal  tadka")!!
        assertEquals("daal* OR dal* tadka*", q.match)
        assertEquals("daal OR dal tadka", q.whole)
        assertEquals("daal tadka", q.text)
        assertEquals("daal", q.first)
        assertEquals("dhal* OR dal*", HindiFold.ftsQuery("dhal"))
        assertEquals("दाल*", HindiFold.ftsQuery("दाल"))
    }

    @Test
    fun oneLetterWordsAfterTheFirstAreDropped() {
        assertEquals("haldiram*", HindiFold.ftsQuery("haldiram's"))
        assertEquals("2* roti*", HindiFold.ftsQuery("2 roti"))
    }
}
