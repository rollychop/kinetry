package app.klabs.kinetry.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * M3 tester: the landmark → preview mapping over every rotation × camera (front mirrored, front not,
 * back) and extreme analysis sizes (very wide, very tall, 1 px), checked by properties rather than
 * hand-picked points.
 */
class ViewMapperEdgeTest {
    private val rotations = listOf(0, 90, 180, 270)

    /** Analysis sizes: the usual 4:3 both ways, 16:9, and absurdly wide, tall and tiny buffers. */
    private val sizes = listOf(640 to 480, 480 to 640, 1280 to 720, 4000 to 10, 10 to 4000, 1 to 1, 1 to 3000)

    /** Phone views, portrait and landscape, and a square one. */
    private val views = listOf(1080f to 2340f, 2340f to 1080f, 800f to 800f)

    private fun finite(v: Float) = !v.isNaN() && !v.isInfinite()

    @Test fun centreAlwaysLandsInTheCentreOfTheView() {
        for ((w, h) in sizes) for (rot in rotations) for ((vw, vh) in views) for (mirror in listOf(false, true)) {
            val m = ViewMapper(w, h, rot, vw, vh, mirror)
            val c = m.map(0.5f, 0.5f)
            assertEquals("$w×$h rot $rot view $vw×$vh mirror $mirror", vw / 2, c.x, vw * 1e-4f)
            assertEquals("$w×$h rot $rot view $vw×$vh mirror $mirror", vh / 2, c.y, vh * 1e-4f)
        }
    }

    @Test fun theImageAlwaysCoversTheViewAndIsCroppedEvenly() {
        for ((w, h) in sizes) for (rot in rotations) for ((vw, vh) in views) {
            val m = ViewMapper(w, h, rot, vw, vh, mirror = false)
            assertTrue(finite(m.scale) && m.scale > 0)
            assertTrue(finite(m.left) && finite(m.top))
            // FILL_CENTER: no letterbox (left/top ≤ 0), and one of them is exactly 0.
            assertTrue("left ${m.left}", m.left <= 0.01f)
            assertTrue("top ${m.top}", m.top <= 0.01f)
            assertTrue("one axis fits: left ${m.left} top ${m.top}", kotlin.math.abs(m.left) < 0.5f || kotlin.math.abs(m.top) < 0.5f)
            // The upright image's corners are symmetric about the view centre.
            val a = m.map(0f, 0f)
            val b = m.map(1f, 1f)
            val lo = minOf(a.x, b.x) to minOf(a.y, b.y)
            val hi = maxOf(a.x, b.x) to maxOf(a.y, b.y)
            assertEquals(vw, lo.first + hi.first, vw * 1e-3f)
            assertEquals(vh, lo.second + hi.second, vh * 1e-3f)
        }
    }

    @Test fun mirroringFlipsOnlyAcrossTheVerticalCentreLineForEveryRotation() {
        val r = Random(4)
        for ((w, h) in sizes) for (rot in rotations) for ((vw, vh) in views) {
            val plain = ViewMapper(w, h, rot, vw, vh, mirror = false)
            val mirror = ViewMapper(w, h, rot, vw, vh, mirror = true)
            repeat(20) {
                val nx = r.nextFloat(); val ny = r.nextFloat()
                val p = plain.map(nx, ny); val q = mirror.map(nx, ny)
                assertEquals("y unchanged", p.y, q.y, 1e-2f * maxOf(1f, kotlin.math.abs(p.y)) )
                assertEquals("x mirrored about the centre", vw, p.x + q.x, 1e-3f * maxOf(vw, kotlin.math.abs(p.x)))
            }
        }
    }

    @Test fun rotationsComposeLikeQuarterTurns() {
        // Turning a point upright by 90° twice is the same as by 180°; 90° then 270° is no turn.
        val r = Random(9)
        val m90 = ViewMapper(640, 480, 90, 1f, 1f, false)
        val m180 = ViewMapper(640, 480, 180, 1f, 1f, false)
        val m270 = ViewMapper(640, 480, 270, 1f, 1f, false)
        repeat(50) {
            val nx = r.nextFloat(); val ny = r.nextFloat()
            val (ax, ay) = m90.upright(nx, ny)
            val (bx, by) = m90.upright(ax, ay)
            val (cx, cy) = m180.upright(nx, ny)
            assertEquals(cx, bx, 1e-5f); assertEquals(cy, by, 1e-5f)
            val (dx, dy) = m270.upright(ax, ay)
            assertEquals(nx, dx, 1e-5f); assertEquals(ny, dy, 1e-5f)
        }
    }

