package app.klabs.kinetry.ui.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Size
import android.view.Display
import android.view.Surface
import android.view.View
import android.view.accessibility.AccessibilityManager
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.core.cue.VoiceRules
import app.klabs.kinetry.camera.CoachEvent
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.audio.CueOwnership
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.camera.DelegateChooser
import app.klabs.kinetry.camera.FileGpuMarks
import app.klabs.kinetry.camera.GpuCrashGuard
import app.klabs.kinetry.camera.GpuMarks
import app.klabs.kinetry.camera.Landmarker
import app.klabs.kinetry.camera.MediaPipeLandmarker
import app.klabs.kinetry.camera.ProcessingChoice
import app.klabs.kinetry.camera.Processor
import app.klabs.kinetry.camera.ProcessorMemory
import app.klabs.kinetry.camera.ProcessorSwitch
import app.klabs.kinetry.camera.PoseAnalyzer
import app.klabs.kinetry.camera.RepCadence
import app.klabs.kinetry.camera.RepTalk
import app.klabs.kinetry.camera.RecordingInfo
import app.klabs.kinetry.camera.ReplayRecorder
import app.klabs.kinetry.core.replay.RecordingHeader
import app.klabs.kinetry.data.ReplayStore
import kotlinx.coroutines.CoroutineScope
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepTrace
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.PlayerEntries
import app.klabs.kinetry.data.AppContainer
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.kit.KeepScreenOn
import app.klabs.kinetry.ui.rememberCueText
import app.klabs.kinetry.ui.rememberHaptics
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Where the coach was opened from: a workout in progress gets the set back; elsewhere it is saved alone. */
enum class CoachOrigin { STANDALONE, PLAYER }

/**
 * One camera set: the coach session, its single worker thread (camera analysis, detection results and
 * every coach update), the MediaPipe landmarker, the end summary and saving it. The camera itself is
 * bound by the screen, which hands frames to [analyzer].
 *
 * The ended set survives the app being killed in the background ([saved]): the summary comes back
 * as it was, still to be saved or discarded.
 */
