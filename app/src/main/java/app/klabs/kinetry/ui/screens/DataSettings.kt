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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.size
import app.klabs.kinetry.R
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.ImportError
import app.klabs.kinetry.core.log.ImportResult
import app.klabs.kinetry.data.ImportMode
import app.klabs.kinetry.data.LogTransfer
import app.klabs.kinetry.data.ImportOutcome
import app.klabs.kinetry.data.ReplayUsage
import androidx.compose.runtime.LaunchedEffect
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
    /** Writes the whole log as Kinetry's JSON to [out] (off the main thread). */
    suspend fun exportJson(out: java.io.OutputStream)

    /** Writes every set as a CSV row to [out] (off the main thread). */
    suspend fun exportCsv(out: java.io.OutputStream)

    suspend fun import(file: ExportFile, mode: ImportMode): ImportOutcome

    suspend fun deleteAll()

    /** Sessions in the log now, to say what Replace would remove. */
    val sessionCount: Int

    /** Motion replays kept on this phone now (tidied first); null when the app keeps none. */
    suspend fun replayUsage(): ReplayUsage? = null

    /** Deletes every motion replay; the sets and their counts stay. */
    suspend fun deleteReplays() = Unit

    object None : DataActions {
        override suspend fun exportJson(out: java.io.OutputStream) = Unit
        override suspend fun exportCsv(out: java.io.OutputStream) = Unit
        override suspend fun import(file: ExportFile, mode: ImportMode) = ImportOutcome(0, 0, 0)
        override suspend fun deleteAll() = Unit
        override val sessionCount: Int = 0
    }
}

/** A Data sheet that is open. */
sealed interface DataSheet {
    data class Import(val result: ImportResult.Ok, val confirmReplace: Boolean = false) : DataSheet
    data object Delete : DataSheet
    data object DeleteReplays : DataSheet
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
    internal val busyState: androidx.compose.runtime.MutableState<Boolean> = mutableStateOf(false),
    internal val replayState: androidx.compose.runtime.MutableState<ReplayUsage?> = mutableStateOf(null),
    internal val deleteReplays: () -> Unit = {},
) {
    /** Motion replays kept now, once read (null: none kept by this app, or not read yet). */
    val replays: ReplayUsage? get() = replayState.value

    var sheet: DataSheet?
        get() = sheetState.value
        set(v) { sheetState.value = v }

    /** True while an export, import or delete runs; the rows ignore taps until it ends (show it as busy). */
    val busy: Boolean get() = busyState.value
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
        ImportError.TOO_LARGE to stringResource(R.string.data_error_too_large),
    )
    val deleted = stringResource(R.string.data_deleted)
    val replaysDeleted = stringResource(R.string.data_replays_deleted)
    val busy = remember { mutableStateOf(false) }
    val replays = remember { mutableStateOf<ReplayUsage?>(null) }
    // Read when Settings opens (the app tidies the folder first) and again after anything that may change it.
    LaunchedEffect(data, busy.value) {
        if (!busy.value) replays.value = runCatching { data.replayUsage() }.getOrNull()
    }

    /** Runs [work] unless something else is running; the rows stay inert until it ends. */
    fun guarded(work: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        // Holds the update guard (no update restarts the app mid-write); released however the work ends.
        app.klabs.kinetry.ui.session.ActiveSessionGuard.acquire(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DATA_TRANSFER)
        scope.launch {
            try { work() } finally {
                busy.value = false
                app.klabs.kinetry.ui.session.ActiveSessionGuard.release(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DATA_TRANSFER)
            }
        }
    }

    fun write(uri: Uri?, body: suspend (java.io.OutputStream) -> Unit) {
        if (uri == null) return
        guarded {
            val ok = LogTransfer.writeDocument(context.contentResolver, uri, body)
            toast.show(if (ok) exported else failed)
        }
    }

    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> write(uri) { data.exportJson(it) } }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> write(uri) { data.exportCsv(it) } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        guarded {
            val r = runCatching {
                withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri) }?.use { LogTransfer.read(it) }
            }.getOrNull() ?: ImportResult.Failed(ImportError.NOT_JSON)
            when (r) {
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
            guarded {
                val out = runCatching { data.import(s.result.file, mode) }.getOrNull()
                toast.show(if (out == null) failed else importMessage(res, out))
            }
        },
        deleteAll = {
            sheet.value = null
            guarded {
                val ok = runCatching { data.deleteAll() }.isSuccess
                toast.show(if (ok) deleted else failed)
            }
        },
        sessionCount = data.sessionCount,
        busyState = busy,
        replayState = replays,
        deleteReplays = {
            sheet.value = null
            guarded {
                val ok = runCatching { data.deleteReplays() }.isSuccess
                toast.show(if (ok) replaysDeleted else failed)
            }
        },
    )
}

