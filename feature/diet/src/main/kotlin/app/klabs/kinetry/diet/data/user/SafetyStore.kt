package app.klabs.kinetry.diet.data.user

import app.klabs.kinetry.core.diet.NoTargetsReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The answer to "Do any of these apply?" (docs/diet-plan.md §3.2), kept as its outcome only, in
 * `noBackupFilesDir/diet/safety.json`: never in diet.db or DataStore, so it can't reach any backup or phone
 * transfer. After a restore the file is missing ([reason] is null) and setup asks the question again before any
 * target shows.
 */
class SafetyStore(private val file: File) {
    // Read on first use (the ViewModel first reads it on an IO thread), not when the container is built.
    private val _reason: MutableStateFlow<NoTargetsReason?> by lazy { MutableStateFlow(read()) }

    /** The stored outcome, or null when the question hasn't been answered on this phone. */
    val reason: StateFlow<NoTargetsReason?> get() = _reason.asStateFlow()

    private fun read(): NoTargetsReason? = runCatching {
        if (!file.exists()) return null
        val text = file.readText()
        val name = Regex("\"reason\"\\s*:\\s*\"([A-Z_]+)\"").find(text)?.groupValues?.get(1)
        NoTargetsReason.entries.firstOrNull { it.name == name }
    }.getOrNull()

    /** Writes the outcome atomically (temp file, then rename). File IO: call it off the main thread. */
    fun save(reason: NoTargetsReason) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText("{\"reason\":\"${reason.name}\"}")
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        _reason.value = reason
    }

    /** Delete diet data removes the answer too. */
    fun clear() {
        file.delete()
        _reason.value = null
    }

    companion object {
        const val PATH = "diet/safety.json"
    }
}
