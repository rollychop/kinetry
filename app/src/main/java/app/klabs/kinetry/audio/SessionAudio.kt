package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import app.klabs.kinetry.core.cue.AudioRoute
import app.klabs.kinetry.core.cue.BreathBed
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathSynth
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.pow

/**
 * The guided session's own sound track (guided-mode critique R10, R11): one streaming [AudioTrack], 16-bit
 * mono at the phone's own output rate, fed by a worker thread. It plays the Air breath bed in yoga and
 * mobility holds, phase-locked to the hold's clock (the dot and the bed read the same [BreathBed]), and writes
 * silence the rest of the time while a guided session is on screen, so Bluetooth earphones don't fall asleep
 * and clip the next line's first syllable.
 *
 * The bed plays mixed, with no audio focus (music never ducks for it); speech ducks the bed by 8 dB, ramped.
 * Every start, stop and jump fades over 30 ms, so nothing clicks. One breath cycle per (pace, style, rate) is
 * rendered on the worker and kept in memory; nothing is rendered on the main thread. No new permission.
 */
class SessionAudio(context: Context) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())

    /** The phone's own output rate (resampling loses the fast path), else 48 kHz. */
    val rate: Int = runCatching { audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toInt() }.getOrNull()
        ?.takeIf { it in 8_000..192_000 } ?: BreathSynth.DEFAULT_RATE

    @Volatile private var bed: BreathBed? = null
    @Volatile private var clock: () -> Long = System::currentTimeMillis
    @Volatile private var duckUntil = 0L
    @Volatile var volume: Float = 0.8f

    /** Earphones (wired, Bluetooth, USB) or the phone's speaker: the Auto breath sound follows it. */
    @Volatile var route: AudioRoute = AudioRoute.SPEAKER
        private set

    private val cycles = ConcurrentHashMap<String, ShortArray>()
    private var worker: Thread? = null
    @Volatile private var running = false

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = readRoute()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = readRoute()
    }

    /** Opens the track (silence until a bed is set); [now] is the player's clock. Main thread. */
    fun start(now: () -> Long) {
        clock = now
        if (running) return
        readRoute()
        runCatching { audio.registerAudioDeviceCallback(devices, main) }
        running = true
        worker = Thread(::loop, "kinetry-session-audio").apply { priority = Thread.MAX_PRIORITY; isDaemon = true; start() }
    }

    /** Closes the track (the player left the screen, or the guide is off). Main thread. */
    fun stop() {
        if (!running) return
        running = false
        runCatching { audio.unregisterAudioDeviceCallback(devices) }
        worker?.interrupt()
        worker = null
        bed = null
    }

    /** What breathes now (null: silence). Rendering the cycle happens on the worker. */
    fun setBed(b: BreathBed?) {
        bed = b
    }

    /** A spoken line is playing until [until] (the player's clock): the bed sits 8 dB lower meanwhile. */
    fun duck(until: Long) {
        duckUntil = until
    }

    /** The Air style that plays on the current output for [chosen]. */
    fun resolve(chosen: BreathStyle): BreathStyle = chosen.resolve(route)

    private fun readRoute() {
        val outs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        val ear = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        route = if (outs.any { it.type in ear }) AudioRoute.HEADPHONES else AudioRoute.SPEAKER
    }

    private fun cycle(pace: BreathPace, style: BreathStyle): ShortArray =
        cycles.getOrPut("${pace.encode()}|$style|$rate") { BreathSynth.render(pace, style, rate) }

    private fun loop() {
        val chunk = rate / 50 // 20 ms
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setBufferSizeInBytes(maxOf(min, chunk * 2 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        val buf = ShortArray(chunk)
        val ts = AudioTimestamp()
        var written = 0L
        var pos = -1L // where in the current cycle the next sample comes from
        var key: String? = null
        var gain = 0.0 // the bed's level now (0..1), ramped per sample
        val fade = 1.0 / (rate * 0.030) // 30 ms
        val duckGain = 10.0.pow(-8.0 / 20.0)
        val duckStep = (1.0 - duckGain) / (rate * 0.080) // 80 ms
        var duckNow = 1.0
        try {
            track.play()
            while (running && !Thread.currentThread().isInterrupted) {
                // When the first sample of this chunk will be heard, on the player's clock.
                val queued = if (track.getTimestamp(ts)) written - ts.framePosition else (min / 2).toLong()
                val at = clock() + queued.coerceAtLeast(0) * 1000 / rate
                val b = bed
                val phase = b?.phaseAt(at)
                val pcm = if (b != null && phase != null) cycle(b.pace, b.style) else null
                val k = b?.let { "${it.pace.encode()}|${it.style}|${it.zeroMs}" }
                if (pcm != null) {
                    val want = phase!! * rate / 1000
                    // A new bed, or the clock moved more than 100 ms away (pause, +15 s): jump with a fade.
                    if (k != key || pos < 0 || abs(want - pos).let { minOf(it, pcm.size - it) } > rate / 10) {
                        if (gain > 0.001 && k == key) {
                            fadeOut(buf, pcm, pos, gain, fade, duckNow).also { gain = 0.0 }
                            written += write(track, buf)
                        }
                        pos = want
                        key = k
                    }
                }
                val duckTarget = if (clock() < duckUntil) duckGain else 1.0
                val vol = volume.toDouble()
                for (i in 0 until chunk) {
                    val target = if (pcm != null) 1.0 else 0.0
                    gain = if (gain < target) minOf(target, gain + fade) else maxOf(target, gain - fade)
                    duckNow = if (duckNow < duckTarget) minOf(duckTarget, duckNow + duckStep) else maxOf(duckTarget, duckNow - duckStep)
                    val src = if (pcm != null && pos >= 0) {
                        val s = pcm[(pos % pcm.size).toInt()]
                        pos = (pos + 1) % pcm.size
                        s.toDouble()
                    } else 0.0
                    buf[i] = (src * gain * duckNow * vol).toInt().coerceIn(-32768, 32767).toShort()
                }
                if (pcm == null) { pos = -1; key = null }
                written += write(track, buf)
            }
        } catch (_: InterruptedException) {
        } finally {
            runCatching { track.pause(); track.flush(); track.release() }
        }
    }

    private fun fadeOut(buf: ShortArray, pcm: ShortArray, from: Long, start: Double, step: Double, duck: Double) {
        var g = start
        var p = from
        for (i in buf.indices) {
            g = maxOf(0.0, g - step)
            buf[i] = (pcm[(p % pcm.size).toInt()] * g * duck * volume).toInt().coerceIn(-32768, 32767).toShort()
            p++
        }
    }

    private fun write(track: AudioTrack, buf: ShortArray): Int {
        val n = track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
        return if (n > 0) n else 0
    }
}
