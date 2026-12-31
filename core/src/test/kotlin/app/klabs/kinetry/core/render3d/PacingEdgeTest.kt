package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.TestMoves
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Tester (M2): the viewer clock's frame decisions at screen rates other than 60/120 Hz, the heat and Battery saver
 * policy and its tier pick, a long background gap, wakes, and the clip loop over a long session. Pure.
 */
class PacingEdgeTest {
    private val clip = TestMoves.SQUAT

    /** Runs [seconds] of vsyncs at [hz]; returns how many frames drew. */
    private fun draws(c: ViewerController, hz: Double, seconds: Double, start: Long = 1_000_000_000L): Int {
        val period = (1e9 / hz).toLong()
        var t = start; var n = 0
        repeat((seconds * hz).toInt()) { t += period; if (c.frame(t).draw) n++ }
        return n
    }

    @Test fun capsHoldAtEveryCommonScreenRate() {
        // F1: whole vsyncs per frame. 90 Hz under the 60 cap draws every vsync (an even 90, not 45); 144 Hz draws
        // every 2nd (72); 30 cap: 60/90/120 Hz → 30, 144 Hz → every 5th (28.8)
        val want60 = mapOf(60.0 to 60.0, 90.0 to 90.0, 120.0 to 60.0, 144.0 to 72.0)
        val want30 = mapOf(60.0 to 30.0, 90.0 to 30.0, 120.0 to 30.0, 144.0 to 28.8)
        for (hz in listOf(60.0, 90.0, 120.0, 144.0)) {
            val c = ViewerController(clip, reduceMotion = false)
            c.fpsCap = 60
            val n60 = draws(c, hz, 4.0) / 4.0
            assertEquals("$hz Hz at the 60 cap", want60.getValue(hz), n60, 1.0)
            c.fpsCap = 30
            val n30 = draws(c, hz, 4.0, start = 10_000_000_000L) / 4.0
            assertEquals("$hz Hz at the 30 cap", want30.getValue(hz), n30, 1.0)
        }
    }

    @Test fun at90And144HzEveryDrawnGapIsTheSameWholeVsyncCountEvenWithJitter() {
        for ((hz, cap, n) in listOf(Triple(90.0, 60, 1), Triple(144.0, 60, 2), Triple(90.0, 30, 3), Triple(144.0, 30, 5), Triple(120.0, 60, 2))) {
            val c = ViewerController(clip, reduceMotion = false)
            c.fpsCap = cap
            val period = 1e9 / hz
            val rnd = kotlin.random.Random(hz.toInt() + cap)
            var last = -1L; var lastI = -1
            for (i in 0 until 600) {
                val vs = 1_000_000_000L + (i * period).toLong() + rnd.nextLong(-700_000L, 700_000L)
                if (c.frame(vs).draw) {
                    // after the first 20 vsyncs (the period is known by then) every gap is n vsyncs
                    if (lastI >= 20) assertEquals("$hz Hz cap $cap at vsync $i", n, i - lastI)
                    last = vs; lastI = i
                }
            }
            assertTrue(last > 0)
            assertEquals(Math.round(period).toDouble(), c.vsyncNanos.toDouble(), 800_000.0)
        }
    }

    @Test fun aScreenThatDropsFrom120To60HzIsFollowedWithinTheWindow() {
        val c = ViewerController(clip, reduceMotion = false)
        c.fpsCap = 60
        var t = 1_000_000_000L
        repeat(60) { t += 8_333_333L; c.frame(t) }
        assertEquals(8_333_333.0, c.vsyncNanos.toDouble(), 1000.0)
        repeat(ViewerController.VSYNC_WINDOW + 1) { t += 16_666_667L; c.frame(t) }
        assertEquals(16_666_667.0, c.vsyncNanos.toDouble(), 1000.0)
        var drew = 0
        repeat(60) { t += 16_666_667L; if (c.frame(t).draw) drew++ }
        assertEquals(60, drew)
    }

