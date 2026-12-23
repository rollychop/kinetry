package app.klabs.kinetry.camera

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.klabs.kinetry.R
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.cue.VoiceMode
import java.util.Locale

/** A text-to-speech engine as the [CueSpeaker] uses it (Android's TextToSpeech in the app, a fake in tests). */
interface SpeechEngine {
    /** True once the engine is ready to speak. */
    val ready: Boolean

    /** True when the phone has no working text-to-speech: cues are then shown and felt, never heard. */
    val failed: Boolean get() = false

    /** Speaks [text] now, cutting off whatever is being said (never queued behind it). */
    fun speakNow(text: String)

    /** Stops speaking. */
    fun stop()

    /** Frees the engine. */
    fun shutdown()

    /** 0 to 1: how loud each line is said (Settings → Cue volume), within the media volume. */
    var volume: Float
        get() = 1f
        set(value) {}

    /** Told when the latest line really starts and ends (from the engine's thread); null for none. */
    var listener: SpeechListener?
        get() = null
        set(value) {}

    /** The id of the line said last ("" once stopped), to tell a late start or end of an older line apart. */
    val latestUtterance: String get() = ""
}

/**
 * When the latest line starts being heard and when it ends (done, stopped or failed), with that line's
 * utterance id. Any thread: a callback can reach the main thread after a newer line was said, so the
 * receiver compares [utteranceId] with [SpeechEngine.latestUtterance] there.
 */
interface SpeechListener {
    fun started(utteranceId: String)

    fun ended(utteranceId: String)
}

/**
 * Speaks camera cues. Exactly the cue's words (the caller passes the on-screen text), always flushing
 * what is being said so a backlog can never build up, and only while voice cues are on. Cues that come
 * before the engine is ready are dropped, not saved for later: a late cue is a wrong cue.
 */
class CueSpeaker(private val engine: SpeechEngine, enabled: Boolean) {
    /** Voice cues setting (the screen's toggle too). Turning it off stops speech at once. */
    var enabled: Boolean = enabled
        set(v) {
            field = v
            if (!v) engine.stop()
        }

    /** True when a line said now would be spoken (voice on, engine ready). */
    val ready: Boolean get() = enabled && engine.ready

    /** Words spoken last (for tests and the debug overlay). */
    var lastSpoken: String? = null
        private set

    /** Speaks [text] if voice is on and the engine is ready; returns true when it was spoken. */
    fun say(text: String): Boolean {
        if (!enabled || text.isBlank() || !engine.ready) return false
        engine.speakNow(text)
        lastSpoken = text
        return true
    }

    fun stop() = engine.stop()

    fun shutdown() = engine.shutdown()

    /** The cue volume the voice is said at (0 to 1). */
    var volume: Float
        get() = engine.volume
        set(v) {
            engine.volume = v
        }

    /** Hears when each latest line starts and ends (the cue scheduler's speech timing). */
    var listener: SpeechListener?
        get() = engine.listener
        set(v) {
            engine.listener = v
        }

    /** The utterance id of the line said last ("" once stopped). */
    val latestUtterance: String get() = engine.latestUtterance
}

/**
 * Short spoken lines for rep counts and countdowns: the count comes first (so it never lags the rep),
 * then at most a word or two. Uses the same English fallback rule as [app.klabs.kinetry.ui.CueText]
 * when the phone has no voice for the app's language. Which line is said when is [RepCadence]'s job.
 */
data class RepTalk(
    val go: String,
    val start: String,
    val halfway: String,
    val twoLeft: String,
    val oneLeft: String,
    val done: String,
    val bonus: String,
    val cheers: List<String>,
) {
    companion object {
        /** How long a spoken rep count shields itself from low-priority INFO cues like "Looks good". */
        const val REP_SPEECH_GUARD_MS = 1_800L

        /** True when a cue should be spoken now (never lets INFO cues cut off a fresh rep count). */
        fun shouldSpeakCue(priority: CuePriority, nowMs: Long, lastRepSpokenMs: Long): Boolean =
            priority != CuePriority.INFO || lastRepSpokenMs == 0L || nowMs - lastRepSpokenMs >= REP_SPEECH_GUARD_MS

        val English = RepTalk(
            go = "Go",
            start = "%1\$d, let's go",
            halfway = "%1\$d, halfway",
            twoLeft = "%1\$d. Two more",
            oneLeft = "%1\$d. One more",
            done = "%1\$d. Set done",
            bonus = "%1\$d, bonus rep",
            cheers = listOf("%1\$d, nice", "%1\$d, strong", "%1\$d, keep going"),
        )

        fun load(context: Context): RepTalk = RepTalk(
            go = context.getString(R.string.coach_voice_go),
            start = context.getString(R.string.coach_voice_rep_start),
            halfway = context.getString(R.string.coach_voice_rep_halfway),
            twoLeft = context.getString(R.string.coach_voice_rep_two_left),
            oneLeft = context.getString(R.string.coach_voice_rep_one_left),
            done = context.getString(R.string.coach_voice_rep_done),
            bonus = context.getString(R.string.coach_voice_rep_bonus),
            cheers = listOf(
                context.getString(R.string.coach_voice_rep_cheer_1),
                context.getString(R.string.coach_voice_rep_cheer_2),
                context.getString(R.string.coach_voice_rep_cheer_3),
            ),
        )
    }
}

