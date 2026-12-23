package app.klabs.kinetry.audio

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.core.cue.MeasureQueue
import app.klabs.kinetry.core.cue.SpeechLengths
import app.klabs.kinetry.core.cue.WavLength
import java.io.File
import kotlin.concurrent.thread

/**
 * Measures how long each of a session's fixed lines takes with the voice in use (critique R13): each
 * line is rendered once to a WAV in the app's cache with `synthesizeToFile` and its header read. A second
 * engine instance does it (the same engine, voice and rate as [speech]). Every app's requests share the
 * engine's one synthesis thread, so a render only starts while [quiet] says no line is being said or due
 * soon (code review M1), the coming hold's lines first. A render that fails moves on to the next; one the
 * engine never reports back is given up after 5 s (M2). Results land in [lengths] on the main thread, keyed
 * on the voice and rate they were rendered with, and are kept in the cache between sessions ([load],
 * [save], both off the main thread); until a line is measured the estimate stands in. [onBatch] runs when
 * a batch has landed, so the player re-plans once with the new lengths (L3).
 *
 * Nothing leaves the phone: the engine is offline (the voice picker never takes a network voice) and the
 * files are deleted as soon as they are read (and any left by a killed process when the next one starts).
 */
class SpeechMeasurer(
    context: Context,
    private val lengths: SpeechLengths,
    private val quiet: () -> Boolean = { true },
    private val onBatch: () -> Unit = {},
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val dir = File(app.cacheDir, DIR)

    /** This measurer's files start with this; older ones (a killed process) are deleted. */
    private val prefix = "m${SystemClock.elapsedRealtimeNanos()}-"
    private var seq = 0
    private var tts: TextToSpeech? = null
    private val queue = MeasureQueue()
    private var ready = false

    @Volatile private var closed = false

    /** A line being rendered: its text, file, and the voice and rate it is rendered with. */
    private class Render(val text: String, val file: File, val voice: String, val rate: Float)

    /** Set and cleared on the main thread, read on the engine's thread ([finished]). */
    @Volatile private var current: Render? = null

    /** The voice and rate the measuring engine renders with now. */
    private var voiceKey = ""
    private var engineRate = 1f
    private val pump = Runnable { pump() }

    init {
        thread(name = "tts-measure-clean", isDaemon = true) {
            runCatching {
                dir.mkdirs()
                dir.listFiles()?.filter { !it.name.startsWith(prefix) }?.forEach { it.delete() }
            }
        }
    }

    /** Measures every line of [texts] (in order) that [lengths] doesn't know yet for [speech]'s voice and rate. */
    fun measure(speech: AndroidSpeech, texts: List<String>) {
        if (closed || !speech.ready) return
        lengths.voice = speech.voiceKey
        lengths.rate = speech.rate
        val missing = lengths.missing(texts)
        queue.set(missing)
        if (missing.isEmpty()) return
        val t = tts
        if (t == null) {
            val engine = speech.engineName
            val listener = TextToSpeech.OnInitListener { status -> main.post { started(status, speech) } }
            tts = runCatching { if (engine != null) TextToSpeech(app, listener, engine) else TextToSpeech(app, listener) }.getOrNull()
        } else if (ready) {
            // The speed changed: later renders use the new rate (one under way keeps the key it started with).
            if (speech.rate != engineRate) {
                runCatching { t.setSpeechRate(speech.rate) }
                engineRate = speech.rate
            }
            pump()
        }
    }

    private fun started(status: Int, speech: AndroidSpeech) {
        val t = tts ?: return
        if (closed || status != TextToSpeech.SUCCESS) return close()
        // The same voice as the one speaking, or nothing: a length measured with another voice would be
        // kept under this voice's key.
        val ok = runCatching {
            t.setLanguage(speech.spokenLocale)
            val v = speech.voice
            if (v != null && t.setVoice(v) != TextToSpeech.SUCCESS) error("voice")
            t.setSpeechRate(speech.rate)
            t.setPitch(1f)
        }.isSuccess
        if (!ok) return close()
        voiceKey = speech.voiceKey
        engineRate = speech.rate
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished(utteranceId, ok = true)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId, ok = false)
            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId, ok = false)
        })
        ready = true
        pump()
    }

    /** On the main thread: gives up a stuck render, then starts the next line when the player is quiet. */
    private fun pump() {
        main.removeCallbacks(pump)
        val t = tts ?: return
        if (closed || !ready) return
        val now = SystemClock.uptimeMillis()
        if (queue.timedOut(now)) {
            current?.file?.let { f -> thread(isDaemon = true) { f.delete() } }
            current = null
            batch()
        }
        if (queue.current != null) {
            main.postDelayed(pump, WATCH_STEP_MS)
            return
        }
        val text = queue.next(now, quiet())
        if (text == null) {
            if (!queue.idle) main.postDelayed(pump, WAIT_MS)
            return
        }
        val file = File(dir, "$prefix${seq++}.wav")
        val r = Render(text, file, voiceKey, engineRate)
        current = r
        val result = runCatching { t.synthesizeToFile(text, Bundle(), file, file.name) }.getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            // Refused: move on (code review M2).
            current = null
            queue.finished(text)
            file.delete()
            batch()
            main.post(pump)
            return
        }
        main.postDelayed(pump, WATCH_STEP_MS)
    }

    /** From the engine's thread: read the file's length, then go on with the next line on the main thread. */
    private fun finished(id: String?, ok: Boolean) {
        val r = current ?: return
        if (id != r.file.name) return
        val ms = if (ok) runCatching {
            val head = ByteArray(HEADER_BYTES)
            val n = r.file.inputStream().use { it.read(head) }
            WavLength.ms(head.copyOf(n.coerceAtLeast(0)), r.file.length())
        }.getOrNull() else null
        r.file.delete()
        main.post {
            // Given up by the watchdog meanwhile, or closed: nothing to do.
            if (closed || current !== r) return@post
            current = null
            queue.finished(r.text)
            if (ms != null) lengths.put(r.text, ms, r.voice, r.rate)
            batch()
            pump()
        }
    }

    private fun batch() {
        if (queue.takeBatch()) onBatch()
    }

    /** Frees the engine (the player closed). Lines already measured stay in [lengths]. */
    fun close() {
        closed = true
        ready = false
        main.removeCallbacks(pump)
        queue.clear()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        current?.file?.let { f -> thread(isDaemon = true) { f.delete() } }
        current = null
    }

    companion object {
        private const val HEADER_BYTES = 256
        private const val DIR = "tts-measure"

        /** How often a render is checked against the watchdog. */
        private const val WATCH_STEP_MS = 1_000L

        /** How long to wait before looking again while a line is due. */
        private const val WAIT_MS = 500L

        private fun file(context: Context) = File(context.applicationContext.cacheDir, "speech-lengths.txt")

        /** Reads the lengths measured in earlier sessions off the main thread; they land on [main]. */
        fun load(context: Context, lengths: SpeechLengths, main: Handler) {
            val f = file(context)
            thread(name = "speech-lengths-load", isDaemon = true) {
                val text = runCatching { f.takeIf { it.exists() }?.readText() }.getOrNull() ?: return@thread
                main.post { lengths.load(text) }
            }
        }

        /** Writes the newest lengths (bounded: [SpeechLengths.MAX_SAVED]) off the main thread. */
        fun save(context: Context, lengths: SpeechLengths) {
            val text = lengths.save()
            val f = file(context)
            thread(name = "speech-lengths-save", isDaemon = true) { runCatching { f.writeText(text) } }
        }
    }
}
