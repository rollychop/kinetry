package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind

/**
 * The workout player's cues, from its state and the clock. [plan] lays out what will be heard while a
 * rest, hold or block runs (the 3-2-1, the sound of what comes next at the exact time it comes, the
 * halfway bell and breath tones); [transition] names the sound of a change that just happened. Both give a
 * change the same id, so the planned sound and the state change that follows it play once.
 */
object PlayerCuePlan {
    /** Countdown ticks before a rest, hold or block ends. */
    const val COUNTDOWN = 3

    /** Holds at least this long get the halfway bell (not in Minimal). */
    const val HALFWAY_MIN_MS = 30_000L

    /** The breath cycle the guide draws: 4 s in, 6 s out. */
    const val BREATH_CYCLE_MS = 10_000L
    const val INHALE_MS = 4_000L

    /** A breath tone keeps this far from any other fixed-time cue. */
    const val BREATH_CLEAR_MS = 700L

    /**
     * The breath cycle (tones and the guide's dot) starts this long after the hold's timer starts: once go
     * has rung and cleared, so the first breath heard is an inhale, not an exhale (critique M-S #3).
     */
    val BREATH_START_MS: Long = CueSound.GO.durationMs + BREATH_CLEAR_MS

    /** Where the breath guide is in its 4 s in, 6 s out cycle, [timerMs] into the hold (0 until it starts). */
    fun breathPhaseMs(timerMs: Long): Long = (timerMs - BREATH_START_MS).coerceAtLeast(0) % BREATH_CYCLE_MS

    /** A re-plan keeps cues this far in the past, so one due right now isn't lost. */
    private const val KEEP_PAST_MS = CueScheduler.LATE_P0_MS

    /** What the change from [old] to [new] sounds like, or null when it is silent. [PlannedCue.atMs] is 0. */
    fun transition(old: PlayerState, new: PlayerState): PlannedCue? {
        val o = old.phase
        val n = new.phase
        val id = changeId(old)
        val logged = new.nextId > old.nextId
        val sameMove = old.cursor == new.cursor
        val (sound, haptic) = when {
            o !is Phase.Done && n is Phase.Done -> if (logged) CueSound.FINISH to CueHaptic.CONFIRM else return null
            logged -> CueSound.SET_DONE to CueHaptic.CONFIRM
            o is Phase.Timing && o.side == 0 && n is Phase.Resting && n.switchSide -> CueSound.SIDE_SWITCH to CueHaptic.SIDE_SWITCH
            o is Phase.Resting && n is Phase.Timing && sameMove -> CueSound.GO to CueHaptic.CONFIRM
            o is Phase.Resting && n is Phase.Ready && sameMove -> CueSound.REST_END to CueHaptic.CONFIRM
            o is Phase.Ready && n is Phase.Timing && sameMove -> CueSound.GO to CueHaptic.CONFIRM
            else -> return null
        }
        return PlannedCue(id, 0, CueLevel.P0, sound = sound, haptic = haptic, focus = CueFocus.BURST)
    }

    /**
     * The cues still to come from [now] while [s] runs. [keepPastMs]: how far back a cue is still kept, so
     * one due right now isn't lost; 0 after a pause, resume or +15 s, whose past belongs to before the change
     * (a tick from before a pause is never replayed on resume).
     */
    fun plan(s: PlayerState, now: Long, detail: VoiceDetail, keepPastMs: Long = KEEP_PAST_MS): List<PlannedCue> {
        val out = ArrayList<PlannedCue>()
        when (val p = s.phase) {
            is Phase.Resting -> if (p.pausedLeftMs == null) countdown(s, p.startedAt, p.endsAt, out)
            is Phase.Timing -> {
                val start = p.startedAt
                val e = s.current
                if (start != null && e != null && e.kind != WorkKind.STRENGTH) {
                    val target = Player.timerTarget(s)
                    // On the clock: when the timer would read 0 (where the current run began).
                    val zero = start - p.bankedMs
                    val doneAt = zero + target
                    countdown(s, zero, doneAt, out)
                    if (e.kind == WorkKind.HOLD && detail != VoiceDetail.MINIMAL && target >= HALFWAY_MIN_MS) {
                        // One halfway per hold: the id has no target, so +15 s after it rang never rings it again.
                        out += PlannedCue("half:${changeId(s)}", zero + target / 2, sound = CueSound.HALFWAY)
                    }
                    if (e.kind == WorkKind.HOLD && detail == VoiceDetail.GUIDED) breath(s, zero, doneAt, out)
                }
            }
            else -> Unit
        }
        return out.filter { it.atMs >= now - keepPastMs }.sortedBy { it.atMs }
    }

