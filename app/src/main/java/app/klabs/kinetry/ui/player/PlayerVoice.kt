package app.klabs.kinetry.ui.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.klabs.kinetry.R
import app.klabs.kinetry.audio.Caption
import app.klabs.kinetry.audio.CueEngine
import app.klabs.kinetry.audio.SpeechMeasurer
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.camera.CueSpeaker
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.SpokenNames
import app.klabs.kinetry.core.cue.HoldLines
import app.klabs.kinetry.core.cue.GuideLines
import app.klabs.kinetry.core.cue.HoldVoice
import app.klabs.kinetry.core.cue.sessionLines
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.cue.VoiceMode
import app.klabs.kinetry.core.cue.VoiceRules
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.ContentLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * What the hold screen shows of the spoken yoga timer (M-V): the line being said as a caption (R16), and
 * a notice when the voice fell back (English words for a Hindi session, or no voice: tones only, R20).
 */
data class VoiceUi(
    /** The line said last and until when it shows (on the player's clock): under a hold's timer, else above the bar. */
    val caption: Caption? = null,
    /** ENGLISH or TONES while the voice is on but can't speak the app's language; else null. */
    val notice: VoiceMode? = null,
    /** True when the voice is on for this session: the breath cycle starts after the opening line. */
    val spoken: Boolean = false,
    /** False with TalkBack on and our voice speaking: the timers then announce nothing themselves (R19). */
    val liveTimer: Boolean = true,
    /** Hides the fallback notice for this session (its OK); null: no OK (previews). */
    val onDismissNotice: (() -> Unit)? = null,
)

/** The voice state for the hold screen; [VoiceUi] with nothing in previews and screenshots. */
val LocalVoiceUi = staticCompositionLocalOf { VoiceUi() }

/** The spoken yoga timer's state as the route sees it. */
class PlayerVoice(val ui: VoiceUi, val holdVoice: HoldVoice?)

/** The `voice_yoga_*` strings in [HoldLines.KEYS] order. */
private val LINE_IDS = intArrayOf(
    R.string.voice_yoga_pose, R.string.voice_yoga_hold_for, R.string.voice_yoga_halfway, R.string.voice_yoga_ten_left,
    R.string.voice_yoga_switch_sides, R.string.voice_yoga_switch_short, R.string.voice_yoga_release, R.string.voice_yoga_next_up,
    R.string.voice_yoga_breathe_in, R.string.voice_yoga_breathe_out, R.string.voice_yoga_done, R.string.voice_yoga_next_up_pose,
    R.string.voice_yoga_seconds, R.string.voice_yoga_one_second, R.string.voice_yoga_minutes, R.string.voice_yoga_one_minute,
)

fun holdLines(context: Context): HoldLines = HoldLines.of(LINE_IDS.map { context.getString(it) })

/** The hands-free guide's lines in the app's language (the `voice_guide_*` strings, [GuideLines.KEYS] order). */
fun guideLines(context: Context): GuideLines = GuideLines.of(GUIDE_IDS.map { context.getString(it) })

private val GUIDE_IDS = listOf(
    R.string.voice_guide_intro,
    R.string.voice_guide_next_reps,
    R.string.voice_guide_next_reps_one,
    R.string.voice_guide_next_time,
    R.string.voice_guide_get_in_position,
    R.string.voice_guide_set_of,
    R.string.voice_guide_begin,
    R.string.voice_guide_more_n,
    R.string.voice_guide_last_one,
    R.string.voice_guide_set_done_rest,
    R.string.voice_guide_set_done,
    R.string.voice_guide_get_ready,
    R.string.voice_guide_ask_done,
    R.string.voice_guide_ask_start,
    R.string.voice_guide_signal_screen,
    R.string.voice_guide_signal_button,
    R.string.voice_guide_signal_tap,
    R.string.voice_guide_or,
    R.string.voice_guide_paused,
    R.string.voice_guide_resumed,
    R.string.voice_guide_summary,
    R.string.voice_guide_reps,
    R.string.voice_guide_one_rep,
)

/**
 * The player's voice for holds: its own speech engine at the calm yoga rate (R17; the rate of the language
 * actually spoken, so an English fallback speaks at the English rate) while the voice is on and the
 * session has a hold, handed to the cue scheduler as its speech sink while the player is shown (and again
 * when the camera coach hands back). Lines go through the fallback chain (R20), their lengths are measured
 * for the voice in use (R13: only while no line is due, the coming hold's lines first), and what is said
 * is shown as a caption ([CueEngine.caption]).
 */
