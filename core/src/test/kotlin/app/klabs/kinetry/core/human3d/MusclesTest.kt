package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.content.Muscle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * M4 muscles layer: the published muscles packs read, are bound to the pinned bodies, and MuscleDeformer reproduces
 * the pipeline's reference runtime (anatomy.runtime_muscles, written by muscles_fixture.py) on every fixture pose;
 * every exercise with a tag that lights muscles lights at least one group of the pack; bad files are refused.
 * The pack tests need build/h3d-test from tools/human3d/fetch_test_packs.sh (CI: required once the pack is pinned).
 */
class MusclesTest {
    private val dir = H3dPacks.dir

    private fun requireMuscles() {
        val pinned = repoFile("tools/human3d/muscles3d-manifest.json")?.isFile == true
        val ok = File(dir, "MUSCLES-READY").exists()
        if (pinned && System.getenv("KINETRY_H3D_REQUIRED") == "1") check(ok) { "muscles packs missing in $dir" }
        assumeTrue("muscles packs not fetched ($dir)", ok)
    }

    private fun repoFile(path: String): File? {
        var d: File? = File("").absoluteFile
        while (d != null) { val f = File(d, path); if (f.exists()) return f; d = d.parentFile }
        return null
    }

    private fun muscles(sex: String, lod: Int) = KMuscles.read(File(dir, "muscles-$sex/muscles-$sex-lod$lod.kmus").readBytes())

    @Test fun deformerMatchesTheReferenceRuntimeOnEveryFixturePose() {
        requireMuscles()
        for (sex in listOf("f", "m")) {
            val km = H3dPacks.mesh(sex, 0)
            val mu = muscles(sex, 0)
            val body = BodyDeformer(km, appRules = false).apply { keepLbs = true }
            val md = MuscleDeformer(mu, km)
            val ref = kmrt(sex)
            val fx = H3dPacks.kfix(sex)
            assertEquals(fx.size, ref.size)
            for ((pose, want) in fx.zip(ref)) {
                body.deform(pose.m)
                md.deform(pose.m, body.lbsPositions, body.positions)
                var worst = 0.0
                for (i in 0 until 3 * mu.vertexCount) worst = maxOf(worst, Math.abs(md.positions[i] - want.second[i]))
                assertTrue("$sex ${pose.name}: muscles differ from runtime_muscles by ${worst * 1000} mm", worst < 5e-5)
                for (i in 0 until mu.vertexCount) {
                    val n = md.normals
                    val l = n[3 * i] * n[3 * i] + n[3 * i + 1] * n[3 * i + 1] + n[3 * i + 2] * n[3 * i + 2]
                    assertTrue("$sex ${pose.name}: normal $i not unit", Math.abs(l - 1f) < 1e-3f)
                }
            }
        }
    }

    @Test fun packsAreBoundToThePinnedBodiesAndNameEveryMappedGroup() {
        requireMuscles()
        val bodies = Regex("\"sha256\"\\s*:\\s*\"([0-9a-f]{64})\"").findAll(repoFile("tools/human3d/human3d-manifest.json")!!.readText()).map { it.groupValues[1] }.toSet()
        for (sex in listOf("f", "m")) for (lod in 0..1) {
            val mu = muscles(sex, lod)
            val km = H3dPacks.mesh(sex, lod)
            mu.checkSkin(km)
            assertTrue("$sex LOD$lod bound to a body the manifest doesn't pin", mu.skinSha256 in bodies)
            val sha = Human3dManifest.sha256Hex(File(dir, "body-$sex/body-$sex-lod$lod.kmesh").readBytes())
            assertEquals("$sex LOD$lod: skin SHA", sha, mu.skinSha256)
            for (k in MuscleMap.allKeys) {
                val g = mu.groups.indexOf(k)
                assertTrue("$k not in the pack", g >= 0)
                assertEquals("$k kind", 'm', mu.kinds[g])
                assertTrue("$k has no vertices", (0 until mu.vertexCount).any { mu.group[it].toInt() and 0xff == g })
            }
            // both sides of every paired group, bones rigid (no transfer), muscles mostly bound to the skin
            val sides = (0 until mu.vertexCount).groupBy({ mu.group[it].toInt() and 0xff }, { mu.side(it) }).mapValues { it.value.toSet() }
            for ((g, s) in sides) if (0 !in s) assertEquals("${mu.groups[g]} sides", setOf(1, 2), s)
            for (i in 0 until mu.vertexCount) if (mu.isBone(i) && mu.groups[mu.group[i].toInt() and 0xff] != "patella") assertEquals(0.0, mu.transfer[i], 0.0)
            assertTrue(mu.triangleCount in 5_000..60_000)
        }
    }

