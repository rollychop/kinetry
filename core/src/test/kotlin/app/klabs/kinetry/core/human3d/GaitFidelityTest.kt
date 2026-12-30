package app.klabs.kinetry.core.human3d

import org.junit.Test
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * The played walk and jog against their Bath averages (Plan v2 R12), on the motion fixtures (no packs). The legs play
 * the data's hip and knee angles on our leg, the pelvis and the planted feet fitted over the whole cycle
 * ([GaitSolver]): the knee and the hip within 3 deg RMS of the data over the stride (each leg), the swing's peak knee
 * flexion within 4 deg of the data's and at the same time of the stride (within 2 %), and the walk at its 5 km/h
 * scaled to the body's leg (within 10 %). Each arm swings opposite its own leg
 * (M3BreakTest.gaitArmsSwingOppositeTheirLegAndStayOffTheMidline); smoothness, contact and the belt's slide are
 * M3MovesTest's.
 */
class GaitFidelityTest {
    private fun deg(x: Double) = Math.toDegrees(x)

    @Test fun playedGaitFollowsItsData() {
        val fails = ArrayList<String>()
        for (sx in listOf("f", "m")) for (move in listOf(GaitMove.WALK, GaitMove.JOG)) {
            val mo = Motion3d(BodyFrameTest.load(sx))
            val pose = Pose3d()
            val n = 200
            val sq = DoubleArray(4)
            val pk = Array(4) { DoubleArray(n) }; val dk0 = Array(4) { DoubleArray(n) }
            for (i in 0 until n) {
                val t = move.period * i / n
                mo.evaluate(move, t, pose)
                val j = mo.joints; val g = mo.globals
                for (sd in 0 until 2) {
                    val o = if (sd == 0) 0 else 4
                    val h = Motion3d.HIP_L + o; val k = Motion3d.KNEE_L + o; val a = Motion3d.ANKLE_L + o
                    val tx = j[3 * k] - j[3 * h]; val ty = j[3 * k + 1] - j[3 * h + 1]; val tz = j[3 * k + 2] - j[3 * h + 2]
                    val sxv = j[3 * a] - j[3 * k]; val sy = j[3 * a + 1] - j[3 * k + 1]; val sz = j[3 * a + 2] - j[3 * k + 2]
                    val knee = deg(acos(((tx * sxv + ty * sy + tz * sz) / sqrt((tx * tx + ty * ty + tz * tz) * (sxv * sxv + sy * sy + sz * sz))).coerceIn(-1.0, 1.0)))
                    // hip flexion in the pelvis's sagittal plane: the thigh's angle forward of the pelvis's down axis
                    val p = 9 * Motion3d.PELVIS
                    val dnx = -g[p + 1]; val dny = -g[p + 4]; val dnz = -g[p + 7]
                    val fwx = g[p + 2]; val fwy = g[p + 5]; val fwz = g[p + 8]
                    val hip = deg(atan2(tx * fwx + ty * fwy + tz * fwz, tx * dnx + ty * dny + tz * dnz))
                    val side = if (sd == 0) "l" else "r"
                    val dk = knee - move.gait.at("knee_flex_$side", t); val dh = hip - move.gait.at("hip_flex_$side", t)
                    sq[sd] += dk * dk / n; sq[2 + sd] += dh * dh / n
                    pk[sd][i] = knee; dk0[sd][i] = move.gait.at("knee_flex_$side", t); pk[2 + sd][i] = hip; dk0[2 + sd][i] = move.gait.at("hip_flex_$side", t)
                }
            }
            val kneeRms = maxOf(sqrt(sq[0]), sqrt(sq[1])); val hipRms = maxOf(sqrt(sq[2]), sqrt(sq[3]))
            for (q in 0 until 4) {
                val bias = (0 until n).sumOf { pk[q][it] - dk0[q][it] } / n
                val rmsD = sqrt((0 until n).sumOf { (pk[q][it] - dk0[q][it] - bias).let { d -> d * d } } / n)
                println("  $sx ${move.id} ${listOf("knee L", "knee R", "hip L", "hip R")[q]}: bias ${"%.1f".format(bias)}, rms after bias ${"%.1f".format(rmsD)}, played ${"%.0f".format(pk[q].min())}..${"%.0f".format(pk[q].max())}, data ${"%.0f".format(dk0[q].min())}..${"%.0f".format(dk0[q].max())}")
            }
            mo.evaluate(move, 0.5 * move.period, pose)
            val speed = mo.groundShift / (0.5 * move.period)
            println("gait fidelity $sx ${move.id}: knee RMS ${"%.2f".format(kneeRms)} deg, hip RMS ${"%.2f".format(hipRms)} deg, belt ${"%.2f".format(speed * 3.6)} km/h")
            if (kneeRms > RMS_MAX) fails += "$sx ${move.id}: knee RMS $kneeRms deg from the data (max $RMS_MAX)"
            if (hipRms > RMS_MAX) fails += "$sx ${move.id}: hip RMS $hipRms deg from the data (max $RMS_MAX)"
            for (q in 0 until 2) {
                val ip = pk[q].indices.maxBy { pk[q][it] }; val id = dk0[q].indices.maxBy { dk0[q][it] }
                var dt = kotlin.math.abs(ip - id).toDouble() / n; if (dt > 0.5) dt = 1 - dt
                println("  $sx ${move.id} swing knee ${"LR"[q]}: peak ${"%.0f".format(pk[q][ip])} at ${"%.2f".format(ip.toDouble() / n)}, data ${"%.0f".format(dk0[q][id])} at ${"%.2f".format(id.toDouble() / n)}")
                if (kotlin.math.abs(pk[q][ip] - dk0[q][id]) > 4) fails += "$sx ${move.id}: swing knee peak ${pk[q][ip]} vs the data's ${dk0[q][id]}"
                if (dt > 0.02) fails += "$sx ${move.id}: swing knee peak ${dt * 100} % of the stride from the data's"
            }
            if (move === GaitMove.WALK) {
                val legs = BodyFrameTest.load(sx).let { f -> val r = DoubleArray(3); f.rest(Motion3d.HIP_L, r, 0); r[1] - f.soleYL }
                val want = 5.0 / 3.6 * legs / move.gait.legLength
                if (kotlin.math.abs(speed / want - 1) > 0.10) fails += "$sx walk: belt ${speed * 3.6} km/h, the data's 5 km/h at this leg is ${want * 3.6}"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    private companion object {
        /** The R12 target: knee and hip within this RMS (deg) of the data, each leg, both bodies, walk and jog. */
        const val RMS_MAX = 3.0
    }
}
