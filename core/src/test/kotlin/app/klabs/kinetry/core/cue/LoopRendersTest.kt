package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fix round 1: render failures back off (code review S1) and the loop cache keeps a byte budget (N2, N3). */
class LoopRendersTest {
    private var done = 0
    private val r = LoopRenders({ it.run() }, maxBytes = 1_000L) { done++ }

    @Test fun aRenderThatThrowsIsNeverTriedAgainAndTheBedGetsAir() {
        var tries = 0
        repeat(5) { r.render("4/6|REAL") { tries++; throw OutOfMemoryError("test") } }
        assertEquals(1, tries)
        assertTrue(r.failed("4/6|REAL"))
        assertNull(r.get("4/6|REAL"))
        assertEquals(1, done)
        // An Error from a decoder counts too, and the hold then plays Air (BedChoice with realFailed).
        r.render("5/5|REAL") { throw StackOverflowError() }
        assertTrue(r.failed("5/5|REAL"))
        val bed = BreathBed(BreathPace.DEFAULT, BreathStyle.REAL, zeroMs = 0, startMs = 5_000, stopMs = 60_000)
        assertEquals(BreathStyle.AIR, BedChoice().choose(bed, AudioRoute.HEADPHONES, realReady = false, realFailed = r.failed("4/6|REAL"), now = 0))
    }

    @Test fun aNullRenderIsNoLoopAndNotAFailure() {
        r.render("k") { null }
        assertFalse(r.failed("k"))
        assertNull(r.get("k"))
        r.render("k") { ShortArray(10) }
        assertEquals(10, r.get("k")!!.size)
    }

    @Test fun theCacheKeepsItsByteBudgetAndEvicts() {
        r.render("a") { ShortArray(300) }
        r.render("b") { ShortArray(300) }
        assertEquals(1_200L, 2L * 300 + 2L * 300)
        // 600 + 600 > 1 000: the older one goes.
        assertNull(r.get("a"))
        assertEquals(300, r.get("b")!!.size)
        r.render("c") { ShortArray(100) }
        assertTrue(r.bytes <= 1_000)
        r.evict { it == "b" }
        assertNull(r.get("b"))
        assertEquals(100, r.get("c")!!.size)
    }
}
