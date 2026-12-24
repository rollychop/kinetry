package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.content.Measure
import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange
import app.klabs.kinetry.core.training.Plates
import app.klabs.kinetry.core.training.Progression
import app.klabs.kinetry.core.training.ProgressionKind
import app.klabs.kinetry.core.training.SetResult
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** How the player runs an exercise. */
@Serializable
enum class WorkKind {
    /** Weight (or bodyweight) × reps, logged by hand. */
    @SerialName("strength") STRENGTH,

    /** A timed hold (yoga, mobility, planks), per side when one-sided. */
    @SerialName("hold") HOLD,

    /** Timed work blocks with rest blocks between them (cardio, HIIT). */
    @SerialName("interval") INTERVAL,
}

/**
 * One exercise in the player's queue.
 * @property key stable within the session (the same move can appear twice).
 * @property holdSec target per side for holds, work length for intervals.
 * @property weighted true when the move takes a load (barbell, dumbbell, kettlebell, cable, machine).
 */
@Serializable
data class PlayerEntry(
    val key: Int,
    val exerciseId: String,
    val kind: WorkKind,
    val sets: Int,
    val repsMin: Int? = null,
    val repsMax: Int? = null,
    val holdSec: Int? = null,
    val perSide: Boolean = false,
    val restSec: Int,
    val weighted: Boolean = false,
    val startWeightKg: Double? = null,
    val startReps: Int? = null,
    val skipped: Boolean = false,
    /** A yoga or mobility hold: the Air breath sound plays while it runs (guided-mode research §1.3). */
    val breathe: Boolean = false,
) {
    val repRange: RepRange? get() = if (repsMin != null && repsMax != null && repsMin in 1..repsMax) RepRange(repsMin, repsMax) else null

    /** Sides per set: two for one-sided holds and intervals, else one. */
    val sides: Int get() = if (perSide && kind != WorkKind.STRENGTH) 2 else 1
}

/** A set logged in the player, before the session is saved. */
@Serializable
data class DraftSet(
    val id: Long,
    val entryKey: Int,
    val exerciseId: String,
    val setIndex: Int,
    val weightKg: Double? = null,
    val reps: Int? = null,
    val holdSec: Int? = null,
    val durationSec: Int? = null,
    val completedAt: Long,
    val source: SetSource = SetSource.MANUAL,
    /** What the camera coach recorded, for a set logged from the camera (saved as its camera result). */
    val camera: CameraSet? = null,
)

/** The weight and reps chosen for an entry's next set. */
@Serializable
data class SetInput(val weightKg: Double? = null, val reps: Int? = null)

/** Where the player is. */
@Serializable
sealed interface Phase {
    /** Waiting for the user: set inputs, or Start for a timed move. */
    @Serializable @SerialName("ready")
    data object Ready : Phase

    /**
     * A hold or work block is being timed. [startedAt] is null while paused; [bankedMs] is time
     * already done before the last pause. [side] is 0 or 1 for one-sided moves.
     */
    @Serializable @SerialName("timing")
    data class Timing(val side: Int, val startedAt: Long?, val bankedMs: Long = 0, val extraMs: Long = 0) : Phase

    /**
     * A rest countdown. [switchSide] marks the short pause between the two sides of one set, after
     * which side 2 starts on its own. [autoStart] starts the next interval block when the rest ends.
     */
    @Serializable @SerialName("rest")
    data class Resting(
        val startedAt: Long,
        val endsAt: Long,
        val switchSide: Boolean = false,
        val autoStart: Boolean = false,
        /** Ms left when the rest was paused; null while it counts down (B9.9). */
        val pausedLeftMs: Long? = null,
    ) : Phase

    /** Every set is done, or the user chose Finish. */
    @Serializable @SerialName("done")
    data object Done : Phase
}

/**
 * What finishes a set in a workout (Settings → Sound & voice → When a set is done; guided-mode critique R1, R4, R5).
 * Rep sets never log by themselves in any mode: a rep set the camera isn't counting waits for Done (owner
 * decision D2, the critic's leaning: the app doesn't write reps it didn't see).
 */
@Serializable(with = SetAdvanceSerializer::class)
enum class SetAdvance(val wire: String) {
    /** Holds and work blocks start by themselves after a lead-in (or the rest's own countdown). */
    AUTO("auto"),

    /** Holds and blocks wait for Done before their lead-in; Done during a rest skips the rest. */
    ASK("ask"),

    /** Today's player: nothing starts by itself. */
    MANUAL("manual"),
    ;

    companion object {
        fun of(wire: String?): SetAdvance = entries.firstOrNull { it.wire == wire } ?: MANUAL
    }
}

/** Unknown values read as [SetAdvance.MANUAL], so a draft from a newer build still opens. */
object SetAdvanceSerializer : kotlinx.serialization.KSerializer<SetAdvance> {
    override val descriptor = kotlinx.serialization.descriptors.PrimitiveSerialDescriptor(
        "app.klabs.kinetry.SetAdvance", kotlinx.serialization.descriptors.PrimitiveKind.STRING,
    )

    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: SetAdvance) = encoder.encodeString(value.wire)

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): SetAdvance = SetAdvance.of(decoder.decodeString())
}

