package app.klabs.kinetry.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.filled.Delete
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.ImportError
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.core.log.Importer
import app.klabs.kinetry.data.ImportMode
import app.klabs.kinetry.data.ImportOutcome
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.player.DangerButton
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What Settings → Data does with the log. Everything stays on the phone: files go where the user picks. */
interface DataActions {
    /** The whole log as Kinetry's JSON. */
    suspend fun exportJson(): String

    /** Every set as a CSV row. */
    suspend fun exportCsv(): String

    suspend fun import(file: ExportFile, mode: ImportMode): ImportOutcome

    suspend fun deleteAll()

    /** Sessions in the log now, to say what Replace would remove. */
    val sessionCount: Int

    object None : DataActions {
        override suspend fun exportJson() = ""
        override suspend fun exportCsv() = ""
        override suspend fun import(file: ExportFile, mode: ImportMode) = ImportOutcome(0, 0, 0)
        override suspend fun deleteAll() = Unit
        override val sessionCount: Int = 0
    }
}

/** An export is small; anything over this is refused rather than read whole. */
private const val MAX_IMPORT_BYTES = 20 * 1024 * 1024

/** Reads at most [max] bytes; null when the stream holds more. */
private fun readCapped(input: java.io.InputStream, max: Int): ByteArray? {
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

/** A Data sheet that is open. */
sealed interface DataSheet {
    data class Import(val result: ImportResult.Ok, val confirmReplace: Boolean = false) : DataSheet
    data object Delete : DataSheet
}

/** The Data section's state: its file launchers and open sheet, kept above the list so they survive scrolling. */
class DataController internal constructor(
    val exportJson: () -> Unit,
    val exportCsv: () -> Unit,
    val import: () -> Unit,
    internal val sheetState: androidx.compose.runtime.MutableState<DataSheet?>,
    internal val applyImport: (DataSheet.Import, ImportMode) -> Unit,
    internal val deleteAll: () -> Unit,
    internal val sessionCount: Int,
) {
    var sheet: DataSheet?
        get() = sheetState.value
        set(v) { sheetState.value = v }
}

/**
 * Export JSON / CSV through the system's file picker (Storage Access Framework), import a JSON export
 * (checked first, then merged or, after a second question, replacing), and delete everything (asked once).
 */
@Composable
fun rememberDataController(data: DataActions, toast: ToastState, initial: DataSheet? = null): DataController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheet = remember { mutableStateOf(initial) }
    val today = LocalDate.now()
    val exported = stringResource(R.string.data_exported)
    val failed = stringResource(R.string.data_write_failed)
    val res = context.resources
    val errors = mapOf(
        ImportError.NOT_JSON to stringResource(R.string.data_error_not_json),
        ImportError.NOT_KINETRY to stringResource(R.string.data_error_not_kinetry),
        ImportError.NEWER_SCHEMA to stringResource(R.string.data_error_newer),
        ImportError.BAD_VALUES to stringResource(R.string.data_error_values),
    )
    val deleted = stringResource(R.string.data_deleted)

    fun write(uri: Uri?, text: suspend () -> String) {
        if (uri == null) return
        scope.launch {
            val ok = runCatching {
                val body = text()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(body.toByteArray(Charsets.UTF_8)) } ?: error("no stream")
                }
            }.isSuccess
            toast.show(if (ok) exported else failed)
        }
    }

    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> write(uri) { data.exportJson() } }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> write(uri) { data.exportCsv() } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { s -> readCapped(s, MAX_IMPORT_BYTES)?.toString(Charsets.UTF_8) }
                }
            }.getOrNull()
            when (val r = if (text == null) ImportResult.Failed(ImportError.NOT_JSON) else Importer.parse(text)) {
                is ImportResult.Ok -> sheet.value = DataSheet.Import(r)
                is ImportResult.Failed -> toast.show(errors.getValue(r.error))
            }
        }
    }
    return DataController(
        exportJson = { json.launch("kinetry-$today.json") },
        exportCsv = { csv.launch("kinetry-sets-$today.csv") },
        import = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
        sheetState = sheet,
        applyImport = { s, mode ->
            sheet.value = null
            scope.launch {
                val out = runCatching { data.import(s.result.file, mode) }.getOrNull()
                toast.show(if (out == null) failed else res.getQuantityString(R.plurals.data_imported, out.sessions, out.sessions))
            }
        },
        deleteAll = {
            sheet.value = null
            scope.launch { data.deleteAll(); toast.show(deleted) }
        },
        sessionCount = data.sessionCount,
    )
}

