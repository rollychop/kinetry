package app.klabs.kinetry.camera

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
