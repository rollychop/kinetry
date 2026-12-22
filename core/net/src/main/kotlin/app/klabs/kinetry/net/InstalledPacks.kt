package app.klabs.kinetry.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Which packs are installed, kept on disk next to the pack files (`noBackupFilesDir/diet/packs/installed.json`),
 * never in settings that a backup could restore (docs/diet-plan.md §7, R5). An entry counts only while its file
 * exists with the recorded size, so a restored or transferred phone (whose no_backup folder is empty) correctly
 * shows no packs.
 */
class InstalledPacks(private val dir: File) {
    @Serializable
    data class Entry(
        val id: String,
        val version: Int,
        val file: String,
        val size: Long,
        val sha256: String,
        val roomIdentityHash: String? = null,
    )

    @Serializable
    private data class State(val highestDataVersion: Int = 0, val packs: List<Entry> = emptyList())

    private val stateFile get() = File(dir, FILE)

    private fun read(): State = runCatching {
        json.decodeFromString(State.serializer(), stateFile.readText())
    }.getOrDefault(State())

    /** Installed packs whose files are really there. */
    @Synchronized
    fun entries(): List<Entry> = read().packs.filter { e ->
        val f = File(dir, e.file)
        f.isFile && f.length() == e.size
    }

    fun entry(id: String): Entry? = entries().firstOrNull { it.id == id }

    fun file(id: String): File? = entry(id)?.let { File(dir, it.file) }

    /** Records [entry] (replacing any entry with its id), written atomically. */
    @Synchronized
    fun put(entry: Entry, dataVersion: Int) {
        val s = read()
        write(State(maxOf(s.highestDataVersion, dataVersion), s.packs.filter { it.id != entry.id } + entry))
    }

    /** Forgets [id] and deletes its file. */
    @Synchronized
    fun remove(id: String) {
        val s = read()
        s.packs.filter { it.id == id }.forEach { File(dir, it.file).delete() }
        write(s.copy(packs = s.packs.filter { it.id != id }))
    }

    private fun write(state: State) {
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(json.encodeToString(State.serializer(), state))
        Files.move(tmp.toPath(), stateFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val FILE = "installed.json"
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    }
}
