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
}

/**
 * Short, motivating spoken lines for rep counts and countdowns. Uses the same English fallback
 * rule as [app.klabs.kinetry.ui.CueText] when the phone has no voice for the app's language.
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
    /** Spoken line for completed rep [reps] toward an optional [target]. */
    fun rep(reps: Int, target: Int?): String {
        val template = when {
            target != null && target > 0 && reps == target -> done
            target != null && target > 0 && reps > target -> bonus
            target != null && target >= 4 && reps == target - 1 -> oneLeft
            target != null && target >= 5 && reps == target - 2 -> twoLeft
            target != null && target >= 6 && reps == target / 2 -> halfway
            reps == 1 -> start
            reps % 3 == 0 && cheers.isNotEmpty() -> cheers[(reps / 3 - 1) % cheers.size]
            else -> return reps.toString()
        }
        return template.replace("%1\$d", reps.toString())
    }

    companion object {
        /** How long a spoken rep count shields itself from low-priority INFO cues like "Looks good". */
        const val REP_SPEECH_GUARD_MS = 1_800L

        /** True when a cue should be spoken now (never lets INFO cues cut off a fresh rep count). */
        fun shouldSpeakCue(priority: CuePriority, nowMs: Long, lastRepSpokenMs: Long): Boolean =
            priority != CuePriority.INFO || lastRepSpokenMs == 0L || nowMs - lastRepSpokenMs >= REP_SPEECH_GUARD_MS

        val English = RepTalk(
            go = "Go!",
            start = "%1\$d! Let's go!",
            halfway = "%1\$d! Halfway there!",
            twoLeft = "%1\$d! Two more!",
            oneLeft = "%1\$d! One more!",
            done = "%1\$d! Set complete!",
            bonus = "%1\$d! Bonus rep!",
            cheers = listOf("%1\$d! Nice!", "%1\$d! Keep pushing!", "%1\$d! Strong!"),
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
 * Android's offline TextToSpeech. The voice is set to [locale]'s language; when the phone has no voice
 * for it, English is used and [usesEnglish] turns true, so the caller can speak the English words of the
 * cue (a Hindi sentence read by an English voice would be unintelligible). Each utterance ducks other
 * audio (music keeps playing, quieter) and gives the audio focus back when done.
 */
class AndroidSpeech(context: Context, private val locale: Locale) : SpeechEngine {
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

    /** True when the phone has no voice for the app's language and English is spoken instead. */
    @Volatile var usesEnglish: Boolean = false
        private set

    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val t = tts
            if (status == TextToSpeech.SUCCESS && t != null) {
                t.setAudioAttributes(attributes)
                val r = t.setLanguage(locale)
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    usesEnglish = locale.language != Locale.ENGLISH.language
                    t.setLanguage(Locale.ENGLISH)
                }
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) = ended(utteranceId)

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = ended(utteranceId)
                    override fun onError(utteranceId: String?, errorCode: Int) = ended(utteranceId)
                    override fun onStop(utteranceId: String?, interrupted: Boolean) = ended(utteranceId)
                })
                ready = true
            } else {
                // No engine, or it couldn't start: the screen says so and the cues tick instead.
                failed = true
            }
        }
    }

    /** An utterance ended; a cue cut off by the next one ends after that one started, so it keeps the focus. */
    private fun ended(id: String?) {
        if (id == latest) release()
    }

    private fun release() {
        audio.abandonAudioFocusRequest(focus)
    }

    override fun speakNow(text: String) {
        val t = tts ?: return
        val id = "cue-${nextId.incrementAndGet()}"
        latest = id
        // Spoken even if focus is refused (a call, say): the cue is short, and ducking is a courtesy.
        audio.requestAudioFocus(focus)
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) release()
    }

    override fun stop() {
        latest = ""
        tts?.stop()
        release()
    }

    override fun shutdown() {
        ready = false
        tts?.stop()
        tts?.shutdown()
        tts = null
        release()
    }
}
