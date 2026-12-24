package app.klabs.kinetry.core.cue

import java.util.Locale

/**
 * The spoken yoga timer's words in one language (critique M-V, §21). `%1$s` is a spoken pose name or a
 * spoken length, `%1$d` a whole number. The app reads them from `voice_yoga_*` strings; [English] is the
 * same text in code, for a Hindi session whose phone has no Hindi voice (the English voice then says the
 * English lines, as the camera coach does) and for tests. A test checks the two stay identical.
 */
data class HoldLines(
    /** "Tree pose." */
    val pose: String,
    /** "Hold for %1$s." with a spoken length ([length]): "Hold for 30 seconds.", "Hold for 5 minutes." */
    val holdFor: String,
    val halfway: String,
    val tenLeft: String,
    val switchSides: String,
    /** A shorter "switch sides" for a side switch too short for the full line. */
    val switchShort: String,
    val release: String,
    /** "Next up: Plank." Any next move (Hindi: a neutral "अगला:"). */
    val nextUp: String,
    val breatheIn: String,
    val breatheOut: String,
    val done: String,
    /** "Next up: Cobra pose." when the next move is a yoga pose (Hindi: "अगला आसन:"). */
    val nextUpPose: String,
    /** "%1$d seconds" (2 and more). */
    val seconds: String,
    /** "1 second". */
    val oneSecond: String,
    /** "%1$d minutes" (2 and more). */
    val minutes: String,
    /** "1 minute". */
    val oneMinute: String,
) {
    fun pose(name: String) = pose.format(Locale.ROOT, name)

    /** "Hold for 30 seconds." / "Hold for 5 minutes." / "Hold for 1 minute 30 seconds." */
    fun holdFor(sec: Int) = holdFor.format(Locale.ROOT, length(sec))

    /** A hold's length as said: seconds under a minute, else minutes and any seconds left over. */
    fun length(sec: Int): String {
        val s = sec.coerceAtLeast(1)
        fun secs(n: Int) = if (n == 1) oneSecond else seconds.format(Locale.ROOT, n)
        if (s < 60) return secs(s)
        val m = s / 60
        val r = s % 60
        val mins = if (m == 1) oneMinute else minutes.format(Locale.ROOT, m)
        return if (r == 0) mins else mins + " " + secs(r)
    }

    /** The next move's line: [nextUpPose] for a yoga pose, else the neutral [nextUp]. */
    fun nextUp(name: String, isPose: Boolean = false) = (if (isPose) nextUpPose else nextUp).format(Locale.ROOT, name)

    companion object {
        val English = HoldLines(
            pose = "%1\$s.",
            holdFor = "Hold for %1\$s.",
            halfway = "Halfway.",
            tenLeft = "10 seconds left.",
            switchSides = "Switch sides.",
            switchShort = "Other side.",
            release = "And release.",
            nextUp = "Next up: %1\$s.",
            breatheIn = "Breathe in.",
            breatheOut = "Breathe out.",
            done = "Well done. Today's practice is complete.",
            nextUpPose = "Next up: %1\$s.",
            seconds = "%1\$d seconds",
            oneSecond = "1 second",
            minutes = "%1\$d minutes",
            oneMinute = "1 minute",
        )

        /** The `voice_yoga_*` string names, in [HoldLines] field order (the resource parity test). */
        val KEYS = listOf(
            "voice_yoga_pose", "voice_yoga_hold_for", "voice_yoga_halfway", "voice_yoga_ten_left",
            "voice_yoga_switch_sides", "voice_yoga_switch_short", "voice_yoga_release", "voice_yoga_next_up",
            "voice_yoga_breathe_in", "voice_yoga_breathe_out", "voice_yoga_done", "voice_yoga_next_up_pose",
            "voice_yoga_seconds", "voice_yoga_one_second", "voice_yoga_minutes", "voice_yoga_one_minute",
        )

        /** Builds lines from strings in [KEYS] order. */
        fun of(texts: List<String>): HoldLines {
            require(texts.size == KEYS.size) { "need ${KEYS.size} lines, got ${texts.size}" }
            val t = texts
            return HoldLines(t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8], t[9], t[10], t[11], t[12], t[13], t[14], t[15])
        }
    }

    /** The lines in [KEYS] order. */
    fun all(): List<String> = listOf(
        pose, holdFor, halfway, tenLeft, switchSides, switchShort, release, nextUp, breatheIn, breatheOut, done,
        nextUpPose, seconds, oneSecond, minutes, oneMinute,
    )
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
    /** True when the exercise is a yoga pose (Hindi says "अगला आसन" only for one). */
    val isPose: (exerciseId: String) -> Boolean = { false },
    /** The hands-free guide's session lines (Guide level Full, or Ask prompts); null: none (today's voice). */
    val guide: GuideLines? = null,
)

