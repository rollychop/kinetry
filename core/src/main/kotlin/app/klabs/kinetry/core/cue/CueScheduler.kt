package app.klabs.kinetry.core.cue

/** Where the scheduler's cues go: SoundPool, the speech engine and the View's haptics in the app; a fake in tests. */
interface CueSink {
    /** True when a voice can speak now (engine started, voice on). */
    val voiceReady: Boolean

    fun play(sound: CueSound)

    /** Speaks [text] now, cutting off what is being said (never queued). */
    fun speak(text: String)

    fun stopSpeech()

    fun haptic(haptic: CueHaptic)
}

/** What the user lets the cues use (Settings → Sound & voice). Haptics have their own level in the sink. */
data class CueOutputs(val sounds: Boolean = true, val voice: Boolean = true)

/** What the scheduler did, for tests and golden timelines. */
data class CueTrace(val atMs: Long, val what: String, val detail: String)

/** A rough length for a spoken line until a measured one exists: about 14 chars/s in English, 11 in Devanagari. */
object SpeechEstimate {
    const val LATENCY_MS = 250L

    fun ms(text: String, rate: Float = 1f): Long {
        var latin = 0
        var deva = 0
        for (ch in text) {
            when {
                ch in '\u0900'..'\u097F' -> deva++
                ch.isLetterOrDigit() -> latin++
                ch == ',' || ch == '.' -> latin += 2
            }
        }
        val sec = latin / 14.0 + deva / 11.0
        return LATENCY_MS + (sec * 1000 / rate.coerceIn(0.5f, 2f)).toLong()
    }
}

/**
 * The one owner of every cue the player and the camera coach make heard or felt (critique R12). Pure:
 * the time is passed in, nothing here touches Android.
 *
 * - P0 sounds play at their time; one more than [LATE_P0_MS] late is skipped (a late beep is a wrong beep).
 * - Speech always flushes, never queues. A line is said only if it ends [GAP_MS] before the next P0 cue and
 *   outside every countdown burst (nothing is spoken during a 3-2-1). A P1 line that doesn't fit plays its
 *   fallback tone instead; P2 and P3 lines are dropped, unless a planned one carries a tone of its own (halfway, a
 *   breath word), which plays when there is no voice or no room for the words.
 * - A line may cut off one being said only if it matters as much or more: a camera fault (P2) cuts P2/P3,
 *   never a P1 rep count. No line starts over a sound still playing (a halfway bell, a breath tone).
 * - A state-change cue a janky frame made too late to play at its time is played when the change itself
 *   is seen ([event]), so the rest end is never silent and never without its haptic.
 * - Pause, skip, +15 s or stop: the caller re-plans from the clock ([replan] with flush).
 * - Every cue's haptic is felt even when no sound may play (a call, muted, sounds off).
 */
