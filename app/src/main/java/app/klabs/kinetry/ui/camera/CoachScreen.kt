@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.klabs.kinetry.ui.camera

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.R
import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.camera.CoachJoints
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.NoRepReason
import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.player.FlashRule
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import kotlin.math.roundToInt
import kotlin.math.sin

/** A no-rep to show for a moment: `NO REP · DEPTH` and the shake. [key] changes with each one. */
data class NoRepFlash(val reason: NoRepReason, val key: Int)

/**
 * Everything the camera screen shows.
 *
 * @property frontCamera the front camera is in use.
 * @property mirror draw the skeleton mirrored (front camera with "Mirror preview" on).
 * @property repTarget reps aimed for (`/ 10`), null to show none.
 * @property holdTargetSec seconds aimed for in a hold (per side for one-sided poses).
 * @property voiceInEnglish the phone has no voice for the app's language, so cues are spoken in English.
 */
data class CoachUi(
    val exercise: Exercise,
    val spec: CameraSpec,
    val feed: CoachFeed,
    val frontCamera: Boolean = true,
    val mirror: Boolean = true,
    val showSkeleton: Boolean = true,
    val voiceOn: Boolean = true,
    val showPerf: Boolean = false,
    val repTarget: Int? = null,
    val holdTargetSec: Int? = null,
    val noRep: NoRepFlash? = null,
    val voiceInEnglish: Boolean = false,
    val canFlip: Boolean = true,
    val gpu: Boolean = false,
) {
    val isHold: Boolean get() = spec.kind == CameraKind.HOLD
}

/** What the camera screen's controls do. */
interface CoachActions {
    /** End the set (live) or leave (setup). */
    fun end()
    fun flip()
    fun toggleVoice()

    object None : CoachActions {
        override fun end() = Unit
        override fun flip() = Unit
        override fun toggleVoice() = Unit
    }
}

/** The words for [cue] in the UI's language ("Switch sides" included). */
@Composable
fun cueWords(cue: Cue, cueText: CueText): String =
    if (cue.key == CoachPipeline.SWITCH_SIDES.key) stringResource(R.string.coach_switch_sides) else cueText.of(cue)

/** Where the phone goes for [spec], in words (B8 setup). */
@StringRes
fun placementText(spec: CameraSpec): Int = when {
    spec.id in FLOOR_COACHES -> R.string.coach_setup_floor
    spec.view == CameraView.FRONT -> R.string.coach_setup_front
    else -> R.string.coach_setup_side
}

private val FLOOR_COACHES = setOf("push_up", "plank", "glute_bridge", "downward_dog", "cobra_pose")

/**
 * The camera coach (B8): full-bleed [preview] under always-dark chrome. Setup shows a ghost figure,
 * the placement line, the privacy chip and the framing meter, then a 3-2-1 countdown; live shows the
 * skeleton, the rep count or hold timer, one cue card and the controls. [overlay] draws on top (the
 * end summary).
 */
