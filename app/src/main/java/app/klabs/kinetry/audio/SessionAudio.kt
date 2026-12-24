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
import app.klabs.kinetry.core.cue.BedChoice
import app.klabs.kinetry.core.cue.BedMixer
import app.klabs.kinetry.core.cue.BreathBed
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.BreathSynth
import app.klabs.kinetry.core.cue.BreathVoice
import app.klabs.kinetry.core.cue.LoopRenders
import app.klabs.kinetry.core.cue.RealBreath
import app.klabs.kinetry.core.cue.ShotMixer

/**
 * The guided session's own sound track (guided-mode critique R10, R11): one streaming [AudioTrack], 16-bit
 * mono at the phone's own output rate, fed by a worker thread. It plays the breath bed in yoga and mobility holds
 * (Real breath, or Air), phase-locked to the hold's clock (the dot and the bed read the same [BreathBed]), the rep
 * exhales of the tempo count ([shots]), and writes silence the rest of the time while a guided session is on
 * screen, so Bluetooth earphones don't fall asleep and clip the next line's first syllable.
 *
 * The bed plays mixed, with no audio focus (music never ducks for it); speech ducks it by 8 dB (Air) or 12 dB (Real
 * breath, which sits in the speech band), ramped, and ducks the rep exhales 12 dB too. Every start, stop, jump, bed
 * change and close fades over 30 ms ([BedMixer], [ShotMixer]), so nothing clicks; a rep exhale still sounding when the
 * track closes fades with it (fix round 1, code M1). Real breath's takes are decoded once and its 4-cycle loop
 * rendered ahead on a background thread ([LoopRenders]) when the track opens or the pace changes (code review F7);
 * each hold plays the loop rendered for it at the previous hold, with its own seed, so the takes rotate from hold to
 * hold (M2), and starts the next one. The audio thread never renders or decodes. A hold whose Real breath isn't ready
 * by its first breath, or takes that can't be decoded or rendered (never tried again: S1), play Air instead
 * ([BedChoice]), never silence. The track runs at the phone's rate up to 48 kHz ([RealBreath.rateFor]: memory). On the
 * phone speaker Real breath plays [RealBreath.SPEAKER_GAIN_DB] louder, matching Air + tone there (UI S2). No new
 * permission.
 */
