package app.klabs.kinetry.audio

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Earphone buttons (critique R7–R9): active only between start and stop; next = Done, play/pause = pause, previous = repeat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EarphoneButtonsTest {
    @Test fun keysMapAndTheSessionIsReleased() {
        val b = EarphoneButtons(ApplicationProvider.getApplicationContext())
        var done = 0
        var toggles = 0
        var repeats = 0
        b.onDone = { done++ }
        b.onToggle = { toggles++ }
        b.onRepeat = { repeats++ }
        assertFalse(b.active)
        b.start("Upper body A")
        assertTrue(b.active)
        val field = EarphoneButtons::class.java.getDeclaredField("session").apply { isAccessible = true }
        val session = field.get(b) as android.media.session.MediaSession
        val controls = session.controller.transportControls
        controls.skipToNext()
        controls.pause()
        controls.play()
        controls.skipToPrevious()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, done)
        assertEquals(2, toggles)
        assertEquals(1, repeats)
        b.stop()
        assertFalse(b.active)
        // A second stop, or a start after it, is safe.
        b.stop()
        b.start("Again")
        assertTrue(b.active)
        b.stop()
    }
}