/**
 * The hands-free guide's part of the player state (guided-mode critique R1, R2), null in a Manual workout so
 * its saved state is the same as before. [since], [startAt] and [afterRest] describe the Ready phase only.
 */
@Serializable
data class Guide(
    val advance: SetAdvance,
    /**
     * Nothing starts by itself until the user resumes: set when a draft is restored (process death, the app
     * reopened), when the player goes to the background, and by Pause on the hands-free screen.
     */
    val held: Boolean = false,
    /** When the current Ready phase began; null when unknown. */
    val since: Long? = null,
    /**
     * When the coming set's work starts. A hold or block: its timer starts then (the end of a lead-in). A rep
     * set: the anchor of its tempo count, "3 more", the 2 s early-tap guard and the Ask prompt. Null: waits.
     */
    val startAt: Long? = null,
    /** The Ready phase began at a rest's end: the rest's countdown was the lead-in, and its lines were said. */
    val afterRest: Boolean = false,
) {
    /** True when [startAt] ends a lead-in countdown that the player plans (3-2-1, go). */
    val leadIn: Boolean get() = startAt != null && since != null && !afterRest && startAt - since >= Player.COUNTDOWN_MS

    /** The guide outside Ready: nothing pending. */
    fun cleared(): Guide = if (since == null && startAt == null && !afterRest) this else copy(since = null, startAt = null, afterRest = false)
}

/** Where a session came from, so it can be saved against a plan day. */
@Serializable
data class PlayerSource(
    val title: String,
    val planId: String? = null,
    val planDay: Int? = null,
    /**
     * True when the workout took the "my next workout" moves, so saving it empties that list. Kept with
     * the draft, so a workout resumed after the app closed still clears the list when it is saved.
     */
    val includesNext: Boolean = false,
)

/**
 * Everything the workout player needs to carry on after the app is closed: serializable, and
 * changed only by [Player]'s pure functions, which take the time as an argument.
 */
@Serializable
data class PlayerState(
    val source: PlayerSource,
    val startedAt: Long,
    val entries: List<PlayerEntry>,
    val cursor: Int = 0,
    val phase: Phase = Phase.Ready,
    val sets: List<DraftSet> = emptyList(),
    val inputs: Map<Int, SetInput> = emptyMap(),
    /** Seconds held on side 1 of a one-sided hold, while side 2 is still to come. */
    val firstSideSec: Int? = null,
    val nextId: Long = 1,
    val endedAt: Long? = null,
    /**
     * The session's uid, made once when the workout starts and saved with it, so saving the same
     * workout twice (a double tap, a retry) finds it already there instead of adding it again.
     */
    val uid: String = "",
    /** The hands-free guide (Auto or Ask); null: Manual, today's player. */
    val guide: Guide? = null,
) {
    val current: PlayerEntry? get() = entries.getOrNull(cursor)

    /** How sets finish in this workout. */
    val advance: SetAdvance get() = guide?.advance ?: SetAdvance.MANUAL

    /** When the current Ready phase's work starts (null: waits for the user, or not in Ready). */
    val readyAt: Long? get() = if (phase == Phase.Ready && guide?.held != true) guide?.startAt else null

    fun setsOf(key: Int): List<DraftSet> = sets.filter { it.entryKey == key }.sortedBy { it.setIndex }

    /**
     * The sets logged hands-free ([SetSource.GUIDED]), in the workout's order: by move, then set number (an
     * Undo puts a set back at the end of [sets]; the finish sheet lists them in order: tester note).
     */
    fun guidedSets(): List<DraftSet> {
        val order = entries.withIndex().associate { (i, e) -> e.key to i }
        return sets.filter { it.source == SetSource.GUIDED }.sortedWith(compareBy({ order[it.entryKey] ?: Int.MAX_VALUE }, { it.setIndex }))
    }

    fun doneCount(key: Int): Int = sets.count { it.entryKey == key }

    fun isComplete(e: PlayerEntry): Boolean = doneCount(e.key) >= e.sets

    /** Open = not skipped and with sets still to do. */
    fun isOpen(e: PlayerEntry): Boolean = !e.skipped && !isComplete(e)

    /** The 0-based index of the current entry's next set. */
    val setIndex: Int get() = current?.let { doneCount(it.key) } ?: 0

    /** The weight and reps for the current set: what the user chose, else the last set's, else the plan's. */
    fun input(e: PlayerEntry): SetInput {
        val chosen = inputs[e.key]
        val last = setsOf(e.key).lastOrNull()
        val w = when {
            !e.weighted -> null
            chosen?.weightKg != null -> chosen.weightKg
            last?.weightKg != null -> last.weightKg
            else -> e.startWeightKg
        }
        val r = chosen?.reps ?: last?.reps ?: e.startReps ?: e.repsMin
        return SetInput(w, r)
    }

    val totalSets: Int get() = entries.filter { !it.skipped }.sumOf { maxOf(it.sets, doneCount(it.key)) } +
        entries.filter { it.skipped }.sumOf { doneCount(it.key) }

    val allDone: Boolean get() = entries.none { isOpen(it) }

    fun toJson(): String = Player.json.encodeToString(serializer(), this)
}

/**
 * The workout player's state machine. Every function is pure: it takes a [PlayerState] and the time
 * (epoch ms) and returns the next state, so it can be tested with a fake clock and saved anywhere.
 */
