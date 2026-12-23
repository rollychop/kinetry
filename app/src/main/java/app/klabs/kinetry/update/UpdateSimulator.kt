package app.klabs.kinetry.update

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.R
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import kotlinx.coroutines.launch

/**
 * Debug builds only (Settings → Developer → Update simulator): swaps the app's updater for one over Play's own
 * FakeAppUpdateManager, so every update surface can be seen without Play. Release builds never show the row,
 * and R8 drops this code from them.
 */
object UpdateSimulator {
    @Volatile private var fake: FakeAppUpdateManager? = null

    /** The fake in use, creating it (and switching the app to it) the first time. */
    fun fake(context: Context): FakeAppUpdateManager {
        check(BuildConfig.DEBUG) { "The update simulator is for debug builds" }
        return fake ?: synchronized(this) {
            fake ?: FakeAppUpdateManager(context.applicationContext).also {
                fake = it
                AppUpdates.get(context).useUpdater(PlayAppUpdater(it), Distribution.PLAY)
            }
        }
    }

    fun stop(context: Context) {
        fake = null
        AppUpdates.get(context).useUpdater(NoOpAppUpdater, Distribution.DEBUG)
    }

    /** An update first seen [days] days ago (Play's staleness) at [priority]. */
    fun available(context: Context, days: Int, priority: Int = 0) {
        val f = fake(context)
        f.setUpdateAvailable(BuildConfig.VERSION_CODE + 1)
        f.setClientVersionStalenessDays(days)
        f.setUpdatePriority(priority)
        f.setTotalBytesToDownload(12L * 1_048_576)
        AppScope.launch { AppUpdates.get(context).check(CheckReason.MANUAL) }
    }
}

@Composable
fun UpdateSimulatorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val margin = screenMargin()
    var last by remember { mutableStateOf("") }
    fun run(label: String, block: (FakeAppUpdateManager) -> Unit) {
        runCatching { block(UpdateSimulator.fake(context)) }.onFailure { last = "$label: ${it.message}" }.onSuccess { last = label }
    }
    val rows: List<Pair<String, () -> Unit>> = listOf(
        "Available · day 0 (dot only)" to { UpdateSimulator.available(context, 0); last = "day 0" },
        "Available · day 3 (soft card)" to { UpdateSimulator.available(context, 3); last = "day 3" },
        "Available · day 12 (countdown)" to { UpdateSimulator.available(context, 12); last = "day 12" },
        "Available · day 14 (forced)" to { UpdateSimulator.available(context, 14); last = "day 14" },
        "Priority 5 (force now)" to { UpdateSimulator.available(context, 0, priority = 5); last = "priority 5" },
        "Accept the flow and start the download" to { run("download started") { it.userAcceptsUpdate(); it.downloadStarts() } },
        "Progress 42 %" to { run("42 %") { it.setBytesDownloaded(12L * 1_048_576 * 42 / 100) } },
        "Download complete" to { run("downloaded") { it.downloadCompletes() } },
        "Download fails" to { run("failed") { it.downloadFails() } },
        "Install completes" to { run("installed") { it.installCompletes() } },
        "No update" to { run("no update") { it.setUpdateNotAvailable(); AppScope.launch { AppUpdates.get(context).check(CheckReason.MANUAL) } } },
        "Stop the simulator" to { UpdateSimulator.stop(context); last = "stopped" },
    )
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Headline(stringResource(R.string.settings_update_sim), Modifier.padding(start = margin, end = margin, bottom = 8.dp)) }
            item {
                Text(
                    stringResource(R.string.settings_update_sim_sub) + if (last.isNotEmpty()) " · $last" else "",
                    style = Kt.type.bodyS, color = Kt.colors.inkMuted, modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
                )
            }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    rows.forEachIndexed { i, (label, action) ->
                        if (i > 0) RowDivider()
                        KtRow(label, onClick = action)
                    }
                }
            }
        }
    }
}
