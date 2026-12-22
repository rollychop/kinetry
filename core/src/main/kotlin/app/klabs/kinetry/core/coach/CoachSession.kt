package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.FrameTime
import app.klabs.kinetry.core.pose.JointId
import app.klabs.kinetry.core.pose.PoseFrame

/**
 * What the camera screen shows after a frame.
 *
 * @property framing debounced framing status; when not OK, [cue] is the framing cue.
 * @property cue the single cue to show, or null when there is nothing to show (before the first
 *   frame, or for a moment while a new fault waits out its persistence after "Looks good").
 *   "Looks good" is never shown while not tracking or while a fault is present.
 * @property spoken non-null on a frame where something should be spoken (and/or a haptic tick):
 *   usually the new [cue]; when the user comes back into frame it is the [FramingStatus.OK] cue
 *   ("You're in frame") while [cue] shows the coaching cue.
 * @property holdSeconds counted good-form hold time.
 * @property keyAngle smoothed key angle for the `KNEE 92°` label.
 * @property tracking false while a joint the exercise needs isn't visible.
 * @property ready false while the user isn't in the start posture (e.g. standing during push-ups).
 * @property workingSide the side a one-sided yoga hold is being done on, as judged now.
 */
data class CoachState(
    val timestampMs: Long,
    val framing: FramingStatus,
    val reps: Int,
    val noReps: Int,
    val repsBySide: Map<Side, Int>,
    val holdSeconds: Double,
    val holdPhase: HoldPhase?,
    val cue: Cue?,
    val spoken: Cue?,
    val keyLabel: String,
    val keyAngle: Double?,
    val side: Side?,
    val event: RepEvent?,
    val tracking: Boolean = true,
    val ready: Boolean = true,
    val workingSide: Side? = null,
)

/**
 * End-of-set summary, saved to the log.
 *
 * @property traces every attempt with its key-angle min/max (empty for holds).
 * @property mostFrequentCue the fault cue shown most often (never "Looks good" or an info cue), or null.
 * @property totalSeconds active time, frame to frame; a gap with no frames (the app in the background)
 *   counts at most 2 s.
 * @property holdSecondsBySide for one-sided yoga holds, counted time per working side (empty otherwise).
 */
data class SessionSummary(
    val coachId: String,
    val reps: Int,
    val noReps: Int,
    val noRepsByReason: Map<NoRepReason, Int>,
    val repsBySide: Map<Side, Int>,
    val traces: List<RepTrace>,
    val mostFrequentCue: Cue?,
    val holdSeconds: Double,
    val totalSeconds: Double,
    val holdSecondsBySide: Map<Side, Double> = emptyMap(),
)

/**
 * Runs one camera set: framing check → coach → cue arbitration. Feed it every frame from the pose
 * engine (in timestamp order) and draw the returned [CoachState].
 *
 * Not thread-safe: make every call, [summary] and [reset] included, on the one thread that
 * delivers frames (or hand the summary over through your own synchronisation).
 *
 * - Duplicate or late frames ([FrameTime]) are ignored and return the previous state.
 * - A framing problem shows at once and is spoken once it has lasted the framing debounce,
 *   including one present from the very first frame.
 * - A required joint hidden for the debounce time shows "Keep your whole body visible" (spoken once).
 * - Out of the start posture, "Get into the start position" shows (not spoken).
 */
