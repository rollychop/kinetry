package app.klabs.kinetry.core.cue

/**
 * The cue sounds, made by `tools/sounds/gen_sounds.py` (ours, no third-party licence) into
 * `res/raw/cue_<file>.ogg`. All in A major pentatonic (strong overtones too); [durationMs] is each file's exact length (a test
 * reads the OGGs and compares).
 */
enum class CueSound(val file: String, val durationMs: Long) {
    /** 3-2-1 before a rest, hold or block ends. */
    TICK("tick", 90),

    /** A hold, block or side starts. */
    GO("go", 340),

    /** A rest is over: the next set is ready. */
    REST_END("rest_end", 480),

    /** A set is logged. */
    SET_DONE("set_done", 520),

    /** Side 1 of a one-sided move is done: switch sides. */
    SIDE_SWITCH("side_switch", 320),

    /** A personal record on the summary. */
    PR("pr", 720),

    /** The session is complete. */
    FINISH("finish", 1200),

    /** Halfway through a long hold. */
    HALFWAY("halfway", 420),

    /** Breath guide: breathe in (Guided only). */
    INHALE("inhale", 1500),

    /** Breath guide: breathe out (Guided only). */
    EXHALE("exhale", 1500),
}

/** The haptic a cue carries, played on the View path (no VIBRATE permission; the phone's setting applies). */
enum class CueHaptic {
    NONE,

    /** CLOCK_TICK; Full haptics only. */
    TICK,

    /** CONFIRM. */
    CONFIRM,

    /** Two CLOCK_TICKs 120 ms apart (the side-switch sound has its two notes 120 ms apart too). */
    SIDE_SWITCH,

    /** REJECT. */
    REJECT,
}

/**
 * Priority, from the critique's table (R12). P0 lines play at their time whatever else happens; speech is
 * P1 to P3 and is spoken only when it fits.
 */
enum class CueLevel {
    /** Fixed-time: ticks, go, side switch, breath tones. */
    P0,

    /** Structural speech: pose name, switch sides, release, rest/next; camera rep counts and countdown. */
    P1,

    /** Information: duration, 10 s left; a camera fault (WARN) cue. */
    P2,

    /** Low: halfway, breath words, camera INFO cues. */
    P3,
}

/**
 * How a sound treats other apps' audio. Breath tones, halfway and lone ticks are [MIXED] (no focus: music
 * never moves for them). A countdown and what ends it, and set/finish sounds, are one [BURST]: focus is
 * taken once for the whole burst, so music ducks once instead of pumping.
 */
enum class CueFocus { MIXED, BURST }

/** How much the voice says (Settings → Sound & voice → Voice detail). */
enum class VoiceDetail {
    /** Counts, faults and structural lines only; no halfway bell. */
    MINIMAL,

    /** The default. */
    STANDARD,

    /** Adds breath tones on holds (and breath words, once the spoken yoga timer lands). */
    GUIDED,
}

/**
 * One cue on the timeline. [id] is stable for the moment it stands for (the same rest end always has the
 * same id), so a re-plan never plays it twice and the state change that follows it doesn't either.
 *
 * @property sound the tone, if any. For speech, [fallback] is the tone a P1 line becomes when it can't be said.
 * @property text spoken words (always flushing), if any.
 * @property burstStartMs/burstEndMs for a [CueFocus.BURST] cue: the whole burst's span (no speech inside it).
 * @property spanMs for a spoken line: how long it takes to say (so breath tones keep clear of it).
 */
data class PlannedCue(
    val id: String,
    val atMs: Long,
    val level: CueLevel = CueLevel.P0,
    val sound: CueSound? = null,
    val text: String? = null,
    val fallback: CueSound? = null,
    val haptic: CueHaptic = CueHaptic.NONE,
    val focus: CueFocus = CueFocus.MIXED,
    val burstStartMs: Long? = null,
    val burstEndMs: Long? = null,
    val spanMs: Long = 0,
) {
    /** When the cue's own sound (or spoken line) ends. */
    val endMs: Long get() = atMs + maxOf(sound?.durationMs ?: 0, spanMs)
}
