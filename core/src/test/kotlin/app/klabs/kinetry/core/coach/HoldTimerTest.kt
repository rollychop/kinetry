package app.klabs.kinetry.core.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HoldTimerTest {
    private fun HoldTimer.run(from: Long, to: Long, inPose: Boolean): Long {
        var t = from
        while (t < to) { update(t, inPose); t += 33 }
        return t
    }

    @Test
    fun countsContinuousHoldIncludingStartDelay() {
        val h = HoldTimer()
        h.run(0, 3000, true)
        assertTrue(h.heldMs in 2900..3000, "held ${h.heldMs}")
        assertEquals(HoldPhase.HOLDING, h.phase)
        assertEquals(2, h.heldSeconds)
    }

    @Test
    fun briefPoseBelowStartDelayCountsNothing() {
        val h = HoldTimer()
        h.run(0, 400, true)
        h.run(400, 2000, false)
        assertEquals(0, h.heldMs)
        assertEquals(HoldPhase.WAITING, h.phase)
    }

    @Test
    fun wobbleWithinGraceIsKept() {
        val h = HoldTimer(graceMs = 500)
        var t = h.run(0, 2000, true)
        t = h.run(t, t + 300, false)
        assertEquals(HoldPhase.GRACE, h.phase)
        h.run(t, 4000, true)
        assertTrue(h.heldMs in 3900..4000, "held ${h.heldMs}")
    }

    @Test
    fun longBreakPausesAndDropsGraceTime() {
        val h = HoldTimer(startDelayMs = 500, graceMs = 500)
        h.run(0, 2000, true)
        h.run(1998, 4000, false)
        assertEquals(HoldPhase.PAUSED, h.phase)
        val afterBreak = h.heldMs
        assertTrue(afterBreak in 1900..2000, "held $afterBreak")
        h.run(4000, 6000, true)
        assertTrue(h.heldMs - afterBreak in 1900..2000)
        assertTrue(h.totalMs >= 5900)
    }

    @Test
    fun resetStartsOver() {
        val h = HoldTimer()
        h.run(0, 2000, true)
        h.reset()
        assertEquals(0, h.heldMs)
        assertEquals(HoldPhase.WAITING, h.phase)
    }
}
