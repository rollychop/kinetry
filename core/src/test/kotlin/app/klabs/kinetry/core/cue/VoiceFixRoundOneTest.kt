package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fix round 1 of the M-V reviews: long holds said in minutes, the Hindi "next" line, the measurer's queue
 * (quiet windows, errors, watchdog, batches), the bounded length cache, the coach's rate, and the session's
 * lines measured in the order they are needed.
 */
class VoiceFixRoundOneTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Yoga")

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
    private val names = mapOf("tree_pose" to "Tree pose", "cobra_pose" to "Cobra pose", "back_squat" to "Back squat")
    private val hiNames = mapOf("tree_pose" to "वृक्षासन", "cobra_pose" to "भुजंगासन", "back_squat" to "बारबेल स्क्वाट")
    private val poses = setOf("tree_pose", "cobra_pose")

    private fun en() = HoldVoice(HoldLines.English, { names[it] }, { SpeechEstimate.ms(it, 0.95f) }, { it in poses })
    private fun hi() = HoldVoice(hindi, { hiNames[it] }, { SpeechEstimate.ms(it, 0.9f) }, { it in poses })

    // ---------------------------------------------------------------- long holds

    @Test fun holdLengthsAreSaidNaturally() {
        val e = HoldLines.English
        assertEquals("Hold for 30 seconds.", e.holdFor(30))
        assertEquals("Hold for 1 second.", e.holdFor(1))
        assertEquals("Hold for 1 minute.", e.holdFor(60))
        assertEquals("Hold for 1 minute 30 seconds.", e.holdFor(90))
        assertEquals("Hold for 1 minute 1 second.", e.holdFor(61))
        assertEquals("Hold for 2 minutes.", e.holdFor(120))
        assertEquals("Hold for 5 minutes.", e.holdFor(300))
        assertEquals("Hold for 2 minutes 15 seconds.", e.holdFor(135))
        assertEquals("5 मिनट इसी स्थिति में रहें।", hindi.holdFor(300))
        assertEquals("1 मिनट 30 सेकंड इसी स्थिति में रहें।", hindi.holdFor(90))
        assertEquals("45 सेकंड इसी स्थिति में रहें।", hindi.holdFor(45))
    }

    @Test fun aFiveMinuteHoldOpensInMinutes() {
        for (v in listOf(en(), hi())) {
            val tree = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 300, restSec = 0)
            val s = Player.startTimer(Player.start(src, listOf(tree), t0), t0)
            val open = PlayerCuePlan.plan(s, t0, VoiceDetail.STANDARD, voice = v).first { it.id.startsWith("v:open") }
            assertEquals(v.lines.pose(v.name("tree_pose")!!) + " " + v.lines.holdFor(300), open.text)
            assertTrue(open.text!!.contains("5 minutes") || open.text!!.contains("5 मिनट"))
        }
    }

    // ---------------------------------------------------------------- the next move's line

    private fun releaseLine(v: HoldVoice, next: String, nextKind: WorkKind): String {
        val hold = PlayerEntry(1, "tree_pose", WorkKind.HOLD, 1, holdSec = 10, restSec = 20)
        val after = PlayerEntry(2, next, nextKind, 1, holdSec = if (nextKind == WorkKind.HOLD) 10 else null, repsMin = 5, repsMax = 8, restSec = 0)
        var s = Player.startTimer(Player.start(src, listOf(hold, after), t0), t0)
        s = Player.tick(s, t0 + 10_000)
        return PlayerCuePlan.plan(s, t0 + 10_000, VoiceDetail.STANDARD, voice = v).first { it.id.startsWith("v:release") }.text!!
    }

    @Test fun hindiSaysAsanaOnlyForAYogaPose() {
        assertEquals("धीरे-धीरे वापस आएँ। अगला आसन: भुजंगासन।", releaseLine(hi(), "cobra_pose", WorkKind.HOLD))
        assertEquals("धीरे-धीरे वापस आएँ। अगला: बारबेल स्क्वाट।", releaseLine(hi(), "back_squat", WorkKind.STRENGTH))
        assertEquals("And release. Next up: Cobra pose.", releaseLine(en(), "cobra_pose", WorkKind.HOLD))
        assertEquals("And release. Next up: Back squat.", releaseLine(en(), "back_squat", WorkKind.STRENGTH))
    }

    // ---------------------------------------------------------------- session lines (measured first, said as measured)

    @Test fun sessionLinesPutTheComingHoldFirstAndMatchWhatIsSaid() {
        val v = en()
        val entries = listOf(
            PlayerEntry(1, "cobra_pose", WorkKind.HOLD, 1, holdSec = 20, restSec = 10),
            PlayerEntry(2, "back_squat", WorkKind.STRENGTH, 3, repsMin = 5, repsMax = 8, restSec = 60),
            PlayerEntry(3, "tree_pose", WorkKind.HOLD, 1, holdSec = null, restSec = 0),
        )
        val fromStart = v.sessionLines(entries, 0)
        assertEquals("Cobra pose. Hold for 20 seconds.", fromStart.first())
        assertTrue(fromStart.indexOf("And release. Next up: Back squat.") < fromStart.indexOf("Tree pose. Hold for 30 seconds."))
        // From the third move: tree pose first, then the earlier cobra pose.
        val later = v.sessionLines(entries, 2)
        assertEquals("Tree pose. Hold for 30 seconds.", later.first())
        assertTrue(later.indexOf("Tree pose") < later.indexOf("Cobra pose. Hold for 20 seconds."))
        assertTrue("And release. Well done. Today's practice is complete." in later)
        assertEquals(later.size, later.toSet().size)
        // The opening said for a hold with no length (holdSec null) is the measured one (review L7).
        val s = Player.startTimer(Player.start(src, listOf(entries[2]), t0), t0)
        val open = PlayerCuePlan.plan(s, t0, VoiceDetail.STANDARD, voice = v).first { it.id.startsWith("v:open") }
        assertTrue(open.text in fromStart)
        // A session without holds measures nothing.
        assertTrue(v.sessionLines(listOf(entries[1])).isEmpty())
    }

    // ---------------------------------------------------------------- the measurer's queue (M1, M2, L3)

    @Test fun measureQueueWaitsForQuietAndGoesOneAtATime() {
        val q = MeasureQueue()
        q.set(listOf("a", "b", "c"))
        assertNull("a line is due: wait", q.next(0, quiet = false))
        assertEquals("a", q.next(10, quiet = true))
        assertNull("one at a time", q.next(20, quiet = true))
        assertTrue(q.finished("a"))
        assertFalse("a late callback is ignored", q.finished("a"))
        assertEquals("b", q.next(30, quiet = true))
    }

    @Test fun anErrorOrASilentEngineNeverStallsTheQueue() {
        val q = MeasureQueue(watchdogMs = 5_000)
        q.set(listOf("a", "b", "c"))
        assertEquals("a", q.next(0, true))
        // The engine refused the render (ERROR): finished, and the next goes.
        assertTrue(q.finished("a"))
        assertEquals("b", q.next(1, true))
        // The engine never calls back: the watchdog gives up on it after 5 s.
        assertFalse(q.timedOut(4_999))
        assertTrue(q.timedOut(5_001))
        assertFalse("only once", q.timedOut(9_000))
        assertFalse("a callback after the watchdog is ignored", q.finished("b"))
        assertEquals("c", q.next(9_001, true))
        assertTrue(q.finished("c"))
        assertTrue(q.idle)
    }

    @Test fun measureQueueReplacesWaitingLinesAndKeepsTheCurrentOne() {
        val q = MeasureQueue(maxLines = 3)
        q.set(listOf("a", "b", "c", "d"))
        assertEquals(3, q.waiting)
        assertEquals("a", q.next(0, true))
        q.set(listOf("a", "x", "x", "y"))
        assertEquals("a", q.current)
        assertEquals(2, q.waiting)
    }

    @Test fun aBatchIsReportedEveryFewLinesAndWhenTheQueueRunsDry() {
        val q = MeasureQueue()
        q.set((1..10).map { "l$it" })
        var batches = 0
        for (i in 1..10) {
            val t = q.next(i.toLong(), true)!!
            q.finished(t)
            if (q.takeBatch()) batches++
        }
        assertEquals(2, batches) // after 8, and when the last 2 finished
        assertFalse(q.takeBatch())
    }

    @Test fun schedulerIsQuietOnlyWithNoLineSaidOrDue() {
        val sink = FakeSink()
        val sch = CueScheduler(sink, FocusPolicy(FakePort()))
        sch.replan(listOf(PlannedCue("l", 10_000, CueLevel.P2, text = "Halfway.", spanMs = 1_000)), 0)
        assertTrue(sch.speechQuiet(0, 3_000))
        assertFalse(sch.speechQuiet(7_500, 3_000))
        sch.tick(10_000)
        assertFalse("while it is said", sch.speechQuiet(10_100, 3_000))
        sch.speechEnded()
        assertTrue(sch.speechQuiet(10_100, 3_000))
        // Tones don't count: only speech shares the engine's thread.
        sch.replan(listOf(PlannedCue("t", 12_000, sound = CueSound.TICK)), 11_000)
        assertTrue(sch.speechQuiet(11_000, 3_000))
    }

    // ---------------------------------------------------------------- the cache (L2, L4)

    @Test fun lengthsAreKeyedOnTheRenderedVoiceAndRateAndTheCacheIsBounded() {
        val l = SpeechLengths()
        l.voice = "g|en-in-x"
        l.rate = 0.95f
        // Rendered at 0.95, but the speed changed to 1.0 before it came back: kept for 0.95.
        l.rate = 1f
        l.put("Halfway.", 800, voice = "g|en-in-x", rate = 0.95f)
        assertFalse(l.isMeasured("Halfway."))
        l.rate = 0.95f
        assertTrue(l.isMeasured("Halfway."))
        for (i in 1..700) l.put("line $i", 500)
        val saved = l.save()
        assertEquals(SpeechLengths.MAX_SAVED, saved.lines().size)
        assertTrue("the newest are kept", saved.contains("line 700\t"))
        assertFalse(saved.contains("Halfway.\t"))
        // Loading an old cache keeps this session's lines as the newest.
        val m = SpeechLengths().apply { voice = "v"; rate = 1f }
        m.put("new", 900)
        m.load("v|1.00|old\t700\nv|1.00|new\t100")
        assertEquals(900 + SpeechEstimate.LATENCY_MS, m.lengthMs("new"))
        assertTrue(m.save(1).startsWith("v|1.00|new\t900"))
    }

    // ---------------------------------------------------------------- rates (M3, L1)

    @Test fun coachedHoldsUseTheYogaRateAndCountsKeepUp() {
        assertEquals(0.95f, VoiceRules.coachRate(hold = true, spokenLanguage = "en", userPercent = 100), 1e-4f)
        assertEquals(0.9f, VoiceRules.coachRate(hold = true, spokenLanguage = "hi", userPercent = 100), 1e-4f)
        assertEquals(1.05f, VoiceRules.coachRate(hold = false, spokenLanguage = "hi", userPercent = 100), 1e-4f)
        assertEquals(1.05f * 1.3f, VoiceRules.coachRate(hold = false, spokenLanguage = "en", userPercent = 200), 1e-4f)
        // A Hindi session speaking English (fallback) uses the English rate.
        assertEquals(0.95f * 0.8f, VoiceRules.coachRate(hold = true, spokenLanguage = "en", userPercent = 80), 1e-4f)
    }
}
