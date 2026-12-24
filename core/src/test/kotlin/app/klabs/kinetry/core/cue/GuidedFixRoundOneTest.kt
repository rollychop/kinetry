package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerSource
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Guided mode G-A, fix round 1: the review's recheck asks (code review F1, F2, F4; UI critique S1, S2). */
class GuidedFixRoundOneTest {
    private val t0 = 1_766_000_000_000L
    private val src = PlayerSource("Morning flow")

    private fun pose(key: Int, sec: Int = 45, rest: Int = 0) =
        PlayerEntry(key, "warrior_$key", WorkKind.HOLD, sets = 1, holdSec = sec, restSec = rest, breathe = true)

    private fun pushUps(key: Int = 9, sets: Int = 2, rest: Int = 30) = PlayerEntry(
        key, "push_up", WorkKind.STRENGTH, sets = sets, repsMin = 10, repsMax = 10, restSec = rest, startReps = 10,
    )

    private fun strings(dir: String, keys: List<String>): List<String> {
        val f = File(System.getProperty("kinetry.res"), "$dir/strings.xml").readText()
        return keys.map { k ->
            Regex("""<string name="$k"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(f)!!.groupValues[1]
                .replace("\\'", "'").replace("\\\"", "\"")
        }
    }

    private val english = HoldVoice(HoldLines.English, name = { "Warrior two" }, guide = GuideLines.English)
    private val hindi by lazy {
        HoldVoice(
            HoldLines.of(strings("values-hi", HoldLines.KEYS)), name = { "वीरभद्रासन दो" },
            guide = GuideLines.of(strings("values-hi", GuideLines.KEYS)),
        )
    }

    /** The states the player passes through by the clock (100 ms ticks) from [s0], until Done or [until]. */
    private fun readies(s0: PlayerState, until: Long): List<PlayerState> {
        val out = ArrayList<PlayerState>()
        var s = s0
        var now = s.startedAt
        var last = -1 to -1
        while (now < until && s.phase != Phase.Done) {
            if (s.phase == Phase.Ready && (s.cursor to s.sets.size) != last) {
                out += s
                last = s.cursor to s.sets.size
            }
            now += 100
            s = Player.tick(s, now)
        }
        return out
    }

    /** No two planned lines overlap (with the scheduler's gap), and none reaches into a 3-2-1. */
    private fun assertClean(what: String, plan: List<PlannedCue>) {
        val lines = plan.filter { it.text != null }.sortedBy { it.atMs }
        for ((a, b) in lines.zipWithNext()) {
            assertTrue("$what: \"${a.text}\" (${a.atMs}+${a.spanMs}) runs into \"${b.text}\" (${b.atMs})", a.atMs + a.spanMs + CueScheduler.GAP_MS <= b.atMs)
        }
        val bursts = plan.mapNotNull { c -> c.burstStartMs?.let { it to (c.burstEndMs ?: it) } }
        for (l in lines) for ((bs, be) in bursts) {
            assertTrue("$what: \"${l.text}\" enters the 3-2-1 at $bs", l.atMs + l.spanMs + CueScheduler.GAP_MS <= bs || l.atMs >= be)
        }
    }

    // ---- F1: one owner of the transition line ----

    @Test fun autoLeadInsAfterAHoldNeverOverlapAndNameTheNextMoveOnce() {
        for ((lang, voice) in listOf("EN" to english, "HI" to hindi)) {
            val s0 = Player.start(src, (1..4).map { pose(it) }, t0, advance = SetAdvance.AUTO)
            val rs = readies(s0, t0 + 10 * 60_000L)
            assertEquals("$lang: four lead-ins", 4, rs.size)
            for (s in rs) {
                val since = s.guide!!.since!!
                val plan = PlayerCuePlan.plan(s, since, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions())
                assertClean("$lang pose ${s.cursor + 1}", plan)
                val named = plan.count { it.text?.contains(voice.name("x")!!) == true }
                assertEquals("$lang pose ${s.cursor + 1}: the next move is said once: ${plan.mapNotNull { it.text }}", 1, named)
            }
        }
    }

    @Test fun askFlowLinesNeverOverlapBeforeOrAfterDone() {
        for ((lang, voice) in listOf("EN" to english, "HI" to hindi)) {
            var s = Player.start(src, (1..3).map { pose(it) }, t0, advance = SetAdvance.ASK)
            var now = t0
            repeat(3) { k ->
                assertEquals(Phase.Ready, s.phase)
                val since = s.guide!!.since!!
                assertClean("$lang ask ${k + 1} waiting", PlayerCuePlan.plan(s, since, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions()))
                now = maxOf(now, since) + 20_000
                s = Player.done(s, now)
                assertClean("$lang ask ${k + 1} lead-in", PlayerCuePlan.plan(s, now, VoiceDetail.GUIDED, voice = voice, guide = GuideOptions()))
                // Run the lead-in and the hold.
                val end = s.readyAt!! + 45_000 + 200
                while (now < end) { now += 100; s = Player.tick(s, now) }
            }
            assertEquals(Phase.Done, s.phase)
        }
    }

    @Test fun aRepSetLeadInAndTheRestAfterItStayClear() {
        for ((lang, voice) in listOf("EN" to english, "HI" to hindi)) {
            val s = Player.start(src, listOf(pushUps(), pose(2)), t0, advance = SetAdvance.AUTO)
            val v = HoldVoice(voice.lines, name = { if (it == "push_up") "Push-ups" else voice.name(it) }, guide = voice.guide)
            assertClean("$lang first rep set", PlayerCuePlan.plan(s, t0, VoiceDetail.GUIDED, voice = v, guide = GuideOptions()))
            val logged = Player.done(s, s.readyAt!! + 40_000)
            val p = logged.phase as Phase.Resting
            assertClean("$lang rest", PlayerCuePlan.plan(logged, p.startedAt, VoiceDetail.GUIDED, voice = v, guide = GuideOptions()))
        }
    }

    // ---- F4: a Manual workout sounds as before G-A at every level ----

    @Test fun manualWorkoutsPlanExactlyWhatTheyPlannedBeforeTheGuide() {
        val plain = HoldVoice(HoldLines.English, name = { "Warrior two" })
        val w = listOf(pushUps(sets = 1, rest = 60), pose(2, rest = 0), pose(3, rest = 20), pose(4))
        val states = ArrayList<Pair<String, PlayerState>>()
        var s = Player.start(src, w, t0)
        states += "fresh Ready" to s
        s = Player.logSet(s, t0 + 30_000)
        states += "rest after a rep set" to s
        s = Player.skipRest(s, t0 + 40_000)
        s = Player.startTimer(s, t0 + 41_000)
        states += "running hold" to s
        s = Player.tick(s, t0 + 41_000 + 45_000)
        states += "Ready after a hold" to s
        s = Player.startTimer(s, t0 + 90_000)
        s = Player.tick(s, t0 + 90_000 + 45_000)
        states += "rest after a hold" to s
        s = Player.tick(s, t0 + 90_000 + 45_000 + 20_000)
        s = Player.startTimer(s, t0 + 160_000)
        s = Player.tick(s, t0 + 160_000 + 45_000)
        assertEquals(Phase.Done, s.phase)
        states += "Done after a hold" to s
        for (d in VoiceDetail.entries) for ((what, st) in states) {
            val at = when (val p = st.phase) {
                is Phase.Resting -> p.startedAt
                Phase.Done -> st.endedAt!!
                else -> st.startedAt
            }
            val before = PlayerCuePlan.plan(st, at, d, voice = plain)
            val now = PlayerCuePlan.plan(st, at, d, voice = english, guide = GuideOptions())
            assertEquals("$d, $what", before, now)
        }
    }

    // ---- F2: the mixer never clicks ----

    private val rate = 48_000
    private fun sine(hz: Double, phase: Double = 0.0) = ShortArray(rate) { (20_000 * sin(2 * PI * hz * it / rate + phase)).toInt().toShort() }

    /** Runs [chunks] chunks of the mixer, each from [step] (cycle, key, want), and returns every sample. */
    private fun run(m: BedMixer, chunks: Int, step: (Int) -> Triple<ShortArray?, String?, Long>, closing: (Int) -> Boolean = { false }): ShortArray {
        val n = rate / 50
        val out = ShortArray(chunks * n)
        val buf = ShortArray(n)
        for (c in 0 until chunks) {
            val (cy, key, want) = step(c)
            m.mix(buf, cy, key, want, ducked = c % 7 == 3, volume = 1.0, closing = closing(c))
            buf.copyInto(out, c * n)
        }
        return out
    }

    private fun maxStep(x: ShortArray): Int = (1 until x.size).maxOf { abs(x[it] - x[it - 1]) }

    @Test fun theMixerFadesOnStopPauseJumpBedChangeAndClose() {
        val a = sine(440.0)
        val b = sine(660.0, 1.3)
        val body = maxOf(maxStep(a), maxStep(b))
        val n = rate / 50
        val cases = mapOf<String, (Int) -> Triple<ShortArray?, String?, Long>>(
            "stop or pause" to { c -> if (c < 10) Triple(a, "a", c * n.toLong()) else Triple(null, null, 0L) },
            "jump" to { c -> Triple(a, "a", if (c < 10) c * n.toLong() else c * n.toLong() + rate / 2) },
            "bed change" to { c -> if (c < 10) Triple(a, "a", c * n.toLong()) else Triple(b, "b", c * n.toLong()) },
        )
        for ((what, step) in cases) {
            val x = run(BedMixer(rate), 30, step)
            assertTrue("$what: largest step ${maxStep(x)} vs the sound's own $body", maxStep(x) <= body * 1.1)
        }
        val closed = run(BedMixer(rate), 20, { c -> Triple(a, "a", c * n.toLong()) }, closing = { it >= 10 })
        assertTrue("close: ${maxStep(closed)} vs $body", maxStep(closed) <= body * 1.1)
        assertTrue("silent after the close's fade", closed.copyOfRange(12 * n, 20 * n).all { it.toInt() == 0 })
        // A stop fades over the full 30 ms, not one chunk: still audible 25 ms in, silent by 31 ms.
        val m = BedMixer(rate)
        run(m, 10, { c -> Triple(a, "a", c * n.toLong()) })
        val tail = run(m, 3, { Triple(null, null, 0L) })
        assertTrue(tail.copyOfRange(rate * 24 / 1000, rate * 26 / 1000).any { it.toInt() != 0 })
        assertTrue(tail.copyOfRange(rate * 31 / 1000, tail.size).all { it.toInt() == 0 })
        assertTrue(!m.audible)
    }

    // ---- S1 / S2: Air + tone's level and the render budget ----

    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test fun airPlusToneHasItsToneAtLeast8dBUnderTheNoise() {
        for (pace in BreathPace.PRESETS) {
            val noise = BreathSynth.raw(pace, BreathStyle.AIR_TONE, 48_000, tone = false)
            val tone = BreathSynth.raw(pace, BreathStyle.AIR_TONE, 48_000, noise = false)
            val db = 20 * log10(rms(tone) / rms(noise))
            assertTrue("${pace.label()}: tone ${"%.1f".format(db)} dB re the noise", db <= -8.0)
        }
    }

    // ---- Tester notes and minors ----

    @Test fun theFinishSheetListsHandsFreeSetsInOrderAfterDeleteAndUndo() {
        var s = Player.start(src, listOf(pushUps(sets = 3, rest = 0)), t0, advance = SetAdvance.AUTO)
        var now = s.readyAt!!
        repeat(3) { now += 30_000; s = Player.done(s, now) }
        assertEquals(3, s.guidedSets().size)
        val second = s.sets.first { it.setIndex == 1 }
        s = Player.restoreSet(Player.deleteSet(s, second.id), second)
        assertEquals("set 2 sits at the end of the list", second.id, s.sets.last().id)
        assertEquals(listOf(0, 1, 2), s.guidedSets().map { it.setIndex })
    }

    @Test fun switchingAutoToAskDuringALeadInDropsThePendingStart() {
        val s = Player.start(src, listOf(pose(1), pose(2)), t0, advance = SetAdvance.AUTO)
        val ask = Player.withAdvance(s, SetAdvance.ASK)
        assertEquals(null, ask.readyAt)
        assertEquals(Phase.Ready, readies(ask, t0 + 5 * 60_000L).last().phase)
    }

    @Test fun minusFifteenToZeroOnARestBeforeAHoldInAutoGivesALeadIn() {
        var s = Player.start(src, listOf(pose(1, rest = 10), pose(2)), t0, advance = SetAdvance.AUTO)
        var now = t0
        while (s.phase !is Phase.Resting) { now += 100; s = Player.tick(s, now) }
        val cut = Player.adjustRest(s, -15, now + 1_000)
        assertEquals(Phase.Ready, cut.phase)
        assertEquals(now + 1_000 + Player.LEAD_IN_MS, cut.readyAt)
    }
}
