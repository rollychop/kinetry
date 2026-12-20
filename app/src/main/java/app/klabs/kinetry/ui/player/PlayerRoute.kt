package app.klabs.kinetry.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestNotifier
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The player as a navigation destination: its ViewModel (kept per back-stack entry, restored after
 * process death), the clock for the timers, the notification permission asked when the first rest
 * starts, and Back opening the finish summary rather than leaving.
 */
@Composable
fun PlayerRoute(
    launch: PlayerLaunch,
    content: ContentRepository,
    settings: AppSettings,
    onSettings: ((AppSettings) -> AppSettings) -> Unit,
    training: TrainingRepository,
    onClose: () -> Unit,
    onCamera: () -> Unit,
) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(settings)
    val change by rememberUpdatedState(onSettings)
    val vm: PlayerViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                PlayerViewModel(
                    createSavedStateHandle(), launch,
                    PlayerDeps(
                        content, training,
                        settings = { latest },
                        updateSettings = { f -> change(f) },
                        alerts = RestNotifier(context),
                    ),
                )
            }
        },
    )
    val state by vm.state.collectAsState()
    val closed by vm.closed.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(closed) { if (closed) onClose() }

    val s = state
    if (s == null) {
        Box(Modifier.fillMaxSize().background(Kt.colors.bg))
        return
    }
    val timed = s.phase is Phase.Resting || (s.phase as? Phase.Timing)?.startedAt != null
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timed) {
        while (true) {
            now = System.currentTimeMillis()
            delay(if (timed) 100 else 1000)
        }
    }
    BackHandler(enabled = s.phase !is Phase.Done) { vm.finish() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        change { it.copy(notificationsAsked = true) }
        if (granted) vm.refreshRestAlert()
    }
    val needsAsk = Build.VERSION.SDK_INT >= 33 && !settings.notificationsAsked &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    val summary = remember(s.phase is Phase.Done, s.sets) { if (s.phase is Phase.Done) vm.summary() else null }
    PlayerScreen(
        state = s,
        now = now,
        env = PlayerEnv(content, settings, vm::previous),
        actions = vm,
        summary = summary,
        onSave = { feel -> scope.launch { vm.save(feel) } },
        onDiscard = { scope.launch { vm.discard() } },
        onCamera = onCamera,
        askNotifications = needsAsk,
        onNotifications = { allow ->
            if (allow && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else change { it.copy(notificationsAsked = true) }
        },
    )
}
