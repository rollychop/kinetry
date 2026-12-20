package app.klabs.kinetry.core.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CueArbiterTest {
    private val sag = CueKey.HIPS_SAG.cue
    private val chest = CueKey.CHEST_UP.cue
    private val good = CueKey.LOOKS_GOOD.cue

    /** Runs frames every 33 ms from [from] until [to] (exclusive) with [faults]; returns the outputs. */
    private fun CueArbiter.run(from: Long, to: Long, faults: List<Cue>): List<Pair<Long, CueOutput>> {
        val out = mutableListOf<Pair<Long, CueOutput>>()
        var t = from
        while (t < to) { out += t to update(t, faults); t += 33 }
        return out
    }

    @Test
    fun cleanShowsLooksGoodSilently() {
        val a = CueArbiter()
        val o = a.update(0, emptyList())
        assertEquals(good, o.cue)
        assertNull(o.spoken)
    }

    @Test
    fun faultMustPersist400ms() {
        val a = CueArbiter()
        val out = a.run(0, 1000, listOf(sag))
        val firstShown = out.first { it.second.cue == sag }.first
        assertTrue(firstShown in 400..433, "shown at $firstShown")
        assertEquals(sag, out.first { it.second.cue == sag }.second.spoken)
        // Only spoken once.
        assertEquals(1, out.count { it.second.spoken != null })
    }

    @Test
    fun flickeringFaultNeverShows() {
        val a = CueArbiter()
        var t = 0L
        repeat(5) {
            // Never the fault; "Looks good" gives way to nothing while the fault is pending.
            a.run(t, t + 330, listOf(sag)).forEach { assertTrue(it.second.cue == null || it.second.cue == good); assertNull(it.second.spoken) }
            t += 330
            assertEquals(good, a.update(t, emptyList()).cue)
            t += 33
        }
    }

    @Test
    fun cueStaysAtLeast1500ms() {
        val a = CueArbiter()
        val shown = a.run(0, 1000, listOf(sag)).first { it.second.cue == sag }.first
        // Fault clears right away, but the cue stays for 1.5 s from when it appeared.
        val after = a.run(1000, 3000, emptyList())
        val backToGood = after.first { it.second.cue == good }.first
        assertTrue(backToGood >= shown + 1500 && backToGood < shown + 1500 + 34, "good at $backToGood, shown $shown")
        assertEquals(good, after.first { it.second.cue == good }.second.spoken)
    }

    @Test
    fun safetyBeatsAlignmentWhenBothEligible() {
        val a = CueArbiter()
        val out = a.run(0, 800, listOf(chest, sag))
        assertEquals(sag, out.last().second.cue)
    }

    @Test
    fun higherPriorityWaitsForMinimumDisplay() {
        val a = CueArbiter()
        a.run(0, 500, listOf(chest)) // chest shows at ~400
        assertEquals(chest, a.current)
        val out = a.run(500, 2500, listOf(chest, sag))
        val switch = out.first { it.second.cue == sag }.first
        assertTrue(switch >= 396 + 1500, "switched at $switch")
    }

    @Test
    fun sameOrHigherPriorityCurrentIsKept() {
        val a = CueArbiter()
        a.run(0, 500, listOf(sag))
        val out = a.run(500, 4000, listOf(sag, chest))
        assertTrue(out.all { it.second.cue == sag })
    }

    @Test
    fun oneShotShowsImmediately() {
        val a = CueArbiter()
        a.update(0, emptyList())
        val o = a.update(2000, emptyList(), listOf(CueKey.GO_LOWER.cue))
        assertEquals(CueKey.GO_LOWER.cue, o.cue)
        assertEquals(CueKey.GO_LOWER.cue, o.spoken)
    }

    @Test
    fun oneShotWaitsBehindCurrentAndExpires() {
        val a = CueArbiter()
        a.run(0, 500, listOf(sag))
        // Raised while "sag" is pinned; shown once sag's 1.5 s is over (it is still eligible).
        a.update(600, listOf(sag), listOf(CueKey.GO_LOWER.cue))
        val out = a.run(633, 2500, emptyList())
        assertTrue(out.any { it.second.cue == CueKey.GO_LOWER.cue })
        // A one-shot raised and left unshown for longer than its lifetime is dropped.
        val b = CueArbiter(oneShotTtlMs = 1000)
        b.run(0, 500, listOf(sag))
        b.update(500, listOf(sag), listOf(CueKey.GO_LOWER.cue))
        b.run(533, 1600, listOf(sag))
        val later = b.run(1600, 3000, emptyList())
        assertTrue(later.none { it.second.cue == CueKey.GO_LOWER.cue })
    }

    @Test
    fun voiceIsNotRepeatedWithinWindow() {
        val a = CueArbiter(voiceRepeatMs = 4000)
        val first = a.run(0, 2000, listOf(sag))
        a.run(2000, 3800, emptyList())
        val second = a.run(3800, 5000, listOf(sag))
        assertNotNull(first.firstNotNullOfOrNull { it.second.spoken })
        assertTrue(second.any { it.second.cue == sag })
        assertTrue(second.none { it.second.spoken == sag }, "sag spoken again too soon")
    }

    @Test
    fun countsShownCues() {
        val a = CueArbiter()
        a.run(0, 2000, listOf(sag))
        a.run(2000, 4000, emptyList())
        a.run(4000, 6000, listOf(sag))
        assertEquals(2, a.shownCounts[sag.key])
        a.reset()
        assertNull(a.current)
        assertTrue(a.shownCounts.isEmpty())
    }
}
