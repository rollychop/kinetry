package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Rect
import app.klabs.kinetry.core.testing.TestContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every archetype and every exercise glyph at key phases: finite, grounded and inside its animation bounds. */
class GlyphPhaseTest {
    private val phases = listOf(0.0, 0.25, 0.5, 1.0)
    private val eps = 1e-9

    private fun inside(r: Rect, f: GlyphFigure, slack: Double): Boolean =
        f.points.all { it.x >= r.left - slack && it.x <= r.right + slack && it.y >= r.top - slack && it.y <= r.bottom + slack } &&
            f[GlyphPoint.HEAD].let { h -> h.x - f.headRadius >= r.left - slack && h.x + f.headRadius <= r.right + slack && h.y - f.headRadius >= r.top - slack }

    private fun animations(): List<Pair<String, GlyphAnimation>> =
        Archetypes.all.map { it.id to it.animation() } +
            TestContent.repo.exercises.map { e -> "exercise ${e.id}" to Archetypes.forRef(e.glyph)!! }

    @Test
    fun keyPhasesAreFiniteAndInsideTheBounds() {
        for ((name, anim) in animations()) {
            val b = anim.bounds
            assertTrue(listOf(b.left, b.top, b.right, b.bottom).all { it.isFinite() } && b.width > 0 && b.height > 0, "$name bounds $b")
            for (p in phases) for (ease in listOf(true, false)) {
                val f = anim.figureAt(p, ease)
                assertTrue(f.points.all { it.x.isFinite() && it.y.isFinite() }, "$name phase $p has a non-finite point")
                assertTrue(inside(b, f, eps), "$name phase $p ease $ease outside $b")
                // Nothing below the ground line (y = 1, +y down).
                assertTrue(f.points.all { it.y <= 1.0 + 1e-6 } && f[GlyphPoint.HEAD].y + f.headRadius <= 1.0 + 1e-6, "$name phase $p below ground")
                // A sane canvas: the figure is about one unit tall and centred on x = 0.5.
                assertTrue(f.points.all { it.x in -0.6..1.6 && it.y in -0.8..1.0 + 1e-6 }, "$name phase $p strays: ${f.bounds}")
            }
            assertEquals(anim.poseAt(0.0), anim.poseAt(1.0), "$name loop closes")
        }
    }

    @Test
    fun fineSamplingStaysWithinTheBounds() {
        // bounds samples 48 phases; in-between phases must not poke out by more than a hairline.
        for ((name, anim) in animations()) {
            val b = anim.bounds
            var worst = 0.0
            for (i in 0..997) {
                val f = anim.figureAt(i / 997.0)
                val over = f.points.maxOf { maxOf(b.left - it.x, it.x - b.right, b.top - it.y, it.y - b.bottom, 0.0) }
                worst = maxOf(worst, over)
            }
            assertTrue(worst <= 0.005, "$name pokes ${"%.4f".format(worst)} outside its bounds between samples")
        }
    }

    @Test
    fun outOfRangePhasesWrap() {
        val anim = Archetypes.byId("squat")!!.animation()
        for (p in listOf(-1.0, -0.75, 2.25, 7.5, 1e6)) {
            val f = anim.figureAt(p)
            assertTrue(f.points.all { it.x.isFinite() && it.y.isFinite() }, "phase $p")
        }
        assertEquals(anim.poseAt(0.25), anim.poseAt(-0.75))
        assertEquals(anim.poseAt(0.25), anim.poseAt(2.25))
    }

    @Test
    fun fittedKeyPhasesStayInTheCanvas() {
        for ((name, anim) in animations()) for (p in phases) {
            val fitted = anim.figureAt(p).fit(320.0, 240.0, 16.0, anim.bounds)
            for (pt in GlyphPoint.entries) {
                val v = fitted[pt]
                assertTrue(v.x in 16.0 - 1e-6..304.0 + 1e-6 && v.y in 16.0 - 1e-6..224.0 + 1e-6, "$name phase $p $pt at $v")
            }
        }
    }
}
