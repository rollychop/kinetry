package app.klabs.kinetry.core.pose

import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnglesTest {
    private fun v(x: Double, y: Double) = Vec2(x, y)

    @Test
    fun interiorAngle() {
        assertEquals(90.0, Angles.at(v(0.0, 0.0), v(1.0, 0.0), v(1.0, 1.0)), 1e-9)
        assertEquals(180.0, Angles.at(v(0.0, 0.0), v(1.0, 0.0), v(2.0, 0.0)), 1e-9)
        assertEquals(0.0, Angles.at(v(2.0, 0.0), v(0.0, 0.0), v(1.0, 0.0)), 1e-9)
        assertEquals(45.0, Angles.at(v(1.0, 0.0), v(0.0, 0.0), v(1.0, 1.0)), 1e-9)
        assertEquals(135.0, Angles.at(v(-1.0, 0.0), v(0.0, 0.0), v(1.0, 1.0)), 1e-9)
        assertTrue(Angles.at(v(0.0, 0.0), v(0.0, 0.0), v(1.0, 1.0)).isNaN())
    }

    @Test
    fun angleUsesPixelSpace() {
        // In normalised coordinates the points look like 45°, but the frame is 2:1, so it's 63.4°.
        val lm = MutableList(33) { Landmark(0.5f, 0.5f) }
        lm[0] = Landmark(0.6f, 0.5f); lm[1] = Landmark(0.5f, 0.5f); lm[2] = Landmark(0.6f, 0.4f)
        val wide = PoseFrame(0, lm, 2000, 1000)
        assertEquals(26.565, Angles.at(wide, 0, 1, 2), 0.01)
        val square = PoseFrame(0, lm, 1000, 1000)
        assertEquals(45.0, Angles.at(square, 0, 1, 2), 0.01)
    }

    @Test
    fun torsoLean() {
        assertEquals(0.0, Angles.torsoLean(v(0.0, 0.0), v(0.0, 1.0)), 1e-9)
        assertEquals(90.0, Angles.torsoLean(v(1.0, 1.0), v(0.0, 1.0)), 1e-9)
        assertEquals(45.0, Angles.torsoLean(v(-1.0, 0.0), v(0.0, 1.0)), 1e-9)
        assertEquals(180.0, Angles.torsoLean(v(0.0, 2.0), v(0.0, 1.0)), 1e-9)
        assertTrue(Angles.torsoLean(v(1.0, 1.0), v(1.0, 1.0)).isNaN())
    }

    @Test
    fun segmentAngles() {
        assertEquals(0.0, Angles.segmentAngleFromVertical(v(0.0, 0.0), v(0.0, 5.0)), 1e-9)
        assertEquals(0.0, Angles.segmentAngleFromVertical(v(0.0, 5.0), v(0.0, 0.0)), 1e-9)
        assertEquals(30.0, Angles.segmentAngleFromVertical(v(0.0, 0.0), v(sin(PI / 6), kotlin.math.cos(PI / 6))), 1e-9)
        assertEquals(90.0, Angles.segmentAngleFromVertical(v(0.0, 0.0), v(-3.0, 0.0)), 1e-9)
        assertEquals(60.0, Angles.segmentAngleFromHorizontal(v(0.0, 0.0), v(sin(PI / 6), kotlin.math.cos(PI / 6))), 1e-9)
        assertTrue(Angles.segmentAngleFromVertical(v(1.0, 1.0), v(1.0, 1.0)).isNaN())
    }

    @Test
    fun bodyLineSignTracksTheFloorWhicheverWayTheBodyLies() {
        // Head to the right, feet to the left; image +y is the floor.
        val straight = Angles.bodyLine(v(10.0, 0.0), v(5.0, 0.0), v(0.0, 0.0))
        assertEquals(180.0, straight.signed, 1e-9)
        val sag = Angles.bodyLine(v(10.0, 0.0), v(5.0, 1.0), v(0.0, 0.0))
        assertTrue(sag.signed < 180 && sag.offset > 0)
        assertEquals(sag.interior, sag.signed, 1e-9)
        val pike = Angles.bodyLine(v(10.0, 0.0), v(5.0, -1.0), v(0.0, 0.0))
        assertTrue(pike.signed > 180 && pike.offset < 0)
        assertEquals(360.0 - pike.interior, pike.signed, 1e-9)
        // Mirror image (head left) gives the same signs.
        val sagMirror = Angles.bodyLine(v(0.0, 0.0), v(5.0, 1.0), v(10.0, 0.0))
        assertEquals(sag.signed, sagMirror.signed, 1e-9)
        assertTrue(Angles.bodyLine(v(0.0, 0.0), v(0.0, 0.0), v(0.0, 0.0)).signed.isNaN())
    }
}

