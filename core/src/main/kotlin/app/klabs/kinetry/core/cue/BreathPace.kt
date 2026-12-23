package app.klabs.kinetry.core.cue

/**
 * The breath guide's pace (guided-mode critique R12): one source for the dot, the breath sound and the words.
 * Presets 4·6 (the default, the old fixed cycle), 4·4 and 5·5; a custom pace is in 3–8 s, out 3–10 s, in
 * 0.5 s steps, and a cycle of at most 16 s. No breath holds, no names for the presets and no claims about
 * what a pace does: the copy only says to follow your own breath if the pace doesn't suit you.
 */
data class BreathPace(val inMs: Long, val outMs: Long) {
    val cycleMs: Long get() = inMs + outMs

    /** "4 · 6": seconds in and out, as the setting shows them. */
    fun label(): String = "${secs(inMs)} · ${secs(outMs)}"

    /** The stored form: "4000/6000". */
    fun encode(): String = "$inMs/$outMs"

    companion object {
        val DEFAULT = BreathPace(4_000, 6_000)
        val PRESETS = listOf(DEFAULT, BreathPace(4_000, 4_000), BreathPace(5_000, 5_000))

        const val MIN_IN_MS = 3_000L
        const val MAX_IN_MS = 8_000L
        const val MIN_OUT_MS = 3_000L
        const val MAX_OUT_MS = 10_000L
        const val MAX_CYCLE_MS = 16_000L
        const val STEP_MS = 500L

        /**
         * A pace inside the limits: each phase snapped to 0.5 s and clamped, and the out-breath shortened when
         * the cycle would pass 16 s.
         */
        fun of(inMs: Long, outMs: Long): BreathPace {
            val i = snap(inMs).coerceIn(MIN_IN_MS, MAX_IN_MS)
            val o = snap(outMs).coerceIn(MIN_OUT_MS, MAX_OUT_MS).coerceAtMost(MAX_CYCLE_MS - i)
            return BreathPace(i, o)
        }

        /** [encode]'s text back; anything broken is the default. */
        fun decode(text: String?): BreathPace {
            val parts = text?.split('/') ?: return DEFAULT
            val i = parts.getOrNull(0)?.toLongOrNull() ?: return DEFAULT
            val o = parts.getOrNull(1)?.toLongOrNull() ?: return DEFAULT
            return of(i, o)
        }

        private fun snap(ms: Long): Long = (ms + STEP_MS / 2) / STEP_MS * STEP_MS

        private fun secs(ms: Long): String = if (ms % 1000 == 0L) "${ms / 1000}" else "${ms / 1000}.${ms % 1000 / 100}"
    }
}

/** Settings → Sound & voice → Breath guide (critique R11, R13). */
enum class BreathStyle {
    /** Air on earphones, Air + tone on the phone's speaker (the default for new installs). */
    AUTO,

    /** A soft filtered-noise swell, 350 → 850 Hz: for earphones. */
    AIR,

    /** Air moved up to 600 → 1,600 Hz with a quiet tone gliding under it: for a phone speaker. */
    AIR_TONE,

    /** The bowl tones at each turn (the old Guided breath guide). */
    BELL,

    OFF,
    ;

    /** What plays on [route]: [AUTO] picks by the output. */
    fun resolve(route: AudioRoute): BreathStyle = if (this == AUTO) (if (route == AudioRoute.SPEAKER) AIR_TONE else AIR) else this

    /** True for the two Air sounds (a bed of sound, not tones on the plan). */
    val isAir: Boolean get() = this == AIR || this == AIR_TONE || this == AUTO
}

/** Where the phone's sound goes, as far as the breath sound cares. */
enum class AudioRoute { SPEAKER, HEADPHONES }

/** The hands-free tempo count for rep sets without the camera (research §2.2). */
enum class Tempo(val repMs: Long) {
    /** 2 s down, 1 s up. */
    NORMAL(3_000),

    /** 3 s down, 1 s up. */
    SLOW(4_000),
}
