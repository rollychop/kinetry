package app.klabs.kinetry.ui.replay

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.klabs.kinetry.R
import app.klabs.kinetry.designsystem.R as DsR
import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.camera.CoachJoints
import app.klabs.kinetry.camera.CoachMarks
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.core.coach.CoachState
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.HoldPhase
import app.klabs.kinetry.core.coach.PoseHoldCoach
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.replay.NormRect
import app.klabs.kinetry.core.replay.Replay
import app.klabs.kinetry.core.replay.ReplayFormat
import app.klabs.kinetry.core.replay.ReplayTimeline
import app.klabs.kinetry.core.replay.TuningExport
import app.klabs.kinetry.data.LogTransfer
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.camera.CameraChrome
import app.klabs.kinetry.ui.camera.ChromeInsets
import app.klabs.kinetry.ui.camera.CueLine
import app.klabs.kinetry.ui.camera.OutlinedNumeral
import app.klabs.kinetry.ui.camera.SkeletonOverlay
import app.klabs.kinetry.ui.camera.angleLabel
import app.klabs.kinetry.ui.camera.angleStemFor
import app.klabs.kinetry.ui.camera.angleStems
import app.klabs.kinetry.ui.camera.clock
import app.klabs.kinetry.ui.camera.cueWords
import app.klabs.kinetry.ui.camera.noRepReason
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.player.DangerButton
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.launch
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the overflow opened. */
enum class ReplaySheet { EXPORT, DELETE, REPS }

/** File work behind the replay screen's overflow. */
interface ReplayFileActions {
    /** Copies the raw `.krec` to [out]. */
    suspend fun writeRaw(out: java.io.OutputStream)

    /** Deletes the replay (its set stays). */
    fun delete()

    object None : ReplayFileActions {
        override suspend fun writeRaw(out: java.io.OutputStream) = Unit
        override fun delete() = Unit
    }
}

/**
 * Builds what the live coach would have drawn at a moment of a replay: the pose (interpolated), the coach
 * state as recorded (count, key angle, hold time, tracking), the cue shown then, and the overlay's marks, so
 * [SkeletonOverlay] and the chrome behave exactly as live.
 */
class ReplayFeeds(val timeline: ReplayTimeline, private val spec: CameraSpec?) {
    private val replay = timeline.replay
    private val poseCues: Map<String, Cue> = spec?.let { s ->
        (runCatching { Coaches.create(s) }.getOrNull() as? PoseHoldCoach)?.allCues()?.associateBy { it.key }
    }.orEmpty()

    /** The cue for a recorded key (S5): fixed cues, framing, the exercise's own cues, Switch sides; anything else hides the card. */
    fun cue(key: String): Cue? {
        if (key.isEmpty()) return null
        CueKey.fromKey(key)?.let { return it.cue }
        FramingStatus.entries.firstOrNull { it.key == key }?.let { return it.cue }
        if (key == CoachPipeline.SWITCH_SIDES.key) return CoachPipeline.SWITCH_SIDES
        return poseCues[key]
    }

    fun stateAt(t: Long): CoachState? {
        val i = timeline.indexAt(t)
        if (i < 0) return null
        val framed = replay.framed(i)
        return CoachState(
            timestampMs = replay.time(i),
            framing = if (framed) FramingStatus.OK else FramingStatus.STEP_BACK,
            reps = timeline.repCountAt(t), noReps = timeline.noRepCountAt(t), repsBySide = emptyMap(),
            holdSeconds = replay.holdSeconds(i) ?: 0.0, holdPhase = replay.holdPhase(i),
            cue = timeline.cueAt(t)?.let { cue(it.key) }, spoken = null,
            keyLabel = replay.header.keyLabel, keyAngle = replay.keyAngle(i), side = replay.side(i), event = null,
            tracking = replay.tracking(i), ready = replay.ready(i), workingSide = replay.workingSide(i),
        )
    }

    fun feedAt(t: Long, interpolate: Boolean = true): CoachFeed? {
        val state = stateAt(t) ?: return null
        val pose = timeline.frameAt(t, interpolate) ?: return null
        return CoachFeed(
            phase = CoachPhase.LIVE, framing = state.framing, state = state, pose = pose, marks = marks(state, pose),
        )
    }

