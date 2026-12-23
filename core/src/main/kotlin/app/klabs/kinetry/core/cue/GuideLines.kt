package app.klabs.kinetry.core.cue

import java.util.Locale

/**
 * The hands-free guide's session lines in one language (guided-mode critique R13, R14; research §3.2 with the
 * critique's Hindi fixes, §20). Said only at Guide level Full, on top of the spoken yoga timer's [HoldLines].
 * Every line is one fixed text (no random variants): eyes-closed users rely on predictable words, and a
 * measured length (R13) needs a fixed text. Hindi lines use no first-person verbs (they are gendered and the
 * voice has none). The app reads them from `voice_guide_*` strings; [English] is the same text in code.
 */
data class GuideLines(
    /** "Upper body A. 6 exercises." (two or more moves). */
    val intro: String,
    /** "Next: Push-ups. 3 sets of 10." */
    val nextReps: String,
    /** "Next: Push-ups, 10 reps." (one set; %2$s is [reps]). */
    val nextRepsOne: String,
    /** "Next: Jumping jacks, 30 seconds." (%2$s a spoken length). */
    val nextTime: String,
    val getInPosition: String,
    /** "Set 2 of 3." (said from set 2: the Next line gave the count). */
    val setOf: String,
    /** The session's first set only. */
    val begin: String,
    /** "3 more." (targets of 8 or more). */
    val moreN: String,
    val lastOne: String,
    /** "Set done, 10 reps. Rest 60 seconds." */
    val setDoneRest: String,
    /** "Set done, 10 reps." */
    val setDone: String,
    val getReady: String,
    /** "Done? %1$s." with the signals that are on ([signals]). */
    val askDone: String,
    /** "Ready? %1$s to start." */
    val askStart: String,
    /** The hands-free screen's double tap. */
    val signalScreen: String,
    /** The earphone button (Next, a double press on most earphones). */
    val signalButton: String,
    /** The player's own buttons (no hands-free screen up). */
    val signalTap: String,
    /** "%1$s or %2$s". */
    val or: String,
    val paused: String,
    val resumed: String,
    /** "Workout complete: 25 minutes. Well done." (%1$s a spoken length). */
    val summary: String,
    /** "%1$d reps" (2 and more). */
    val reps: String,
    /** "1 rep". */
    val oneRep: String,
) {
    fun reps(n: Int): String = if (n == 1) oneRep else reps.format(Locale.ROOT, n)

    /** The signals that are on, joined: "Double-tap the screen or press your earphone button twice". */
    fun signals(on: Set<DoneSignal>): String {
        val parts = DoneSignal.entries.filter { it in on }.map {
            when (it) {
                DoneSignal.SCREEN -> signalScreen
                DoneSignal.BUTTON -> signalButton
                DoneSignal.TAP -> signalTap
            }
        }
        if (parts.isEmpty()) return signalTap
        return parts.drop(1).fold(parts.first()) { acc, p -> or.format(Locale.ROOT, acc, lowerFirst(p)) }
    }

    fun askDone(on: Set<DoneSignal>) = askDone.format(Locale.ROOT, signals(on))

    fun askStart(on: Set<DoneSignal>) = askStart.format(Locale.ROOT, signals(on))

    /** Every line in [KEYS] order. */
    fun all(): List<String> = listOf(
        intro, nextReps, nextRepsOne, nextTime, getInPosition, setOf, begin, moreN, lastOne, setDoneRest, setDone,
        getReady, askDone, askStart, signalScreen, signalButton, signalTap, or, paused, resumed, summary, reps, oneRep,
    )

    companion object {
        val English = GuideLines(
            intro = "%1\$s. %2\$d exercises.",
            nextReps = "Next: %1\$s. %2\$d sets of %3\$d.",
            nextRepsOne = "Next: %1\$s, %2\$s.",
            nextTime = "Next: %1\$s, %2\$s.",
            getInPosition = "Get into position.",
            setOf = "Set %1\$d of %2\$d.",
            begin = "Begin.",
            moreN = "%1\$d more.",
            lastOne = "Last one.",
            setDoneRest = "Set done, %1\$s. Rest %2\$s.",
            setDone = "Set done, %1\$s.",
            getReady = "Get ready.",
            askDone = "Done? %1\$s.",
            askStart = "Ready? %1\$s to start.",
            signalScreen = "Double-tap the screen",
            signalButton = "Press your earphone button twice",
            signalTap = "Tap the button on screen",
            or = "%1\$s or %2\$s",
            paused = "Paused.",
            resumed = "Resuming.",
            summary = "Workout complete: %1\$s. Well done.",
            reps = "%1\$d reps",
            oneRep = "1 rep",
        )

        /** The `voice_guide_*` string names, in field order (the resource parity test). */
        val KEYS = listOf(
            "voice_guide_intro", "voice_guide_next_reps", "voice_guide_next_reps_one", "voice_guide_next_time",
            "voice_guide_get_in_position", "voice_guide_set_of", "voice_guide_begin", "voice_guide_more_n",
            "voice_guide_last_one", "voice_guide_set_done_rest", "voice_guide_set_done", "voice_guide_get_ready",
            "voice_guide_ask_done", "voice_guide_ask_start", "voice_guide_signal_screen", "voice_guide_signal_button",
            "voice_guide_signal_tap", "voice_guide_or", "voice_guide_paused", "voice_guide_resumed", "voice_guide_summary",
            "voice_guide_reps", "voice_guide_one_rep",
        )

        fun of(texts: List<String>): GuideLines {
            require(texts.size == KEYS.size) { "need ${KEYS.size} lines, got ${texts.size}" }
            val t = texts
            return GuideLines(
                t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8], t[9], t[10], t[11], t[12], t[13], t[14], t[15], t[16],
                t[17], t[18], t[19], t[20], t[21], t[22],
            )
        }

        /** "Press…" → "press…" after "or" (Latin only; Devanagari has no case). */
        private fun lowerFirst(s: String): String =
            if (s.isNotEmpty() && s[0] in 'A'..'Z') s[0].lowercaseChar() + s.substring(1) else s
    }
}

/** How the user can say "done" without looking (critique R6, R7, R9): only the ones that are on are named. */
enum class DoneSignal {
    /** A double tap anywhere on the hands-free screen (Floor mode). */
    SCREEN,

    /** The earphone button, while Kinetry's media session is active (opt-in until the phone check). */
    BUTTON,

    /** The player's own buttons: no hands-free screen and no earphone buttons. */
    TAP,
}