/**
 * Decides what is said for each rep. Every rep's count is always said; praise ("nice", "halfway") comes
 * at most every [PRAISE_GAP] reps, the closing callouts (two more, one more, done) always, the bonus
 * line only on the first extra rep, and never the same praise twice in a row. A count lower than the
 * last one means a new set, and the cadence starts over.
 */
class RepCadence {
    private var lastReps = 0
    private var lastPraiseRep = Int.MIN_VALUE / 2
    private var lastPraise: String? = null
    private var cheerIndex = 0

    fun line(talk: RepTalk, reps: Int, target: Int?): String {
        if (reps <= lastReps) reset()
        lastReps = reps
        val t = target?.takeIf { it > 0 }
        val half = if (t != null && t >= 6) t / 2 else null
        val closing = when {
            t != null && reps == t -> talk.done
            t != null && reps == t + 1 -> talk.bonus
            t != null && reps > t -> null
            t != null && t >= 4 && reps == t - 1 -> talk.oneLeft
            t != null && t >= 5 && reps == t - 2 -> talk.twoLeft
            else -> null
        }
        val praise = closing ?: when {
            t != null && reps > t -> null
            reps == 1 -> talk.start
            !gapOk(reps) -> null
            half != null && reps == half -> talk.halfway
            // No cheer just before the halfway or closing callouts, so praise never bunches up.
            t != null && (reps >= t - 4 || (half != null && reps < half && reps >= half - 2)) -> null
            talk.cheers.isNotEmpty() -> nextCheer(talk.cheers)
            else -> null
        }
        if (praise == null) return reps.toString()
        if (praise == lastPraise) {
            // Said plainly this time (the praise slot still counts), so the words may come back next slot.
            lastPraise = null
            lastPraiseRep = reps
            return reps.toString()
        }
        lastPraise = praise
        lastPraiseRep = reps
        return praise.replace("%1\$d", reps.toString())
    }

    private fun gapOk(reps: Int) = reps - lastPraiseRep >= PRAISE_GAP

    /** Cheers in turn, skipping one that would repeat the praise just said. */
    private fun nextCheer(cheers: List<String>): String {
        var c = cheers[cheerIndex++ % cheers.size]
        if (c == lastPraise && cheers.size > 1) c = cheers[cheerIndex++ % cheers.size]
        return c
    }

    private fun reset() {
        lastReps = 0
        lastPraiseRep = Int.MIN_VALUE / 2
        lastPraise = null
    }

    companion object {
        /** Praise at most once every this many reps (the closing callouts don't count). */
        const val PRAISE_GAP = 3
    }
}

/**
 * Which speech engine speaks the cues. The user's default engine (the one picked in the phone's
 * text-to-speech settings) is respected; Google's engine is tried only when the default one has no voice
 * for the language and Google's is installed, and kept only if it has one.
 */
object EngineChoice {
    /** After the default engine started ([ok]): try Google's? */
    fun tryGoogle(ok: Boolean, defaultEngine: String?, defaultHasVoice: Boolean, installed: Collection<String>): Boolean =
        (!ok || !defaultHasVoice) && defaultEngine != VoicePicker.GOOGLE_ENGINE && VoicePicker.GOOGLE_ENGINE in installed

    /** After Google's engine started ([ok]): keep it instead of the default one? */
    fun keepGoogle(ok: Boolean, hasVoice: Boolean): Boolean = ok && hasVoice
}

/**
 * Android's offline TextToSpeech, on the user's default engine (see [EngineChoice]). The voice is set to [locale]'s language; when the phone has no voice
 * for it, English is used and [usesEnglish] turns true, so the caller can speak the English words of the
 * cue (a Hindi sentence read by an English voice would be unintelligible). Each utterance ducks other
 * audio (music keeps playing, quieter) and gives the audio focus back when done. Nothing is spoken
 * during a call or when the focus is refused (critique R9).
 */
