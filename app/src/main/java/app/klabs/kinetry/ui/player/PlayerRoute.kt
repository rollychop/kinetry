package app.klabs.kinetry.ui.player

import app.klabs.kinetry.data.DateTicker
import app.klabs.kinetry.data.HealthConnectSync
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.ui.camera.HandBack
import app.klabs.kinetry.data.AppContainer
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.RestNotifier
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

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
    /** Opens the camera coach for an exercise, with the reps (or hold seconds) aimed for. */
    onCamera: (exerciseId: String, target: Int?) -> Unit,
    /** A camera set handed back by the coach (JSON), not yet logged. */
    cameraSet: String? = null,
    onCameraSetUsed: () -> Unit = {},
) {
    val context = LocalContext.current
    val change by rememberUpdatedState(onSettings)
    val vm: PlayerViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                // The settings come from the app's store as they change, never from this screen's copy.
                val store = AppContainer.get(context).settings
                val app = context.applicationContext
                PlayerViewModel(
                    createSavedStateHandle(), launch,
                    PlayerDeps(
                        content, training,
                        settings = { store.settings.first() },
                        updateSettings = { f -> store.update(f) },
                        alerts = RestNotifier(app),
                        settingsFlow = store.settings,
                        saveScope = AppScope,
                        clockChanges = DateTicker.clockChanges(app),
                        onSaved = { session ->
                            HealthConnectSync(app)
                                .writeIfOn(session, store.settings.first()) { id: String -> content.exercise(id)?.discipline }
                        },
                        text = PlayerText(
                            two = { a, b -> app.getString(R.string.session_title_two, a, b) },
                            more = { a, b, n -> app.getString(R.string.session_title_more, a, b, n) },
                        ),
                    ),
                )
            }
        },
    )
    // The ViewModel outlives the activity a language switch recreates: hand it each content shown (N6).
    LaunchedEffect(vm, content) { vm.useContent(content) }
    val state by vm.state.collectAsStateWithLifecycle()
    val closed by vm.closed.collectAsStateWithLifecycle()
    val unfinished by vm.unfinished.collectAsStateWithLifecycle()
    val saveFailed by vm.saveFailed.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val summary by vm.summaryState.collectAsStateWithLifecycle()
    LaunchedEffect(closed) { if (closed) onClose() }

    // The entry the camera coach was opened for (kept across process death), so its set lands there only.
    var filmedEntry by rememberSaveable { mutableStateOf<Int?>(null) }
    // A set the camera coach handed back: log it once, then clear it.
    LaunchedEffect(cameraSet, state != null) {
        if (cameraSet == null || state == null) return@LaunchedEffect
        val current = state?.current
        // Logged only to the entry it was filmed for (the player may have moved on meanwhile); say so if not.
        when (val back = HandBack.of(cameraSet, filmedEntry, current?.key, current?.exerciseId)) {
            is HandBack.Log -> vm.logCameraSet(back.set)
            HandBack.MovedOn -> Toast.makeText(context, R.string.camera_set_not_logged, Toast.LENGTH_LONG).show()
            HandBack.None -> Unit
        }
        filmedEntry = null
        onCameraSetUsed()
    }

    val s = state
    if (s == null) {
        Box(Modifier.fillMaxSize().background(Kt.colors.bg))
        return
    }
    val timed = when (val p = s.phase) {
        is Phase.Resting -> p.pausedLeftMs == null
        is Phase.Timing -> p.startedAt != null
        else -> false
    }
    // The timers are drawn on the player's own (monotonic) clock, and only while the screen is shown:
    // 10 a second while one runs, else once a second for the elapsed time. Only the parts that show a
    // time read it (PlayerScreen takes it as a function), so the rest of the screen doesn't redraw.
    var now by remember { mutableLongStateOf(vm.now()) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(timed, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = vm.now()
                delay(if (timed) 100 else 1000)
            }
        }
    }
    BackHandler(enabled = s.phase !is Phase.Done) { vm.finish() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        change { it.copy(notificationsAsked = true) }
        if (granted) vm.refreshRestAlert()
    }
    val needsAsk = remember(settings.notificationsAsked) {
        Build.VERSION.SDK_INT >= 33 && !settings.notificationsAsked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }
    val env = remember(content, settings) { PlayerEnv(content, settings, vm::previous) }
    PlayerScreen(
        state = s,
        now = { now },
        env = env,
        actions = vm,
        summary = summary,
        onSave = { feel -> vm.requestSave(feel) },
        saving = saving,
        saveFailed = saveFailed,
        onDiscard = { vm.requestDiscard() },
        onCamera = {
            s.current?.let { e ->
                val target = when (e.kind) {
                    WorkKind.STRENGTH -> s.input(e).reps ?: e.repsMax
                    WorkKind.HOLD -> e.holdSec
                    WorkKind.INTERVAL -> null
                }
                filmedEntry = e.key
                onCamera(e.exerciseId, target)
            }
        },
        askNotifications = needsAsk,
        onNotifications = { allow ->
            if (allow && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else change { it.copy(notificationsAsked = true) }
        },
    )
    unfinished?.let { other -> UnfinishedPrompt(other, onResume = vm::resumeUnfinished, onDiscard = vm::discardUnfinished) }
}