    private fun marks(state: CoachState, frame: app.klabs.kinetry.core.pose.PoseFrame): CoachMarks? {
        val spec = spec ?: return null
        if (frame.isEmpty) return null
        val key = runCatching { CoachJoints.keyTriple(spec, state.keyLabel, state.keyAngle, frame, state.workingSide) }.getOrNull()
        val paused = !state.tracking || state.framing != FramingStatus.OK
        val cue = state.cue?.takeIf { it.priority != CuePriority.INFO }
        val flagged = if (paused || cue == null) emptyList() else runCatching { CoachJoints.flagged(spec, cue, frame, state.side) }.getOrDefault(emptyList())
        val cueAngle = if (paused || cue == null) null else runCatching { CoachJoints.cueAngle(spec, state.keyLabel, cue, frame, state.side) }.getOrNull()
        return CoachMarks(key, state.keyAngle, flagged, cueAngle)
    }

    /** The fault cue shown most often (for the summary TalkBack reads first), or null. */
    fun topCue(): Cue? = timeline.cues.mapNotNull { m -> cue(m.key)?.takeIf { it.priority != CuePriority.INFO } }
        .groupingBy { it.key }.eachCount().maxByOrNull { it.value }?.key?.let(::cue)
}

/** The playback speeds offered. */
val REPLAY_SPEEDS = listOf(0.5f, 1f, 2f)

/**
 * The motion replay (always dark camera chrome, B2): the set's skeleton on a ruled graphite grid, framed to
 * the body, with the count (or hold timer), the key angle's pill and the cue card as they were at the
 * playhead; a scrubber with rep, no-rep and cue marks; play/pause, previous/next rep and 0.5× · 1× · 2×.
 * Playback is silent (no voice, haptics or rep sounds). It autoplays once at 1× from the start; with reduced
 * motion it opens paused on the first rep's lowest frame and jumps without tweening.
 *
 * @param frozen tests: the playhead stays put even while "playing".
 */
