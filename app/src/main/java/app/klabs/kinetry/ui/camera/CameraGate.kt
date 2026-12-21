package app.klabs.kinetry.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.rememberCueText
import app.klabs.kinetry.ui.screens.cameraChecks
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/**
 * Before the camera is asked for (B8 Permission): a top-down plan of where the phone and the user go,
 * the steps (side-on or facing the phone, as this exercise is filmed), what is checked (in the app's
 * language), the privacy promise, then Allow camera, which shows the system prompt. Shown only on the
 * first entry to the coach; the first run never asks.
 */
@Composable
fun CameraPermissionScreen(exercise: Exercise, onAllow: () -> Unit, onManual: () -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    val checks = cameraCheckWords(exercise)
    val spec = exercise.camera
    KtScreen(
        topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.settings_camera)) },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(c.bg)) {
                Hairline()
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    KtButton(stringResource(R.string.perm_allow), onAllow, Modifier.fillMaxWidth(), icon = KtIcons.Camera, tall = true)
                    KtButton(stringResource(R.string.perm_manual), onManual, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            }
        },
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Headline(stringResource(R.string.camera_setup_title)) }
            item { Text(stringResource(R.string.perm_body), style = Kt.type.body, color = c.ink) }
            if (spec != null) item { PlacementDiagram(spec, Modifier.fillMaxWidth().height(190.dp)) }
            item { SectionHeader(stringResource(R.string.camera_setup_steps_header), Modifier.padding(top = 8.dp)) }
            val step2 = spec?.let(::placementStep) ?: R.string.camera_setup_step2
            val steps = listOf(R.string.camera_setup_step1, step2, R.string.camera_setup_step3)
            steps.forEachIndexed { i, res ->
                item {
                    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("%02d".format(i + 1), style = Kt.type.annotation.copy(lineHeight = Kt.type.body.lineHeight), color = c.inkMuted)
                        Text(stringResource(res), style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
            if (checks.isNotEmpty()) {
                item { SectionHeader(stringResource(R.string.coach_checks_on, exercise.name), Modifier.padding(top = 8.dp)) }
                // A plain list (not outlined rows, which read as buttons).
                checks.forEachIndexed { i, cue ->
                    item {
                        Column {
                            if (i > 0) Hairline()
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(KtIcons.Camera, null, tint = c.inkMuted, modifier = Modifier.size(18.dp))
                                Text(cue, style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Column(
                    Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(18.dp))
                        AnnotationText(stringResource(R.string.camera_stays_on_phone), color = c.ink)
                    }
                    Text(stringResource(R.string.camera_setup_privacy), style = Kt.type.bodyS, color = c.ink)
                }
            }
        }
    }
}

/** What the camera coach checks for [e], as full sentences in the app's language (exercise page, explainer). */
@Composable
fun cameraCheckWords(e: Exercise): List<String> {
    val text = rememberCueText()
    return remember(e, text) { cameraChecks(e).map(text::long).distinct() }
}

/**
 * Where the phone and the user go, seen from above (B8): the phone on the left with its view fanning
 * out, about 2 m to the user, drawn as two footprints and shoulders with an arrow for the way they face.
 * Side-on exercises face along the phone's plane (either side to the phone); front-view ones face the
 * phone; floor exercises lie or kneel along it.
 */
@Composable
fun PlacementDiagram(spec: CameraSpec, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val measurer = rememberTextMeasurer()
    val small = Kt.type.annotation.copy(color = c.inkMuted)
    val distance = stringResource(R.string.camera_diagram_distance)
    val phoneLabel = stringResource(R.string.camera_diagram_phone).uppercase()
    val a11y = stringResource(R.string.camera_diagram_a11y)
    val front = spec.view == CameraView.FRONT
    val floor = isFloorCoach(spec)
    Canvas(modifier.clip(KtShape.control).background(c.surface).clearAndSetSemantics { contentDescription = a11y }) {
        val cy = size.height * 0.44f
        val line = 2.dp.toPx()
        val hair = 1.dp.toPx()
        // The phone, on its edge, its lens to the right, and the view fanning out.
        val px = size.width * 0.14f
        val pw = 10.dp.toPx()
        val ph = 40.dp.toPx()
        drawRoundRect(c.ink, Offset(px - pw / 2, cy - ph / 2), Size(pw, ph), CornerRadius(3.dp.toPx()))
        val fan = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        val reach = size.width * 0.66f
        drawLine(c.inkMuted, Offset(px + pw, cy), Offset(px + reach, cy - size.height * 0.36f), hair, pathEffect = fan)
        drawLine(c.inkMuted, Offset(px + pw, cy), Offset(px + reach, cy + size.height * 0.36f), hair, pathEffect = fan)
        val pl = measurer.measure(phoneLabel, small)
        drawText(pl, topLeft = Offset(px - pl.size.width / 2f, cy + ph / 2 + 6.dp.toPx()))
        // The user, from above.
        val ux = size.width * 0.74f
        if (floor) {
            // Lying or on hands and knees along the phone's plane: a body seen from above, head at the top.
            val bw = 18.dp.toPx()
            val bl = 96.dp.toPx()
            drawRoundRect(c.ink, Offset(ux - bw / 2, cy - bl / 2 + 12.dp.toPx()), Size(bw, bl - 12.dp.toPx()), CornerRadius(bw / 2), style = Stroke(line))
            drawCircle(c.ink, 9.dp.toPx(), Offset(ux, cy - bl / 2), style = Stroke(line))
        } else {
            val shoulder = 26.dp.toPx()
            val foot = Size(9.dp.toPx(), 18.dp.toPx())
            if (front) {
                // Facing the phone: shoulders across the view, toes pointing at the phone.
                drawLine(c.ink, Offset(ux, cy - shoulder), Offset(ux, cy + shoulder), line * 1.5f, StrokeCap.Round)
                drawCircle(c.ink, 9.dp.toPx(), Offset(ux + 4.dp.toPx(), cy), style = Stroke(line))
                for (dy in listOf(-12f, 12f)) {
                    drawOval(c.ink, Offset(ux - 22.dp.toPx(), cy + dy.dp.toPx() - foot.width / 2), Size(foot.height, foot.width), style = Stroke(line))
                }
                arrow(c.ink, Offset(ux - 30.dp.toPx(), cy), Offset(ux - 62.dp.toPx(), cy), line)
            } else {
                // Side-on: shoulders pointing at the phone, toes along its plane (either way round).
                drawLine(c.ink, Offset(ux - shoulder, cy), Offset(ux + shoulder, cy), line * 1.5f, StrokeCap.Round)
                drawCircle(c.ink, 9.dp.toPx(), Offset(ux, cy - 4.dp.toPx()), style = Stroke(line))
                for (dx in listOf(-12f, 12f)) {
                    drawOval(c.ink, Offset(ux + dx.dp.toPx() - foot.width / 2, cy - 30.dp.toPx()), foot, style = Stroke(line))
                }
                arrow(c.ink, Offset(ux, cy - 36.dp.toPx()), Offset(ux, cy - 66.dp.toPx()), line)
            }
        }
        // The distance, phone to feet.
        val dy = size.height - 22.dp.toPx()
        val tick = 6.dp.toPx()
        drawLine(c.inkMuted, Offset(px, dy), Offset(ux, dy), hair)
        drawLine(c.inkMuted, Offset(px, dy - tick), Offset(px, dy + tick), hair)
        drawLine(c.inkMuted, Offset(ux, dy - tick), Offset(ux, dy + tick), hair)
        val dl = measurer.measure(distance, small)
        val mid = (px + ux) / 2
        drawRect(c.surface, Offset(mid - dl.size.width / 2f - 6.dp.toPx(), dy - dl.size.height / 2f), Size(dl.size.width + 12.dp.toPx(), dl.size.height.toFloat()))
        drawText(dl, topLeft = Offset(mid - dl.size.width / 2f, dy - dl.size.height / 2f))
    }
}

/** A line from [from] to [to] with an open arrowhead at [to]. */
private fun DrawScope.arrow(color: Color, from: Offset, to: Offset, width: Float) {
    drawLine(color, from, to, width, StrokeCap.Round)
    val d = to - from
    val len = d.getDistance()
    if (len < 1f) return
    val u = Offset(d.x / len, d.y / len)
    val n = Offset(-u.y, u.x)
    val head = 8.dp.toPx()
    drawLine(color, to, to - u * head + n * (head * 0.7f), width, StrokeCap.Round)
    drawLine(color, to, to - u * head - n * (head * 0.7f), width, StrokeCap.Round)
}

/**
 * Camera access was refused (B8): an empty state with Allow camera (the prompt again where Android still
 * shows it) or Open settings (where it won't), and Log manually instead.
 */
@Composable
fun CameraDeniedScreen(onAllow: () -> Unit, onManual: () -> Unit, onBack: () -> Unit, openSettings: Boolean = false) {
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.settings_camera)) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            EmptyState(
                Vignettes.shrug, stringResource(R.string.perm_denied),
                action = stringResource(if (openSettings) R.string.perm_open_settings else R.string.perm_allow), onAction = onAllow,
            )
            KtButton(stringResource(R.string.perm_manual), onManual, style = KtButtonStyle.Outlined)
        }
    }
}