    /** A stable name for the change that will end [s]'s current phase. */
    fun changeId(s: PlayerState): String {
        val tag = when (val p = s.phase) {
            is Phase.Resting -> "r${p.startedAt}"
            is Phase.Timing -> "t${p.side}"
            Phase.Ready -> "ready"
            Phase.Done -> "done"
        }
        return "${s.nextId}:${s.cursor}:$tag"
    }

    /** When the running rest, hold or block ends by the clock (null when nothing runs). */
    fun dueAt(s: PlayerState): Long? = when (val p = s.phase) {
        is Phase.Resting -> if (p.pausedLeftMs == null) p.endsAt else null
        is Phase.Timing -> p.startedAt?.let { it - p.bankedMs + Player.timerTarget(s) }
        else -> null
    }

    /** What a pause, resume or +15 s changes (so a re-plan after one also cuts off speech). */
    fun timingKey(s: PlayerState): String = when (val p = s.phase) {
        is Phase.Resting -> "${p.endsAt}:${p.pausedLeftMs}"
        is Phase.Timing -> "${p.startedAt}:${p.extraMs}"
        else -> ""
    }

    /** 3-2-1 before [endsAt], then the sound of what the state machine does at [endsAt], as one burst. */
    private fun countdown(s: PlayerState, zero: Long, endsAt: Long, out: MutableList<PlannedCue>) {
        val next = transition(s, Player.tick(s, endsAt))
        val ticks = (COUNTDOWN downTo 1).map { k -> k to endsAt - k * 1000L }.filter { (_, at) -> at >= zero + 1000 }
        val burstStart = ticks.firstOrNull()?.second ?: endsAt
        val burstEnd = endsAt + (next?.sound?.durationMs ?: 0)
        for ((k, at) in ticks) {
            out += PlannedCue(
                "tick:$endsAt:$k", at, sound = CueSound.TICK, haptic = CueHaptic.TICK,
                focus = CueFocus.BURST, burstStartMs = burstStart, burstEndMs = burstEnd,
            )
        }
        if (next != null) out += next.copy(atMs = endsAt, burstStartMs = burstStart, burstEndMs = burstEnd)
    }

    /**
     * Breath tones on the hold's own clock (inhale at [BREATH_START_MS], then every 10 s; exhale 4 s after
     * each), kept clear of other cues.
     */
    private fun breath(s: PlayerState, zero: Long, doneAt: Long, out: MutableList<PlannedCue>) {
        val others = out.toList()
        var t = BREATH_START_MS
        while (zero + t < doneAt) {
            for ((offset, sound) in listOf(0L to CueSound.INHALE, INHALE_MS to CueSound.EXHALE)) {
                val at = zero + t + offset
                val clear = at + sound.durationMs <= doneAt - COUNTDOWN * 1000L &&
                    at >= zero + BREATH_START_MS &&
                    others.none { o -> at < o.endMs + BREATH_CLEAR_MS && at + BREATH_CLEAR_MS > o.atMs }
                if (clear) out += PlannedCue("breath:${changeId(s)}:${t + offset}", at, sound = sound)
            }
            t += BREATH_CYCLE_MS
        }
    }
}

/**
 * Keeps [scheduler] in step with the workout player: on each new state, the sound of the change (unless
 * the plan already played it, or it happened long ago while the app was away) and a fresh plan from the
 * clock. A new phase, a pause or +15 s cuts off speech.
 */
class PlayerCues(private val scheduler: CueScheduler) {
    private var last: PlayerState? = null
    private var key: String? = null

    fun update(state: PlayerState, now: Long, detail: VoiceDetail) {
        val old = last
        last = state
        // Another workout (or the same one started again): its states are not a change from this one's.
        val sameSession = old != null && old.startedAt == state.startedAt
        if (old != null && sameSession && old != state) {
            val cue = PlayerCuePlan.transition(old, state)
            val due = PlayerCuePlan.dueAt(old)
            // A rest that ran out while the app was in the background: the notification said so; stay quiet.
            if (cue != null && (due == null || now - due <= STALE_MS)) scheduler.event(cue, now)
        }
        val k = PlayerCuePlan.changeId(state) + ":" + PlayerCuePlan.timingKey(state)
        // Same phase, new timing (pause, resume, +15 s): nothing from before the change is replayed.
        val retimed = sameSession && key != null && k != key && old!!.phase::class == state.phase::class &&
            old.cursor == state.cursor && old.nextId == state.nextId
        val plan = PlayerCuePlan.plan(state, now, detail, keepPastMs = if (retimed) 0 else CueScheduler.LATE_P0_MS)
        scheduler.replan(plan, now, flush = key != null && k != key)
        key = k
    }

    /** Forgets the last workout (the player closed): the next state seen is a fresh start, not a change. */
    fun reset() {
        last = null
        key = null
    }

    companion object {
        /** A change due more than this long ago is not sounded when it is finally seen. */
        const val STALE_MS = 1_500L
    }
}
