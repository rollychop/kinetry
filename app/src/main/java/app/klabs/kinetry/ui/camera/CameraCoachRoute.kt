package app.klabs.kinetry.ui.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.camera.CoachEvent
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.camera.MediaPipeLandmarker
import app.klabs.kinetry.camera.PoseAnalyzer
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.rememberCueText
import app.klabs.kinetry.ui.rememberHaptics
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Where the coach was opened from: a workout in progress gets the set back; elsewhere it is saved alone. */
enum class CoachOrigin { STANDALONE, PLAYER }

/**
 * One camera set: the coach session, its single worker thread (camera analysis, detection results and
 * every coach update), the MediaPipe landmarker, the end summary and saving it. The camera itself is
 * bound by the screen, which hands frames to [analyzer].
 */
class CoachViewModel(
    context: Context,
    val exercise: Exercise,
    val spec: CameraSpec,
    private val origin: CoachOrigin,
    private val training: TrainingRepository,
    holdTargetSec: Int,
    private val wallClock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val app = context.applicationContext
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "kinetry-coach").apply { priority = Thread.NORM_PRIORITY + 1 } }
    val pipeline = CoachPipeline<Bitmap>(
        Coaches.session(spec), executor, SystemClock::uptimeMillis,
        oneSided = exercise.sides && spec.view == CameraView.FRONT && spec.kind == CameraKind.HOLD,
        holdTargetSec = holdTargetSec,
    )
    val analyzer = PoseAnalyzer(pipeline)

    private val _startFailed = MutableStateFlow(false)
    /** True when the landmarker (or the camera) couldn't start: the screen offers to log by hand. */
    val startFailed: StateFlow<Boolean> = _startFailed.asStateFlow()

    private val _summary = MutableStateFlow<SessionSummary?>(null)
    val summary: StateFlow<SessionSummary?> = _summary.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    /** Using the GPU delegate (the performance overlay says which). */
    var gpu = false
        private set

    private var startedAt = 0L
    private var savedUid: String? = null

    init {
        executor.execute {
            try {
                pipeline.attach(MediaPipeLandmarker.create(app, pipeline))
            } catch (e: Throwable) {
                _startFailed.value = true
            }
        }
    }

    fun cameraFailed() {
        _startFailed.value = true
    }

    /** Counting began (the countdown ended). */
    fun started() {
        startedAt = wallClock()
    }

    /** Ends the set and shows its summary. */
    fun end() {
        if (pipeline.isEnded) return
        pipeline.end { s -> _summary.value = s }
    }

    /** The set as it will be logged (null before the end). */
    fun cameraSet(): CameraSet? = _summary.value?.let { CameraLog.fromSummary(it, spec.kind == CameraKind.HOLD) }

    /**
     * Saves the set alone (from Today or the exercise page) as a one-set session with its camera result.
     * Returns true when saved; a second call saves nothing more.
     */
    suspend fun saveStandalone(title: String): Boolean {
        if (origin != CoachOrigin.STANDALONE || _saving.value) return false
        val set = cameraSet()?.takeIf(CameraLog::hasWork) ?: return false
        _saving.value = true
        _saveFailed.value = false
        return try {
            val uid = savedUid ?: UUID.randomUUID().toString().also { savedUid = it }
            val end = wallClock()
            val begin = if (startedAt > 0) startedAt else end - set.activeSec * 1000L
            val (session, result) = CameraLog.standaloneSession(uid, title, exercise.id, set, begin, end)
            withContext(Dispatchers.IO) { training.save(session, listOf(result)) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _saveFailed.value = true
            false
        } finally {
            _saving.value = false
        }
    }

    override fun onCleared() {
        pipeline.close()
        executor.shutdown()
    }
}

