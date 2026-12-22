package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CoachSession
import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingCheck
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.coach.RepEvent
import app.klabs.kinetry.core.coach.SessionSummary
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.Landmark
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.floor

/**
 * A pose detector that answers later (MediaPipe's LIVE_STREAM mode). [I] is its input: a bitmap in the
 * app, a prepared frame in tests. Results go to the [CoachPipeline] it was made for.
 */
interface Landmarker<I> : Closeable {
    /** Starts detecting [input]; the result (or error) is reported later, on any thread. */
    fun detectAsync(input: I, timestampMs: Long)
}

/**
 * One detection: landmarks in the upright, UNMIRRORED image ([width] × [height] pixels), empty when
 * nobody was found. [inferenceMs] is the time from handing the frame over to the result.
 */
class PoseResult(
    val timestampMs: Long,
    val landmarks: List<Landmark>,
    val width: Int,
    val height: Int,
    val inferenceMs: Long,
)

/** Where a camera set is. */
enum class CoachPhase {
    /** Getting into frame; nothing is counted. */
    SETUP,

    /** Framed for a moment: 3, 2, 1. */
    COUNTDOWN,

    /** Counting and cueing. */
    LIVE,

    /** Ended; the summary is shown. */
    ENDED,
}

/**
 * What the camera screen draws, published at most ~30 times a second.
 *
 * @property countdown 3, 2 or 1 during the countdown.
 * @property framing during setup, the (lightly debounced) framing check; when live, the coach's.
 * @property regions which of the five body parts are in frame and seen clearly, as bits of
 *   [FramingMeter.HEAD] … [FramingMeter.FEET] (the framing meter's body ruler).
 * @property state the coach's state, once live.
 * @property pose the latest landmarks.
 * @property marks the key angle's joints and the joints behind the current cue (computed on the coach
 *   thread, so the overlay only draws).
 * @property switchSides true for a moment when a one-sided hold has done its first side.
 */
data class CoachFeed(
    val phase: CoachPhase = CoachPhase.SETUP,
    val countdown: Int? = null,
    val framing: FramingStatus = FramingStatus.NO_PERSON,
    val regions: Int = 0,
    val state: CoachState? = null,
    val pose: PoseFrame? = null,
    val switchSides: Boolean = false,
    val fps: Float = 0f,
    val inferenceMs: Float = 0f,
    val marks: CoachMarks? = null,
    /** What runs the detector now: `CPU` or `GPU` (Settings → Show performance). */
    val processor: String = "CPU",
    /**
     * True when the person stands right of the image centre (unmirrored image), with hysteresis, so the
     * landscape rail can sit on the other side.
     */
    val subjectRight: Boolean = false,
) {
    /** 0–5: how many of head, shoulders, hips, knees and feet the camera sees. */
    val segments: Int get() = Integer.bitCount(regions and FramingMeter.ALL)

    /**
     * The part of this feed the camera chrome shows (count, cue, phase, meter, whole seconds held), without
     * what changes every frame (landmarks, angles, timing; the performance tag reads those from the full
     * feed). Equal for two frames that look the same apart from the skeleton, so the chrome recomposes
     * only on a rep, a cue or a phase change.
     */
    fun chrome(): CoachFeed = copy(
        pose = null, marks = null, fps = 0f, inferenceMs = 0f,
        state = state?.let { s ->
            s.copy(timestampMs = 0, holdSeconds = floor(s.holdSeconds), keyAngle = null, event = null, spoken = null)
        },
    )
}

/**
 * What the skeleton overlay marks: the key angle ([key], [keyAngle]) and the joints behind the cue
 * ([flagged]); both as landmark indices. When the shown cue is about another angle (a chest cue during
 * squats), [cueAngle] is that angle, and the pill shows it instead of the key angle.
 */
data class CoachMarks(
    val key: CoachJoints.Triple?,
    val keyAngle: Double?,
    val flagged: List<Int>,
    val cueAngle: CoachJoints.CueAngle? = null,
)

/** Moments the screen reacts to once each (haptics, voice, TalkBack, motion). */
sealed interface CoachEvent {
    data class Countdown(val n: Int) : CoachEvent
    object Started : CoachEvent
    data class Rep(val reps: Int, val side: Side?) : CoachEvent
    data class NoRep(val reason: NoRepReason) : CoachEvent