    @Test fun anatomicalLeftStaysOnTheRightOfAMirroredFrontPreview() {
        // Front camera, user facing it: their left hand is on the image's right (x > 0.5, unmirrored
        // buffer). In the mirrored preview it is drawn on the screen's left, under their left hand as in a mirror.
        for (rot in rotations) {
            val m = ViewMapper(640, 480, rot, 1080f, 2340f, mirror = true)
            // A point on the upright image's right half, whatever the sensor rotation.
            val (sx, sy) = when (rot) {
                90 -> 0.5f to 0.2f   // upright x = 1 - ny = 0.8
                180 -> 0.2f to 0.5f  // upright x = 1 - nx = 0.8
                270 -> 0.5f to 0.8f  // upright x = ny = 0.8
                else -> 0.8f to 0.5f
            }
            assertEquals(0.8f, m.upright(sx, sy).first, 1e-5f)
            assertTrue("rot $rot", m.map(sx, sy).x < 1080f / 2)
            assertTrue(ViewMapper(640, 480, rot, 1080f, 2340f, mirror = false).map(sx, sy).x > 1080f / 2)
        }
    }

    @Test fun croppedAwayLandmarksAreNotInView() {
        // A 16:9 landscape buffer on a portrait phone: the far sides are cropped off.
        val m = ViewMapper(1280, 720, 0, 1080f, 2340f, mirror = false)
        assertFalse(m.inView(m.map(0.02f, 0.5f)))
        assertFalse(m.inView(m.map(0.98f, 0.5f)))
        assertTrue(m.inView(m.map(0.5f, 0.02f)))
        assertTrue(m.inView(m.map(0.5f, 0.5f)))
        // Landmarks MediaPipe reports slightly outside the image (x < 0, y > 1) are never "in view" by accident.
        val square = ViewMapper(800, 800, 0, 800f, 800f, mirror = false)
        assertFalse(square.inView(square.map(-0.05f, 0.5f)))
        assertFalse(square.inView(square.map(0.5f, 1.05f)))
    }

    @Test fun oddRotationValuesAreSnappedOrRefused() {
        assertEquals(270, ViewMapper.normalise(-90))
        assertEquals(90, ViewMapper.normalise(450))
        assertEquals(90, ViewMapper.normalise(-270))
        assertEquals(0, ViewMapper.normalise(44))
        assertEquals(90, ViewMapper.normalise(46))
        assertEquals(0, ViewMapper.normalise(359))
        assertEquals(0, ViewMapper.normalise(-1))
        assertEquals(0, ViewMapper.normalise(720))
        for (d in -1080..1080 step 15) assertTrue("$d", ViewMapper.normalise(d) in ViewMapper.RIGHT_ANGLES)
        assertTrue(runCatching { ViewMapper(640, 480, 45, 100f, 100f, false) }.isFailure)
        assertTrue(runCatching { ViewMapper(0, 480, 0, 100f, 100f, false) }.isFailure)
        assertTrue(runCatching { ViewMapper(640, -1, 0, 100f, 100f, false) }.isFailure)
    }

    @Test fun uprightSizeSwapsOnlyForQuarterTurns() {
        assertEquals(480 to 640, ViewMapper.uprightSize(640, 480, 90))
        assertEquals(480 to 640, ViewMapper.uprightSize(640, 480, 270))
        assertEquals(640 to 480, ViewMapper.uprightSize(640, 480, 180))
        assertEquals(640 to 480, ViewMapper.uprightSize(640, 480, 0))
        for (rot in rotations) {
            val m = ViewMapper(640, 480, rot, 100f, 100f, false)
            assertEquals(ViewMapper.uprightSize(640, 480, rot), m.uprightWidth to m.uprightHeight)
        }
    }
}