class OneEuroFilterTest {
    @Test
    fun firstSamplePassesThrough() {
        val f = OneEuroFilter()
        assertTrue(f.value.isNaN())
        assertEquals(42.0, f.filter(42.0, 1000))
        assertEquals(42.0, f.value)
    }

    @Test
    fun matchesTheReferenceFormula() {
        // Hand-computed with min_cutoff = 1, beta = 0, d_cutoff = 1, Te = 0.1 s.
        val f = OneEuroFilter()
        f.filter(0.0, 0)
        val r = 2 * PI * 1.0 * 0.1
        val a = r / (r + 1)
        assertEquals(a * 10.0, f.filter(10.0, 100), 1e-9)
    }

    @Test
    fun smoothsJitterWhenStill() {
        val f = OneEuroFilter(minCutoff = 1.0)
        val rnd = kotlin.random.Random(1)
        var maxDev = 0.0
        f.filter(100.0, 0)
        for (i in 1..300) {
            val out = f.filter(100.0 + rnd.nextDouble(-3.0, 3.0), i * 33L)
            if (i > 30) maxDev = maxOf(maxDev, abs(out - 100.0))
        }
        assertTrue(maxDev < 2.0, "max deviation $maxDev (raw ±3)")
    }

    @Test
    fun betaReducesLagOnFastMoves() {
        fun lagAfterStep(beta: Double): Double {
            val f = OneEuroFilter(minCutoff = 1.0, beta = beta)
            for (i in 0..10) f.filter(0.0, i * 33L)
            var out = 0.0
            for (i in 11..16) out = f.filter(90.0, i * 33L)
            return 90.0 - out
        }
        assertTrue(lagAfterStep(0.05) < lagAfterStep(0.0))
    }

    @Test
    fun resetAndNonIncreasingTimestampsKeepTheOutput() {
        val f = OneEuroFilter()
        f.filter(0.0, 0)
        val y = f.filter(10.0, 100)
        assertEquals(y, f.filter(50.0, 100), "a duplicate timestamp keeps the previous output")
        assertEquals(y, f.filter(140.0, 40), "a late timestamp keeps the previous output")
        assertEquals(y, f.filter(Double.NaN, 200), "a NaN sample keeps the previous output")
        // The state was untouched: the next sample filters from y.
        val next = f.filter(10.0, 133)
        assertTrue(next > y && next < 10.0)
        // A clock restart (far behind) starts over at the sample.
        assertEquals(3.0, f.filter(3.0, 133 - 20_000))
        f.reset()
        assertEquals(7.0, f.filter(7.0, 5000))
        assertFailsWith<IllegalArgumentException> { OneEuroFilter(minCutoff = 0.0) }
    }
}

class VisibilityAndSideTest {
    private val gen = SyntheticPose(GlyphView.SIDE)
    private val stand = archetypePoses("stand")[0]

    @Test
    fun gate() {
        assertTrue(VisibilityGate.usable(Landmark(0.5f, 0.5f, visibility = 0.5f)))
        assertTrue(!VisibilityGate.usable(Landmark(0.5f, 0.5f, visibility = 0.49f)))
        assertTrue(!VisibilityGate.usable(Landmark(0.01f, 0.5f)))
        assertTrue(!VisibilityGate.usable(Landmark(0.5f, 0.99f)))
        assertTrue(!VisibilityGate.usable(Landmark(0.5f, 0.5f, visibility = 0.55f), minVisibility = VisibilityGate.MIN_VISIBILITY_FOR_CUES))
        val f = gen.frame(0, stand)
        assertTrue(VisibilityGate.allUsable(f, intArrayOf(11, 23, 25)))
        assertTrue(!VisibilityGate.allUsable(f, intArrayOf(12, 24))) // far side at 0.4
        assertTrue(!VisibilityGate.allUsable(gen.empty(0), intArrayOf(11)))
        assertEquals(0.0, VisibilityGate.meanVisibility(gen.empty(0), intArrayOf(11)))
        assertEquals(0.95, VisibilityGate.meanVisibility(f, intArrayOf(11, 13)), 1e-6)
        assertEquals(0.97, VisibilityGate.meanPresence(f, intArrayOf(11, 13)), 1e-6)
    }