@Composable
fun CoachScreen(
    ui: CoachUi,
    cueText: CueText,
    actions: CoachActions,
    preview: @Composable () -> Unit,
    overlay: (@Composable () -> Unit)? = null,
) {
    val feed = ui.feed
    val live = feed.phase == CoachPhase.LIVE || feed.phase == CoachPhase.ENDED
    val state = feed.state
    val paused = live && state != null && (!state.tracking || state.framing != FramingStatus.OK)
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        preview()
        if (!live) Ghost(ui.exercise, Modifier.align(Alignment.TopCenter))
        val pose = feed.pose
        if (ui.showSkeleton && pose != null) {
            val stem = state?.keyLabel?.let { angleStemFor(it) }
            val key = if (live && state != null) CoachJoints.keyTriple(ui.spec, state.keyLabel, state.keyAngle, pose, state.workingSide) else null
            val cue = state?.cue?.takeIf { live && it.priority != CuePriority.INFO }
            SkeletonOverlay(
                pose, ui.mirror, Modifier.fillMaxSize(),
                dashed = paused || (!live && feed.framing != FramingStatus.OK),
                key = key,
                keyLabel = stem?.let { angleLabel(it, state?.keyAngle) },
                flagged = if (paused || cue == null) emptyList() else CoachJoints.flagged(ui.spec, cue, pose, state?.side),
            )
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
            // Top: the privacy chip (setup) or the count (live), the framing meter on the right.
            Box(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                if (ui.showPerf) PerfTag(feed, ui.gpu, Modifier.align(Alignment.TopStart))
                if (live && state != null) {
                    // Landscape: the count moves to the corner, off the person in the middle of the picture.
                    val at = if (landscape) Alignment.TopStart else Alignment.TopCenter
                    if (ui.isHold) {
                        HoldCount(ui, paused, Modifier.align(at))
                    } else {
                        RepCount(state.reps, ui.repTarget, paused, ui.noRep, landscape, Modifier.align(at))
                    }
                } else {
                    Chip(stringResource(R.string.camera_stays_on_phone), Modifier.align(Alignment.TopStart).padding(top = 6.dp, end = 88.dp))
                }
                FramingMeter(feed.segments, feed.framing, Modifier.align(Alignment.TopEnd))
            }
            feed.countdown?.let { Countdown(it, Modifier.align(Alignment.Center)) }
            if (landscape) {
                // Landscape: one row, so the picture keeps most of the height.
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    EndButton(live, actions)
                    Box(Modifier.weight(1f).widthIn(max = 560.dp)) {
                        if (live) CueCard(ui, cueText, paused) else SetupCard(ui, cueText)
                    }
                    SideControls(ui, actions)
                }
            } else {
                Column(
                    Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (live) CueCard(ui, cueText, paused) else SetupCard(ui, cueText)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        EndButton(live, actions)
                        Spacer(Modifier.weight(1f))
                        SideControls(ui, actions)
                    }
                }
            }
        }
        overlay?.invoke()
    }
}

@Composable
private fun angleStemFor(label: String): String? {
    val res = when (label) {
        "KNEE" -> R.string.angle_knee
        "HIP" -> R.string.angle_hip
        "ELBOW" -> R.string.angle_elbow
        "SHOULDER" -> R.string.angle_shoulder
        else -> return null
    }
    return stringResource(res).uppercase()
}

/** The translucent figure showing where to stand (setup). */
@Composable
private fun Ghost(exercise: Exercise, modifier: Modifier) {
    val ghost = Color.White.copy(alpha = 0.42f)
    PoseGlyph(
        rememberGlyph(exercise),
        modifier.padding(top = 88.dp).fillMaxWidth(0.72f).fillMaxHeight(0.5f),
        motion = GlyphMotion.Still(0),
        stroke = 3.dp,
        grid = false,
        tile = null,
        ink = ghost,
        working = ghost,
        padding = 8.dp,
        plateColor = Color.Transparent,
    )
}

/** A mono chip on the scrim (`VIDEO STAYS ON THIS PHONE`). */
@Composable
private fun Chip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(CameraChrome.scrim).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AnnotationText(text, color = CameraChrome.white)
    }
}

/** The 5-segment framing meter with its short text (B8: top right). */
@Composable
private fun FramingMeter(segments: Int, framing: FramingStatus, modifier: Modifier = Modifier) {
    // The short text is the count of parts in view; the card below names the problem in words.
    val words = if (segments >= 5) stringResource(R.string.coach_meter_in_frame) else stringResource(R.string.coach_meter_parts, segments)
    val label = "$segments/5"
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CameraChrome.scrim)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = words },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(width = 44.dp, height = 22.dp)) {
            val n = 5
            val gap = 3.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            for (i in 0 until n) {
                val h = size.height * (0.45f + 0.55f * (i + 1) / n)
                val x = i * (w + gap)
                val on = i < segments
                drawRoundRect(
                    if (on) Color.White else Color.White.copy(alpha = 0.28f),
                    topLeft = Offset(x, size.height - h),
                    size = androidx.compose.ui.geometry.Size(w, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                )
            }
        }
        AnnotationText(label, color = if (framing == FramingStatus.OK) CameraChrome.white else CameraChrome.muted, maxLines = 1)
    }
}

/** The big numeral style with its width and weight axes at [width] / [weight] (the rep bump). */
@Composable
private fun numeralAt(width: Int, weight: Int): TextStyle {
    val base = Kt.type.numeralXL
    return remember(width, weight) {
        base.copy(
            fontFamily = FontFamily(
                Font(
                    R.font.bricolage_grotesque, weight = FontWeight(weight),
                    variationSettings = FontVariation.Settings(
                        FontVariation.weight(weight), FontVariation.width(width.toFloat()), FontVariation.Setting("opsz", 96f),
                    ),
                ),
            ),
            fontWeight = FontWeight(weight),
            shadow = Shadow(CameraChrome.halo, Offset.Zero, 8f),
            color = Color.White,
        )
    }
}

