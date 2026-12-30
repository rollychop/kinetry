package app.klabs.kinetry.core.human3d

import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R11a rig parity against the pipeline (GNM's own forward pass, .kfix) and the reference runtime (runtime.py, .krt),
 * on both published bodies and all 8 fixture poses.
 */
class RigParityTest {
    private val sexes = listOf("f", "m")

    @Test
    fun boneMatricesFromLogicalPosesMatchThePipeline() {
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val skel = Skeleton.of(mesh)
            val m = DoubleArray(12 * skel.boneCount)
            val j = DoubleArray(3 * Pose3d.N)
            for (fx in H3dPacks.kfix(sx)) {
                skel.pose(PoseKeys.pose(fx.name, skel), m, j)
                var rot = 0.0; var tr = 0.0
                for (b in 0 until skel.boneCount) for (r in 0 until 3) {
                    for (c in 0 until 3) rot = max(rot, abs(m[12 * b + 4 * r + c] - fx.m[12 * b + 4 * r + c]))
                    tr = max(tr, abs(m[12 * b + 4 * r + 3] - fx.m[12 * b + 4 * r + 3]))
                }
                println("rig parity $sx ${fx.name}: rotation ${"%.2e".format(rot)}, translation ${"%.4f".format(tr * 1e3)} mm")
                assertTrue(rot < 1e-5, "$sx ${fx.name}: bone rotation off by $rot")
                assertTrue(tr < 1e-5, "$sx ${fx.name}: bone translation off by ${tr * 1e3} mm")
            }
        }
    }

    @Test
    fun cpuSkinningMatchesThePipelineWithinThePruningBudget() {
        // The .kfix positions use the full (unpruned) weights; the pack keeps 4 u8 weights. R11a: <= 3 mm after
        // pruning, and our number must be the pipeline's own prune_quant_err_mm (same maths).
        // human3d-manifest.json lods[0].fixtures.prune_quant_err_mm
        val pinned = mapOf("f" to 2.57, "m" to 2.542)   // human3d-v4 (LOD0 22k; the manifest rounds to 0.01 mm)
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val noCorrectives = KMesh(
                mesh.vertexCount, mesh.positions, mesh.normals, mesh.uvs, mesh.joints, mesh.weights, mesh.indices,
                mesh.segments, DoubleArray(mesh.vertexCount), mesh.bones, mesh.logical, mesh.contact, emptyList(),
                mesh.boundsMin, mesh.boundsMax,
            )
            val d = BodyDeformer(noCorrectives)
            var worst = 0.0
            for (fx in H3dPacks.kfix(sx)) {
                d.deform(fx.m)
                for (i in 0 until mesh.vertexCount) {
                    val dx = d.positions[3 * i] - fx.pos[3 * i]; val dy = d.positions[3 * i + 1] - fx.pos[3 * i + 1]; val dz = d.positions[3 * i + 2] - fx.pos[3 * i + 2]
                    worst = max(worst, sqrt(dx * dx + dy * dy + dz * dz))
                }
            }
            println("skinning parity $sx: max ${"%.3f".format(worst * 1e3)} mm (pipeline ${pinned[sx]} mm)")
            assertTrue(worst <= 0.003 + 1e-5, "$sx: 4-weight skinning ${worst * 1e3} mm over 3 mm")
            assertEquals(pinned.getValue(sx), worst * 1e3, 0.01, "$sx: not the pipeline's own prune error")
        }
    }

    @Test
    fun fullRuntimeMatchesTheReferenceRuntimeWithin1mm() {
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val d = BodyDeformer(mesh)
            val rts = H3dPacks.krt(sx).associateBy { it.name }
            for (fx in H3dPacks.kfix(sx)) {
                val rt = rts.getValue(fx.name)
                d.deform(fx.m)
                var worst = 0.0
                for (i in 0 until mesh.vertexCount) {
                    val dx = d.positions[3 * i] - rt.pos[3 * i]; val dy = d.positions[3 * i + 1] - rt.pos[3 * i + 1]; val dz = d.positions[3 * i + 2] - rt.pos[3 * i + 2]
                    worst = max(worst, sqrt(dx * dx + dy * dy + dz * dz))
                }
                var wd = 0.0
                for (c in rt.weights.indices) wd = max(wd, abs(d.shapeWeights[c] - rt.weights[c]))
                println("runtime parity $sx ${fx.name}: max ${"%.4f".format(worst * 1e3)} mm, shape weights ${"%.1e".format(wd)}")
                assertTrue(wd < 1e-5, "$sx ${fx.name}: shape weights off by $wd")
                assertTrue(worst < 0.001, "$sx ${fx.name}: ${worst * 1e3} mm from runtime.py")
            }
        }
    }
}