/**
 * The four Data rows. While an export, import or delete runs they're greyed and don't take a tap, and a
 * "Working on it…" line with a small ink spinner heads the group (announced once).
 */
@Composable
fun DataRows(ctrl: DataController) {
    val margin = screenMargin()
    val busy = ctrl.busy
    val on = !busy
    RowGroup(Modifier.padding(horizontal = margin)) {
        if (busy) {
            KtRow(
                stringResource(R.string.data_working),
                Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                leading = {
                    androidx.compose.material3.CircularProgressIndicator(
                        Modifier.size(20.dp), color = Kt.colors.ink, strokeWidth = 2.dp, trackColor = Kt.colors.hairline,
                    )
                },
            )
            RowDivider()
        }
        KtRow(stringResource(R.string.data_export_json), subtitle = stringResource(R.string.data_export_json_sub), chevron = true, onClick = ctrl.exportJson, enabled = on)
        RowDivider()
        KtRow(stringResource(R.string.data_export_csv), subtitle = stringResource(R.string.data_export_csv_sub), chevron = true, onClick = ctrl.exportCsv, enabled = on)
        RowDivider()
        KtRow(stringResource(R.string.data_import), subtitle = stringResource(R.string.data_import_sub), chevron = true, onClick = ctrl.import, enabled = on)
        RowDivider()
        KtRow(
            stringResource(R.string.settings_delete), subtitle = stringResource(R.string.data_delete_sub),
            onClick = { ctrl.sheet = DataSheet.Delete }, enabled = on,
            // Trailing, where the other rows have their chevron, so every title lines up.
            trailing = { Icon(androidx.compose.material.icons.Icons.Filled.Delete, null, tint = if (on) Kt.colors.error else Kt.colors.inkMuted) },
        )
    }
    val usage = ctrl.replays ?: return
    // Motion replays: what they take on this phone, and deleting them all (the sets stay).
    RowGroup(Modifier.padding(start = margin, end = margin, top = 12.dp)) {
        KtRow(
            stringResource(R.string.data_replays),
            subtitle = if (usage.count == 0) stringResource(R.string.data_replays_none) else pluralStringResource(
                R.plurals.data_replays_sub, usage.count, usage.count, app.klabs.kinetry.ui.replay.fileSize(usage.bytes),
            ),
        )
        if (usage.count > 0) {
            RowDivider()
            KtRow(
                stringResource(R.string.data_replays_delete),
                onClick = { ctrl.sheet = DataSheet.DeleteReplays }, enabled = on,
                trailing = { Icon(androidx.compose.material.icons.Icons.Filled.Delete, null, tint = if (on) Kt.colors.error else Kt.colors.inkMuted) },
            )
        }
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
        DataSheet.DeleteReplays -> KtSheet({ ctrl.sheet = null }) {
            val n = ctrl.replays?.count ?: 0
            SheetTitle(pluralStringResource(R.plurals.data_replays_delete_title, n, n), stringResource(R.string.data_replays_delete_body))
            DangerButton(stringResource(R.string.data_replays_delete), ctrl.deleteReplays)
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.data_replays_keep), { ctrl.sheet = null }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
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

/**
 * "Imported 3 sessions", and for a file with diet data what that added, or that it couldn't be imported (the
 * diet import is one transaction, so a failure leaves the diet data as it was; D3 review #6).
 */
internal fun importMessage(res: android.content.res.Resources, out: ImportOutcome): String {
    val sessions = res.getQuantityString(R.plurals.data_imported, out.sessions, out.sessions)
    val d = out.diet ?: return sessions
    val diet = if (!d.ok) res.getString(R.string.data_imported_diet_failed)
    else listOfNotNull(
        res.getString(R.string.data_imported_diet, d.entries, d.weighIns, d.measurements),
        if (d.skipped > 0) res.getQuantityString(R.plurals.data_imported_diet_skipped, d.skipped, d.skipped) else null,
    ).joinToString(" ")
    return "$sessions. $diet"
}
