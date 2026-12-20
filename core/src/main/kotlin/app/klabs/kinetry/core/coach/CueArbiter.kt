package app.klabs.kinetry.core.coach

/**
 * Result of one [CueArbiter.update].
 * @property cue the cue to show now, or null when there is nothing to show (before the first
 *   update, while a fault is waiting out its persistence after "Looks good", or while not tracking).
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
 * - "Looks good" ([CueKey.LOOKS_GOOD]) shows only when no fault is present at all and the coach is
 *   tracking. While a new fault waits out its persistence, the previous fault cue stays (or nothing
 *   shows, if "Looks good" was showing).
 * - [CueOutput.spoken] fires when a new fault cue shows, unless the same cue was spoken within
 *   [voiceRepeatMs]. "Looks good" is spoken only when it replaces a fault cue (the user corrected
 *   it), and at most once per [looksGoodRepeatMs]; never at the start.
 * - Frames with `tracking = false` (joints hidden, bad framing, out of the start posture) hold the
 *   fault state for up to [holdMs], then forget it, so persistence starts again when tracking returns.
 *
 * Not thread-safe; call from one thread.
 */
class CueArbiter(
    private val persistMs: Long = 400,
    private val minShowMs: Long = 1500,
    private val voiceRepeatMs: Long = 4000,
    private val oneShotTtlMs: Long = 3000,
    private val looksGoodRepeatMs: Long = 8000,
    private val holdMs: Long = 500,
) {
    private class Slot(var cue: Cue, var since: Long, var mark: Boolean = true)

    private val present = ArrayList<Slot>(8)
    private val shots = ArrayList<Slot>(4)
    private val lastSpoken = HashMap<String, Long>()
    private var untrackedSince = NONE

    /** The cue showing now. */
    var current: Cue? = null
        private set
    private var shownAt = 0L

    /** How many times each cue key was shown (a snapshot copy, for the session summary). */
    val shownCounts: Map<String, Int> get() = LinkedHashMap(counts)
    private val counts = LinkedHashMap<String, Int>()

    /**
     * @param faults cues for faults present on this frame (continuous).
     * @param oneShots cues raised once, e.g. "Go a bit lower" after a shallow rep.
     * @param tracking false when the frame can't be judged (see the class notes); [faults] are ignored.
     */
    fun update(timestampMs: Long, faults: Collection<Cue>, oneShots: Collection<Cue> = emptyList(), tracking: Boolean = true): CueOutput {
        val t = timestampMs
        if (tracking) {
            untrackedSince = NONE
            for (s in present) s.mark = false
            for (f in faults) {
                val s = find(present, f.key)
                if (s == null) present.add(Slot(f, t)) else { s.mark = true; s.cue = f }
            }
            var i = present.size - 1
            while (i >= 0) { if (!present[i].mark) present.removeAt(i); i-- }
        } else {
            if (untrackedSince == NONE) untrackedSince = t
        }
        val untrackedLong = !tracking && t - untrackedSince > holdMs
        if (untrackedLong) present.clear()
        for (o in oneShots) {
            val s = find(shots, o.key)
            if (s == null) shots.add(Slot(o, t)) else { s.cue = o; s.since = t }
        }
        var j = shots.size - 1
        while (j >= 0) { if (t - shots[j].since > oneShotTtlMs) shots.removeAt(j); j-- }

        val cur = current
        val curIsGood = cur != null && cur.key == CueKey.LOOKS_GOOD.key
        if (cur != null && !curIsGood && t - shownAt < minShowMs && t >= shownAt) return CueOutput(cur, null)
        if (!tracking) {
            if (curIsGood || untrackedLong) current = null
            return CueOutput(current, null)
        }

        var best: Slot? = null
        var curEligible = false
        for (s in present) {
            if (t - s.since < persistMs) continue
            if (cur != null && s.cue.key == cur.key) curEligible = true
            if (best == null || better(s, best)) best = s
        }
        for (s in shots) {
            if (cur != null && s.cue.key == cur.key) curEligible = true
            if (best == null || better(s, best)) best = s
        }
        val next: Cue = when {
            best != null && curEligible && cur!!.priority.ordinal <= best.cue.priority.ordinal -> cur
            best != null -> best.cue
            present.isNotEmpty() -> {
                // A fault is waiting out its persistence: keep the last fault cue, never "Looks good".
                if (curIsGood) current = null
                return CueOutput(current, null)
            }
            else -> CueKey.LOOKS_GOOD.cue
        }
        if (next.key == cur?.key) return CueOutput(cur, null)

        current = next
        shownAt = t
        removeKey(shots, next.key)
        counts[next.key] = (counts[next.key] ?: 0) + 1
        val good = next.key == CueKey.LOOKS_GOOD.key
        val last = lastSpoken[next.key]
        val speak = if (good) {
            cur != null && last.let { it == null || t - it >= looksGoodRepeatMs }
        } else {
            last == null || t - last >= voiceRepeatMs || t < last
        }
        if (speak) lastSpoken[next.key] = t
        return CueOutput(next, if (speak) next else null)
    }

    private fun better(a: Slot, b: Slot): Boolean {
        val pa = a.cue.priority.ordinal
        val pb = b.cue.priority.ordinal
        return pa < pb || (pa == pb && a.since < b.since)
    }

    private fun find(list: List<Slot>, key: String): Slot? {
        for (s in list) if (s.cue.key == key) return s
        return null
    }

    private fun removeKey(list: MutableList<Slot>, key: String) {
        var i = list.size - 1
        while (i >= 0) { if (list[i].cue.key == key) list.removeAt(i); i-- }
    }

    /** Starts over. */
    fun reset() {
        present.clear(); shots.clear(); lastSpoken.clear(); counts.clear(); current = null; shownAt = 0
        untrackedSince = NONE
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
    }
}