class CoachSession(
    val coach: ExerciseCoach,
    private val thresholds: CoachThresholds = CoachThresholds(),
) {
    private val arbiter = CueArbiter(
        thresholds.timing.cuePersistMs, thresholds.timing.cueMinShowMs, thresholds.timing.voiceRepeatMs,
        holdMs = thresholds.timing.gapMs,
    )
    private val cueByKey = HashMap<String, Cue>()
    private var framing = FramingStatus.OK
    private var framingCandidate: FramingStatus? = null
    private var candidateSince = 0L
    private var framingSpeakPending = false
    private var framingSince = 0L
    private var untrackedSince = NONE
    private var untrackedSpoken = false
    private var notReadySince = NONE
    private var firstMs = NONE
    private var lastMs = NONE
    private var activeMs = 0L
    private var last: CoachFrame? = null
    private var lastState: CoachState? = null
    private var started = false

    /** Processes one frame. */
    fun update(frame: PoseFrame): CoachState {
        val t = frame.timestampMs
        val prev = lastState
        if (prev != null && FrameTime.isStale(t, lastMs)) return if (prev.spoken == null && prev.event == null) prev else prev.copy(spoken = null, event = null)
        if (firstMs == NONE) firstMs = t
        if (lastMs != NONE && FrameTime.isClockReset(t, lastMs)) firstMs = t - (lastMs - firstMs)
        // Active time: frame to frame, but a long gap (the app in the background, the camera stopped)
        // counts only up to MAX_FRAME_GAP_MS.
        if (lastMs != NONE && t > lastMs) activeMs += minOf(t - lastMs, MAX_FRAME_GAP_MS)
        lastMs = t
        val speakFraming = updateFraming(FramingCheck.check(frame, coach.view, thresholds.framing, coach.requiredLandmarks), t)
        val f = coach.update(frame)
        last = f
        for (c in f.faults) cueByKey[c.key] = c
        for (c in f.oneShots) cueByKey[c.key] = c

        val framed = framing == FramingStatus.OK
        if (!f.tracking && framed) {
            if (untrackedSince == NONE) untrackedSince = t
        } else {
            untrackedSince = NONE; untrackedSpoken = false
        }
        if (f.ready || !f.tracking) notReadySince = NONE else if (notReadySince == NONE) notReadySince = t
        val judged = framed && f.tracking && f.ready
        val out = arbiter.update(t, f.faults, f.oneShots, tracking = judged)
        val cue: Cue?
        val spoken: Cue?
        when {
            !framed -> {
                cue = framing.cue
                spoken = if (speakFraming) cue else null
            }
            untrackedSince != NONE && t - untrackedSince >= thresholds.framing.debounceMs -> {
                cue = CueKey.KEEP_IN_VIEW.cue
                spoken = if (!untrackedSpoken) cue.also { untrackedSpoken = true } else null
            }
            notReadySince != NONE && t - notReadySince >= GET_READY_AFTER_MS -> {
                cue = out.cue ?: CueKey.GET_READY.cue
                spoken = out.spoken
            }
            else -> {
                cue = out.cue
                spoken = out.spoken ?: if (speakFraming) FramingStatus.OK.cue else null
            }
        }
        started = true
        return CoachState(
            timestampMs = t, framing = framing, reps = f.reps, noReps = f.noReps, repsBySide = f.repsBySide,
            holdSeconds = f.holdMs / 1000.0, holdPhase = f.holdPhase, cue = cue, spoken = spoken,
            keyLabel = coach.keyLabel, keyAngle = f.keyAngle, side = f.side, event = f.event,
            tracking = f.tracking, ready = f.ready, workingSide = f.workingSide,
        ).also { lastState = it }
    }

    /** Debounces the framing status; returns true when the (new) framing cue should be spoken. */
    private fun updateFraming(now: FramingStatus, t: Long): Boolean {
        if (!started) {
            framing = now; framingCandidate = null; framingSince = t
            framingSpeakPending = now != FramingStatus.OK
            return false
        }
        if (now == framing) {
            framingCandidate = null
            if (framingSpeakPending && t - framingSince >= thresholds.framing.debounceMs) {
                framingSpeakPending = false
                return true
            }
            return false
        }
        if (framingCandidate != now) { framingCandidate = now; candidateSince = t; return false }
        if (t - candidateSince >= thresholds.framing.debounceMs) {
            framing = now; framingCandidate = null; framingSince = t; framingSpeakPending = false
            return true
        }
        return false
    }

    /** Summary of the set so far. */
    fun summary(): SessionSummary {
        val traces = coach.traces()
        val f = last
        val top = arbiter.shownCounts.entries
            .filter { e -> cueByKey[e.key]?.priority?.let { it != CuePriority.INFO } == true }
            .maxByOrNull { it.value }?.key?.let { cueByKey[it] }
        val bySide = (coach as? PoseHoldCoach)?.let { c ->
            Side.entries.associateWith { c.heldMs(it) / 1000.0 }.filterValues { it > 0 }
        }.orEmpty()
        return SessionSummary(
            coachId = coach.id,
            reps = f?.reps ?: 0,
            noReps = f?.noReps ?: 0,
            noRepsByReason = traces.filter { !it.counted }.groupingBy { it.reason!! }.eachCount(),
            repsBySide = f?.repsBySide.orEmpty(),
            traces = traces,
            mostFrequentCue = top,
            holdSeconds = (f?.holdMs ?: 0) / 1000.0,
            totalSeconds = if (firstMs == NONE) 0.0 else activeMs / 1000.0,
            holdSecondsBySide = bySide,
        )
    }

    /** Starts a new set with the same coach. */
    fun reset() {
        coach.reset(); arbiter.reset(); cueByKey.clear()
        framing = FramingStatus.OK; framingCandidate = null; framingSpeakPending = false
        untrackedSince = NONE; untrackedSpoken = false; notReadySince = NONE
        firstMs = NONE; lastMs = NONE; activeMs = 0L; last = null; lastState = null; started = false
    }

    private companion object {
        const val NONE = Long.MIN_VALUE

        /** Longest frame-to-frame gap counted as active time (longer: the app was away). */
        const val MAX_FRAME_GAP_MS = 2000L

        /** Out of the start posture this long before "Get into the start position" shows. */
        const val GET_READY_AFTER_MS = 300L
    }
}