/**
 * Every fixed line a session can say, for measuring their lengths up front (R13), the coming hold's own
 * lines first (from [cursor]: its opening, then the lines every hold shares, then its release and the
 * next move), then the later holds, then the earlier ones (code review M1). Uses the same length helper
 * as the plan ([PlayerCuePlan.spokenHoldSec]), so a measured line is the very line said (L7).
 */
fun HoldVoice.sessionLines(entries: List<app.klabs.kinetry.core.log.PlayerEntry>, cursor: Int = 0): List<String> {
    val l = lines
    val out = LinkedHashSet<String>()
    val order = entries.indices.let { all -> all.filter { it >= cursor } + all.filter { it < cursor } }
    val holds = order.filter { entries[it].kind == app.klabs.kinetry.core.log.WorkKind.HOLD }
    val shared = listOf(l.halfway, l.tenLeft, l.breatheIn, l.breatheOut, l.switchSides, l.switchShort, l.release)
    for ((n, i) in holds.withIndex()) {
        val e = entries[i]
        val pose = name(e.exerciseId)?.takeIf { it.isNotBlank() }?.let { l.pose(it) }
        if (pose != null) {
            out += pose + " " + l.holdFor(PlayerCuePlan.spokenHoldSec(e))
            out += pose
        }
        if (n == 0) out += shared
        val next = entries.getOrNull(i + 1)?.takeIf { it.exerciseId != e.exerciseId }
        val nextName = next?.let { name(it.exerciseId) }?.takeIf { it.isNotBlank() }
        if (nextName != null) out += l.release + " " + l.nextUp(nextName, isPose(next.exerciseId))
    }
    if (holds.isNotEmpty()) {
        out += shared
        out += l.release + " " + l.done
    }
    return out.toList()
}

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
    /** Oldest first: a line measured or used again moves to the end, so [save] keeps the newest. */
    private val measured = LinkedHashMap<String, Long>()

    /** "engine|voice"; set when the engine has started. */
    var voice: String = ""

    /** The speech rate in use (1 = the engine's normal speed). */
    var rate: Float = 1f

    private fun key(text: String, voice: String = this.voice, rate: Float = this.rate) =
        "$voice|${"%.2f".format(Locale.ROOT, rate)}|$text"

    /** The line's length: measured plus the engine's start-up latency, else the estimate at [rate]. */
    fun lengthMs(text: String): Long = measured[key(text)]?.let { it + SpeechEstimate.LATENCY_MS } ?: estimate(text, rate)

    fun isMeasured(text: String): Boolean = key(text) in measured

    /**
     * Records a line's rendered length (ms of audio) for [voice] at [rate] (the ones it was rendered with,
     * which may differ from the current ones if the speed changed meanwhile). Nonsense (0, negative, over a
     * minute) is ignored.
     */
    fun put(text: String, audioMs: Long, voice: String = this.voice, rate: Float = this.rate) {
        if (audioMs !in 1..MAX_MS) return
        val k = key(text, voice, rate)
        measured.remove(k)
        measured[k] = audioMs
    }

    /** The lines of [texts] not yet measured for this voice and rate, without repeats, in [texts]' order. */
    fun missing(texts: Collection<String>): List<String> = texts.filter { it.isNotBlank() && !isMeasured(it) }.distinct()

    /**
     * The newest [max] measurements, one `key<TAB>ms` per line (kept in the app's cache between sessions;
     * bounded, so many voices and speeds never grow the file without end: code review L4).
     */
    fun save(max: Int = MAX_SAVED): String =
        measured.entries.toList().takeLast(max).joinToString("\n") { "${it.key.replace('\t', ' ').replace('\n', ' ')}\t${it.value}" }

    /** Reads [save]'s text back; broken lines are skipped. Lines measured this session stay the newest. */
    fun load(text: String) {
        val now = LinkedHashMap(measured)
        measured.clear()
        for (line in text.lineSequence()) {
            val tab = line.lastIndexOf('\t')
            if (tab <= 0) continue
            val ms = line.substring(tab + 1).toLongOrNull() ?: continue
            if (ms in 1..MAX_MS) measured[line.substring(0, tab)] = ms
        }
        for ((k, v) in now) {
            measured.remove(k)
            measured[k] = v
        }
    }

    val size: Int get() = measured.size

    companion object {
        const val MAX_MS = 60_000L

        /** Kept between sessions: about six sessions' lines in two languages. */
        const val MAX_SAVED = 500
    }
}

