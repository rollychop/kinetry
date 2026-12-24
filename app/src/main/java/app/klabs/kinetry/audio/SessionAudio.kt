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
import app.klabs.kinetry.core.cue.BedMixer
import app.klabs.kinetry.core.cue.BreathBed
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathSynth

/**
 * The guided session's own sound track (guided-mode critique R10, R11): one streaming [AudioTrack], 16-bit
 * mono at the phone's own output rate, fed by a worker thread. It plays the Air breath bed in yoga and
 * mobility holds, phase-locked to the hold's clock (the dot and the bed read the same [BreathBed]), and writes
 * silence the rest of the time while a guided session is on screen, so Bluetooth earphones don't fall asleep
 * and clip the next line's first syllable.
 *
 * The bed plays mixed, with no audio focus (music never ducks for it); speech ducks the bed by 8 dB, ramped.
 * Every start, stop, jump, bed change and close fades over 30 ms ([BedMixer]), so nothing clicks. The cycles
 * (the pace × both Air styles) are rendered ahead on a background thread when the track opens or the pace
 * changes (code review F7); the audio thread never renders: until a cycle is ready it writes silence. Auto
 * follows the output as it changes, mid-hold too (F9). No new permission.
 */
class SessionAudio(context: Context) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())

    /** The phone's own output rate (resampling loses the fast path), else 48 kHz. */
    val rate: Int = runCatching { audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toInt() }.getOrNull()
        ?.takeIf { it in 8_000..192_000 } ?: BreathSynth.DEFAULT_RATE

    /** The bed to play and its cycle's cache key (worked out once per change, not per chunk: F15). */
    private class Want(val bed: BreathBed, val pcm: ShortArray, val key: String)

    @Volatile private var bed: BreathBed? = null
    @Volatile private var want: Want? = null
    @Volatile private var clock: () -> Long = System::currentTimeMillis
    @Volatile private var duckUntil = 0L
    @Volatile var volume: Float = 0.8f

    /** Earphones (wired, Bluetooth, USB) or the phone's speaker: the Auto breath sound follows it. */
    @Volatile var route: AudioRoute = AudioRoute.SPEAKER
        private set

    /** The last two rendered cycles (the pace × both Air styles), by "pace|style|rate". */
    private val cycles = object : LinkedHashMap<String, ShortArray>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ShortArray>?) = size > MAX_CYCLES
    }
    private val renderer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetry-breath-render").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val pending = java.util.Collections.synchronizedSet(HashSet<String>())

    /** One open track; [stop] asks it to fade out and close, and a new [start] gets a new worker. */
    private class Worker(val thread: Thread) {
        @Volatile var closing = false
    }

    private var worker: Worker? = null

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = readRoute()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = readRoute()
    }

    /** Opens the track (silence until a bed is set); [now] is the player's clock. Main thread. */
    fun start(now: () -> Long, pace: BreathPace? = null) {
        clock = now
        pace?.let(::prepare)
        val w = worker
        // A track that failed to open (its thread ended) is opened again (F16).
        if (w != null && !w.closing && w.thread.isAlive) return
        readRoute()
        runCatching { audio.registerAudioDeviceCallback(devices, main) }
        lateinit var me: Worker
        me = Worker(Thread({ loop(me) }, "kinetry-session-audio").apply { isDaemon = true })
        worker = me
        me.thread.start()
    }

    /** Closes the track after a 30 ms fade (the player left the screen, or the guide is off). Main thread. */
    fun stop() {
        val w = worker ?: return
        worker = null
        w.closing = true
        runCatching { audio.unregisterAudioDeviceCallback(devices) }
        bed = null
        want = null
    }

    /** Renders [pace]'s two Air cycles ahead, off the main and audio threads (F7). Any thread. */
    fun prepare(pace: BreathPace) {
        for (style in listOf(BreathStyle.AIR, BreathStyle.AIR_TONE)) {
            val key = keyOf(pace, style)
            if (synchronized(cycles) { cycles.containsKey(key) } || !pending.add(key)) continue
            renderer.execute {
                try {
                    val pcm = BreathSynth.render(pace, style, rate)
                    synchronized(cycles) { cycles[key] = pcm }
                } finally {
                    pending.remove(key)
                }
                // The bed may be waiting for this cycle.
                main.post { setBed(bed) }
            }
        }
    }

    /** What breathes now (null: silence). Its style may be Auto: the output decides, now and when it changes. */
    fun setBed(b: BreathBed?) {
        bed = b
        want = b?.let { resolveWant(it) }
    }

    private fun resolveWant(b: BreathBed): Want? {
        val style = b.style.resolve(route)
        val key = keyOf(b.pace, style)
        val pcm = synchronized(cycles) { cycles[key] }
        if (pcm == null) {
            prepare(b.pace)
            return null
        }
        return Want(b, pcm, "$key|${b.zeroMs}")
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
        // Auto follows a route change mid-hold (F9, UI critique S5).
        bed?.let { setBed(it) }
    }

    private fun keyOf(pace: BreathPace, style: BreathStyle) = "${pace.encode()}|$style|$rate"

    private fun loop(me: Worker) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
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
                // About 180 ms: room for a slow phone's scheduling; latency is compensated by the timestamp.
                .setBufferSizeInBytes(maxOf(min, rate * 2 * BUFFER_MS / 1000))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        val buf = ShortArray(chunk)
        val ts = AudioTimestamp()
        val mixer = BedMixer(rate)
        var written = 0L
        var faded = false
        try {
            track.play()
            while (true) {
                val closing = me.closing
                if (closing && !mixer.audible) { faded = true; break }
                // When the first sample of this chunk will be heard, on the player's clock.
                val queued = if (track.getTimestamp(ts)) written - ts.framePosition else (min / 2).toLong()
                val now = clock()
                val at = now + queued.coerceAtLeast(0) * 1000 / rate
                val w = want
                val phase = w?.bed?.phaseAt(at)
                val pcm = if (phase != null) w!!.pcm else null
                mixer.mix(
                    buf, pcm, w?.key, if (phase != null) phase * rate / 1000 else 0L, ducked = now < duckUntil,
                    volume = volume.toDouble(), closing = closing,
                )
                val n = track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
                if (n < 0) break
                written += n
            }
        } finally {
            if (faded) drain(track, written, buf) else runCatching { track.pause(); track.flush() }
            runCatching { track.release() }
        }
    }

    /**
     * Plays out what is still queued, the 30 ms close fade included, before the track is released (code recheck R1):
     * pause + flush at once would drop it and cut at the playhead. One chunk of silence follows the fade; the track
     * keeps playing until its head passes the end of what was written (capped at the buffer's length plus a margin),
     * and only then is it paused and flushed, with nothing audible left in it.
     */
    private fun drain(track: AudioTrack, written: Long, silence: ShortArray) {
        runCatching {
            silence.fill(0)
            val n = track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
            val end = written + n.coerceAtLeast(0)
            val deadline = android.os.SystemClock.elapsedRealtime() + BUFFER_MS + DRAIN_MARGIN_MS
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                // The head is an unsigned 32-bit frame count.
                if ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) >= (end and 0xFFFFFFFFL)) break
                Thread.sleep(10)
            }
        }
        runCatching { track.pause(); track.flush() }
    }

    private companion object {
        const val MAX_CYCLES = 2
        const val BUFFER_MS = 180
        const val DRAIN_MARGIN_MS = 120
    }
}
