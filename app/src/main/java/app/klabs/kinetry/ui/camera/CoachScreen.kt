@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.klabs.kinetry.ui.camera

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.R
import app.klabs.kinetry.designsystem.R as DsR
import app.klabs.kinetry.camera.CoachFeed
import app.klabs.kinetry.camera.CoachPhase
import app.klabs.kinetry.camera.CoachPipeline
import app.klabs.kinetry.camera.FramingMeter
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
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.player.FlashRule
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

/** A no-rep to show for a moment: `NO REP · DEPTH` and the shake. [key] changes with each one. */
data class NoRepFlash(val reason: NoRepReason, val key: Int)

/**
 * Everything the camera chrome shows. [feed] is the chrome's part of the pipeline's feed
 * ([CoachFeed.chrome]); the skeleton reads every frame separately.
 *
 * @property frontCamera the front camera is in use.
 * @property mirror draw the skeleton mirrored (front camera with "Mirror preview" on).
 * @property repTarget reps aimed for (`/ 10`), null to show none.
 * @property holdTargetSec seconds aimed for in a hold (per side for one-sided poses).
 * @property voiceInEnglish the phone has no voice for the app's language, so cues are spoken in English.
 * @property voiceFailed voice cues are on but the phone has no working voice: cues tick instead.
 * @property announceCues the cue card is a TalkBack live region (off while the voice already says each cue).
 * @property savingMotion this set's motion replay is being saved (the privacy chip says `NO VIDEO · MOTION SAVED`).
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
    val voiceFailed: Boolean = false,
    val announceCues: Boolean = true,
    val savingMotion: Boolean = false,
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

/** The live words for [cue] in the UI's language ("Switch sides" included). */
@Composable
fun cueWords(cue: Cue, cueText: CueText): String =
    if (cue.key == CoachPipeline.SWITCH_SIDES.key) stringResource(R.string.coach_switch_sides) else cueText.of(cue)

/** Where the phone goes for [spec], in words (B8 setup). */
@StringRes
fun placementText(spec: CameraSpec): Int = when {
    spec.id in FLOOR_COACHES && spec.view == CameraView.FRONT -> R.string.coach_setup_floor_front
    spec.id in FLOOR_COACHES -> R.string.coach_setup_floor
    spec.view == CameraView.FRONT -> R.string.coach_setup_front
    else -> R.string.coach_setup_side
}

/** Step 2 of the permission explainer for [spec]: side-on or facing the phone, as the coach films it. */
@StringRes
fun placementStep(spec: CameraSpec): Int = when {
    spec.id in FLOOR_COACHES && spec.view == CameraView.FRONT -> R.string.camera_setup_step2_floor_front
    spec.id in FLOOR_COACHES -> R.string.camera_setup_step2_floor
    spec.view == CameraView.FRONT -> R.string.camera_setup_step2_front
    else -> R.string.camera_setup_step2_side
}

/** True when the coach films [spec] from the floor (push-ups, planks, bridges). */
fun isFloorCoach(spec: CameraSpec): Boolean = spec.id in FLOOR_COACHES

private val FLOOR_COACHES = app.klabs.kinetry.core.coach.Coaches.FLOOR

/** Width of the landscape side rail (count, cue card, controls), clear of the person in mid-picture. */
private val RAIL = 240.dp

/** Height of the setup chrome along the top (the privacy chip and the framing meter), with its margin. */
private val SETUP_TOP_CHROME = 76.dp

/**
 * The camera coach (B8): full-bleed [preview] under always-dark chrome. Setup shows a ghost figure
 * scaled to where the user should stand, the placement line, the privacy chip and the framing meter,
 * then a 3-2-1 countdown; live shows the skeleton, the rep count or hold timer, one cue card and the
 * controls. In landscape the chrome moves to a side rail, so the person's whole column stays clear.
 * [overlay] draws on top (the end summary).
 *
 * [frames] gives the latest full feed (landmarks, angles); it is read only while drawing the skeleton.
 */
