package app.klabs.kinetry.core.text

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HindiFoldTest {
    /** The vector file the Python builder's tests read too, found by walking up from the working directory. */
    private fun vectors(): List<Pair<String, String>> {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "tools/diet-data/hindi_fold_vectors.tsv").exists()) dir = dir.parentFile
        val f = File(dir ?: error("hindi_fold_vectors.tsv not found"), "tools/diet-data/hindi_fold_vectors.tsv")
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
}
