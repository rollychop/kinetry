package app.klabs.kinetry.core.human3d

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A Kotlin port of tools/human3d/poses.pose for the fixture poses (globals per logical joint from rest joints). */
object PoseKeys {
    val FIXTURE = listOf("knee145", "hipflex125", "hipabd45", "elbow145", "shabd170", "shflex170", "pron90", "squat")

    private fun rod(ax: DoubleArray, deg: Double): DoubleArray = DoubleArray(9).also { H3.rodrigues(ax[0], ax[1], ax[2], deg * H3.DEG, it, 0) }
    private fun mulv(m: DoubleArray, v: DoubleArray) = DoubleArray(3).also { H3.apply(m, 0, v, 0, it, 0) }
    private fun mulm(a: DoubleArray, b: DoubleArray) = DoubleArray(9).also { H3.mul(a, 0, b, 0, it, 0) }
    private fun swing(u: DoubleArray, v: DoubleArray) = DoubleArray(9).also { H3.swing(u[0], u[1], u[2], v[0], v[1], v[2], it, 0) }
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private val X = doubleArrayOf(1.0, 0.0, 0.0)
    private val Y = doubleArrayOf(0.0, 1.0, 0.0)
    private val Z = doubleArrayOf(0.0, 0.0, 1.0)
    private val DOWN = doubleArrayOf(0.0, -1.0, 0.0)

    fun pose(name: String, skel: Skeleton): Pose3d {
        val rest = Array(Pose3d.N) { DoubleArray(3).also { r -> skel.restJoint(it, r, 0) } }
        fun dir(a: String, b: String): DoubleArray {
            val p = rest[Pose3d.index(a)]; val q = rest[Pose3d.index(b)]
            val d = doubleArrayOf(q[0] - p[0], q[1] - p[1], q[2] - p[2])
            val n = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            return doubleArrayOf(d[0] / n, d[1] / n, d[2] / n)
        }
        val out = Pose3d()
        fun set(j: String, m: DoubleArray) = out.set(Pose3d.index(j), m)
        for (s in listOf("l", "r")) {
            val sg = if (s == "l") 1.0 else -1.0
            val thigh = dir("hip_$s", "knee_$s"); val shin = dir("knee_$s", "ankle_$s")
            val upper = dir("arm_$s", "elbow_$s"); val fore = dir("elbow_$s", "wrist_$s")
            when (name) {
                "knee145" -> { set("hip_$s", swing(thigh, DOWN)); set("knee_$s", swing(shin, mulv(rod(X, 145.0), DOWN))) }
                "hipflex125" -> set("hip_$s", swing(thigh, mulv(rod(X, -125.0), DOWN)))
                "hipabd45" -> set("hip_$s", swing(thigh, doubleArrayOf(sg * sin(45 * H3.DEG), -cos(45 * H3.DEG), 0.0)))
                "elbow145" -> set("elbow_$s", swing(fore, mulv(rod(cross(upper, Z), 145.0), upper)))
                "shabd170" -> {
                    val t = doubleArrayOf(sg * sin(170 * H3.DEG), -cos(170 * H3.DEG), 0.0)
                    set("arm_$s", swing(upper, t)); set("elbow_$s", swing(fore, t))
                }
                "shflex170" -> {
                    val t = mulv(rod(X, -170.0), DOWN)
                    set("arm_$s", swing(upper, t)); set("elbow_$s", swing(fore, t))
                }
                "pron90" -> set("wrist_$s", rod(fore, sg * 90))
                "knee0" -> { set("hip_$s", swing(thigh, DOWN)); set("knee_$s", swing(shin, DOWN)) }
                "elbow0" -> set("elbow_$s", swing(fore, upper))
                "squat" -> {
                    val yaw = rod(Y, sg * 15)
                    val thT = mulv(yaw, mulv(rod(X, -100.0), DOWN))
                    val shT = mulv(yaw, doubleArrayOf(0.0, -cos(35 * H3.DEG), -sin(35 * H3.DEG)))
                    set("hip_$s", swing(thigh, thT)); set("knee_$s", swing(shin, shT)); set("ankle_$s", yaw)
                    set("arm_$s", swing(upper, Z)); set("elbow_$s", swing(fore, Z))
                }
                else -> error(name)
            }
        }
        if (name == "squat") {
            set("pelvis", rod(X, 20.0)); set("spine1", rod(X, 32.0)); set("spine2", rod(X, 40.0)); set("spine3", rod(X, 40.0))
            set("neck", rod(X, 15.0)); set("head", DoubleArray(9).also { H3.identity(it) })
        }
        return out
    }
}