@Composable
fun CoachScreen(
    ui: CoachUi,
    cueText: CueText,
    actions: CoachActions,
    preview: @Composable () -> Unit,
    overlay: (@Composable () -> Unit)? = null,
    frames: () -> CoachFeed? = { ui.feed },
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.CAMERA_COACH)
    val feed = ui.feed
    val live = feed.phase == CoachPhase.LIVE || feed.phase == CoachPhase.ENDED
    val state = feed.state
    val paused = live && state != null && (!state.tracking || state.framing != FramingStatus.OK)
    val config = LocalConfiguration.current
    val landscape = config.screenWidthDp > config.screenHeightDp
    val density = LocalDensity.current
    val safeBottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    var bottomPx by remember { mutableIntStateOf(0) }
    val bottomChrome = with(density) { bottomPx.toDp() } + safeBottom + 12.dp
    val stem = state?.keyLabel?.let { angleStemFor(it) }
    val stems = angleStems()
    val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    // Landscape: the rail sits on the side away from the person (in the picture as shown, mirrored or not).
    val railAtStart = landscape && (feed.subjectRight != ui.mirror)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val h = maxHeight
        preview()
        // The ghost shows where to stand until the user is framed; it is centred where the camera sees them.
        if (!live && feed.framing != FramingStatus.OK) {
            val ghost = if (landscape) {
                // Below the privacy chip and the framing meter, so the head never sits under them.
                Modifier.align(Alignment.TopCenter).fillMaxWidth(0.4f).fillMaxHeight().padding(top = maxOf(h * 0.08f, safeTop + SETUP_TOP_CHROME), bottom = 24.dp)
            } else {
                Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight().padding(top = h * 0.10f, bottom = bottomChrome + 8.dp)
            }
            Ghost(ui.exercise, ghost)
        }
        if (ui.showSkeleton) {
            val rail = RAIL + 24.dp
            val insets = when {
                !landscape -> ChromeInsets(top = if (live) 150.dp else 0.dp, bottom = bottomChrome)
                railAtStart -> ChromeInsets(start = rail)
                else -> ChromeInsets(end = rail)
            }
            // Setup: the chip, the meter and the setup card sit on see-through scrims; keep the bones out of them.
            val clip = if (live) null else when {
                !landscape -> ChromeInsets(top = safeTop + SETUP_TOP_CHROME, bottom = bottomChrome)
                railAtStart -> ChromeInsets(top = safeTop + SETUP_TOP_CHROME, start = rail)
                else -> ChromeInsets(top = safeTop + SETUP_TOP_CHROME, end = rail)
            }
            SkeletonOverlay(frames, ui.mirror, Modifier.fillMaxSize(), stem, insets, stems, clip)
        }
        if (landscape) {
            LandscapeChrome(ui, cueText, actions, live, paused, frames, railAtStart)
        } else {
            PortraitChrome(ui, cueText, actions, live, paused, frames) { bottomPx = it }
        }
        overlay?.invoke()
    }
}

@Composable
private fun PortraitChrome(
    ui: CoachUi, cueText: CueText, actions: CoachActions, live: Boolean, paused: Boolean, frames: () -> CoachFeed?, onBottom: (Int) -> Unit,
) {
    val feed = ui.feed
    val state = feed.state
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)) {
        // Top: the privacy chip (setup) or the count (live), the framing meter on the right.
        Box(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            if (live && state != null) {
                if (ui.isHold) {
                    HoldCount(ui, paused, Modifier.align(Alignment.TopCenter))
                } else {
                    RepCount(state.reps, ui.repTarget, paused, ui.noRep, landscape = false, Modifier.align(Alignment.TopCenter))
                }
            } else {
                PrivacyChip(ui.savingMotion, Modifier.align(Alignment.TopStart).padding(top = 6.dp, end = 104.dp))
            }
            FramingMeterView(feed, Modifier.align(Alignment.TopEnd))
        }
        feed.countdown?.let { Countdown(it, Modifier.align(Alignment.Center)) }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .onSizeChanged { onBottom(it.height) },
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ui.showPerf) PerfTag(frames)
            if (live) CueCard(ui, cueText, paused) else SetupCard(ui, cueText)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EndButton(live, actions)
                Spacer(Modifier.weight(1f))
                SideControls(ui, actions)
            }
        }
    }
}

