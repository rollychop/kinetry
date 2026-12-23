package app.klabs.kinetry.ui.player

import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.ui.camera.coachLevel
import org.junit.Assert.assertEquals
import org.junit.Test

/** M-S: the numeral flips with the tick (review #11), and camera SAFETY lines are never dropped behind a count. */
class RedrawTimingTest {
    @Test fun theRedrawLandsOnTheWholeSecond() {
        val due = 30_000L
        assertEquals(100L, nextRedrawMs(due, 26_500))
        // 60 ms before the numeral changes (and the tick plays): wait exactly that long, not 100.
        assertEquals(60L, nextRedrawMs(due, 26_940))
        assertEquals(1L, nextRedrawMs(due, 26_999))
        assertEquals(100L, nextRedrawMs(due, 27_000))
        assertEquals(100L, nextRedrawMs(null, 1_234))
    }

    @Test fun safetyCuesAreStructural() {
        assertEquals(CueLevel.P1, coachLevel(CuePriority.SAFETY))
        assertEquals(CueLevel.P2, coachLevel(CuePriority.ALIGNMENT))
        assertEquals(CueLevel.P2, coachLevel(CuePriority.DEPTH))
        assertEquals(CueLevel.P3, coachLevel(CuePriority.INFO))
    }
}
