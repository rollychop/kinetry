package app.klabs.kinetry.core.glyph

import app.klabs.kinetry.core.geom.Vec2
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Raised arms clear the head by moving beside the face, not by throwing the head back (UI recheck minor). */
class GlyphHeadTest {
    private fun sideFrames() = (Archetypes.all + Archetypes.vignettes).filter { it.view == GlyphView.SIDE }
        .flatMap { a -> a.animation().poses.mapIndexed { i, p -> "${a.id}#$i" to p } }

    @Test
    fun uprightFiguresTiltTheHeadLittleIfAtAll() {
        for ((id, p) in sideFrames().filter { abs(it.second.torso) <= 40 }) {
            val tilt = GlyphKinematics.clearHead(p, display = true).neck - p.neck
            assertTrue("$id tilts the head $tilt°", abs(tilt) <= 12.0)
        }
    }

    @Test
    fun uprightFiguresWithArmsOverheadKeepTheArmsOutOfTheHead() {
        val raised = sideFrames().filter { (_, p) ->
            abs(p.torso) <= 40 && (p.lShoulder - p.torso > 140 || p.rShoulder - p.torso > 140)
        }
        assertTrue("expected some arms-overhead frames", raised.size >= 6)
        for ((id, p) in raised) {
            val cleared = GlyphKinematics.clearHead(p, display = true)
            val gap = GlyphKinematics.headGap(GlyphKinematics.raw(cleared, GlyphView.SIDE, display = true))
            assertTrue("$id: arm crosses the head (gap $gap)", gap > 0.0)
            assertTrue("$id: head tilted ${cleared.neck - p.neck}", abs(cleared.neck - p.neck) <= 6.0)
        }
    }

    @Test
    fun overheadArmsStartAtTheShoulderOnTheTorso() {
        val pose = GlyphPose(lShoulder = 170.0, rShoulder = 170.0)
        val f = GlyphKinematics.solve(pose, GlyphView.SIDE, display = true)
        val neck = f[GlyphPoint.NECK]
        val sh = f[GlyphPoint.L_SHOULDER]
        // The shoulder stays on the torso line (straight below the neck when upright).
        assertTrue(abs(sh.x - neck.x) < 1e-9)
        // The upper arm keeps its length, and the elbow sits in front of the face.
        assertTrue(abs((f[GlyphPoint.L_ELBOW] - sh).length - GlyphKinematics.UPPER_ARM) < 1e-9)
        assertTrue(f[GlyphPoint.L_ELBOW].x > f[GlyphPoint.HEAD].x + GlyphKinematics.HEAD_RADIUS)
    }

    @Test
    fun eaglesWrappedFootHooksBehindTheStandingCalf() {
        val anim = Archetypes.byId("eagle")!!.animation()
        for (i in anim.poses.indices) {
            val f = anim.keyframe(i)
            val d = (f[GlyphPoint.R_ANKLE] - (f[GlyphPoint.L_ANKLE] + Vec2(-0.04, -0.1))).length
            assertTrue("eagle#$i far foot floats ($d)", d < 0.03)
        }
    }
}
