package app.klabs.kinetry.core.cue

import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SetAdvance
import app.klabs.kinetry.core.log.WorkKind
import java.util.Locale

/** How the hands-free guide talks to the user (Settings → Sound & voice → When a set is done, More). */
data class GuideOptions(
    /** The "done" signals that are on: the prompts name only these (critique R9). */
    val signals: Set<DoneSignal> = setOf(DoneSignal.TAP),
    /** The tempo count for rep sets without the camera (Full only). */
    val tempo: Tempo = Tempo.NORMAL,
    /** Settings → Breath guide → Breath on reps: an exhale on each lift of the tempo count (item 13). Off by default. */
    val repBreath: Boolean = false,
)

/**
 * The hands-free guide's cues on top of [PlayerCuePlan] (guided-mode critique R1, R5, R13–R15): the lead-in
 * before a hold or block that starts by itself (3-2-1 and go, at every level), and, with the voice on, the
 * Ask prompts (every level: they are how the user knows what to do) and Full's session lines (intro, the next
 * move and its target, "Set n of m", "Begin", the tempo count with "3 more" and "Last one", "Set done, n reps.
 * Rest…", "Get ready", the summary). Everything is anchored on the saved guide times ([PlayerState.guide]), so
 * a re-plan at any moment gives the same cues and a restored draft (held) plans none.
 */
object GuidePlan {
    /** The Ask reminder (and the only prompt of a set the guide doesn't count) comes this long after the anchor. */
    const val ASK_REMIND_MS = 45_000L

    /** "Get ready" in a rest comes this long before it ends (rests of [GET_READY_MIN_REST_MS] or more). */
    const val GET_READY_BEFORE_MS = 5_000L
    const val GET_READY_MIN_REST_MS = 15_000L

    /** "Next: …" in a rest comes this long after it starts (after "Set done…"). */
    const val NEXT_IN_REST_MS = 3_500L

    /** A Ready line starts this long after the Ready phase begins (after the sound that began it). */
    const val READY_LINE_MS = 400L

    /** "3 more" only for targets this high (critique §19). */
    const val MORE_MIN_TARGET = 8

    /** Rep breath (real-breath critique item 13): only sets of more than this many reps. */
    const val REP_BREATH_MIN_TARGET = 6

    /** Rep breath: only the first this many reps of the first set of a move, then silence. */
    const val REP_BREATH_REPS = 3

    /** Rep breath: never on a lift shorter than this (the exhale wouldn't fit). Today's lift is always 1 s; the guard is for future tempos. */
    const val REP_BREATH_MIN_PHASE_MS = 600L

    /**
     * Rep breath: the exhale starts this long after the count's number (fix round 1, UI S3 / tester T3), so the word
     * is heard first; speech also ducks it 12 dB (ShotMixer), and it fits the rest of the 1 s lift (≤ 780 ms).
     */
    const val REP_BREATH_DELAY_MS = 200L

    /**
     * When the rep exhales sound (heard times on the player's clock), for [s] now: one at each lift, [REP_BREATH_DELAY_MS] after its number ("1", "2", "3")
     * of the tempo count's first [REP_BREATH_REPS] reps, first set of a move only, sets of [REP_BREATH_MIN_TARGET]
     * reps or more, never planks, holds, weighted sets or the camera (none have the tempo count). Empty when
     * [GuideOptions.repBreath] is off.
     */
    fun repBreaths(s: PlayerState, detail: VoiceDetail, voice: HoldVoice?, opts: GuideOptions): List<Long> {
        if (!opts.repBreath) return emptyList()
        val out = ArrayList<Long>()
        plan(s, detail, voice, opts, ArrayList(), out)
        return out
    }

    /** Lines the guide adds while [s] runs, appended to [out] (which already holds the timer's own cues). */
    fun plan(
        s: PlayerState, detail: VoiceDetail, voice: HoldVoice?, opts: GuideOptions, out: MutableList<PlannedCue>,
        breaths: MutableList<Long>? = null,
    ) {
        // A Manual workout (no guide) plans nothing here, at every level: Full's session lines are hands-free
        // lines, and the M-S/M-V timelines stay as they were (code review F4).
        if (s.guide == null) return
        val full = detail == VoiceDetail.GUIDED && voice?.guide != null
        when (val p = s.phase) {
            Phase.Ready -> ready(s, full, voice, opts, out, breaths)
            is Phase.Resting -> if (full && p.pausedLeftMs == null && !p.switchSide) rest(s, p, voice!!, out)
            Phase.Done -> if (full) summary(s, voice!!, out)
            is Phase.Timing -> Unit
        }
    }

