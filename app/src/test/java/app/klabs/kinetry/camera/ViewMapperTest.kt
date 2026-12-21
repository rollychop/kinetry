package app.klabs.kinetry.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Landmark → preview pixel: FILL_CENTER crop, the four rotations and front-camera mirroring. */
class ViewMapperTest {
    private fun assertAt(x: Float, y: Float, actual: androidx.compose.ui.geometry.Offset, eps: Float = 0.01f) {
        assertEquals("x", x, actual.x, eps)
        assertEquals("y", y, actual.y, eps)
    }

    @Test fun sameAspectMapsCornersToCorners() {
        val m = ViewMapper(640, 480, 0, 1280f, 960f, mirror = false)
        assertEquals(2f, m.scale, 0f)
        assertAt(0f, 0f, m.map(0f, 0f))
        assertAt(1280f, 960f, m.map(1f, 1f))
        assertAt(640f, 480f, m.map(0.5f, 0.5f))
    }

    @Test fun tallViewCropsTheSidesEqually() {
        // 480×640 upright image on a 1080×2340 phone: scaled to cover the height, the sides cropped.
        val m = ViewMapper(480, 640, 0, 1080f, 2340f, mirror = false)
        val scale = 2340f / 640f
        assertEquals(scale, m.scale, 1e-4f)
        val drawnW = 480 * scale
        assertEquals((1080f - drawnW) / 2f, m.left, 0.01f)
        assertEquals(0f, m.top, 0.01f)
        // The centre stays the centre; the image's left edge is off screen.
        assertAt(540f, 1170f, m.map(0.5f, 0.5f))
        assertTrue(m.map(0f, 0.5f).x < 0f)
        assertFalse(m.inView(m.map(0.02f, 0.5f)))
        assertTrue(m.inView(m.map(0.5f, 0.98f)))
    }

    @Test fun wideViewCropsTopAndBottom() {
        val m = ViewMapper(640, 480, 0, 2000f, 900f, mirror = false)
        assertEquals(2000f / 640f, m.scale, 1e-4f)
        assertEquals(0f, m.left, 0.01f)
        assertTrue(m.top < 0f)
        assertAt(1000f, 450f, m.map(0.5f, 0.5f))
    }

    @Test fun frontCameraMirrorsOnlyLeftAndRight() {
        val plain = ViewMapper(480, 640, 0, 480f, 640f, mirror = false)
        val mirrored = ViewMapper(480, 640, 0, 480f, 640f, mirror = true)
        val p = plain.map(0.2f, 0.3f)
        val q = mirrored.map(0.2f, 0.3f)
        assertAt(96f, 192f, p)
        assertAt(480f - 96f, 192f, q)
        assertEquals(p.y, q.y, 0f)
    }

    @Test fun rotationsTurnTheSensorImageUpright() {
        // A 640×480 landscape sensor buffer that the phone shows in portrait.
        for ((deg, expected) in listOf(
            0 to (0.25f to 0.1f),
            90 to (0.9f to 0.25f),
            180 to (0.75f to 0.9f),
            270 to (0.1f to 0.75f),
        )) {
            val m = ViewMapper(640, 480, deg, 480f, 640f, mirror = false)
            val (ux, uy) = m.upright(0.25f, 0.1f)
            assertEquals("x at $deg", expected.first, ux, 1e-6f)
            assertEquals("y at $deg", expected.second, uy, 1e-6f)
        }
    }

    @Test fun quarterTurnsSwapTheUprightSize() {
        val m90 = ViewMapper(640, 480, 90, 480f, 640f, mirror = false)
        assertEquals(480, m90.uprightWidth)
        assertEquals(640, m90.uprightHeight)
        // Upright 480×640 fills a 480×640 view exactly: the sensor's top-left lands at the top-right.
        assertAt(480f, 0f, m90.map(0f, 0f))
        assertAt(0f, 640f, m90.map(1f, 1f))
        val m270 = ViewMapper(640, 480, 270, 480f, 640f, mirror = false)
        assertAt(0f, 640f, m270.map(0f, 0f))
        val m180 = ViewMapper(640, 480, 180, 640f, 480f, mirror = false)
        assertAt(640f, 480f, m180.map(0f, 0f))
        assertEquals(480 to 640, ViewMapper.uprightSize(640, 480, 270))
        assertEquals(640 to 480, ViewMapper.uprightSize(640, 480, 180))
    }

    @Test fun mirroringAppliesAfterRotation() {
        // Front camera, sensor turned 270°: the upright point is mirrored, not the sensor point.
        val m = ViewMapper(640, 480, 270, 480f, 640f, mirror = true)
        val (ux, uy) = m.upright(0.25f, 0.1f)
        assertAt((1f - ux) * 480f, uy * 640f, m.map(0.25f, 0.1f))
    }

    @Test fun rotationIsSnappedToRightAngles() {
        assertEquals(0, ViewMapper.normalise(0))
        assertEquals(90, ViewMapper.normalise(90))
        assertEquals(270, ViewMapper.normalise(-90))
        assertEquals(0, ViewMapper.normalise(360))
        assertEquals(180, ViewMapper.normalise(185))
    }
}