/**
 * Top-centre rep count (B8): numeralXL in white with a halo and `/ 10` beside it at 60%. Each rep
 * bumps it (B7: slide, scale, width axis, accent underline); a no-rep shakes it with
 * `NO REP · DEPTH`. Paused dims it to 40%. TalkBack hears "Rep 7" once per rep.
 */
@Composable
private fun RepCount(reps: Int, target: Int?, paused: Boolean, noRep: NoRepFlash?, landscape: Boolean, modifier: Modifier) {
    val reduce = Kt.reduceMotion
    val scale = remember { Animatable(1f) }
    val bump = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    // Bump only for a rep counted while this is on screen, never for the count it opens with.
    val first = remember { intArrayOf(reps) }
    val counted = reps > first[0]
    LaunchedEffect(reps) {
        if (!counted || reduce) return@LaunchedEffect
        bump.snapTo(0f)
        scale.animateTo(1.12f, tween(90))
        scale.animateTo(1f, KtMotion.spatialBouncy())
    }
    LaunchedEffect(reps, reduce) {
        if (!counted || reduce) return@LaunchedEffect
        bump.snapTo(0f)
        bump.animateTo(1f, tween(140))
        bump.animateTo(0f, tween(180))
    }
    LaunchedEffect(noRep?.key, reduce) {
        if (noRep == null || reduce) return@LaunchedEffect
        shake.snapTo(0f)
        shake.animateTo(1f, tween(240))
        shake.snapTo(0f)
    }
    // Width 75 → 92 → 75 and weight 720 → 800 → 720, in steps so only a few font instances are made.
    val width = 75 + ((bump.value * 17) / 3).roundToInt() * 3
    val weight = 720 + ((bump.value * 80) / 20).roundToInt() * 20
    val style = numeralAt(width.coerceAtMost(92), weight.coerceAtMost(800))
    val dx = (sin(shake.value * 3 * 2 * Math.PI) * 6).toFloat()
    val repWords = stringResource(R.string.coach_rep_a11y, reps)
    val h = if (landscape) 88.dp else 112.dp
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier
                .offset { IntOffset((dx * density).roundToInt(), 0) }
                .alpha(if (paused) 0.4f else 1f)
                .semantics {
                    if (reps > 0) {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = repWords
                    } else {
                        contentDescription = repWords
                    }
                },
            verticalAlignment = Alignment.Bottom,
        ) {
            AnimatedContent(
                reps,
                transitionSpec = {
                    if (reduce) fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                    else (slideInVertically(tween(220, easing = KtMotion.emphasizedDecelerate)) { it / 3 } + fadeIn(tween(220))) togetherWith
                        (slideOutVertically(tween(160, easing = KtMotion.emphasizedAccelerate)) { -it / 3 } + fadeOut(tween(160)))
                },
                label = "rep-count",
            ) { n ->
                BasicText(
                    n.toString(),
                    Modifier.height(h).scale(scale.value).clearAndSetSemantics { },
                    style = style,
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 64.sp, maxFontSize = 120.sp),
                )
            }
            if (target != null) {
                Text(
                    stringResource(R.string.coach_of_target, target),
                    style = Kt.type.numeralM.copy(shadow = Shadow(CameraChrome.halo, Offset.Zero, 6f)),
                    color = CameraChrome.dim,
                    modifier = Modifier.padding(start = 6.dp, bottom = 14.dp).clearAndSetSemantics { },
                    maxLines = 1,
                )
            }
        }
        FlashRule(if (counted) reps else 0, Modifier.width(96.dp))
        Spacer(Modifier.height(6.dp))
        val note = when {
            noRep != null -> stringResource(R.string.coach_no_rep_why, stringResource(noRepReason(noRep.reason)))
            paused -> stringResource(R.string.coach_paused)
            else -> stringResource(R.string.coach_reps)
        }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(CameraChrome.scrim).padding(horizontal = 10.dp, vertical = 4.dp)) {
            AnnotationText(note, color = CameraChrome.white, maxLines = 1)
        }
    }
}

