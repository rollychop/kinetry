package app.klabs.kinetry.core.packs

import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.MusclesManifest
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
 * A refused offer changes nothing on disk, and an accepted one is what a restart reads. Each file is written to a
 * temp name, synced and renamed. The envelope is the commit point: the seq file follows it, and if that write fails
 * the old envelope is put back (or the new one removed) before the offer is refused. Only when that undo fails too
 * does the new envelope stay; it then counts as accepted (memory matches disk), since its own seq is part of the
 * floor. A crash between the two writes leaves the same state: the envelope in use, the seq file one step behind,
 * healed on the next start.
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
    private val files: Files = Files.REAL,
) {
    /** The two file steps the store makes (tests swap in failures). */
    interface Files {
        /** Writes [data] to a temp file next to [f], syncs it and renames it over [f]; on failure [f] is unchanged. */
        fun write(f: File, data: ByteArray)
        fun delete(f: File): Boolean

        companion object {
            val REAL = object : Files {
                override fun write(f: File, data: ByteArray) {
                    val tmp = File(f.parentFile, f.name + ".tmp")
                    try {
                        tmp.outputStream().use { it.write(data); it.fd.sync() }
                        if (!tmp.renameTo(f)) throw java.io.IOException("rename ${f.name}")
                    } catch (e: Exception) {
                        tmp.delete()
                        throw e
                    }
                }

                override fun delete(f: File): Boolean = f.delete() || !f.exists()
            }
        }
    }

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

    init {
        // a crash (or a failed undo) after the envelope's rename leaves the seq file behind it: bring it up
        val d = downloaded
        if (d != null && readSeq() < d.seq) runCatching { files.write(seqFile, d.seq.toString().toByteArray()) }
    }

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
    fun human3d(): Human3dManifest? = bodySource()?.human3d

    /**
     * The pins an install reads from one index, as [human3d], [muscles] and [moves] would give them with that index in
     * use; [moves] is the index whose baked moves pair with those bodies (packs P2: the same index as the bodies).
     */
    class Pins(val index: ContentIndex, val human3d: Human3dManifest?, val muscles: MusclesManifest?, val moves: ContentIndex? = null)

    /** What [offer] would do with an envelope, without writing anything (P1 sync: download first, then commit). */
    sealed interface Peek {
        /** It would be accepted; these are the pins it would give. */
        class Newer(val pins: Pins) : Peek
        data object Same : Peek
        data class Refused(val reason: String) : Peek
    }

    /**
     * Checks [envelope] as [offer] does (signature, payload, channel, seq above the floor) and returns the pins it
     * would give, writing nothing. The sync downloads the files those pins name first and offers the envelope only
     * when they are all installed, so the files in use stay usable until the new ones are in (plan §6.4).
     */
    fun peek(envelope: ByteArray): Peek {
        val idx = try {
            ContentIndex.parse(ContentEnvelope.open(envelope, keys), appVersion, formats)
        } catch (e: ContentIndexException) {
            return Peek.Refused(e.message ?: "refused")
        }
        if (idx.channel !in channels) return Peek.Refused("channel ${idx.channel}")
        if (downloaded?.payloadSha256 == idx.payloadSha256) return Peek.Same
        val floor = floor()
        if (idx.seq <= floor) return Peek.Refused("seq ${idx.seq} is not above $floor")
        return Peek.Newer(pinsWith(idx))
    }

    /** The pins in use now. */
    fun pins(): Pins? {
        val c = current() ?: return null
        return Pins(c, human3d(), muscles(), moves())
    }

    private fun pinsWith(idx: ContentIndex): Pins {
        val b = bundledIndex
        val cur = if (b == null || idx.seq > b.seq) idx else b
        val src = cur.takeIf { it.human3d != null } ?: b
        return Pins(cur, src?.human3d, musclesFor(src, cur), src)
    }

    /**
     * The index whose baked moves, props, maps, captions and credits the 3D view uses (packs P2): the one the body
     * pins come from, since every move file is bound to its body mesh.
     */
    fun moves(): ContentIndex? = bodySource()

    /**
     * The muscles pins for the body in use: muscles are bound to one body pack's skins, so they come from the same
     * index as [human3d] (when the body falls back to the bundled pins, so do the muscles). If that index's muscles
     * don't fit its body, or it has none, the other index's muscles are used when they fit it.
     */
    fun muscles(): MusclesManifest? = musclesFor(bodySource(), current())

    private fun musclesFor(src: ContentIndex?, cur: ContentIndex?): MusclesManifest? {
        src ?: return cur?.muscles ?: bundledIndex?.muscles
        val body = src.human3d ?: return src.muscles
        val other = if (src === bundledIndex) cur else bundledIndex
        return listOfNotNull(src.muscles, other?.muscles).firstOrNull { fitsBody(it, body) } ?: src.muscles
    }

    /** True when a downloaded index could ever be accepted (this build has a trusted key). */
    val canUpdate: Boolean get() = keys.isNotEmpty()

    /** The index [human3d] reads: [current] when it has body pins this build reads, else the bundled one. */
    private fun bodySource(): ContentIndex? = current()?.takeIf { it.human3d != null } ?: bundledIndex

    /** Every body both manifests name fits, and they share at least one. */
    private fun fitsBody(m: MusclesManifest, body: Human3dManifest): Boolean {
        val shared = m.bodies.keys.filter { it in body.bodies }
        return shared.isNotEmpty() && shared.all { m.fits(it, body.bodies.getValue(it)) }
    }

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
        val oldEnv: ByteArray? = if (envFile.exists()) {
            try {
                envFile.readBytes()
            } catch (e: Exception) {
                return Offer.Refused("read: ${e.javaClass.simpleName}")
            }
        } else null
        try {
            dir.mkdirs()
            files.write(envFile, envelope)
        } catch (e: Exception) {
            return Offer.Refused("write: ${e.javaClass.simpleName}")
        }
        try {
            files.write(seqFile, idx.seq.toString().toByteArray())
        } catch (e: Exception) {
            // undo the envelope, so a restart reads what this refusal says
            val undone = runCatching { if (oldEnv != null) files.write(envFile, oldEnv) else check(files.delete(envFile)) }.isSuccess
            if (undone) return Offer.Refused("write seq: ${e.javaClass.simpleName}")
            // the new envelope stays on disk and wins after a restart: it is committed, so memory follows it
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

    companion object {
        const val ENV = "index.env"
        const val SEQ = "seq"
    }
}
