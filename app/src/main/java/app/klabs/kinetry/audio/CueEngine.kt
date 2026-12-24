package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.staticCompositionLocalOf
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.camera.SpeechListener
import app.klabs.kinetry.core.cue.BreathBed
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.GuidePlan
import app.klabs.kinetry.core.cue.GuideOptions
import app.klabs.kinetry.core.cue.AudioPort
import app.klabs.kinetry.core.cue.CueHaptic
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.core.cue.CueOutputs
import app.klabs.kinetry.core.cue.CueScheduler
import app.klabs.kinetry.core.cue.CueSink
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.FocusPolicy
import app.klabs.kinetry.core.cue.HoldVoice
import app.klabs.kinetry.core.cue.MeasureQueue
import app.klabs.kinetry.core.cue.SpeechEstimate
import app.klabs.kinetry.core.cue.SpeechLengths
import app.klabs.kinetry.core.cue.VoiceRules
import app.klabs.kinetry.core.cue.PlannedCue
import app.klabs.kinetry.core.cue.PlayerCues
import app.klabs.kinetry.core.cue.PlayerCuePlan
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.MonotonicClock
import app.klabs.kinetry.ui.Haptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Cues as heard and felt in the app: the [CueScheduler] (the one owner of every cue) with SoundPool for
 * the tones, the camera coach's [CueSpeaker] for speech and the screen's [Haptics]. Lives as long as the
 * process; used from the main thread only.
 *
 * One screen owns the cues at a time ([attach] gives it an [Owner]). Navigation keeps two screens composed
 * during a transition, so a screen's late teardown must never wipe the new owner's plan: [detach],
 * [pause] and [drive] do nothing for a screen that is no longer the owner. The scheduler runs on the
 * owner's clock only (one clock base); a new owner starts from a clean scheduler.
 *
 * Sounds play as navigation guidance (they follow the media volume, not the ringer), at the cue volume;
 * the voice is said at the same cue volume. Focus follows [FocusPolicy]: nothing audible during a call or
 * when focus is refused, music ducked once per burst or line, and our request always abandoned again,
 * also after a call took the focus for a while.
 */
class CueEngine(context: Context) : CueSink {
    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener({ change -> focusChanged(change) }, main)
        .build()

    /** Settings → Sound & voice → More → Quiet when the phone is on silent (off by default). */
    var quietOnSilent = false