/**
 * Landscape: the picture keeps its whole height and the person's column; the count, the cue card and the
 * controls stack in a side rail on the trailing edge, or on the leading edge ([railAtStart]) when the
 * person stands right of centre, so the rail never covers them.
 */
@Composable
private fun LandscapeChrome(
    ui: CoachUi, cueText: CueText, actions: CoachActions, live: Boolean, paused: Boolean, frames: () -> CoachFeed?, railAtStart: Boolean = false,
) {
    val feed = ui.feed
    Row(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (railAtStart) LandscapeRail(ui, cueText, actions, live, paused, frames)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (!live) PrivacyChip(ui.savingMotion, Modifier.align(Alignment.TopStart).padding(top = 6.dp, end = 104.dp))
            FramingMeterView(feed, Modifier.align(Alignment.TopEnd))
            feed.countdown?.let { Countdown(it, Modifier.align(Alignment.Center)) }
        }
        if (!railAtStart) LandscapeRail(ui, cueText, actions, live, paused, frames)
    }
}

/**
 * The landscape rail: the count on top, then the performance tag (when on), the cue (or setup) card and
 * the controls at the bottom; nothing of it is over the person.
 */
@Composable
private fun LandscapeRail(ui: CoachUi, cueText: CueText, actions: CoachActions, live: Boolean, paused: Boolean, frames: () -> CoachFeed?) {
    val state = ui.feed.state
    run {
        Column(Modifier.width(RAIL).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (live && state != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    if (ui.isHold) HoldCount(ui, paused, Modifier) else RepCount(state.reps, ui.repTarget, paused, ui.noRep, landscape = true, Modifier)
                }
            }
            Spacer(Modifier.weight(1f))
            if (ui.showPerf) PerfTag(frames)
            if (live) CueCard(ui, cueText, paused) else SetupCard(ui, cueText, compact = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EndButton(live, actions)
                Spacer(Modifier.weight(1f))
                SideControls(ui, actions)
            }
        }
    }
}

/** Every angle's name by label (`HIP` → `HIP`, `हिप`…), for a pill about a cue's own joint. */
@Composable
internal fun angleStems(): Map<String, String> {
    val knee = stringResource(DsR.string.angle_knee).uppercase()
    val hip = stringResource(DsR.string.angle_hip).uppercase()
    val elbow = stringResource(DsR.string.angle_elbow).uppercase()
    val shoulder = stringResource(DsR.string.angle_shoulder).uppercase()
    val torso = stringResource(R.string.angle_torso).uppercase()
    return remember(knee, hip, elbow, shoulder, torso) {
        mapOf("KNEE" to knee, "HIP" to hip, "ELBOW" to elbow, "SHOULDER" to shoulder, "TORSO" to torso)
    }
}

@Composable
internal fun angleStemFor(label: String): String? {
    val res = when (label) {
        "KNEE" -> DsR.string.angle_knee
        "HIP" -> DsR.string.angle_hip
        "ELBOW" -> DsR.string.angle_elbow
        "SHOULDER" -> DsR.string.angle_shoulder
        "TORSO" -> R.string.angle_torso
        else -> return null
    }
    return stringResource(res).uppercase()
}

/**
 * Where to stand (setup): the exercise's figure at 60% white with 4dp strokes, scaled to the safe part of
 * the frame (head near the top, feet just above the setup card), standing on a floor tick that marks
 * where the feet go.
 */
