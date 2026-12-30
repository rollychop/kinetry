package app.klabs.kinetry.core.human3d

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The pins of the published muscles packs (M4: tools/human3d/muscles3d-manifest.json, written by the muscles3d
 * workflow's publish job and trimmed into the APK's assets at build time). Each body's pack is a zip of its two
 * .kmus LODs, the CC BY-SA 4.0 licence text and ATTRIBUTION.md. Every LOD names the body .kmesh (by SHA-256) it is
 * bound to: the app checks that against the body manifest before it draws the muscles on that body.
 */
class MusclesManifest private constructor(
    val release: String,
    val bodies: Map<String, Body>,
) {
    class Lod(val file: String, val sha256: String, val bytes: Long, val skinSha256: String)

    /** The pack's own version, the N of muscles3d-vN (installed.json keeps it, S9). */
    val version: Int get() = release.substringAfterLast("-v").toInt()
    class Body(val zip: Human3dManifest.FileRef, val lods: List<Lod>)

    /** Checks an unzipped LOD against its pins. */
    fun verify(lod: Lod, data: ByteArray) {
        if (data.size.toLong() != lod.bytes) throw Human3dPackException("${lod.file}: ${data.size} bytes, pinned ${lod.bytes}")
        if (Human3dManifest.sha256Hex(data) != lod.sha256) throw Human3dPackException("${lod.file}: SHA-256 does not match its pin")
    }

    /** Checks a downloaded zip against its pins. */
    fun verify(ref: Human3dManifest.FileRef, data: ByteArray) {
        if (data.size.toLong() != ref.bytes) throw Human3dPackException("${ref.file}: ${data.size} bytes, pinned ${ref.bytes}")
        if (Human3dManifest.sha256Hex(data) != ref.sha256) throw Human3dPackException("${ref.file}: SHA-256 does not match its pin")
    }

    /** True if [sex]'s muscles were bound to exactly [body]'s LODs (each LOD's skin SHA-256 equals the body's pin). */
    fun fits(sex: String, body: Human3dManifest.Body): Boolean {
        val m = bodies[sex] ?: return false
        if (m.lods.size != body.lods.size) return false
        return m.lods.indices.all { m.lods[it].skinSha256 == body.lods[it].sha256 }
    }

    @Serializable
    private class JFile(val file: String, val sha256: String, val bytes: Long, val urls: List<String> = emptyList())

    @Serializable
    private class JLod(val file: String, val sha256: String, val bytes: Long, @SerialName("skin_sha256") val skinSha256: String)

    @Serializable
    private class JBody(val zip: JFile, val lods: List<JLod>)

    @Serializable
    private class JRoot(val release: String, val bodies: Map<String, JBody>, @SerialName("gate_ok") val gateOk: Boolean = false)

    companion object {
        /** A muscles pack stays at or under 1.6 MB (anatomy.ZIP_BUDGET). */
        const val MAX_ZIP = 1_600_000L
        private val JSON = Json { ignoreUnknownKeys = true }
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        private val HEX = Regex("[0-9a-f]{64}")
        private val RELEASE = Regex("muscles3d-v[0-9]{1,4}")

        fun parse(text: String): MusclesManifest {
            val r = try {
                JSON.decodeFromString(JRoot.serializer(), text)
            } catch (e: Exception) {
                throw Human3dPackException("muscles manifest: ${e.javaClass.simpleName}")
            }
            if (!RELEASE.matches(r.release)) fail("release name")
            if (!r.gateOk) fail("gate not passed")
            if (r.bodies.isEmpty()) fail("no bodies")
            val bodies = r.bodies.mapValues { (key, b) ->
                if (key !in setOf("f", "m")) fail("body $key")
                val z = b.zip
                if (!NAME.matches(z.file) || !z.file.endsWith(".zip")) fail("zip name")
                if (!HEX.matches(z.sha256)) fail("${z.file}: sha256")
                if (z.bytes <= 0 || z.bytes > MAX_ZIP) fail("${z.file}: ${z.bytes} bytes")
                if (z.urls.isEmpty()) fail("${z.file}: no urls")
                for (u in z.urls) if (u != "${Human3dManifest.URL_PREFIX}${r.release}/${z.file}") fail("${z.file}: url not the app's own release")
                if (b.lods.isEmpty()) fail("body $key: no lods")
                val lods = b.lods.map {
                    if (!NAME.matches(it.file) || !it.file.endsWith(".kmus")) fail("lod file ${it.file.take(40)}")
                    if (!HEX.matches(it.sha256) || !HEX.matches(it.skinSha256)) fail("${it.file}: sha256")
                    if (it.bytes <= 0 || it.bytes > 8L shl 20) fail("${it.file}: bytes")
                    Lod(it.file, it.sha256, it.bytes, it.skinSha256)
                }
                Body(Human3dManifest.FileRef(z.file, z.sha256, z.bytes, z.urls), lods)
            }
            return MusclesManifest(r.release, bodies)
        }

        private fun fail(msg: String): Nothing = throw Human3dPackException("muscles manifest: $msg")
    }
}