@Composable
fun rememberPlayerVoice(
    entries: List<PlayerEntry>,
    cursor: Int,
    content: ContentRepository,
    settings: AppSettings,
    cues: CueEngine,
): PlayerVoice {
    val context = LocalContext.current
    val locale: Locale = LocalConfiguration.current.locales[0]
    val hasHolds = entries.any { it.kind == WorkKind.HOLD }
    // The hands-free guide speaks in any session (G-A): Full, or Auto/Ask with their prompts.
    val guided = settings.voiceDetail == app.klabs.kinetry.core.cue.VoiceDetail.GUIDED ||
        settings.setAdvance != app.klabs.kinetry.core.log.SetAdvance.MANUAL
    val on = settings.voiceCues && settings.cueVolume > 0 && (hasHolds || guided)
    val userRate = settings.voiceRate
    val rateFor: (String) -> Float = { lang -> VoiceRules.yogaRate(lang, userRate) }
    val speech = remember(locale, on) {
        if (on) AndroidSpeech(context, locale, manageFocus = false, rate = rateFor(locale.language), warmUp = true) else null
    }
    SideEffect {
        speech?.let {
            it.rateFor = rateFor
            it.rate = rateFor(it.spokenLocale.language)
            // Lengths are keyed on the voice in use and its rate from the start: before the engine is
            // ready no measurement matches, and estimates use the right rate (code review L2).
            if (on) {
                cues.lengths.voice = if (it.ready) it.voiceKey else ""
                cues.lengths.rate = it.rate
            }
        }
    }
    val speaker = remember(speech) { speech?.let { CueSpeaker(it, true) } }
    // The scheduler speaks through this engine while the player is shown; the camera coach puts its own
    // in while it is open, and this one goes back in when the player is started again.
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(speaker, lifecycle) {
        val sp = speaker ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            cues.speaker = sp
            awaitCancellation()
        }
    }
    DisposableEffect(speaker) {
        onDispose {
            if (speaker != null && cues.speaker === speaker) {
                cues.stopSpeech()
                cues.speaker = null
            }
            speaker?.shutdown()
        }
    }

    // The engine starts in the background: follow it until it is ready or has failed.
    var mode by remember(speech) { mutableStateOf<VoiceMode?>(null) }
    LaunchedEffect(speech) {
        val s = speech ?: return@LaunchedEffect
        repeat(VOICE_POLLS) {
            if (s.ready || s.failed) {
                mode = s.mode
                return@LaunchedEffect
            }
            delay(VOICE_POLL_MS)
        }
        mode = if (s.ready) s.mode else VoiceMode.TONES
    }

    val ownLines = remember(context, locale) { holdLines(context) }
    val ownGuide = remember(context, locale) { guideLines(context) }
    val english = mode == VoiceMode.ENGLISH && locale.language != "en"
    // English words need English names: the app's content is in its own language.
    val englishContent by produceState<ContentRepository?>(null, english) {
        if (english) value = withContext(Dispatchers.Default) { runCatching { ContentLoader.load(context, Locale.ENGLISH) }.getOrNull() }
    }
    val holdVoice = remember(on, english, ownLines, englishContent, content, guided) {
        if (!on) {
            null
        } else {
            val repo = if (english) englishContent else content
            val lang = if (english) "en" else locale.language
            HoldVoice(
                if (english) HoldLines.English else ownLines,
                { id -> repo?.exercise(id)?.let { SpokenNames.of(id, it.name, lang) } },
                cues.lengths::lengthMs,
                { id -> content.exercise(id)?.discipline == Discipline.YOGA },
                guide = if (guided) (if (english) GuideLines.English else ownGuide) else null,
            )
        }
    }
    DisposableEffect(holdVoice) {
        cues.holdVoice = holdVoice
        onDispose { if (cues.holdVoice === holdVoice) cues.holdVoice = null }
    }

    // Measure the session's lines once the voice is known (kept in the cache for the next session), only
    // while nothing is said or due, and re-plan once a batch has landed (code review M1, L3).
    val measurer = remember(speech) {
        speech?.let { SpeechMeasurer(context, cues.lengths, quiet = cues::speechQuiet, onBatch = cues::lengthsChanged) }
    }
    DisposableEffect(measurer) {
        onDispose {
            measurer?.close()
            if (measurer != null) SpeechMeasurer.save(context, cues.lengths)
        }
    }
    val playing = mode == VoiceMode.OWN || mode == VoiceMode.ENGLISH
    LaunchedEffect(measurer, mode, holdVoice, userRate, cursor) {
        val s = speech ?: return@LaunchedEffect
        val m = measurer ?: return@LaunchedEffect
        val v = holdVoice ?: return@LaunchedEffect
        if (playing) m.measure(s, v.sessionLines(entries, cursor))
    }

    val said by cues.caption.collectAsState()
    val caption = said?.takeIf { on }
    // OK on the notice hides it for this session (a new session shows it again).
    var noticeHidden by rememberSaveable(on) { mutableStateOf(false) }
    val notice = mode?.takeIf { on && it != VoiceMode.OWN && !noticeHidden }
    val talkBack by cues.talkBackOn.collectAsState()
    val ui = VoiceUi(
        caption = caption,
        notice = notice,
        spoken = on,
        liveTimer = VoiceRules.liveTimer(talkBack, voiceSpeaks = on && mode != VoiceMode.TONES),
        onDismissNotice = { noticeHidden = true },
    )
    return PlayerVoice(ui, holdVoice)
}

private const val VOICE_POLLS = 50
private const val VOICE_POLL_MS = 200L
