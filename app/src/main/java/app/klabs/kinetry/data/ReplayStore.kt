package app.klabs.kinetry.data

import java.io.File

/** How many motion replays are kept and how much room they take. */
data class ReplayUsage(val count: Int, val bytes: Long)

/** What the training log needs of the replay files: deleting them with their sets. */
interface ReplayFiles {
    fun delete(ids: Collection<String>)
    fun deleteAll()

    object None : ReplayFiles {
        override fun delete(ids: Collection<String>) = Unit
        override fun deleteAll() = Unit
    }
}

/**
 * The motion replay files: `<dir>/<id>.krec`, written first as `<id>.krec.part`. In the app [dir] is
 * `noBackupFilesDir/recordings`, which Android leaves out of Auto Backup and device transfer by itself, so
 * replays never leave the phone that way. Every call does blocking file work: call it off the main thread
 * (the recorder calls it on its own I/O thread).
 *
 * @param clock wall-clock ms, for the sweep's age checks.
 */
class ReplayStore(val dir: File, private val clock: () -> Long = System::currentTimeMillis) : ReplayFiles {
    fun partFile(id: String): File = File(dir, "$id$PART")

    fun file(id: String): File = File(dir, "$id$EXT")

    /** The file to read for [id]: the saved one, or the one still being saved (Watch replay before Save). */
    fun open(id: String): File? {
        if (!valid(id)) return null
        return file(id).takeIf { it.isFile } ?: partFile(id).takeIf { it.isFile }
    }

    fun exists(id: String): Boolean = open(id) != null

    /** Ids of every replay here, saved or still being written. */
    fun ids(): Set<String> = names().mapNotNull { idOf(it) }.toSet()

    /** Renames `<id>.krec.part` to `<id>.krec`; true when the saved file is there afterwards. */
    fun commit(id: String): Boolean {
        if (!valid(id)) return false
        val part = partFile(id)
        val done = file(id)
        if (part.isFile) {
            if (done.exists()) done.delete()
            if (!part.renameTo(done)) return false
        }
        return done.isFile
    }

    override fun delete(ids: Collection<String>) {
        for (id in ids) if (valid(id)) { partFile(id).delete(); file(id).delete() }
    }

    fun delete(id: String) = delete(listOf(id))

    override fun deleteAll() {
        dir.listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    /** Saved replays and the room they take (files still being written aside). */
    fun usage(): ReplayUsage {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) }.orEmpty()
        return ReplayUsage(files.size, files.sumOf { it.length() })
    }

    /**
     * Tidies up: `.part` files older than a day (a set the app was killed in), and saved replays that no
     * set and no workout in progress refers to ([referenced]), once they are an hour old (so a save in
     * progress is never touched). A day-old `.part` that a set or workout does refer to (the app died
     * before its rename) is saved instead. Returns the ids removed.
     */
    fun sweep(referenced: Set<String>): Set<String> {
        val now = clock()
        val removed = HashSet<String>()
        for (f in dir.listFiles().orEmpty()) {
            val id = idOf(f.name) ?: continue
            val age = now - f.lastModified()
            val part = f.name.endsWith(PART)
            if (part && id in referenced) {
                if (age > PART_MAX_AGE_MS) commit(id)
                continue
            }
            val stale = if (part) age > PART_MAX_AGE_MS else id !in referenced && age > ORPHAN_MIN_AGE_MS
            if (stale && f.delete()) removed += id
        }
        return removed
    }

    /**
     * Keeps the saved replays under [capBytes]: deletes the oldest (by time saved) until they fit, never
     * [keep]. Returns the ids deleted, so their sets can forget them.
     */
    fun prune(capBytes: Long = CAP_BYTES, keep: Set<String> = emptySet()): List<String> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) }.orEmpty().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        val out = mutableListOf<String>()
        for (f in files) {
            if (total <= capBytes) break
            val id = idOf(f.name) ?: continue
            if (id in keep) continue
            val len = f.length()
            if (f.delete()) { total -= len; out += id }
        }
        return out
    }

    /** Room left on the disk the replays go to. */
    fun usableSpace(): Long = runCatching { (dir.takeIf { it.exists() } ?: dir.parentFile)?.usableSpace ?: 0L }.getOrDefault(0L)

    private fun names(): List<String> = dir.list()?.toList().orEmpty()

    companion object {
        const val EXT = ".krec"
        const val PART = ".krec.part"
        const val DIR = "recordings"

        /** Saved replays are kept under this much room; the oldest go first. */
        const val CAP_BYTES = 50L * 1024 * 1024

        /** A set isn't recorded when the phone has less room than this left. */
        const val MIN_FREE_BYTES = 20L * 1024 * 1024
        const val PART_MAX_AGE_MS = 24 * 60 * 60 * 1000L
        const val ORPHAN_MIN_AGE_MS = 60 * 60 * 1000L

        private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

        /** Ids are UUIDs: anything else is never turned into a path. */
        fun valid(id: String): Boolean = ID.matches(id)

        fun idOf(name: String): String? {
            val base = when {
                name.endsWith(PART) -> name.removeSuffix(PART)
                name.endsWith(EXT) -> name.removeSuffix(EXT)
                else -> return null
            }
            return base.takeIf(::valid)
        }

        /** Replay ids named in a workout draft's JSON (its camera sets' `recordingId`). */
        fun idsIn(text: String?): Set<String> =
            if (text == null) emptySet() else Regex("\"recordingId\"\\s*:\\s*\"(${ID.pattern})\"").findAll(text).map { it.groupValues[1] }.toSet()
    }
}