class AndroidSpeech(
    context: Context,
    private val locale: Locale,
    /**
     * True: each utterance takes and gives back the audio focus itself. False when the cue scheduler's
     * focus policy owns it (the camera coach in the app), so music ducks once per line or burst.
     */
    private val manageFocus: Boolean = true,
    /** Speech rate: 1.05 for the camera coach's counts; the spoken yoga timer passes its calmer rate (R17). */
    rate: Float = SPEECH_RATE,
    /**
     * Warm the engine up once it is ready (a silent utterance), so the first real line doesn't carry the
     * cold-start delay on a low-end phone (R13, code review L5).
     */
    private val warmUp: Boolean = false,
) : SpeechEngine {
    /** The speech rate; a change applies from the next line (never mid-line). */
    @Volatile var rate: Float = rate

    /**
     * The rate for the language actually spoken, when it depends on it (the yoga rate is calmer in Hindi
     * than in English): applied once the voice is chosen, so an English fallback speaks at the English
     * rate (code review L1).
     */
    @Volatile var rateFor: ((language: String) -> Float)? = null

    @Volatile private var appliedRate = -1f
    private val appContext = context.applicationContext

    @Volatile override var volume: Float = 1f

    @Volatile override var listener: SpeechListener? = null
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { }
        .build()

    @Volatile override var ready: Boolean = false
        private set

    @Volatile override var failed: Boolean = false
        private set

    /** Each utterance's id; focus is given back only when the latest one ends (a flushed one ends late). */
    private val nextId = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var latest = ""
    override val latestUtterance: String get() = latest

    /** True when the phone has no voice for the app's language and English is spoken instead. */
    @Volatile var usesEnglish: Boolean = false
        private set

    /** Which step of the fallback chain this engine is on (R20); TONES also when it [failed]. */
    @Volatile var mode: VoiceMode = VoiceMode.TONES
        private set

    /** "engine|voice" of the voice in use, for measured line lengths ("" until ready). */
    @Volatile var voiceKey: String = ""
        private set

    /** The engine package in use (null until ready): the line measurer starts the same one. */
    @Volatile var engineName: String? = null
        private set

    /** The voice in use, if one was set: the line measurer sets the same one. */
    @Volatile var voice: android.speech.tts.Voice? = null
        private set

    /** The language spoken (the app's, or English after a fallback). */
    @Volatile var spokenLocale: Locale = locale
        private set

    private var tts: TextToSpeech? = null

    /** Google's engine, tried only when the default engine has no voice for the language. */
    private var candidate: TextToSpeech? = null
    private var googleAnswered = false

    @Volatile private var shutDown = false

    init {
        // The engine the user picked in the phone's settings (Android's default when none was picked).
        // The callback can come before the constructor returns (no engine at all): it then reads tts as null.
        tts = TextToSpeech(appContext) { status -> onDefaultInit(status) }
    }

    /** The default engine started (or not): use it, unless it has no voice for the language and Google's might. */
    private fun onDefaultInit(status: Int) {
        if (shutDown) return
        val t = tts
        val ok = status == TextToSpeech.SUCCESS && t != null
        val voices = if (ok) runCatching { t!!.voices }.getOrNull() else null
        // Without an engine to ask, assume Google's might be there: if it isn't, it fails to start too.
        val installed = t?.let { e -> runCatching { e.engines.map { it.name } }.getOrNull() } ?: listOf(VoicePicker.GOOGLE_ENGINE)
        val default = if (ok) runCatching { t!!.defaultEngine }.getOrNull() else null
        val hasVoice = ok && (VoicePicker.pick(voices, locale) != null || languageReady(t!!))
        if (!EngineChoice.tryGoogle(ok, default, hasVoice, installed)) {
            if (ok) configure(t!!, voices, default) else fail()
            return
        }
        googleAnswered = false
        val g = TextToSpeech(appContext, { st -> onGoogleInit(st, ok, voices) }, VoicePicker.GOOGLE_ENGINE)
        if (googleAnswered) runCatching { g.shutdown() } else candidate = g
    }

    /** Google's engine started: keep it if it has a voice for the language, else go back to the default one. */
    private fun onGoogleInit(status: Int, defaultOk: Boolean, defaultVoices: Set<android.speech.tts.Voice>?) {
        googleAnswered = true
        val g = candidate
        candidate = null
        if (shutDown) {
            g?.let { runCatching { it.shutdown() } }
            return
        }
        val ok = status == TextToSpeech.SUCCESS && g != null
        val gVoices = if (ok) runCatching { g!!.voices }.getOrNull() else null
        if (EngineChoice.keepGoogle(ok, VoicePicker.pick(gVoices, locale) != null)) {
            val old = tts
            tts = g
            old?.let { runCatching { it.shutdown() } }
            configure(g!!, gVoices, VoicePicker.GOOGLE_ENGINE)
        } else {
            g?.let { runCatching { it.shutdown() } }
            val d = tts
            if (defaultOk && d != null) configure(d, defaultVoices, runCatching { d.defaultEngine }.getOrNull()) else fail()
        }
    }

    /** True when the engine says it can speak the language (some engines list no voices). */
    private fun languageReady(t: TextToSpeech): Boolean {
        val r = runCatching { t.isLanguageAvailable(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        return r >= TextToSpeech.LANG_AVAILABLE
    }

    private fun fail() {
        mode = VoiceMode.TONES
        failed = true
    }

    /**
     * Sets up a started engine along the fallback chain (R20): the best offline voice for the language,
     * else English (the caller then says the English words), else no voice at all (tones and haptics).
     */
    private fun configure(t: TextToSpeech, voices: Set<android.speech.tts.Voice>?, engine: String?) {
        t.setAudioAttributes(attributes)
        var voice = VoicePicker.pick(voices, locale)
        val r = t.setLanguage(locale)
        val own = voice != null || (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED)
        val appEnglish = locale.language == Locale.ENGLISH.language
        var english = appEnglish && own
        if (!own && !appEnglish) {
            val rEn = t.setLanguage(Locale.ENGLISH)
            voice = VoicePicker.pick(voices, Locale.ENGLISH, locale.country.ifEmpty { Locale.getDefault().country })
            english = voice != null || (rEn != TextToSpeech.LANG_MISSING_DATA && rEn != TextToSpeech.LANG_NOT_SUPPORTED)
        }
        val chosen = VoiceMode.choose(engineOk = true, own = own, english = english, appEnglish = appEnglish)
        mode = chosen
        if (chosen == VoiceMode.TONES) {
            fail()
            return
        }
        usesEnglish = chosen == VoiceMode.ENGLISH
        spokenLocale = if (usesEnglish) Locale.ENGLISH else locale
        // The best installed offline voice; if setting it fails, the language's default voice stays.
        val best = voice
        if (best != null && runCatching { t.setVoice(best) }.getOrDefault(TextToSpeech.ERROR) == TextToSpeech.SUCCESS) this.voice = best
        engineName = engine
        voiceKey = "${engine.orEmpty()}|${this.voice?.name ?: spokenLocale.toLanguageTag()}"
        // Natural delivery: normal pitch; the rate is the session's (counts a touch quicker, yoga calmer).
        rateFor?.let { rate = it(spokenLocale.language) }
        t.setPitch(1.0f)
        t.setSpeechRate(rate)
        appliedRate = rate
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId != null && utteranceId == latest) listener?.started(utteranceId)
            }
            override fun onDone(utteranceId: String?) = ended(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = ended(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = ended(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = ended(utteranceId)
        })
        // Not "latest": its end gives back no focus and reports nothing to the scheduler.
        if (warmUp) runCatching { t.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, "warm-up") }
        ready = true
    }

    companion object {
        /** The camera coach's rate: counts keep up with reps. */
        const val SPEECH_RATE = 1.05f
    }

    /** An utterance ended; a cue cut off by the next one ends after that one started, so it keeps the focus. */
    private fun ended(id: String?) {
        if (id != null && id == latest) {
            listener?.ended(id)
            release()
        }
    }

    private fun release() {
        if (manageFocus) audio.abandonAudioFocusRequest(focus)
    }

    override fun speakNow(text: String) {
        val t = tts ?: return
        val r = rate
        if (r != appliedRate) {
            t.setSpeechRate(r)
            appliedRate = r
        }
        if (manageFocus) {
            // Never into a phone call, and not over an app that refused to share the speaker.
            if (runCatching { audio.mode != AudioManager.MODE_NORMAL }.getOrDefault(false)) return
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        }
        val id = "cue-${nextId.incrementAndGet()}"
        latest = id
        // Said at the cue volume (Settings → Cue volume), like the tones.
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) != TextToSpeech.SUCCESS) ended(id)
    }

    override fun stop() {
        latest = ""
        tts?.stop()
        release()
    }

    override fun shutdown() {
        shutDown = true
        ready = false
        tts?.stop()
        tts?.shutdown()
        tts = null
        candidate?.let { runCatching { it.shutdown() } }
        candidate = null
        release()
    }
}