@StringRes
fun noRepReason(r: NoRepReason): Int = when (r) {
    NoRepReason.DEPTH -> R.string.coach_why_depth
    NoRepReason.LOCKOUT -> R.string.coach_why_lockout
    NoRepReason.TOO_FAST -> R.string.coach_why_fast
    NoRepReason.TOO_SLOW -> R.string.coach_why_slow
    NoRepReason.RANGE -> R.string.coach_why_range
}

/** `m:ss` for seconds. */
fun clock(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** Hold timer (numeralL, B8) with its target, the working side for one-sided poses, and PAUSED. */
@Composable
private fun HoldCount(ui: CoachUi, paused: Boolean, modifier: Modifier) {
    val state = ui.feed.state ?: return
    val held = state.holdSeconds.toInt()
    val words = stringResource(R.string.coach_held_a11y, held)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.alpha(if (paused) 0.4f else 1f).clearAndSetSemantics { contentDescription = words },
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(clock(held), style = Kt.type.numeralL.copy(shadow = Shadow(CameraChrome.halo, Offset.Zero, 8f)), color = Color.White, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        val note = when {
            paused -> stringResource(R.string.coach_paused)
            ui.exercise.sides && ui.spec.view == CameraView.FRONT -> stringResource(
                if (state.workingSide == Side.LEFT) R.string.coach_side_left else R.string.coach_side_right,
            )
            else -> stringResource(R.string.coach_hold)
        }.let { n -> ui.holdTargetSec?.let { n + ANNOTATION_SEP + stringResource(R.string.coach_hold_goal, clock(it)) } ?: n }
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).background(CameraChrome.scrim).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!paused && ui.exercise.sides && ui.spec.view == CameraView.FRONT) SideDots(state.workingSide ?: Side.RIGHT, ui.feed.switchSides)
            AnnotationText(note, color = CameraChrome.white, maxLines = 1)
        }
    }
}

/** Two dots, left and right; the working side is filled (shape and fill, not colour alone). */
@Composable
private fun SideDots(working: Side, switching: Boolean) {
    Canvas(Modifier.size(width = 26.dp, height = 10.dp).clearAndSetSemantics { }) {
        val r = 4.dp.toPx()
        val ys = size.height / 2
        listOf(Side.LEFT to r, Side.RIGHT to size.width - r).forEach { (s, x) ->
            val filled = s == working
            if (filled) drawCircle(Color.White, r, Offset(x, ys)) else drawCircle(Color.White, r - 0.75.dp.toPx(), Offset(x, ys), style = Stroke(1.5.dp.toPx()))
        }
    }
}

