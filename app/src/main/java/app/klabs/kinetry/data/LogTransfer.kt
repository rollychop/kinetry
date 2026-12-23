package app.klabs.kinetry.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import app.klabs.kinetry.core.log.ActivePlanData
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.Exporter
import app.klabs.kinetry.core.log.ImportError
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.encodeToStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.time.LocalDate

/**
 * Export, import and Delete all for Settings → Data. The heavy parts (building, encoding and parsing
 * the log) run on [Dispatchers.Default] and file I/O on [Dispatchers.IO], never on the main thread.
 * Import and Delete all run in [AppScope], so leaving the screen right after confirming can't cancel
 * them half-way (their transaction would roll back with no word).
 *
 * @param updateSettings changes the settings (the active plan follows an import or Delete all); it is
 *   awaited inside [AppScope], so pass the store's own update, not a ViewModel-scoped launch (N9).
 * @param isBuiltIn true for a built-in plan's id.
 */
class LogTransfer(
    private val training: TrainingRepository,
    private val updateSettings: suspend ((AppSettings) -> AppSettings) -> Unit,
    private val isBuiltIn: (String) -> Boolean,
    /** The diet module's `diet` section for the export (null: no diet data). Never holds the safety answer. */
    private val dietExport: suspend () -> kotlinx.serialization.json.JsonObject? = { null },
    /**
     * Imports a file's `diet` section; the Boolean is Replace. A file without one leaves the diet data alone. It
     * may throw: the diet import is one transaction, so a failure changes nothing, and the outcome says so.
     */
    private val dietImport: suspend (kotlinx.serialization.json.JsonObject, Boolean) -> DietImported = { _, _ -> DietImported(ok = false) },
) {
    /** Writes the whole log as Kinetry's JSON to [out], streamed. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun writeJson(out: OutputStream, activePlan: ActivePlan?, now: Long) {
        val diet = runCatching { dietExport() }.getOrNull()
        val file = withContext(Dispatchers.Default) {
            training.exportFile(activePlan?.let { ActivePlanData(it.programId, it.start.toEpochDay(), it.daysMask) }, now).copy(diet = diet)
        }
        withContext(Dispatchers.IO) {
            val buffered = BufferedOutputStream(out, 64 * 1024)
            Exporter.json.encodeToStream(ExportFile.serializer(), file, buffered)
            buffered.flush()
        }
    }

    /** Writes every set as a CSV row to [out], row by row. */
    suspend fun writeCsv(out: OutputStream, nameOf: (String) -> String) {
        val sessions = withContext(Dispatchers.Default) { training.historyNow() }
        withContext(Dispatchers.IO) {
            val w = OutputStreamWriter(out, Charsets.UTF_8).buffered(64 * 1024)
            Exporter.writeCsv(sessions, nameOf, w)
            w.flush()
        }
    }

    /**
     * Imports [file]. The active plan then follows: the file's own (its id as it is here now) when Replace,
     * or when none is active, or the active one is gone; an active custom plan that Replace removed is
     * cleared.
     */
    suspend fun import(file: ExportFile, mode: ImportMode, now: Long = System.currentTimeMillis()): ImportOutcome =
        AppScope.async {
            val out = training.import(file, mode, now)
            val diet = file.diet?.let { section ->
                runCatching { dietImport(section, mode == ImportMode.REPLACE) }.getOrElse { DietImported(ok = false) }
            }
            val customs = training.customProgramIds()
            fun exists(id: String) = isBuiltIn(id) || id in customs
            updateSettings { s -> s.copy(activePlan = activePlanAfterImport(s.activePlan, out.activePlan, mode, ::exists)) }
            out.copy(diet = diet)
        }.await()

    /** Deletes the whole log; a custom active plan goes with it. */
    suspend fun deleteAll() = AppScope.async {
        training.deleteAll()
        updateSettings { s -> s.copy(activePlan = s.activePlan?.takeIf { isBuiltIn(it.programId) }) }
    }.await()

    companion object {
        /** An export is small; anything over this is refused rather than read whole. */
        const val MAX_IMPORT_BYTES = 20 * 1024 * 1024

        fun activePlanAfterImport(current: ActivePlan?, fromFile: ActivePlanData?, mode: ImportMode, exists: (String) -> Boolean): ActivePlan? {
            val kept = current?.takeIf { exists(it.programId) }
            val incoming = fromFile?.takeIf { exists(it.programId) && it.daysMask in 1..0x7F }
                ?.let { ActivePlan(it.programId, LocalDate.ofEpochDay(it.startEpochDay), it.daysMask) }
            return when {
                incoming != null && (mode == ImportMode.REPLACE || kept == null) -> incoming
                else -> kept
            }
        }

        /** Reads at most [maxBytes] of [input] and checks it as an export (parsed off the main thread); a bigger file is refused. */
        suspend fun read(input: InputStream, maxBytes: Int = MAX_IMPORT_BYTES, now: Long = System.currentTimeMillis()): ImportResult {
            val text = withContext(Dispatchers.IO) { readCapped(input, maxBytes)?.toString(Charsets.UTF_8) }
                ?: return ImportResult.Failed(ImportError.TOO_LARGE, "over $maxBytes bytes")
            return withContext(Dispatchers.Default) { Importer.parse(text, now) }
        }

        /** Reads at most [max] bytes; null when the stream holds more. */
        fun readCapped(input: InputStream, max: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        /**
         * Writes a document the user picked (Storage Access Framework) with [body]. Truncate mode "wt"
         * first, then "w" for providers that refuse "wt"; on failure the partial document is deleted.
         * Returns true when written.
         */
        suspend fun writeDocument(resolver: ContentResolver, uri: Uri, body: suspend (OutputStream) -> Unit): Boolean {
            val ok = runCatching {
                val stream = withContext(Dispatchers.IO) {
                    runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: resolver.openOutputStream(uri, "w")
                } ?: error("no stream")
                stream.use { body(it) }
            }.isSuccess
            if (!ok) withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
            return ok
        }
    }
}
