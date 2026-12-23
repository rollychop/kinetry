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
import app.klabs.kinetry.core.cue.HoldVoice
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
    /** The line said last and until when it shows (on the player's clock) under the hold's timer. */
    val caption: Caption? = null,
    /** ENGLISH or TONES while the voice is on but can't speak the app's language; else null. */
    val notice: VoiceMode? = null,
    /** True when the voice is on for this session: the breath cycle starts after the opening line. */
    val spoken: Boolean = false,
    /** False with TalkBack on and our voice speaking: the rest timer then announces nothing itself (R19). */
    val liveTimer: Boolean = true,
)

/** The voice state for the hold screen; [VoiceUi] with nothing in previews and screenshots. */
val LocalVoiceUi = staticCompositionLocalOf { VoiceUi() }

/** The spoken yoga timer's state as the route sees it. */
class PlayerVoice(val ui: VoiceUi, val holdVoice: HoldVoice?)

/** The `voice_yoga_*` strings in [HoldLines.KEYS] order. */
private val LINE_IDS = intArrayOf(
    R.string.voice_yoga_pose, R.string.voice_yoga_hold_for, R.string.voice_yoga_halfway, R.string.voice_yoga_ten_left,
    R.string.voice_yoga_switch_sides, R.string.voice_yoga_switch_short, R.string.voice_yoga_release, R.string.voice_yoga_next_up,
    R.string.voice_yoga_breathe_in, R.string.voice_yoga_breathe_out, R.string.voice_yoga_done,
)

fun holdLines(context: Context): HoldLines = HoldLines.of(LINE_IDS.map { context.getString(it) })

/** Every fixed line a session can say, for measuring their lengths up front (R13). */
fun sessionLines(entries: List<PlayerEntry>, voice: HoldVoice): Set<String> {
    val l = voice.lines
    val names = entries.mapNotNull { voice.name(it.exerciseId)?.takeIf { n -> n.isNotBlank() } }.distinct()
    val out = linkedSetOf(l.halfway, l.tenLeft, l.switchSides, l.switchShort, l.release, l.breatheIn, l.breatheOut, l.release + " " + l.done)
    for (e in entries.filter { it.kind == WorkKind.HOLD }) {
        val n = voice.name(e.exerciseId)?.takeIf { it.isNotBlank() } ?: continue
        out += l.pose(n)
        out += l.pose(n) + " " + l.holdFor(e.holdSec ?: 30)
    }
    for (n in names) out += l.release + " " + l.nextUp(n)
    return out
}

/**
 * The player's voice for holds: its own speech engine at the calm yoga rate (R17) while the voice is on
 * and the session has a hold, handed to the cue scheduler as its speech sink while the player is shown
 * (and again when the camera coach hands back). Lines go through the fallback chain (R20), their lengths
 * are measured for the voice in use (R13), and what is said is shown as a caption ([CueEngine.caption]).
 */
@Composable
fun rememberPlayerVoice(
    entries: List<PlayerEntry>,
    content: ContentRepository,
    settings: AppSettings,
    cues: CueEngine,
): PlayerVoice {
    val context = LocalContext.current
    val locale: Locale = LocalConfiguration.current.locales[0]
    val hasHolds = entries.any { it.kind == WorkKind.HOLD }
    val on = settings.voiceCues && settings.cueVolume > 0 && hasHolds
    val rate = VoiceRules.yogaRate(locale.language, settings.voiceRate)
    val speech = remember(locale, on) { if (on) AndroidSpeech(context, locale, manageFocus = false, rate = rate) else null }
    SideEffect { speech?.rate = rate }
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
    val english = mode == VoiceMode.ENGLISH && locale.language != "en"
    // English words need English names: the app's content is in its own language.
    val englishContent by produceState<ContentRepository?>(null, english) {
        if (english) value = withContext(Dispatchers.Default) { runCatching { ContentLoader.load(context, Locale.ENGLISH) }.getOrNull() }
    }
    val holdVoice = remember(on, english, ownLines, englishContent, content) {
        if (!on) {
            null
        } else {
            val repo = if (english) englishContent else content
            val lang = if (english) "en" else locale.language
            HoldVoice(
                if (english) HoldLines.English else ownLines,
                { id -> repo?.exercise(id)?.let { SpokenNames.of(id, it.name, lang) } },
                cues.lengths::lengthMs,
            )
        }
    }
    DisposableEffect(holdVoice) {
        cues.holdVoice = holdVoice
        onDispose { if (cues.holdVoice === holdVoice) cues.holdVoice = null }
    }

    // Measure the session's lines once the voice is known (kept in the cache for the next session).
    val measurer = remember(speech) { speech?.let { SpeechMeasurer(context, cues.lengths) } }
    DisposableEffect(measurer) {
        onDispose {
            measurer?.close()
            if (measurer != null) SpeechMeasurer.save(context, cues.lengths)
        }
    }
    LaunchedEffect(measurer, mode, holdVoice) {
        val s = speech ?: return@LaunchedEffect
        val m = measurer ?: return@LaunchedEffect
        val v = holdVoice ?: return@LaunchedEffect
        if (mode == VoiceMode.OWN || mode == VoiceMode.ENGLISH) m.measure(s, sessionLines(entries, v))
    }

    val said by cues.caption.collectAsState()
    val caption = said?.takeIf { on }
    val notice = mode?.takeIf { on && it != VoiceMode.OWN }
    val talkBack = remember { cues.talkBack() }
    val ui = VoiceUi(
        caption = caption,
        notice = notice,
        spoken = on,
        liveTimer = VoiceRules.liveTimer(talkBack, voiceSpeaks = on && mode != VoiceMode.TONES),
    )
    return PlayerVoice(ui, holdVoice)
}

private const val VOICE_POLLS = 50
private const val VOICE_POLL_MS = 200L