    private fun ready(
        s: PlayerState, full: Boolean, voice: HoldVoice?, opts: GuideOptions, out: MutableList<PlannedCue>, breaths: MutableList<Long>? = null,
    ) {
        val g = s.guide ?: return
        if (g.held) return
        val e = s.current ?: return
        val since = g.since ?: return
        val at = s.readyAt
        val lines = voice?.guide
        val id = PlayerCuePlan.changeId(s)
        val firstSet = s.doneCount(e.key) == 0
        // The lead-in's spoken part: the intro (first set of the session) and the next move, then "Get into position".
        // One owner of the transition (code review F1): the lines start after the timer's own "And release",
        // never overlap, and all end GAP_MS before the 3-2-1. When the guide names the next move (with its
        // target), the release is cut to "And release."; when that doesn't fit, the release keeps its "Next up"
        // and the guide doesn't say the move again. The intro goes first, then "Get into position".
        val burst = if (at != null && g.leadIn) at - PlayerCuePlan.COUNTDOWN * 1000L else Long.MAX_VALUE
        val rel = out.firstOrNull { it.text != null && it.id.startsWith("v:release:") }
        var lineAt = maxOf(since + READY_LINE_MS, rel?.let { it.atMs + it.spanMs + CueScheduler.GAP_MS } ?: 0L)
        if (full && !g.afterRest) {
            val v = voice!!
            val intro = if (s.sets.isEmpty() && s.cursor == s.entries.indexOfFirst { !it.skipped }) intro(s, v) else null
            val next = if (firstSet) nextLine(e, s, v) else null
            val pos = if (firstSet) lines!!.getInPosition else null
            val short = v.lines.release
            var texts: List<String> = emptyList()
            if (rel != null && rel.text != short && next != null) {
                val from = maxOf(since + READY_LINE_MS, rel.atMs + v.lengthMs(short) + CueScheduler.GAP_MS)
                texts = fittingLines(listOf(listOfNotNull(next, pos), listOf(next)), from, burst, v)
                if (texts.isNotEmpty()) {
                    out.remove(rel)
                    out += line(rel.id, rel.atMs, short, rel.level, v)
                    lineAt = from
                }
            }
            if (texts.isEmpty()) {
                val named = rel != null && rel.text != short
                val opts = if (named) listOf(listOfNotNull(pos), emptyList())
                else listOf(listOfNotNull(intro, next, pos), listOfNotNull(next, pos), listOfNotNull(next), emptyList())
                texts = fittingLines(opts, lineAt, burst, v)
            }
            for ((n, t) in texts.withIndex()) {
                out += line("g:lead$n:$id", lineAt, t, CueLevel.P1, v)
                lineAt += v.lengthMs(t) + CueScheduler.GAP_MS
            }
        }
        if (e.kind != WorkKind.STRENGTH) {
            if (at != null && g.leadIn) {
                // 3-2-1 and go, the hold's timer starting at the end (a planned change, so go rings once).
                // "Get ready" only when it fits after the lead-in's lines and ends before the 3-2-1.
                if (full) {
                    val readyAt = maxOf(lineAt, burst - 1_500L)
                    if (readyAt + voice!!.lengthMs(lines!!.getReady) + CueScheduler.GAP_MS <= burst) {
                        out += line("g:ready:$id", readyAt, lines.getReady, CueLevel.P2, voice)
                    }
                }
                countdown(s, since, at, out)
            } else if (at == null && g.advance == SetAdvance.ASK && lines != null && voice != null) {
                val first = maxOf(lineAt, since + READY_LINE_MS)
                out += line("g:askstart:$id", first, lines.askStart(opts.signals), CueLevel.P1, voice)
                out += line("g:askstart2:$id", since + ASK_REMIND_MS, lines.askStart(opts.signals), CueLevel.P1, voice)
            }
            return
        }
        // A rep set: its count anchor.
        val anchor = at ?: return
        if (anchor - since >= Player.COUNTDOWN_MS && !g.afterRest) {
            ticks(anchor, since, out)
            out += PlannedCue("g:go:$id", anchor, sound = CueSound.GO, haptic = CueHaptic.CONFIRM, focus = CueFocus.BURST)
        }
        val setNo = s.doneCount(e.key) + 1
        var countFrom = anchor + CueSound.GO.durationMs + 100
        if (full) {
            val text = when {
                s.sets.isEmpty() -> lines!!.begin
                setNo >= 2 -> lines!!.setOf.format(Locale.ROOT, setNo, e.sets)
                else -> null
            }
            if (text != null) {
                out += line("g:set:$id", countFrom, text, CueLevel.P1, voice!!)
                countFrom += voice.lengthMs(text) + CueScheduler.GAP_MS
            }
        }
        val target = (s.input(e).reps ?: 0).coerceAtLeast(0)
        val counted = full && !e.weighted && target in 1..50
        var promptAt = anchor + ASK_REMIND_MS
        if (counted) {
            val rep = opts.tempo.repMs
            val down = rep - 1_000L
            for (k in 1..target) {
                val start = countFrom + (k - 1) * rep
                when {
                    k == target && target >= 2 -> out += line("g:last:$id", start, lines!!.lastOne, CueLevel.P2, voice!!)
                    k > 1 -> out += PlannedCue("g:tick:$id:$k", start, sound = CueSound.TICK)
                }
                val top = start + down
                // The exhale on effort: on the lift (the count's number), early reps of the first set only.
                if (breaths != null && setNo == 1 && target >= REP_BREATH_MIN_TARGET && k <= REP_BREATH_REPS &&
                    rep - down >= REP_BREATH_MIN_PHASE_MS
                ) breaths += top + REP_BREATH_DELAY_MS
                val text = if (target >= MORE_MIN_TARGET && k == target - 3) lines!!.moreN.format(Locale.ROOT, 3) else k.toString()
                out += line("g:n:$id:$k", top, text, CueLevel.P1, voice!!)
            }
            promptAt = countFrom + target * rep + 600
        }
        if (lines != null && voice != null && g.advance != SetAdvance.MANUAL) {
            out += line("g:ask:$id", promptAt, lines.askDone(opts.signals), CueLevel.P1, voice)
            if (counted) out += line("g:ask2:$id", promptAt + ASK_REMIND_MS, lines.askDone(opts.signals), CueLevel.P1, voice)
        }
    }