class CoachViewModel(
    context: Context,
    val exercise: Exercise,
    val spec: CameraSpec,
    private val origin: CoachOrigin,
    private val training: TrainingRepository,
    holdTargetSec: Int,
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val saved: SavedStateHandle? = null,
    /** Settings → Camera coach → Processing. */
    private val processing: ProcessingChoice = ProcessingChoice.AUTO,
    /** Automatic's choice remembered for this phone, if any. */
    private val rememberedProcessor: Processor? = null,
    /** Saves Automatic's choice for this phone (called on the coach thread). */
    private val onRemember: (Processor) -> Unit = {},
    /** Makes the detector on a processor; MediaPipe unless a test passes a fake. */
    private val detectorFactory: ((CoachPipeline<Bitmap>, Processor) -> Landmarker<Bitmap>)? = null,
    /** This phone's GPU crash marks (`no_backup/`); null in tests leaves the guard out. */
    private val gpuMarks: GpuMarks? = null,
    /** The GPU picked by hand crashed the app last time: Settings → Processing goes back to CPU. */
    private val onManualGpuCrashed: () -> Unit = {},
    /** Where motion replays go (`no_backup/recordings`); null keeps none. */
    private val replayStore: ReplayStore? = null,
    /** Settings → Save motion replays: record this set's body points and angles (never a picture). */
    recordReplay: Boolean = false,
    /** The front camera is in use when the coach opens. */
    frontCamera: Boolean = true,
    /** Written into each replay's header. */
    private val appVersionCode: Int = 0,
    /** Makes the replay recorder (tests pass one with a held I/O thread). */
    recorderFactory: ((ReplayStore, (String) -> RecordingHeader) -> ReplayRecorder)? = null,
    /** Runs replay file work that must outlive the screen (commit after a hand-back, prune). */
    private val background: CoroutineScope = AppScope,
    /** Sets forget replays pruned to keep the folder under its cap. */
    private val onPruned: suspend (List<String>) -> Unit = { ids -> training.clearRecordingIds(ids) },
) : ViewModel() {
    private val app = context.applicationContext
    val executor: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "kinetry-coach").apply { priority = Thread.NORM_PRIORITY + 1 } }
    private val session = Coaches.session(spec)
    private val oneSided = exercise.sides && spec.view == CameraView.FRONT && spec.kind == CameraKind.HOLD
    @Volatile private var recorderFront = frontCamera

    /**
     * Records the set's motion replay when the setting is on (not for a summary brought back after the app
     * was killed: that set is over).
     */
    val recorder: ReplayRecorder? = replayStore?.takeIf { recordReplay && saved?.contains(KEY_SUMMARY) != true }?.let { store ->
        val header: (String) -> RecordingHeader = { id ->
            RecordingHeader(
                appVersionCode = appVersionCode, id = id, exerciseId = exercise.id, coachId = spec.id, kind = spec.kind.name,
                view = spec.view.name, variant = spec.variant, keyLabel = session.coach.keyLabel,
                oneSided = oneSided, holdTargetSec = if (spec.kind == CameraKind.HOLD) holdTargetSec else 0,
                startedAt = wallClock(), front = recorderFront,
            )
        }
        recorderFactory?.invoke(store, header) ?: ReplayRecorder(store, header)
    }

    val pipeline = CoachPipeline<Bitmap>(
        session, executor, SystemClock::uptimeMillis,
        oneSided = oneSided,
        holdTargetSec = holdTargetSec,
        spec = spec,
        recorder = recorder,
    )

    /** True while this set's motion is being saved (the privacy chip says so). */
    val savingMotion: Boolean get() = recorder != null

    private val _replay = MutableStateFlow<RecordingInfo?>(null)

    /** The set's finished motion replay, once written (Watch replay on the summary). */
    val replay: StateFlow<RecordingInfo?> = _replay.asStateFlow()
    val analyzer = PoseAnalyzer(pipeline)

    private val _startFailed = MutableStateFlow(false)
    /** True when the landmarker (or the camera) couldn't start: the screen offers to log by hand. */
    val startFailed: StateFlow<Boolean> = _startFailed.asStateFlow()

    private val _detectorFailed = MutableStateFlow(false)
    /**
     * True when the detector reported an error and then gave no result for [DETECTOR_GRACE_MS]. One bad
     * frame (even the very first) isn't fatal: the camera keeps running and the next result clears it.
     */
    val detectorFailed: StateFlow<Boolean> = _detectorFailed.asStateFlow()

    private val _summary = MutableStateFlow<SessionSummary?>(null)
    val summary: StateFlow<SessionSummary?> = _summary.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()
    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    private val _lastWeightKg = MutableStateFlow<Double?>(null)
    /** For a loaded move saved on its own (goblet squat): the weight last logged for it, saved with the set. */
    val lastWeightKg: StateFlow<Double?> = _lastWeightKg.asStateFlow()

    /** The move takes a load (it is logged with a weight). */
    val weighted: Boolean = PlayerEntries.isWeighted(exercise)

    private var startedAt = saved?.get<Long>(KEY_STARTED) ?: 0L
    private var savedUid: String? = saved?.get<String>(KEY_UID)

    /** Saved, or handed back to the workout: every later Save does nothing. */
    @Volatile private var done = saved?.get<Boolean>(KEY_DONE) ?: false

    /** The screen has been left once (a second tap on Close, Save or Discard must not pop again). */
    private var left = false

    /**
     * Which processor runs the detector, with the GPU's fallback to the CPU (Settings → Processing). Made on
     * the coach thread at the first start, after the GPU crash guard has read its marks there.
     */
    @Volatile private var processors: ProcessorSwitch<Bitmap>? = null

    /** On the coach thread: the switch, made the first time (the crash guard may change the choice). */
    private fun switch(): ProcessorSwitch<Bitmap> = processors ?: run {
        val g = gpuMarks?.let { runCatching { GpuCrashGuard.start(processing, rememberedProcessor, it) }.getOrNull() }
            ?: GpuCrashGuard.Start(processing, rememberedProcessor)
        if (g.saveCpu) onRemember(Processor.CPU)
        if (g.manualToCpu) onManualGpuCrashed()
        ProcessorSwitch(
            pipeline, executor, DelegateChooser(g.choice, g.remembered),
            create = { p -> detectorFactory?.invoke(pipeline, p) ?: MediaPipeLandmarker.create(app, pipeline, p) },
            clock = SystemClock::uptimeMillis,
            remember = onRemember,
            failed = { _startFailed.value = true },
            gpuTrying = { on -> gpuMarks?.trying = on },
        ).also { processors = it }
    }

    init {
        recorder?.front = frontCamera
        recorder?.onFinished = { info ->
            _replay.value = info
            if (info != null) saved?.let { h -> viewModelScope.launch { h[KEY_RECORDING] = info.id } }
        }
        val restored = saved?.get<String>(KEY_SUMMARY)?.let(SummaryCodec::decode)
        if (restored != null) {
            // Back after the app was killed with the summary up: show it again; nothing to detect.
            _summary.value = restored
            pipeline.close()
            val id = saved?.get<String>(KEY_RECORDING)
            if (id != null && replayStore != null) {
                viewModelScope.launch {
                    val f = runCatching { withContext(Dispatchers.IO) { replayStore.open(id) } }.getOrNull()
                    if (f != null) _replay.value = RecordingInfo(id, f.length(), (restored.totalSeconds * 1000).toLong())
                }
            }
        } else {
            createLandmarker()
        }
        watchErrors()
    }

    /** The camera was flipped: the replay notes it. */
    fun setFront(front: Boolean) {
        recorderFront = front
        recorder?.front = front
    }

    /**
     * This set's replay id: the finished one, or the recorder's while its last writes are still queued
     * after the end. Null when the recorder finished without a replay (a write error).
     */
    private fun replayId(): String? {
        val rec = recorder
        if (rec?.id != null) {
            val f = rec.finished
            return when {
                f.isCompleted -> rec.result?.id
                pipeline.isEnded -> rec.id
                else -> null
            }
        }
        return _replay.value?.id ?: saved?.get<String>(KEY_RECORDING)
    }

    /**
     * Saves the replay file for good (renamed from `.part`); its id when it is there, else null. A replay
     * that couldn't be written is deleted here (the recorder's commit refuses it).
     */
    private suspend fun commitReplay(): String? {
        val id = replayId() ?: recorder?.id ?: return null
        val rec = recorder?.takeIf { it.id == id }
        val ok = runCatching {
            if (rec != null) rec.commit().await() else withContext(Dispatchers.IO) { replayStore?.commit(id) ?: false }
        }.getOrDefault(false)
        return id.takeIf { ok }
    }

    /** Keeps the replay folder under its cap (oldest first, never [keep]); the sets of those removed forget them. */
    private fun pruneReplays(keep: String) {
        val store = replayStore ?: return
        val rec = recorder
        background.launch(Dispatchers.IO) {
            runCatching {
                rec?.commit()?.await()
                // Never a replay the workout in progress still refers to (an earlier set of it).
                val inDraft = runCatching { ReplayStore.idsIn(training.draftNow()) }.getOrDefault(emptySet())
                val removed = store.prune(keep = setOf(keep) + inDraft)
                if (removed.isNotEmpty()) onPruned(removed)
            }
        }
    }

    /**
     * Loads the model on the coach thread. A detector made before (Retry) is closed there first, so a
     * second load never leaks a graph.
     */
    private fun createLandmarker() {
        try {
            // startNow: the detector is opened in this same task, so the start's outcome (startFailed)
            // is known once this task has run.
            executor.execute { switch().startNow() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closed.
        }
    }

    /** Gives up on the detector only when an error is followed by no result at all for a while. */
    private fun watchErrors() {
        viewModelScope.launch {
            var watch: Job? = null
            pipeline.error.collect { e ->
                if (e == null || watch?.isActive == true) return@collect
                watch = launch {
                    val at = pipeline.now()
                    delay(DETECTOR_GRACE_MS)
                    if (pipeline.lastResultAt < at && _summary.value == null) _detectorFailed.value = true
                }
            }
        }
    }

    fun cameraFailed() {
        _startFailed.value = true
    }

    /** Try again from the error screen: the camera is bound again, and the model loaded again if it isn't running. */
    fun retry() {
        val stalled = _detectorFailed.value
        _detectorFailed.value = false
        if (_startFailed.value) {
            _startFailed.value = false
            if (processors?.running != true) createLandmarker()
        } else if (stalled) {
            // The detector stopped answering: build it again (a GPU gives way to the CPU).
            processors?.recover() ?: createLandmarker()
        }
    }

    /** Counting began (the countdown ended). */
    fun started() {
        startedAt = wallClock()
        saved?.set(KEY_STARTED, startedAt)
    }

    /** Ends the set and shows its summary. */
    fun end() {
        if (pipeline.isEnded || _summary.value != null) return
        pipeline.end { s ->
            _summary.value = s
            saved?.let { h -> viewModelScope.launch { h[KEY_SUMMARY] = SummaryCodec.encode(s) } }
        }
        if (weighted && origin == CoachOrigin.STANDALONE) {
            viewModelScope.launch {
                _lastWeightKg.value = runCatching { withContext(Dispatchers.IO) { lastWeight() } }.getOrNull()
            }
        }
    }

    private suspend fun lastWeight(): Double? = training.historyNow()
        .sortedByDescending { it.endedAt ?: it.startedAt }
        .firstNotNullOfOrNull { s -> s.sets.lastOrNull { it.exerciseId == exercise.id && it.weightKg != null }?.weightKg }

    /** The set as it will be logged (null before the end), with its replay when one was recorded. */
    fun cameraSet(): CameraSet? = _summary.value?.let { CameraLog.fromSummary(it, spec.kind == CameraKind.HOLD).copy(recordingId = replayId()) }

    /** True the first time only: the screen leaves (pops) once, however many taps arrive. */
    fun leave(): Boolean {
        if (left) return false
        left = true
        return true
    }

    /** The set to hand back to the workout in progress, once: a second Save hands nothing back. */
    fun handBack(): CameraSet? {
        if (origin != CoachOrigin.PLAYER || done) return null
        val set = cameraSet()?.takeIf(CameraLog::hasWork) ?: return null
        markDone()
        // The rename is queued behind the replay's last writes; the workout refers to it from now on.
        set.recordingId?.let { id ->
            val rec = recorder?.takeIf { it.id == id }
            if (rec != null) rec.commit() else replayStore?.let { st -> background.launch(Dispatchers.IO) { runCatching { st.commit(id) } } }
            pruneReplays(id)
        }
        return set
    }

    private fun markDone() {
        done = true
        saved?.set(KEY_DONE, true)
    }

    /** A standalone save is between its replay commit and [markDone]: leaving must not delete the replay. */
    @Volatile private var saveInFlight = false

    /**
     * Save on the summary: runs [saveStandalone] in the view model's scope, so Back during the save can't
     * cancel it half-way; [onSaved] is called only if the screen is still there.
     */
    fun save(title: String, onSaved: () -> Unit) {
        viewModelScope.launch { if (saveStandalone(title) && isActive) onSaved() }
    }

    /**
     * Saves the set alone (from Today or the exercise page) as a one-set session with its camera result.
     * Returns true when saved; any later call (a second tap) saves nothing and returns false. Once started,
     * the replay commit, the log write and marking done run to the end even if the caller is cancelled.
     */
    suspend fun saveStandalone(title: String): Boolean {
        if (origin != CoachOrigin.STANDALONE || _saving.value || done) return false
        val set = cameraSet()?.takeIf(CameraLog::hasWork) ?: return false
        _saving.value = true
        _saveFailed.value = false
        return try {
            val uid = savedUid ?: UUID.randomUUID().toString().also { savedUid = it; saved?.set(KEY_UID, it) }
            val end = wallClock()
            val begin = if (startedAt > 0) startedAt else end - set.activeSec * 1000L
            val weight = if (weighted) _lastWeightKg.value ?: runCatching { withContext(Dispatchers.IO) { lastWeight() } }.getOrNull() else null
            withContext(NonCancellable) {
                saveInFlight = true
                try {
                    // The replay is saved first; a set whose replay couldn't be saved is logged without one.
                    val replayId = commitReplay()
                    val (logged, result) = CameraLog.standaloneSession(uid, title, exercise.id, set.copy(recordingId = replayId), begin, end, weightKg = weight)
                    withContext(Dispatchers.IO) { training.save(logged, listOf(result)) }
                    markDone()
                    replayId?.let(::pruneReplays)
                } finally {
                    saveInFlight = false
                }
            }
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
        // On the coach thread, after any frame being handed to MediaPipe (and after a model still loading:
        // attach() then closes it). MediaPipe's close isn't synchronised with detectAsync.
        // The switch (if made by then) closes it, clearing the GPU mark of a detector closed cleanly.
        runCatching { executor.execute { processors?.closeNow() ?: pipeline.close() } }.onFailure { pipeline.close() }
        executor.shutdown()
        // Left without saving (Discard, Back, Close mid-set): the replay goes, after its queued writes. Not
        // while a Save is finishing: it either logs the replay or leaves it to the orphan sweep (1 h).
        if (!done && !saveInFlight) {
            val rec = recorder
            if (rec != null) {
                rec.abort()
                rec.discard()
            } else {
                val id = saved?.get<String>(KEY_RECORDING)
                val store = replayStore
                if (id != null && store != null) background.launch(Dispatchers.IO) { runCatching { store.delete(id) } }
            }
        }
        recorder?.shutdown()
    }

    companion object {
        /** How long a detector error may go without any result before the screen gives up. */
        const val DETECTOR_GRACE_MS = 3000L
        private const val KEY_SUMMARY = "coach_summary"
        private const val KEY_STARTED = "coach_started_at"
        private const val KEY_UID = "coach_saved_uid"
        private const val KEY_DONE = "coach_done"

        /** The set's motion replay id, kept with the summary across the app being killed (M6). */
        private const val KEY_RECORDING = "coach_recording_id"
    }
}

/**
 * The JSON a camera set goes back to the player in (through the back stack's saved state): the
 * [CameraSet] fields, plus `exerciseId` when given, so the player never logs it to another move.
 */
object CameraSetCodec {
    const val KEY = "camera_set"
    private const val EXERCISE = "exerciseId"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(set: CameraSet): String = json.encodeToString(CameraSet.serializer(), set)

    /** [set], made for exercise [exerciseId]. */
    fun encode(set: CameraSet, exerciseId: String): String {
        val fields = json.encodeToJsonElement(CameraSet.serializer(), set).jsonObject
        return JsonObject(fields + (EXERCISE to JsonPrimitive(exerciseId))).toString()
    }

    fun decode(text: String?): CameraSet? = text?.let { runCatching { json.decodeFromString(CameraSet.serializer(), it) }.getOrNull() }

    /** The set in [text] if it was made for [exerciseId] (or names no exercise, as older builds wrote it). */
    fun decodeFor(text: String?, exerciseId: String?): CameraSet? {
        if (text == null) return null
        val set = decode(text) ?: return null
        val named = runCatching { json.parseToJsonElement(text).jsonObject[EXERCISE]?.jsonPrimitive?.content }.getOrNull()
        return if (named == null || exerciseId == null || named == exerciseId) set else null
    }
}

/** How a camera set handed back to the workout lands ([of]). */
sealed interface HandBack {
    /** Log [set] on the current entry. */
    data class Log(val set: CameraSet) : HandBack

    /** The workout moved on (another entry, or another move) while the coach was open: not logged, say so. */
    data object MovedOn : HandBack

    /** Nothing readable was handed back. */
    data object None : HandBack

    companion object {
        /**
         * The set in [json], matched to the entry it was filmed for ([filmedEntry], the player entry's key
         * when the coach opened; null from an older build) and the move ([CameraSetCodec.decodeFor]). A move
         * that appears twice in a workout is told apart by the entry, not just the exercise.
         */
        fun of(json: String?, filmedEntry: Int?, currentEntry: Int?, currentExerciseId: String?): HandBack {
            val set = CameraSetCodec.decode(json) ?: return None
            if (CameraSetCodec.decodeFor(json, currentExerciseId) == null) return MovedOn
            if (filmedEntry != null && filmedEntry != currentEntry) return MovedOn
            return Log(set)
        }
    }
}

/** A [SessionSummary] as saved state (process death with the summary up). */
@Serializable
private data class SavedSummary(
    val coachId: String,
    val reps: Int,
    val noReps: Int,
    val noRepsByReason: Map<String, Int> = emptyMap(),
    val repsBySide: Map<String, Int> = emptyMap(),
    val traces: List<SavedTrace> = emptyList(),
    val cueKey: String? = null,
    val cueText: String? = null,
    val cueShort: String? = null,
    val cuePriority: String? = null,
    val holdSeconds: Double = 0.0,
    val totalSeconds: Double = 0.0,
    val holdBySide: Map<String, Double> = emptyMap(),
)

@Serializable
private data class SavedTrace(
    val i: Int,
    val ok: Boolean,
    val why: String? = null,
    val start: Long = 0,
    val end: Long = 0,
    val min: Double,
    val max: Double,
    val side: String? = null,
)

/** Saves and restores a [SessionSummary] for the coach's saved state. */
object SummaryCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(s: SessionSummary): String = json.encodeToString(
        SavedSummary.serializer(),
        SavedSummary(
            coachId = s.coachId, reps = s.reps, noReps = s.noReps,
            noRepsByReason = s.noRepsByReason.mapKeys { it.key.name },
            repsBySide = s.repsBySide.mapKeys { it.key.name },
            traces = s.traces.map { SavedTrace(it.index, it.counted, it.reason?.name, it.startMs, it.endMs, it.minAngle, it.maxAngle, it.side?.name) },
            cueKey = s.mostFrequentCue?.key, cueText = s.mostFrequentCue?.text, cueShort = s.mostFrequentCue?.short,
            cuePriority = s.mostFrequentCue?.priority?.name,
            holdSeconds = s.holdSeconds, totalSeconds = s.totalSeconds,
            holdBySide = s.holdSecondsBySide.mapKeys { it.key.name },
        ),
    )

    fun decode(text: String): SessionSummary? = runCatching {
        val s = json.decodeFromString(SavedSummary.serializer(), text)
        fun side(n: String?): Side? = n?.let { v -> Side.entries.firstOrNull { it.name == v } }
        fun reason(n: String?): NoRepReason? = n?.let { v -> NoRepReason.entries.firstOrNull { it.name == v } }
        val key = s.cueKey
        val cueText = s.cueText
        SessionSummary(
            coachId = s.coachId, reps = s.reps, noReps = s.noReps,
            noRepsByReason = s.noRepsByReason.mapNotNull { (k, v) -> reason(k)?.let { it to v } }.toMap(),
            repsBySide = s.repsBySide.mapNotNull { (k, v) -> side(k)?.let { it to v } }.toMap(),
            traces = s.traces.map { RepTrace(it.i, it.ok, reason(it.why), it.start, it.end, it.min, it.max, side(it.side)) },
            mostFrequentCue = if (key != null && cueText != null) {
                Cue(key, cueText, CuePriority.entries.firstOrNull { it.name == s.cuePriority } ?: CuePriority.ALIGNMENT, s.cueShort)
            } else {
                null
            },
            holdSeconds = s.holdSeconds,
            totalSeconds = s.totalSeconds,
            holdSecondsBySide = s.holdBySide.mapNotNull { (k, v) -> side(k)?.let { it to v } }.toMap(),
        )
    }.getOrNull()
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
 * Every way out (Close, Save, Discard, Log manually, Back) leaves once: a second tap during the exit
 * animation is dropped, so it can never pop the screen underneath.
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
    /** Opens a motion replay (Watch replay on the summary). */
    onWatchReplay: (String) -> Unit = {},
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.CAMERA_COACH)
    val spec = exercise.camera ?: return
    val context = LocalContext.current
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    // Android won't show its prompt again (denied twice, or "don't ask again"): the button opens Settings.
    var settingsOnly by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onSettings)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        change { it.copy(cameraAsked = true) }
        if (!ok) {
            val activity = context.findActivity()
            settingsOnly = activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        }
    }
    // Back from the phone's settings with the camera allowed.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = has() }
    // Leaving only while this screen is resumed: a second tap during the exit animation does nothing.
    val close = dropUnlessResumed { onClose() }
    val manual = dropUnlessResumed { onManual() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerSet by rememberUpdatedState(onPlayerSet)
    val handBack: (CameraSet) -> Unit = { set -> if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) playerSet(set) }
    when {
        granted -> {
            val dark = if (Kt.reduceMotion) ReduceMotionChoice.ON else ReduceMotionChoice.OFF
            KinetryTheme(darkTheme = true, reduceMotion = dark) {
                CoachContent(exercise, spec, origin, target, settings, onSettings, training, close, manual, handBack, onWatchReplay)
            }
        }
        !settings.cameraAsked -> CameraPermissionScreen(
            exercise, onAllow = { launcher.launch(Manifest.permission.CAMERA) }, onManual = manual, onBack = close,
        )
        else -> CameraDeniedScreen(
            onAllow = {
                // Ask first: after a one-time grant expired or a dismissed prompt, Android asks again.
                if (!settingsOnly) {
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
            onManual = manual, onBack = close, openSettings = settingsOnly,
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
    onWatchReplay: (String) -> Unit,
) {
    val context = LocalContext.current
    val isHold = spec.kind == CameraKind.HOLD
    val holdTarget = if (isHold) target ?: exercise.defaultHoldSec ?: DEFAULT_HOLD_SEC else DEFAULT_HOLD_SEC
    val vm: CoachViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val device = ProcessorMemory.deviceKey()
                val store = AppContainer.get(context).settings
                CoachViewModel(
                    context, exercise, spec, origin, training, holdTarget, saved = createSavedStateHandle(),
                    processing = settings.cameraProcessing,
                    rememberedProcessor = ProcessorMemory.decode(settings.cameraAutoProcessor, device),
                    onRemember = { p ->
                        AppScope.launch {
                            store.update { s ->
                                // Only if Automatic is still the choice (the user may have picked one meanwhile).
                                if (s.cameraProcessing == ProcessingChoice.AUTO) s.copy(cameraAutoProcessor = ProcessorMemory.encode(p, device)) else s
                            }
                        }
                    },
                    gpuMarks = FileGpuMarks(context.applicationContext.noBackupFilesDir),
                    onManualGpuCrashed = {
                        AppScope.launch {
                            store.update { s -> if (s.cameraProcessing == ProcessingChoice.GPU) s.copy(cameraProcessing = ProcessingChoice.CPU) else s }
                        }
                    },
                    replayStore = AppContainer.get(context).replays,
                    recordReplay = settings.cameraReplays,
                    frontCamera = settings.cameraFront,
                    appVersionCode = app.klabs.kinetry.BuildConfig.VERSION_CODE,
                )
            }
        },
    )
    // Each way out goes once (the view model remembers), on top of the route's resumed-only guard.
    val closeNow by rememberUpdatedState(onClose)
    val manualNow by rememberUpdatedState(onManual)
    // Check the screen is resumed before claiming the one-shot exit, so an early tap can't use it up.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumed: () -> Boolean = remember(lifecycle) { { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) } }
    val close: () -> Unit = remember(vm) { { if (resumed() && vm.leave()) closeNow() } }
    val manual: () -> Unit = remember(vm) { { if (resumed() && vm.leave()) manualNow() } }
    val failed by vm.startFailed.collectAsStateWithLifecycle()
    val detectorFailed by vm.detectorFailed.collectAsStateWithLifecycle()
    // Two views of the feed: every frame for the skeleton (read only while drawing, so a new frame only
    // redraws it), and the chrome's part, which changes on a rep, a cue or a phase change.
    val frames = vm.pipeline.feed.collectAsStateWithLifecycle()
    val chromeFlow = remember(vm) { vm.pipeline.feed.map { it.chrome() }.distinctUntilChanged() }
    val feed by chromeFlow.collectAsStateWithLifecycle(remember(vm) { vm.pipeline.feed.value.chrome() })
    val summary by vm.summary.collectAsStateWithLifecycle()
    val saving by vm.saving.collectAsStateWithLifecycle()
    val saveFailed by vm.saveFailed.collectAsStateWithLifecycle()
    val lastWeight by vm.lastWeightKg.collectAsStateWithLifecycle()
    // The detector stopped answering mid-set: end the set, so what was counted can still be saved.
    LaunchedEffect(detectorFailed) { if (detectorFailed) vm.end() }
    val beforeLive = feed.phase == CoachPhase.SETUP || feed.phase == CoachPhase.COUNTDOWN
    if (summary == null && (failed || (detectorFailed && beforeLive))) {
        CoachErrorScreen(onManual = manual, onBack = close, onRetry = vm::retry)
        return
    }

    // Keep the screen on while the coach is open (Settings → Camera coach → Keep screen on); counted,
    // so the player underneath keeps it on too.
    KeepScreenOn(settings.cameraKeepOn)

    val cueText = rememberCueText()
    val haptics by rememberUpdatedState(rememberHaptics(settings.haptics))
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    // The voice engine only exists while voice cues are on.
    // Speech goes through the app's one cue scheduler (M-S), which owns the audio focus and never talks
    // into a call; the coach's countdown becomes ticks when there's no voice to say it.
    val cues = remember { AppContainer.get(context).cues }
    // The coach owns the cues while it is shown; the player underneath takes them back when it returns,
    // and this screen's late teardown (a navigation transition) leaves the player's plan alone.
    val cueOwner = remember(cues) { CueOwnership(cues, cues.newOwnerClock()) }.owner
    SideEffect { cues.apply(settings) }
    // Counts at 1.05× (they keep up with reps); a coached hold speaks at the calm yoga rate of the language
    // actually spoken (R17, code review M3, L1). Both times the user's Voice speed (Settings → Sound & voice → More).
    val userRate = settings.voiceRate
    val coachRateFor: (String) -> Float = { lang -> VoiceRules.coachRate(isHold, lang, userRate) }
    val speech = remember(locale, settings.voiceCues) {
        if (settings.voiceCues) AndroidSpeech(context, locale, manageFocus = false, rate = coachRateFor(locale.language)) else null
    }
    SideEffect {
        speech?.let {
            it.rateFor = coachRateFor
            it.rate = coachRateFor(it.spokenLocale.language)
        }
    }
    val speaker = remember(speech) { speech?.let { CueSpeaker(it, true) } }
    DisposableEffect(speaker) {
        cues.speaker = speaker
        onDispose {
            // Only our own voice: the player may already own the cues again.
            if (cues.speaker === speaker) {
                if (cues.isOwner(cueOwner)) cues.stopSpeech()
                cues.speaker = null
            }
            speaker?.shutdown()
        }
    }
    // The scheduler's clock runs while the coach is shown (not in the background), so the audio focus is
    // given back after each line.
    val coachLifecycle = LocalLifecycleOwner.current
    LaunchedEffect(cues, coachLifecycle) {
        coachLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                cues.drive(cueOwner)
            } finally {
                cues.pause(cueOwner)
            }
        }
    }
    // The engine starts in the background; follow it until it is ready or has failed.
    var voice by remember(speech) { mutableStateOf(VoiceState()) }
    LaunchedEffect(speech) {
        val s = speech ?: return@LaunchedEffect
        repeat(VOICE_POLLS) {
            voice = VoiceState(ready = s.ready, failed = s.failed, english = s.usesEnglish)
            if (s.ready || s.failed) return@LaunchedEffect
            delay(VOICE_POLL_MS)
        }
        voice = VoiceState(failed = !s.ready, ready = s.ready, english = s.usesEnglish)
    }
    val voiceWorks = settings.voiceCues && !voice.failed
    // TalkBack users hear the cue from the voice already; the card then doesn't announce it again.
    val talkBack = remember {
        (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
    }

    var noRep by remember { mutableStateOf<NoRepFlash?>(null) }
    var noRepKey by remember { mutableIntStateOf(0) }
    val voiceOn by rememberUpdatedState(voiceWorks)
    val words by rememberUpdatedState(cueText)
    val english by rememberUpdatedState(voice.english)
    val minimal by rememberUpdatedState(settings.voiceDetail == VoiceDetail.MINIMAL)
    val localizedRepTalk = remember(context, locale) { RepTalk.load(context) }
    val repTalk by rememberUpdatedState(if (voice.english) RepTalk.English else localizedRepTalk)
    val spokenRepTarget by rememberUpdatedState(if (isHold) null else target ?: DEFAULT_REPS)
    val switchWords = context.getString(R.string.coach_switch_sides)
    LaunchedEffect(vm) {
        var lastRepSpokenAt = 0L
        val cadence = RepCadence()
        vm.pipeline.events.collect { e ->
            when (e) {
                is CoachEvent.Countdown -> {
                    haptics.tick()
                    cues.say(e.n.toString(), CueLevel.P1, fallback = CueSound.TICK)
                }
                CoachEvent.Started -> {
                    vm.started()
                    haptics.confirm()
                    cues.say(repTalk.go, CueLevel.P1, fallback = CueSound.GO)
                }
                is CoachEvent.Rep -> {
                    haptics.confirm()
                    // Minimal: the count alone, no praise.
                    val line = if (minimal) e.reps.toString() else cadence.line(repTalk, e.reps, spokenRepTarget)
                    if (cues.say(line, CueLevel.P1)) {
                        lastRepSpokenAt = SystemClock.elapsedRealtime()
                    }
                }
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
                    // No voice (off, or the phone has none): the cue is felt as a tick instead.
                    val cue = e.cue
                    if (!voiceOn && cue != null && cue.priority != CuePriority.INFO) haptics.tick()
                }
                is CoachEvent.Speak -> {
                    val info = e.cue.priority == CuePriority.INFO
                    if (!(info && minimal) && RepTalk.shouldSpeakCue(e.cue.priority, SystemClock.elapsedRealtime(), lastRepSpokenAt)) {
                        cues.say(spokenWords(e.cue, words, english, switchWords), coachLevel(e.cue.priority))
                    }
                }
                CoachEvent.SwitchSides -> haptics.confirm()
            }
        }
    }

    val ended = feed.phase == CoachPhase.ENDED || summary != null
    var confirmDiscard by remember { mutableStateOf(false) }
    val sum = summary
    val hasWork = sum != null && CameraLog.hasWork(CameraLog.fromSummary(sum, isHold))
    BackHandler {
        when {
            // Nothing worth keeping: Back simply leaves.
            sum != null -> if (hasWork) confirmDiscard = !confirmDiscard else close()
            ended -> Unit
            feed.phase == CoachPhase.LIVE -> vm.end()
            else -> close()
        }
    }

    val front = settings.cameraFront
    LaunchedEffect(front) { vm.setFront(front) }
    val replay by vm.replay.collectAsStateWithLifecycle()
    var explainer by remember { mutableStateOf(false) }
    var canFlip by remember { mutableStateOf(true) }
    val ui = CoachUi(
        exercise = exercise, spec = spec, feed = feed, frontCamera = front,
        mirror = front && settings.cameraMirror, showSkeleton = settings.cameraSkeleton,
        voiceOn = settings.voiceCues, showPerf = settings.cameraPerf,
        repTarget = if (isHold) null else target ?: DEFAULT_REPS, holdTargetSec = if (isHold) holdTarget else null,
        noRep = noRep, voiceInEnglish = voice.english, canFlip = canFlip,
        voiceFailed = settings.voiceCues && voice.failed, announceCues = !(talkBack && voiceWorks && voice.ready),
        savingMotion = vm.savingMotion,
    )
    val phase by rememberUpdatedState(feed.phase)
    val update by rememberUpdatedState(onSettings)
    val actions = remember(vm) {
        object : CoachActions {
            override fun end() {
                if (phase == CoachPhase.LIVE) vm.end() else close()
            }
            override fun flip() = update { it.copy(cameraFront = !it.cameraFront) }
            override fun toggleVoice() = update { it.copy(voiceCues = !it.voiceCues) }
        }
    }
    val mirror = settings.cameraMirror
    val preview: @Composable () -> Unit = {
        run {
            if (!ended) {
                CameraPreview(
                    vm, front, mirror,
                    // A phone with one camera: use the one it has; with none that works, offer to log by hand.
                    onNoCamera = {
                        if (canFlip) {
                            canFlip = false
                            update { it.copy(cameraFront = !front) }
                        } else {
                            vm.cameraFailed()
                        }
                    },
                    onFailed = vm::cameraFailed,
                )
            } else {
                FakePreview()
            }
        }
    }
    CoachScreen(
        ui, cueText, actions = actions, preview = preview,
        frames = remember(frames) { { frames.value } },
        overlay = sum?.let { s ->
            @Composable {
                CoachSummarySheet(
                    SummaryUi(
                        exercise, spec, s, origin == CoachOrigin.PLAYER, saving, saveFailed, confirmDiscard,
                        weightNote = when {
                            !vm.weighted || origin == CoachOrigin.PLAYER -> null
                            lastWeight != null -> WeightNote.LAST
                            else -> WeightNote.NONE
                        },
                        replay = replay?.let { r -> ReplayRow(r.id, (r.durationMs / 1000).toInt(), r.bytes, r.truncated != 0) },
                        replayHint = !settings.cameraReplays && !settings.replayHintDismissed,
                    ),
                    cueText,
                    onSave = {
                        if (origin == CoachOrigin.PLAYER) {
                            if (resumed()) vm.handBack()?.let { set -> if (vm.leave()) onPlayerSet(set) }
                        } else {
                            vm.save(exercise.name, close)
                        }
                    },
                    onDiscard = close,
                    onConfirmDiscard = { confirmDiscard = it },
                    onWatchReplay = { id -> if (resumed()) onWatchReplay(id) },
                    onReplayHint = { explainer = true },
                    onDismissReplayHint = { update { it.copy(replayHintDismissed = true) } },
                )
            }
        },
    )
    if (explainer) {
        app.klabs.kinetry.ui.replay.ReplayExplainerSheet(
            onTurnOn = {
                explainer = false
                update { it.copy(cameraReplays = true, cameraReplaysExplained = true, replayHintDismissed = true) }
            },
            onDismiss = { explainer = false },
        )
    }
}