object Player {
    /** The pause between the two sides of a one-sided hold. */
    const val SIDE_SWITCH_SEC = 5

    /** Smallest and largest rest after −15 s / +15 s. */
    const val MAX_REST_SEC = 15 * 60

    internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "type" }

    fun fromJson(text: String): PlayerState? = runCatching { json.decodeFromString(PlayerState.serializer(), text) }.getOrNull()

    /** A second Log set this soon after the last set is a double tap, not a set. */
    const val LOG_DEBOUNCE_MS = 600L

    /**
     * A side switch noticed this late was missed (the app was frozen or closed while it ran out); the
     * player ticks four times a second while it is running, so a seen switch is never this late.
     */
    const val CATCH_UP_GRACE_MS = 2_000L

    /** A hands-free lead-in: the next line, "Get ready", 3-2-1 and go (critique R1; 5 s left too little room for the lines). */
    const val LEAD_IN_MS = 8_000L

    /** The session's first lead-in also has the intro and "Get into position" to say. */
    const val FIRST_LEAD_IN_MS = 12_000L

    /** The 3-2-1 before a lead-in ends. */
    const val COUNTDOWN_MS = 3_000L

    /** A Done this soon after a rep set's start is a stray tap, not a finished set (critique R5). */
    const val EARLY_DONE_MS = 2_000L

    fun start(source: PlayerSource, entries: List<PlayerEntry>, now: Long, uid: String = "", advance: SetAdvance = SetAdvance.MANUAL): PlayerState {
        val s = PlayerState(
            source, now, entries, cursor = 0, phase = if (entries.isEmpty()) Phase.Done else Phase.Ready, uid = uid,
            guide = if (advance == SetAdvance.MANUAL) null else Guide(advance),
        )
        return if (s.phase == Phase.Ready) enterReady(s, now, afterRest = false) else s
    }

    // ---- the hands-free guide (guided-mode critique R1, R2, R5) ----

    /** How long the coming lead-in runs. */
    fun leadInMs(s: PlayerState): Long = if (s.sets.isEmpty()) FIRST_LEAD_IN_MS else LEAD_IN_MS

    /**
     * [s] (already at its new cursor) goes to Ready at [at]: in Auto a hold or block gets a lead-in, in Auto and
     * Ask a rep set gets its count anchor (at once after a rest, else after a lead-in); in Ask a hold or block
     * waits for Done. Held, Manual, or [at] unknown: nothing pending.
     */
    private fun enterReady(s: PlayerState, at: Long?, afterRest: Boolean): PlayerState {
        val g = s.guide ?: return s.copy(phase = Phase.Ready)
        val e = s.current
        val startAt = when {
            g.held || at == null || e == null -> null
            e.kind == WorkKind.STRENGTH -> if (afterRest) at else at + leadInMs(s)
            g.advance == SetAdvance.AUTO -> at + leadInMs(s)
            else -> null
        }
        return s.copy(phase = Phase.Ready, guide = g.copy(since = at, startAt = startAt, afterRest = afterRest && at != null))
    }

    /** True when a hold or block should start the moment its rest ends (Auto, not held). */
    private fun startsAfterRest(s: PlayerState): Boolean {
        val g = s.guide ?: return false
        val e = s.current ?: return false
        return !g.held && g.advance == SetAdvance.AUTO && e.kind != WorkKind.STRENGTH
    }

    /** The phase left Ready: the guide's Ready fields are cleared. */
    private fun leftReady(s: PlayerState): PlayerState =
        if (s.phase != Phase.Ready && s.guide != null) s.copy(guide = s.guide.cleared()) else s

    /**
     * Done, from the hands-free screen's double tap or an earphone button (critique R4, R5):
     * - a rep set logs as planned, marked [SetSource.GUIDED] (not within [EARLY_DONE_MS] of its start);
     * - a hold or block waiting in Ready starts its lead-in (Manual: starts at once);
     * - in Ask, a rest is skipped; in Auto and Manual a Done during a rest is ignored;
     * - while held, the first Done resumes the guide instead.
     * The caller drops a second Done within [LOG_DEBOUNCE_MS].
     */
    fun done(s: PlayerState, now: Long): PlayerState {
        val e = s.current ?: return s
        val g = s.guide
        if (g?.held == true) return resumeGuide(s, now)
        return when (val p = s.phase) {
            is Phase.Resting -> if (!p.switchSide && s.advance == SetAdvance.ASK) skipRest(s, now) else s
            Phase.Ready -> when {
                e.kind == WorkKind.STRENGTH -> {
                    val anchor = s.readyAt
                    if (anchor != null && now < anchor + EARLY_DONE_MS) s
                    else {
                        val input = s.input(e)
                        leftReady(record(s, e, now, weightKg = input.weightKg, reps = input.reps, source = SetSource.GUIDED))
                    }
                }
                g == null -> startTimer(s, now)
                s.readyAt != null -> s
                else -> s.copy(guide = g.copy(since = now, startAt = now + LEAD_IN_MS, afterRest = false))
            }
            else -> s
        }
    }

    /**
     * Long-press on the hands-free screen: pauses or resumes what runs (a hold, block or rest), and in Ready
     * holds the guide (a lead-in or a count stops) or resumes it.
     */
    fun togglePause(s: PlayerState, now: Long): PlayerState = when (val p = s.phase) {
        is Phase.Timing -> if (p.startedAt != null) pauseTimer(s, now) else startTimer(s, now)
        is Phase.Resting -> if (p.pausedLeftMs == null) pauseRest(s, now) else resumeRest(s, now)
        Phase.Ready -> when {
            s.guide == null -> s
            s.guide.held -> resumeGuide(s, now)
            s.readyAt != null -> hold(s)
            // Ask, waiting for Done: Pause has nothing to pause and never starts the hold (code review F6).
            else -> s
        }
        Phase.Done -> s
    }

    /** Stops the guide: nothing starts by itself until [resumeGuide] (a restored draft, the app left, Pause). */
    fun hold(s: PlayerState): PlayerState {
        val g = s.guide ?: return s
        if (g.held) return s
        return s.copy(guide = g.copy(held = true, startAt = null))
    }

    /** Takes the guide up again: in Ready, the coming set starts after a fresh lead-in from [now]. */
    fun resumeGuide(s: PlayerState, now: Long): PlayerState {
        val g = s.guide ?: return s
        val free = g.copy(held = false)
        if (s.phase != Phase.Ready) return s.copy(guide = free)
        return s.copy(guide = free.copy(since = now, startAt = now + LEAD_IN_MS, afterRest = false))
    }

    /** A draft read back after process death or a restart: the guide waits for the user (critique R1, R2). */
    fun restored(s: PlayerState): PlayerState = hold(s)

    /** Settings → When a set is done changed mid-workout: the next phase follows it. */
    fun withAdvance(s: PlayerState, advance: SetAdvance): PlayerState = when {
        advance == s.advance -> s
        advance == SetAdvance.MANUAL -> s.copy(guide = null)
        s.guide == null -> s.copy(guide = Guide(advance, held = true))
        // Auto → Ask during a hold's lead-in: Ask waits for Done, so the pending start goes (code review F8).
        advance == SetAdvance.ASK && s.phase == Phase.Ready && s.current?.kind != WorkKind.STRENGTH ->
            s.copy(guide = s.guide.copy(advance = advance, startAt = null))
        else -> s.copy(guide = s.guide.copy(advance = advance))
    }

    // ---- inputs ----

    fun setWeight(s: PlayerState, kg: Double?): PlayerState {
        val e = s.current ?: return s
        val v = kg?.coerceIn(0.0, 1000.0)
        return s.copy(inputs = s.inputs + (e.key to s.input(e).copy(weightKg = v)))
    }

    fun setReps(s: PlayerState, reps: Int): PlayerState {
        val e = s.current ?: return s
        return s.copy(inputs = s.inputs + (e.key to s.input(e).copy(reps = reps.coerceIn(0, 999))))
    }

    // ---- timing ----

    /** Elapsed ms of the running or paused timer, or 0. */
    fun timerElapsed(s: PlayerState, now: Long): Long {
        val p = s.phase as? Phase.Timing ?: return 0
        return p.bankedMs + (p.startedAt?.let { (now - it).coerceAtLeast(0) } ?: 0)
    }

    /** Ms of rest left, or 0; never more than the rest's own length (a clock set back can't stretch it). */
    fun restRemaining(s: PlayerState, now: Long): Long {
        val p = s.phase as? Phase.Resting ?: return 0
        p.pausedLeftMs?.let { return it.coerceIn(0, p.endsAt - p.startedAt) }
        return minOf(p.endsAt - now, p.endsAt - p.startedAt).coerceAtLeast(0)
    }

    /** The current hold or block's target in ms, including any +15 s added while it runs. */
    /** A hold or block's length when its entry gives none. */
    const val DEFAULT_HOLD_SEC = 30

    fun timerTarget(s: PlayerState): Long {
        val e = s.current ?: return 0
        return (e.holdSec ?: DEFAULT_HOLD_SEC) * 1000L + ((s.phase as? Phase.Timing)?.extraMs ?: 0)
    }

    /** Adds [deltaSec] to the running or paused hold/block (B9.9 "extended"); never below 5 s left. */
    fun extendTimer(s: PlayerState, deltaSec: Int, now: Long): PlayerState {
        val p = s.phase as? Phase.Timing ?: return s
        val e = s.current ?: return s
        val base = (e.holdSec ?: 30) * 1000L
        val floor = (timerElapsed(s, now) + 5_000 - base).coerceAtMost(p.extraMs)
        val extra = (p.extraMs + deltaSec * 1000L).coerceIn(floor, MAX_REST_SEC * 1000L)
        return s.copy(phase = p.copy(extraMs = extra))
    }

    /** Freezes the rest countdown; [resumeRest] continues it from the same time left. */
    fun pauseRest(s: PlayerState, now: Long): PlayerState {
        val p = s.phase as? Phase.Resting ?: return s
        if (p.pausedLeftMs != null) return s
        return s.copy(phase = p.copy(pausedLeftMs = restRemaining(s, now)))
    }

    fun resumeRest(s: PlayerState, now: Long): PlayerState {
        val p = s.phase as? Phase.Resting ?: return s
        val left = p.pausedLeftMs ?: return s
        val shift = now + left - p.endsAt
        return s.copy(phase = p.copy(startedAt = p.startedAt + shift, endsAt = p.endsAt + shift, pausedLeftMs = null))
    }

    fun startTimer(s: PlayerState, now: Long): PlayerState {
        val e = s.current ?: return s
        if (e.kind == WorkKind.STRENGTH) return s
        return when (val p = s.phase) {
            Phase.Ready -> leftReady(s.copy(phase = Phase.Timing(side = 0, startedAt = now), guide = s.guide?.copy(held = false)))
            is Phase.Timing -> if (p.startedAt == null) s.copy(phase = p.copy(startedAt = now), guide = s.guide?.copy(held = false)) else s
            else -> s
        }
    }

    fun pauseTimer(s: PlayerState, now: Long): PlayerState {
        val p = s.phase as? Phase.Timing ?: return s
        val start = p.startedAt ?: return s
        return s.copy(phase = p.copy(startedAt = null, bankedMs = p.bankedMs + (now - start).coerceAtLeast(0)))
    }

    /**
     * Logs the current set. Strength: the chosen weight and reps. Holds and intervals: the time done so far
     * (or the full target when the timer never ran), finishing the side when a one-sided move has two.
     */
    fun logSet(s: PlayerState, now: Long, debounceMs: Long = 0): PlayerState {
        val e = s.current ?: return s
        if (s.phase is Phase.Done || s.phase is Phase.Resting) return s
        // A second tap right after a set (no rest to absorb it, or a hold that just logged itself).
        val last = s.sets.maxOfOrNull { it.completedAt }
        if (debounceMs > 0 && last != null && now - last in 0 until debounceMs) return s
        // A tap on Log set is the user at the screen: the guide is theirs again.
        val st = if (s.guide?.held == true) s.copy(guide = s.guide.copy(held = false)) else s
        return leftReady(logSetNow(st, e, now))
    }

    private fun logSetNow(s: PlayerState, e: PlayerEntry, now: Long): PlayerState {
        return when (e.kind) {
            WorkKind.STRENGTH -> {
                val input = s.input(e)
                record(s, e, now, weightKg = input.weightKg, reps = input.reps)
            }
            WorkKind.HOLD, WorkKind.INTERVAL -> {
                val p = s.phase as? Phase.Timing
                val target = timerTarget(s)
                val elapsed = if (p == null) target else timerElapsed(s, now)
                completeSide(s, e, side = p?.side ?: if (s.firstSideSec != null) 1 else 0, sec = (elapsed / 1000).toInt(), at = now)
            }
        }
    }

    /**
     * Logs the current move's next set from the camera coach: reps (with the chosen weight) for a
     * strength move, the good-form time for a hold, reps and active time for an interval. The camera
     * timed both sides of a one-sided hold itself, so the set is logged whole. Ignored when [set] holds
     * no work or the workout is done. A rest or timer in progress is replaced by the rest after this set.
     */
    fun logCameraSet(s: PlayerState, now: Long, set: CameraSet): PlayerState {
        val e = s.current ?: return s
        if (s.phase is Phase.Done || !CameraLog.hasWork(set)) return s
        // The user just finished a set at the phone (the coach's own screen held the guide): like Log set,
        // the guide is theirs again (tester B1).
        val clean = s.copy(firstSideSec = null, guide = s.guide?.let { if (it.held) it.copy(held = false) else it })
        return leftReady(when (e.kind) {
            WorkKind.STRENGTH -> record(clean, e, now, weightKg = if (e.weighted) s.input(e).weightKg else null, reps = set.reps, camera = set)
            WorkKind.HOLD -> record(clean, e, now, holdSec = set.holdSec ?: set.activeSec, camera = set)
            WorkKind.INTERVAL -> record(
                clean, e, now, reps = set.reps.takeIf { set.holdSec == null }, durationSec = set.holdSec ?: set.activeSec, camera = set,
            )
        })
    }

    /** Camera results of the sets in [s], placed as [toSession] places their sets, for session [uid]. */
    fun cameraResults(s: PlayerState, uid: String): List<CameraResultData> {
        val order = s.entries.map { it.key }.filter { k -> s.sets.any { it.entryKey == k } }
        return order.flatMapIndexed { o, k ->
            s.setsOf(k).mapNotNull { d -> d.camera?.let { CameraLog.result(uid, o, d.setIndex, d.exerciseId, it) } }
        }
    }

    private fun completeSide(s: PlayerState, e: PlayerEntry, side: Int, sec: Int, at: Long): PlayerState {
        if (e.sides == 2 && side == 0) {
            return s.copy(
                firstSideSec = sec,
                phase = Phase.Resting(at, at + SIDE_SWITCH_SEC * 1000L, switchSide = true, autoStart = true),
            )
        }
        val held = s.firstSideSec?.let { minOf(it, sec) } ?: sec
        return if (e.kind == WorkKind.HOLD) {
            record(s.copy(firstSideSec = null), e, at, holdSec = held)
        } else {
            record(s.copy(firstSideSec = null), e, at, durationSec = (s.firstSideSec ?: 0) + sec)
        }
    }

    private fun record(
        s: PlayerState, e: PlayerEntry, at: Long,
        weightKg: Double? = null, reps: Int? = null, holdSec: Int? = null, durationSec: Int? = null,
        camera: CameraSet? = null,
        source: SetSource = if (camera != null) SetSource.CAMERA else SetSource.MANUAL,
    ): PlayerState {
        val set = DraftSet(
            s.nextId, e.key, e.exerciseId, s.doneCount(e.key), weightKg, reps, holdSec, durationSec, at,
            source = source, camera = camera,
        )
        val logged = s.copy(sets = s.sets + set, nextId = s.nextId + 1)
        return advanceAfterSet(logged, e, at)
    }

    /** After a set: rest, then the next set of this move or the next open move; Done when nothing is left. */
    private fun advanceAfterSet(s: PlayerState, e: PlayerEntry, at: Long): PlayerState {
        val nextCursor = if (s.isComplete(e)) nextOpen(s, s.cursor) else s.cursor
        if (nextCursor == null) return s.copy(phase = Phase.Done, endedAt = at)
        val rest = e.restSec
        val nextEntry = s.entries[nextCursor]
        return if (rest > 0) {
            s.copy(
                cursor = nextCursor,
                phase = Phase.Resting(at, at + rest * 1000L, autoStart = nextEntry.kind == WorkKind.INTERVAL),
            )
        } else {
            enterReady(s.copy(cursor = nextCursor), at, afterRest = false)
        }
    }

    /** The first open entry after [from], wrapping round to earlier ones; null when none is open. */
    private fun nextOpen(s: PlayerState, from: Int): Int? {
        val n = s.entries.size
        for (i in 1..n) {
            val idx = (from + i) % n
            if (s.isOpen(s.entries[idx])) return idx
        }
        return null
    }

    // ---- rest ----

    fun adjustRest(s: PlayerState, deltaSec: Int, now: Long): PlayerState {
        val p = s.phase as? Phase.Resting ?: return s
        p.pausedLeftMs?.let { left ->
            val l = (left + deltaSec * 1000L).coerceAtMost(MAX_REST_SEC * 1000L)
            if (l <= 0) return endRestEarly(s, p, now)
            return s.copy(phase = p.copy(pausedLeftMs = l, endsAt = p.endsAt + (l - left)))
        }
        val ends = (p.endsAt + deltaSec * 1000L).coerceAtMost(now + MAX_REST_SEC * 1000L)
        if (ends <= now) return endRestEarly(s, p, now)
        return s.copy(phase = p.copy(endsAt = ends))
    }

    fun skipRest(s: PlayerState, now: Long): PlayerState {
        val p = s.phase as? Phase.Resting ?: return s
        return endRestEarly(s, p, now)
    }

    /**
     * The user ended a rest early (Skip, or −15 s to zero): no 3-2-1 was heard, so in Auto a hold or block
     * gets a full lead-in instead of starting at once (tester B3, design rule 9).
     */
    private fun endRestEarly(s: PlayerState, p: Phase.Resting, at: Long): PlayerState =
        if (!p.switchSide && startsAfterRest(s)) enterReady(s, at, afterRest = false) else endRest(s, p, at)

    private fun endRest(s: PlayerState, p: Phase.Resting, at: Long): PlayerState =
        when {
            p.switchSide -> s.copy(phase = Phase.Timing(side = 1, startedAt = at))
            p.autoStart && s.current?.kind == WorkKind.INTERVAL -> s.copy(phase = Phase.Timing(side = 0, startedAt = at))
            // Hands-free (Auto): the rest's own 3-2-1 was the hold's lead-in.
            startsAfterRest(s) -> s.copy(phase = Phase.Timing(side = 0, startedAt = at))
            else -> enterReady(s, at, afterRest = true)
        }

    /**
     * Moves time forward: a rest that has run out ends, and a hold or block that has reached its target
     * is logged. Catches up through several steps after the app was in the background.
     */
    fun tick(s: PlayerState, now: Long): PlayerState {
        var st = s
        repeat(256) {
            val next = step(st, now)
            if (next == st) return st
            st = next
        }
        return st
    }

    private fun step(s: PlayerState, now: Long): PlayerState {
        return when (val p = s.phase) {
            // The clock went back (set by hand, or restored after a time change): restart from now, keeping the length.
            is Phase.Resting -> when {
                p.pausedLeftMs != null -> s
                now < p.startedAt -> s.copy(phase = p.copy(startedAt = now, endsAt = now + (p.endsAt - p.startedAt)))
                // Catch-up after the app was frozen or closed: side 1 ran to its target, but nobody saw the
                // switch, so side 2 waits at 0:00 for Start instead of being logged as held (M13).
                now >= p.endsAt && p.switchSide && s.current?.kind == WorkKind.HOLD && now - p.endsAt > CATCH_UP_GRACE_MS ->
                    s.copy(phase = Phase.Timing(side = 1, startedAt = null))
                now >= p.endsAt -> endRest(s, p, p.endsAt)
                else -> s
            }
            is Phase.Timing -> {
                val e = s.current ?: return s
                val start = p.startedAt ?: return s
                if (now < start) return s.copy(phase = p.copy(startedAt = now))
                val target = (e.holdSec ?: 30) * 1000L + p.extraMs
                val doneAt = start + (target - p.bankedMs)
                if (now >= doneAt) completeSide(s, e, p.side, (target / 1000).toInt(), doneAt) else s
            }
            // A hands-free lead-in ran out: the hold or block starts at its end, on the clock.
            Phase.Ready -> {
                val at = s.readyAt ?: return s
                val e = s.current ?: return s
                if (e.kind == WorkKind.STRENGTH || now < at) s
                else leftReady(s.copy(phase = Phase.Timing(side = 0, startedAt = at)))
            }
            else -> s
        }
    }

    // ---- the queue ----

    /** Leaves the current move (logged sets stay) and goes to the next open one. */
    fun skipExercise(s: PlayerState, now: Long): PlayerState {
        val e = s.current ?: return s
        val marked = s.copy(entries = s.entries.map { if (it.key == e.key) it.copy(skipped = true) else it }, firstSideSec = null)
        val next = nextOpen(marked, marked.cursor)
        return if (next == null) leftReady(marked.copy(phase = Phase.Done, endedAt = now)) else enterReady(marked.copy(cursor = next), now, afterRest = false)
    }

    /** Goes to entry [index] (a skipped one is taken up again). Any rest or timer stops. */
    fun jumpTo(s: PlayerState, index: Int): PlayerState {
        if (index !in s.entries.indices) return s
        val entries = s.entries.mapIndexed { i, e -> if (i == index) e.copy(skipped = false) else e }
        return enterReady(s.copy(entries = entries, cursor = index, firstSideSec = null, endedAt = null), null, afterRest = false)
    }

    /** Moves an entry; the current one stays current. */
    fun move(s: PlayerState, from: Int, to: Int): PlayerState {
        if (from !in s.entries.indices || to !in s.entries.indices || from == to) return s
        val currentKey = s.current?.key
        val list = s.entries.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)
        return s.copy(entries = list, cursor = list.indexOfFirst { it.key == currentKey }.coerceAtLeast(0))
    }

    /** One more set of entry [key] (the current one by default). */
    fun addSet(s: PlayerState, key: Int? = s.current?.key): PlayerState {
        val k = key ?: return s
        val entries = s.entries.map { if (it.key == k) it.copy(sets = it.sets + 1, skipped = false) else it }
        val idx = entries.indexOfFirst { it.key == k }
        val reopened = s.phase is Phase.Done && idx >= 0
        return s.copy(
            entries = entries,
            cursor = if (reopened) idx else s.cursor,
            phase = if (reopened) Phase.Ready else s.phase,
            endedAt = if (reopened) null else s.endedAt,
            guide = if (reopened) s.guide?.cleared() else s.guide,
        )
    }

    // ---- editing logged sets ----

    fun editSet(s: PlayerState, id: Long, weightKg: Double?, reps: Int?, holdSec: Int?, durationSec: Int?): PlayerState =
        s.copy(sets = s.sets.map { if (it.id == id) it.copy(weightKg = weightKg, reps = reps, holdSec = holdSec, durationSec = durationSec) else it })

    /** Deletes a set; later sets of the same move close the gap. */
    fun deleteSet(s: PlayerState, id: Long): PlayerState {
        val gone = s.sets.firstOrNull { it.id == id } ?: return s
        val rest = s.sets.filter { it.id != id }.map {
            if (it.entryKey == gone.entryKey && it.setIndex > gone.setIndex) it.copy(setIndex = it.setIndex - 1) else it
        }
        return reopenIfNeeded(s.copy(sets = rest), gone.entryKey)
    }

    /** Puts a deleted set back (undo), in its old place. */
    fun restoreSet(s: PlayerState, set: DraftSet): PlayerState {
        if (s.sets.any { it.id == set.id }) return s
        val shifted = s.sets.map {
            if (it.entryKey == set.entryKey && it.setIndex >= set.setIndex) it.copy(setIndex = it.setIndex + 1) else it
        }
        val restored = s.copy(sets = shifted + set)
        // A restored set may complete the current move again; move on only if the user is not mid-timer.
        val e = restored.entries.firstOrNull { it.key == set.entryKey } ?: return restored
        if (restored.current?.key == e.key && restored.isComplete(e) && restored.phase == Phase.Ready) {
            val next = nextOpen(restored, restored.cursor)
            return if (next == null) restored else restored.copy(cursor = next)
        }
        return restored
    }

    private fun reopenIfNeeded(s: PlayerState, key: Int): PlayerState {
        if (s.phase !is Phase.Done) return s
        val idx = s.entries.indexOfFirst { it.key == key && s.isOpen(it) }
        return if (idx >= 0) s.copy(cursor = idx, phase = Phase.Ready, endedAt = null, guide = s.guide?.cleared()) else s
    }

    /** Ends the session now, whatever is left. */
    fun finish(s: PlayerState, now: Long): PlayerState =
        if (s.phase is Phase.Done && s.endedAt != null) s else leftReady(s.copy(phase = Phase.Done, endedAt = now, firstSideSec = null))

    /** Back to the player from the finish summary (Done that was chosen, not reached). */
    fun resume(s: PlayerState): PlayerState {
        if (s.phase !is Phase.Done) return s
        val idx = if (s.current?.let { s.isOpen(it) } == true) s.cursor else s.entries.indexOfFirst { s.isOpen(it) }
        return if (idx < 0) s else s.copy(cursor = idx, phase = Phase.Ready, endedAt = null, guide = s.guide?.cleared())
    }

    /** The session to save: sets ordered by the final queue, empty moves dropped. */
    fun toSession(s: PlayerState, uid: String, feel: Int? = null, now: Long): LogSession {
        val order = s.entries.map { it.key }.filter { k -> s.sets.any { it.entryKey == k } }
        val sets = order.flatMapIndexed { o, k ->
            s.setsOf(k).map { d ->
                LogSet(
                    exerciseId = d.exerciseId, order = o, setIndex = d.setIndex, weightKg = d.weightKg, reps = d.reps,
                    holdSec = d.holdSec, durationSec = d.durationSec, completedAt = d.completedAt, source = d.source,
                )
            }
        }
        return LogSession(
            uid = uid, startedAt = s.startedAt, endedAt = s.endedAt ?: now,
            planId = s.source.planId, planDay = s.source.planDay, title = s.source.title, feel = feel, sets = sets,
        )
    }
}

