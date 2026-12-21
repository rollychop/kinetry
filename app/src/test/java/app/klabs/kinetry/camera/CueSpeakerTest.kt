package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.camera.spokenWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice cues: exactly the cue's words, never a backlog, nothing while off or not ready. */
class CueSpeakerTest {
    private class FakeEngine(override var ready: Boolean = true) : SpeechEngine {
        /** What is being said now (a flush replaces it), and everything ever started. */
        var current: String? = null
        val started = mutableListOf<String>()
        var stops = 0
        var shut = false
        override fun speakNow(text: String) {
            current = text
            started += text
        }
        override fun stop() {
            stops++
            current = null
        }
        override fun shutdown() {
            shut = true
        }
    }

    @Test fun eachCueFlushesTheOneBeforeIt() {
        val e = FakeEngine()
        val s = CueSpeaker(e, enabled = true)
        assertTrue(s.say("Chest up"))
        assertTrue(s.say("Go a bit lower"))
        // Only the newest is being said; nothing waits behind it.
        assertEquals("Go a bit lower", e.current)
        assertEquals(listOf("Chest up", "Go a bit lower"), e.started)
        assertEquals("Go a bit lower", s.lastSpoken)
    }

    @Test fun offSaysNothingAndStopsSpeech() {
        val e = FakeEngine()
        val s = CueSpeaker(e, enabled = true)
        s.say("Chest up")
        s.enabled = false
        assertNull(e.current)
        assertEquals(1, e.stops)
        assertFalse(s.say("Go a bit lower"))
        assertEquals(listOf("Chest up"), e.started)
        s.enabled = true
        assertTrue(s.say("Slow it down"))
    }

    @Test fun cuesBeforeTheEngineIsReadyAreDroppedNotQueued() {
        val e = FakeEngine(ready = false)
        val s = CueSpeaker(e, enabled = true)
        assertFalse(s.say("Chest up"))
        assertFalse(s.say("Go a bit lower"))
        e.ready = true
        assertTrue(s.say("Slow it down"))
        assertEquals(listOf("Slow it down"), e.started)
    }

    @Test fun blankTextIsNotSpoken() {
        val e = FakeEngine()
        assertFalse(CueSpeaker(e, true).say(" "))
        assertTrue(e.started.isEmpty())
    }

    @Test fun shutdownReachesTheEngine() {
        val e = FakeEngine()
        CueSpeaker(e, true).shutdown()
        assertTrue(e.shut)
    }

    @Test fun spokenWordsMatchTheScreenOrFallBackToEnglishWhole() {
        val hindi = CueText.English
        val cue = CueKey.CHEST_UP.cue
        // Same words as the screen (the screen reads the same CueText).
        assertEquals(hindi.of(cue), spokenWords(cue, hindi, english = false, switchSides = "अब दूसरी तरफ़"))
        // No voice for the language: the English words, never a Hindi sentence read by an English voice.
        assertEquals("Chest up", spokenWords(cue, hindi, english = true, switchSides = "अब दूसरी तरफ़"))
        assertEquals("अब दूसरी तरफ़", spokenWords(CoachPipeline.SWITCH_SIDES, hindi, english = false, switchSides = "अब दूसरी तरफ़"))
        assertEquals("Switch sides", spokenWords(CoachPipeline.SWITCH_SIDES, hindi, english = true, switchSides = "अब दूसरी तरफ़"))
    }
}
