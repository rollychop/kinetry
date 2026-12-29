package app.klabs.kinetry.core.human3d

import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The manifest pins, SHA checks and a bounds-checked .kmesh reader that never fails with anything else. */
class PackReadingTest {
    private val manifestFile = File(H3dPacks.dir.parentFile.parentFile, "tools/human3d/human3d-manifest.json")

    @Test
    fun manifestParsesAndPinsTheDownloadedPacks() {
        val m = Human3dManifest.parse(manifestFile.readText())
        assertEquals("human3d-v2", m.release)
        assertEquals(setOf("f", "m"), m.bodies.keys)
        assertTrue(m.credits.any { it.contains("GNM") })
        H3dPacks.require()
        for ((sx, b) in m.bodies) {
            val zip = File(H3dPacks.dir, b.zip.file)
            m.verify(b.zip, zip.readBytes())
            ZipFile(zip).use { z ->
                for (lod in b.lods) {
                    val bytes = z.getInputStream(z.getEntry(lod.file)).readBytes()
                    m.verify(lod, bytes)
                    val km = KMesh.read(bytes)
                    assertEquals(lod.tris, km.triangleCount, "$sx ${lod.file}")
                    assertEquals(lod.bones, km.bones.size)
                    assertEquals(3, km.version)
                    assertTrue(km.correctives.all { it.kind == 0 || it.kind == 2 })
                }
                // v2: eyes and hair cards on the head bone, and the four textures, all by their pins
                assertEquals(setOf("eyes", "hair"), b.parts.keys)
                for ((name, part) in b.parts) {
                    val bytes = z.getInputStream(z.getEntry(part.file)).readBytes()
                    m.verify(part, bytes)
                    val km = KMesh.read(bytes)
                    val head = km.logicalBone("head")
                    assertTrue((0 until km.vertexCount).all { km.joints[4 * it] == head && km.weights[4 * it] == 1.0 }, "$sx $name")
                    assertTrue(km.correctives.isEmpty())
                    assertTrue(b.partTextures[name] in b.textures.map { it.file })
                }
                assertEquals(setOf("albedo.ktx", "skinmask.ktx", "eyes.ktx", "hair.ktx"), b.textures.map { it.file }.toSet())
                for (t in b.textures) m.verify(t, z.getInputStream(z.getEntry(t.file)).readBytes())
                assertEquals(3, b.skinSrgb.size)
            }
            val bad = File(H3dPacks.dir, b.zip.file).readBytes().also { it[100] = (it[100] + 1).toByte() }
            assertFailsWith<Human3dPackException> { m.verify(b.zip, bad) }
        }
    }

    @Test
    fun manifestRejectsForeignUrlsAndBadPins() {
        val text = manifestFile.readText()
        val cases = listOf(
            text.replace("https://github.com/rollychop/kinetry/releases/download/human3d-v2/body-f.zip", "https://example.com/body-f.zip"),
            text.replace("https://github.com/rollychop/kinetry/releases/download/human3d-v2/body-m.zip", "http://github.com/rollychop/kinetry/releases/download/human3d-v2/body-m.zip"),
            text.replace("\"pinned\": true", "\"pinned\": false"),
            text.replace("\"file\": \"body-f.zip\"", "\"file\": \"../body-f.zip\""),
            text.replace("41cdf9ca7f87f9e15a98888b1a4936958d1e1d9a170a1b2b948adfd620ba35cb", "41cdf9ca"),
            text.replace("\"human3dVersion\": 2", "\"human3dVersion\": 3"),
            "{", "", "[]", "null",
        )
        for ((i, c) in cases.withIndex()) {
            assertTrue(c != text || i >= 6, "case $i did not change the manifest")
            assertFailsWith<Human3dPackException>("case $i") { Human3dManifest.parse(c) }
        }
        // random edits never escape as another exception
        val rnd = Random(7)
        repeat(300) {
            val b = StringBuilder(text)
            repeat(1 + rnd.nextInt(4)) { b.setCharAt(rnd.nextInt(b.length), "{}[]\",:0a".random(rnd)) }
            try { Human3dManifest.parse(b.toString()) } catch (_: Human3dPackException) { }
        }
    }

    @Test
    fun kmeshReaderOnlyEverThrowsItsFormatError() {
        val bytes = File(H3dPacks.dir, "body-f/body-f-lod1.kmesh").also { H3dPacks.require() }.readBytes()
        KMesh.read(bytes)
        val rnd = Random(20261229)
        var rejected = 0
        repeat(400) { i ->
            val b = if (i % 2 == 0) bytes.copyOf(rnd.nextInt(bytes.size)) else bytes.copyOf().also { d ->
                repeat(1 + rnd.nextInt(8)) { d[rnd.nextInt(d.size)] = rnd.nextInt(256).toByte() }
            }
            try { KMesh.read(b) } catch (_: KMeshFormatException) { rejected++ }
        }
        // header fields: every count blown up must be caught before allocation
        for (off in 4 until 24) {
            val b = bytes.copyOf()
            b[off] = 0xff.toByte(); b[off + 1] = 0x7f
            try { KMesh.read(b) } catch (_: KMeshFormatException) { }
        }
        assertTrue(rejected > 200, "only $rejected of 400 broken files were rejected")
        assertFailsWith<KMeshFormatException> { KMesh.read(ByteArray(0)) }
        assertFailsWith<KMeshFormatException> { KMesh.read("KMSH".toByteArray()) }
    }
}