@Composable
fun ReplayScreen(
    feeds: ReplayFeeds,
    exercise: Exercise?,
    mirrorPreference: Boolean,
    cueText: CueText,
    onBack: () -> Unit,
    files: ReplayFileActions = ReplayFileActions.None,
    toast: ToastState? = null,
    initialPlayheadMs: Long? = null,
    initialPlaying: Boolean? = null,
    initialSheet: ReplaySheet? = null,
    frozen: Boolean = false,
) {
    val tl = feeds.timeline
    val reduce = Kt.reduceMotion
    var playhead by rememberSaveable { mutableLongStateOf(initialPlayheadMs ?: if (reduce) tl.openingMs() else 0L) }
    var playing by rememberSaveable { mutableStateOf(initialPlaying ?: !reduce) }
    var speed by rememberSaveable { mutableStateOf(1f) }
    var sheet by rememberSaveable { mutableStateOf(initialSheet) }
    var announce by remember { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { playing = false }
    val duration = tl.durationMs
    val speedNow by rememberUpdatedState(speed)
    // The playhead follows the display's frames only while playing and on screen.
    LaunchedEffect(playing, frozen) {
        if (!playing || frozen) return@LaunchedEffect
        if (playhead >= duration) playhead = 0
        // The playhead is worked out from the frame clock's nanos since a base (never summed whole ms,
        // which ran 2–4 % slow); a seek or a speed change starts a new base at the last frame.
        var last = withFrameNanos { it }
        var baseNanos = last
        var basePlay = playhead
        var baseSpeed = speedNow
        var shown = playhead
        while (playing) {
            val now = withFrameNanos { it }
            if (playhead != shown || speedNow != baseSpeed) { baseNanos = last; basePlay = playhead; baseSpeed = speedNow }
            shown = ReplayTimeline.advanceNanos(basePlay, now - baseNanos, baseSpeed, duration)
            playhead = shown
            last = now
            if (playhead >= duration) playing = false
        }
    }
    val words = jumpWords(feeds)
    fun jump(a: ReplayTimeline.Attempt?) {
        if (a == null) return
        playhead = a.startMs
        announce = words(a)
    }
    val actions = ReplayActions(
        togglePlay = { if (playing) playing = false else { if (playhead >= duration) playhead = 0; playing = true } },
        seek = { t -> playhead = t.coerceIn(0, duration) },
        setPlaying = { playing = it },
        prev = { jump(tl.prevAttempt(playhead)) },
        next = { jump(tl.nextAttempt(playhead)) },
        speed = { speed = it },
        openSheet = { sheet = it },
        jumpTo = { a -> sheet = null; jump(a) },
    )
    ReplayContent(
        feeds, exercise, mirrorPreference, cueText, playhead, playing, speed, announce, actions, onBack,
    )
    ReplaySheets(sheet, feeds, files, toast, open = { sheet = it }, onDeleted = onBack, jumpTo = actions.jumpTo, playhead = playhead)
}

/** What the replay's controls do. */
class ReplayActions(
    val togglePlay: () -> Unit,
    val seek: (Long) -> Unit,
    val setPlaying: (Boolean) -> Unit,
    val prev: () -> Unit,
    val next: () -> Unit,
    val speed: (Float) -> Unit,
    val openSheet: (ReplaySheet) -> Unit,
    val jumpTo: (ReplayTimeline.Attempt) -> Unit,
)

/** "Rep 4, KNEE 88°, counted." for a jump. */
@Composable
private fun jumpWords(feeds: ReplayFeeds): (ReplayTimeline.Attempt) -> String {
    val counted = stringResource(R.string.replay_jump_counted)
    val not = stringResource(R.string.replay_jump_not_counted)
    val stem = angleStemFor(feeds.timeline.replay.header.keyLabel) ?: feeds.timeline.replay.header.keyLabel
    return remember(counted, not, stem) {
        { a ->
            val angle = angleLabel(stem, a.bottomAngle.toDouble()) ?: stem
            (if (a.counted) counted else not).format(a.index, angle)
        }
    }
}

@Composable
private fun ReplayContent(
    feeds: ReplayFeeds,
    exercise: Exercise?,
    mirrorPreference: Boolean,
    cueText: CueText,
    playhead: Long,
    playing: Boolean,
    speed: Float,
    announce: String,
    actions: ReplayActions,
    onBack: () -> Unit,
) {
    val tl = feeds.timeline
    val replay = tl.replay
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    val feed = remember(feeds, playhead) { feeds.feedAt(playhead, interpolate = true) }
    val index = tl.indexAt(playhead)
    val mirror = mirrorPreference && index >= 0 && replay.cameraAt(index).front
    val fit = tl.frame
    Box(Modifier.fillMaxSize().background(CameraChrome.graphite)) {
        if (landscape) {
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Stage(feeds, feed, fit, mirror, cueText, playhead, Modifier.weight(1f).fillMaxHeight(), landscape = true)
                Column(
                    Modifier.width(300.dp).fillMaxHeight().padding(12.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TopBar(feeds, exercise, onBack, actions)
                    Controls(feeds, playhead, playing, speed, actions, compact = true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TopBar(feeds, exercise, onBack, actions, Modifier.padding(horizontal = 4.dp))
                Stage(feeds, feed, fit, mirror, cueText, playhead, Modifier.weight(1f).fillMaxWidth())
                Controls(feeds, playhead, playing, speed, actions, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            }
        }
        // Jumps to a rep are said once (never during playback).
        Text(
            announce, Modifier.align(Alignment.TopStart).size(1.dp).alpha(0f)
                .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce },
        )
    }
}

/**
 * The ruled graphite grid with the skeleton, the count (or hold timer) and the cue card. Portrait: count,
 * figure and card in a column, so a cue that wraps never covers the feet (the card's slot keeps the tallest
 * height seen, so the figure doesn't jump). Landscape: count top-left and card bottom-left in a side column,
 * the figure using the stage's full height beside them.
 */
@Composable
private fun Stage(
    feeds: ReplayFeeds, feed: CoachFeed?, fit: NormRect, mirror: Boolean, cueText: CueText, playhead: Long, modifier: Modifier,
    landscape: Boolean = false,
) {
    val tl = feeds.timeline
    val header = tl.replay.header
    val stem = angleStemFor(header.keyLabel)
    val stems = angleStems()
    val state = feed?.state
    val paused = state != null && (!state.tracking || state.framing != FramingStatus.OK)
    val density = LocalDensity.current
    var cueSlot by remember(tl) { mutableIntStateOf(0) }
    val figure: @Composable (Modifier) -> Unit = { m ->
        if (feed != null) SkeletonOverlay({ feed }, mirror, m, stem = stem, stems = stems, fit = fit)
    }
    val numeral: @Composable (Boolean) -> Unit = { compact ->
        if (header.isHold) HoldNumeral(feeds, state, paused, compact) else RepNumeral(feeds, playhead, state, paused, compact)
    }
    BoxWithConstraints(modifier) {
        GridBackground(Modifier.fillMaxSize())
        if (landscape) {
            val side = (maxWidth * 0.4f).coerceIn(168.dp, 260.dp)
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(side).fillMaxHeight().padding(12.dp)) {
                    numeral(true)
                    Spacer(Modifier.weight(1f))
                    ReplayCueCard(feeds, state, cueText, paused, Modifier.fillMaxWidth())
                }
                figure(Modifier.weight(1f).fillMaxHeight().padding(8.dp))
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.TopCenter) { numeral(false) }
                figure(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
                Box(
                    Modifier.fillMaxWidth().heightIn(min = with(density) { cueSlot.toDp() }.coerceAtLeast(CUE_SLOT_MIN))
                        .onSizeChanged { if (it.height > cueSlot) cueSlot = it.height },
                    contentAlignment = Alignment.Center,
                ) {
                    ReplayCueCard(feeds, state, cueText, paused, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 560.dp))
                }
            }
        }
    }
}

