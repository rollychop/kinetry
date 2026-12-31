package app.klabs.kinetry.core.human3d

import org.junit.Assume.assumeTrue
import org.junit.Test

/** Debug only (H3D_DEBUG=1): software sheets of the B1 moves (build/m3-preview/<id>-<body>.png) and their numbers. */
class B1PreviewTest {
    @Test fun sheets() {
        assumeTrue(System.getenv("H3D_DEBUG") == "1")
        H3dPacks.require()
        val only = System.getenv("B1_ONLY")?.split(",")?.toSet()
        for (sx in listOf("f", "m")) {
            val mesh = H3dPacks.mesh(sx, System.getenv("B1_LOD")?.toInt() ?: 0)
            for (mv in YogaClips.ALL) {
                if (only != null && mv.id !in only) continue
                val z = System.getenv("B1_ZOOM")?.toDouble() ?: 1.0
                M3Preview.sheet(mesh, sx, mv, doubleArrayOf(mv.stillTime(), 0.0), yawList = doubleArrayOf(0.0, 90.0, 35.0, 180.0, -90.0),
                    focus = if (System.getenv("B1_JOINT") != null) { mo -> val q = System.getenv("B1_JOINT")!!.toInt(); doubleArrayOf(mo.joints[3 * q], mo.joints[3 * q + 1], mo.joints[3 * q + 2]) } else if (z > 1.0) { mo -> doubleArrayOf((0 until 22).sumOf { mo.joints[3 * it] } / 22, 0.22, (0 until 22).sumOf { mo.joints[3 * it + 2] } / 22) } else null, zoom = z)
                val body = app.klabs.kinetry.core.render3d.GenBody(mesh, sx)
                body.update(mv, mv.stillTime())
                val j = body.motion.joints
                fun ang(a: Int, b: Int, c: Int): Double {
                    val u = DoubleArray(3) { j[3 * a + it] - j[3 * b + it] }; val v = DoubleArray(3) { j[3 * c + it] - j[3 * b + it] }
                    val d = (u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) / Math.sqrt((u[0] * u[0] + u[1] * u[1] + u[2] * u[2]) * (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]))
                    return Math.toDegrees(kotlin.math.acos(d.coerceIn(-1.0, 1.0)))
                }
                var low = 1e9
                val p = body.deformer.positions
                for (i in 0 until p.size / 3) low = minOf(low, p[3 * i + 1])
                if (System.getenv("B1_JOINTS") == "1") for (q in 0 until 22) println("   j $q ${"%.3f %.3f %.3f".format(j[3 * q], j[3 * q + 1], j[3 * q + 2])}")
                // lowest skin point per mesh segment
                for (tt in if (System.getenv("B1_SEG") == "1") doubleArrayOf(0.0, mv.stillTime()) else DoubleArray(0)) {
                    body.update(mv, tt)
                    val lowSeg = HashMap<String, Double>()
                    for (i in 0 until p.size / 3) {
                        var bb = 0; var bw = -1.0
                        for (q in 0 until 4) if (mesh.weights[4 * i + q] > bw) { bw = mesh.weights[4 * i + q]; bb = mesh.joints[4 * i + q] }
                        var x = bb
                        while (x >= 0 && KMesh.LOGICAL.none { mesh.logicalBone(it) == x }) x = mesh.bones[x].parent
                        val sname = KMesh.LOGICAL.firstOrNull { mesh.logicalBone(it) == x } ?: "?"
                        lowSeg[sname] = minOf(lowSeg[sname] ?: 9.0, p[3 * i + 1])
                    }
                    println("   low t=$tt " + lowSeg.entries.sortedBy { it.value }.joinToString { "${it.key} ${"%.0f".format(it.value * 1000)}" })
                }
                run {
                    var mm = 0.0; var eMin = 999.0; var eMax = -1.0; var kMin = 999.0; var kMax = -1.0
                    for (i in 0 until 120) {
                        body.update(mv, mv.period * i / 120)
                        mm = maxOf(mm, body.motion.ikMiss)
                        for (q in listOf(7 to 9, 11 to 13)) { val e = 180 - ang(q.first, q.first + 1, q.second); eMin = minOf(eMin, e); eMax = maxOf(eMax, e) }
                        for (q in listOf(14, 18)) { val kk = 180 - ang(q, q + 1, q + 2); kMin = minOf(kMin, kk); kMax = maxOf(kMax, kk) }
                    }
                    println("   loop ${mv.id} $sx: ikMiss max ${"%.2f".format(mm * 1000)} mm, elbow ${"%.0f".format(eMin)}..${"%.0f".format(eMax)}, knee ${"%.0f".format(kMin)}..${"%.0f".format(kMax)}")
                    body.update(mv, mv.stillTime())
                }
                println("b1 $sx ${mv.id}: knee ${"%.0f".format(180 - ang(14, 15, 16))}/${"%.0f".format(180 - ang(18, 19, 20))} elbow ${"%.0f".format(180 - ang(7, 8, 9))}/${"%.0f".format(180 - ang(11, 12, 13))} " +
                    "ikMiss ${"%.2f".format(body.motion.ikMiss * 1000)} mm, low ${"%.2f".format(low * 1000)} mm, pelvis y ${"%.3f".format(j[1])}")
            }
        }
    }
}
