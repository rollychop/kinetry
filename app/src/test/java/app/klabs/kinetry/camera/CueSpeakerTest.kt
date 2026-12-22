package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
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

    @Test fun repCadenceForTenRepSet() {
        val c = RepCadence()
        val lines = (1..12).map { c.line(RepTalk.English, it, target = 10) }
        assertEquals(
            listOf(
                "1, let's go", "2", "3", "4", "5, halfway", "6", "7",
                "8. Two more", "9. One more", "10. Set done", "11, bonus rep", "12",
            ),
            lines,
        )
    }

    @Test fun repCadenceAlwaysSaysTheCountAndPraisesAtMostEveryThirdRep() {
        for (target in listOf(null, 3, 6, 8, 12, 20, 30)) {
            val c = RepCadence()
            val lines = (1..40).map { c.line(RepTalk.English, it, target) }
            val last = target ?: Int.MAX_VALUE
            var lastPraise = -10
            lines.forEachIndexed { i, line ->
                val rep = i + 1
                assertTrue("$target/$rep: $line", line == "$rep" || line.startsWith("$rep,") || line.startsWith("$rep."))
                val closing = rep >= last - 2 && rep <= last + 1
                if (line != "$rep" && !closing && rep != 1) {
                    assertTrue("$target/$rep praise too soon", rep - lastPraise >= RepCadence.PRAISE_GAP)
                }
                if (line != "$rep") lastPraise = rep
            }
            // Never the same words (bar the count) twice in a row.
            val tails = lines.map { it.dropWhile { ch -> ch.isDigit() } }.zipWithNext()
            assertTrue("$target", tails.none { (x, y) -> x.isNotEmpty() && x == y })
        }
    }

    @Test fun repCadenceWithoutTargetRotatesCheersAndRestartsOnNewSet() {
        val c = RepCadence()
        val lines = (1..10).map { c.line(RepTalk.English, it, target = null) }
        assertEquals(listOf("1, let's go", "2", "3", "4, nice", "5", "6", "7, strong", "8", "9", "10, keep going"), lines)
        // A lower count is a new set: it starts over.
        assertEquals("1, let's go", c.line(RepTalk.English, 1, target = null))
    }

    @Test fun repCadenceNeverRepeatsACheerBackToBack() {
        val one = RepTalk.English.copy(cheers = listOf("%1\$d, nice"))
        val c = RepCadence()
        val lines = (1..10).map { c.line(one, it, target = null) }
        assertEquals("4, nice", lines[3])
        assertEquals("7", lines[6])
        assertEquals("10, nice", lines[9])
    }

    @Test fun infoCuesWaitAfterSpokenRepWhileFormCuesInterrupt() {
        assertFalse(RepTalk.shouldSpeakCue(CuePriority.INFO, nowMs = 2_500L, lastRepSpokenMs = 1_000L))
        assertTrue(RepTalk.shouldSpeakCue(CuePriority.INFO, nowMs = 1_000L + RepTalk.REP_SPEECH_GUARD_MS, lastRepSpokenMs = 1_000L))
        assertTrue(RepTalk.shouldSpeakCue(CuePriority.INFO, nowMs = 500L, lastRepSpokenMs = 0L))
        assertTrue(RepTalk.shouldSpeakCue(CuePriority.ALIGNMENT, nowMs = 1_050L, lastRepSpokenMs = 1_000L))
        assertTrue(RepTalk.shouldSpeakCue(CuePriority.SAFETY, nowMs = 1_050L, lastRepSpokenMs = 1_000L))
    }
}
