package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tester pass on the spoken yoga timer (M-V): tries to break the timeline with very short and very long
 * holds, one-sided holds, pause/resume mid-line, skips, +15 s, the slowest and fastest voice speeds, Hindi
 * with unmeasured (estimated) lengths that later get measured, the voice dying mid-session and a phone call
 * mid-hold. The same state machine, plan and scheduler run on one fake clock, as in [HoldVoiceTest].
 */
class HoldVoiceBreakTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Yoga")
    private val names = mapOf(
        "tree_pose" to "Tree pose", "cobra_pose" to "Cobra pose", "warrior_3_chair" to "Supported warrior three",
        "back_squat" to "Back squat",
    )
    private val hiNames = mapOf("tree_pose" to "वृक्षासन", "cobra_pose" to "भुजंगासन", "warrior_3_chair" to "सहारे वाला वीरभद्रासन तीन")

    private val hindi = HoldLines(
        pose = "%1\$s।",
        holdFor = "%1\$s इसी स्थिति में रहें।",
        halfway = "आधा समय पूरा।",
        tenLeft = "बस 10 सेकंड और।",
        switchSides = "अब दूसरी तरफ़ से करें।",
        switchShort = "दूसरी तरफ़।",
        release = "धीरे-धीरे वापस आएँ।",
        nextUp = "अगला: %1\$s।",
        breatheIn = "साँस लें।",
        breatheOut = "साँस छोड़ें।",
        done = "बहुत बढ़िया। आज का अभ्यास पूरा हुआ।",
        nextUpPose = "अगला आसन: %1\$s।",
        seconds = "%1\$d सेकंड",
        oneSecond = "1 सेकंड",
        minutes = "%1\$d मिनट",
        oneMinute = "1 मिनट",
    )

    private fun en(rate: Float = 0.95f) = HoldVoice(HoldLines.English, { names[it] }, { SpeechEstimate.ms(it, rate) })
    private fun hi(rate: Float = 0.9f) = HoldVoice(hindi, { hiNames[it] }, { SpeechEstimate.ms(it, rate) })

    private inner class Sim(var state: PlayerState, val detail: VoiceDetail, val voice: HoldVoice?, ready: Boolean = true) {
        val sink = FakeSink(ready)
        val port = FakePort()
        val lines = ArrayList<String>()
        val captions = ArrayList<Pair<Long, String>>()
        val scheduler = CueScheduler(sink, FocusPolicy(port), estimate = voice?.lengthMs ?: { SpeechEstimate.ms(it) }).also {
            it.onTrace = { t -> lines += "${t.atMs - t0} ${t.what} ${t.detail}".trimEnd() }
            it.onSpoken = { text, len -> captions += len to text }
        }
        var now = t0
        private val cues = PlayerCues(scheduler)

        init { cues.update(state, now, detail, voice) }

        fun act(f: (PlayerState, Long) -> PlayerState) {
            state = f(state, now)
            cues.update(state, now, detail, voice)
        }

        fun runTo(sec: Double, each: ((Long) -> Unit)? = null) {
            val end = t0 + (sec * 1000).toLong()
            while (now < end) {
                now += 10
                each?.invoke(now - t0)
                scheduler.tick(now)
                if ((now - t0) % 100 == 0L) {
                    val old = state
                    state = Player.tick(state, now)
                    if (state != old) cues.update(state, now, detail, voice)
                }
            }
        }

        val said get() = lines.filter { it.contains(" speak ") }
        val saidText get() = said.map { it.substringAfter(" speak ") }
        fun soundsAt() = lines.filter { it.contains(" sound ") }.map { ms(it) to it.substringAfter(" sound ") }
    }

    private fun ms(line: String) = line.substringBefore(' ').toLong()

    /** No tone starts while a line is being said (by the lengths the scheduler used), and no line starts during a sound. */
    private fun assertNothingOverlaps(sim: Sim, lengthOf: (String) -> Long = sim.voice!!.lengthMs) {
        val sounds = sim.soundsAt()
        // A line cut off (pause, skip, +15 s: a flush) ends there.
        val flushes = sim.lines.filter { it.endsWith(" flush") }.map { ms(it) }
        for (l in sim.said) {
            val a = ms(l)
            val text = l.substringAfter(" speak ")
            val b = minOf(a + lengthOf(text), flushes.filter { it > a }.minOrNull() ?: Long.MAX_VALUE)
            val clash = sounds.firstOrNull { (at, _) -> at in a until b }
            assertNull("sound during '$text' ($a..$b): $clash\n${sim.lines.joinToString("\n")}", clash)
        }
    }

    /** Ticks heard in [from, to) seconds of the sim. */
    private fun ticks(sim: Sim, from: Double = 0.0, to: Double = 1e9) =
        sim.lines.filter { it.endsWith(" sound tick") }.map { ms(it) }.filter { it >= from * 1000 && it < to * 1000 }

    private fun start(vararg entries: PlayerEntry, detail: VoiceDetail, voice: HoldVoice?, ready: Boolean = true): Sim {
        val sim = Sim(Player.start(src, entries.toList(), t0), detail, voice, ready)
        sim.runTo(1.0)
        sim.act { s, n -> Player.startTimer(s, n) }
        return sim
    }

    // ---------------------------------------------------------------- very short holds

    @Test fun veryShortHoldsFiveToTenSecondsNeverTalkOverTheCountdown() {
        for (sec in listOf(5, 6, 7, 8, 9, 10)) for (detail in VoiceDetail.values()) for (v in listOf(en(), hi())) {
            val tree = PlayerEntry(1, if (v.lines === hindi) "tree_pose" else "warrior_3_chair", WorkKind.HOLD, 1, holdSec = sec, restSec = 0)
            val sim = start(tree, detail = detail, voice = v)
            sim.runTo(sec + 6.0)
            assertNothingOverlaps(sim)
            val said = sim.saidText
            // No halfway or "10 seconds left" on a hold this short.
            assertFalse("$sec s $detail: $said", said.any { it == v.lines.halfway || it == v.lines.tenLeft })
            // Nothing is said inside the 3-2-1 (from the first tick to go/set_done).
            val firstTick = ticks(sim).minOrNull() ?: error("no ticks for $sec s")
            val holdEnd = 1000 + sec * 1000L
            for (l in sim.said) {
                val at = ms(l)
                assertFalse("$sec s $detail: '$l' inside the countdown", at in firstTick until holdEnd)
            }
            // The hold is still timed and logged.
            assertTrue("$sec s $detail", sim.lines.any { it.endsWith("sound finish") })
            assertTrue(sim.state.phase is Phase.Done)
        }
    }

    @Test fun aFiveSecondHoldGetsAllThreeTicksAndAtMostTheName() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 5, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = en())
        sim.runTo(12.0)
        assertEquals(listOf(3000L, 4000L, 5000L), ticks(sim, 1.0, 6.0))
        val inHold = sim.said.filter { ms(it) < 6000 }.map { it.substringAfter(" speak ") }
        assertTrue("only the name fits: $inHold", inHold.all { it == "Tree pose." })
    }

    // ---------------------------------------------------------------- a long 5-minute hold

    @Test fun aFiveMinuteGuidedHoldKeepsItsShape() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 300, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = en())
        sim.runTo(310.0)
        assertNothingOverlaps(sim)
        val said = sim.saidText
        assertEquals("one halfway", 1, said.count { it == "Halfway." })
        // Halfway at 2:30 into the hold, 10 s left at 4:50.
        val half = sim.said.single { it.endsWith("speak Halfway.") }
        assertEquals(1000 + 150_000L, ms(half))
        val ten = sim.said.single { it.endsWith("speak 10 seconds left.") }
        assertEquals(1000 + 290_000L, ms(ten))
        // Breath words only for the first cycles, then tones the whole way down to the countdown.
        val words = said.count { it == "Breathe in." || it == "Breathe out." }
        assertTrue("words $words", words in 1..2 * PlayerCuePlan.BREATH_WORD_CYCLES)
        val inhales = sim.lines.filter { it.endsWith("sound inhale") }.map { ms(it) }
        assertTrue("tones keep going: ${inhales.size}", inhales.size >= 20)
        assertTrue("an inhale in the last minute", inhales.any { it > 1000 + 240_000 })
        // Never a breath tone inside the final 3-2-1.
        assertTrue(sim.lines.filter { it.endsWith("sound inhale") || it.endsWith("sound exhale") }.none { ms(it) in (1000 + 297_000L)..(1000 + 300_000L) })
        assertEquals(3, ticks(sim, 290.0, 302.0).size)
    }

    @Test fun longHoldsAreAnnouncedInMinutes() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 300, restSec = 0)
        val s = Player.startTimer(Player.start(src, listOf(tree), t0), t0)
        val open = PlayerCuePlan.plan(s, t0, VoiceDetail.STANDARD, voice = en()).first { it.id.startsWith("v:open") }
        assertFalse("opening: ${open.text}", open.text!!.contains("300 seconds"))
    }

    // ---------------------------------------------------------------- one-sided holds

    @Test fun oneSidedHoldsSayTheSwitchInsideTheFiveSecondRestAndNoSecondOpening() {
        for (sec in listOf(10, 20, 30, 45)) for (v in listOf(en(), en(0.665f), hi(), hi(0.63f))) {
            val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = sec, perSide = true, restSec = 0)
            val sim = start(tree, detail = VoiceDetail.STANDARD, voice = v)
            sim.runTo(2.0 * sec + 12)
            assertNothingOverlaps(sim)
            val said = sim.saidText
            assertTrue("$sec s: a switch line or its tone: $said", said.any { it == v.lines.switchSides || it == v.lines.switchShort } ||
                sim.lines.any { it.endsWith("sound side_switch") })
            // The opening (name) is said at most once: side 2 starts without it.
            val name = v.name("tree_pose")!!
            assertTrue("$sec s: $said", said.count { it.startsWith(v.lines.pose(name)) } <= 1)
            // The switch line ends before side 2's go.
            val go2 = sim.soundsAt().filter { it.second == "go" }.map { it.first }.getOrNull(1) ?: error("no second go")
            for (l in sim.said.filter { it.contains(v.lines.switchSides) || it.endsWith(v.lines.switchShort) }) {
                val text = l.substringAfter(" speak ")
                assertTrue("$sec s: '$text' ends after the go", ms(l) + v.lengthMs(text) + CueScheduler.GAP_MS <= go2)
            }
            assertTrue("$sec s: both sides logged", sim.state.phase is Phase.Done)
        }
    }

    @Test fun skippingTheSideSwitchRestCutsTheSwitchLineAndStartsSideTwoClean() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 20, perSide = true, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(21.7) // side 1 ended at 21 s; "Switch sides." is being said
        assertTrue(sim.saidText.contains("Switch sides."))
        val stops = sim.sink.stops
        sim.act { s, n -> Player.skipRest(s, n) }
        assertTrue("the switch line is cut", sim.sink.stops > stops)
        sim.runTo(50.0)
        assertNothingOverlaps(sim)
        assertEquals(1, sim.saidText.count { it == "Switch sides." || it == "Other side." })
        assertTrue(sim.state.phase is Phase.Done)
    }

    // ---------------------------------------------------------------- pause, resume, skip, +15 s

    @Test fun pauseInTheMiddleOfTheOpeningLineCutsItAndShiftsTheRestOfTheHold() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(2.0)
        assertEquals(listOf("Tree pose. Hold for 30 seconds."), sim.saidText)
        val stops = sim.sink.stops
        sim.act { s, n -> Player.pauseTimer(s, n) }
        assertTrue(sim.sink.stops > stops)
        sim.runTo(9.0)
        assertEquals("nothing said while paused", 1, sim.said.size)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(45.0)
        assertNothingOverlaps(sim)
        // Paused 7 s: halfway at 16 s (+7) and 10 s left at 21 s (+7) of the sim.
        assertEquals(1000 + 15_000L + 7_000, ms(sim.said.single { it.endsWith("speak Halfway.") }))
        assertEquals(1000 + 20_000L + 7_000, ms(sim.said.single { it.endsWith("speak 10 seconds left.") }))
        assertEquals(1, sim.saidText.count { it.startsWith("Tree pose") })
        assertEquals(3, ticks(sim, 30.0, 40.0).size)
    }

    @Test fun pauseWhileHalfwayIsSaidNeverRepeatsIt() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(16.3) // "Halfway." started at 16.0
        sim.act { s, n -> Player.pauseTimer(s, n) }
        sim.runTo(20.0)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(40.0)
        assertEquals(1, sim.saidText.count { it == "Halfway." })
        assertEquals(0, sim.lines.count { it.endsWith("sound halfway") })
    }

    @Test fun pauseInsideTheCountdownNeverReplaysTicksAlreadyHeard() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(19.5) // ticks at 18 and 19 heard; 20 still to come
        assertEquals(2, ticks(sim).size)
        sim.act { s, n -> Player.pauseTimer(s, n) }
        sim.runTo(25.0)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(30.0)
        assertEquals("three ticks in all", 3, ticks(sim).size)
        assertNothingOverlaps(sim)
    }

    @Test fun skippingAMoveMidLineCutsItAndSaysNothingMoreAboutIt() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val cobra = PlayerEntry(2, "cobra_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 0)
        val sim = start(tree, cobra, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(2.0)
        val stops = sim.sink.stops
        sim.act { s, n -> Player.skipExercise(s, n) }
        assertTrue(sim.sink.stops > stops)
        val at = sim.said.size
        sim.runTo(5.0)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(30.0)
        val after = sim.saidText.drop(at)
        assertTrue("nothing more about the tree pose: $after", after.none { it.contains("Tree") })
        assertTrue(after.first().startsWith("Cobra pose."))
        assertNothingOverlaps(sim)
    }

    @Test fun plusFifteenSecondsAfterHalfwayMovesTenLeftAndNeverRingsHalfwayAgain() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(18.0)
        sim.act { s, n -> Player.extendTimer(s, 15, n) }
        sim.runTo(55.0)
        assertEquals(1, sim.saidText.count { it == "Halfway." })
        // 45 s hold from 1 s: 10 s left at 36 s.
        assertEquals(1000 + 35_000L, ms(sim.said.single { it.endsWith("speak 10 seconds left.") }))
        assertEquals(3, ticks(sim).size)
        assertNothingOverlaps(sim)
    }

    // ---------------------------------------------------------------- voice speed 0.7x and 1.3x

    @Test fun slowestAndFastestVoiceNeverOverlapAToneInAnySession() {
        val rates = listOf(
            VoiceRules.yogaRate("en", VoiceRules.MIN_RATE), VoiceRules.yogaRate("en", VoiceRules.MAX_RATE),
            VoiceRules.yogaRate("hi", VoiceRules.MIN_RATE), VoiceRules.yogaRate("hi", VoiceRules.MAX_RATE),
        )
        for ((i, rate) in rates.withIndex()) for (detail in VoiceDetail.values()) for (sec in listOf(15, 20, 30, 60)) {
            val v = if (i < 2) en(rate) else hi(rate)
            val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = sec, perSide = sec == 30, restSec = 10)
            val w3 = PlayerEntry(2, "warrior_3_chair", WorkKind.HOLD, 1, holdSec = sec, restSec = 0)
            val sim = start(tree, w3, detail = detail, voice = v)
            sim.runTo(4.0 * sec + 30)
            sim.act { s, n -> Player.startTimer(s, n) }
            sim.runTo(5.0 * sec + 60)
            assertNothingOverlaps(sim)
            assertTrue("rate $rate $detail $sec: ${sim.saidText}", sim.saidText.isNotEmpty())
        }
    }

    @Test fun atTheSlowestSpeedTheOpeningFallsBackToTheNameBeforeTheFirstBreath() {
        val slow = VoiceRules.yogaRate("hi", VoiceRules.MIN_RATE)
        val tree = PlayerEntry(1, "warrior_3_chair", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val s = Player.startTimer(Player.start(src, listOf(tree), t0), t0)
        val open = PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = hi(slow)).first { it.id.startsWith("v:open") }
        // Either the line fits before the first breath at 5 s, or it is only the name.
        val v = hi(slow)
        val fits = PlayerCuePlan.OPEN_AT_MS + v.lengthMs(open.text!!) + CueScheduler.GAP_MS <= PlayerCuePlan.VOICE_BREATH_START_MS
        assertTrue("'${open.text}' (${v.lengthMs(open.text!!)} ms)", fits || open.text == v.lines.pose(hiNames.getValue("warrior_3_chair")))
    }

    @Test fun theSlowestHindiVoiceStillNamesALongPose() {
        val slow = VoiceRules.yogaRate("hi", VoiceRules.MIN_RATE)
        val tree = PlayerEntry(1, "warrior_3_chair", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = hi(slow))
        sim.runTo(70.0)
        assertTrue(sim.saidText.toString(), sim.saidText.any { it.startsWith("सहारे वाला वीरभद्रासन तीन") })
    }

    // ---------------------------------------------------------------- Hindi with unmeasured lengths

    @Test fun hindiLinesStartOnEstimatesAndFollowMeasurementsThatArriveMidSession() {
        val lengths = SpeechLengths().apply { voice = "com.google.android.tts|hi-in-x-hia-local"; rate = 0.9f }
        val v = HoldVoice(hindi, { hiNames[it] }, lengths::lengthMs)
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = v)
        sim.runTo(3.0)
        assertFalse(lengths.isMeasured(hindi.halfway))
        // The real voice is much slower than the estimate: 3x for every line, measured now.
        for (line in hindi.all() + listOf(hindi.release + " " + hindi.done)) lengths.put(line, SpeechEstimate.ms(line, 0.9f) * 3)
        val from = sim.said.size
        sim.runTo(70.0)
        // From now on the scheduler uses the measured lengths: no tone over any line said after the update.
        val sounds = sim.soundsAt()
        for (l in sim.said.drop(from)) {
            val text = l.substringAfter(" speak ")
            val end = ms(l) + lengths.lengthMs(text)
            val clash = sounds.firstOrNull { (at, _) -> at in ms(l) until end }
            assertNull("'$text' $l: $clash", clash)
        }
    }

    @Test fun estimatesForDevanagariAreNotWildlyShort() {
        // A Hindi line takes roughly as long as its English twin at the same rate (a too-short estimate
        // would plan a line into the next tone until it is measured).
        val pairs = listOf(
            HoldLines.English.holdFor(30) to hindi.holdFor(30),
            HoldLines.English.switchSides to hindi.switchSides,
            HoldLines.English.release + " " + HoldLines.English.done to hindi.release + " " + hindi.done,
            HoldLines.English.tenLeft to hindi.tenLeft,
        )
        for ((e, h) in pairs) {
            val ratio = SpeechEstimate.ms(h, 0.9f).toDouble() / SpeechEstimate.ms(e, 0.9f)
            assertTrue("'$h' vs '$e': $ratio", ratio in 0.6..2.5)
        }
    }

    // ---------------------------------------------------------------- the voice dies mid-session; a call mid-hold

    @Test fun voiceLostMidHoldFallsBackToTonesWithoutGaps() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = en())
        sim.runTo(10.0)
        assertTrue(sim.sink.spoken.isNotEmpty())
        val spokenBefore = sim.sink.spoken.size
        sim.sink.ready = false
        sim.runTo(70.0)
        assertEquals("nothing said once the voice is gone", spokenBefore, sim.sink.spoken.size)
        assertTrue("halfway is heard as its tone", sim.sink.sounds.contains("halfway"))
        assertTrue(sim.sink.sounds.count { it == "inhale" } >= 4)
        assertTrue(sim.sink.sounds.containsAll(listOf("tick", "finish")))
        assertEquals(3, ticks(sim, 55.0, 62.0).size)
    }

    @Test fun aCallMidHoldSilencesEverythingAndTheHoldCarriesOnAfter() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 40, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(5.0)
        val heard = sim.sink.sounds.size + sim.sink.spoken.size
        sim.port.inCall = true
        sim.runTo(25.0) // halfway at 21 s falls inside the call
        assertEquals("silent during the call", heard, sim.sink.sounds.size + sim.sink.spoken.size)
        assertTrue("haptics go on", sim.lines.any { ms(it) in 5000..25000 && it.contains(" haptic ") } || sim.sink.haptics.isNotEmpty())
        sim.port.inCall = false
        sim.runTo(50.0)
        // Halfway is not replayed late; 10 s left (31 s) and the countdown are heard again.
        assertEquals(0, sim.saidText.count { it == "Halfway." })
        assertTrue(sim.saidText.contains("10 seconds left."))
        assertEquals(3, ticks(sim, 37.0, 42.0).size)
        assertTrue(sim.sink.sounds.contains("finish"))
    }

    @Test fun aCallThatStartsMidLineCutsNothingElseAndAddsNoToneBurst() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, restSec = 0)
        val sim = start(tree, detail = VoiceDetail.GUIDED, voice = en())
        sim.runTo(1.5)
        sim.port.inCall = true
        sim.runTo(40.0)
        // During the call no inhale/exhale tone, no tick, no finish: only haptics.
        val audible = sim.lines.filter { (it.contains(" sound ") || it.contains(" speak ")) && ms(it) > 1500 }
        assertTrue(audible.toString(), audible.isEmpty())
        assertTrue(sim.sink.haptics.contains("TICK"))
    }

    // ---------------------------------------------------------------- what follows a hold

    @Test fun aHoldFollowedByAStrengthMoveSaysReleaseAndTheNextName() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 30)
        val squat = PlayerEntry(2, "back_squat", WorkKind.STRENGTH, 1, repsMin = 5, repsMax = 8, restSec = 0, weighted = true, startWeightKg = 40.0)
        val sim = start(tree, squat, detail = VoiceDetail.STANDARD, voice = en())
        sim.runTo(30.0)
        assertTrue(sim.saidText.toString(), sim.saidText.contains("And release. Next up: Back squat."))
        assertNothingOverlaps(sim)
    }

    @Test fun everyCaptionIsTheExactLineSaid() {
        val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 30, perSide = true, restSec = 10)
        val cobra = PlayerEntry(2, "cobra_pose", WorkKind.HOLD, 1, holdSec = 60, restSec = 0)
        val sim = start(tree, cobra, detail = VoiceDetail.GUIDED, voice = hi())
        sim.runTo(80.0)
        sim.act { s, n -> Player.startTimer(s, n) }
        sim.runTo(150.0)
        assertEquals(sim.sink.spoken, sim.captions.map { it.second })
        for ((len, text) in sim.captions) assertEquals(text, sim.voice!!.lengthMs(text), len)
    }

    // ---------------------------------------------------------------- the fallback chain

    @Test fun fallbackChainEveryCombination() {
        for (engineOk in listOf(true, false)) for (own in listOf(true, false)) for (english in listOf(true, false)) for (appEn in listOf(true, false)) {
            val m = VoiceMode.choose(engineOk, own, english, appEn)
            val want = when {
                !engineOk -> VoiceMode.TONES
                own -> VoiceMode.OWN
                !appEn && english -> VoiceMode.ENGLISH
                else -> VoiceMode.TONES
            }
            assertEquals("engine=$engineOk own=$own en=$english appEn=$appEn", want, m)
            // An English app never "falls back" to English.
            if (appEn) assertTrue(m != VoiceMode.ENGLISH)
        }
    }

    @Test fun ratesStayInsideTheEnginesSaneRangeForAnyStoredValue() {
        for (p in listOf(Int.MIN_VALUE, -5, 0, 69, 70, 100, 130, 131, 1000, Int.MAX_VALUE)) for (lang in listOf("en", "hi", "ta", "")) {
            val r = VoiceRules.yogaRate(lang, p)
            assertTrue("$lang $p → $r", r in 0.6f..1.3f)
        }
    }
}