/** The cue card's slot is never shorter than one card (64dp + padding), so the first cue doesn't move the figure. */
private val CUE_SLOT_MIN = 80.dp

@Composable
private fun GridBackground(modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics { }) {
        val step = 16.dp.toPx()
        val line = Color.White.copy(alpha = 0.06f)
        var x = step
        while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
        var y = step
        while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y), 1f); y += step }
    }
}

private fun numeral(style: TextStyle, alpha: Float = 1f) =
    style.copy(shadow = Shadow(CameraChrome.numeralHalo, Offset.Zero, 16f), color = Color.White.copy(alpha = alpha))

/** The count at the playhead (no target: a replay shows what happened). Changes instantly, no bump. */
@Composable
private fun RepNumeral(feeds: ReplayFeeds, playhead: Long, state: CoachState?, paused: Boolean, compact: Boolean = false) {
    val reps = state?.reps ?: 0
    val last = feeds.timeline.attempts.lastOrNull { it.endMs <= playhead }
    val recentNoRep = last?.takeIf { !it.counted && playhead - it.endMs < NO_REP_SHOW_MS }
    Column(horizontalAlignment = if (compact) Alignment.Start else Alignment.CenterHorizontally) {
        if (compact) {
            OutlinedNumeral(reps.toString(), numeral(Kt.type.numeralL, if (paused) 0.4f else 1f), Modifier)
            Spacer(Modifier.height(6.dp))
        } else {
            OutlinedNumeral(reps.toString(), numeral(Kt.type.numeralXL, if (paused) 0.4f else 1f), Modifier.height(112.dp))
        }
        val why = recentNoRep?.reason
        val note = when {
            why != null -> stringResource(R.string.coach_no_rep_why, stringResource(noRepReason(why)))
            paused -> stringResource(R.string.coach_paused)
            else -> stringResource(R.string.coach_reps)
        }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(CameraChrome.scrim).padding(horizontal = 10.dp, vertical = 4.dp)) {
            AnnotationText(note, color = CameraChrome.white, maxLines = if (compact) 2 else 1)
        }
    }
}

/** The hold timer at the playhead (`m:ss`) with its phase and, when set, the goal. */
@Composable
private fun HoldNumeral(feeds: ReplayFeeds, state: CoachState?, paused: Boolean, compact: Boolean = false) {
    val held = (state?.holdSeconds ?: 0.0).toInt()
    val goal = feeds.timeline.replay.header.holdTargetSec.takeIf { it > 0 }
    val out = paused || state?.holdPhase == HoldPhase.GRACE || state?.holdPhase == HoldPhase.PAUSED
    Column(horizontalAlignment = if (compact) Alignment.Start else Alignment.CenterHorizontally) {
        OutlinedNumeral(clock(held), numeral(Kt.type.numeralL, if (out) 0.4f else 1f), Modifier)
        Spacer(Modifier.height(6.dp))
        // "Timer paused", not "Paused": the replay itself may be playing.
        val note = stringResource(if (out) R.string.replay_hold_paused else R.string.coach_hold)
            .let { n -> goal?.let { n + ANNOTATION_SEP + stringResource(R.string.coach_hold_goal, clock(it)) } ?: n }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(CameraChrome.scrim).padding(horizontal = 10.dp, vertical = 4.dp)) {
            AnnotationText(note, color = CameraChrome.white, maxLines = if (compact) 2 else 1)
        }
    }
}

/** The cue as it was at the playhead, in the live card's style; empty when no cue was shown. */
@Composable
private fun ReplayCueCard(feeds: ReplayFeeds, state: CoachState?, cueText: CueText, paused: Boolean, modifier: Modifier) {
    val shown = state?.cue ?: return
    val words = cueWords(shown, cueText)
    val good = shown.key == CueKey.LOOKS_GOOD.key
    val fault = !paused && shown.priority != CuePriority.INFO
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CameraChrome.card)
            .clearAndSetSemantics { contentDescription = words }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (fault) Diamond(Modifier.size(16.dp), Color.White, filled = false)
        CueLine(words, if (good) CameraChrome.muted else Color.White, Modifier.weight(1f))
    }
}