/** The JSON a camera set goes back to the player in (through the back stack's saved state). */
object CameraSetCodec {
    const val KEY = "camera_set"
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    fun encode(set: CameraSet): String = json.encodeToString(CameraSet.serializer(), set)
    fun decode(text: String?): CameraSet? = text?.let { runCatching { json.decodeFromString(CameraSet.serializer(), it) }.getOrNull() }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * The camera coach as a destination: the permission explainer on first entry (B8), the denied state,
 * then the coach in its always-dark chrome, with CameraX bound to this screen's lifecycle, voice,
 * haptics and keep-screen-on; the end summary saves (or hands the set to the player).
 *
 * @param target reps aimed for, or seconds for a hold (`/ 10`, `/ 0:30`); null for none.
 */
@Composable
fun CameraCoachRoute(
    exercise: Exercise,
    origin: CoachOrigin,
    target: Int?,
    settings: AppSettings,
    onSettings: ((AppSettings) -> AppSettings) -> Unit,
    training: TrainingRepository,
    onClose: () -> Unit,
    onManual: () -> Unit,
    onPlayerSet: (CameraSet) -> Unit,
) {
    val spec = exercise.camera ?: return
    val context = LocalContext.current
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    val change by rememberUpdatedState(onSettings)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        change { it.copy(cameraAsked = true) }
    }
    // Back from the phone's settings with the camera allowed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = has() }
    when {
        granted -> {
            val dark = if (Kt.reduceMotion) ReduceMotionChoice.ON else ReduceMotionChoice.OFF
            KinetryTheme(darkTheme = true, reduceMotion = dark) {
                CoachContent(exercise, spec, origin, target, settings, onSettings, training, onClose, onManual, onPlayerSet)
            }
        }
        !settings.cameraAsked -> CameraPermissionScreen(
            exercise, onAllow = { launcher.launch(Manifest.permission.CAMERA) }, onManual = onManual, onBack = onClose,
        )
        else -> CameraDeniedScreen(
            onAllow = {
                val activity = context.findActivity()
                if (activity != null && activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                    launcher.launch(Manifest.permission.CAMERA)
                } else {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            },
            onManual = onManual, onBack = onClose,
        )
    }
}

@Composable
private fun CoachContent(
    exercise: Exercise,
    spec: CameraSpec,
    origin: CoachOrigin,
    target: Int?,
    settings: AppSettings,
    onSettings: ((AppSettings) -> AppSettings) -> Unit,
    training: TrainingRepository,
    onClose: () -> Unit,
    onManual: () -> Unit,
    onPlayerSet: (CameraSet) -> Unit,
) {
    val context = LocalContext.current
    val isHold = spec.kind == CameraKind.HOLD
    val holdTarget = if (isHold) target ?: exercise.defaultHoldSec ?: DEFAULT_HOLD_SEC else DEFAULT_HOLD_SEC
    val vm: CoachViewModel = viewModel(
        factory = viewModelFactory {
            initializer { CoachViewModel(context, exercise, spec, origin, training, holdTarget) }
        },
    )
    val failed by vm.startFailed.collectAsStateWithLifecycle()
    val feed by vm.pipeline.feed.collectAsStateWithLifecycle()
    val detectorError by vm.pipeline.error.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val saveFailed by vm.saveFailed.collectAsStateWithLifecycle()
    if (failed || (detectorError != null && feed.pose == null)) {
        CoachErrorScreen(onManual = onManual, onBack = onClose)
        return
    }
    val cueText = rememberCueText()
    val haptics by rememberUpdatedState(rememberHaptics(settings.haptics))
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val speech = remember(locale) { AndroidSpeech(context, locale) }
    val speaker = remember(speech) { CueSpeaker(speech, settings.voiceCues) }
    DisposableEffect(speech) { onDispose { speaker.shutdown() } }
    SideEffect { speaker.enabled = settings.voiceCues }

    // Keep the screen on while the coach is open (Settings → Camera coach → Keep screen on).
    val view = LocalView.current
    DisposableEffect(settings.cameraKeepOn) {
        view.keepScreenOn = settings.cameraKeepOn
        onDispose { view.keepScreenOn = false }
    }

    var noRep by remember { mutableStateOf<NoRepFlash?>(null) }
    var noRepKey by remember { mutableIntStateOf(0) }
    val voiceOn by rememberUpdatedState(settings.voiceCues)
    val words by rememberUpdatedState(cueText)
    val switchWords = context.getString(R.string.coach_switch_sides)
    LaunchedEffect(vm) {
        vm.pipeline.events.collect { e ->
            when (e) {
                is CoachEvent.Countdown -> haptics.tick()
                CoachEvent.Started -> { vm.started(); haptics.confirm() }
                is CoachEvent.Rep -> haptics.confirm()
                is CoachEvent.NoRep -> {
                    haptics.reject()
                    val k = ++noRepKey
                    noRep = NoRepFlash(e.reason, k)
                    scope.launch {
                        delay(NO_REP_SHOW_MS)
                        if (noRep?.key == k) noRep = null
                    }
                }
                is CoachEvent.CueChanged -> {
                    val cue = e.cue
                    if (!voiceOn && cue != null && cue.priority != CuePriority.INFO) haptics.tick()
                }
                is CoachEvent.Speak -> {
                    speaker.say(spokenWords(e.cue, words, speech.usesEnglish, switchWords))
                }
                CoachEvent.SwitchSides -> haptics.confirm()
            }
        }
    }

    val ended = feed.phase == CoachPhase.ENDED || summary != null
    var confirmDiscard by remember { mutableStateOf(false) }
    BackHandler {
        when {
            summary != null -> confirmDiscard = !confirmDiscard
            ended -> Unit
            feed.phase == CoachPhase.LIVE -> vm.end()
            else -> onClose()
        }
    }

    val front = settings.cameraFront
    var canFlip by remember { mutableStateOf(true) }
    val ui = CoachUi(
        exercise = exercise, spec = spec, feed = feed, frontCamera = front,
        mirror = front && settings.cameraMirror, showSkeleton = settings.cameraSkeleton,
        voiceOn = settings.voiceCues, showPerf = settings.cameraPerf,
        repTarget = if (isHold) null else target ?: DEFAULT_REPS, holdTargetSec = if (isHold) holdTarget else null,
        noRep = noRep, voiceInEnglish = speech.usesEnglish, canFlip = canFlip, gpu = vm.gpu,
    )
    CoachScreen(
        ui, cueText,
        actions = object : CoachActions {
            override fun end() {
                if (feed.phase == CoachPhase.LIVE) vm.end() else onClose()
            }
            override fun flip() = onSettings { it.copy(cameraFront = !it.cameraFront) }
            override fun toggleVoice() = onSettings { it.copy(voiceCues = !it.voiceCues) }
        },
        preview = {
            if (!ended) {
                CameraPreview(
                    vm, front, settings.cameraMirror,
                    // A phone with one camera: use the one it has; with none that works, offer to log by hand.
                    onNoCamera = {
                        if (canFlip) {
                            canFlip = false
                            onSettings { it.copy(cameraFront = !front) }
                        } else {
                            vm.cameraFailed()
                        }
                    },
                    onFailed = vm::cameraFailed,
                )
            } else {
                FakePreview()
            }
        },
        overlay = summary?.let { s ->
            @Composable {
                CoachSummarySheet(
                    SummaryUi(exercise, spec, s, origin == CoachOrigin.PLAYER, saving, saveFailed, confirmDiscard),
                    cueText,
                    onSave = {
                        if (origin == CoachOrigin.PLAYER) {
                            vm.cameraSet()?.takeIf(CameraLog::hasWork)?.let(onPlayerSet)
                        } else {
                            scope.launch { if (vm.saveStandalone(exercise.name)) onClose() }
                        }
                    },
                    onDiscard = onClose,
                    onConfirmDiscard = { confirmDiscard = it },
                )
            }
        },
    )
}

/** The words to speak: the cue's own on-screen words, or English ones when the phone has no voice for the language. */
fun spokenWords(cue: Cue, cueText: CueText, english: Boolean, switchSides: String): String = when {
    cue.key == CoachPipeline.SWITCH_SIDES.key -> if (english) CoachPipeline.SWITCH_SIDES.text else switchSides
    english -> CueText.English.of(cue)
    else -> cueText.of(cue)
}

/**
 * CameraX preview (FILL_CENTER, TextureView so the Compose overlay sits on top) and analysis (RGBA,
 * keep only the latest frame, about 640×480, the same 4:3 as the preview so both crop alike), bound to
 * this screen's lifecycle and rebound when the camera is flipped. The analysis rotation follows the
 * display, so landscape works without restarting.
 */
@Composable
private fun CameraPreview(vm: CoachViewModel, front: Boolean, mirror: Boolean, onNoCamera: () -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    // The front preview is a mirror image by default; "Mirror preview" off shows it as others see you.
    previewView.scaleX = if (front && !mirror) -1f else 1f
    val orientation = LocalConfiguration.current.orientation
    val holder = remember { arrayOfNulls<Any>(2) }
    LaunchedEffect(orientation) {
        val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
        (holder[0] as? ImageAnalysis)?.targetRotation = rotation
        (holder[1] as? Preview)?.targetRotation = rotation
    }
    val noCamera by rememberUpdatedState(onNoCamera)
    val failed by rememberUpdatedState(onFailed)
    DisposableEffect(front, lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get().also { provider = it }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (!p.hasCamera(selector)) {
                    noCamera()
                    return@addListener
                }
                val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
                val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                val preview = Preview.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                    .setTargetRotation(rotation)
                    .build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(ratio)
                            .setResolutionStrategy(ResolutionStrategy(ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build(),
                    )
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setTargetRotation(rotation)
                    .build()
                analysis.setAnalyzer(vm.executor, vm.analyzer)
                holder[0] = analysis
                holder[1] = preview
                p.unbindAll()
                p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            } catch (e: Exception) {
                failed()
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            (holder[0] as? ImageAnalysis)?.clearAnalyzer()
            holder[0] = null
            holder[1] = null
            runCatching { provider?.unbindAll() }
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** Reps aimed for when none was planned (B8's `/ 10`). */
const val DEFAULT_REPS = 10

/** Hold length when none was planned. */
const val DEFAULT_HOLD_SEC = 30

private const val NO_REP_SHOW_MS = 1500L
private val ANALYSIS_SIZE = Size(640, 480)