    private val port: AudioPort = object : AudioPort {
        override val inCall: Boolean get() = runCatching { audio.mode != AudioManager.MODE_NORMAL }.getOrDefault(false)
        override val quietForRinger: Boolean
            get() = quietOnSilent && runCatching { audio.ringerMode != AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
        override fun requestFocus(): Boolean = audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonFocus() {
            audio.abandonAudioFocusRequest(focusRequest)
        }
    }
    private val policy: FocusPolicy = FocusPolicy(port)
    val scheduler: CueScheduler = CueScheduler(this, policy)
    private val playerCues: PlayerCues = PlayerCues(scheduler)

    /** Measured line lengths for the spoken yoga timer's voice (R13); loaded from the cache once, off the main thread. */
    val lengths: SpeechLengths = SpeechLengths().also { SpeechMeasurer.load(app, it, main) }

    /**
     * The spoken yoga timer while the player shows a session with holds and the voice is on (M-V); null:
     * tones only, exactly the M-S timeline. Line lengths are then the measured ones for its voice.
     */
    var holdVoice: HoldVoice? = null

    /** The line being said and until when it shows as a caption (R16): the hold's annotation line. */
    val caption = MutableStateFlow<Caption?>(null)

    init {
        scheduler.estimate = { text -> if (holdVoice != null) lengths.lengthMs(text) else SpeechEstimate.ms(text) }
        scheduler.onSpoken = { text, length ->
            caption.value = Caption(text, now() + length + CAPTION_AFTER_MS)
            // The breath bed sits 8 dB lower while a line is said (guided-mode critique R11).
            session.duck(now() + length)
        }
    }

    /** The guided session's own track: the breath bed, the rep exhales and the silence that keeps earphones awake (G-A). */
    val session = SessionAudio(app)

    /** Settings → Sound & voice → Breath guide, Pace, When a set is done, and the done signals now on. */
    private var breathStyle = BreathStyle.AUTO
    private var pace = BreathPace.DEFAULT
    private var breathFirstMinute = false
    var guideOptions = GuideOptions()

    /** True while the player keeps the session track open (a guided session on screen). */
    private var sessionOpen = false

    /**
     * Opens or closes the session track: open while the player is on screen with the hands-free guide on
     * (Auto or Ask) or a breath bed (Real breath or Air) chosen. Main thread.
     */
    fun sessionTrack(o: Owner, open: Boolean) {
        if (owner !== o && open) return
        if (open == sessionOpen) return
        sessionOpen = open
        if (open) session.start(o.clock, pace.takeIf { breathStyle.isBed }) else session.stop()
    }

    /** The bed the running hold plays now, for the dot too (one source: R12). */
    fun bedFor(state: PlayerState, spoken: Boolean): BreathBed? =
        // The chosen style (Auto too): the session track resolves it by the output, also when that changes.
        PlayerCuePlan.bed(state, breathStyle, pace, spoken, firstMinute = breathFirstMinute)

    /** The breath pace in use (the dot follows it). */
    fun pace(): BreathPace = pace

    /** A screen that owns the cues while it is shown, with the clock its cues are timed on. */
    class Owner internal constructor(internal val clock: () -> Long) {
        internal var attached = false
    }

    /** The clock used when no screen owns the cues (and the default owner clock). */
    private val idleClock = MonotonicClock()
    private var owner: Owner? = null

    /** Now, on the owner's clock. */
    fun now(): Long = (owner?.clock ?: idleClock)()

    /** The screen's haptics; null when no screen with cues is showing. */
    var haptics: Haptics? = null

    /** The camera coach's voice while it is open: said at the cue volume, its start and end reported back. */
    var speaker: CueSpeaker? = null
        set(v) {
            field?.listener = null
            field = v
            v?.volume = volume
            v?.listener = object : SpeechListener {
                // The engine calls back on its own thread; the scheduler is main-thread only. By the time a
                // callback runs here a newer line may have been said: an older line's start or end is
                // dropped, so it can't clear the newer line's protection (code review S1).
                override fun started(utteranceId: String) {
                    main.post { if (speaker === v && v.latestUtterance == utteranceId) scheduler.speechStarted(now()) }
                }

                override fun ended(utteranceId: String) {
                    main.post { if (speaker === v && v.latestUtterance == utteranceId) scheduler.speechEnded() }
                }
            }
        }

    /** 0 to 1: Settings → Sound & voice → Cue volume, applied on top of the media volume (tones and voice). */
    var volume = 0.8f
        private set

    private var detail = VoiceDetail.STANDARD
    private var detailPicked = false

    private val a11y = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager

    /** True while TalkBack is on: an unpicked voice detail is then Minimal (R19). */
    fun talkBack(): Boolean = runCatching { a11y?.isTouchExplorationEnabled == true }.getOrDefault(false)

    /** [talkBack], kept up to date when TalkBack is turned on or off mid-session (code review L8). */
    val talkBackOn = MutableStateFlow(talkBack())

    init {
        runCatching { a11y?.addTouchExplorationStateChangeListener { on -> main.post { talkBackOn.value = on } } }
    }

    /** The last player state seen and its owner, to re-plan when measured lengths land. */
    private var lastPlayer: Pair<Owner, PlayerState>? = null

    /**
     * True when nothing is said and no line is due in the next few seconds: the line measurer renders only
     * then, so it never delays a line on the engine's one synthesis thread (code review M1).
     */
    fun speechQuiet(): Boolean = scheduler.speechQuiet(now(), MeasureQueue.QUIET_WINDOW_MS)

    /** A batch of line lengths was measured: the player's plan is laid out again with them (code review L3). */
    fun lengthsChanged() {
        val (o, s) = lastPlayer ?: return
        player(o, s)
    }

    private var pool: SoundPool? = null
    private var poolUsers = 0
    private val ids = HashMap<CueSound, Int>()
    private val loaded = HashSet<Int>()

    /** A sample asked for before its sound had loaded: played as soon as it has. */
    private var pendingSample: Float? = null

    /** The clock for a screen with no clock of its own (the camera coach). */
    fun newOwnerClock(): () -> Long = idleClock

    /** A new [Owner] for a screen whose cues are timed on [clock]; it owns nothing until [attach]. */
    fun newOwner(clock: () -> Long = idleClock): Owner = Owner(clock)

    /**
     * [o]'s screen is shown: it owns the cues from now on. The previous owner's plan, speech and focus end
     * here, so nothing of one screen plays on the other.
     */
    fun attach(o: Owner) {
        if (owner === o) return
        if (owner != null) scheduler.stop(now())
        owner = o
        if (!o.attached) acquireSounds()
        o.attached = true
    }

    /**
     * The screen of [o] went away. Only when it is still the owner: the plan, speech and focus end and the
     * player's memory of the last workout is cleared. Either way its hold on the sounds is let go.
     */
    fun detach(o: Owner) {
        if (!o.attached) return
        o.attached = false
        if (owner === o) {
            scheduler.stop(now())
            playerCues.reset()
            lastPlayer = null
            owner = null
        }
        releaseSounds()
    }

    fun isOwner(o: Owner): Boolean = owner === o

    /** The screen of [o] went to the background: nothing more is heard (the notification takes over). */
    fun pause(o: Owner) {
        if (owner === o) scheduler.stop(now())
    }

    fun apply(settings: AppSettings) {
        volume = settings.cueVolume.coerceIn(0, 100) / 100f
        // Cue volume 0 is Sounds and Voice off for the scheduler: no focus, so music never ducks for a cue nobody hears.
        val audible = volume > 0f
        scheduler.outputs = CueOutputs(sounds = settings.cueSounds && audible, voice = settings.voiceCues && audible)
        speaker?.volume = volume
        quietOnSilent = settings.quietOnSilent
        detail = settings.voiceDetail
        detailPicked = settings.voiceDetailPicked
        breathStyle = settings.breathStyle
        pace = BreathPace.decode(settings.breathPace)
        breathFirstMinute = settings.breathFirstMinute
        session.style = breathStyle
        session.voice = settings.breathVoice
        // A new pace or style: its loops are rendered ahead, off the audio thread (code review F7).
        if (sessionOpen && breathStyle.isBed) session.prepare(pace)
        session.volume = volume
        guideOptions = guideOptions.copy(tempo = settings.tempo, repBreath = settings.repBreath)
    }

    /** True when the media volume is all the way down (cues are then felt and seen only). */
    fun mediaMuted(): Boolean = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }.getOrDefault(false)