/** The voice engine as the screen knows it. */
private data class VoiceState(val ready: Boolean = false, val failed: Boolean = false, val english: Boolean = false)

/** The words to speak: the cue's own on-screen words, or English ones when the phone has no voice for the language. */
fun spokenWords(cue: Cue, cueText: CueText, english: Boolean, switchSides: String): String = when {
    cue.key == CoachPipeline.SWITCH_SIDES.key -> if (english) CoachPipeline.SWITCH_SIDES.text else switchSides
    english -> CueText.English.of(cue)
    else -> cueText.of(cue)
}

/** The display's rotation now ([Surface.ROTATION_0] … 270), from the view's display, else the context's. */
private fun displayRotation(view: View, context: Context): Int {
    val display: Display? = view.display ?: if (Build.VERSION.SDK_INT >= 30) runCatching { context.display }.getOrNull() else null
    if (display != null) return display.rotation
    @Suppress("DEPRECATION")
    return (context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager)?.defaultDisplay?.rotation ?: Surface.ROTATION_0
}

/**
 * CameraX preview (FILL_CENTER, TextureView so the Compose overlay sits on top) and analysis (RGBA,
 * keep only the latest frame, about 640×480, the same 4:3 as the preview so both crop alike), bound to
 * this screen's lifecycle and rebound when the camera is flipped. The rotation follows the display
 * through a display listener, so landscape works without restarting, a 180° turn (landscape to reverse
 * landscape, which changes no configuration) included.
 */
