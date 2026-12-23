package app.klabs.kinetry.core.cue

import java.util.Locale

/**
 * The spoken yoga timer's words in one language (critique M-V, §21). `%1$s` is a spoken pose name, `%1$d`
 * whole seconds. The app reads them from `voice_yoga_*` strings; [English] is the same text in code, for
 * a Hindi session whose phone has no Hindi voice (the English voice then says the English lines, as the
 * camera coach does) and for tests. A test checks the two stay identical.
 */
data class HoldLines(
    /** "Tree pose." */
    val pose: String,
    /** "Hold for 30 seconds." */
    val holdFor: String,
    val halfway: String,
    val tenLeft: String,
    val switchSides: String,
    /** A shorter "switch sides" for a side switch too short for the full line. */
    val switchShort: String,
    val release: String,
    /** "Next up: Cobra pose." */
    val nextUp: String,
    val breatheIn: String,
    val breatheOut: String,
    val done: String,
) {
    fun pose(name: String) = pose.format(Locale.ROOT, name)

    fun holdFor(sec: Int) = holdFor.format(Locale.ROOT, sec)

    fun nextUp(name: String) = nextUp.format(Locale.ROOT, name)

    companion object {
        val English = HoldLines(
            pose = "%1\$s.",
            holdFor = "Hold for %1\$d seconds.",
            halfway = "Halfway.",
            tenLeft = "10 seconds left.",
            switchSides = "Switch sides.",
            switchShort = "Other side.",
            release = "And release.",
            nextUp = "Next up: %1\$s.",
            breatheIn = "Breathe in.",
            breatheOut = "Breathe out.",
            done = "Well done. Today's practice is complete.",
        )

        /** The `voice_yoga_*` string names, in [HoldLines] field order (the resource parity test). */
        val KEYS = listOf(
            "voice_yoga_pose", "voice_yoga_hold_for", "voice_yoga_halfway", "voice_yoga_ten_left",
            "voice_yoga_switch_sides", "voice_yoga_switch_short", "voice_yoga_release", "voice_yoga_next_up",
            "voice_yoga_breathe_in", "voice_yoga_breathe_out", "voice_yoga_done",
        )

        /** Builds lines from strings in [KEYS] order. */
        fun of(texts: List<String>): HoldLines {
            require(texts.size == KEYS.size) { "need ${KEYS.size} lines, got ${texts.size}" }
            val t = texts
            return HoldLines(t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8], t[9], t[10])
        }
    }

    /** The lines in [KEYS] order. */
    fun all(): List<String> = listOf(pose, holdFor, halfway, tenLeft, switchSides, switchShort, release, nextUp, breatheIn, breatheOut, done)
}

/**
 * What the player needs to speak a hold: the words, each move's spoken name, and how long a line takes to
 * say (measured once per voice, else estimated: [SpeechLengths]). Null in the plan when the voice is off,
 * so a sounds-only session sounds exactly as before (the M-S golden timelines).
 */
class HoldVoice(
    val lines: HoldLines,
    /** The spoken name of an exercise ([app.klabs.kinetry.core.content.SpokenNames]); null says no name. */
    val name: (exerciseId: String) -> String?,
    val lengthMs: (String) -> Long = { SpeechEstimate.ms(it) },
)

/**
 * Which voice a session speaks with, in order (critique R20): the app's language offline → the English
 * offline voice saying the English lines → no voice (tones and haptics only). Never two languages in one
 * session: the choice is made once, when the engine starts.
 */
enum class VoiceMode {
    /** The app's own language. */
    OWN,

    /** The phone has no voice for the app's language: English words, English voice. */
    ENGLISH,

    /** No working engine or no usable voice: tones, haptics and captions only. */
    TONES,
    ;

    companion object {
        /**
         * @param engineOk the engine started.
         * @param own a usable offline voice (or the engine's word that the language is installed) for the app's language.
         * @param english the same for English.
         * @param appEnglish the app's language is English (no second step to fall to).
         */
        fun choose(engineOk: Boolean, own: Boolean, english: Boolean, appEnglish: Boolean): VoiceMode = when {
            !engineOk -> TONES
            own -> OWN
            !appEnglish && english -> ENGLISH
            else -> TONES
        }
    }
}

/**
 * How long each spoken line takes with the voice in use (critique R13). Lines are measured once per
 * (engine, voice, rate, text) by rendering them to a file (`synthesizeToFile`) and reading its length;
 * until a line is measured, the chars-per-second estimate stands in. The key changes when the voice or
 * the rate does, so an old measurement is never used for a new voice.
 */