    /** A new player state: the sound of the change and a fresh plan (only while [o] owns the cues). */
    fun player(o: Owner, state: PlayerState) {
        if (owner === o) {
            lastPlayer = o to state
            val d = VoiceRules.detail(detail, detailPicked, talkBack())
            playerCues.update(
                state, now(), d, holdVoice, guide = guideOptions, pace = pace, bell = breathStyle == BreathStyle.BELL,
            )
            session.setBed(if (scheduler.outputs.sounds) bedFor(state, holdVoice != null) else null)
            // The rep exhales of the tempo count (off by default: item 13), on the same session track.
            session.shots(if (scheduler.outputs.sounds) GuidePlan.repBreaths(state, d, holdVoice, guideOptions) else emptyList())
        }
    }

    /** A cue for something that just happened outside the player's states (a PR on the summary). */
    fun event(cue: PlannedCue) = scheduler.event(cue, now())

    /** How long until the sound now playing has ended (0 when none is): a PR waits for the finish chord. */
    fun msUntilQuiet(): Long = (scheduler.soundUntil - now()).coerceAtLeast(0)

    /** A camera coach line; true when it was said. */
    fun say(text: String, level: CueLevel, fallback: CueSound? = null): Boolean = scheduler.say(text, level, now(), fallback)

    /** Runs [o]'s timeline on the main thread until cancelled: each cue at its time, to within a frame. */
    suspend fun drive(o: Owner) {
        while (true) {
            if (owner === o) scheduler.tick(o.clock())
            val next = if (owner === o) scheduler.nextDueAt() else null
            delay(if (next == null) IDLE_MS else (next - o.clock()).coerceIn(1, STEP_MS))
        }
    }

