package app.klabs.kinetry.core.packs

import java.io.File
import java.security.PublicKey

/**
 * The content index this install uses, and the rollback floor (plan §3.4). Two sources:
 * - the payload bundled in the APK ([bundled], covered by the APK's own signature), always readable offline;
 * - the last downloaded envelope that verified ([dir]/index.env), checked again with [keys] on every start.
 *
 * [current] is the downloaded index only when it verifies and its seq is above the bundled one's; a tie or anything
 * less leaves the bundled index, so an app update never plays older content than it ships with. [offer] accepts a
 * fetched envelope only if it verifies, is for one of [channels], parses for this build, and its seq is above the
 * highest seq this install has ever accepted (kept in [dir]/seq; after a data clear the bundled seq is the floor).
 * A refused offer changes nothing on disk. Files are written to a temp name and renamed; the envelope first, then
 * the seq, so a crash between the two only leaves the floor one step behind the file (the file's own seq counts).
 *
 * Not thread-safe across processes; callers in one process serialise through [offer]'s lock.
 */
class ContentIndexStore(
    private val dir: File,
    private val bundled: ByteArray,
    private val keys: Map<String, PublicKey>,
    private val channels: Set<String>,
    private val appVersion: Long,
    private val formats: ContentFormats = ContentFormats.APP,
) {
    sealed interface Offer {
        data class Accepted(val seq: Long) : Offer
        /** The same payload as the one in use (nothing written). */
        data object Same : Offer
        data class Refused(val reason: String) : Offer
    }

    private val envFile = File(dir, ENV)
    private val seqFile = File(dir, SEQ)
    private val lock = Any()

    /** The bundled index; null only if this build's own payload is broken (a CI test keeps that from shipping). */
    val bundledIndex: ContentIndex? = runCatching { ContentIndex.parse(bundled, appVersion, formats) }.getOrNull()

    @Volatile private var downloaded: ContentIndex? = loadStored()

    /** The index the app reads pins from: the stored download when newer than the bundled one, else the bundled one. */
    fun current(): ContentIndex? {
        val d = downloaded
        val b = bundledIndex
        return if (d != null && (b == null || d.seq > b.seq)) d else b
    }

    /**
     * The body pins to use: [current]'s, or the bundled ones when [current] has none this build can read (a newer
     * index whose body packs are all in a format this build doesn't play never takes 3D away).
     */
    fun human3d(): app.klabs.kinetry.core.human3d.Human3dManifest? = current()?.human3d ?: bundledIndex?.human3d

    /** The muscles pins, with the same fallback as [human3d]. */
    fun muscles(): app.klabs.kinetry.core.human3d.MusclesManifest? = current()?.muscles ?: bundledIndex?.muscles

    /** The highest seq ever accepted here, at least the bundled seq. */
    fun floor(): Long = maxOf(readSeq(), downloaded?.seq ?: 0L, bundledIndex?.seq ?: 0L)

    fun offer(envelope: ByteArray): Offer = synchronized(lock) {
        val idx = try {
            val payload = ContentEnvelope.open(envelope, keys)
            ContentIndex.parse(payload, appVersion, formats)
        } catch (e: ContentIndexException) {
            return Offer.Refused(e.message ?: "refused")
        }
        if (idx.channel !in channels) return Offer.Refused("channel ${idx.channel}")
        val cur = downloaded
        if (cur != null && cur.payloadSha256 == idx.payloadSha256) return Offer.Same
        val floor = floor()
        if (idx.seq <= floor) return Offer.Refused("seq ${idx.seq} is not above ${floor}")
        try {
            dir.mkdirs()
            writeAtomic(envFile, envelope)
            writeAtomic(seqFile, idx.seq.toString().toByteArray())
        } catch (e: Exception) {
            return Offer.Refused("write: ${e.javaClass.simpleName}")
        }
        downloaded = idx
        Offer.Accepted(idx.seq)
    }

    private fun loadStored(): ContentIndex? {
        if (!envFile.isFile || envFile.length() > ContentEnvelope.MAX_ENVELOPE) return null
        return runCatching {
            val idx = ContentIndex.parse(ContentEnvelope.open(envFile.readBytes(), keys), appVersion, formats)
            idx.takeIf { it.channel in channels }
        }.getOrNull()
    }

    private fun readSeq(): Long = runCatching { seqFile.readText().trim().toLong() }.getOrDefault(0L).coerceAtLeast(0L)

    private fun writeAtomic(f: File, data: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.outputStream().use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(f)) { tmp.delete(); throw java.io.IOException("rename ${f.name}") }
    }

    companion object {
        const val ENV = "index.env"
        const val SEQ = "seq"
    }
}