/** 3-2-1 in numeralXL inside a draining angle arc. */
@Composable
private fun Countdown(n: Int, modifier: Modifier) {
    val words = stringResource(R.string.coach_countdown_a11y, n)
    Box(
        modifier.size(176.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = words },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(CameraChrome.scrim, size.minDimension / 2)
            val inset = 10.dp.toPx()
            val sweep = 300f * n / 3f
            drawArc(
                Color.White, 120f, sweep, false,
                topLeft = Offset(inset, inset), size = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset),
                style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Text(n.toString(), style = Kt.type.numeralXL.copy(shadow = Shadow(CameraChrome.halo, Offset.Zero, 8f)), color = Color.White, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** Setup's bottom card: where to put the phone, then the framing line in the cue style. */
@Composable
private fun SetupCard(ui: CoachUi, cueText: CueText) {
    val framing = ui.feed.framing
    val line = if (framing == FramingStatus.OK && ui.feed.phase == CoachPhase.COUNTDOWN) stringResource(R.string.coach_hold_still) else cueText.of(framing)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CameraChrome.scrim)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnnotationText(ui.exercise.name, color = CameraChrome.muted, maxLines = 2)
        Text(stringResource(placementText(ui.spec)), style = Kt.type.body, color = Color.White)
        Crossfade(line, animationSpec = tween(if (Kt.reduceMotion) 0 else 150), label = "setup-line") { t ->
            Text(
                t, style = Kt.type.cue, color = Color.White,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (ui.voiceOn && ui.voiceInEnglish) {
            Text(stringResource(R.string.coach_voice_english), style = Kt.type.bodyS, color = CameraChrome.muted)
        }
    }
}

/**
 * The single live cue (B8): bottom scrim card in the cue style. A fault cue carries the accent diamond
 * that marks its joint on the skeleton; "Looks good" sits at 70% white. The card never disappears, so
 * the layout stays still; text changes cross-fade in 150 ms and are announced once.
 */
@Composable
private fun CueCard(ui: CoachUi, cueText: CueText, paused: Boolean) {
    val state = ui.feed.state
    val cue = when {
        ui.feed.switchSides -> CoachPipeline.SWITCH_SIDES
        else -> state?.cue
    }
    // Between two cues the card keeps the last one, so it never empties.
    val last = remember { arrayOfNulls<Cue>(1) }
    if (cue != null) last[0] = cue
    val shown = cue ?: last[0] ?: CueKey.LOOKS_GOOD.cue
    val words = cueWords(shown, cueText)
    val good = shown.key == CueKey.LOOKS_GOOD.key
    val fault = !paused && shown.priority != CuePriority.INFO
    val accent = Kt.colors.accent
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CameraChrome.scrim)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (fault) {
            Canvas(Modifier.size(14.dp).clearAndSetSemantics { }) {
                val d = size.width / 2
                val p = Path().apply { moveTo(d, 0f); lineTo(2 * d, d); lineTo(d, 2 * d); lineTo(0f, d); close() }
                drawPath(p, accent)
            }
        }
        Crossfade(words to good, animationSpec = tween(if (Kt.reduceMotion) 0 else 150), modifier = Modifier.weight(1f), label = "cue") { (t, g) ->
            Text(
                t, style = Kt.type.cue, color = if (g) CameraChrome.muted else Color.White,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** End: a 56dp text button on the scrim (Close during setup). */
@Composable
private fun EndButton(live: Boolean, actions: CoachActions) {
    val endLabel = stringResource(if (live) R.string.coach_end else R.string.coach_close)
    Box(
        Modifier
            .heightIn(min = 56.dp)
            .widthIn(min = 96.dp)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(CameraChrome.scrim)
            .clickable(role = Role.Button, onClick = actions::end)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(endLabel, style = Kt.type.label, color = Color.White, maxLines = 1)
    }
}

/** Camera flip and the voice toggle, 56dp each. */
@Composable
private fun SideControls(ui: CoachUi, actions: CoachActions) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (ui.canFlip) {
            RoundControl(
                KtIcons.CameraFlip,
                stringResource(if (ui.frontCamera) R.string.coach_use_back else R.string.coach_use_front),
                null, actions::flip,
            )
        }
        RoundControl(
            if (ui.voiceOn) KtIcons.Voice else KtIcons.VoiceOff,
            stringResource(R.string.settings_voice),
            stringResource(if (ui.voiceOn) R.string.common_on else R.string.common_off),
            actions::toggleVoice,
        )
    }
}

@Composable
private fun RoundControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, state: String?, onClick: () -> Unit, size: Dp = 56.dp) {
    Box(
        Modifier
            .size(size)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(CameraChrome.scrim)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = label
                if (state != null) stateDescription = state
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/** Settings → Show performance: frames per second, detection time, delegate. */
@Composable
private fun PerfTag(feed: CoachFeed, gpu: Boolean, modifier: Modifier) {
    val text = stringResource(R.string.coach_perf, feed.fps.roundToInt(), feed.inferenceMs.roundToInt(), if (gpu) "GPU" else "CPU")
    Box(modifier.padding(top = 140.dp).clip(RoundedCornerShape(8.dp)).background(CameraChrome.scrim).padding(horizontal = 8.dp, vertical = 4.dp)) {
        AnnotationText(text, color = CameraChrome.white, maxLines = 2)
    }
}

/** A stand-in for the camera picture (tests, and behind the error screen): flat graphite with a floor. */
@Composable
fun FakePreview(modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxSize().clearAndSetSemantics { }) {
        drawRect(Color(0xFF3A3936))
        val floor = size.height * 0.72f
        drawRect(Color(0xFF2B2A27), topLeft = Offset(0f, floor), size = androidx.compose.ui.geometry.Size(size.width, size.height - floor))
        drawLine(Color(0xFF4A4945), Offset(0f, floor), Offset(size.width, floor), strokeWidth = 2.dp.toPx())
    }
}