/** Builds the player's queue from plan items and the user's history. */
object PlayerEntries {
    private val loaded = setOf(Equipment.BARBELL, Equipment.DUMBBELL, Equipment.KETTLEBELL, Equipment.CABLE, Equipment.MACHINE)

    fun kindOf(item: ProgramItem, e: Exercise): WorkKind = when {
        item.reps != null -> WorkKind.STRENGTH
        item.holdSec != null && (e.discipline == Discipline.CARDIO || e.measure == Measure.REPS) -> WorkKind.INTERVAL
        item.holdSec != null -> WorkKind.HOLD
        else -> WorkKind.STRENGTH
    }

    fun isWeighted(e: Exercise): Boolean = e.equipment.any { it in loaded }

    /** A first load for a weighted move with no history: an empty Olympic bar, else a light dumbbell. */
    fun firstWeightKg(e: Exercise, unit: WeightUnit, increment: Double): Double {
        val v = when {
            Equipment.BARBELL in e.equipment -> if (unit == WeightUnit.KG) 20.0 else 45.0
            else -> if (unit == WeightUnit.KG) 10.0 else 20.0
        }
        return Units.toKg(Plates.round(v, increment.takeIf { it > 0 } ?: unit.progressionStep), unit)
    }

    /** What a single move gets when it isn't from a plan: 3 × 8–12, or its own hold. */
    fun defaultItem(e: Exercise, defaultRestSec: Int): ProgramItem = when {
        e.measure == Measure.REPS -> ProgramItem(e.id, sets = 3, reps = "8-12", restSec = defaultRestSec)
        e.discipline == Discipline.CARDIO -> ProgramItem(e.id, sets = 1, holdSec = e.defaultHoldSec ?: 300, perSide = e.sides, restSec = 0)
        e.discipline == Discipline.STRENGTH -> ProgramItem(e.id, sets = 3, holdSec = e.defaultHoldSec ?: 30, perSide = e.sides, restSec = 45)
        else -> ProgramItem(e.id, sets = 1, holdSec = e.defaultHoldSec ?: 30, perSide = e.sides, restSec = 0)
    }