@Composable
private fun Ghost(exercise: Exercise, modifier: Modifier) {
    val ghost = Color.White.copy(alpha = 0.6f)
    Box(modifier.clearAndSetSemantics { }) {
        // A dark halo layer under the white figure, so it shows on a white wall too.
        val glyph = rememberGlyph(exercise)
        PoseGlyph(
            glyph,
            Modifier.fillMaxSize().padding(bottom = 6.dp),
            motion = GlyphMotion.Still(0),
            stroke = 8.dp,
            grid = false,
            tile = null,
            ink = CameraChrome.halo,
            working = CameraChrome.halo,
            padding = 0.dp,
            plateColor = Color.Transparent,
        )
        PoseGlyph(
            glyph,
            Modifier.fillMaxSize().padding(bottom = 6.dp),
            motion = GlyphMotion.Still(0),
            stroke = 4.dp,
            grid = false,
            tile = null,
            ink = ghost,
            working = ghost,
            padding = 0.dp,
            plateColor = Color.Transparent,
        )
        // The floor: a hairline with end ticks where the feet land.
        Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth(0.5f).height(12.dp)) {
            val y = size.height - 2.dp.toPx()
            val w = 2.dp.toPx()
            drawLine(CameraChrome.halo, Offset(0f, y), Offset(size.width, y), strokeWidth = w + 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(ghost, Offset(0f, y), Offset(size.width, y), strokeWidth = w, cap = StrokeCap.Round)
            drawLine(ghost, Offset(0f, y), Offset(0f, y - 8.dp.toPx()), strokeWidth = w, cap = StrokeCap.Round)
            drawLine(ghost, Offset(size.width, y), Offset(size.width, y - 8.dp.toPx()), strokeWidth = w, cap = StrokeCap.Round)
        }
    }
}

/**
 * The privacy chip (`VIDEO STAYS ON THIS PHONE`; `ON-DEVICE ONLY` with large text, so it stays one line).
 * With motion replays on it says what is kept instead: `NO VIDEO · MOTION SAVED`.
 */
@Composable
private fun PrivacyChip(savingMotion: Boolean, modifier: Modifier = Modifier) {
    val text = stringResource(
        when {
            savingMotion && largeText() -> R.string.camera_motion_saved_short
            savingMotion -> R.string.camera_motion_saved
            largeText() -> R.string.camera_on_device_short
            else -> R.string.camera_stays_on_phone
        },
    )
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(CameraChrome.scrim).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AnnotationText(text, color = CameraChrome.white, maxLines = 2)
    }
}

/**
 * The framing meter (B8, top right): a body ruler of five stacked segments, head to feet. A part the
 * camera sees clearly is filled; a missing one is hollow, so the ruler shows *which* part is out. While
 * the framing isn't right the filled segments dim, so the meter never reads full during a pause. The
 * mono label names the problem (`FEET OUT`, `LOW LIGHT`).
 */
@Composable
private fun FramingMeterView(feed: CoachFeed, modifier: Modifier = Modifier) {
    val ok = feed.framing == FramingStatus.OK
    val label = meterLabel(feed.framing, feed.regions)
    val words = stringResource(R.string.coach_meter_a11y, label, feed.segments)
    val regions = feed.regions
    Column(
        modifier
            .widthIn(max = 92.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(CameraChrome.scrim)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = words },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(width = 12.dp, height = 60.dp)) {
            val n = FramingMeter.PARTS.size
            val gap = 3.dp.toPx()
            val segH = (size.height - gap * (n - 1)) / n
            val line = 1.5.dp.toPx()
            val r = CornerRadius(2.dp.toPx())
            for (i in 0 until n) {
                val top = i * (segH + gap)
                val seen = regions and FramingMeter.PARTS[i] != 0
                if (seen) {
                    drawRoundRect(Color.White.copy(alpha = if (ok) 1f else 0.5f), Offset(0f, top), Size(size.width, segH), r)
                } else {
                    drawRoundRect(
                        Color.White.copy(alpha = 0.8f), Offset(line / 2, top + line / 2), Size(size.width - line, segH - line), r,
                        style = Stroke(line),
                    )
                }
            }
        }
        AnnotationText(label, color = if (ok) CameraChrome.white else CameraChrome.muted, maxLines = 2)
    }
}

