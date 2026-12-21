package app.klabs.kinetry.core.coach

/** Cue priority, highest first. The [CueArbiter] shows the highest-priority eligible cue. */
enum class CuePriority { SAFETY, DEPTH, TEMPO, ALIGNMENT, INFO }

/**
 * A coaching cue. [key] is stable (the app maps it to an Android string resource, e.g. for Hindi);
 * [text] is the English default (the full sentence, for the explainer and the summary); [short] is the
 * 2–4-word imperative shown on the live camera screen and spoken (B8), when it differs from [text].
 */
data class Cue(val key: String, val text: String, val priority: CuePriority, val short: String? = null) {
    /** The live words: [short] when there is one, else [text]. */
    val live: String get() = short ?: text
}

/** The fixed cues the built-in rep and hold checks use. Yoga cues come from the content data instead. */
enum class CueKey(val key: String, val text: String, val priority: CuePriority, val short: String = text) {
    LOOKS_GOOD("cue.looks_good", "Looks good", CuePriority.INFO),

    /** A joint the exercise needs isn't visible enough (shown by [CoachSession]). */
    KEEP_IN_VIEW("cue.keep_in_view", "Keep your whole body visible", CuePriority.INFO, "Keep body in view"),

    /** The user isn't in the exercise's start posture (e.g. standing during push-ups); shown, not spoken. */
    GET_READY("cue.get_ready", "Get into the start position", CuePriority.INFO, "Get into position"),

    // Safety
    HIPS_SAG("cue.hips_sag", "Lift your hips in line", CuePriority.SAFETY, "Hips up in line"),
    DONT_ARCH("cue.dont_arch", "Don't arch your back", CuePriority.SAFETY),

    // Depth / range
    GO_LOWER("cue.go_lower", "Go a bit lower", CuePriority.DEPTH),
    STAND_TALL("cue.stand_tall", "Stand all the way up", CuePriority.DEPTH, "Stand up tall"),
    CHEST_LOWER("cue.chest_lower", "Chest closer to the floor", CuePriority.DEPTH, "Chest lower"),
    STRAIGHTEN_ARMS("cue.straighten_arms", "Straighten your arms", CuePriority.DEPTH),
    BACK_KNEE_LOWER("cue.back_knee_lower", "Drop your back knee", CuePriority.DEPTH),
    HIPS_HIGHER("cue.hips_higher", "Lift your hips higher", CuePriority.DEPTH),
    HANDS_OVERHEAD("cue.hands_overhead", "Hands all the way up", CuePriority.DEPTH, "Hands fully up"),
    FEET_WIDER("cue.feet_wider", "Jump your feet wider", CuePriority.DEPTH),

    // Tempo
    SLOW_DOWN("cue.slow_down", "Slow it down", CuePriority.TEMPO),

    // Alignment
    CHEST_UP("cue.chest_up", "Chest up", CuePriority.ALIGNMENT),
    HEELS_DOWN("cue.heels_down", "Keep heels down", CuePriority.ALIGNMENT),
    HIPS_HIGH("cue.hips_high", "Lower your hips in line", CuePriority.ALIGNMENT, "Hips down in line"),
    STACK_SHOULDERS("cue.stack_shoulders", "Shoulders over elbows", CuePriority.ALIGNMENT),
    FOREARMS_DOWN("cue.forearms_down", "Lower onto your forearms", CuePriority.ALIGNMENT),
    STAY_TALL("cue.stay_tall", "Stay tall", CuePriority.ALIGNMENT),
    LONGER_STEP("cue.longer_step", "Take a longer step", CuePriority.ALIGNMENT),
    FEET_FURTHER("cue.feet_further", "Walk your feet out", CuePriority.ALIGNMENT),
    HEELS_CLOSER("cue.heels_closer", "Heels closer to hips", CuePriority.ALIGNMENT);

    /** This key as a [Cue]. */
    val cue: Cue get() = Cue(key, text, priority, short.takeIf { it != text })

    companion object {
        /** The [CueKey] with this stable key, or null (e.g. a data-driven yoga cue). */
        fun fromKey(key: String): CueKey? = byKey[key]

        private val byKey = entries.associateBy { it.key }
    }
}
