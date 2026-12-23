package app.klabs.kinetry.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import androidx.compose.runtime.staticCompositionLocalOf
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.core.cue.AudioPort
import app.klabs.kinetry.core.cue.CueHaptic
import app.klabs.kinetry.core.cue.CueLevel
import app.klabs.kinetry.core.cue.CueOutputs
import app.klabs.kinetry.core.cue.CueScheduler
import app.klabs.kinetry.core.cue.CueSink
import app.klabs.kinetry.core.cue.CueSound
import app.klabs.kinetry.core.cue.FocusPolicy
import app.klabs.kinetry.core.cue.PlannedCue
import app.klabs.kinetry.core.cue.PlayerCues
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.MonotonicClock
import app.klabs.kinetry.ui.Haptics
import kotlinx.coroutines.delay

/**
 * Cues as heard and felt in the app: the [CueScheduler] (the one owner of every cue) with SoundPool for
 * the tones, the camera coach's [CueSpeaker] for speech and the screen's [Haptics]. Lives as long as the
 * process; used from the main thread only.
 *
 * Sounds play as navigation guidance (they follow the media volume, not the ringer), at the cue volume.
 * Focus follows [FocusPolicy]: nothing audible during a call or when focus is refused, music ducked once
 * per burst or line.
 */
class CueEngine(context: Context) : CueSink {
    private val app = context.applicationContext
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { change ->
            // A call or another app took the focus: we no longer hold it, and a line being said stops.
            if (change < 0) {
                policy.lost()
                speaker?.stop()
            }
        }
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

    /** The coach's clock, for lines said outside the player (the player passes its own). */
    private val clock = MonotonicClock()

    /** The screen's haptics; null when no screen with cues is showing. */
    var haptics: Haptics? = null

    /** The camera coach's voice while it is open. */
    var speaker: CueSpeaker? = null

    /** 0 to 1: Settings → Sound & voice → Cue volume, applied on top of the media volume. */
    var volume = 0.8f

    private var detail = VoiceDetail.STANDARD

    private var pool: SoundPool? = null
    private val ids = HashMap<CueSound, Int>()
    private val loaded = HashSet<Int>()

    /** Loads the sounds (once): call when a screen with cues opens, so the first cue is ready. */
    fun prepare() {
        if (pool != null) return
        val p = SoundPool.Builder().setMaxStreams(MAX_STREAMS).setAudioAttributes(attributes).build()
        p.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded += id }
        for (s in CueSound.entries) ids[s] = p.load(app, rawOf(s), 1)
        pool = p
    }

    fun apply(settings: AppSettings) {
        scheduler.outputs = CueOutputs(sounds = settings.cueSounds, voice = settings.voiceCues)
        volume = settings.cueVolume.coerceIn(0, 100) / 100f
        quietOnSilent = settings.quietOnSilent
        detail = settings.voiceDetail
    }

    /** True when the media volume is all the way down (cues are then felt and seen only). */
    fun mediaMuted(): Boolean = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }.getOrDefault(false)

    /** A new player state: the sound of the change and a fresh plan. */
    fun player(state: PlayerState, now: Long) = playerCues.update(state, now, detail)

    /** A cue for something that just happened outside the player's states (a PR on the summary), at [now] on the caller's clock. */
    fun event(cue: PlannedCue, now: Long = clock()) = scheduler.event(cue, now)

    /** A camera coach line; true when it was said. */
    fun say(text: String, level: CueLevel, fallback: CueSound? = null): Boolean = scheduler.say(text, level, clock(), fallback)

    /** Runs the timeline on the main thread until cancelled: each cue at its time, to within a frame. */
    suspend fun drive(now: () -> Long = clock) {
        while (true) {
            val t = now()
            scheduler.tick(t)
            val next = scheduler.nextDueAt()
            delay(if (next == null) IDLE_MS else (next - now()).coerceIn(1, STEP_MS))
        }
    }

    /** The screen went away or to the background: nothing more is heard (the notification takes over). */
    fun stop(now: Long = clock()) = scheduler.stop(now)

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
        private const val MAX_STREAMS = 4
        private const val STEP_MS = 100L
        private const val IDLE_MS = 250L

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

/** Cues for moments outside the player's states (the PR stamp); none in previews and screenshots. */
fun interface CueEvents {
    fun pr()

    companion object {
        val None = CueEvents { }
    }
}

val LocalCueEvents = staticCompositionLocalOf { CueEvents.None }
