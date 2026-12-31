package app.klabs.kinetry.core.human3d

import org.junit.Test

class M3PreviewTest {
    @Test
    fun preview() {
        if (System.getenv("H3D_DEBUG") != "1") return
        val only = System.getenv("H3D_ONLY")
        val moves: List<Move3d> = Moves3d.M3
        for (sx in listOf("f", "m")) {
            val mesh = H3dPacks.mesh(sx, (System.getenv("H3D_LOD") ?: "1").toInt())
            for (m in moves) {
                if (only != null && m.id != only) continue
                val n = (System.getenv("H3D_N") ?: "6").toInt()
                val times = System.getenv("H3D_T")?.split(",")?.map { it.toDouble() }?.toDoubleArray() ?: DoubleArray(n) { m.period * it / n }
                M3Preview.sheet(mesh, sx, m, times)
                // close-up on the hands (H3D_ZOOM=3): both wrists' middle
                System.getenv("H3D_ZOOM")?.toDouble()?.let { z ->
                    M3Preview.sheet(mesh, sx, m, times, name = "${m.id}-hands", zoom = z, focus = { mo ->
                        if (System.getenv("H3D_FOCUS") == "left") DoubleArray(3) { mo.joints[3 * Motion3d.WRIST_L + it] }
                        else DoubleArray(3) { 0.5 * (mo.joints[3 * Motion3d.WRIST_L + it] + mo.joints[3 * Motion3d.WRIST_R + it]) }
                    })
                }
            }
        }
    }
}