    /** Holds the sounds loaded while a screen with cues (or the cue volume sheet) is open. */
    fun acquireSounds() {
        poolUsers++
        if (pool != null) return
        val p = SoundPool.Builder().setMaxStreams(MAX_STREAMS).setAudioAttributes(attributes).build()
        p.setOnLoadCompleteListener { pl, id, status ->
            // A late callback from a pool already released must not mark an id of the new pool as loaded.
            if (pl !== pool || status != 0) return@setOnLoadCompleteListener
            loaded += id
            val v = pendingSample
            if (v != null && id == ids[SAMPLE]) {
                pendingSample = null
                pl.play(id, v, v, 1, 0, 1f)
            }
        }
        ids.clear()
        loaded.clear()
        pool = p
        for (s in CueSound.entries) ids[s] = p.load(app, rawOf(s), 1)
    }

    /** Lets go of [acquireSounds]; the last one frees the decoded sounds (a failed load is retried next time). */
    fun releaseSounds() {
        poolUsers = (poolUsers - 1).coerceAtLeast(0)
        if (poolUsers > 0) return
        pool?.release()
        pool = null
        ids.clear()
        loaded.clear()
        pendingSample = null
    }

    /**
     * Settings → Cue volume → Play a sample: the go sound at [level] (0 to 1). Not during a call or with
     * the ringer quiet when asked; takes no focus (a sample is short, and nothing would give it back).
     */
    fun sample(level: Float) {
        if (port.inCall || port.quietForRinger || level <= 0f) return
        val p = pool ?: return
        val id = ids[SAMPLE] ?: return
        if (id in loaded) p.play(id, level, level, 1, 0, 1f) else pendingSample = level
    }

    private fun focusChanged(change: Int) {
        when (change) {
            // Another app took the focus for good: give our request back at once.
            AudioManager.AUDIOFOCUS_LOSS -> {
                policy.release()
                stopSpeech()
                scheduler.speechEnded()
            }
            // A call or another app's transient: the line being said stops; the request is abandoned on the next tick.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                policy.lost()
                stopSpeech()
                scheduler.speechEnded()
            }
            // A notification ding or another app's prompt: the system lowers us (Android 8+); a count isn't cut.
            else -> Unit
        }
    }

    // ---------------------------------------------------------------- CueSink

    override val voiceReady: Boolean get() = speaker?.ready == true

    override fun play(sound: CueSound) {
        val p = pool ?: return
        val id = ids[sound] ?: return
        if (id !in loaded) return
        p.play(id, volume, volume, 1, 0, 1f)
    }

    override fun speak(text: String) {
        speaker?.say(text)
    }

    override fun stopSpeech() {
        speaker?.stop()
    }

    override fun haptic(haptic: CueHaptic) {
        haptics?.play(haptic)
    }

    companion object {
        /** A caption stays this long after its line has been said. */
        const val CAPTION_AFTER_MS = 1_500L
        private const val MAX_STREAMS = 4
        private const val STEP_MS = 100L
        private const val IDLE_MS = 250L
        private val SAMPLE = CueSound.GO

        fun rawOf(s: CueSound): Int = when (s) {
            CueSound.TICK -> R.raw.cue_tick
            CueSound.GO -> R.raw.cue_go
            CueSound.REST_END -> R.raw.cue_rest_end
            CueSound.SET_DONE -> R.raw.cue_set_done
            CueSound.SIDE_SWITCH -> R.raw.cue_side_switch
            CueSound.PR -> R.raw.cue_pr
            CueSound.FINISH -> R.raw.cue_finish
            CueSound.HALFWAY -> R.raw.cue_halfway
            CueSound.INHALE -> R.raw.cue_inhale
            CueSound.EXHALE -> R.raw.cue_exhale
        }
    }
}

/** A spoken line shown as a caption until [untilMs] on the cue owner's clock. */
data class Caption(val text: String, val untilMs: Long)

/**
 * Owns the cues for as long as the composable that remembers it is shown: attaches when remembered,
 * detaches when forgotten. `remember { CueOwnership(engine, clock) }`.
 */
class CueOwnership(private val engine: CueEngine, clock: () -> Long) : RememberObserver {
    val owner: CueEngine.Owner = engine.newOwner(clock)

    override fun onRemembered() = engine.attach(owner)

    override fun onForgotten() = engine.detach(owner)

    override fun onAbandoned() = Unit
}

/** Cues for moments outside the player's states (the PR stamp); none in previews and screenshots. */
fun interface CueEvents {
    fun pr()

    companion object {
        val None = CueEvents { }
    }
}

val LocalCueEvents = staticCompositionLocalOf { CueEvents.None }