    @Test fun onlyTheOwnerMovesTheClockAndANewOwnerPosesFirst() {
        val c = ViewerController(clip, reduceMotion = true)
        val inline = Any(); val full = Any()
        c.claim(inline)
        var t = 1_000_000_000L
        val d0 = c.frame(inline, t)
        assertTrue(d0.draw && d0.pose)
        // the full-screen thread takes over while the inline one is still ticking
        c.claim(full)
        t += 16_666_667L
        val old = c.frame(inline, t)
        assertFalse("the old thread draws nothing", old.draw || old.pose || old.keepTicking)
        val d1 = c.frame(full, t)
        assertTrue("the new owner poses even while paused", d1.draw && d1.pose)
        // the old thread lets go late: it doesn't take the clock from the new one
        c.release(inline)
        assertTrue(c.isOwner(full))
        t += 16_666_667L
        c.drag(10f, 0f)
        assertTrue(c.frame(full, t).draw)
        c.release(full)
        assertFalse(c.frame(full, t + 16_666_667L).draw)
    }

    @Test fun drawnFramesAreEvenlySpacedAtTheCap() {
        // 60 Hz with vsync jitter of up to ±0.9 ms (Choreographer timestamps): a 30 cap still draws every other vsync (no 3-vsync gaps)
        val c = ViewerController(clip, reduceMotion = false)
        c.fpsCap = 30
        var t = 1_000_000_000L; var last = -1L; var maxGap = 0L
        val rnd = kotlin.random.Random(3)
        repeat(600) { i ->
            val vs = t + i * 16_666_667L + rnd.nextLong(-900_000L, 900_000L)
            if (c.frame(vs).draw) { if (last > 0) maxGap = maxOf(maxGap, vs - last); last = vs }
        }
        assertTrue("largest gap ${maxGap / 1e6} ms", maxGap < 40_000_000L)
    }

    @Test fun framePolicyFollowsHeatSaverAndTier() {
        for (th in 0..6) for (saver in listOf(false, true)) for (tier in RenderTier.entries) {
            val fps = FramePolicy.fps(tier, saver, th)
            val want = if (saver || th >= FramePolicy.THERMAL_MODERATE) 30 else tier.fps
            assertEquals("thermal $th saver $saver $tier", want, fps)
            assertTrue(fps <= 60)
            assertEquals(th < FramePolicy.THERMAL_SEVERE, FramePolicy.motionAllowed(th))
        }
        // below API 29 the status reads 0
        assertTrue(FramePolicy.motionAllowed(0))
    }

    @Test fun autoTierPicksByMemory() {
        assertEquals(RenderTier.LOW, RenderTier.auto(2_000_000_000L, false))
        assertEquals(RenderTier.LOW, RenderTier.auto(2_999_999_999L, false))
        assertEquals(RenderTier.HIGH, RenderTier.auto(3_000_000_000L, false))
        assertEquals(RenderTier.HIGH, RenderTier.auto(8_000_000_000L, false))
        assertEquals(RenderTier.LOW, RenderTier.auto(8_000_000_000L, true))
        assertEquals(1, RenderTier.LOW.lod); assertEquals(0, RenderTier.HIGH.lod)
        assertTrue(RenderTier.LOW.samples < RenderTier.HIGH.samples)
    }

    @Test fun severeHeatHoldsTheMotionButTheViewStillTurnsAndTheMotionResumesWhereItStopped() {
        val c = ViewerController(clip, reduceMotion = false)
        var t = 1_000_000_000L
        repeat(30) { t += 16_666_667L; c.frame(t) }
        c.motionAllowed = false
        c.invalidate()
        val held = c.time
        repeat(120) { t += 16_666_667L; c.frame(t) }
        assertEquals(held, c.time, 0.0)
        // the clock goes to sleep when nothing moves
        assertFalse(c.frame(t + 16_666_667L).keepTicking)
        t += 16_666_667L
        // a drag still draws
        c.drag(20f, 0f)
        t += 16_666_667L
        val d = c.frame(t)
        assertTrue(d.draw); assertFalse("no pose while held", d.pose && c.time != held)
        // cooling down: the host sets the flag and asks for a frame; the motion starts from the held time
        c.motionAllowed = true
        c.invalidate()
        t += 16_666_667L
        c.frame(t)
        assertTrue("resumed at ${c.time} after $held", c.time >= held && c.time - held <= 0.1 + 1e-6)
    }

