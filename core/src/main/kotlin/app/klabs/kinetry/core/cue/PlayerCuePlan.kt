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

    /**
     * With the voice on (M-V), the breath cycle starts later: the pose's name and length are said first,
     * and the first breath is still an inhale. Dot and tones use the same start ([breathStartMs]).
     */
    const val VOICE_BREATH_START_MS = 5_000L

    /** When a hold's opening line (the pose's name and length) is said: once go has rung. */
    val OPEN_AT_MS: Long = CueSound.GO.durationMs + 80

    /** Breath words are said for this many cycles of a hold, then tones only. */
    const val BREATH_WORD_CYCLES = 3

    /** Holds at least this long get "10 seconds left" (not in Minimal). */
    const val TEN_LEFT_MIN_MS = 20_000L

    /** Holds at least this long get breath words (Guided only). */
    const val BREATH_WORDS_MIN_MS = 30_000L

    /** The session's closing line waits for the finish chord and a PR sound after it. */
    const val DONE_LINE_AFTER_MS = 2_300L

    /** When the breath cycle starts, [spoken]: the hold is voiced (the voice on). */
    fun breathStartMs(spoken: Boolean): Long = if (spoken) VOICE_BREATH_START_MS else BREATH_START_MS

    /** Where the breath guide is in its cycle ([pace]: 4 s in, 6 s out by default), [timerMs] into the hold (0 until it starts). */
    fun breathPhaseMs(timerMs: Long, spoken: Boolean = false, pace: BreathPace = BreathPace.DEFAULT): Long =
        (timerMs - breathStartMs(spoken)).coerceAtLeast(0) % pace.cycleMs

    /** "Guide the first minute, then fade" (real-breath critique, Defaults): this many cycles, then the bed stops. */
    const val FIRST_MINUTE_CYCLES = 6

    /**
     * The breath bed (Real breath or Air) of the running hold in [s] (a yoga or mobility hold, [PlayerEntry.breathe]),
     * on the clock: from the breath start to 3 s before the end, or, with [firstMinute], after [FIRST_MINUTE_CYCLES]
     * whole cycles if that comes first (it stops at a turn, where the bed is silent). Null when nothing breathes now
     * (paused, not a hold, Bell or Off).
     */
    fun bed(s: PlayerState, style: BreathStyle, pace: BreathPace, spoken: Boolean, firstMinute: Boolean = false): BreathBed? {
        if (!style.isBed) return null
        val p = s.phase as? Phase.Timing ?: return null
        val start = p.startedAt ?: return null
        val e = s.current ?: return null
        if (e.kind != WorkKind.HOLD || !e.breathe) return null
        val zero = start - p.bankedMs
        val doneAt = zero + Player.timerTarget(s)
        val stop = doneAt - COUNTDOWN * 1000L
        val breathAt = breathStartMs(spoken)
        val firstStop = if (firstMinute) zero + breathAt + FIRST_MINUTE_CYCLES * pace.cycleMs else Long.MAX_VALUE
        return BreathBed(pace, style, zero, breathAt, minOf(stop, firstStop), hold = "${s.uid}|${s.cursor}|${s.sets.size}|${p.side}")
    }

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
    fun plan(
        s: PlayerState,
        now: Long,
        detail: VoiceDetail,
        keepPastMs: Long = KEEP_PAST_MS,
        voice: HoldVoice? = null,
        guide: GuideOptions? = null,
        pace: BreathPace = BreathPace.DEFAULT,
        /** The bowl tones on each breath; null: as before G-A (Guided, now Full, has them). */
        bell: Boolean? = null,
    ): List<PlannedCue> {
        val out = ArrayList<PlannedCue>()
        when (val p = s.phase) {
            is Phase.Resting -> if (p.pausedLeftMs == null) {
                countdown(s, p.startedAt, p.endsAt, out)
                if (voice != null) restLines(s, p, detail, voice, out)
            }
            Phase.Ready -> if (voice != null) afterHold(s, s.sets.maxByOrNull { it.completedAt }?.completedAt, null, voice, out)
            Phase.Done -> if (voice != null) doneLine(s, voice, detail, out, guided = guide != null && s.guide != null)
            is Phase.Timing -> {
                val start = p.startedAt
                val e = s.current
                if (start != null && e != null && e.kind != WorkKind.STRENGTH) {
                    val target = Player.timerTarget(s)
                    // On the clock: when the timer would read 0 (where the current run began).
                    val zero = start - p.bankedMs
                    val doneAt = zero + target
                    countdown(s, zero, doneAt, out)
                    val spoken = voice != null && e.kind == WorkKind.HOLD
                    if (e.kind == WorkKind.HOLD && detail != VoiceDetail.MINIMAL && target >= HALFWAY_MIN_MS) {
                        // One halfway per hold: the id has no target, so +15 s after it rang never rings it again.
                        val id = "half:${changeId(s)}"
                        out += if (spoken) line(id, zero + target / 2, voice!!.lines.halfway, CueLevel.P3, voice, CueSound.HALFWAY)
                        else PlannedCue(id, zero + target / 2, sound = CueSound.HALFWAY)
                    }
                    if (spoken) holdLines(s, p, spokenHoldSec(e), zero, target, detail, voice!!, out)
                    if (e.kind == WorkKind.HOLD && (bell ?: (detail == VoiceDetail.GUIDED))) {
                        breath(s, zero, doneAt, out, spoken, if (spoken && target >= BREATH_WORDS_MIN_MS) voice else null, pace, tones = true)
                    } else if (e.kind == WorkKind.HOLD && e.breathe && bell == false && detail == VoiceDetail.GUIDED && spoken && target >= BREATH_WORDS_MIN_MS) {
                        // Air (or no breath sound) in Full: the first cycles' words still lead the breath, with no tones.
                        breath(s, zero, doneAt, out, spoken, voice, pace, tones = false)
                    }
                }
            }
        }
        if (guide != null) GuidePlan.plan(s, detail, voice, guide, out)
        return out.filter { it.atMs >= now - keepPastMs }.sortedBy { it.atMs }
    }

    /** The length a hold's opening line says: the planned length (a +15 s is not re-announced). */
    fun spokenHoldSec(e: app.klabs.kinetry.core.log.PlayerEntry): Int = e.holdSec ?: Player.DEFAULT_HOLD_SEC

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
        // The hands-free guide's lead-in or count: a hold, resume or Done re-plans (and cuts off speech).
        Phase.Ready -> s.guide?.let { "${it.since}:${it.startAt}:${it.held}" } ?: ""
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
     * Breath tones on the hold's own clock (inhale at [breathStartMs] of [spoken], then every 10 s; exhale
     * 4 s after each), kept clear of other cues. With [words] (Guided, voice on, a hold of 30 s or more) the first
     * [BREATH_WORD_CYCLES] cycles say "Breathe in" / "Breathe out" (their tone if the words can't be said).
     */
    private fun breath(
        s: PlayerState, zero: Long, doneAt: Long, out: MutableList<PlannedCue>, spoken: Boolean, words: HoldVoice?,
        pace: BreathPace = BreathPace.DEFAULT, tones: Boolean = true,
    ) {
        val others = out.toList()
        val start = breathStartMs(spoken)
        var t = start
        var cycle = 0
        while (zero + t < doneAt) {
            if (!tones && cycle >= BREATH_WORD_CYCLES) break
            for ((offset, sound) in listOf(0L to CueSound.INHALE, pace.inMs to CueSound.EXHALE)) {
                val at = zero + t + offset
                // A spoken line next to a breath tone needs room for the tone's whole length, not just its start.
                val clear = at + sound.durationMs <= doneAt - COUNTDOWN * 1000L &&
                    at >= zero + start &&
                    others.none { o ->
                        // After a spoken line the scheduler's own gap is enough; before one, the tone must have ended.
                        val after = if (o.text != null) CueScheduler.GAP_MS else BREATH_CLEAR_MS
                        val reach = if (o.text != null) sound.durationMs else 0L
                        at < o.endMs + after && at + reach + BREATH_CLEAR_MS > o.atMs
                    }
                if (!clear) continue
                val id = "breath:${changeId(s)}:${t + offset}"
                out += if (words != null && cycle < BREATH_WORD_CYCLES) {
                    val text = if (sound == CueSound.INHALE) words.lines.breatheIn else words.lines.breatheOut
                    line(id, at, text, CueLevel.P3, words, sound.takeIf { tones })
                } else {
                    PlannedCue(id, at, sound = sound)
                }
            }
            t += pace.cycleMs
            cycle++
        }
    }

    // ---------------------------------------------------------------- the spoken yoga timer (M-V)

    /** A spoken line at [at] (its length from the voice, so other cues keep clear of it). */
    private fun line(id: String, at: Long, text: String, level: CueLevel, voice: HoldVoice, fallback: CueSound? = null) =
        PlannedCue(id, at, level, text = text, fallback = fallback, spanMs = voice.lengthMs(text))

    /** The first of [texts] said from [at] that ends [CueScheduler.GAP_MS] before [by]; else the last (shortest). */
    private fun fitting(texts: List<String>, at: Long, by: Long, voice: HoldVoice): String =
        texts.firstOrNull { at + voice.lengthMs(it) + CueScheduler.GAP_MS <= by } ?: texts.last()

    /**
     * A running hold: its opening (name, then its length unless Minimal; side 1 only), and "10 seconds left"
     * on holds of 20 s or more. The opening ends before the first breath (Guided), the halfway and the 3-2-1.
     */
    private fun holdLines(
        s: PlayerState, p: Phase.Timing, sec: Int, zero: Long, target: Long, detail: VoiceDetail, voice: HoldVoice,
        out: MutableList<PlannedCue>,
    ) {
        val e = s.current ?: return
        val doneAt = zero + target
        val burst = doneAt - COUNTDOWN * 1000L
        if (p.side == 0) {
            val name = voice.name(e.exerciseId)?.takeIf { it.isNotBlank() }
            if (name != null) {
                val at = zero + OPEN_AT_MS
                var by = minOf(burst, out.filter { it.atMs > at }.minOfOrNull { it.atMs } ?: Long.MAX_VALUE)
                if (detail == VoiceDetail.GUIDED) by = minOf(by, zero + VOICE_BREATH_START_MS)
                val short = voice.lines.pose(name)
                val texts = if (detail == VoiceDetail.MINIMAL) listOf(short) else listOf(short + " " + voice.lines.holdFor(sec), short)
                out += line("v:open:${changeId(s)}", at, fitting(texts, at, by, voice), CueLevel.P1, voice)
            }
        }
        if (detail != VoiceDetail.MINIMAL && target >= TEN_LEFT_MIN_MS) {
            out += line("v:ten:${changeId(s)}", doneAt - 10_000, voice.lines.tenLeft, CueLevel.P2, voice)
        }
    }

    /** A rest: "switch sides" between the sides of a hold, else what follows a finished hold. */
    private fun restLines(s: PlayerState, p: Phase.Resting, detail: VoiceDetail, voice: HoldVoice, out: MutableList<PlannedCue>) {
        val burst = out.mapNotNull { it.burstStartMs }.minOrNull() ?: p.endsAt
        if (p.switchSide) {
            if (s.current?.kind != WorkKind.HOLD) return
            val at = p.startedAt + CueSound.SIDE_SWITCH.durationMs + LINE_AFTER_SOUND_MS
            val text = fitting(listOf(voice.lines.switchSides, voice.lines.switchShort), at, burst, voice)
            out += line("v:switch:${changeId(s)}", at, text, CueLevel.P1, voice)
            return
        }
        afterHold(s, p.startedAt, burst, voice, out)
    }

    /**
     * Right after a hold's last side is logged (a rest, or Ready when the move has no rest): "And release",
     * and the next move's name when it is another move. [anchor] is when the set was logged; nothing when
     * the last set wasn't a hold or wasn't logged then.
     */
    private fun afterHold(s: PlayerState, anchor: Long?, by: Long?, voice: HoldVoice, out: MutableList<PlannedCue>) {
        anchor ?: return
        val last = s.sets.lastOrNull { it.completedAt == anchor } ?: return
        val held = s.entries.firstOrNull { it.key == last.entryKey } ?: return
        if (held.kind != WorkKind.HOLD) return
        val at = anchor + CueSound.SET_DONE.durationMs + LINE_AFTER_SOUND_MS
        val nextId = s.current?.takeIf { it.exerciseId != last.exerciseId }?.exerciseId
        val next = nextId?.let { voice.name(it) }?.takeIf { it.isNotBlank() }
        val release = voice.lines.release
        val texts = if (next != null) listOf(release + " " + voice.lines.nextUp(next, voice.isPose(nextId)), release) else listOf(release)
        out += line("v:release:${last.id}", at, fitting(texts, at, by ?: Long.MAX_VALUE, voice), CueLevel.P1, voice)
    }

    /** The session ended by finishing a hold: "And release. Well done…" once the finish chord has rung. */
    private fun doneLine(s: PlayerState, voice: HoldVoice, detail: VoiceDetail, out: MutableList<PlannedCue>, guided: Boolean) {
        val end = s.endedAt ?: return
        val last = s.sets.maxByOrNull { it.completedAt } ?: return
        if (last.completedAt != end) return
        if (s.entries.firstOrNull { it.key == last.entryKey }?.kind != WorkKind.HOLD) return
        // Full with the guide's lines says its own summary after the release, so "Well done" is said once.
        // Only in a hands-free workout (code review F4): a Manual one keeps the M-V line.
        val text = if (guided && voice.guide != null && detail == VoiceDetail.GUIDED) voice.lines.release else voice.lines.release + " " + voice.lines.done
        out += line("v:done:${s.startedAt}", end + DONE_LINE_AFTER_MS, text, CueLevel.P1, voice)
    }

    /** A line after a sound starts this long after the sound ends. */
    private const val LINE_AFTER_SOUND_MS = 100L
}

