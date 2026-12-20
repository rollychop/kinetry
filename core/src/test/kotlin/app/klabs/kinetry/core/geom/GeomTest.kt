package app.klabs.kinetry.core.geom

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeomTest {
    @Test
    fun vectorMath() {
        val a = Vec2(3.0, 4.0)
        val b = Vec2(1.0, -2.0)
        assertEquals(5.0, a.length)
        assertEquals(Vec2(4.0, 2.0), a + b)
        assertEquals(Vec2(2.0, 6.0), a - b)
        assertEquals(Vec2(6.0, 8.0), a * 2.0)
        assertEquals(-5.0, a dot b)
        assertEquals(-10.0, a cross b)
        assertEquals(Vec2(2.0, 1.0), Vec2.mid(a, b))
    }

    @Test
    fun rectUnion() {
        val r = Rect(0.0, 0.0, 1.0, 2.0).union(Rect(-1.0, 1.0, 0.5, 3.0))
        assertEquals(Rect(-1.0, 0.0, 1.0, 3.0), r)
        assertEquals(2.0, r.width)
        assertEquals(3.0, r.height)
    }

    @Test
    fun interiorAngle() {
        assertEquals(90.0, Geometry.interiorAngle(Vec2(1.0, 0.0), Vec2.ZERO, Vec2(0.0, 1.0)), 1e-9)
        // Accurate near straight, where acos would lose precision.
        assertEquals(179.999, Geometry.interiorAngle(Vec2(-1.0, 0.0), Vec2.ZERO, Vec2(1.0, Math.tan(Math.toRadians(0.001)))), 1e-6)
        assertTrue(Geometry.interiorAngle(Vec2.ZERO, Vec2.ZERO, Vec2(1.0, 0.0)).isNaN())
    }

    @Test
    fun sides() {
        assertEquals(Side.LEFT, Side.RIGHT.other)
        assertEquals(Side.RIGHT, Side.LEFT.other)
    }
}