@Composable
private fun Diamond(modifier: Modifier, color: Color, filled: Boolean) {
    Canvas(modifier) { drawDiamond(Offset(size.width / 2, size.height / 2), size.width / 2, color, filled) }
}

private fun DrawScope.drawDiamond(c: Offset, r: Float, color: Color, filled: Boolean) {
    val s = 2.dp.toPx()
    val p = Path().apply { moveTo(c.x, c.y - r + s / 2); lineTo(c.x + r - s / 2, c.y); lineTo(c.x, c.y + r - s / 2); lineTo(c.x - r + s / 2, c.y); close() }
    if (filled) drawPath(p, color) else drawPath(p, color, style = Stroke(s))
}

/** Back, the title (with the summary TalkBack reads first) and the overflow. */
@Composable
private fun TopBar(feeds: ReplayFeeds, exercise: Exercise?, onBack: () -> Unit, actions: ReplayActions, modifier: Modifier = Modifier) {
    val header = feeds.timeline.replay.header
    val name = exercise?.name ?: header.exerciseId
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(header.startedAt, locale) {
        Instant.ofEpochMilli(header.startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d", locale))
    }
    val title = stringResource(R.string.replay_title, name, date)
    val why = partialReason(feeds.timeline.replay)?.let { stringResource(it) }
    val annotation = stringResource(R.string.replay_annotation) + if (why != null) ANNOTATION_SEP + stringResource(R.string.replay_partial) else ""
    val summary = summaryWords(feeds, name)
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DsR.string.common_back), onBack, size = 48.dp)
        Column(
            Modifier.weight(1f).padding(horizontal = 8.dp).semantics(mergeDescendants = true) {
                heading()
                contentDescription = "$title. $summary"
            },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AnnotationText(annotation, color = CameraChrome.muted, maxLines = 2)
            Text(title, style = Kt.type.titleS, color = Color.White, maxLines = 2)
            if (why != null) Text(why, style = Kt.type.bodyS, color = CameraChrome.muted)
        }
        RoundButton(Icons.Filled.MoreVert, stringResource(R.string.replay_more), { actions.openSheet(ReplaySheet.EXPORT) }, size = 48.dp)
    }
}

/** "Motion replay of squat, 58 seconds. 8 reps counted, 2 not counted. Most frequent cue: Go a bit lower." */
@Composable
private fun summaryWords(feeds: ReplayFeeds, name: String): String {
    val tl = feeds.timeline
    val secs = (tl.durationMs / 1000).toInt()
    val head = stringResource(R.string.replay_a11y_summary, name, pluralStringResource(R.plurals.replay_a11y_seconds, secs, secs))
    val parts = mutableListOf(head)
    if (tl.replay.header.isHold) {
        val held = tl.replay.holdSeconds(tl.replay.frameCount - 1)?.toInt() ?: 0
        parts += stringResource(R.string.replay_a11y_held, clock(held))
    } else {
        val reps = tl.attempts.count { it.counted }
        val no = tl.attempts.count { !it.counted }
        parts += pluralStringResource(R.plurals.replay_a11y_reps, reps, reps) + ", " + pluralStringResource(R.plurals.replay_a11y_noreps, no, no) + "."
    }
    val top = remember(feeds) { feeds.topCue() }
    val cueText = app.klabs.kinetry.ui.rememberCueText()
    if (top != null) parts += stringResource(R.string.replay_a11y_top_cue, cueText.long(top))
    partialReason(tl.replay)?.let { parts += stringResource(it) }
    return parts.joinToString(" ")
}

/** What a partial replay is missing, as one line (null: the replay is whole). */
fun partialReason(r: Replay): Int? = when {
    r.badChunks > 0 -> R.string.replay_partial_damaged
    r.truncatedReason == ReplayFormat.TRUNC_DISK_BEHIND -> R.string.replay_partial_busy
    r.truncatedReason == ReplayFormat.TRUNC_CAP -> R.string.replay_partial_cap
    r.truncatedReason != 0 || !r.complete -> R.string.replay_partial_cut
    else -> null
}

