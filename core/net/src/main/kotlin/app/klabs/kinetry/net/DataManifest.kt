package app.klabs.kinetry.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * The data manifest the food-data pipeline publishes with each `data-vN` release (docs/diet-plan.md §8).
 *
 * v1 trust model (owner can change, §8.3): no signing key. The pipeline commits the manifest into the app
 * (`feature/diet/src/main/assets/diet/manifest.json`) together with a generated constants file that pins the
 * SHA-256 of the manifest and of every pack file. The app reads only that bundled manifest, checks it against
 * the pins, and checks every download against the pinned hash, so a pack can only be one this app build was
 * made with. New data therefore ships with an app update.
 */
@Serializable
data class DataManifest(
    val schema: Int,
    val dataVersion: Int,
    val compat: Int,
    val builtAt: String = "",
    val release: String = "",
    val packs: List<PackEntry> = emptyList(),
) {
    /** The entry for [id] that this app can open: same [compat] and the Room identity hash it was built with. */
    fun entryFor(id: String, roomIdentityHash: String?, compat: Int): PackEntry? {
        if (compat != this.compat || schema > MANIFEST_SCHEMA_MAX) return null
        return packs.filter { it.id == id && (roomIdentityHash == null || it.roomIdentityHash == roomIdentityHash) }
            .maxByOrNull { it.version }
    }

    companion object {
        const val MANIFEST_SCHEMA_MAX = 1
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Parses [bytes] after checking them against the pins: the manifest's SHA-256 must be [manifestSha256]
         * and every pack's `sha256` must equal [packSha256]`[file]`. Throws [PinMismatch] otherwise.
         */
        fun pinned(bytes: ByteArray, manifestSha256: String, packSha256: Map<String, String>): DataManifest {
            val actual = sha256Hex(bytes)
            if (!actual.equals(manifestSha256, ignoreCase = true)) throw PinMismatch("manifest: $actual")
            val m = json.decodeFromString(serializer(), bytes.decodeToString())
            for (p in m.packs) {
                val pin = packSha256[p.file] ?: throw PinMismatch("no pin for ${p.file}")
                if (!pin.equals(p.sha256, ignoreCase = true)) throw PinMismatch("pack ${p.file}")
            }
            if (m.packs.size != packSha256.size) throw PinMismatch("pin count")
            return m
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    class PinMismatch(message: String) : IllegalStateException("Data manifest does not match this app's pins: $message")
}

@Serializable
data class PackEntry(
    val id: String,
    val version: Int,
    val file: String,
    /** Bytes of [file] as downloaded. */
    val size: Long,
    val sha256: String,
    /** For a .gz file: bytes and hash after gunzip. Null for a file used as downloaded. */
    val unpackedSize: Long? = null,
    val unpackedSha256: String? = null,
    val roomSchemaVersion: Int? = null,
    val roomIdentityHash: String? = null,
    val licence: String = "",
    val rows: Int = 0,
    val urls: List<String> = emptyList(),
) {
    val gzipped: Boolean get() = file.endsWith(".gz")

    /** The installed file's name: the downloaded name without ".gz". */
    val installedName: String get() = file.removeSuffix(".gz")
}