    /** The shown cue changed (null: nothing shown). */
    data class CueChanged(val cue: Cue?) : CoachEvent

    /** Say this now (voice cues), or tick when voice is off. Same words as the screen. */
    data class Speak(val cue: Cue) : CoachEvent
    object SwitchSides : CoachEvent
}

/**
 * The frame path of the camera coach: a busy gate in front of the detector (frames that arrive while a
 * detection is running are dropped, so nothing queues up on a slow phone), then — on [executor], the
 * one thread that ever touches the [CoachSession] — setup, a 3-2-1 countdown, coaching, and publishing
 * to [feed] (throttled to [minPublishMs]) and [events] (every moment, never throttled).
 *
 * @param clock a monotonic clock in ms (the busy timeout and the throttle).
 * @param holdTargetSec for one-sided holds, the time per side after which "Switch sides" shows.
 */
class CoachPipeline<I>(
    private val session: CoachSession,
    private val executor: Executor,
    private val clock: () -> Long,
    private val oneSided: Boolean = false,
    private val holdTargetSec: Int = 30,
    private val minPublishMs: Long = 33,
    private val busyTimeoutMs: Long = 600,
    /** The exercise's camera spec, for the overlay's marks ([CoachFeed.marks]); null leaves them out. */
    private val spec: CameraSpec? = null,
    /** Runs a block after a delay in ms, on any thread (End's wait for a detection in flight). */
    private val schedule: (Long, () -> Unit) -> Unit = ::scheduleLater,
    /**
     * Records the set's motion replay (Settings → Save motion replays): told of the start, every frame the
     * coach judged with its state, the side switch and the end, on [executor]. Null records nothing.
     */
    private val recorder: SetRecorder? = null,
) {
    /**
     * Written by [attach] and [close], read by [offer]. In the app all three run on [executor] (the camera
     * analysis thread too), so a close never races a detection in flight; volatile for the tests' threads.
     */
    @Volatile private var landmarker: Landmarker<I>? = null
    private val _feed = MutableStateFlow(CoachFeed())
    val feed: StateFlow<CoachFeed> = _feed.asStateFlow()
    private val _events = MutableSharedFlow<CoachEvent>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<CoachEvent> = _events.asSharedFlow()
    private val _error = MutableStateFlow<Throwable?>(null)

    /** A detector error (the screen offers to log by hand). */
    val error: StateFlow<Throwable?> = _error.asStateFlow()

    /** What runs the detector now (`CPU` or `GPU`), shown by the performance tag. */
    @Volatile var processor: String = "CPU"

    /**
     * Told of every detection, true for a result with its inference time, false for an error, on the
     * detector's thread, with the [generation] of the detector that answered. [ProcessorSwitch] uses it to
     * judge the GPU. Not called once the set has ended, nor for answers from a detector already replaced.
     */
    @Volatile var onDetection: ((ok: Boolean, inferenceMs: Long, generation: Int) -> Unit)? = null

    /** Goes up each time a detector is attached or taken out: an answer is judged only for its own generation. */
    @Volatile var generation = 0
        private set

    /** The last frame time handed to a detector, and the last one handed to a detector since replaced. */
    @Volatile private var lastOffered = NONE
    @Volatile private var staleUpTo = NONE

    /** End's summary callback while a detection handed over before End is still out ([end]). */
    private val pendingEnd = AtomicReference<((SessionSummary) -> Unit)?>(null)

    @Volatile private var busySince = NONE
    @Volatile private var stopped = false
    @Volatile private var closed = false

    /** [clock] time of the last detection result (or [Long.MIN_VALUE]): a detector error is only fatal without results. */
    @Volatile var lastResultAt = NONE
        private set

    /** The pipeline's clock, now. */
    fun now(): Long = clock()

    // Only touched on the executor.
    private val gate = SetupGate()
    private val stats = FrameStats()
    private var shownFraming = FramingStatus.NO_PERSON
    private var framingCandidate: FramingStatus? = null
    private var candidateSince = NONE
    private var lastPublish = NONE
    private var lastCueKey: String? = null
    private var lastCountdown: Int? = null
    private var switchShownAt = NONE
    private var switchDone = false
    @Volatile private var phase = CoachPhase.SETUP
    private var subjectRight = false

    /** True while reps are being counted (after the countdown, before End). */
    val counting: Boolean get() = phase == CoachPhase.LIVE && !stopped

    /** Frames handed to the detector, and dropped because it was busy (for tests and the overlay). */
    @Volatile var offered = 0
        private set
    @Volatile var dropped = 0
        private set

    /**
     * Hands over the detector once it has been created. If the pipeline was closed meanwhile (the user left
     * while the model was loading), the new detector is closed at once instead of leaking a graph. A detector
     * already attached is closed first, so a second one (Retry, a processor switch) never leaks a graph.
     * Call on [executor].
     */
    fun attach(l: Landmarker<I>) {
        if (closed) {
            runCatching { l.close() }
            return
        }
        val old = landmarker
        if (old != null && old !== l) {
            landmarker = null
            busySince = NONE
            staleUpTo = lastOffered
            runCatching { old.close() }
        }
        if (old !== l) generation++
        landmarker = l
        // close() ran between the check and the write: it saw no detector, so close this one here.
        if (closed && landmarker === l) {
            landmarker = null
            runCatching { l.close() }
        }
    }

    /**
     * Takes the detector out (to close it before another is made) and returns it; frames are not used
     * until the next [attach]. Call on [executor], so it never races a frame being handed over.
     */
    fun detach(): Landmarker<I>? {
        val l = landmarker
        landmarker = null
        // A detection in flight on the old detector may never answer: don't wait out the busy timeout.
        busySince = NONE
        if (l != null) {
            // Its late answers (frames up to here) are ignored, not taken for the next detector's.
            staleUpTo = lastOffered
            generation++
        }
        return l
    }

    /** True while a detector is attached. */
    val hasDetector: Boolean get() = landmarker != null

    /**
     * A camera frame at [timestampMs]. [make] builds the detector input (e.g. converts the camera
     * buffer) and is called only when the frame will be used. Returns false when the frame was dropped.
     * Call from the camera's analysis thread.
     */
    fun offer(timestampMs: Long, make: () -> I?): Boolean {
        val l = landmarker
        if (stopped || l == null) return false
        val now = clock()
        val b = busySince
        if (b != NONE && now - b < busyTimeoutMs) {
            dropped++
            return false
        }
        // The conversion can throw (an unexpected image format, out of memory): report it, drop the frame and
        // keep going; never let it escape onto the camera's analysis thread.
        val input = try {
            make()
        } catch (e: Exception) {
            onError(e)
            return false
        } catch (e: OutOfMemoryError) {
            onError(e)
            return false
        } ?: return false
        busySince = now
        lastOffered = timestampMs
        offered++
        try {
            l.detectAsync(input, timestampMs)
        } catch (e: Exception) {
            busySince = NONE
            onError(e)
            return false
        }
        return true
    }

    /**
     * The detector's answer; may come on any thread. A result for a frame handed over before End still
     * counts (it can be the return of the last rep): [end] waits for it. [source] is the detector that
     * answered, when it says so; an answer from a detector already replaced (or for a frame handed to one)
     * is ignored, so it is neither timed as the new detector's nor taken for its frame in flight.
     */
    fun onResult(r: PoseResult, source: Landmarker<*>? = null) {
        if (isStale(source) || (staleUpTo != NONE && r.timestampMs <= staleUpTo)) return
        val gen = generation
        busySince = NONE
        if (closed) return
        lastResultAt = clock()
        if (!stopped) onDetection?.invoke(true, r.inferenceMs, gen)
        onThread { process(r) }
        flushEnd()
    }

    /** True when [source] names a detector that isn't the attached one. */
    private fun isStale(source: Landmarker<*>?): Boolean = source != null && source !== landmarker

    /** Runs [block] on the pipeline's thread; nothing once that thread has been shut down. */
    private fun onThread(block: () -> Unit) {
        try {
            executor.execute(block)
        } catch (_: RejectedExecutionException) {
            // Closed while a result was on its way.
        }
    }

    /**
     * The detector failed. A failure on one frame isn't fatal: the camera keeps running, and the screen
     * gives up only when no result has come for a while after it ([lastResultAt]).
     */
    fun onError(t: Throwable, source: Landmarker<*>? = null) {
        if (isStale(source)) return
        val gen = generation
        busySince = NONE
        if (closed) return
        if (!stopped) onDetection?.invoke(false, 0L, gen)
        _error.value = t
        flushEnd()
    }

    private fun process(r: PoseResult) {
        // Frames handed over before end() still count; end() itself runs after them on this thread.
        if (phase == CoachPhase.ENDED) return
        val frame = runCatching {
            PoseFrame(r.timestampMs, r.landmarks.takeIf { it.size == PoseLandmark.COUNT }.orEmpty(), r.width, r.height)
        }.getOrNull() ?: return
        val now = clock()
        stats.record(now, r.inferenceMs)
        var important = false
        val right = SubjectSide.update(subjectRight, frame)
        if (right != subjectRight) { subjectRight = right; important = true }
        var state: CoachState? = _feed.value.state
        var countdown: Int? = null
        var framing: FramingStatus
        when (phase) {
            CoachPhase.SETUP, CoachPhase.COUNTDOWN -> {
                val raw = FramingCheck.check(frame, session.coach.view, required = session.coach.requiredLandmarks)
                framing = debounceFraming(raw, frame.timestampMs)
                val g = gate.update(frame.timestampMs, raw == FramingStatus.OK)
                countdown = g.countdown
                if (g.phase != phase) important = true
                if (countdown != lastCountdown) {
                    countdown?.let { emit(CoachEvent.Countdown(it)) }
                    lastCountdown = countdown
                    important = true
                }
                phase = g.phase
                if (phase == CoachPhase.LIVE) {
                    session.reset()
                    recorder?.start()
                    emit(CoachEvent.Started)
                }
            }
            CoachPhase.LIVE -> {
                val s = session.update(frame)
                recorder?.frame(frame, s)
                state = s
                framing = s.framing
                when (val ev = s.event) {
                    is RepEvent.Rep -> { emit(CoachEvent.Rep(s.reps, s.side)); important = true }
                    is RepEvent.NoRep -> { emit(CoachEvent.NoRep(ev.reason)); important = true }
                    else -> Unit
                }
                val key = s.cue?.key
                if (key != lastCueKey) {
                    lastCueKey = key
                    emit(CoachEvent.CueChanged(s.cue))
                    important = true
                }
                s.spoken?.let { emit(CoachEvent.Speak(it)) }
                if (oneSided && !switchDone) {
                    val first = s.holdSeconds
                    if (first >= holdTargetSec) {
                        switchDone = true
                        switchShownAt = now
                        recorder?.switchSides(frame.timestampMs)
                        emit(CoachEvent.SwitchSides)
                        emit(CoachEvent.Speak(SWITCH_SIDES))
                        important = true
                    }
                }
            }
            CoachPhase.ENDED -> return
        }
        val switching = switchShownAt != NONE && now - switchShownAt < SWITCH_SHOW_MS
        if (!important && lastPublish != NONE && now - lastPublish < minPublishMs) return
        lastPublish = now
        _feed.value = CoachFeed(
            phase = phase, countdown = countdown, framing = framing, regions = FramingMeter.regions(frame, session.coach.view),
            state = state, pose = frame, switchSides = switching, fps = stats.fps, inferenceMs = stats.inferenceMs,
            marks = marks(state, frame), processor = processor, subjectRight = subjectRight,
        )
    }

    /** The overlay's key angle and flagged joints for [state] (live only), or null without a spec. */
    private fun marks(state: CoachState?, frame: PoseFrame): CoachMarks? {
        val spec = spec ?: return null
        if (phase != CoachPhase.LIVE || state == null || frame.isEmpty) return null
        val key = runCatching { CoachJoints.keyTriple(spec, state.keyLabel, state.keyAngle, frame, state.workingSide) }.getOrNull()
        val paused = !state.tracking || state.framing != FramingStatus.OK
        val cue = state.cue?.takeIf { it.priority != CuePriority.INFO }
        val flagged = if (paused || cue == null) emptyList() else runCatching { CoachJoints.flagged(spec, cue, frame, state.side) }.getOrDefault(emptyList())
        val cueAngle = if (paused || cue == null) null else runCatching { CoachJoints.cueAngle(spec, state.keyLabel, cue, frame, state.side) }.getOrNull()
        return CoachMarks(key, state.keyAngle, flagged, cueAngle)
    }

    private fun debounceFraming(raw: FramingStatus, t: Long): FramingStatus {
        if (raw == shownFraming) {
            framingCandidate = null
        } else if (framingCandidate != raw) {
            framingCandidate = raw; candidateSince = t
        } else if (t - candidateSince >= SETUP_DEBOUNCE_MS) {
            shownFraming = raw; framingCandidate = null
        }
        return shownFraming
    }

    private fun emit(e: CoachEvent) {
        _events.tryEmit(e)
    }

    /** Skips the countdown and starts counting now (tests; a long-press on the countdown). */
    fun startNow() = onThread {
        if (phase == CoachPhase.SETUP || phase == CoachPhase.COUNTDOWN) {
            phase = CoachPhase.LIVE
            gate.forceLive()
            session.reset()
            recorder?.start()
            emit(CoachEvent.Started)
            _feed.value = _feed.value.copy(phase = CoachPhase.LIVE, countdown = null)
        }
    }

    /**
     * Ends the set: no more frames are used, and [done] gets the summary on the pipeline's thread,
     * after every frame already handed over. A detection still out when End is tapped is waited for (it
     * can hold the return of the last rep), up to the busy timeout; then the set ends without it.
     */
    fun end(done: (SessionSummary) -> Unit) {
        stopped = true
        val b = busySince
        if (!closed && b != NONE && clock() - b < busyTimeoutMs) {
            pendingEnd.set(done)
            schedule(busyTimeoutMs) { flushEnd() }
            // The answer came between the check and the set: end now.
            if (busySince == NONE) flushEnd()
        } else {
            finishEnd(done)
        }
    }

    /** Ends the set if End is waiting for a detection (once: the first caller takes it). */
    private fun flushEnd() {
        pendingEnd.getAndSet(null)?.let(::finishEnd)
    }

    private fun finishEnd(done: (SessionSummary) -> Unit) = onThread {
        phase = CoachPhase.ENDED
        _feed.value = _feed.value.copy(phase = CoachPhase.ENDED)
        val summary = session.summary()
        // The replay's END is queued before the summary shows; its file work runs on the recorder's own thread.
        recorder?.finish(summary)
        done(summary)
    }

    /** True once [end] was called. */
    val isEnded: Boolean get() = stopped

    /**
     * Closes the detector. Call it on [executor] (the camera's analysis thread), so it runs after any
     * detection being handed over: MediaPipe's close isn't synchronised with its detectAsync.
     */
    fun close() {
        stopped = true
        closed = true
        // Closed before the set ended (left mid-set): its replay is dropped.
        if (phase != CoachPhase.ENDED) recorder?.abort()
        val l = landmarker
        landmarker = null
        runCatching { l?.close() }
        // End was waiting for a detection that will never come now: end at once.
        flushEnd()
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        private const val SETUP_DEBOUNCE_MS = 300L

        /** How long "Switch sides" stays up. */
        const val SWITCH_SHOW_MS = 2500L

        /** The cue spoken and shown when a one-sided hold has done its first side. */
        val SWITCH_SIDES = Cue("hold.switch_sides", "Switch sides", CuePriority.INFO)
    }
}

