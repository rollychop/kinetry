package app.klabs.kinetry.core.human3d

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** A human3d manifest or a downloaded file that doesn't match its pins; nothing of it is used. */
class Human3dPackException(message: String) : RuntimeException(message)

/**
 * The pins of the published 3D human packs (tools/human3d/human3d-manifest.json, written by the pipeline's
 * publish job). Every file the app downloads is checked against its size and SHA-256 here before it is opened.
 */
class Human3dManifest private constructor(
    val release: String,
    val bodies: Map<String, Body>,
    val probe: FileRef,
    val credits: List<String>,
) {
    class FileRef(val file: String, val sha256: String, val bytes: Long, val urls: List<String>)
    class Lod(val file: String, val sha256: String, val bytes: Long, val tris: Int, val bones: Int)
    class Body(val sex: String, val heightM: Double, val zip: FileRef, val lods: List<Lod>)

    /** Checks [data] against [ref]'s size and SHA-256. */
    fun verify(ref: FileRef, data: ByteArray) = verify(ref.file, ref.bytes, ref.sha256, data)

    /** Checks an unzipped LOD against its pins. */
    fun verify(lod: Lod, data: ByteArray) = verify(lod.file, lod.bytes, lod.sha256, data)

    @Serializable
    private class JFile(val file: String, val sha256: String, val bytes: Long, val urls: List<String> = emptyList())

    @Serializable
    private class JLod(val file: String, val sha256: String, val bytes: Long, val tris: Int, val bones: Int)

    @Serializable
    private class JBody(val sex: String, @SerialName("height_m") val heightM: Double, val zip: JFile, val lods: List<JLod>)

    @Serializable
    private class JLicence(val credits: List<String> = emptyList())

    @Serializable
    private class JRoot(
        val human3dVersion: Int,
        val pinned: Boolean,
        val release: String,
        val bodies: Map<String, JBody>,
        val probe: JFile,
        val licence: JLicence,
    )

    companion object {
        const val VERSION = 1
        /** The only place packs come from (GitHub release assets of the app's own repository). */
        const val URL_PREFIX = "https://github.com/rollychop/kinetry/releases/download/"
        /** R5: a body pack stays at or under 2.5 MB. */
        const val MAX_BODY_ZIP = 2_500_000L
        private val JSON = Json { ignoreUnknownKeys = true }
        private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        private val HEX = Regex("[0-9a-f]{64}")

        fun parse(text: String): Human3dManifest {
            val r = try {
                JSON.decodeFromString(JRoot.serializer(), text)
            } catch (e: Exception) {
                throw Human3dPackException("human3d manifest: ${e.javaClass.simpleName}")
            }
            if (r.human3dVersion != VERSION) fail("version ${r.human3dVersion}")
            if (!r.pinned) fail("not pinned")
            if (!NAME.matches(r.release)) fail("release name")
            fun file(f: JFile, maxBytes: Long): FileRef {
                if (!NAME.matches(f.file)) fail("file name ${f.file.take(40)}")
                if (!HEX.matches(f.sha256)) fail("${f.file}: sha256")
                if (f.bytes <= 0 || f.bytes > maxBytes) fail("${f.file}: ${f.bytes} bytes")
                if (f.urls.isEmpty()) fail("${f.file}: no urls")
                for (u in f.urls) if (u != "$URL_PREFIX${r.release}/${f.file}") fail("${f.file}: url not the app's own release")
                return FileRef(f.file, f.sha256, f.bytes, f.urls)
            }
            if (r.bodies.isEmpty()) fail("no bodies")
            val bodies = r.bodies.mapValues { (key, b) ->
                if (key != b.sex || key !in setOf("f", "m")) fail("body $key")
                if (!b.heightM.isFinite() || b.heightM !in 1.4..2.1) fail("body $key height")
                if (b.lods.isEmpty()) fail("body $key: no lods")
                val lods = b.lods.map {
                    if (!NAME.matches(it.file) || !it.file.endsWith(".kmesh")) fail("lod file ${it.file.take(40)}")
                    if (!HEX.matches(it.sha256)) fail("${it.file}: sha256")
                    if (it.bytes <= 0 || it.bytes > 16L shl 20) fail("${it.file}: bytes")
                    if (it.tris <= 0 || it.bones !in 1..255) fail("${it.file}: tris/bones")
                    Lod(it.file, it.sha256, it.bytes, it.tris, it.bones)
                }
                Body(b.sex, b.heightM, file(b.zip, MAX_BODY_ZIP), lods)
            }
            return Human3dManifest(r.release, bodies, file(r.probe, 64_000), r.licence.credits)
        }

        fun sha256Hex(data: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

        private fun verify(name: String, bytes: Long, sha: String, data: ByteArray) {
            if (data.size.toLong() != bytes) throw Human3dPackException("$name: ${data.size} bytes, pinned $bytes")
            if (sha256Hex(data) != sha) throw Human3dPackException("$name: SHA-256 does not match its pin")
        }

        private fun fail(msg: String): Nothing = throw Human3dPackException("human3d manifest: $msg")
    }
}
