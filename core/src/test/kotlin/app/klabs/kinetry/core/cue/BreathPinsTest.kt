package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** The shipped Real breath takes match their pins, stay in the size budget and leave the candidates to debug (B3, B5). */
class BreathPinsTest {
    private val dir = File(System.getProperty("kinetry.breath") ?: "../app/src/main/assets/breath")

    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun everyShippedTakeMatchesItsPin() {
        assertTrue(dir.path, dir.isDirectory)
        val files = dir.listFiles { f -> f.name.endsWith(".ogg") }!!.associateBy { it.name.removeSuffix(".ogg") }
        assertEquals(BreathPins.TAKES.map { it.id }.toSet(), files.keys)
        for (t in BreathPins.TAKES) assertEquals(t.id, t.sha256, sha(files.getValue(t.id)))
    }

    @Test fun shippedTakesFitTheBudget() {
        val total = BreathPins.TAKES.sumOf { File(dir, "${it.id}.ogg").length() }
        assertTrue("shipped Real breath $total B > 200 KB", total <= 200_000)
    }

    @Test fun thereIsAnInhaleAnExhaleAndARepExhaleForTheShippedVoice() {
        for (kind in BreathTake.Kind.entries) {
            assertTrue("$kind", BreathPins.TAKES.count { it.kind == kind && it.voice == BreathVoice.DEEPER } >= 3)
        }
        // Lighter isn't shipped yet (item 12): the setting stays hidden until it is.
        assertFalse(BreathPins.TAKES.any { it.voice == BreathVoice.LIGHTER })
    }

    @Test fun candidatesAreDebugOnly() {
        // The release APK packs only src/main assets: no Sound lab candidates there (B5).
        val main = dir.parentFile!!
        assertFalse(File(main, "breath-candidates").exists())
        val debug = File(main.parentFile!!.parentFile!!, "debug/assets/breath-candidates")
        assertTrue(debug.path, debug.isDirectory)
    }
}
