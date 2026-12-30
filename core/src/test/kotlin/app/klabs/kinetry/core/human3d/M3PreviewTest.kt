package app.klabs.kinetry.core.human3d

import org.junit.Test

class M3PreviewTest {
    @Test
    fun preview() {
        if (System.getenv("H3D_DEBUG") != "1") return
        val only = System.getenv("H3D_ONLY")
        val moves: List<Move3d> = Moves3d.M3
        for (sx in listOf("f", "m")) {
            val mesh = H3dPacks.mesh(sx, 1)
            for (m in moves) {
                if (only != null && m.id != only) continue
                val n = (System.getenv("H3D_N") ?: "6").toInt()
                M3Preview.sheet(mesh, sx, m, DoubleArray(n) { m.period * it / n })
            }
        }
    }
}