/** The elapsed time, the scrubber with its marks, then the transport and speed controls. */
@Composable
private fun Controls(
    feeds: ReplayFeeds, playhead: Long, playing: Boolean, speed: Float, actions: ReplayActions, modifier: Modifier = Modifier, compact: Boolean = false,
) {
    val tl = feeds.timeline
    val big = largeText()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val mono = Kt.type.annotation.copy(fontSize = Kt.type.label.fontSize, fontFeatureSettings = "tnum")
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            Text(clock((playhead / 1000).toInt()), style = mono, color = Color.White)
            Spacer(Modifier.weight(1f))
            Text(clock((tl.durationMs / 1000).toInt()), style = mono, color = CameraChrome.muted)
        }
        Scrubber(feeds, playhead, playing, actions, showMarks = !big)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // A hold has no reps to jump between: no dead buttons.
            val jumps = tl.attempts.isNotEmpty() || !tl.replay.header.isHold
            if (jumps) RoundButton(KtIcons.RepPrev, stringResource(R.string.replay_prev_rep), actions.prev, enabled = tl.prevAttempt(playhead) != null)
            RoundButton(
                if (playing) KtIcons.Pause else KtIcons.Play,
                stringResource(if (playing) R.string.replay_pause else if (playhead >= tl.durationMs && tl.durationMs > 0) R.string.replay_restart else R.string.replay_play),
                actions.togglePlay, size = 64.dp, fill = Color(0xFF2E2E2B),
            )
            if (jumps) RoundButton(KtIcons.RepNext, stringResource(R.string.replay_next_rep), actions.next, enabled = tl.nextAttempt(playhead) != null)
            if (!compact) {
                Spacer(Modifier.weight(1f))
                if (tl.attempts.isNotEmpty()) PillButton(stringResource(R.string.replay_reps)) { actions.openSheet(ReplaySheet.REPS) }
            }
        }
        // The side rail is narrow: Reps and the speeds share one row there, so nothing falls below the fold.
        if (compact) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tl.attempts.isNotEmpty()) PillButton(stringResource(R.string.replay_reps)) { actions.openSheet(ReplaySheet.REPS) }
                Box(Modifier.weight(1f)) { SpeedControl(speed, actions.speed) }
            }
        } else {
            SpeedControl(speed, actions.speed)
        }
    }
}

/** 0.5× · 1× · 2×, mono labels, one selected (radio buttons for TalkBack). */
@Composable
private fun SpeedControl(speed: Float, onSpeed: (Float) -> Unit) {
    val label = stringResource(R.string.replay_speed)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CameraChrome.scrim).padding(3.dp)
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        REPLAY_SPEEDS.forEach { s ->
            val on = s == speed
            val text = if (s == 0.5f) "0.5×" else "${s.toInt()}×"
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).focusRing(RoundedCornerShape(9.dp)).clip(RoundedCornerShape(9.dp))
                    .background(if (on) Color.White else Color.Transparent)
                    .clickable { onSpeed(s) }
                    .semantics { role = Role.RadioButton; selected = on; contentDescription = "$label $text" },
                contentAlignment = Alignment.Center,
            ) {
                Text(text, style = Kt.type.label.copy(fontFeatureSettings = "tnum"), color = if (on) Color.Black else Color.White)
            }
        }
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).focusRing(CircleShape).clip(CircleShape).background(CameraChrome.scrim)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Kt.type.label, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun RoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit,
    size: Dp = 56.dp, enabled: Boolean = true, fill: Color = CameraChrome.scrim,
) {
    Box(
        Modifier.size(size).focusRing(CircleShape).clip(CircleShape).background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(26.dp))
    }
}

/**
 * The scrubber: a white track (the played part brighter) with the playhead as the screen's only accent
 * (S2), and under it the marks, never colour alone (B9): a solid bar for a counted rep at its bottom, a
 * hollow hatched bar for a no-rep, an outline diamond where a fault cue started, a ring where sides switched
 * and hatched spans where a hold lost form. Dragging pauses and resumes on release; a tap seeks (to a mark
 * when one is near).
 */
