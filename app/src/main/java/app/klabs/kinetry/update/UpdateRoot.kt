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
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.LogTransfer
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.ui.session.ActiveSessionGuard
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Hosts the update surfaces around the app (docs/release-checklist.md "In-app updates"): provides
 * [LocalUpdateState] to Home and Settings, lays the forced screen over everything when it is due, shows the
 * What's-new sheet once after an update, and drives the checks from the lifecycle (cold start, resume, Home).
 * [backup] writes the user's export (the forced screen's "Back up my data").
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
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
        if (uri != null) {
            // Holds the guard while writing: no restart or silent install under the backup.
            ActiveSessionGuard.acquire(ActiveSessionGuard.Holder.DATA_TRANSFER)
            AppScope.launch {
                try {
                    LogTransfer.writeDocument(context.contentResolver, uri) { backupNow(it) }
                } finally {
                    ActiveSessionGuard.release(ActiveSessionGuard.Holder.DATA_TRANSFER)
                }
            }
        }
    }

    // Resume checks follow a download or a flow under way. The silent install is driven by the whole app going to
    // the background (AppUpdates: ProcessLifecycleOwner), never by this activity's ON_STOP: a file picker, the
    // Chrome sheet or a rotation stops the activity too.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) controller.requestCheck(CheckReason.RESUME)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var restBlocked by remember { mutableStateOf(false) }
    LaunchedEffect(ui.decision) { restBlocked = false }
    LaunchedEffect(controller) {
        AppUpdates.coldStart(controller)
        if (controller.takeWhatsNew()) whatsNew = true
    }
    LaunchedEffect(onboarded, whatsNew) { controller.setOverlay(!onboarded || whatsNew) }

    val actions = remember(controller, context) {
        object : UpdateActions {
            override fun update(forced: Boolean) {
                forcedFlow = forced
                AppScope.launch {
                    // When Play won't open its flexible flow from the card, its store page still updates.
                    if (!controller.update(flow, forced) && !forced && controller.ui.value.decision != UpdateDecision.None) {
                        AppUpdates.openPlayListing(context)
                    }
                }
            }
            override fun later() { controller.later() }
            override fun dismissForToday() { controller.dismissForToday() }
            override fun restart() {
                AppScope.launch { if (!controller.restart() && controller.restBlocked()) restBlocked = true }
            }
            override fun continueForNow() = controller.continueForNow()
            override fun openPlay() {
                if (forcedShown(controller.ui.value)) controller.onOpenedPlayFromForced()
                AppUpdates.openPlayListing(context)
            }
            override fun openStorage() { AppUpdates.openStorageSettings(context) }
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
    // An immediate flow left open in Play (the user left its screen, or the process died): open it again, once.
    val resume by controller.resumeImmediate.collectAsStateWithLifecycle()
    LaunchedEffect(resume) {
        if (resume) {
            controller.resumeTaken()
            actions.update(forced = true)
        }
    }
    val metered = remember(ui.decision) { AppUpdates.metered(context) }
    val state = UpdateState(ui, BuildConfig.VERSION_NAME, metered, github, AppUpdates.buildAgeDays(), actions, restBlocked)
    val forced = onboarded && forcedShown(ui)
    CompositionLocalProvider(LocalUpdateState provides state) {
        Box(Modifier.fillMaxSize()) {
            // Under the forced screen the app keeps its state but takes no touches, isn't read by TalkBack and
            // can't take keyboard focus (a hardware keyboard's Tab stays on the forced screen).
            Box(
                if (forced) Modifier.fillMaxSize().clearAndSetSemantics { }.focusProperties { enter = { FocusRequester.Cancel } }.focusGroup() else Modifier.fillMaxSize(),
            ) { content() }
            if (forced) ForcedUpdateOverlay(state)
        }
        if (whatsNew) WhatsNewSheet { whatsNew = false }
    }
}
