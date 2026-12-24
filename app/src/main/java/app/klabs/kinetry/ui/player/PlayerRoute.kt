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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.awaitCancellation
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.audio.CueEvents
import app.klabs.kinetry.audio.CueOwnership
import app.klabs.kinetry.audio.LocalCueEvents
import app.klabs.kinetry.core.cue.CueFocus
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.PlannedCue
import app.klabs.kinetry.core.cue.PlayerCuePlan
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.rememberHaptics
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
        // A hands-free lead-in ("Starts in 5 s").
        Phase.Ready -> s.readyAt != null
        else -> false
    }
    // The timers are drawn on the player's own (monotonic) clock, and only while the screen is shown:
    // 10 a second while one runs, else once a second for the elapsed time. Only the parts that show a
    // time read it (PlayerScreen takes it as a function), so the rest of the screen doesn't redraw.
    var now by remember { mutableLongStateOf(vm.now()) }
    val lifecycle = LocalLifecycleOwner.current
    // The numeral flips on the whole second the countdown's tick plays at (not up to 100 ms later).
    val dueAt by rememberUpdatedState(PlayerCuePlan.dueAt(s))
    LaunchedEffect(timed, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val t = vm.now()
                now = t
                delay(if (timed) nextRedrawMs(dueAt, t) else 1000)
            }
        }
    }
    BackHandler(enabled = s.phase !is Phase.Done) { vm.finish() }

    // Cues (M-S): every sound and haptic of the player comes from the one cue scheduler, on the player's
    // clock, and only while the screen is shown; in the background the rest notification takes over.
    // The player owns the cues while it is shown (an owner token: the camera coach's late teardown during
    // a navigation transition can't wipe the player's plan, nor the player's the coach's).
    val cues = remember { AppContainer.get(context).cues }
    val haptics = rememberHaptics(settings.haptics)
    val owner = remember(cues) { CueOwnership(cues, vm::now) }.owner
    SideEffect {
        cues.haptics = haptics
        cues.apply(settings)
    }
    DisposableEffect(haptics) {
        onDispose { if (cues.haptics === haptics) cues.haptics = null }
    }
    // The spoken yoga timer (M-V): its own voice while the session has holds and the voice is on.
    val voice = rememberPlayerVoice(s.entries, s.cursor, content, settings, cues)
    val latest by rememberUpdatedState(s)
    // The hands-free screen is up (guided mode G-A); kept across rotation and process death.
    var handsFree by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(
        s, settings.voiceDetail, settings.voiceDetailPicked, voice.holdVoice, settings.breathStyle, settings.breathPace,
        settings.tempo, settings.earphoneButtons, settings.handsFreeMode, handsFree,
    ) { cues.player(owner, s) }
    // Guided mode G-A: the hands-free screen, the session track (Air bed, silence for earphones), the
    // earphone buttons, and the guide held whenever the player leaves the screen.
    val guided = s.guide != null
    val earphones = remember { app.klabs.kinetry.audio.EarphoneButtons(context) }
    SideEffect {
        val signals = buildSet {
            if (handsFree && settings.handsFreeMode == app.klabs.kinetry.data.HANDS_FREE_FLOOR) add(app.klabs.kinetry.core.cue.DoneSignal.SCREEN)
            if (settings.earphoneButtons) add(app.klabs.kinetry.core.cue.DoneSignal.BUTTON)
            if (isEmpty()) add(app.klabs.kinetry.core.cue.DoneSignal.TAP)
        }
        cues.guideOptions = cues.guideOptions.copy(signals = signals)
        earphones.onDone = vm::done
        earphones.onToggle = vm::toggleGuide
        // Previous says the last line again only while it is fresh (code review F17): never a line minutes old.
        earphones.onRepeat = {
            cues.caption.value?.takeIf { vm.now() < it.untilMs + REPEAT_FRESH_MS }?.text
                ?.let { cues.say(it, app.klabs.kinetry.core.cue.CueLevel.P1) }
        }
    }
    val airChosen = settings.breathStyle.isBed && s.entries.any { it.breathe }
    val trackOpen = (guided || airChosen) && s.phase !is Phase.Done
    val buttonsOn = guided && settings.earphoneButtons && s.phase !is Phase.Done
    LaunchedEffect(lifecycle, trackOpen, buttonsOn) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            cues.sessionTrack(owner, trackOpen)
            if (buttonsOn) earphones.start(s.source.title)
            try {
                awaitCancellation()
            } finally {
                cues.sessionTrack(owner, false)
                earphones.stop()
            }
        }
    }
    DisposableEffect(lifecycle) {
        // Not on a rotation or a language switch (the same workout goes on in the new activity).
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_STOP && !changingConfiguration(context)) vm.background()
        }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    // Settings → More → Hands-free screen after 20 s without a touch (off by default: owner decision D6).
    var lastTouch by remember { mutableLongStateOf(vm.now()) }
    // Only once a mode is picked: the "Where's your phone?" picker never opens by itself over a set (UI critique U15).
    if (settings.handsFreeAutoOn && settings.handsFreeMode != null && guided && !handsFree && s.phase !is Phase.Done) {
        LaunchedEffect(lastTouch) {
            delay(HANDS_FREE_AUTO_MS)
            handsFree = true
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            cues.player(owner, latest)
            try {
                cues.drive(owner)
            } finally {
                cues.pause(owner)
            }
        }
    }
    // R8: with the media volume all the way down, say once per workout that cues are felt and seen only.
    val toast = rememberToast()
    val mutedText = stringResource(R.string.player_media_muted)
    var mutedWarnedFor by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(s.startedAt) {
        if (mutedWarnedFor != s.startedAt && (settings.cueSounds || settings.voiceCues) && cues.mediaMuted()) {
            mutedWarnedFor = s.startedAt
            toast.show(mutedText)
        }
    }
    // The PR sound waits for the finish chord to end (two bells at once would blur both).
    val cueScope = rememberCoroutineScope()
    val cueEvents = remember(cues, s.startedAt) {
        CueEvents {
            cueScope.launch {
                delay(cues.msUntilQuiet().let { if (it > 0) it + PR_AFTER_MS else 0 })
                if (cues.isOwner(owner)) cues.event(PlannedCue("pr:${s.startedAt}", 0, sound = CueSound.PR, focus = CueFocus.BURST))
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        change { it.copy(notificationsAsked = true) }
        if (granted) vm.refreshRestAlert()
    }
    val needsAsk = remember(settings.notificationsAsked) {
        Build.VERSION.SDK_INT >= 33 && !settings.notificationsAsked &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }
    val env = remember(content, settings) { PlayerEnv(content, settings, liveClock = vm::now, previous = vm::previous) }
    CompositionLocalProvider(LocalCueEvents provides cueEvents, LocalVoiceUi provides voice.ui) {
    // Any touch (seen, never taken) restarts the 20 s before the hands-free screen opens by itself.
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    lastTouch = vm.now()
                }
            }
        },
    ) {
    PlayerScreen(
        state = s,
        toast = toast,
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
        handsFree = handsFree,
        handsFreeMode = settings.handsFreeMode,
        onHandsFree = { handsFree = it },
        onHandsFreeMode = { m -> change { it.copy(handsFreeMode = m) } },
        guideChip = !settings.guideChipSeen,
        onGuideChip = { yes -> if (yes) vm.tryHandsFree() else vm.dismissGuideChip() },
        onNotifications = { allow ->
            if (allow && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else change { it.copy(notificationsAsked = true) }
        },
    )
    }
    }
    unfinished?.let { other -> UnfinishedPrompt(other, onResume = vm::resumeUnfinished, onDiscard = vm::discardUnfinished) }
}

/** The gap after the finish chord before the PR sound. */
private const val PR_AFTER_MS = 150L

/**
 * How long until the running timer's numeral next changes, at most 100 ms: the redraw lands on the whole
 * second where the countdown tick plays (critique M-S #11), not up to 100 ms after it.
 */
internal fun nextRedrawMs(dueAt: Long?, now: Long): Long {
    if (dueAt == null) return 100
    val untilFlip = Math.floorMod(dueAt - now, 1000L)
    return if (untilFlip in 1..100) untilFlip else 100
}

/** The hands-free screen opens by itself after this long without a touch (when the setting is on). */
private const val HANDS_FREE_AUTO_MS = 20_000L

/** True while the activity behind [context] is being recreated for a configuration change. */
private fun changingConfiguration(context: android.content.Context): Boolean {
    var c: android.content.Context? = context
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c.isChangingConfigurations
        c = c.baseContext
    }
    return false
}

/** Previous on the earphones repeats the last line for this long after its caption ends. */
private const val REPEAT_FRESH_MS = 5_000L