/** The meter's short label for [status], naming the part out of view for "Step back". */
@Composable
private fun meterLabel(status: FramingStatus, regions: Int): String = stringResource(
    when (status) {
        FramingStatus.OK -> R.string.coach_meter_in_frame
        FramingStatus.NO_PERSON -> R.string.coach_meter_nobody
        FramingStatus.STEP_BACK -> when (FramingMeter.missing(regions)) {
            FramingMeter.HEAD -> R.string.coach_meter_head_out
            FramingMeter.SHOULDERS -> R.string.coach_meter_shoulders_out
            FramingMeter.HIPS -> R.string.coach_meter_hips_out
            FramingMeter.KNEES -> R.string.coach_meter_knees_out
            FramingMeter.FEET -> R.string.coach_meter_feet_out
            else -> R.string.framing_step_back
        }
        FramingStatus.MORE_LIGHT -> R.string.coach_meter_low_light
        FramingStatus.TURN_SIDE -> R.string.coach_meter_turn
        FramingStatus.FACE_CAMERA -> R.string.coach_meter_face
    },
)

/** The big numeral style with its width and weight axes at [width] / [weight] (the rep bump). */
@Composable
private fun numeralAt(width: Int, weight: Int): TextStyle {
    val base = Kt.type.numeralXL
    return remember(width, weight) {
        base.copy(
            fontFamily = FontFamily(
                Font(
                    DsR.font.bricolage_grotesque, weight = FontWeight(weight),
                    variationSettings = FontVariation.Settings(
                        FontVariation.weight(weight), FontVariation.width(width.toFloat()), FontVariation.Setting("opsz", 96f),
                    ),
                ),
            ),
            fontWeight = FontWeight(weight),
            shadow = Shadow(CameraChrome.numeralHalo, Offset.Zero, 16f),
            color = Color.White,
        )
    }
}

/**
 * The camera-only cue style (B3 amendment): Instrument Sans 700 at width 85, 44sp, so a 2–4-word cue reads
 * from 2 m (cap height about 5 mm on a 420 ppi phone); it steps down to 30sp before a third line.
 */
@Composable
private fun cueXL(): TextStyle {
    val base = Kt.type.cue
    return remember(base) {
        base.copy(
            fontFamily = FontFamily(
                Font(
                    DsR.font.instrument_sans, weight = FontWeight(700),
                    variationSettings = FontVariation.Settings(FontVariation.weight(700), FontVariation.width(85f)),
                ),
            ),
            fontWeight = FontWeight(700),
            fontSize = 44.sp,
            lineHeight = 1.1.em,
        )
    }
}

/**
 * A live numeral (the count, the hold timer): white over a dark outline and a soft halo, so it reads in
 * front of a white wall or a window as well as in a dim room (screenshot 58). [style] carries the colour.
 */
@Composable
internal fun OutlinedNumeral(text: String, style: TextStyle, modifier: Modifier, autoSize: TextAutoSize? = null, outline: Dp = 3.dp) {
    val px = with(LocalDensity.current) { outline.toPx() }
    Box(modifier.clearAndSetSemantics { }) {
        BasicText(
            text,
            style = style.copy(color = CameraChrome.numeralHalo, shadow = null, drawStyle = Stroke(width = px, join = StrokeJoin.Round)),
            maxLines = 1,
            autoSize = autoSize,
        )
        BasicText(text, style = style, maxLines = 1, autoSize = autoSize)
    }
}

/** One live line in [cueXL], auto-sized 30–44sp, at most two lines. */
@Composable
internal fun CueLine(text: String, color: Color, modifier: Modifier = Modifier) {
    BasicText(
        text,
        modifier,
        style = cueXL().copy(color = color),
        maxLines = 2,
        autoSize = TextAutoSize.StepBased(minFontSize = 30.sp, maxFontSize = 44.sp, stepSize = 2.sp),
    )
}