@Composable
private fun Scrubber(feeds: ReplayFeeds, playhead: Long, playing: Boolean, actions: ReplayActions, showMarks: Boolean) {
    val tl = feeds.timeline
    val duration = tl.durationMs.coerceAtLeast(1)
    val accent = Kt.colors.accent
    val markers = remember(tl) { tl.markers() }
    val playingNow by rememberUpdatedState(playing)
    val playheadNow by rememberUpdatedState(playhead)
    val attempt = tl.attemptAt(playhead)?.takeIf { playhead <= it.endMs }
    val state = if (attempt != null) {
        stringResource(R.string.replay_scrub_state_rep, clock((playhead / 1000).toInt()), clock((duration / 1000).toInt()), attempt.index)
    } else {
        stringResource(R.string.replay_scrub_state, clock((playhead / 1000).toInt()), clock((duration / 1000).toInt()))
    }
    val position = stringResource(R.string.replay_position)
    val nextLabel = stringResource(R.string.replay_next_rep)
    val prevLabel = stringResource(R.string.replay_prev_rep)
    val markSlop = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.toPx() }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(if (showMarks) 52.dp else 40.dp)
            .semantics {
                contentDescription = position
                stateDescription = state
                progressBarRangeInfo = ProgressBarRangeInfo(playhead.toFloat(), 0f..duration.toFloat())
                setProgress { v -> actions.seek(v.toLong()); true }
                customActions = listOf(
                    CustomAccessibilityAction(nextLabel) { actions.next(); true },
                    CustomAccessibilityAction(prevLabel) { actions.prev(); true },
                )
            }
            .pointerInput(tl) {
                detectTapGestures { p ->
                    val w = size.width.toFloat()
                    val near = markers.minByOrNull { kotlin.math.abs(it.atMs * w / duration - p.x) }
                        ?.takeIf { kotlin.math.abs(it.atMs * w / duration - p.x) <= markSlop && showMarks }
                    actions.seek(near?.atMs ?: (p.x / w * duration).toLong())
                }
            }
            .pointerInput(tl) {
                var resume = false
                detectHorizontalDragGestures(
                    onDragStart = { p ->
                        resume = playingNow
                        actions.setPlaying(false)
                        actions.seek((p.x / size.width * duration).toLong())
                    },
                    onDragEnd = { if (resume) actions.setPlaying(true) },
                    onDragCancel = { if (resume) actions.setPlaying(true) },
                ) { change, drag ->
                    change.consume()
                    val t = playheadNow + (drag / size.width * duration).toLong()
                    actions.seek(t)
                }
            },
    ) {
        val w = size.width
        val trackY = 14.dp.toPx()
        val th = 4.dp.toPx()
        val x = playhead.toFloat() / duration * w
        drawRoundRect(Color.White.copy(alpha = 0.22f), Offset(0f, trackY - th / 2), Size(w, th), CornerRadius(th / 2))
        drawRoundRect(Color.White.copy(alpha = 0.75f), Offset(0f, trackY - th / 2), Size(x, th), CornerRadius(th / 2))
        if (showMarks) drawMarks(tl, markers, duration, trackY + 16.dp.toPx())
        // The playhead: the only accent here.
        drawCircle(CameraChrome.halo, 10.dp.toPx(), Offset(x, trackY))
        drawCircle(accent, 8.dp.toPx(), Offset(x, trackY))
    }
}

