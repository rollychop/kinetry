package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.PosedBody
import org.junit.Ignore
import org.junit.Test
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * Packs P3 batch B1 critical review (reviews/3d-b1-review.md): form and contact checks on what the app plays (the baked
 * file through [PosedBody]), both bodies at both LODs. Each @Ignore names its finding; the fixer un-ignores it.
 */
class B1ReviewTest {
    private val variants = listOf("f" to 0, "f" to 1, "m" to 0, "m" to 1)
    private val b1 = listOf("corpse_pose", "child_pose", "cat_cow", "supine_twist", "mountain_pose", "seated_forward_fold",
        "tree_pose", "downward_dog", "triangle_pose", "warrior_2")

    private fun j(p: DoubleArray, k: Int) = doubleArrayOf(p[3 * k], p[3 * k + 1], p[3 * k + 2])
    private fun horiz(a: DoubleArray, b: DoubleArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[2] - b[2]) * (a[2] - b[2]))
    private fun dist(a: DoubleArray, b: DoubleArray) = sqrt((0 until 3).sumOf { (a[it] - b[it]) * (a[it] - b[it]) })

    /** Per vertex: the KMesh.LOGICAL index of the logical bone that owns it (its main bone or the nearest logical parent). */
    private fun owners(mesh: KMesh) = IntArray(mesh.vertexCount) { v ->
        var best = 0; var bw = -1.0
        for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k].toDouble(); best = mesh.joints[4 * v + k] }
        var x = best
        while (x >= 0 && KMesh.LOGICAL.none { mesh.logicalBone(it) == x }) x = mesh.bones[x].parent
        if (x < 0) -1 else KMesh.LOGICAL.indexOfFirst { mesh.logicalBone(it) == x }
    }

    /**
     * R-M1 (must): cat-cow's catalog cue is "Hands under shoulders" (Yoga Journal / Yoga International tabletop: wrists
     * under the shoulders). The baked move puts each wrist 0.24 m from its shoulder (seen from above), the hands about
     * twice shoulder width apart (0.73 m f / 0.78 m m against 0.34 / 0.40 m shoulders).
     */
    @Ignore("B1 review R-M1: cat-cow hands are not under the shoulders")
    @Test fun catCowHandsAreUnderTheShoulders() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val body = PosedBody(H3dPacks.mesh(sx, lod), sx)
            val m = GateMoves.load("cat_cow", sx, lod)
            var worst = 0.0
            for (i in 0 until 48) {
                body.update(m, m.period * i / 48)
                val p = body.joints
                worst = max(worst, horiz(j(p, Motion3d.WRIST_L), j(p, Motion3d.ARM_L)))
                worst = max(worst, horiz(j(p, Motion3d.WRIST_R), j(p, Motion3d.ARM_R)))
            }
            println("cat_cow $sx$lod: wrist to shoulder ${"%.0f".format(worst * 1000)} mm (seen from above)")
            if (worst > HANDS_UNDER_M) fails += "$sx$lod: a wrist is ${"%.0f".format(worst * 1000)} mm from under its shoulder"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /**
     * R-M2 (must): every contact a B1 move claims ([Move3d.contacts]: a planted hand, a knee, a foot, the seat, the back,
     * the head, a shin) rests on the floor: that part's lowest skin is within [CONTACT_M] of it. Today corpse pose's hands
     * float 19-38 mm (palms up, HAND_L/HAND_R claimed), and the supine twist's right knee (KNEE_R claimed) is 135-172 mm up
     * with its hands 3-23 mm up.
     */
    @Ignore("B1 review R-M2: claimed contacts float (corpse hands, supine twist knee and hands)")
    @Test fun everyClaimedContactRestsOnTheFloor() {
        H3dPacks.require()
        val parts = listOf(
            Move3d.HAND_L to listOf("wrist_l"), Move3d.HAND_R to listOf("wrist_r"),
            Move3d.KNEE_L to listOf("knee_l"), Move3d.KNEE_R to listOf("knee_r"),
            Move3d.FOOT_L to listOf("ankle_l"), Move3d.FOOT_R to listOf("ankle_r"),
            PoseMove.SEAT_ON to listOf("pelvis", "hip_l", "hip_r"), PoseMove.BACK_ON to listOf("spine3", "clav_l", "clav_r"),
            PoseMove.HEAD_ON to listOf("head"), PoseMove.SHIN_L_ON to listOf("knee_l"), PoseMove.SHIN_R_ON to listOf("knee_r"),
        )
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val own = owners(mesh)
            val body = PosedBody(mesh, sx)
            for (id in b1) {
                val m = GateMoves.load(id, sx, lod)
                val t = m.stillTime()
                body.update(m, t)
                val bits = m.contacts(t)
                val low = DoubleArray(KMesh.LOGICAL.size) { Double.MAX_VALUE }
                val v = body.vertices
                for (k in 0 until mesh.vertexCount) { val o = own[k]; if (o >= 0) low[o] = minOf(low[o], v[6 * k + 1].toDouble()) }
                for ((bit, names) in parts) {
                    if (bits and bit == 0) continue
                    val l = names.minOf { low[KMesh.LOGICAL.indexOf(it)] }
                    if (l > CONTACT_M) fails += "$sx$lod $id: contact ${names.first()} claimed, its skin ${"%.0f".format(l * 1000)} mm over the floor"
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /**
     * R-M3 (must): child's pose as the app's own steps ("Kneel with big toes together, knees apart"; "rest them by the
     * feet"): the big toes meet (toe joints <= [TOES_TOGETHER_M] apart; today 0.29-0.31 m), and arms resting back by the
     * feet stay beside the body (each wrist no more than [ARM_OUT_M] outside its shoulder; today the wrists are 0.66-0.72 m
     * apart, splayed out past the knees).
     */
    @Ignore("B1 review R-M3: child's pose feet apart and arms splayed")
    @Test fun childPoseBigToesTogetherArmsBesideTheBody() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val body = PosedBody(H3dPacks.mesh(sx, lod), sx)
            val m = GateMoves.load("child_pose", sx, lod)
            body.update(m, m.stillTime())
            val p = body.joints
            val toes = dist(j(p, Motion3d.TOE_L), j(p, Motion3d.TOE_R))
            val out = maxOf(kotlin.math.abs(p[3 * Motion3d.WRIST_L]) - kotlin.math.abs(p[3 * Motion3d.ARM_L]),
                kotlin.math.abs(p[3 * Motion3d.WRIST_R]) - kotlin.math.abs(p[3 * Motion3d.ARM_R]))
            println("child_pose $sx$lod: toes ${"%.0f".format(toes * 1000)} mm apart, wrist outside shoulder ${"%.0f".format(out * 1000)} mm")
            if (toes > TOES_TOGETHER_M) fails += "$sx$lod: big toes ${"%.0f".format(toes * 1000)} mm apart"
            if (out > ARM_OUT_M) fails += "$sx$lod: a wrist ${"%.0f".format(out * 1000)} mm outside its shoulder"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    companion object {
        /** A wrist this close (m, seen from above) to its shoulder is "under" it (a hand's length of give). */
        const val HANDS_UNDER_M = 0.08
        /** The skin this close to the floor (m) touches it: MoveGatesTest.CONTACT_M. */
        const val CONTACT_M = 0.006
        /** Big toes together: toe joints (mid-foot) at most this far apart (m). */
        const val TOES_TOGETHER_M = 0.12
        /** Arms back by the feet: a wrist at most this far (m) outside its shoulder, sideways. */
        const val ARM_OUT_M = 0.10
    }
}
