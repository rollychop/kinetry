package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.training.SetRecord
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * The training log as plain data: what the database stores, what export writes and what the
 * Progress screen reads. Times are epoch milliseconds; weights are kg.
 */

/**
 * Where a set's numbers came from. [GUIDED]: logged hands-free (a double tap on the hands-free screen, an
 * earphone button) with the planned numbers, nobody counted it; the finish sheet lists these before Save
 * (guided-mode critique R4). Decode-safe: a value this build doesn't know reads as [MANUAL].
 */
@Serializable(with = SetSourceSerializer::class)
enum class SetSource(val wire: String) {
    MANUAL("manual"),
    CAMERA("camera"),
    GUIDED("guided"),
    ;

    companion object {
        /** [wire] back to a source; anything unknown (or null) is [MANUAL] rather than a failed read. */
        fun of(wire: String?): SetSource = entries.firstOrNull { it.wire == wire } ?: MANUAL
    }
}

/** Writes [SetSource.wire]; reads unknown values as manual, so a draft never fails on a new source (an import refuses them: Importer). */
object SetSourceSerializer : KSerializer<SetSource> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.klabs.kinetry.SetSource", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: SetSource) = encoder.encodeString(value.wire)

    override fun deserialize(decoder: Decoder): SetSource = SetSource.of(decoder.decodeString())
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

    /** Wall-clock length in seconds from start to end (0 for a session with no end), idle gaps included. */
    val wallSec: Int get() = endedAt?.let { ((it - startedAt) / 1000).toInt().coerceAtLeast(0) } ?: 0

    /**
     * The session's length as training time, in seconds (0 for a session with no end): the wall time,
     * except that any stretch longer than [IDLE_GAP_MS] between the start, the sets and the end (a
     * workout left open and resumed hours later) counts as [IDLE_ALLOWANCE_MS] only.
     */
    val durationSec: Int get() {
        val end = endedAt ?: return 0
        if (end <= startedAt) return 0
        var last = startedAt
        var ms = 0L
        for (t in sets.map { it.completedAt }.filter { it in startedAt..end }.sorted() + end) {
            val gap = t - last
            ms += if (gap > IDLE_GAP_MS) IDLE_ALLOWANCE_MS else gap
            last = t
        }
        return (ms / 1000).toInt()
    }

    /** The sets as core's training records, dated by the session's start. */
    fun records(zone: ZoneId): List<SetRecord> {
        val d = date(zone)
        return sets.map { SetRecord(it.exerciseId, d, it.weightKg, it.reps, it.holdSec, it.durationSec) }
    }

    /** Weight × reps over every weighted set, in kg. */
    val volumeKg: Double get() = sets.sumOf { s -> if (s.weightKg != null && s.reps != null) s.weightKg * s.reps else 0.0 }

    /** Exercise ids in session order, each once. */
    val exerciseIds: List<String> get() = sets.sortedWith(compareBy({ it.order }, { it.setIndex })).map { it.exerciseId }.distinct()

    companion object {
        /** A pause longer than this between sets is the workout left open, not rest. */
        const val IDLE_GAP_MS = 60 * 60_000L

        /** What such a pause counts as: a long rest. */
        const val IDLE_ALLOWANCE_MS = 10 * 60_000L

        /** Longest notes kept (import refuses longer). */
        const val MAX_NOTES = 2000
    }
}

/** History as records, oldest session first, for PR detection and charts. */
fun List<LogSession>.records(zone: ZoneId): List<SetRecord> = sortedBy { it.startedAt }.flatMap { it.records(zone) }
