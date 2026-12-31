package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.motion.Bake
import app.klabs.kinetry.motion.MoveBaker
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Packs P2 review, fix round 1 (reviews/3d-packs-p2-review.md): the female LOD1 push-up arm fixed at its source, the
 * baker's bridge an allow-list, and the generator's poses independent of what it played before.
 */
class GeneratorFixRound1Test {
    private val variants = listOf("f" to 0, "f" to 1, "m" to 0, "m" to 1)

    private fun frame(sx: String, lod: Int) = BodyFrame.of(H3dPacks.mesh(sx, lod), sx)

    /**
     * The push-up family's top put the female LOD1's left wrist out of its arm's reach (the solve averaged both arms),
     * so the arm locked straight and snapped bent as she went down (~1,900 deg/s). Now each arm keeps its own reach:
     * no move on any body needs a bridge.
     */
    @Test fun noMoveOnAnyBodyNeedsABridge() {
        H3dPacks.require()
        val bridged = ArrayList<String>()
        for ((sx, lod) in variants) {
            val fr = frame(sx, lod)
            for (mv in Bake.moves().first) MoveBaker.glitchReport(mv, fr).forEach { bridged += "${mv.id} ${Bake.variant(sx, lod)}: $it" }
        }
        assertTrue(bridged.isEmpty(), bridged.joinToString("\n"))
        assertTrue(MoveBaker.ALLOWED_BRIDGES.isEmpty())
    }

    /** Every wrist and ankle target in reach (the IK never clamps a limb straight short of its target). */
    @Test fun noLimbTargetIsOutOfReach() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val fr = frame(sx, lod)
            for (mv in Bake.moves().first) {
                val mo = Motion3d(fr); val p = Pose3d()
                var worst = 0.0
                for (i in 0 until 1000) { mo.evaluate(mv, mv.period * i / 1000, p); worst = maxOf(worst, mo.ikMiss) }
                if (worst > MISS_MAX) fails += "$sx$lod ${mv.id}: a limb misses its target by ${"%.3f".format(worst * 1000)} mm"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** The female LOD1 push-up's left elbow leaves the top already bent and bends on smoothly (was: straight, then a snap). */
    @Test fun theFemaleLod1PushUpsLeftElbowBendsSmoothlyFromTheTop() {
        H3dPacks.require()
        val mo = Motion3d(frame("f", 1)); val p = Pose3d()
        for (mv in listOf(PushClips.PUSH_UP, PushClips.KNEE_PUSH_UP, PushClips.CLOSE_GRIP)) {
            var prev = Double.NaN; var prevRate = Double.NaN; var peakAccel = 0.0
            val dt = 0.001
            var t = 0.0
            while (t < mv.period) {
                mo.evaluate(mv, t, p)
                val e = elbow(mo, Motion3d.ARM_L, Motion3d.ELBOW_L, Motion3d.WRIST_L)
                assertTrue(e > 5.5, "${mv.id} at $t: left elbow $e deg (locked straight)")
                if (!prev.isNaN()) {
                    val rate = (e - prev) / dt
                    if (!prevRate.isNaN()) peakAccel = maxOf(peakAccel, abs(rate - prevRate) / dt)
                    prevRate = rate
                }
                prev = e
                t += dt
            }
            assertTrue(peakAccel <= mv.maxAccel, "${mv.id}: left elbow accel $peakAccel deg/s^2 (bound ${mv.maxAccel})")
        }
    }

    private fun elbow(mo: Motion3d, a: Int, e: Int, w: Int): Double {
        val j = mo.joints
        var dot = 0.0; var nu = 0.0; var nf = 0.0
        for (k in 0 until 3) {
            val u = j[3 * e + k] - j[3 * a + k]; val f = j[3 * w + k] - j[3 * e + k]
            dot += u * f; nu += u * u; nf += f * f
        }
        return Math.toDegrees(Math.acos((dot / Math.sqrt(nu * nf)).coerceIn(-1.0, 1.0)))
    }

    /** The baker fails on a solver glitch that the allow-list doesn't name (a wrong IK branch is never smoothed silently). */
    @Test fun aGlitchNotOnTheAllowListFailsAndAListedOnePasses() {
        val n = 4096
        val rot = Array(Pose3d.N) { DoubleArray(9 * n).also { r -> for (i in 0 until n) H3.identity(r, 9 * i) } }
        // the left forearm (logical joint elbow_l) spins half a turn in 8 samples and stops dead, later back again
        val j = KMesh.LOGICAL.indexOf("elbow_l")
        for (i in 0 until n) {
            val f = ((i - 1000) / 8.0).coerceIn(0.0, 1.0) - ((i - 3000) / 8.0).coerceIn(0.0, 1.0)
            H3.rodrigues(0.0, 1.0, 0.0, Math.PI * f, rot[j], 9 * i)
        }
        val found = MoveBaker.glitches("probe", 3.2, 2000.0, rot, n)
        assertEquals(listOf(j), found.map { it.first }.distinct())
        assertEquals(listOf("probe/f_lod1/elbow_l"), MoveBaker.unlisted("probe", "f_lod1", found))
        assertTrue(MoveBaker.unlisted("probe", "f_lod1", found, setOf("probe/f_lod1/elbow_l")).isEmpty())
        // the same glitch on another body or LOD is not covered by that entry
        assertEquals(listOf("probe/f/elbow_l"), MoveBaker.unlisted("probe", "f", found, setOf("probe/f_lod1/elbow_l")))
    }

    /**
     * One generator reused across every move, in the pack's order and then shuffled, gives exactly the poses a fresh
     * one gives (the P2 review saw a reused one differ by up to 10.7 mm on a leg; now a new move starts clean).
     */
    @Test fun theGeneratorsPosesDoNotDependOnWhatItPlayedBefore() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in listOf("f" to 1, "m" to 0)) {
            val fr = frame(sx, lod)
            val moves = Bake.moves().first
            val reused = Motion3d(fr); val pa = Pose3d(); val pb = Pose3d()
            for (order in listOf(moves, moves.shuffled(java.util.Random(7)), moves.reversed())) for (mv in order) {
                val fresh = Motion3d(fr)
                var worst = 0.0
                for (i in 0 until 150) {
                    // out of order within the move too (a scrub)
                    val t = mv.period * ((i * 0.6180339887) % 1.0)
                    fresh.evaluate(mv, t, pa); reused.evaluate(mv, t, pb)
                    for (k in pa.rot.indices) worst = maxOf(worst, abs(pa.rot[k] - pb.rot[k]))
                    for (k in 0 until 3) worst = maxOf(worst, abs(pa.root[k] - pb.root[k]))
                }
                if (worst > 1e-9) fails += "$sx$lod ${mv.id}: a reused generator differs by $worst"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    companion object {
        /** A limb may fall this short of its target (m): rounding only. */
        const val MISS_MAX = 1e-6
    }
}