    @Test
    fun sideSelectorPicksTheBetterSideWithHysteresis() {
        val sel = SideSelector()
        assertNull(sel.update(gen.empty(0)))
        val leftNear = gen.frame(0, stand)
        assertEquals(Side.LEFT, sel.update(leftNear))
        // The right side becomes clearly better, but only for 300 ms: no switch.
        fun rightNear(t: Long) = leftNear.copy(timestampMs = t, landmarks = leftNear.landmarks.mapIndexed { i, l ->
            if (i in listOf(11, 13, 15, 23, 25, 27)) l.copy(visibility = 0.3f) else l.copy(visibility = 0.95f)
        })
        for (t in 33L..300L step 33) assertEquals(Side.LEFT, sel.update(rightNear(t)))
        assertEquals(Side.LEFT, sel.update(leftNear.copy(timestampMs = 333)))
        // Sustained for ≥ 0.5 s: switches.
        var last: Side? = null
        for (t in 366L..1000L step 33) last = sel.update(rightNear(t))
        assertEquals(Side.RIGHT, last)
        // A small advantage (< 0.15) never switches back.
        val slightlyLeft = leftNear.copy(landmarks = leftNear.landmarks.mapIndexed { i, l ->
            if (i in listOf(12, 14, 16, 24, 26, 28)) l.copy(visibility = 0.85f) else l.copy(visibility = 0.95f)
        })
        for (t in 1033L..3000L step 33) last = sel.update(slightlyLeft.copy(timestampMs = t))
        assertEquals(Side.RIGHT, last)
        sel.reset()
        assertNull(sel.side)
    }

    @Test
    fun extractorMeasuresBothSidesAndGatesHidden() {
        val ex = JointAngleExtractor()
        val bottom = archetypePoses("squat")[1]
        val a = ex.extract(gen.frame(0, bottom))
        assertEquals(Side.LEFT, a.side)
        assertEquals(80.0, a.left.knee!!, 0.5)
        assertNull(a.right.knee, "far side is below the visibility gate")
        assertEquals(a.left.knee, a[JointId.LEFT_KNEE])
        assertEquals(a.left, a.chosen)
        assertEquals(40.0, a.torsoLean!!, 1.0)
        assertTrue(a.left.bodyLine != null)
        // Front view: both sides are measured.
        val f = SyntheticPose(GlyphView.FRONT).frame(0, archetypePoses("warrior_2")[1])
        val b = JointAngleExtractor().extract(f)
        assertEquals(100.0, b.right.knee!!, 1.0)
        assertEquals(180.0, b.left.knee!!, 1.0)
        assertEquals(90.0, b.left.shoulder!!, 8.0) // shoulders are wider than hips
        assertEquals(0.0, b.torsoLean!!, 1.0)
        // Empty frame.
        val e = JointAngleExtractor().extract(gen.empty(5))
        assertNull(e.side)
        assertNull(e.torsoLean)
        assertNull(e.chosen.knee)
    }

    @Test
    fun jointIdKeysAndMirror() {
        JointId.entries.forEach {
            assertEquals(it, JointId.fromKey(it.key))
            assertEquals(it, it.mirrored.mirrored)
        }
        assertEquals(JointId.RIGHT_KNEE, JointId.LEFT_KNEE.mirrored)
        assertEquals(JointId.TORSO_LEAN, JointId.TORSO_LEAN.mirrored)
        assertNull(JointId.fromKey("left_ankle"))
    }

    @Test
    fun poseFrameValidation() {
        assertFailsWith<IllegalArgumentException> { PoseFrame(0, List(10) { Landmark(0f, 0f) }, 100, 100) }
        assertFailsWith<IllegalArgumentException> { PoseFrame(0, emptyList(), 0, 10) }
        assertEquals(Side.RIGHT, Side.LEFT.other)
        assertEquals(PoseLandmark.RIGHT_ANKLE, PoseLandmark.of(Side.RIGHT).ankle)
        val p = PoseFrame(0, List(33) { Landmark(0.5f, 0.25f) }, 200, 100).point(0)
        assertEquals(Vec2(100.0, 25.0), p)
    }

    @Test
    fun syntheticGeneratorMatchesGlyphAngles() {
        // Sanity check of the test generator itself: a 30° knee bend reads as 150°.
        val p = GlyphPose.sym(knee = 30.0)
        val a = JointAngleExtractor().extract(gen.frame(0, p))
        assertEquals(150.0, a.left.knee!!, 0.5)
    }
}
