package app.klabs.kinetry.audio

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.core.cue.SpeechLengths
import app.klabs.kinetry.core.cue.WavLength
import java.io.File

/**
 * Measures how long each of a session's fixed lines takes with the voice in use (critique R13): each
 * line is rendered once to a WAV in the app's cache with `synthesizeToFile` and its header read. A second
 * engine instance does it (the same engine, voice and rate as [speech]), so measuring never flushes or
 * delays a line being said. Results land in [lengths] on the main thread and are kept in the cache
 * between sessions ([load], [save]); until a line is measured the estimate stands in.
 *
 * Nothing leaves the phone: the engine is offline (the voice picker never takes a network voice) and the
 * files are deleted as soon as they are read.
 */
class SpeechMeasurer(context: Context, private val lengths: SpeechLengths) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val dir = File(app.cacheDir, "tts-measure")
    private var tts: TextToSpeech? = null
    private var queue = ArrayDeque<String>()
    private var busy = false

    @Volatile private var closed = false

    /** Measures every line of [texts] that [lengths] doesn't know yet for [speech]'s voice and rate. */
    fun measure(speech: AndroidSpeech, texts: Collection<String>) {
        if (closed || !speech.ready) return
        lengths.voice = speech.voiceKey
        lengths.rate = speech.rate
        val missing = lengths.missing(texts)
        if (missing.isEmpty()) return
        queue = ArrayDeque(missing.take(MAX_LINES))
        if (tts == null) {
            val engine = speech.engineName
            val listener = TextToSpeech.OnInitListener { status -> main.post { started(status, speech) } }
            tts = runCatching { if (engine != null) TextToSpeech(app, listener, engine) else TextToSpeech(app, listener) }.getOrNull()
        } else if (!busy) {
            next()
        }
    }

    private var ready = false

    private fun started(status: Int, speech: AndroidSpeech) {
        val t = tts ?: return
        if (closed || status != TextToSpeech.SUCCESS) return close()
        runCatching {
            t.setLanguage(speech.spokenLocale)
            speech.voice?.let { t.setVoice(it) }
            t.setSpeechRate(speech.rate)
            t.setPitch(1f)
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished(utteranceId, ok = true)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId, ok = false)
            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId, ok = false)
        })
        ready = true
        next()
    }

    private var current: Pair<String, File>? = null

    private fun next() {
        val t = tts ?: return
        if (closed || !ready) return
        val text = queue.removeFirstOrNull()
        if (text == null) {
            busy = false
            return
        }
        busy = true
        dir.mkdirs()
        val file = File(dir, "line-${System.nanoTime()}.wav")
        current = text to file
        val ok = runCatching { t.synthesizeToFile(text, Bundle(), file, file.name) }.getOrDefault(TextToSpeech.ERROR)
        if (ok != TextToSpeech.SUCCESS) {
            current = null
            file.delete()
            busy = false
        }
    }

    /** From the engine's thread: read the file's length, then go on with the next line on the main thread. */
    private fun finished(id: String?, ok: Boolean) {
        val (text, file) = current ?: return
        if (id != file.name) return
        val ms = if (ok) runCatching {
            val head = ByteArray(HEADER_BYTES)
            val n = file.inputStream().use { it.read(head) }
            WavLength.ms(head.copyOf(n.coerceAtLeast(0)), file.length())
        }.getOrNull() else null
        file.delete()
        main.post {
            current = null
            if (ms != null) lengths.put(text, ms)
            next()
        }
    }

    /** Frees the engine (the player closed). Lines already measured stay in [lengths]. */
    fun close() {
        closed = true
        ready = false
        queue.clear()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        current?.second?.delete()
        current = null
        busy = false
    }

    companion object {
        private const val HEADER_BYTES = 256

        /** A session never needs more; a cap keeps a huge custom plan from rendering for minutes. */
        private const val MAX_LINES = 80

        private fun file(context: Context) = File(context.applicationContext.cacheDir, "speech-lengths.txt")

        /** Reads the lengths measured in earlier sessions (the cache may have been cleared: then none). */
        fun load(context: Context, lengths: SpeechLengths) {
            runCatching { file(context).takeIf { it.exists() }?.readText() }.getOrNull()?.let(lengths::load)
        }

        fun save(context: Context, lengths: SpeechLengths) {
            runCatching { file(context).writeText(lengths.save()) }
        }
    }
}