    @Test fun aLongBackgroundGapNeverJumpsTheMotion() {
        val c = ViewerController(clip, reduceMotion = false)
        var t = 1_000_000_000L
        repeat(10) { t += 16_666_667L; c.frame(t) }
        val before = c.time
        // the activity was in the background for ten minutes: no vsyncs, then one
        t += 600_000_000_000L
        val d = c.frame(t)
        assertTrue(d.draw && d.pose)
        val moved = (c.time - before + clip.period) % clip.period
        assertTrue("jumped $moved s", moved <= 0.1 + 1e-6)
        // and a vsync clock that goes backwards (a new display) doesn't move it back or stop the drawing
        val back = c.time
        c.frame(t - 5_000_000_000L)
        assertEquals(back, c.time, 1e-9)
        var drew = 0
        repeat(10) { t += 16_666_667L; if (c.frame(t).draw) drew++ }
        assertTrue("draws again after the clock went back ($drew)", drew >= 9)
    }

    @Test fun theLoopTimeStaysInItsPeriodOverALongSession() {
        val c = ViewerController(TestMoves.load("chair_pose"), reduceMotion = false)
        c.setHalfSpeed(true)
        var t = 1_000_000_000L
        // two hours at 60 fps, in 10 s hops (dt is capped at 0.1 s, so step one vsync at a time in bursts)
        var maxStep = 0.0
        var prev = c.time
        repeat(20_000) {
            t += 16_666_667L
            c.frame(t)
            val step = (c.time - prev + TestMoves.load("chair_pose").period) % TestMoves.load("chair_pose").period
            maxStep = maxOf(maxStep, step)
            prev = c.time
            assertTrue(c.time >= 0 && c.time < TestMoves.load("chair_pose").period)
        }
        assertTrue("half speed: at most half a vsync per frame ($maxStep)", maxStep <= 0.5 * 0.0167 + 1e-6)
    }

    @Test fun everyInputWakesTheGlThreadOnce() {
        var wakes = 0
        val c = ViewerController(clip, reduceMotion = true) { wakes++ }
        c.drag(1f, 0f); c.fling(10f); c.zoom(1.1f); c.zoomAt(1.1f, 0.2f, 0.2f); c.doubleTap(0f, 0f); c.preset(OrbitCamera.Preset.SIDE)
        c.rotate(45f); c.reset(); c.setPlaying(true); c.setHalfSpeed(true); c.invalidate(); c.surfaceChanged()
        assertEquals(12, wakes)
    }

    @Test fun aResetAfterADoubleTapInTheSameFrameWinsAndTheOtherWayRound() {
        val c = ViewerController(clip, reduceMotion = false)
        c.camera.setFit(floatArrayOf(0f, 0.85f, 0f, 1f, -0.02f, 1.78f, 0.55f))
        c.doubleTap(0.1f, 0.2f); c.reset()
        c.frame(1_000_000_000L)
        assertFalse("reset cancels the pending double-tap", c.camera.pickPending)
        c.reset(); c.doubleTap(0.1f, 0.2f)
        c.frame(1_016_666_667L)
        assertTrue("a double-tap after a reset is still picked", c.camera.pickPending)
        assertTrue("and keeps the clock ticking until the renderer takes it", c.frame(1_033_333_333L).keepTicking)
    }

    @Test fun reduceMotionShowsTheBottomAndJumpsInsteadOfGliding() {
        val c = ViewerController(clip, reduceMotion = true)
        assertFalse(c.playing)
        assertEquals(ViewerController.bottomTime(clip), c.time, 0.0)
        // the bottom: the pelvis at its lowest in the loop
        fun pelvisY(t: Double) = app.klabs.kinetry.core.human3d.Pose3d().also { clip.evaluate(t, it, DoubleArray(12)) }.root[1]
        val k = pelvisY(c.time)
        for (i in 0 until 400) assertTrue(pelvisY(clip.period * i / 400) >= k - 1e-4)
        c.preset(OrbitCamera.Preset.BACK)
        c.frame(1_000_000_000L)
        assertEquals(180f, OrbitCamera.wrap180(c.camera.yaw).let { abs(it) }, 0.01f)
        assertFalse(c.camera.moving)
    }
}
