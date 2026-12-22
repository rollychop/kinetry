package app.klabs.kinetry.camera

import app.klabs.kinetry.core.replay.NormRect
import org.junit.Assert.assertEquals
import org.junit.Test

/** Motion replay framing: a region of the image fitted (letterboxed) and centred, uniform scale, mirrored or not. */
class ViewMapperFitTest {
    @Test fun aTallRegionFillsTheHeightAndIsCentred() {
        // A 0.2 × 0.8 region of a 1000 × 1000 image (200 × 800 px) in a 400 × 800 view: scale 1, centred across.
        val m = ViewMapper(1000, 1000, 0, 400f, 800f, mirror = false, fit = NormRect(0.4f, 0.1f, 0.6f, 0.9f))
        assertEquals(1f, m.scale, 1e-5f)
        val tl = m.map(0.4f, 0.1f)
        val br = m.map(0.6f, 0.9f)
        assertEquals(100f, tl.x, 0.01f); assertEquals(0f, tl.y, 0.01f)
        assertEquals(300f, br.x, 0.01f); assertEquals(800f, br.y, 0.01f)
    }

    @Test fun mirroringFlipsTheRegionToo() {
        val fit = NormRect(0.1f, 0.2f, 0.4f, 0.8f)
        val m = ViewMapper(640, 480, 0, 300f, 600f, mirror = true, fit = fit)
        // The region's left edge (x = 0.1) is drawn on the right, the right edge on the left; it stays centred.
        val left = m.map(0.1f, 0.5f).x
        val right = m.map(0.4f, 0.5f).x
        assertEquals(300f - right, left, 0.01f)
        assertEquals(150f, (left + right) / 2, 0.01f)
    }

    @Test fun withoutFitNothingChanges() {
        val a = ViewMapper(480, 640, 0, 1080f, 2340f, mirror = true)
        val b = ViewMapper(480, 640, 0, 1080f, 2340f, mirror = true, fit = null)
        assertEquals(a.map(0.3f, 0.7f), b.map(0.3f, 0.7f))
    }
}
