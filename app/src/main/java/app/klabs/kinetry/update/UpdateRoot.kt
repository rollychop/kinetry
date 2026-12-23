package app.klabs.kinetry.update

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.LogTransfer
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Hosts the update surfaces around the app (docs/release-checklist.md "In-app updates"): provides
 * [LocalUpdateState] to Home and Settings, lays the forced screen over everything when it is due, shows the
 * What's-new sheet once after an update, and drives the checks from the lifecycle (cold start, resume, Home).
 * [backup] writes the user's export (the forced screen's "Back up my data").
 */
@Composable
fun UpdateRoot(
    controller: UpdateController,
    onboarded: Boolean,
    backup: suspend (java.io.OutputStream) -> Unit,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val ui by controller.ui.collectAsStateWithLifecycle()
    var github by remember { mutableStateOf<GitHubState>(GitHubState.Idle) }
    var whatsNew by remember { mutableStateOf(false) }
    var forcedFlow by remember { mutableStateOf(false) }
    val backupNow by rememberUpdatedState(backup)

    val flow = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        controller.onFlowResult(r.resultCode, forcedFlow)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) AppScope.launch { LogTransfer.writeDocument(context.contentResolver, uri) { backupNow(it) } }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> controller.requestCheck(CheckReason.RESUME)
                Lifecycle.Event.ON_STOP -> controller.onBackground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(controller) {
        AppUpdates.coldStart(controller)
        if (controller.takeWhatsNew()) whatsNew = true
    }
    LaunchedEffect(onboarded, whatsNew) { controller.setOverlay(!onboarded || whatsNew) }

    val actions = remember(controller, context) {
        object : UpdateActions {
            override fun update(forced: Boolean) {
                forcedFlow = forced
                AppScope.launch { controller.update(flow, forced) }
            }
            override fun later() { controller.later() }
            override fun dismissForToday() { controller.dismissForToday() }
            override fun restart() { AppScope.launch { controller.restart() } }
            override fun continueForNow() = controller.continueForNow()
            override fun openPlay() { AppUpdates.openPlayListing(context) }
            override fun backup() = export.launch("kinetry-${LocalDate.now()}.json")
            override fun checkNow() = controller.requestCheck(CheckReason.MANUAL)
            override fun onHome() = controller.requestCheck(CheckReason.HOME)
            override fun checkGitHub() {
                if (github == GitHubState.Checking) return
                github = GitHubState.Checking
                AppScope.launch { github = GitHubState.of(AppUpdates.checkGitHub(context)) }
            }
            override fun openRelease(url: String) { AppUpdates.openReleasePage(context, url) }
            override fun leave() { (context as? Activity)?.moveTaskToBack(true) }
        }
    }
    val metered = remember(ui.decision) { AppUpdates.metered(context) }
    val state = UpdateState(ui, BuildConfig.VERSION_NAME, metered, github, AppUpdates.buildAgeDays(), actions)
    val forced = onboarded && forcedShown(ui)
    CompositionLocalProvider(LocalUpdateState provides state) {
        Box(Modifier.fillMaxSize()) {
            // Under the forced screen the app keeps its state but takes no touches and isn't read by TalkBack.
            Box(if (forced) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) { content() }
            if (forced) ForcedUpdateOverlay(state)
        }
        if (whatsNew) WhatsNewSheet { whatsNew = false }
    }
}