/** The four Data rows. */
@Composable
fun DataRows(ctrl: DataController) {
    val margin = screenMargin()
    RowGroup(Modifier.padding(horizontal = margin)) {
        KtRow(stringResource(R.string.data_export_json), subtitle = stringResource(R.string.data_export_json_sub), chevron = true, onClick = ctrl.exportJson)
        RowDivider()
        KtRow(stringResource(R.string.data_export_csv), subtitle = stringResource(R.string.data_export_csv_sub), chevron = true, onClick = ctrl.exportCsv)
        RowDivider()
        KtRow(stringResource(R.string.data_import), subtitle = stringResource(R.string.data_import_sub), chevron = true, onClick = ctrl.import)
        RowDivider()
        KtRow(
            stringResource(R.string.settings_delete), subtitle = stringResource(R.string.data_delete_sub),
            onClick = { ctrl.sheet = DataSheet.Delete },
            // Trailing, where the other rows have their chevron, so every title lines up.
            trailing = { Icon(androidx.compose.material.icons.Icons.Filled.Delete, null, tint = Kt.colors.error) },
        )
    }
}

/** The import and delete sheets, drawn outside the list. */
@Composable
fun DataSheets(ctrl: DataController) {
    when (val s = ctrl.sheet) {
        is DataSheet.Import -> ImportSheet(
            s, ctrl.sessionCount,
            onMode = { mode ->
                if (mode == ImportMode.REPLACE && !s.confirmReplace) ctrl.sheet = s.copy(confirmReplace = true) else ctrl.applyImport(s, mode)
            },
            onDismiss = { ctrl.sheet = null },
        )
        DataSheet.Delete -> KtSheet({ ctrl.sheet = null }) {
            SheetTitle(stringResource(R.string.data_delete_title), stringResource(R.string.data_delete_body))
            DangerButton(stringResource(R.string.data_delete_confirm), ctrl.deleteAll)
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.finish_keep), { ctrl.sheet = null }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
        null -> Unit
    }
}

@Composable
private fun ImportSheet(s: DataSheet.Import, here: Int, onMode: (ImportMode) -> Unit, onDismiss: () -> Unit) {
    val c = Kt.colors
    val r = s.result
    val zone = ZoneId.systemDefault()
    fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
    KtSheet(onDismiss) {
        val sessions = r.file.sessions.size
        val first = day(r.firstAt)
        val last = day(r.lastAt)
        SheetTitle(
            stringResource(R.string.data_import_title),
            annotation = pluralStringResource(R.plurals.data_found_sessions, sessions, sessions) + " · " +
                pluralStringResource(R.plurals.set_count, r.sets, r.sets),
        )
        if (first != null && last != null) {
            Text(stringResource(R.string.data_import_range, shortDate(first), shortDate(last)), style = Kt.type.body, color = c.ink)
            Spacer(Modifier.height(12.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.confirmReplace) {
                Text(pluralStringResource(R.plurals.data_replace_warning, here, here), style = Kt.type.body, color = c.ink)
                DangerButton(stringResource(R.string.data_replace_confirm), { onMode(ImportMode.REPLACE) })
                KtButton(stringResource(R.string.data_merge), { onMode(ImportMode.MERGE) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
            } else {
                Text(stringResource(R.string.data_merge_body), style = Kt.type.bodyS, color = c.inkMuted)
                KtButton(stringResource(R.string.data_merge), { onMode(ImportMode.MERGE) }, Modifier.fillMaxWidth(), tall = true)
                KtButton(stringResource(R.string.data_replace), { onMode(ImportMode.REPLACE) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
            }
        }
    }
}
