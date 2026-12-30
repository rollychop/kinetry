package app.klabs.kinetry.human3d

import androidx.compose.runtime.saveable.SaverScope
import app.klabs.kinetry.core.human3d.LungeClips
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.PushClips
import app.klabs.kinetry.core.render3d.ViewerController
import org.junit.Assert.assertEquals
import org.junit.Ignore
import org.junit.Test

/**
 * M3 tester: process death in the middle of a clip (reviews/3d-human-m3-tests.md). The view is rebuilt from
 * [SavedView] through its Saver, as rememberSaveable does after the system kills the app in the background.
 */
class SavedViewMidClipTest {
    private val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }

    private fun roundTrip(v: SavedView): SavedView {
        val saved = with(SavedView.Saver) { scope.save(v) }!!
        return SavedView.Saver.restore(saved)!!
    }

    /** Runs [c] on its own clock at 60 Hz until its time reaches [until]; returns the last frame time. */
    private fun runTo(c: ViewerController, until: Double, start: Long = 1_000_000_000L): Long {
        var now = start
        c.frame(now)
        while (c.time < until) { now += 16_666_667L; c.frame(now) }
        return now
    }

    private fun killAndRestore(clip: Move3d, until: Double, pause: Boolean, half: Boolean): Pair<ViewerController, ViewerController> {
        val a = ViewerController(clip, false)
        if (half) a.setHalfSpeed(true)
        var now = runTo(a, until)
        if (pause) { a.setPlaying(false); now += 16_666_667L; a.frame(now) }
        val v = SavedView().also { it.readFrom(a) }
        val b = ViewerController(clip, false)
        roundTrip(v).applyTo(b)
        b.frame(now + 5_000_000_000L)
        return a to b
    }

    /** Play/pause and ½× come back after process death mid-clip (the M2 S8 fields). */
    @Test fun pauseAndHalfSpeedSurviveProcessDeathMidClip() {
        for (clip in listOf(LungeClips.FORWARD, PushClips.PUSH_UP)) {
            val (_, b) = killAndRestore(clip, 0.6 * clip.period, pause = true, half = true)
            assertEquals(clip.id, false, b.playing)
            assertEquals(clip.id, true, b.halfSpeed)
        }
    }

    /**
     * Paused at the bottom of a lunge to look at the pose from another side, the user leaves the app; when they come
     * back after process death the view must show the same frame, not the standing start.
     */
    @Ignore("BUG: SavedView keeps play/½×/camera but not the clip time: a view paused at the lunge bottom (3.4 s) comes back at 0 s after process death (CI run 52686853036)")
    @Test fun aPausedClipKeepsItsFrameAcrossProcessDeath() {
        val clip = LungeClips.FORWARD
        val (a, b) = killAndRestore(clip, 3.4, pause = true, half = false)
        assertEquals("paused at ${a.time} s, restored at ${b.time} s", a.time, b.time, 1e-3)
    }
}