/**
 * Rep count (B8): numeralXL in white with a halo and `/ 10` beside it at 60%. Each rep bumps it (B7:
 * slide, scale, width axis, accent underline); a no-rep shakes it with `NO REP · DEPTH`. Paused dims it
 * to 40%. TalkBack hears "Rep 7" once per rep.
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
    val repWords = stringResource(R.string.coach_rep_a11y, reps)
    val h = if (landscape) 88.dp else 112.dp
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier
                .offset { IntOffset(((sin(shake.value * 3 * 2 * Math.PI) * 6).toFloat() * density).roundToInt(), 0) }
                .alpha(if (paused) 0.4f else 1f)
                .semantics {
                    if (reps > 0) liveRegion = LiveRegionMode.Polite
                    contentDescription = repWords
                },
            verticalAlignment = Alignment.Bottom,
        ) {
            AnimatedContent(
                reps,
                transitionSpec = {
                    if (reduce) {
                        fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                    } else {
                        (slideInVertically(tween(220, easing = KtMotion.emphasizedDecelerate)) { it / 3 } + fadeIn(tween(220))) togetherWith
                            (slideOutVertically(tween(160, easing = KtMotion.emphasizedAccelerate)) { -it / 3 } + fadeOut(tween(160)))
                    }
                },
                label = "rep-count",
            ) { n ->
                OutlinedNumeral(
                    n.toString(), style, Modifier.height(h).scale(scale.value),
                    autoSize = TextAutoSize.StepBased(minFontSize = 64.sp, maxFontSize = 120.sp),
                )
            }
            if (target != null) {
                OutlinedNumeral(
                    stringResource(R.string.coach_of_target, target),
                    Kt.type.numeralM.copy(shadow = Shadow(CameraChrome.numeralHalo, Offset.Zero, 12f), color = CameraChrome.dim),
                    Modifier.padding(start = 6.dp, bottom = 14.dp),
                    outline = 2.dp,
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

/**
 * Hold timer (numeralL, B8) with a bar filling to its goal, the working side for one-sided poses
 * (and the side that comes next while "Switch sides" shows), and PAUSED.
 */
@Composable
private fun HoldCount(ui: CoachUi, paused: Boolean, modifier: Modifier) {
    val state = ui.feed.state ?: return
    val held = state.holdSeconds.toInt()
    val words = stringResource(R.string.coach_held_a11y, held)
    val oneSided = ui.exercise.sides && ui.spec.view == CameraView.FRONT
    val working = state.workingSide ?: Side.RIGHT
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.alpha(if (paused) 0.4f else 1f).clearAndSetSemantics { contentDescription = words },
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedNumeral(clock(held), Kt.type.numeralL.copy(shadow = Shadow(CameraChrome.numeralHalo, Offset.Zero, 16f), color = Color.White), Modifier)
        }
        val goal = ui.holdTargetSec
        if (goal != null && goal > 0) {
            Spacer(Modifier.height(6.dp))
            val progress = stringResource(R.string.coach_hold_progress_a11y, held.coerceAtMost(goal), goal)
            val frac = (held.toFloat() / goal).coerceIn(0f, 1f)
            Canvas(Modifier.width(140.dp).height(6.dp).semantics { contentDescription = progress }) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(CameraChrome.halo, cornerRadius = r)
                drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = r)
                if (frac > 0f) drawRoundRect(Color.White, size = Size(size.width * frac, size.height), cornerRadius = r)
            }
        }
        Spacer(Modifier.height(8.dp))
        val note = when {
            paused -> stringResource(R.string.coach_paused)
            oneSided && ui.feed.switchSides -> stringResource(if (working == Side.LEFT) R.string.coach_right_next else R.string.coach_left_next)
            oneSided -> stringResource(if (working == Side.LEFT) R.string.coach_side_left else R.string.coach_side_right)
            else -> stringResource(R.string.coach_hold)
        }.let { n -> goal?.let { n + ANNOTATION_SEP + stringResource(R.string.coach_hold_goal, clock(it)) } ?: n }
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).background(CameraChrome.scrim).padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!paused && oneSided) SideDots(working)
            AnnotationText(note, color = CameraChrome.white, maxLines = 1)
        }
    }
}