class SessionAudio(context: Context) {
    private val audio = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())

    /**
     * The phone's own output rate (resampling loses the fast path) up to 48 kHz (a 96 kHz phone's loops would pass the
     * memory budget: fix round 1, N1/N3), else 48 kHz.
     */
    val rate: Int = RealBreath.rateFor(
        runCatching { audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toInt() }.getOrNull()
            ?.takeIf { it in 8_000..192_000 } ?: BreathSynth.DEFAULT_RATE,
    )

    /** The bed to play, its loop (of [cycles] cycles), cache key, duck depth and gain (worked out once per change: F15). */
    private class Want(val bed: BreathBed, val pcm: ShortArray, val key: String, val cycles: Int, val duckDb: Double, val gain: Double = 1.0)

    @Volatile private var bed: BreathBed? = null
    @Volatile private var want: Want? = null
    @Volatile private var clock: () -> Long = System::currentTimeMillis
    @Volatile private var duckUntil = 0L
    @Volatile var volume: Float = 0.8f

    /** Real breath's voice (Settings → Breath guide); a change renders again. */
    @Volatile var voice: BreathVoice = BreathVoice.DEEPER
        set(v) {
            if (field == v) return
            field = v
            synchronized(this) { takes = null; takesFailed = false; exhales = emptyList() }
        }

    /** Earphones (wired, Bluetooth, USB) or the phone's speaker: Air's Auto fallback follows it. */
    @Volatile var route: AudioRoute = AudioRoute.SPEAKER
        private set

    private val renderer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetry-breath-render").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /**
     * The rendered loops (Real breath and Air), by "pace|style|voice|rate[|generation]": at most two Real loops (this
     * hold's and the next one's) and an Air, in [LOOP_BUDGET] bytes. A render that throws is never tried again (S1).
     */
    private val loops = LoopRenders(renderer, LOOP_BUDGET) { main.post { setBed(bed) } }
    private val app = context.applicationContext

    /** The Real breath loop generation this hold plays (its seed is SEED + generation), and the hold it belongs to. */
    @Volatile private var realGen = 0L
    private var genHold: String? = null

    /** Real breath's decoded takes (renderer thread only writes it), or null until loaded. */
    @Volatile private var takes: BreathTakes.Set? = null
    @Volatile private var takesFailed = false

    /** The rep exhales, rendered at [rate] once the takes are in. */
    @Volatile private var exhales: List<ShortArray> = emptyList()

    /** The rep exhales' heard times (player clock), set by [shots]. */
    @Volatile private var shotTimes: List<Long> = emptyList()

    private val choice = BedChoice()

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
        shotTimes = emptyList()
    }

    /** The breath style the next [prepare] renders for (Auto is Real breath; Air for its fallback). */
    @Volatile var style: BreathStyle = BreathStyle.AUTO

    /**
     * Renders [pace]'s loops ahead, off the main and audio threads (F7): Real breath (decoding its takes the first
     * time) and the Air that stands in for it on this output, or only the chosen Air. Any thread.
     */
    fun prepare(pace: BreathPace) {
        val resolved = style.resolve(route)
        val airs = when (resolved) {
            BreathStyle.REAL -> listOf(BreathStyle.airFor(route))
            BreathStyle.AIR, BreathStyle.AIR_TONE -> listOf(resolved)
            else -> emptyList()
        }
        for (air in airs) loops.render(airKey(pace, air)) { BreathSynth.render(pace, air, rate) }
        if (resolved == BreathStyle.REAL) {
            renderReal(pace, realGen)
            // Another pace's Real loops won't play again soon (N2).
            val keep = "${pace.encode()}|REAL|"
            loops.evict { "|REAL|" in it && !it.startsWith(keep) }
        }
    }

    private fun renderReal(pace: BreathPace, gen: Long) {
        loops.render(realKey(pace, gen)) {
            val t = loadTakes() ?: return@render null
            RealBreath.render(pace, t.ins, t.outs, rate, seed = SEED + gen)
        }
    }

    /** Decodes the takes once (renderer thread); null, and Air from then on, when they can't be (any Throwable: S1). */
    private fun loadTakes(): BreathTakes.Set? {
        takes?.let { return it }
        if (takesFailed) return null
        return try {
            val t = BreathTakes.load(app, voice)
            exhales = t.exerts.map { RealBreath.oneShot(it, rate, maxMs = REP_EXHALE_MAX_MS) }
            takes = t
            t
        } catch (e: Throwable) {
            takesFailed = true
            null
        }
    }

    /** What breathes now (null: silence). Its style may be Auto: Real breath, or Air when it can't be ready. */
    fun setBed(b: BreathBed?) {
        bed = b
        want = b?.let { resolveWant(it) }
    }

    /** The rep exhales to play, at these heard times on the player's clock (empty: none). Any thread. */
    fun shots(times: List<Long>) {
        shotTimes = times
        if (times.isNotEmpty() && exhales.isEmpty() && !takesFailed) renderer.execute { loadTakes() }
    }

    private fun resolveWant(b: BreathBed): Want? {
        if (b.style.resolve(route) == BreathStyle.REAL) bindGeneration(b)
        val realKey = realKey(b.pace, realGen)
        val real = loops.get(realKey)
        val failed = takesFailed || loops.failed(realKey)
        val style = choice.choose(b, route, realReady = real != null, realFailed = failed, now = clock())
        if (style == null) {
            prepare(b.pace)
            return null
        }
        if (style == BreathStyle.REAL && real != null) {
            val speaker = route == AudioRoute.SPEAKER
            val gain = if (speaker) Math.pow(10.0, RealBreath.SPEAKER_GAIN_DB / 20) else 1.0
            return Want(b, real, "$realKey|$route|${b.zeroMs}", RealBreath.cyclesFor(b.pace, rate), RealBreath.DUCK_DB, gain)
        }
        val key = airKey(b.pace, style)
        val pcm = loops.get(key)
        if (pcm == null) {
            loops.render(key) { BreathSynth.render(b.pace, style, rate) }
            return null
        }
        return Want(b, pcm, "$key|${b.zeroMs}", 1, BedMixer.DUCK_DB)
    }

    /**
     * A new hold plays the newest Real breath loop that is ready (each generation has its own seed, so another set and
     * order of takes: code review M2), and starts rendering the next one for the hold after; older ones go (N2).
     * A resumed hold keeps its loop (the hold is known by [BreathBed.holdKey], not by its clock).
     */
    private fun bindGeneration(b: BreathBed) {
        if (genHold == b.holdKey) return
        val next = realGen + 1
        if (genHold != null && loops.get(realKey(b.pace, next)) != null) realGen = next
        genHold = b.holdKey
        val gen = realGen
        val keep = setOf(realKey(b.pace, gen), realKey(b.pace, gen + 1))
        loops.evict { "|REAL|" in it && it !in keep }
        renderReal(b.pace, gen)
        renderReal(b.pace, gen + 1)
    }

    /** A spoken line is playing until [until] (the player's clock): the bed sits 8 dB (Real breath 12 dB) lower meanwhile. */
    fun duck(until: Long) {
        duckUntil = until
    }

    /** The style that plays on the current output for [chosen]. */
    fun resolve(chosen: BreathStyle): BreathStyle = chosen.resolve(route)

    private fun readRoute() {
        val outs = runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
        val ear = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        route = if (outs.any { it.type in ear }) AudioRoute.HEADPHONES else AudioRoute.SPEAKER
        // Air's stand-in follows a route change mid-hold (F9, UI critique S5).
        bed?.let { setBed(it) }
    }

    private fun airKey(pace: BreathPace, style: BreathStyle) = "${pace.encode()}|$style|$rate"
    private fun realKey(pace: BreathPace, gen: Long) = "${pace.encode()}|REAL|$voice|$rate|$gen"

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
        val shotMixer = ShotMixer(rate)
        var planned: List<Long>? = null
        var written = 0L
        var faded = false
        var waitingSince = 0L
        try {
            track.play()
            while (true) {
                val closing = me.closing
                if (closing && !mixer.audible && !shotMixer.audible) { faded = true; break }
                // When the first sample of this chunk will be heard, on the player's clock.
                val queued = if (track.getTimestamp(ts)) written - ts.framePosition else (min / 2).toLong()
                val now = clock()
                val at = now + queued.coerceAtLeast(0) * 1000 / rate
                val w = want
                // A bed still waiting for Real breath: asked again as its first breath nears, so it falls back to
                // Air in time (BedChoice), at most every 100 ms.
                val b = bed
                if (w == null && b != null && now - waitingSince >= 100) {
                    waitingSince = now
                    main.post { if (bed === b && want == null) setBed(b) }
                }
                val phase = w?.bed?.loopPhaseAt(at, w.cycles)
                val pcm = if (phase != null) w!!.pcm else null
                val ducked = now < duckUntil
                mixer.mix(
                    buf, pcm, w?.key, if (phase != null) phase * rate / 1000 else 0L, ducked = ducked,
                    volume = volume.toDouble() * (w?.gain ?: 1.0), closing = closing, duckDb = w?.duckDb ?: BedMixer.DUCK_DB,
                )
                // The rep exhales, at their heard time (lead-compensated by the timestamp, as the bed is), ducked under
                // speech; while closing nothing new starts and a sounding one fades out (code review M1).
                val times = shotTimes
                if (times !== planned) { shotMixer.plan(times); planned = times }
                val ex = exhales
                if (ex.isNotEmpty() || shotMixer.audible) {
                    shotMixer.mix(buf, at, volume.toDouble(), ducked = ducked, stopping = closing) { t ->
                        if (ex.isEmpty()) null else ex[Math.floorMod(times.indexOf(t), ex.size)]
                    }
                }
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
        /** This hold's Real breath loop, the next hold's, and an Air (≤ 6 MB each at ≤ 48 kHz; typically ≈ 8.6 MB at 4·6). */
        const val LOOP_BUDGET = 2 * RealBreath.MAX_LOOP_BYTES + 2_000_000L

        /** Generation 0's seed; each later hold's loop has SEED + its generation, so the takes rotate across holds. */
        const val SEED = 7L

        /** A rep exhale fits the rest of the 1 s lift after its 200 ms delay (GuidePlan.REP_BREATH_DELAY_MS). */
        const val REP_EXHALE_MAX_MS = 780L
        const val BUFFER_MS = 180
        const val DRAIN_MARGIN_MS = 120
    }
}
