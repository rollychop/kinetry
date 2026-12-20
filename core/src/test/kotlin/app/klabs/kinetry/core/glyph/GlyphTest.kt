package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.content.GlyphOverride
import app.klabs.kinetry.core.content.GlyphRef
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.geom.Vec2
import app.klabs.kinetry.core.testing.TestContent
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlyphTest {
    private val phases = (0 until 24).map { it / 24.0 }

    private fun dist(a: Vec2, b: Vec2) = (a - b).length

    private fun assertLengths(f: GlyphFigure, label: String) {
        val k = GlyphKinematics
        fun check(a: GlyphPoint, b: GlyphPoint, len: Double) =
            assertEquals(len, dist(f[a], f[b]), 1e-9, "$label ${a.name}-${b.name}")
        check(GlyphPoint.NECK, GlyphPoint.HEAD, k.NECK + k.HEAD_RADIUS)
        check(GlyphPoint.L_SHOULDER, GlyphPoint.L_ELBOW, k.UPPER_ARM)
        check(GlyphPoint.R_SHOULDER, GlyphPoint.R_ELBOW, k.UPPER_ARM)
        check(GlyphPoint.L_ELBOW, GlyphPoint.L_WRIST, k.FOREARM)
        check(GlyphPoint.R_ELBOW, GlyphPoint.R_WRIST, k.FOREARM)
        check(GlyphPoint.L_HIP, GlyphPoint.L_KNEE, k.THIGH)
        check(GlyphPoint.R_HIP, GlyphPoint.R_KNEE, k.THIGH)
        check(GlyphPoint.L_KNEE, GlyphPoint.L_ANKLE, k.SHIN)
        check(GlyphPoint.R_KNEE, GlyphPoint.R_ANKLE, k.SHIN)
        assertEquals(k.TORSO, dist(f[GlyphPoint.NECK], f.pelvis), 1e-9, "$label torso")
        val shoulders = if (f.view == GlyphView.FRONT) 2 * k.SHOULDER_HALF else 0.0
        val hips = if (f.view == GlyphView.FRONT) 2 * k.HIP_HALF else 0.0
        assertEquals(shoulders, dist(f[GlyphPoint.L_SHOULDER], f[GlyphPoint.R_SHOULDER]), 1e-9, "$label shoulders")
        assertEquals(hips, dist(f[GlyphPoint.L_HIP], f[GlyphPoint.R_HIP]), 1e-9, "$label hips")
    }

    @Test
    fun segmentLengthsArePreservedAtEveryPhase() {
        for (a in Archetypes.all) {
            val anim = a.animation()
            for (p in phases) assertLengths(anim.figureAt(p), "${a.id}@$p")
        }
    }

    @Test
    fun interpolatingAnglesKeepsLimbsWhole() {
        // Lerping points would shorten a limb swinging through 180°; lerping angles must not.
        val a = GlyphPose.sym(shoulder = 0.0)
        val b = GlyphPose.sym(shoulder = 180.0)
        val mid = GlyphKinematics.solve(GlyphPose.lerp(a, b, 0.5), GlyphView.SIDE)
        assertLengths(mid, "swing")
        val f = GlyphKinematics.solve(a, GlyphView.SIDE)
        val g = GlyphKinematics.solve(b, GlyphView.SIDE)
        val pointMid = Vec2.mid(f[GlyphPoint.L_WRIST] - f[GlyphPoint.L_SHOULDER], g[GlyphPoint.L_WRIST] - g[GlyphPoint.L_SHOULDER])
        assertTrue(pointMid.length < 0.01, "point lerp collapses the arm; angle lerp doesn't")
    }

    @Test
    fun groundedAndCentred() {
        for (a in Archetypes.all) for (p in phases) {
            val pose = a.animation().poseAt(p)
            val f = GlyphKinematics.solve(pose, a.view)
            val lowest = maxOf(f.points.maxOf { it.y }, f[GlyphPoint.HEAD].y + f.headRadius)
            assertEquals(1.0 - pose.lift, lowest, 1e-9, "${a.id}@$p lowest point")
            val b = f.bounds
            assertEquals(1.0, b.bottom, 1e-9)
            val anchor = a.anchor
            if (anchor != null) {
                assertEquals(0.5, a.animation().figureAt(p)[anchor].x, 1e-9, "${a.id} anchor")
            } else {
                val minX = minOf(f.points.minOf { it.x }, f[GlyphPoint.HEAD].x - f.headRadius)
                val maxX = maxOf(f.points.maxOf { it.x }, f[GlyphPoint.HEAD].x + f.headRadius)
                assertEquals(0.5, (minX + maxX) / 2, 1e-9)
            }
        }
    }

    @Test
    fun feetOnGroundForStandingArchetypes() {
        for (a in Archetypes.all.filter { it.standing }) {
            val anim = a.animation()
            anim.poses.forEachIndexed { i, pose ->
                val f = anim.keyframe(i)
                val ground = 1.0 - pose.lift
                val foot = minOf(abs(f[GlyphPoint.L_ANKLE].y - ground), abs(f[GlyphPoint.R_ANKLE].y - ground))
                assertTrue(foot < 0.03, "${a.id}#$i: nearest ankle ${"%.3f".format(foot)} above ground")
            }
        }
    }

    @Test
    fun levelConstraintsAreMet() {
        for (a in Archetypes.all) a.keyframes.forEachIndexed { i, k ->
            val (p, q) = k.level ?: return@forEachIndexed
            if (k.tilt != 0.0 || k.pins.isNotEmpty()) return@forEachIndexed
            val f = a.animation().keyframe(i)
            assertEquals(f[p].y, f[q].y, 1e-6, "${a.id}#$i ${p.name}/${q.name}")
        }
    }

    @Test
    fun noNaNForAnyExerciseGlyph() {
        for (e in TestContent.repo.exercises) {
            val anim = assertNotNull(Archetypes.forRef(e.glyph), "${e.id}: archetype ${e.glyph.archetype}")
            for (p in phases) {
                val pose = anim.poseAt(p)
                assertTrue(pose.isFinite, e.id)
                val f = anim.figureAt(p)
                assertTrue(f.points.all { it.x.isFinite() && it.y.isFinite() }, e.id)
                assertTrue(!f.angle(anim.archetype.keyAngle).degrees.isNaN(), "${e.id} key angle")
            }
            assertTrue(anim.bounds.width.isFinite() && anim.bounds.height > 0)
        }
    }

    @Test
    fun everyArchetypeIsUsedAndEveryExerciseHasOne() {
        val used = TestContent.repo.exercises.map { it.glyph.archetype }.toSet()
        assertEquals(Archetypes.ids, used, "unused or unknown archetypes")
        assertTrue(Archetypes.all.size >= 25)
        assertEquals(Archetypes.all.size, Archetypes.ids.size, "ids unique")
    }

    @Test
    fun keyAngleAnnotation() {
        val squat = Archetypes.byId("squat")!!.animation()
        assertEquals(180.0, squat.keyframe(0).angle(KeyAngle(GlyphJoint.KNEE)).degrees, 1e-6)
        assertEquals(58.0, squat.keyframe(1).angle(KeyAngle(GlyphJoint.KNEE)).degrees, 1e-6)
        val bridge = Archetypes.byId("bridge")!!.animation().keyframe(0)
        assertEquals(130.0, bridge.angle(KeyAngle(GlyphJoint.HIP)).degrees, 1e-6)
        val press = Archetypes.byId("overhead_press")!!.animation().keyframe(1)
        val m = press.angle(KeyAngle(GlyphJoint.ELBOW, Side.RIGHT))
        assertEquals(176.0, m.degrees, 1e-6)
        assertEquals(press[GlyphPoint.R_ELBOW], m.vertex)
        assertEquals("ELBOW", KeyAngle(GlyphJoint.ELBOW).label)
        val (a, v, c) = KeyAngle(GlyphJoint.SHOULDER, Side.LEFT).points()
        assertEquals(listOf(GlyphPoint.L_HIP, GlyphPoint.L_SHOULDER, GlyphPoint.L_ELBOW), listOf(a, v, c))
    }

    @Test
    fun sideViewArmsNeverCrossTheHead() {
        for (a in Archetypes.all + Archetypes.vignettes) {
            if (a.view != GlyphView.SIDE) continue
            val anim = a.animation()
            for (p in phases) {
                val f = anim.figureAt(p)
                val gap = GlyphKinematics.headGap(f.points.toTypedArray())
                assertTrue(gap > 0.0, "${a.id}@$p arm crosses the head (gap ${"%.3f".format(gap)})")
            }
        }
    }

    @Test
    fun pinnedContactsAreMet() {
        val misses = mutableListOf<String>()
        for (a in Archetypes.all + Archetypes.vignettes) {
            val anim = a.animation()
            a.keyframes.forEachIndexed { i, k ->
                val f = anim.keyframe(i)
                for (pin in k.pins.takeLast(1)) {
                    val miss = (f[pin.end] - (f[pin.to] + pin.offset)).length
                    if (miss >= 0.09) misses += "${a.id}#$i ${pin.end} misses ${pin.to} by ${"%.3f".format(miss)}"
                }
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun treeFootTouchesTheStandingLeg() {
        val f = Archetypes.byId("tree")!!.animation().keyframe(1)
        val d = GlyphKinematics.distToSegment(f[GlyphPoint.R_ANKLE], f[GlyphPoint.L_HIP], f[GlyphPoint.L_KNEE])
        assertTrue(d < 0.04, "tree foot ${"%.3f".format(d)} from the standing thigh")
    }

    @Test
    fun propsAndFeetAreFiniteAndInsideTheBounds() {
        for (a in Archetypes.all + Archetypes.vignettes) {
            val anim = a.animation()
            val b = anim.bounds
            for (p in phases) {
                val f = anim.figureAt(p)
                for (s in anim.props(f)) {
                    val box = s.box
                    assertTrue(listOf(box.left, box.top, box.right, box.bottom).all { it.isFinite() }, a.id)
                    assertTrue(box.left >= b.left - 0.02 && box.right <= b.right + 0.02 && box.bottom <= 1.0 + 1e-6, "${a.id} prop $s outside $b")
                }
                for (ft in f.feet) assertTrue(ft.toe.y <= 1.0 + 1e-6, "${a.id} toe below the floor")
            }
        }
        assertNotNull(Archetypes.vignette("shrug")); assertNotNull(Archetypes.vignette("stand_bottle")); assertNotNull(Archetypes.vignette("welcome"))
        assertNotNull(Archetypes.byId("savasana"))
    }

    @Test
    fun lerpAndPoseAt() {
        val a = GlyphPose.sym(knee = 0.0)
        val b = GlyphPose.sym(knee = 100.0, lift = 0.1)
        assertEquals(50.0, GlyphPose.lerp(a, b, 0.5).lKnee, 1e-9)
        assertEquals(0.05, GlyphPose.lerp(a, b, 0.5).lift, 1e-9)
        assertEquals(b, GlyphPose.lerp(a, b, 2.0))
        assertEquals(a, GlyphPose.lerp(a, b, -1.0))
        val anim = Archetypes.byId("squat")!!.animation()
        assertEquals(anim.poses[0], anim.poseAt(0.0))
        assertEquals(anim.poses[1].lKnee, anim.poseAt(0.5).lKnee, 1e-9)
        assertEquals(anim.poseAt(0.25).lKnee, anim.poseAt(1.25).lKnee, 1e-9)
        // Sine easing: a quarter of the way through a leg is behind linear.
        assertTrue(anim.poseAt(0.125).lKnee < anim.poseAt(0.125, ease = false).lKnee)
        val burpee = Archetypes.byId("burpee")!!.animation()
        assertEquals(4, burpee.poses.size)
        assertEquals(burpee.poses[2].lHip, burpee.poseAt(0.5).lHip, 1e-9)
    }

    @Test
    fun withMirroredAndOverrides() {
        val p = GlyphPose.sym(shoulder = 10.0).with(mapOf("l_knee" to 45.0, "torso" to 5.0, "bogus" to 1.0))
        assertEquals(45.0, p.lKnee); assertEquals(0.0, p.rKnee); assertEquals(5.0, p.torso)
        assertEquals(p, p.mirrored().mirrored())
        assertEquals(45.0, p.mirrored().rKnee)
        assertEquals(-5.0, p.mirrored().torso)
        val ref = GlyphRef("squat", listOf(GlyphOverride(mapOf("l_shoulder" to 40.0)), GlyphOverride(mapOf("l_shoulder" to 50.0), frames = listOf(1))))
        val anim = Archetypes.forRef(ref)!!
        assertEquals(40.0, anim.poses[0].lShoulder)
        assertEquals(50.0, anim.poses[1].lShoulder, "later overrides win")
        assertNull(Archetypes.forRef(GlyphRef("nope")))
        assertEquals(GlyphPose.KEYS.size, GlyphPose.KEYS.toSet().size)
    }

    @Test
    fun levelRotatesTheWholeFigure() {
        val tilted = GlyphPose.sym(torso = 50.0, shoulder = 50.0)
        val lv = GlyphKinematics.level(tilted, GlyphView.SIDE, GlyphPoint.L_WRIST, GlyphPoint.L_ANKLE)
        val f = GlyphKinematics.solve(lv, GlyphView.SIDE)
        assertEquals(f[GlyphPoint.L_WRIST].y, f[GlyphPoint.L_ANKLE].y, 1e-9)
        assertEquals(tilted.lShoulder, lv.lShoulder, "only the torso changes")
        // Same point twice: unchanged.
        assertEquals(tilted, GlyphKinematics.level(tilted, GlyphView.SIDE, GlyphPoint.L_HIP, GlyphPoint.L_HIP))
    }

    @Test
    fun fitPlacesFigureInCanvas() {
        val anim = Archetypes.byId("lunge")!!.animation()
        val fig = anim.keyframe(1)
        val fit = fig.fit(300.0, 200.0, 10.0, anim.bounds)
        assertEquals(190.0, fit.groundY, 1e-9)
        val minX = fit.points.minOf { it.x } - 0.0
        val maxX = fit.points.maxOf { it.x }
        assertTrue(minX >= 10.0 - 1e-6 && maxX <= 290.0 + 1e-6)
        assertTrue(fit.points.all { it.y <= 190.0 + 1e-9 && it.y >= 10.0 - fit.headRadius - 1e-6 })
        assertEquals(GlyphKinematics.HEAD_RADIUS * fit.scale, fit.headRadius, 1e-9)
        // Uniform scale: a thigh keeps its length ratio.
        val (h, k) = fit.endpoints(Segment.L_THIGH)
        assertEquals(GlyphKinematics.THIGH * fit.scale, (h - k).length, 1e-9)
        assertEquals(fig.angle(anim.archetype.keyAngle).degrees, fit.angle(anim.archetype.keyAngle).degrees, 1e-9)
        val vx = fit.angle(KeyAngle(GlyphJoint.KNEE)).vertex
        assertTrue((fit[GlyphPoint.L_KNEE] - vx).length < 1e-9)
    }

    @Test
    fun drawingHelpers() {
        val side = Archetypes.byId("squat")!!.animation().keyframe(0)
        assertTrue(side.isNear(Side.LEFT) && !side.isNear(Side.RIGHT) && side.isNear(null))
        assertTrue(Segment.SHOULDERS !in side.segments)
        val front = Archetypes.byId("goddess")!!.animation().keyframe(0)
        assertTrue(front.isNear(Side.RIGHT))
        assertTrue(Segment.SHOULDERS in front.segments)
        assertEquals(12, Segment.entries.size)
        Archetypes.all.forEach { assertTrue(it.working.isNotEmpty(), it.id) }
    }

    @Test
    fun archetypeNeedsTwoToFourKeyframes() {
        val k = GlyphKeyframe(GlyphPose())
        assertFailsWith<IllegalArgumentException> {
            GlyphArchetype("x", GlyphView.SIDE, listOf(k), KeyAngle(GlyphJoint.HIP), emptySet())
        }
        assertFailsWith<IllegalArgumentException> {
            GlyphArchetype("x", GlyphView.SIDE, List(5) { k }, KeyAngle(GlyphJoint.HIP), emptySet())
        }
    }
}