class SpeechLengths(private val estimate: (String, Float) -> Long = { t, r -> SpeechEstimate.ms(t, r) }) {
    private val measured = HashMap<String, Long>()

    /** "engine|voice"; set when the engine has started. */
    var voice: String = ""

    /** The speech rate in use (1 = the engine's normal speed). */
    var rate: Float = 1f

    private fun key(text: String) = "$voice|${"%.2f".format(Locale.ROOT, rate)}|$text"

    /** The line's length: measured plus the engine's start-up latency, else the estimate at [rate]. */
    fun lengthMs(text: String): Long = measured[key(text)]?.let { it + SpeechEstimate.LATENCY_MS } ?: estimate(text, rate)

    fun isMeasured(text: String): Boolean = key(text) in measured

    /** Records a line's rendered length (ms of audio). Nonsense (0, negative, over a minute) is ignored. */
    fun put(text: String, audioMs: Long) {
        if (audioMs in 1..MAX_MS) measured[key(text)] = audioMs
    }

    /** The lines of [texts] not yet measured for this voice and rate, without repeats. */
    fun missing(texts: Collection<String>): List<String> = texts.filter { it.isNotBlank() && !isMeasured(it) }.distinct()

    /** Every measurement, one `key<TAB>ms` per line (kept in the app's cache between sessions). */
    fun save(): String = measured.entries.joinToString("\n") { "${it.key.replace('\t', ' ').replace('\n', ' ')}\t${it.value}" }

    /** Reads [save]'s text back; broken lines are skipped. */
    fun load(text: String) {
        for (line in text.lineSequence()) {
            val tab = line.lastIndexOf('\t')
            if (tab <= 0) continue
            val ms = line.substring(tab + 1).toLongOrNull() ?: continue
            if (ms in 1..MAX_MS) measured[line.substring(0, tab)] = ms
        }
    }

    val size: Int get() = measured.size

    companion object {
        const val MAX_MS = 60_000L
    }
}

/** The length of a WAV file's audio, read from its header (what `synthesizeToFile` writes). */
object WavLength {
    /**
     * @param head the file's first bytes (at least its header; 256 is plenty for an engine's file).
     * @param fileSize the whole file's size, used when the data chunk says 0 or more than the file holds
     *   (some engines write the header before they know the length).
     * @return the audio length in ms, or null when this is not a PCM WAV.
     */
    fun ms(head: ByteArray, fileSize: Long): Long? {
        if (head.size < 12 || ascii(head, 0) != "RIFF" || ascii(head, 8) != "WAVE") return null
        var p = 12
        var byteRate = 0L
        while (p + 8 <= head.size) {
            val id = ascii(head, p)
            val size = le32(head, p + 4)
            if (id == "fmt " && p + 20 <= head.size) {
                byteRate = le32(head, p + 16)
            } else if (id == "data") {
                if (byteRate <= 0) return null
                val start = p + 8L
                val inFile = (fileSize - start).coerceAtLeast(0)
                val bytes = if (size <= 0 || size > inFile) inFile else size
                return bytes * 1000 / byteRate
            }
            p += 8 + size.toInt().coerceAtLeast(0) + (size.toInt() and 1)
        }
        return null
    }

    private fun ascii(b: ByteArray, at: Int): String =
        if (at + 4 > b.size) "" else String(b, at, 4, Charsets.US_ASCII)

    private fun le32(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)
}

/**
 * The TalkBack and voice rules of the player (critique R19), pure so they can be tested. With TalkBack on
 * and our voice speaking, our voice is the announcer: the timer has no live region (no double speech),
 * and the voice detail is Minimal unless the user picked one.
 */
object VoiceRules {
    fun detail(chosen: VoiceDetail, userPicked: Boolean, talkBack: Boolean): VoiceDetail =
        if (talkBack && !userPicked) VoiceDetail.MINIMAL else chosen

    /** True when the rest dial should announce itself to TalkBack (a polite live region). */
    fun liveTimer(talkBack: Boolean, voiceSpeaks: Boolean): Boolean = !(talkBack && voiceSpeaks)

    /** The yoga speech rate (R17): calm, 0.95 in English and 0.9 in Hindi, times the user's speed (0.7–1.3). */
    fun yogaRate(language: String, userPercent: Int): Float {
        val base = if (language == "hi") 0.9f else 0.95f
        return base * (userPercent.coerceIn(MIN_RATE, MAX_RATE) / 100f)
    }

    const val MIN_RATE = 70
    const val MAX_RATE = 130
}