    @Test fun everyTaggedExerciseLightsAGroup() {
        val dirC = File(System.getProperty("kinetry.content") ?: "../../app/src/main/assets/content")
        val ex = Json.parseToJsonElement(File(dirC, "exercises.json").readText()).jsonObject["exercises"]!!.jsonArray
        val tags = Muscle.entries.associateBy { it.name.lowercase() }
        var lit = 0; var many = 0
        for (e in ex) {
            val o = e.jsonObject
            fun list(k: String) = (o[k] as? JsonArray).orEmpty().map { tags.getValue(it.jsonPrimitive.content) }
            val p = list("primaryMuscles"); val s = list("secondaryMuscles")
            val levels = MuscleMap.levels(p, s)
            if ((p + s).any { MuscleMap.lights(it) }) {
                assertTrue("${o["id"]}: lights nothing", levels.values.any { it > 0f })
                if (p.any { MuscleMap.lights(it) }) assertTrue("${o["id"]}: no main group", levels.values.any { it == MuscleMap.PRIMARY })
                lit++
            } else {
                assertTrue("${o["id"]}: full body lights nothing", levels.isEmpty())
                many++
            }
        }
        assertTrue("exercises read: $lit lit, $many many", lit > 150)
    }

    @Test fun levelsKeepTheStrongestAndFollowThePacksOrder() {
        val l = MuscleMap.levels(listOf(Muscle.QUADS), listOf(Muscle.HIP_FLEXORS, Muscle.QUADS))
        assertEquals(MuscleMap.PRIMARY, l["rectus_femoris"]!!, 0f)
        assertEquals(MuscleMap.SECONDARY, l["iliopsoas"]!!, 0f)
        val out = FloatArray(3)
        MuscleMap.levelsFor(listOf("femur", "iliopsoas", "rectus_femoris"), listOf(Muscle.QUADS), listOf(Muscle.HIP_FLEXORS), out)
        assertEquals(listOf(0f, 0.5f, 1f), out.toList())
        assertTrue(MuscleMap.levels(listOf(Muscle.FULL_BODY, Muscle.CARDIO), emptyList()).isEmpty())
    }

    @Test fun badFilesAreRefused() {
        val good = File(dir, "muscles-f/muscles-f-lod1.kmus").takeIf { it.isFile }?.readBytes()
            ?: synthetic()
        KMuscles.read(good)
        val cases = listOf(
            good.copyOf(good.size - 10) + "KEND".toByteArray(),
            good.copyOf().also { it[0] = 'X'.code.toByte() },
            good.copyOf().also { it[4] = 2 },
            good + byteArrayOf(0),
            ByteArray(3),
        )
        for ((i, b) in cases.withIndex()) {
            try { KMuscles.read(b); fail("case $i read") } catch (_: KMeshFormatException) {}
        }
    }

    /** A tiny valid file (one triangle) when the packs aren't fetched. */
    private fun synthetic(): ByteArray {
        val b = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        b.put("KMUS".toByteArray()).putShort(1).putShort(0).putInt(3).putInt(3).putShort(1).putShort(2).putInt(3)
        repeat(32) { b.put(0) }
        repeat(3) { b.putFloat(0f) }; repeat(3) { b.putFloat(1f) }
        repeat(3) { v ->
            b.putShort((v * 1000).toShort()).putShort(0).putShort(0); b.put(0).put(127)
            b.put(0).put(1).put(0).put(0); b.put(255.toByte()).put(0).put(0).put(0)
            b.putShort(0).putShort(1).putShort(2); b.put(85).put(85); b.put(255.toByte()); b.put(4); b.put(0); b.put(1); b.put(200.toByte()).put(30).put(30)
        }
        b.putShort(0).putShort(1).putShort(2)
        b.put(3).put("abs".toByteArray()).put('m'.code.toByte())
        b.put("KEND".toByteArray())
        return b.array().copyOf(b.position())
    }

    private fun kmrt(sex: String): List<Pair<String, FloatArray>> {
        val b = ByteBuffer.wrap(File(dir, "muscles-$sex-lod0.kmrt").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(String(ByteArray(4).also { b.get(it) }) == "KMRT")
        val n = b.short.toInt(); val v = b.int
        return List(n) {
            val name = String(ByteArray(b.get().toInt() and 0xff).also { b.get(it) })
            name to FloatArray(3 * v) { b.float }
        }.also { check(String(ByteArray(4).also { b.get(it) }) == "KEND") }
    }
}