/** Two 14dp dots, left and right; the working side is filled (shape and fill, not colour alone). */
@Composable
private fun SideDots(working: Side) {
    Canvas(Modifier.size(width = 34.dp, height = 14.dp).clearAndSetSemantics { }) {
        val r = 7.dp.toPx()
        val ys = size.height / 2
        listOf(Side.LEFT to r, Side.RIGHT to size.width - r).forEach { (s, x) ->
            if (s == working) {
                drawCircle(Color.White, r, Offset(x, ys))
            } else {
                drawCircle(Color.White, r - 1.dp.toPx(), Offset(x, ys), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

/** 3-2-1 in numeralXL inside an angle arc that drains linearly through each second. */
@Composable
private fun Countdown(n: Int, modifier: Modifier) {
    val words = stringResource(R.string.coach_countdown_a11y, n)
    val reduce = Kt.reduceMotion
    val sweep = remember { Animatable(300f * n / 3f) }
    LaunchedEffect(n, reduce) {
        sweep.snapTo(300f * n / 3f)
        if (!reduce) sweep.animateTo(300f * (n - 1) / 3f, tween(1000, easing = LinearEasing))
    }
    Box(
        modifier.size(176.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = words },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(CameraChrome.scrim, size.minDimension / 2)
            val inset = 10.dp.toPx()
            drawArc(
                Color.White, 120f, sweep.value, false,
                topLeft = Offset(inset, inset), size = Size(size.width - 2 * inset, size.height - 2 * inset),
                style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Text(n.toString(), style = Kt.type.numeralXL.copy(shadow = Shadow(CameraChrome.halo, Offset.Zero, 8f)), color = Color.White, modifier = Modifier.clearAndSetSemantics { })
    }
}

/**
 * Setup's bottom card: where to put the phone, then the framing line in the camera cue style. During the
 * countdown only "Hold still, starting…" shows, so the card stays short and off the user's feet. TalkBack
 * hears the framing line at most every 1.5 s (B9).
 */
@Composable
private fun SetupCard(ui: CoachUi, cueText: CueText, compact: Boolean = false) {
    val framing = ui.feed.framing
    val counting = ui.feed.phase == CoachPhase.COUNTDOWN
    val line = if (counting) stringResource(R.string.coach_hold_still) else cueText.of(framing, FramingMeter.missing(ui.feed.regions))
    var announced by remember { mutableStateOf(line) }
    LaunchedEffect(line) {
        delay(ANNOUNCE_MS)
        announced = line
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CameraChrome.card)
            .padding(horizontal = if (compact) 16.dp else 20.dp, vertical = if (compact) 12.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        AnnotationText(ui.exercise.name, color = CameraChrome.muted, maxLines = if (compact) 1 else 2)
        if (!counting) {
            Text(
                stringResource(placementText(ui.spec)), style = if (compact) Kt.type.bodyS else Kt.type.body, color = Color.White,
                maxLines = if (compact) 3 else Int.MAX_VALUE,
            )
        }
        Box(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = announced; liveRegion = LiveRegionMode.Polite }) {
            Crossfade(line, animationSpec = tween(if (Kt.reduceMotion) 0 else 150), label = "setup-line") { t ->
                CueLine(t, Color.White, Modifier.fillMaxWidth())
            }
        }
        when {
            ui.voiceFailed -> Text(stringResource(R.string.coach_voice_failed), style = Kt.type.bodyS, color = CameraChrome.muted)
            ui.voiceOn && ui.voiceInEnglish -> Text(stringResource(R.string.coach_voice_english), style = Kt.type.bodyS, color = CameraChrome.muted)
        }
    }
}

/**
 * The single live cue (B8): bottom card in the camera cue style. A fault cue carries a white diamond
 * outline that pairs it with the accent-marked joint on the skeleton (the only accent on screen is on the
 * body); "Looks good" sits at 70% white. The card never disappears, so the layout stays still; text
 * changes cross-fade in 150 ms and the card (not each cross-fading line) is announced once.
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
    val words = if (shown.key == FramingStatus.STEP_BACK.key) {
        cueText.of(FramingStatus.STEP_BACK, FramingMeter.missing(ui.feed.regions))
    } else {
        cueWords(shown, cueText)
    }
    val good = shown.key == CueKey.LOOKS_GOOD.key
    val fault = !paused && shown.priority != CuePriority.INFO
    val announce = ui.announceCues
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(CameraChrome.card)
            .clearAndSetSemantics {
                contentDescription = words
                if (announce) liveRegion = LiveRegionMode.Polite
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (fault) {
            Canvas(Modifier.size(16.dp)) {
                val s = 2.dp.toPx()
                val d = size.width / 2
                val p = Path().apply { moveTo(d, s / 2); lineTo(2 * d - s / 2, d); lineTo(d, 2 * d - s / 2); lineTo(s / 2, d); close() }
                drawPath(p, Color.White, style = Stroke(s))
            }
        }
        Crossfade(words to good, animationSpec = tween(if (Kt.reduceMotion) 0 else 150), modifier = Modifier.weight(1f), label = "cue") { (t, g) ->
            CueLine(t, if (g) CameraChrome.muted else Color.White, Modifier.fillMaxWidth())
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

/** Camera flip and the voice toggle, 56dp each; the voice carries an `EN` badge while cues are spoken in English. */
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
        val english = ui.voiceOn && ui.voiceInEnglish && !ui.voiceFailed
        val state = stringResource(if (ui.voiceOn) DsR.string.common_on else DsR.string.common_off)
        RoundControl(
            if (ui.voiceOn && !ui.voiceFailed) KtIcons.Voice else KtIcons.VoiceOff,
            stringResource(R.string.settings_voice),
            if (english) state + ", " + stringResource(R.string.coach_voice_english_a11y) else state,
            actions::toggleVoice,
            badge = if (english) stringResource(R.string.voice_english_badge) else null,
        )
    }
}

@Composable
private fun RoundControl(icon: ImageVector, label: String, state: String?, onClick: () -> Unit, size: Dp = 56.dp, badge: String? = null) {
    Box {
        Box(
            Modifier
                .size(size)
                .focusRing(CircleShape)
                .clip(CircleShape)
                .background(CameraChrome.scrim)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    if (state != null) stateDescription = state
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        if (badge != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
                    .clearAndSetSemantics { },
            ) {
                AnnotationText(badge, color = Color.Black, maxLines = 1)
            }
        }
    }
}

/**
 * Settings → Show performance: frames per second and detection time (CPU delegate), above the cue card.
 * It reads the full feed, so only this tag follows every frame, and only while it is switched on.
 */
@Composable
private fun PerfTag(frames: () -> CoachFeed?, modifier: Modifier = Modifier) {
    val feed = frames() ?: return
    val text = stringResource(R.string.coach_perf, feed.fps.roundToInt(), feed.inferenceMs.roundToInt(), feed.processor)
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(CameraChrome.scrim).padding(horizontal = 8.dp, vertical = 4.dp)) {
        AnnotationText(text, color = CameraChrome.white, maxLines = 2)
    }
}

/**
 * A stand-in for the camera picture (tests, and behind the summary): flat graphite with a floor, or a
 * [bright] room (a white wall and a pale floor), to check the skeleton and numerals against both.
 */
@Composable
fun FakePreview(modifier: Modifier = Modifier, bright: Boolean = false) {
    Canvas(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val wall = if (bright) Color(0xFFEDEAE3) else Color(0xFF3A3936)
        val ground = if (bright) Color(0xFFD3CDC2) else Color(0xFF2B2A27)
        val edge = if (bright) Color(0xFFB9B2A5) else Color(0xFF4A4945)
        drawRect(wall)
        val floor = size.height * 0.72f
        drawRect(ground, topLeft = Offset(0f, floor), size = Size(size.width, size.height - floor))
        drawLine(edge, Offset(0f, floor), Offset(size.width, floor), strokeWidth = 2.dp.toPx())
        if (bright) {
            // A window to one side: the kind of busy, bright background a real room has.
            val w = size.width * 0.22f
            drawRect(Color(0xFFF8F7F3), topLeft = Offset(size.width * 0.06f, size.height * 0.12f), size = Size(w, size.height * 0.3f))
            drawRect(edge, topLeft = Offset(size.width * 0.06f, size.height * 0.12f), size = Size(w, size.height * 0.3f), style = Stroke(3.dp.toPx()))
        }
    }
}

/** TalkBack hears a changed setup line after it has stayed this long (B9: 1.5 s). */
private const val ANNOUNCE_MS = 1500L