    /**
     * Entries for [items]. [lastSets] gives the sets of each move from its last session (for the next
     * load by double progression and the starting reps); weights come out in kg, on the user's
     * [increment] in [unit].
     */
    fun build(
        items: List<Pair<ProgramItem, Exercise>>,
        lastSets: (String) -> List<SetResult>,
        unit: WeightUnit,
        increment: Double,
    ): List<PlayerEntry> = items.mapIndexed { i, (item, e) ->
        val kind = kindOf(item, e)
        val weighted = kind == WorkKind.STRENGTH && isWeighted(e)
        val last = lastSets(e.id)
        val range = item.repRange
        var startWeight: Double? = null
        var startReps: Int? = range?.min
        var hold = item.holdSec
        if (kind == WorkKind.STRENGTH && range != null) {
            if (last.isNotEmpty()) {
                val sug = Progression.forItem(item, last, unit, increment)
                startWeight = if (weighted) sug.weightKg ?: last.mapNotNull { it.weightKg }.maxOrNull() else null
                startReps = when (sug.kind) {
                    ProgressionKind.ADD_WEIGHT -> range.min
                    ProgressionKind.ADD_REPS -> sug.reps?.min ?: range.min
                    else -> ((last.first().reps ?: range.min) + 1).coerceIn(range.min, range.max)
                }
            }
            if (weighted && startWeight == null) startWeight = firstWeightKg(e, unit, increment)
        } else if (kind == WorkKind.HOLD && item.holdSec != null && last.isNotEmpty()) {
            hold = Progression.forItem(item, last, unit, increment).holdSec ?: item.holdSec
        }
        PlayerEntry(
            key = i + 1,
            exerciseId = e.id,
            kind = kind,
            sets = item.sets.coerceAtLeast(1),
            repsMin = range?.min,
            repsMax = range?.max,
            holdSec = hold,
            perSide = item.perSide || e.sides,
            restSec = item.restSec.coerceAtLeast(0),
            weighted = weighted,
            startWeightKg = startWeight,
            startReps = startReps,
            breathe = kind == WorkKind.HOLD && (e.discipline == Discipline.YOGA || e.discipline == Discipline.MOBILITY),
        )
    }
}
