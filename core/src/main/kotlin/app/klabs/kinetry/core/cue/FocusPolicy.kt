package app.klabs.kinetry.core.cue

/** The phone's audio as the cue policy sees it (Android's AudioManager in the app, a fake in tests). */
interface AudioPort {
    /** True during a call, a ringing call or a VoIP call (`AudioManager.mode` is not NORMAL). */
    val inCall: Boolean

    /** True when the user asked for quiet cues on silent and the ringer is on silent or vibrate. */
    val quietForRinger: Boolean get() = false

    /** Asks for transient, may-duck focus; true when granted. */
    fun requestFocus(): Boolean

    fun abandonFocus()
}

/** What a sound or line is, for the focus policy. */
enum class AudioUse { MIXED, BURST, SPEECH }

/**
 * Whether a cue may be heard, and when to hold audio focus (critique R9).
 * - Nothing audible during a call (and nothing when focus is refused): haptics and the screen carry the cue.
 * - [AudioUse.MIXED] sounds take no focus, so music never moves for a breath tone or a lone tick.
 * - Bursts and speech take `GAIN_TRANSIENT_MAY_DUCK` once and keep it for [HYSTERESIS_MS] after they end,
 *   and for as long as the next focused cue is at most [LOOKAHEAD_MS] away: music ducks once for a
 *   3-2-1-go and comes back once, instead of riding up and down.
 */
class FocusPolicy(private val port: AudioPort) {
    var holding: Boolean = false
        private set
    private var holdUntil = 0L

    /** May a cue of [use], ending at [endsAt], be heard now? Takes or extends focus for bursts and speech. */
    fun allow(use: AudioUse, now: Long, endsAt: Long): Boolean {
        if (port.inCall || port.quietForRinger) {
            release()
            return false
        }
        if (use == AudioUse.MIXED) return true
        if (!holding) {
            if (!port.requestFocus()) return false
            holding = true
        }
        holdUntil = maxOf(holdUntil, endsAt + HYSTERESIS_MS)
        return true
    }

    /** Gives focus back once the hold has run out and no focused cue is near ([nextFocusedAt]). */
    fun tick(now: Long, nextFocusedAt: Long?) {
        if (!holding) return
        if (port.inCall) return release()
        if (now < holdUntil) return
        if (nextFocusedAt != null && nextFocusedAt - now in 0..LOOKAHEAD_MS) return
        release()
    }

    /** Another app took the focus for good (or the screen went away): stop holding it. */
    fun release() {
        if (holding) port.abandonFocus()
        holding = false
        holdUntil = 0L
    }

    /** The system took our focus away (a call, another app's transient): we no longer hold it. */
    fun lost() {
        holding = false
        holdUntil = 0L
    }

    companion object {
        const val HYSTERESIS_MS = 2_500L
        const val LOOKAHEAD_MS = 3_000L
    }
}