    /** The first of [options] whose lines, said one after another from [from], all end GAP_MS before [by]. */
    private fun fittingLines(options: List<List<String>>, from: Long, by: Long, voice: HoldVoice): List<String> =
        options.firstOrNull { o -> from + o.sumOf { voice.lengthMs(it) + CueScheduler.GAP_MS } <= by } ?: emptyList()

    /** A rest after a rep set: "Set done, 10 reps. Rest 60 seconds.", the next move if it changes, "Get ready". */
    private fun rest(s: PlayerState, p: Phase.Resting, voice: HoldVoice, out: MutableList<PlannedCue>) {
        val lines = voice.guide ?: return
        val last = s.sets.lastOrNull { it.completedAt == p.startedAt } ?: return
        val done = s.entries.firstOrNull { it.key == last.entryKey } ?: return
        if (done.kind != WorkKind.STRENGTH) return
        val burst = out.mapNotNull { it.burstStartMs }.minOrNull() ?: p.endsAt
        val restSec = ((p.endsAt - p.startedAt + 500) / 1000).toInt()
        val reps = last.reps?.let(lines::reps)
        val at = p.startedAt + CueSound.SET_DONE.durationMs + 100
        val head = if (reps != null) lines.setDoneRest.format(Locale.ROOT, reps, voice.lines.length(restSec)) else null
        if (head != null) out += line("g:setdone:${last.id}", at, head, CueLevel.P1, voice)
        val next = s.current
        if (next != null && next.key != done.key) {
            nextLine(next, s, voice)?.let { t ->
                val nAt = maxOf(p.startedAt + NEXT_IN_REST_MS, at + (head?.let(voice.lengthMs) ?: 0) + CueScheduler.GAP_MS)
                if (nAt + voice.lengthMs(t) + CueScheduler.GAP_MS <= burst) out += line("g:restnext:${last.id}", nAt, t, CueLevel.P1, voice)
            }
        }
        if (p.endsAt - p.startedAt >= GET_READY_MIN_REST_MS) {
            out += line("g:restready:${last.id}", p.endsAt - GET_READY_BEFORE_MS, lines.getReady, CueLevel.P2, voice)
        }
    }

    /** "Workout complete: 25 minutes. Well done." once the finish chord has rung. */
    private fun summary(s: PlayerState, voice: HoldVoice, out: MutableList<PlannedCue>) {
        val end = s.endedAt ?: return
        if (s.sets.isEmpty()) return
        val lines = voice.guide ?: return
        val min = ((end - s.startedAt) / 60_000L).toInt().coerceAtLeast(1)
        val text = lines.summary.format(Locale.ROOT, voice.lines.length(min * 60))
        out += line("g:summary:${s.startedAt}", end + PlayerCuePlan.DONE_LINE_AFTER_MS, text, CueLevel.P1, voice)
    }

    /** "Upper body A. 6 exercises." for a session of two or more moves. */
    fun intro(s: PlayerState, voice: HoldVoice): String? {
        val lines = voice.guide ?: return null
        val moves = s.entries.count { !it.skipped }
        val title = s.source.title.trim().trimEnd('.', '।')
        if (moves < 2 || title.isEmpty()) return null
        return lines.intro.format(Locale.ROOT, title, moves)
    }

