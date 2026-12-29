package app.klabs.kinetry.core.human3d

import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The published human3d-v1 packs for the parity and deformation tests (tools/human3d/fetch_test_packs.sh puts them
 * in build/h3d-test). Locally the tests skip when they're missing; CI sets KINETRY_H3D_REQUIRED=1 so they fail.
 */
object H3dPacks {
    val dir = File(System.getProperty("kinetry.h3d") ?: "build/h3d-test")
    val framesDir = File(System.getProperty("kinetry.h3dFrames") ?: "core/src/test/resources/human3d")

    fun require() {
        val ok = File(dir, "READY").exists()
        if (System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "human3d test packs missing in $dir (run tools/human3d/fetch_test_packs.sh)" }
        assumeTrue("human3d test packs not fetched ($dir)", ok)
    }

    private val meshes = HashMap<String, KMesh>()
    fun mesh(sex: String, lod: Int = 0): KMesh = meshes.getOrPut("$sex$lod") {
        require()
        KMesh.read(File(dir, "body-$sex/body-$sex-lod$lod.kmesh").readBytes())
    }

    class FixPose(val name: String, val m: DoubleArray, val pos: FloatArray)

    /** .kfix: 'KFIX' u16 poses u32 V u16 B | per pose: u8 len, name, f32 M[B][3][4], f32 pos[V][3] | 'KEND'. */
    fun kfix(sex: String): List<FixPose> {
        require()
        val b = ByteBuffer.wrap(File(dir, "body-$sex-lod0.kfix").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(String(ByteArray(4).also { b.get(it) }) == "KFIX")
        val n = b.short.toInt(); val v = b.int; val nb = b.short.toInt()
        return List(n) {
            val name = String(ByteArray(b.get().toInt() and 0xff).also { b.get(it) })
            val m = DoubleArray(12 * nb) { b.float.toDouble() }
            val p = FloatArray(3 * v) { b.float }
            FixPose(name, m, p)
        }.also { check(String(ByteArray(4).also { b.get(it) }) == "KEND") }
    }

    class RtPose(val name: String, val pos: FloatArray, val weights: FloatArray)

    /** .krt from runtime_fixture.py. */
    fun krt(sex: String): List<RtPose> {
        require()
        val b = ByteBuffer.wrap(File(dir, "body-$sex-lod0.krt").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(String(ByteArray(4).also { b.get(it) }) == "KRTF")
        val n = b.short.toInt(); val v = b.int; val nc = b.short.toInt()
        return List(n) {
            val name = String(ByteArray(b.get().toInt() and 0xff).also { b.get(it) })
            RtPose(name, FloatArray(3 * v) { b.float }, FloatArray(nc) { b.float })
        }.also { check(String(ByteArray(4).also { b.get(it) }) == "KEND") }
    }
}