/** Creates coaches from content [CameraSpec]s. */
object Coaches {
    /** Ids of the built-in (code) coaches. Any other id is a data-driven yoga hold. */
    val BUILT_IN: Set<String> get() = builtIn.keys

    /**
     * Coaches filmed with the phone low near the floor (push-ups, planks, lying and kneeling moves), for the
     * setup words and diagram: side-on, or facing the phone for a front-view one (side-lying leg raise).
     * Built-in ids and yoga hold (exercise) ids.
     */
    val FLOOR: Set<String> = setOf(
        "push_up", "plank", "glute_bridge", "downward_dog", "cobra_pose",
        "crunch", "reverse_crunch", "leg_raise", "v_up", "donkey_kick", "side_leg_raise",
        "thunderbolt_pose", "reverse_tabletop", "raised_leg_pose",
    )

    private class BuiltIn(val kind: CameraKind, val view: CameraView, val variants: Set<String?>)

    private val builtIn = linkedMapOf(
        "squat" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "push_up" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null, "knee")),
        "lunge" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null, "jump")),
        "plank" to BuiltIn(CameraKind.HOLD, CameraView.SIDE, setOf(null, "forearm", "high")),
        "glute_bridge" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "jumping_jack" to BuiltIn(CameraKind.REPS, CameraView.FRONT, setOf(null, "arms_only")),
        "single_leg_rdl" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "crunch" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "reverse_crunch" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "leg_raise" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "v_up" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "donkey_kick" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "front_raise" to BuiltIn(CameraKind.REPS, CameraView.SIDE, setOf(null)),
        "sumo_squat" to BuiltIn(CameraKind.REPS, CameraView.FRONT, setOf(null)),
        "side_lunge" to BuiltIn(CameraKind.REPS, CameraView.FRONT, setOf(null)),
        "side_leg_raise" to BuiltIn(CameraKind.REPS, CameraView.FRONT, setOf(null)),
    )

    /**
     * The fixed cues a built-in coach can give, for the exercise page ("What the camera checks"); empty for
     * a yoga hold (its cues are its targets').
     */
    fun checks(spec: CameraSpec): List<CueKey> = when (spec.id) {
        "squat" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.CHEST_UP, CueKey.HEELS_DOWN, CueKey.SLOW_DOWN)
        "push_up" -> listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.CHEST_LOWER, CueKey.STRAIGHTEN_ARMS, CueKey.SLOW_DOWN)
        "lunge" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.STAY_TALL, CueKey.BACK_KNEE_LOWER, CueKey.LONGER_STEP)
        "glute_bridge" -> listOf(CueKey.DONT_ARCH, CueKey.HIPS_HIGHER, CueKey.FEET_FURTHER, CueKey.HEELS_CLOSER)
        "jumping_jack" -> if (spec.variant == "arms_only") listOf(CueKey.HANDS_OVERHEAD, CueKey.SLOW_DOWN)
        else listOf(CueKey.HANDS_OVERHEAD, CueKey.FEET_WIDER, CueKey.SLOW_DOWN)
        "plank" -> if (spec.variant == "high") listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.STRAIGHTEN_ARMS)
        else listOf(CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.STACK_SHOULDERS)
        "single_leg_rdl" -> listOf(CueKey.HINGE_LOWER, CueKey.STAND_TALL, CueKey.HINGE_HIPS, CueKey.BACK_LEG_LONG, CueKey.SLOW_DOWN)
        "crunch" -> listOf(CueKey.CURL_HIGHER, CueKey.SHOULDERS_ONLY, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "reverse_crunch" -> listOf(CueKey.KNEES_TO_CHEST, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "leg_raise" -> listOf(CueKey.LEGS_HIGHER, CueKey.LEGS_STRAIGHT, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "v_up" -> listOf(CueKey.REACH_SHINS, CueKey.LEGS_STRAIGHT, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "donkey_kick" -> listOf(CueKey.KICK_HIGHER, CueKey.DONT_ARCH, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "front_raise" -> listOf(CueKey.RAISE_HIGHER, CueKey.STOP_AT_SHOULDER, CueKey.NO_LEAN_BACK, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        "sumo_squat" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.KNEES_OUT, CueKey.SLOW_DOWN)
        "side_lunge" -> listOf(CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.OTHER_LEG_STRAIGHT, CueKey.SLOW_DOWN)
        "side_leg_raise" -> listOf(CueKey.LEG_HIGHER, CueKey.LEGS_STRAIGHT, CueKey.LOWER_FULLY, CueKey.SLOW_DOWN)
        else -> emptyList()
    }

    /**
     * A rep coach's start and target key angle (degrees), for the summary's per-rep chart: the rest angle
     * and the angle a counted rep must reach. Null for holds and unknown ids.
     */
    fun repRange(coachId: String, t: CoachThresholds = CoachThresholds()): Pair<Double, Double>? = when (coachId) {
        "squat" -> t.squat.rest to t.squat.peak
        "push_up" -> t.pushUp.rest to t.pushUp.peak
        "lunge" -> t.lunge.rest to t.lunge.peak
        "glute_bridge" -> t.bridge.rest to t.bridge.peak
        "jumping_jack" -> t.jack.armsClosed to t.jack.armsOpen
        "single_leg_rdl" -> t.hinge.rest to t.hinge.peak
        "crunch" -> t.lyingCore.crunchRest to t.lyingCore.crunchPeak
        "reverse_crunch" -> t.lyingCore.reverseRest to t.lyingCore.reversePeak
        "leg_raise" -> t.lyingCore.legRaiseRest to t.lyingCore.legRaisePeak
        "v_up" -> t.lyingCore.vUpRest to t.lyingCore.vUpPeak
        "donkey_kick" -> t.kick.rest to t.kick.peak
        "front_raise" -> t.frontRaise.rest to t.frontRaise.peak
        "sumo_squat" -> t.sumo.rest to t.sumo.peak
        "side_lunge" -> t.sideLunge.rest to t.sideLunge.peak
        "side_leg_raise" -> t.sideLegRaise.rest to t.sideLegRaise.peak
        else -> null
    }

    /** True if [spec] can be coached. */
    fun supports(spec: CameraSpec): Boolean = problems(spec).isEmpty()

    /**
     * Why [spec] can't be coached (empty when it can): a built-in coach with the wrong kind, view
     * or an unknown variant, or a yoga hold with no targets, unknown joints, a target outside
     * 0–180°, a tolerance that isn't positive, or both sides of a joint in a side view.
     */
    fun problems(spec: CameraSpec): List<String> {
        val out = mutableListOf<String>()
        val b = builtIn[spec.id]
        if (b != null) {
            if (spec.kind != b.kind) out += "${spec.id} coach is ${b.kind}, not ${spec.kind}"
            if (spec.view != b.view) out += "${spec.id} coach is filmed from ${b.view}, not ${spec.view}"
            if (spec.variant !in b.variants) out += "${spec.id} coach has no variant ${spec.variant}"
            return out
        }
        if (spec.kind != CameraKind.HOLD) out += "${spec.id}: only holds can be data-driven"
        if (spec.targets.isEmpty()) out += "${spec.id}: no camera targets"
        if (spec.variant != null) out += "${spec.id}: unknown variant ${spec.variant}"
        val joints = mutableListOf<JointId>()
        for (t in spec.targets) {
            val j = JointId.fromKey(t.joint)
            if (j == null) out += "${spec.id}: unknown camera joint ${t.joint}" else joints += j
            if (!(t.target in 0.0..180.0)) out += "${spec.id}: ${t.joint} target ${t.target} outside 0-180"
            if (!(t.tolerance > 0.0 && t.tolerance <= 90.0)) out += "${spec.id}: ${t.joint} tolerance ${t.tolerance} must be in (0, 90]"
        }
        if (spec.view == CameraView.SIDE) {
            joints.filter { it.side != null && it.mirrored in joints && it.side == Side.LEFT }
                .forEach { out += "${spec.id}: side view names both ${it.key} and ${it.mirrored.key}" }
        }
        if (joints.size != joints.distinct().size) out += "${spec.id}: a joint is listed twice"
        return out
    }

    /**
     * Builds the coach for [spec].
     * @param side for one-sided yoga holds; ignored otherwise.
     * @throws IllegalArgumentException if [spec] isn't supported.
     */
    fun create(spec: CameraSpec, side: HoldSide = HoldSide.AUTO, thresholds: CoachThresholds = CoachThresholds()): ExerciseCoach {
        val problems = problems(spec)
        require(problems.isEmpty()) { "no coach for ${spec.id}: ${problems.joinToString("; ")}" }
        return when (spec.id) {
            "squat" -> SquatCoach(thresholds)
            "push_up" -> PushUpCoach(kneeMode = spec.variant == "knee", thresholds = thresholds)
            "lunge" -> LungeCoach(thresholds, jump = spec.variant == "jump")
            "plank" -> PlankCoach(if (spec.variant == "high") PlankStyle.HIGH else PlankStyle.FOREARM, thresholds)
            "glute_bridge" -> GluteBridgeCoach(thresholds)
            "jumping_jack" -> JumpingJackCoach(armsOnly = spec.variant == "arms_only", thresholds = thresholds)
            "single_leg_rdl" -> HingeCoach(thresholds)
            "crunch", "reverse_crunch", "leg_raise", "v_up" -> LyingCoreCoach(LyingMove.ofId(spec.id)!!, thresholds)
            "donkey_kick" -> DonkeyKickCoach(thresholds)
            "front_raise" -> FrontRaiseCoach(thresholds)
            "sumo_squat" -> SumoSquatCoach(thresholds)
            "side_lunge" -> SideLungeCoach(thresholds)
            "side_leg_raise" -> SideLegRaiseCoach(thresholds)
            else -> PoseHoldCoach(spec.id, spec.view, spec.targets, side, thresholds)
        }
    }

    /** Shortcut: a [CoachSession] for [spec]. */
    fun session(spec: CameraSpec, side: HoldSide = HoldSide.AUTO, thresholds: CoachThresholds = CoachThresholds()) =
        CoachSession(create(spec, side, thresholds), thresholds)
}