class CueScheduler(
    private val sink: CueSink,
    private val focus: FocusPolicy,
    var outputs: CueOutputs = CueOutputs(),
    /** How long a line takes to say; the app swaps in measured lengths for the voice in use (R13). */
    var estimate: (String) -> Long = { SpeechEstimate.ms(it) },
) {
    private var plan: List<PlannedCue> = emptyList()
    private val fired = LinkedHashSet<String>()

    /** Planned cues skipped as late; [event] may still play them when their state change is seen. */
    private val skippedLate = LinkedHashSet<String>()
    private var speakingUntil = 0L
    private var speakingLevel: CueLevel? = null
    private var speakingLength = 0L

    /** When the last tone played ends (no line starts before it). */
    var soundUntil: Long = 0L
        private set

    /** Called with each thing done, when set (tests, golden timelines). */
    var onTrace: ((CueTrace) -> Unit)? = null

    /** Called with each line as it is said and its expected length (the player's captions, R16). */
    var onSpoken: ((text: String, lengthMs: Long) -> Unit)? = null

    /** The cues still to come, in order. */
    val pending: List<PlannedCue> get() = plan.filter { it.id !in fired }

    /** Replaces the plan; [flush] also cuts off speech (pause, skip, +15 s, a new move). */
    fun replan(cues: List<PlannedCue>, now: Long, flush: Boolean = false) {
        plan = cues.sortedWith(compareBy<PlannedCue> { it.atMs }.thenBy { it.level.ordinal })
        if (flush) flushSpeech(now)
        focus.tick(now, nextFocusedAt())
    }

    /** Plays every cue that is due. */
    fun tick(now: Long) {
        for (c in plan) {
            if (c.atMs > now) break
            if (c.id in fired) continue
            markFired(c.id)
            val late = now - c.atMs
            if (late > (if (c.text != null) LATE_SPEECH_MS else LATE_P0_MS)) {
                trace(now, "skip", "${c.id} late ${late}ms")
                skippedLate += c.id
                if (skippedLate.size > MAX_FIRED) skippedLate.remove(skippedLate.first())
                continue
            }
            fire(c, now)
        }
        focus.tick(now, nextFocusedAt())
    }

    /**
     * True when nothing is being said and no line is due within [windowMs] of [now]: the line measurer
     * renders only then, so it never holds up a line on the engine's one synthesis thread (code review M1).
     */
    fun speechQuiet(now: Long, windowMs: Long): Boolean {
        if (speakingLevel != null && now < speakingUntil) return false
        return plan.none { it.text != null && it.id !in fired && it.atMs >= now - LATE_SPEECH_MS && it.atMs <= now + windowMs }
    }

    /** When the next cue is due, or null. */
    fun nextDueAt(): Long? = plan.firstOrNull { it.id !in fired }?.atMs

    /**
     * Plays a cue for something that just happened (a set logged, a rest skipped), unless the plan already
     * played it at its time. One the plan skipped as late (a janky frame) is played now. True when it played.
     */
    fun event(cue: PlannedCue, now: Long): Boolean {
        if (cue.id in fired && !skippedLate.remove(cue.id)) return false
        markFired(cue.id)
        fire(cue.copy(atMs = now), now)
        return true
    }

    /** Speaks a line that isn't on the plan (the camera coach's counts and cues). True when it was said. */
    fun say(text: String, level: CueLevel, now: Long, fallback: CueSound? = null): Boolean =
        speak(text, level, fallback, now)

    /**
     * The engine started saying the last line (its `onStart`): it ends one estimate from now, not from when
     * it was asked for (a slow engine's first line starts late). Keeps the focus until then.
     */
    fun speechStarted(now: Long) {
        if (speakingLevel == null) return
        speakingUntil = maxOf(speakingUntil, now + speakingLength - SpeechEstimate.LATENCY_MS)
        focus.extend(speakingUntil)
    }

    /** The engine finished a line early (or late): nothing is being said any more. */
    fun speechEnded() {
        speakingUntil = 0L
        speakingLevel = null
        speakingLength = 0L
    }

    /** Clears the plan, cuts off speech and gives the audio focus back (the screen went away). */
    fun stop(now: Long) {
        plan = emptyList()
        skippedLate.clear()
        soundUntil = 0L
        flushSpeech(now)
        focus.release()
    }

    // ---------------------------------------------------------------- internals

    private fun fire(c: PlannedCue, now: Long) {
        if (c.haptic != CueHaptic.NONE) {
            sink.haptic(c.haptic)
            trace(now, "haptic", c.haptic.name)
        }
        if (c.text != null) {
            speak(c.text, c.level, c.fallback ?: c.sound, now, planned = true)
        } else if (c.sound != null) {
            tone(c.sound, c.focus, now, c.burstEndMs)
        }
    }

    private fun tone(sound: CueSound, mode: CueFocus, now: Long, burstEnd: Long?) {
        if (!outputs.sounds) {
            trace(now, "mute", sound.file)
            return
        }
        val use = if (mode == CueFocus.BURST) AudioUse.BURST else AudioUse.MIXED
        val ends = maxOf(burstEnd ?: 0, now + sound.durationMs)
        if (!focus.allow(use, now, ends)) {
            trace(now, "silent", sound.file)
            return
        }
        sink.play(sound)
        soundUntil = maxOf(soundUntil, now + sound.durationMs)
        trace(now, "sound", sound.file)
    }

    private fun speak(text: String, level: CueLevel, fallback: CueSound?, now: Long, planned: Boolean = false): Boolean {
        val length = estimate(text)
        val reason = when {
            text.isBlank() -> "blank"
            !outputs.voice || !sink.voiceReady -> "no voice"
            now < speakingUntil && level.ordinal > (speakingLevel?.ordinal ?: Int.MAX_VALUE) -> "busy"
            now < soundUntil -> "sound playing"
            inBurst(now, now + length + GAP_MS) -> "countdown"
            !fitsBeforeNextP0(now, now + length + GAP_MS) -> "no room"
            !focus.allow(AudioUse.SPEECH, now, now + length) -> "no focus"
            else -> null
        }
        if (reason == null) {
            sink.speak(text)
            speakingUntil = now + length
            speakingLevel = level
            speakingLength = length
            trace(now, "speak", text)
            onSpoken?.invoke(text, length)
            return true
        }
        trace(now, "drop", "$text ($reason)")
        // A structural line that can't be said is still marked: by its tone.
        // (Not when focus was refused, nor over a sound still playing: that sound already marks the moment.)
        if (level == CueLevel.P1 && fallback != null && reason != "no focus" && reason != "sound playing" && reason != "blank") {
            tone(fallback, CueFocus.MIXED, now, null)
        } else if (planned && level != CueLevel.P1 && fallback != null && (reason == "no voice" || reason == "no room")) {
            // A planned lesser line with a tone of its own (halfway, a breath word): with no voice (R20: tones and
            // haptics) or no room for the words, the moment is still marked by its tone.
            tone(fallback, CueFocus.MIXED, now, null)
        }
        return false
    }

    private fun fitsBeforeNextP0(now: Long, end: Long): Boolean {
        val next = plan.firstOrNull { it.level == CueLevel.P0 && it.id !in fired && it.atMs >= now } ?: return true
        return end <= next.atMs
    }

    private fun inBurst(start: Long, end: Long): Boolean = plan.any { c ->
        val s = c.burstStartMs ?: return@any false
        val e = c.burstEndMs ?: c.endMs
        start < e && end > s
    }

    private fun nextFocusedAt(): Long? =
        plan.firstOrNull { it.id !in fired && (it.focus == CueFocus.BURST || it.text != null) }?.atMs

    private fun flushSpeech(now: Long) {
        if (speakingLevel != null || speakingUntil > 0) trace(now, "flush", "")
        sink.stopSpeech()
        speechEnded()
    }

    private fun markFired(id: String) {
        fired += id
        if (fired.size > MAX_FIRED) fired.remove(fired.first())
    }

    private fun trace(now: Long, what: String, detail: String) {
        onTrace?.invoke(CueTrace(now, what, detail))
    }

    companion object {
        /** A P0 cue more than this late is skipped. */
        const val LATE_P0_MS = 250L

        /** A planned line more than this late is dropped. */
        const val LATE_SPEECH_MS = 600L

        /** A line must end this long before the next fixed-time cue. */
        const val GAP_MS = 300L

        private const val MAX_FIRED = 512
    }
}
