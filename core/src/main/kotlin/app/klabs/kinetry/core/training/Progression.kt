package app.klabs.kinetry.core.training

import app.klabs.kinetry.core.content.ProgramItem
import app.klabs.kinetry.core.content.RepRange

/** One set as performed. Weight in kg. */
data class SetResult(val weightKg: Double? = null, val reps: Int? = null, val holdSec: Int? = null)

/** What to change next time. */
enum class ProgressionKind {
    /** Keep everything the same and aim for more reps. */
    SAME,

    /** Add one load increment (by default +2.5 kg / +5 lb) and restart at the bottom of the range. */
    ADD_WEIGHT,

    /** Bodyweight: add reps or move to a harder variation. */
    ADD_REPS,

    /** Holds: add time. */
    ADD_TIME,
}

/**
 * A suggestion for the next session.
 * @property weightKg the suggested load in kg (already rounded to the user's unit step), or null for bodyweight.
 * @property reps target reps, or null for holds.
 */
data class Suggestion(
    val kind: ProgressionKind,
    val weightKg: Double?,
    val reps: RepRange?,
    val holdSec: Int?,
)

/**
 * Double progression (the rule the built-in plans describe): keep the load until every planned set
 * reaches the top of the rep range, then add one increment (the user's plate increment, by default
 * 2.5 kg or 5 lb) and start again at the bottom.
 */
object Progression {
    /** Seconds added to a hold once every set reaches its target. */
    const val HOLD_STEP_SEC = 5

    /** Reps added to a bodyweight range once every set reaches its top. */
    const val BODYWEIGHT_REP_STEP = 2

    /**
     * @param range target reps.
     * @param sets the sets done last time.
     * @param plannedSets sets the plan asks for; fewer done means no change.
     * @param unit the user's unit.
     * @param increment the smallest load step in [unit] (the user's plate increment); defaults to
     *   [WeightUnit.progressionStep]. The suggestion is a multiple of it, at most one increment above
     *   the heaviest working set: every set reached the top of the range, so the heaviest load was
     *   beaten too, and doing better never suggests less than a miss would keep.
     */
    fun doubleProgression(
        range: RepRange,
        sets: List<SetResult>,
        plannedSets: Int,
        unit: WeightUnit,
        increment: Double = unit.progressionStep,
    ): Suggestion {
        val weights = sets.mapNotNull { it.weightKg }
        val allTop = sets.size >= plannedSets && sets.isNotEmpty() && sets.all { (it.reps ?: 0) >= range.max }
        if (!allTop) return Suggestion(ProgressionKind.SAME, weights.maxOrNull(), range, null)
        if (weights.isEmpty()) {
            val next = RepRange(range.min + BODYWEIGHT_REP_STEP, range.max + BODYWEIGHT_REP_STEP)
            return Suggestion(ProgressionKind.ADD_REPS, null, next, null)
        }
        val step = if (increment > 0.0 && increment.isFinite()) increment else unit.progressionStep
        // Progress from the heaviest working set, read in the user's unit (to 0.001 to undo kg↔lb noise).
        val base = Plates.round(Units.fromKg(weights.max(), unit), 0.001)
        val next = Plates.roundDown(base + step, step).let { if (it <= base + 1e-9) base + step else it }
        return Suggestion(ProgressionKind.ADD_WEIGHT, Units.toKg(next, unit), RepRange(range.min, range.max), null)
    }

    /** Holds: when every set reached [targetSec], add [HOLD_STEP_SEC] (capped at [maxSec] if given). */
    fun hold(targetSec: Int, sets: List<SetResult>, plannedSets: Int, maxSec: Int? = null): Suggestion {
        val allHit = sets.size >= plannedSets && sets.isNotEmpty() && sets.all { (it.holdSec ?: 0) >= targetSec }
        if (!allHit) return Suggestion(ProgressionKind.SAME, null, null, targetSec)
        val next = (targetSec + HOLD_STEP_SEC).let { if (maxSec != null) minOf(it, maxSec) else it }
        return Suggestion(if (next > targetSec) ProgressionKind.ADD_TIME else ProgressionKind.SAME, null, null, next)
    }

    /** Suggestion for a plan item from last time's sets; [increment] as in [doubleProgression]. */
    fun forItem(item: ProgramItem, sets: List<SetResult>, unit: WeightUnit, increment: Double = unit.progressionStep): Suggestion {
        val range = item.repRange
        if (range != null) return doubleProgression(range, sets, item.sets, unit, increment)
        val target = sets.mapNotNull { it.holdSec }.minOrNull()?.coerceAtLeast(item.holdSec ?: 0) ?: (item.holdSec ?: 0)
        return hold(target, sets, item.sets, item.holdSecMax)
    }
}