@Composable
private fun CameraPreview(vm: CoachViewModel, front: Boolean, mirror: Boolean, onNoCamera: () -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    // The front preview is a mirror image by default; "Mirror preview" off shows it as others see you.
    previewView.scaleX = if (front && !mirror) -1f else 1f
    val holder = remember { arrayOfNulls<Any>(2) }
    DisposableEffect(view) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val rotation = displayRotation(view, context)
                (holder[0] as? ImageAnalysis)?.targetRotation = rotation
                (holder[1] as? Preview)?.targetRotation = rotation
            }
        }
        dm?.registerDisplayListener(listener, null)
        onDispose { dm?.unregisterDisplayListener(listener) }
    }
    val noCamera by rememberUpdatedState(onNoCamera)
    val failed by rememberUpdatedState(onFailed)
    DisposableEffect(front, lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        future.addListener({
            // Disposed before CameraX was ready (a quick flip, or Close during the first start): bind nothing.
            if (disposed) return@addListener
            try {
                val p = future.get().also { provider = it }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (!p.hasCamera(selector)) {
                    noCamera()
                    return@addListener
                }
                val rotation = displayRotation(view, context)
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
            disposed = true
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
private const val VOICE_POLL_MS = 200L
private const val VOICE_POLLS = 25
private val ANALYSIS_SIZE = Size(640, 480)

/**
 * A camera cue's place in the cue scheduler (R12). A SAFETY line ("Hips up in line", "Don't arch your
 * back") is P1: never dropped behind a rep count, and it may cut one. Other faults are P2 (they cut info,
 * never a count); "Looks good" and the like are P3, and not said in Minimal.
 */
internal fun coachLevel(priority: CuePriority): CueLevel = when (priority) {
    CuePriority.SAFETY -> CueLevel.P1
    CuePriority.INFO -> CueLevel.P3
    else -> CueLevel.P2
}
