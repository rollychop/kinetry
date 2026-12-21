package app.klabs.kinetry.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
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
import app.klabs.kinetry.ui.screens.SetupDiagram
import app.klabs.kinetry.ui.screens.cameraChecks
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/**
 * Before the camera is asked for (B8 Permission): how to place the phone, what is checked, the privacy
 * promise, then Allow camera, which shows the system prompt. Shown only on the first entry to the
 * coach; the first run never asks.
 */
@Composable
fun CameraPermissionScreen(exercise: Exercise, onAllow: () -> Unit, onManual: () -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    val checks = cameraChecks(exercise)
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
            item { SetupDiagram(Modifier.fillMaxWidth().height(180.dp)) }
            item { SectionHeader(stringResource(R.string.camera_setup_steps_header), Modifier.padding(top = 8.dp)) }
            val steps = listOf(R.string.camera_setup_step1, R.string.camera_setup_step2, R.string.camera_setup_step3)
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
                checks.forEach { cue ->
                    item {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(KtShape.control)
                                .border(1.dp, c.hairline, KtShape.control)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(20.dp))
                            Text(cue, style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f))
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

/**
 * Camera access was refused (B8): an empty state with Allow camera (the app's system settings, or the
 * prompt again where Android still allows it) and Log manually instead.
 */
@Composable
fun CameraDeniedScreen(onAllow: () -> Unit, onManual: () -> Unit, onBack: () -> Unit) {
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.settings_camera)) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            EmptyState(Vignettes.shrug, stringResource(R.string.perm_denied), action = stringResource(R.string.perm_allow), onAction = onAllow)
            KtButton(stringResource(R.string.perm_manual), onManual, style = KtButtonStyle.Outlined)
        }
    }
}

/**
 * The coach can't start on this phone (the pose model or the camera failed): a calm explanation in the
 * camera's dark chrome, with Log manually instead and Back.
 */
@Composable
fun CoachErrorScreen(onManual: () -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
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
            KtButton(stringResource(R.string.perm_manual), onManual, Modifier.fillMaxWidth(), tall = true)
            KtButton(stringResource(R.string.common_back), onBack, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
        }
    }
}