    /** "Next: Push-ups. 3 sets of 10." / "Next: Push-ups, 10 reps." / "Next: Tree pose, 30 seconds." */
    fun nextLine(e: PlayerEntry, s: PlayerState, voice: HoldVoice): String? {
        val lines = voice.guide ?: return null
        val name = voice.name(e.exerciseId)?.takeIf { it.isNotBlank() } ?: return null
        return when (e.kind) {
            WorkKind.STRENGTH -> {
                val reps = (s.input(e).reps ?: e.repsMin ?: 1).coerceAtLeast(1)
                if (e.sets >= 2) lines.nextReps.format(Locale.ROOT, name, e.sets, reps)
                else lines.nextRepsOne.format(Locale.ROOT, name, lines.reps(reps))
            }
            else -> lines.nextTime.format(Locale.ROOT, name, voice.lines.length(e.holdSec ?: Player.DEFAULT_HOLD_SEC))
        }
    }

    /** Every fixed guide line of a session, for measuring lengths up front (R13). Counts are short and estimated. */
    fun sessionLines(s: PlayerState, voice: HoldVoice, opts: GuideOptions): List<String> {
        val lines = voice.guide ?: return emptyList()
        val out = LinkedHashSet<String>()
        intro(s, voice)?.let(out::add)
        for (e in s.entries) {
            nextLine(e, s, voice)?.let(out::add)
            if (e.kind == WorkKind.STRENGTH) for (n in 2..e.sets.coerceAtMost(10)) out += lines.setOf.format(Locale.ROOT, n, e.sets)
        }
        out += listOf(lines.getInPosition, lines.begin, lines.lastOne, lines.getReady, lines.askDone(opts.signals), lines.askStart(opts.signals))
        out += lines.moreN.format(Locale.ROOT, 3)
        out += listOf(lines.paused, lines.resumed)
        return out.toList()
    }

    private fun ticks(endsAt: Long, zero: Long, out: MutableList<PlannedCue>) {
        for (k in PlayerCuePlan.COUNTDOWN downTo 1) {
            val at = endsAt - k * 1000L
            if (at >= zero + 1000) {
                out += PlannedCue("g:tick:$endsAt:$k", at, sound = CueSound.TICK, haptic = CueHaptic.TICK, focus = CueFocus.BURST,
                    burstStartMs = endsAt - PlayerCuePlan.COUNTDOWN * 1000L, burstEndMs = endsAt + CueSound.GO.durationMs)
            }
        }
    }

    /** The lead-in's 3-2-1 and the go of the hold that starts at [endsAt] (the same burst as a rest's). */
    private fun countdown(s: PlayerState, zero: Long, endsAt: Long, out: MutableList<PlannedCue>) {
        val next = PlayerCuePlan.transition(s, Player.tick(s, endsAt))
        val burstStart = maxOf(zero + 1000, endsAt - PlayerCuePlan.COUNTDOWN * 1000L)
        val burstEnd = endsAt + (next?.sound?.durationMs ?: 0)
        for (k in PlayerCuePlan.COUNTDOWN downTo 1) {
            val at = endsAt - k * 1000L
            if (at < zero + 1000) continue
            out += PlannedCue("tick:$endsAt:$k", at, sound = CueSound.TICK, haptic = CueHaptic.TICK,
                focus = CueFocus.BURST, burstStartMs = burstStart, burstEndMs = burstEnd)
        }
        if (next != null) out += next.copy(atMs = endsAt, burstStartMs = burstStart, burstEndMs = burstEnd)
    }

    private fun line(id: String, at: Long, text: String, level: CueLevel, voice: HoldVoice) =
        PlannedCue(id, at, level, text = text, spanMs = voice.lengthMs(text))

    /** The line the guide says when the user pauses or resumes hands-free ([old] → [new]), or null. */
    fun pauseLine(old: PlayerState, new: PlayerState, voice: HoldVoice?): String? {
        val lines = voice?.guide ?: return null
        if (new.guide == null || old.cursor != new.cursor || old.nextId != new.nextId) return null
        fun paused(x: PlayerState): Boolean? = when (val p = x.phase) {
            is Phase.Timing -> p.startedAt == null && p.bankedMs > 0
            is Phase.Resting -> p.pausedLeftMs != null
            Phase.Ready -> x.guide?.held == true
            Phase.Done -> null
        }
        if (old.phase::class != new.phase::class) return null
        val a = paused(old) ?: return null
        val b = paused(new) ?: return null
        return when {
            !a && b -> lines.paused
            a && !b -> lines.resumed
            else -> null
        }
    }
}
