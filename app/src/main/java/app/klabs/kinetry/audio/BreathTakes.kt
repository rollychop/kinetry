package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import app.klabs.kinetry.core.cue.BreathPins
import app.klabs.kinetry.core.cue.BreathTake
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.cue.TakePcm
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Real breath's takes (assets/breath/<id>.ogg, made by CI from CC0 recordings: tools/sounds/breath), decoded once
 * to PCM with the phone's own Vorbis decoder (MediaExtractor + MediaCodec, every Android version), each checked
 * against its SHA-256 pin first. Any failure throws: the caller plays Air instead, never silence.
 */
object BreathTakes {
    /** The decoded takes of one voice, by kind. */
    class Set(val ins: List<TakePcm>, val outs: List<TakePcm>, val exerts: List<TakePcm>)

    /** Decodes every shipped take of [voice] (Deeper when [voice] has none yet). Off the main and audio threads. */
    fun load(context: Context, voice: BreathVoice): Set {
        val wanted = BreathPins.TAKES.filter { it.voice == voice }.ifEmpty { BreathPins.TAKES.filter { it.voice == BreathVoice.DEEPER } }
        val all = wanted.map { t -> decodeTake(context, t, "breath/${t.id}.ogg", pinned = true) }
        val set = Set(
            all.filter { it.take.kind == BreathTake.Kind.IN },
            all.filter { it.take.kind == BreathTake.Kind.OUT },
            all.filter { it.take.kind == BreathTake.Kind.EXERT },
        )
        check(set.ins.isNotEmpty() && set.outs.isNotEmpty()) { "no Real breath takes" }
        return set
    }

    /** One take from the app's assets at [path]; [pinned]: its bytes must hash to the take's pin. */
    fun decodeTake(context: Context, take: BreathTake, path: String, pinned: Boolean): TakePcm {
        val bytes = context.assets.open(path).use { it.readBytes() }
        if (pinned) {
            val got = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(got == take.sha256) { "${take.id}: SHA-256 mismatch" }
        }
        val (rate, pcm) = decode(bytes)
        return TakePcm(take, rate, pcm)
    }

    /** Ogg Vorbis bytes → (rate, mono floats). Throws on any decoder failure or after [TIMEOUT_MS]. */
    fun decode(bytes: ByteArray): Pair<Int, FloatArray> {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(Bytes(bytes))
            require(ex.trackCount > 0) { "no audio track" }
            val fmt = ex.getTrackFormat(0)
            ex.selectTrack(0)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: error("no mime")
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var out = FloatArray(rate * 4)
            var n = 0
            var inputDone = false
            val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000
            while (true) {
                check(System.nanoTime() < deadline) { "decode timed out" }
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val frames = if (float) info.size / 4 / channels else info.size / 2 / channels
                    if (n + frames > out.size) out = out.copyOf(maxOf(out.size * 2, n + frames))
                    for (k in 0 until frames) {
                        var sum = 0f
                        for (ch in 0 until channels) sum += if (float) buf.float else buf.short / 32768f
                        out[n++] = sum / channels
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            check(n > 0) { "decoded nothing" }
            return rate to out.copyOf(n)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex.release() }
        }
    }

    private const val TIMEOUT_MS = 3_000L

    /** The take's bytes as a media source (no file, no file descriptor). */
    private class Bytes(private val b: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= b.size) return -1
            val n = minOf(size.toLong(), b.size - position).toInt()
            System.arraycopy(b, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = b.size.toLong()
        override fun close() = Unit
    }
}