/**
 * Keeps [scheduler] in step with the workout player: on each new state, the sound of the change (unless
 * the plan already played it, or it happened long ago while the app was away) and a fresh plan from the
 * clock. A new phase, a pause or +15 s cuts off speech.
 */
class PlayerCues(private val scheduler: CueScheduler) {
    private var last: PlayerState? = null
    private var key: String? = null

    /** [voice]: the spoken yoga timer's words and lengths while the voice is on; null for tones only. */
    fun update(
        state: PlayerState, now: Long, detail: VoiceDetail, voice: HoldVoice? = null,
        guide: GuideOptions? = null, pace: BreathPace = BreathPace.DEFAULT, bell: Boolean? = null,
    ) {
        val old = last
        last = state
        // Another workout (or the same one started again): its states are not a change from this one's.
        val sameSession = old != null && old.startedAt == state.startedAt
        if (old != null && sameSession && old != state) {
            val cue = PlayerCuePlan.transition(old, state)
            val due = PlayerCuePlan.dueAt(old)
            // A rest that ran out while the app was in the background: the notification said so; stay quiet.
            if (cue != null && (due == null || now - due <= STALE_MS)) scheduler.event(cue, now)
            // Hands-free pause and resume are said ("Paused." / "Resuming."): the screen isn't being watched.
            GuidePlan.pauseLine(old, state, voice)?.let { scheduler.say(it, CueLevel.P1, now) }
        }
        val k = PlayerCuePlan.changeId(state) + ":" + PlayerCuePlan.timingKey(state)
        // Same phase, new timing (pause, resume, +15 s): nothing from before the change is replayed.
        val retimed = sameSession && key != null && k != key && old!!.phase::class == state.phase::class &&
            old.cursor == state.cursor && old.nextId == state.nextId
        val plan = PlayerCuePlan.plan(
            state, now, detail, keepPastMs = if (retimed) 0 else CueScheduler.LATE_P0_MS, voice = voice,
            guide = guide, pace = pace, bell = bell,
        )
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