/**
 * Which line the measurer renders next (critique R13; code review M1, M2), kept pure so it can be tested.
 * Lines go one at a time, in the order given (the coming hold's own lines first), and only while the
 * player is quiet: no line said and none due soon, since every app's lines share the engine's one
 * synthesis thread. A render that never reports back is given up after [watchdogMs]; an error moves on.
 */
class MeasureQueue(private val maxLines: Int = MAX_LINES, private val watchdogMs: Long = WATCHDOG_MS) {
    private val queue = ArrayDeque<String>()

    /** The line being rendered, or null. */
    var current: String? = null
        private set
    private var startedAt = 0L

    /** Lines finished (measured or not) since [takeBatch] was last true. */
    private var done = 0

    /** Replaces what is waiting with [lines] (in order); the line being rendered carries on. */
    fun set(lines: List<String>) {
        queue.clear()
        lines.asSequence().filter { it != current }.distinct().take(maxLines).forEach { queue.addLast(it) }
    }

    /** The line to render now, or null: one is still rendering, none is left, or the player isn't [quiet]. */
    fun next(now: Long, quiet: Boolean): String? {
        if (current != null || !quiet) return null
        val t = queue.removeFirstOrNull() ?: return null
        current = t
        startedAt = now
        return t
    }

    /** [text]'s render ended (done, failed or refused); false when it isn't the current one (a late callback). */
    fun finished(text: String): Boolean {
        if (current != text) return false
        current = null
        done++
        return true
    }

    /** True (once) when the current render has run past the watchdog: it is dropped and the queue moves on. */
    fun timedOut(now: Long): Boolean {
        if (current == null || now - startedAt < watchdogMs) return false
        current = null
        done++
        return true
    }

    /** Nothing waiting and nothing rendering. */
    val idle: Boolean get() = queue.isEmpty() && current == null

    val waiting: Int get() = queue.size

    /**
     * True when a batch of lines has finished: every [BATCH] lines, and when the queue runs dry. The player
     * then re-plans once with the new lengths (code review L3).
     */
    fun takeBatch(): Boolean {
        if (done == 0 || (done < BATCH && !idle)) return false
        done = 0
        return true
    }

    fun clear() {
        queue.clear()
        current = null
        done = 0
    }

    companion object {
        /** A session never needs more; a cap keeps a huge custom plan from rendering for minutes. */
        const val MAX_LINES = 80
        const val WATCHDOG_MS = 5_000L
        const val BATCH = 8

        /** No line may be due within this long when a render starts (a render takes 0.3–1 s on a slow phone). */
        const val QUIET_WINDOW_MS = 3_000L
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
        // Long offsets: a chunk size near 2^31 would overflow an Int and point back into the header.
        var p = 12L
        var byteRate = 0L
        while (p + 8 <= head.size) {
            val at = p.toInt()
            val id = ascii(head, at)
            val size = le32(head, at + 4)
            if (id == "fmt " && p + 20 <= head.size) {
                byteRate = le32(head, at + 16)
            } else if (id == "data") {
                if (byteRate <= 0) return null
                val start = p + 8L
                val inFile = (fileSize - start).coerceAtLeast(0)
                val bytes = if (size <= 0 || size > inFile) inFile else size
                return bytes * 1000 / byteRate
            }
            p += 8 + size + (size and 1)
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

    /**
     * The camera coach's rate: counts at [COUNT_RATE] keep up with reps; a coached hold speaks at the yoga
     * rate (R17, code review M3). [spokenLanguage]: the voice's language (English after a fallback).
     */
    fun coachRate(hold: Boolean, spokenLanguage: String, userPercent: Int): Float =
        if (hold) yogaRate(spokenLanguage, userPercent) else COUNT_RATE * (userPercent.coerceIn(MIN_RATE, MAX_RATE) / 100f)

    /** The camera coach's counting rate, before the user's speed. */
    const val COUNT_RATE = 1.05f

    /**
     * The yoga speech rate (R17): calm, 0.95 in English and 0.9 in Hindi, times the user's speed (0.7–1.3).
     * [language] is the voice's language: a Hindi session that fell back to English speaks at 0.95 (L1).
     */
    fun yogaRate(language: String, userPercent: Int): Float {
        val base = if (language == "hi") 0.9f else 0.95f
        return base * (userPercent.coerceIn(MIN_RATE, MAX_RATE) / 100f)
    }

    const val MIN_RATE = 70
    const val MAX_RATE = 130
}