/**
 * Setup → 3-2-1 → live. The countdown starts once the whole body has been in frame for [holdMs], and
 * goes back to setup if the user leaves the frame for [loseMs] during it. Driven by frame time.
 */
class SetupGate(
    private val holdMs: Long = 1000,
    private val countdownMs: Long = 3000,
    private val loseMs: Long = 600,
) {
    data class Status(val phase: CoachPhase, val countdown: Int?)

    private var phase = CoachPhase.SETUP
    private var framedSince = NONE
    private var unframedSince = NONE
    private var countdownAt = NONE
    private var last = NONE
    private var lastStatus = Status(CoachPhase.SETUP, null)

    fun update(t: Long, framed: Boolean): Status {
        // A late (older) frame changes nothing: the 3-2-1 never counts back up.
        if (last != NONE && t <= last) return lastStatus
        // No frames for a while (the app was in the background): the countdown starts again from setup.
        if (last != NONE && t - last > loseMs && phase != CoachPhase.LIVE) {
            phase = CoachPhase.SETUP; framedSince = NONE; countdownAt = NONE; unframedSince = NONE
        }
        last = t
        when (phase) {
            CoachPhase.SETUP -> {
                if (!framed) framedSince = NONE
                else if (framedSince == NONE) framedSince = t
                if (framed && t - framedSince >= holdMs) {
                    phase = CoachPhase.COUNTDOWN; countdownAt = t; unframedSince = NONE
                }
            }
            CoachPhase.COUNTDOWN -> {
                if (framed) unframedSince = NONE else if (unframedSince == NONE) unframedSince = t
                if (unframedSince != NONE && t - unframedSince >= loseMs) {
                    phase = CoachPhase.SETUP; framedSince = NONE; countdownAt = NONE
                } else if (t - countdownAt >= countdownMs) {
                    phase = CoachPhase.LIVE
                }
            }
            else -> Unit
        }
        val left = if (phase == CoachPhase.COUNTDOWN) ((countdownMs - (t - countdownAt) + 999) / 1000).toInt().coerceIn(1, 3) else null
        return Status(phase, left).also { lastStatus = it }
    }

    fun forceLive() {
        phase = CoachPhase.LIVE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}

/**
 * The framing meter's body ruler: head, shoulders, hips, knees and feet, each in frame *and* seen clearly
 * (a part that is there but dim, in low light, doesn't light its segment).
 */
object FramingMeter {
    const val HEAD = 1
    const val SHOULDERS = 2
    const val HIPS = 4
    const val KNEES = 8
    const val FEET = 16
    const val ALL = HEAD or SHOULDERS or HIPS or KNEES or FEET

    /** The parts from the top down, with their bits. */
    val PARTS = intArrayOf(HEAD, SHOULDERS, HIPS, KNEES, FEET)

    private val groups = listOf(
        intArrayOf(PoseLandmark.NOSE, PoseLandmark.NOSE),
        intArrayOf(PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER),
        intArrayOf(PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP),
        intArrayOf(PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE),
        intArrayOf(PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE),
    )

    /** Which parts are in frame and seen (side view: either side; front view: both), as bits. */
    fun regions(frame: PoseFrame, view: CameraView): Int {
        if (frame.isEmpty) return 0
        fun ok(i: Int): Boolean {
            val l = frame[i]
            return l.presence >= 0.5f && l.visibility >= 0.5f && l.x in 0.02f..0.98f && l.y in 0.02f..0.98f
        }
        var bits = 0
        for ((n, g) in groups.withIndex()) {
            val (a, b) = g
            val seen = if (view == CameraView.FRONT) ok(a) && ok(b) else ok(a) || ok(b)
            if (seen) bits = bits or PARTS[n]
        }
        return bits
    }

    /** How many of the five parts are in frame. */
    fun segments(frame: PoseFrame, view: CameraView): Int = Integer.bitCount(regions(frame, view))

    /**
     * The part to name in "Step back: … not visible": the feet first (most often cut off), then the head,
     * then whatever else is missing; null when all five are seen.
     */
    fun missing(regions: Int): Int? = when {
        regions and FEET == 0 -> FEET
        regions and HEAD == 0 -> HEAD
        else -> PARTS.firstOrNull { regions and it == 0 }
    }
}

/** A shared daemon timer for [CoachPipeline]'s End wait. */
private val endTimer: ScheduledExecutorService by lazy {
    Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kinetry-coach-timer").apply { isDaemon = true } }
}

private fun scheduleLater(delayMs: Long, block: () -> Unit) {
    runCatching { endTimer.schedule({ block() }, delayMs, TimeUnit.MILLISECONDS) }
}

/**
 * Which half of the (unmirrored) image the person stands in, from the shoulders and hips, with a dead
 * band so it changes only on a clear move: right past 55% of the width, left before 45%.
 */
object SubjectSide {
    private val BODY = intArrayOf(
        PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER, PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP,
    )

    /** The new side (true = right) given the last one and [frame]; unchanged when the body isn't seen. */
    fun update(right: Boolean, frame: PoseFrame): Boolean {
        if (frame.isEmpty) return right
        var sum = 0.0
        var n = 0
        for (i in BODY) {
            val l = frame[i]
            if (l.visibility >= 0.5f) { sum += l.x; n++ }
        }
        if (n == 0) return right
        val x = sum / n
        return when {
            x > 0.55 -> true
            x < 0.45 -> false
            else -> right
        }
    }
}
