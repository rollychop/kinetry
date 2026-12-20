package app.klabs.kinetry.core.coach

/**
 * Result of one [CueArbiter.update].
 * @property cue the cue to show now (null only before the first update).
 * @property spoken set on the frame a cue first shows and should be spoken (same text); null otherwise.
 */
data class CueOutput(val cue: Cue?, val spoken: Cue?)

/**
 * Picks the single cue to show.
 *
 * - Priority: safety > depth > tempo > alignment ([CuePriority]).
 * - A live fault must be reported continuously for [persistMs] before it can show.
 *   One-shot cues (from a finished rep) can show at once and stay eligible for [oneShotTtlMs].
 * - A shown fault cue stays at least [minShowMs], even if a higher-priority one appears.
 *   "Looks good" gives way as soon as a fault is eligible.
 * - With no eligible fault, "Looks good" ([CueKey.LOOKS_GOOD]) shows.
 * - [CueOutput.spoken] fires when a new cue shows, except "Looks good" at the very start, and a
 *   cue isn't spoken again within [voiceRepeatMs].
 */
class CueArbiter(
    private val persistMs: Long = 400,
    private val minShowMs: Long = 1500,
    private val voiceRepeatMs: Long = 4000,
    private val oneShotTtlMs: Long = 3000,
) {
    private val firstSeen = LinkedHashMap<String, Pair<Cue, Long>>()
    private val oneShots = LinkedHashMap<String, Pair<Cue, Long>>()
    private val lastSpoken = HashMap<String, Long>()

    /** The cue showing now. */
    var current: Cue? = null
        private set
    private var shownAt = 0L

    /** How many times each cue key was shown (for the session summary). */
    val shownCounts: Map<String, Int> get() = counts
    private val counts = LinkedHashMap<String, Int>()

    /**
     * @param faults cues for faults present on this frame (continuous).
     * @param oneShots cues raised once, e.g. "Go a bit lower" after a shallow rep.
     */
    fun update(timestampMs: Long, faults: Collection<Cue>, oneShots: Collection<Cue> = emptyList()): CueOutput {
        val keys = faults.map { it.key }.toSet()
        firstSeen.keys.retainAll(keys)
        for (f in faults) firstSeen.getOrPut(f.key) { f to timestampMs }
        for (o in oneShots) this.oneShots[o.key] = o to timestampMs
        this.oneShots.values.removeAll { timestampMs - it.second > oneShotTtlMs }

        val cur = current
        if (cur != null && cur.key != CueKey.LOOKS_GOOD.key && timestampMs - shownAt < minShowMs) return CueOutput(cur, null)

        val eligible = buildList {
            firstSeen.values.filter { timestampMs - it.second >= persistMs }.forEach { add(it.first to it.second) }
            this@CueArbiter.oneShots.values.forEach { add(it.first to it.second) }
        }
        val best = eligible.minWithOrNull(compareBy<Pair<Cue, Long>>({ it.first.priority.ordinal }, { it.second }))?.first
        val keepCurrent = cur != null && best != null && eligible.any { it.first.key == cur.key } &&
            cur.priority.ordinal <= best.priority.ordinal
        val next = when {
            keepCurrent -> cur!!
            best != null -> best
            else -> CueKey.LOOKS_GOOD.cue
        }
        if (next.key == cur?.key) return CueOutput(cur, null)

        current = next
        shownAt = timestampMs
        this.oneShots.remove(next.key)
        counts[next.key] = (counts[next.key] ?: 0) + 1
        val isStartGood = cur == null && next.key == CueKey.LOOKS_GOOD.key
        val recently = lastSpoken[next.key]?.let { timestampMs - it < voiceRepeatMs } ?: false
        val speak = !isStartGood && !recently
        if (speak) lastSpoken[next.key] = timestampMs
        return CueOutput(next, if (speak) next else null)
    }

    /** Starts over. */
    fun reset() {
        firstSeen.clear(); oneShots.clear(); lastSpoken.clear(); counts.clear(); current = null; shownAt = 0
    }
}
