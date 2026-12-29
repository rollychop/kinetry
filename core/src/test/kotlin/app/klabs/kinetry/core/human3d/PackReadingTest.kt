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
        assertEquals("human3d-v1", m.release)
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
                }
            }
            val bad = File(H3dPacks.dir, b.zip.file).readBytes().also { it[100] = (it[100] + 1).toByte() }
            assertFailsWith<Human3dPackException> { m.verify(b.zip, bad) }
        }
    }

    @Test
    fun manifestRejectsForeignUrlsAndBadPins() {
        val text = manifestFile.readText()
        val cases = listOf(
            text.replace("https://github.com/rollychop/kinetry/releases/download/human3d-v1/body-f.zip", "https://example.com/body-f.zip"),
            text.replace("https://github.com/rollychop/kinetry/releases/download/human3d-v1/body-m.zip", "http://github.com/rollychop/kinetry/releases/download/human3d-v1/body-m.zip"),
            text.replace("\"pinned\": true", "\"pinned\": false"),
            text.replace("\"file\": \"body-f.zip\"", "\"file\": \"../body-f.zip\""),
            text.replace("711e0261c5ab3a607594d4def0cc826a65c4cd6590cde858d97da5d256ce51bc", "711e0261"),
            text.replace("\"human3dVersion\": 1", "\"human3dVersion\": 2"),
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