/**
 * The coach can't start on this phone (the pose model or the camera failed, or the detector stopped
 * answering before the set began): a calm explanation on graphite, with Try again, Log manually instead,
 * and Back in the top bar.
 */
@Composable
fun CoachErrorScreen(onManual: () -> Unit, onBack: () -> Unit, onRetry: (() -> Unit)? = null) {
    val c = Kt.colors
    Column(Modifier.fillMaxSize().background(CameraChrome.graphite).windowInsetsPadding(WindowInsets.safeDrawing)) {
        KtTopBar(onBack = onBack, annotation = stringResource(R.string.settings_camera))
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PoseGlyph(
                    Vignettes.shrug, Modifier.size(width = 200.dp, height = 140.dp), motion = GlyphMotion.Still(0),
                    stroke = 3.5.dp, tile = c.surface, grid = false,
                )
                Text(
                    stringResource(R.string.coach_error_title), style = Kt.type.title, color = c.ink, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(R.string.coach_error_body), style = Kt.type.body, color = c.inkMuted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                if (onRetry != null) KtButton(stringResource(R.string.coach_try_again), onRetry, Modifier.fillMaxWidth(), tall = true)
                KtButton(
                    stringResource(R.string.perm_manual), onManual, Modifier.fillMaxWidth(), tall = onRetry == null,
                    style = if (onRetry == null) KtButtonStyle.Primary else KtButtonStyle.Outlined,
                )
            }
        }
    }
}
