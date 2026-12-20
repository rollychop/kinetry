package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.training.SetRecord
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * The training log as plain data: what the database stores, what export writes and what the
 * Progress screen reads. Times are epoch milliseconds; weights are kg.
 */

/** Where a set's numbers came from. */
@Serializable
enum class SetSource {
    @SerialName("manual") MANUAL,
    @SerialName("camera") CAMERA,
}

/**
 * One logged set.
 * @property order the exercise's position in its session (0-based).
 * @property setIndex the set's position within that exercise (0-based).
 * @property holdSec a hold's length (per side for one-sided holds).
 * @property durationSec active time of a timed interval.
 */
@Serializable
data class LogSet(
    val id: Long = 0,
    val exerciseId: String,
    val order: Int,
    val setIndex: Int,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val holdSec: Int? = null,
    val durationSec: Int? = null,
    val rpe: Double? = null,
    val completedAt: Long,
    val source: SetSource = SetSource.MANUAL,
) {
    /** Seconds of work in the set: the timed part, or about 3 s a rep. */
    val activeSec: Int get() = durationSec ?: holdSec ?: ((reps ?: 0) * 3)
}

/**
 * A finished workout.
 * @property uid stable across export and import, so a merge never doubles a session.
 * @property feel the optional 1–5 answer to "How did it feel?".
 */
@Serializable
data class LogSession(
    val id: Long = 0,
    val uid: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val planId: String? = null,
    val planDay: Int? = null,
    val title: String,
    val feel: Int? = null,
    val notes: String? = null,
    val sets: List<LogSet> = emptyList(),
) {
    fun date(zone: ZoneId): LocalDate = Instant.ofEpochMilli(startedAt).atZone(zone).toLocalDate()

    /** Wall-clock length in seconds (0 for a session with no end). */
    val durationSec: Int get() = endedAt?.let { ((it - startedAt) / 1000).toInt().coerceAtLeast(0) } ?: 0

    /** The sets as core's training records, dated by the session's start. */
    fun records(zone: ZoneId): List<SetRecord> {
        val d = date(zone)
        return sets.map { SetRecord(it.exerciseId, d, it.weightKg, it.reps, it.holdSec, it.durationSec) }
    }

    /** Weight × reps over every weighted set, in kg. */
    val volumeKg: Double get() = sets.sumOf { s -> if (s.weightKg != null && s.reps != null) s.weightKg * s.reps else 0.0 }

    /** Exercise ids in session order, each once. */
    val exerciseIds: List<String> get() = sets.sortedWith(compareBy({ it.order }, { it.setIndex })).map { it.exerciseId }.distinct()
}

/** History as records, oldest session first, for PR detection and charts. */
fun List<LogSession>.records(zone: ZoneId): List<SetRecord> = sortedBy { it.startedAt }.flatMap { it.records(zone) }
