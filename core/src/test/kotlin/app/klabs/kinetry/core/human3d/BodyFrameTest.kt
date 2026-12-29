package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The body frames kept as test fixtures (frame-f/m.json) are what the published packs give. */
class BodyFrameTest {
    @Test
    fun fixturesMatchThePacks() {
        for (sx in listOf("f", "m")) {
            val fromPack = BodyFrame.of(H3dPacks.mesh(sx), sx)
            val f = File(H3dPacks.framesDir, "frame-$sx.json")
            if (System.getenv("KINETRY_H3D_WRITE_FRAMES") == "1") f.writeText(fromPack.toJson() + "\n")
            assertEquals(fromPack.toJson(), f.readText().trim(), "frame-$sx.json is stale: rerun with KINETRY_H3D_WRITE_FRAMES=1")
            // soles: counter-clockwise, a plausible foot (20-30 cm long, 7-12 cm wide)
            for (sole in listOf(fromPack.soleL, fromPack.soleR)) {
                val pts = sole.chunked(2).map { doubleArrayOf(it[0], it[1]) }
                assertTrue(BodyFrame.signedArea(pts) > 0)
                val len = pts.maxOf { it[1] } - pts.minOf { it[1] }
                val wid = pts.maxOf { it[0] } - pts.minOf { it[0] }
                println("sole $sx: ${pts.size} points, ${"%.3f".format(len)} x ${"%.3f".format(wid)} m")
                assertTrue(len in 0.20..0.30 && wid in 0.06..0.13, "sole $len x $wid")
            }
        }
    }

    companion object {
        /** The fixture frame for a body (no packs needed). */
        fun load(sx: String): BodyFrame = BodyFrame.fromJson(File(H3dPacks.framesDir, "frame-$sx.json").readText())
    }
}
