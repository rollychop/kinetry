package app.klabs.kinetry.core.cue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audio focus and calls (critique R9), with a fake AudioManager. */
class FocusPolicyTest {
    @Test fun nothingIsAudibleDuringACallAndNoFocusIsAsked() {
        val port = FakePort(inCall = true)
        val f = FocusPolicy(port)
        assertFalse(f.allow(AudioUse.MIXED, 0, 100))
        assertFalse(f.allow(AudioUse.BURST, 0, 100))
        assertFalse(f.allow(AudioUse.SPEECH, 0, 100))
        assertEquals(0, port.requests)
    }

    @Test fun refusedFocusMeansSilence() {
        val port = FakePort(grant = false)
        val f = FocusPolicy(port)
        assertFalse(f.allow(AudioUse.SPEECH, 0, 800))
        assertFalse(f.allow(AudioUse.BURST, 0, 800))
        assertFalse(f.holding)
    }

    @Test fun mixedSoundsNeverTouchFocus() {
        val port = FakePort()
        val f = FocusPolicy(port)
        repeat(10) { assertTrue(f.allow(AudioUse.MIXED, it * 5_000L, it * 5_000L + 1_500)) }
        assertEquals(0, port.requests)
        assertEquals(0, port.abandons)
    }

    @Test fun aBurstTakesFocusOnceAndHoldsItWithHysteresis() {
        val port = FakePort()
        val f = FocusPolicy(port)
        // 3-2-1-go: one request for the whole burst.
        assertTrue(f.allow(AudioUse.BURST, 0, 3_380))
        assertTrue(f.allow(AudioUse.BURST, 1_000, 3_380))
        assertTrue(f.allow(AudioUse.BURST, 2_000, 3_380))
        assertTrue(f.allow(AudioUse.BURST, 3_000, 3_380))
        assertEquals(1, port.requests)
        f.tick(3_380 + 2_000, null)
        assertTrue("held for the hysteresis after the burst", f.holding)
        f.tick(3_380 + FocusPolicy.HYSTERESIS_MS, null)
        assertFalse(f.holding)
        assertEquals(1, port.abandons)
    }

    @Test fun focusStaysWhileTheNextFocusedCueIsNear() {
        val port = FakePort()
        val f = FocusPolicy(port)
        f.allow(AudioUse.SPEECH, 0, 1_000)
        f.tick(4_000, nextFocusedAt = 6_500)
        assertTrue(f.holding)
        f.tick(4_000, nextFocusedAt = 7_500)
        assertFalse(f.holding)
        assertEquals(1, port.requests)
    }

    @Test fun aCallThatStartsWhileHoldingGivesFocusBack() {
        val port = FakePort()
        val f = FocusPolicy(port)
        f.allow(AudioUse.BURST, 0, 500)
        port.inCall = true
        f.tick(100, null)
        assertFalse(f.holding)
        assertFalse(port.held)
    }

    @Test fun quietOnSilentIsSilence() {
        val f = FocusPolicy(FakePort(quiet = true))
        assertFalse(f.allow(AudioUse.MIXED, 0, 100))
    }

    @Test fun lostFocusIsAskedForAgain() {
        val port = FakePort()
        val f = FocusPolicy(port)
        f.allow(AudioUse.SPEECH, 0, 500)
        f.lost()
        f.allow(AudioUse.SPEECH, 1_000, 1_500)
        assertEquals(2, port.requests)
    }

    @Test fun aTransientLossIsAbandonedOnReleaseAndOnTheNextTick() {
        val port = FakePort()
        val f = FocusPolicy(port)
        assertTrue(f.allow(AudioUse.BURST, 0, 1_000))
        f.lost()
        assertFalse(f.holding)
        assertTrue("still on the system's stack", f.registered)
        f.release()
        assertFalse(port.held)
        assertEquals(1, port.abandons)

        val port2 = FakePort()
        val g = FocusPolicy(port2)
        assertTrue(g.allow(AudioUse.SPEECH, 0, 800))
        g.lost()
        g.tick(100, null)
        assertFalse("abandoned on the next tick, so music gets focus back after the call", port2.held)
        // And a later cue asks again.
        assertTrue(g.allow(AudioUse.BURST, 5_000, 6_000))
        assertEquals(2, port2.requests)
    }

    @Test fun extendKeepsFocusUntilALateLineEnds() {
        val port = FakePort()
        val f = FocusPolicy(port)
        assertTrue(f.allow(AudioUse.SPEECH, 0, 1_000))
        f.extend(4_000)
        f.tick(1_000 + FocusPolicy.HYSTERESIS_MS + 10, null)
        assertTrue(f.holding)
        f.tick(4_000 + FocusPolicy.HYSTERESIS_MS, null)
        assertFalse(f.holding)
    }
}