private fun DrawScope.drawMarks(tl: ReplayTimeline, markers: List<ReplayTimeline.Marker>, duration: Long, y: Float) {
    val w = size.width
    val h = 10.dp.toPx()
    val white = Color.White
    // Hold: hatched spans where form was lost.
    for (span in tl.lostForm) {
        val x0 = span.first.toFloat() / duration * w
        val x1 = (span.last.toFloat() / duration * w).coerceAtLeast(x0 + 2.dp.toPx())
        drawRect(white, Offset(x0, y - h / 2), Size(x1 - x0, h), style = Stroke(1.dp.toPx()))
        clipRect(x0, y - h / 2, x1, y + h / 2) {
            var hx = x0 - h
            while (hx < x1) { drawLine(white.copy(alpha = 0.8f), Offset(hx, y + h / 2), Offset(hx + h, y - h / 2), 1.dp.toPx()); hx += 4.dp.toPx() }
        }
    }
    for (m in markers) {
        val x = m.atMs.toFloat() / duration * w
        when (m) {
            is ReplayTimeline.Marker.Rep -> if (m.attempt.counted) {
                drawRect(white, Offset(x - 1.5.dp.toPx(), y - h / 2), Size(3.dp.toPx(), h))
            } else {
                val bw = 6.dp.toPx()
                drawRect(white, Offset(x - bw / 2, y - h / 2), Size(bw, h), style = Stroke(1.5.dp.toPx()))
                drawLine(white, Offset(x - bw / 2, y + h / 2), Offset(x + bw / 2, y - h / 2), 1.dp.toPx())
            }
            is ReplayTimeline.Marker.Fault -> drawDiamond(Offset(x, y + h + 2.dp.toPx()), 5.dp.toPx(), white, filled = false)
            is ReplayTimeline.Marker.SwitchSides -> drawCircle(white, 4.dp.toPx(), Offset(x, y + h + 2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        }
    }
}

/** The overflow (tuning data, delete), the delete confirmation and the rep list. */
@Composable
private fun ReplaySheets(
    sheet: ReplaySheet?, feeds: ReplayFeeds, files: ReplayFileActions, toast: ToastState?, open: (ReplaySheet?) -> Unit, onDeleted: () -> Unit,
    jumpTo: (ReplayTimeline.Attempt) -> Unit, playhead: Long,
) {
    val close = { open(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = stringResource(R.string.replay_saved)
    val failed = stringResource(R.string.data_write_failed)
    val deleted = stringResource(R.string.replay_deleted)
    val header = feeds.timeline.replay.header
    val stamp = remember(header.startedAt) {
        Instant.ofEpochMilli(header.startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))
    }
    fun write(uri: android.net.Uri?, body: suspend (java.io.OutputStream) -> Unit) {
        if (uri == null) return
        scope.launch {
            val ok = LogTransfer.writeDocument(context.contentResolver, uri, body)
            toast?.show(if (ok) saved else failed)
        }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        write(uri) { out ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val w = OutputStreamWriter(out, Charsets.UTF_8).buffered(64 * 1024)
                TuningExport.write(feeds.timeline.replay, w)
                w.flush()
            }
        }
    }
    val raw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> write(uri) { files.writeRaw(it) } }
    when (sheet) {
        ReplaySheet.EXPORT -> KtSheet(close) {
            SheetTitle(stringResource(R.string.replay_export_title), stringResource(R.string.replay_export_body))
            KtRow(
                stringResource(R.string.replay_export_csv), subtitle = stringResource(R.string.replay_export_csv_sub), chevron = true, horizontalPadding = 0.dp,
                onClick = { close(); csv.launch("kinetry-${header.exerciseId}-$stamp.csv") },
            )
            KtRow(
                stringResource(R.string.replay_export_raw), subtitle = stringResource(R.string.replay_export_raw_sub), chevron = true, horizontalPadding = 0.dp,
                onClick = { close(); raw.launch("kinetry-${header.exerciseId}-$stamp.krec") },
            )
            Spacer(Modifier.height(16.dp))
            DangerButton(stringResource(R.string.replay_delete), { open(ReplaySheet.DELETE) })
        }
        ReplaySheet.DELETE -> KtSheet(close) {
            SheetTitle(stringResource(R.string.replay_delete), stringResource(R.string.replay_delete_body))
            DangerButton(stringResource(R.string.replay_delete), { close(); files.delete(); toast?.show(deleted); onDeleted() })
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.finish_keep), close, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
        ReplaySheet.REPS -> KtSheet(close) {
            SheetTitle(stringResource(R.string.replay_reps))
            RepList(feeds, playhead) { a -> jumpTo(a) }
        }
        null -> Unit
    }
}

/** `REP 3 · KNEE 92° · COUNTED` rows; tap to jump. Used instead of the marks at large text. */
@Composable
private fun RepList(feeds: ReplayFeeds, playhead: Long, onPick: (ReplayTimeline.Attempt) -> Unit) {
    val c = Kt.colors
    val header = feeds.timeline.replay.header
    val stem = angleStemFor(header.keyLabel) ?: header.keyLabel
    Column {
        feeds.timeline.attempts.forEach { a ->
            val status = if (a.counted) stringResource(R.string.replay_rep_counted) else stringResource(
                R.string.replay_rep_not_counted, a.reason?.let { stringResource(noRepReason(it)) } ?: "",
            )
            val angle = angleLabel(stem, a.bottomAngle.toDouble())
            val text = listOfNotNull(stringResource(R.string.replay_rep_row, a.index), angle, status).joinToString(ANNOTATION_SEP)
            val here = playhead in a.startMs..a.endMs
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onPick(a) }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Canvas(Modifier.size(width = 10.dp, height = 18.dp)) {
                    if (a.counted) drawRect(c.ink) else {
                        drawRect(c.ink, style = Stroke(1.5.dp.toPx()))
                        drawLine(c.ink, Offset(0f, size.height), Offset(size.width, 0f), 1.dp.toPx())
                    }
                }
                AnnotationText(text, Modifier.weight(1f), color = if (here) c.ink else c.inkMuted)
            }
        }
    }
}

private const val NO_REP_SHOW_MS = 1500L
