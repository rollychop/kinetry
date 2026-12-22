package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.coach.RepTrace
import app.klabs.kinetry.core.coach.SessionSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * What one camera coach set adds to the log: the numbers for the set (reps, or the hold) and the
 * coach's record of it (flagged reps, the most frequent cue, the key angle of each attempt).
 *
 * @property reps counted reps (0 for a hold).
 * @property flaggedReps attempts that didn't count (no-reps).
 * @property holdSec good-form hold time; for a one-sided pose done on both sides, the shorter side
 *   (as the player logs one-sided holds); null for rep exercises.
 * @property activeSec seconds from the first frame to the last.
 * @property topCue key of the fault cue shown most often (`cue.go_lower`, `pose.tree_pose.right_knee.low`).
 * @property angleTraceJson the attempts as a JSON list of [AngleTracePoint].
 * @property recordingId the set's motion replay (`no_backup/recordings/<id>.krec`), when one was saved. It
 *   rides the player's hand-back and draft JSON, and goes into the camera result row; never into the export.
 */
@Serializable
data class CameraSet(
    val reps: Int,
    val flaggedReps: Int,
    val holdSec: Int? = null,
    val activeSec: Int = 0,
    val topCue: String? = null,
    val angleTraceJson: String = "[]",
    val recordingId: String? = null,
)

/** One attempt in a camera set's angle trace: its index, whether it counted and the key angle's range. */
@Serializable
data class AngleTracePoint(
    val i: Int,
    val ok: Boolean,
    /** Why it didn't count (`DEPTH`, `LOCKOUT`, …), null for a counted rep. */
    val why: String? = null,
    val min: Double,
    val max: Double,
    /** `LEFT` / `RIGHT` for exercises that track a working side. */
    val side: String? = null,
)

/** Turns a camera coach summary into what is logged. */
object CameraLog {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val traceSerializer = ListSerializer(AngleTracePoint.serializer())

    /** The traces as stored JSON, angles rounded to 0.1°. */
    fun traceJson(traces: List<RepTrace>): String = json.encodeToString(
        traceSerializer,
        traces.map {
            AngleTracePoint(
                i = it.index, ok = it.counted, why = it.reason?.name,
                min = round1(it.minAngle), max = round1(it.maxAngle), side = it.side?.name,
            )
        },
    )

    /** Reads a stored trace; an unreadable one reads as empty. */
    fun parseTrace(text: String?): List<AngleTracePoint> =
        if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(traceSerializer, text) }.getOrDefault(emptyList())

    /**
     * The set for [summary]. [isHold] says whether the exercise is a hold (its time is logged) or reps.
     * A one-sided hold done on both sides logs the shorter side, as the player does.
     */
    fun fromSummary(summary: SessionSummary, isHold: Boolean): CameraSet {
        val hold = if (!isHold) null else {
            val sides = summary.holdSecondsBySide.values.filter { it > 0 }
            (if (sides.size >= 2) sides.min() else summary.holdSeconds).let { floor(it) }
        }
        return CameraSet(
            reps = summary.reps,
            flaggedReps = summary.noReps,
            holdSec = hold,
            activeSec = floor(summary.totalSeconds),
            topCue = summary.mostFrequentCue?.key,
            angleTraceJson = traceJson(summary.traces),
        )
    }

    /** True when there is something worth logging: a rep, a flagged attempt or a second of hold. */
    fun hasWork(set: CameraSet): Boolean = set.reps > 0 || set.flaggedReps > 0 || (set.holdSec ?: 0) > 0

    /**
     * A one-set session for a camera set done outside a workout (from Today or the exercise page).
     * [weightKg] is null for bodyweight moves.
     */
    fun standaloneSession(
        uid: String, title: String, exerciseId: String, set: CameraSet, startedAt: Long, endedAt: Long, weightKg: Double? = null,
    ): Pair<LogSession, CameraResultData> {
        val logSet = LogSet(
            exerciseId = exerciseId, order = 0, setIndex = 0, weightKg = weightKg,
            reps = if (set.holdSec == null) set.reps else null, holdSec = set.holdSec,
            completedAt = endedAt, source = SetSource.CAMERA,
        )
        val session = LogSession(uid = uid, startedAt = startedAt, endedAt = endedAt, title = title, sets = listOf(logSet))
        return session to result(uid, 0, 0, exerciseId, set)
    }

    /** The camera result row for the set at [order] / [setIndex] of session [uid]. */
    fun result(uid: String, order: Int, setIndex: Int, exerciseId: String, set: CameraSet) = CameraResultData(
        sessionUid = uid, order = order, setIndex = setIndex, exerciseId = exerciseId,
        reps = set.reps, flaggedReps = set.flaggedReps, topCue = set.topCue, angleTraceJson = set.angleTraceJson,
        recordingId = set.recordingId,
    )

    private fun round1(v: Double): Double = if (v.isFinite()) (v * 10).roundToInt() / 10.0 else 0.0

    private fun floor(v: Double): Int = if (v.isFinite() && v > 0) v.toInt() else 0
}
