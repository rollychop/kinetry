package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/**
 * The camera coach's setup explainer, reached from Today's form-check card: how to place the phone,
 * what is checked, and the privacy promise. Until the coach ships, its start button is disabled
 * (never the accent) with a plain line saying why.
 */
@Composable
fun CameraSetupScreen(exercise: Exercise?, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    val checks = exercise?.let(::cameraChecks).orEmpty()
    KtScreen(
        topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.settings_camera)) },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(c.bg)) {
                Hairline()
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    KtButton(
                        stringResource(R.string.camera_setup_start), {}, Modifier.fillMaxWidth(),
                        style = KtButtonStyle.Outlined, icon = KtIcons.Camera, tall = true, enabled = false,
                    )
                    Text(stringResource(R.string.camera_setup_finishing), style = Kt.type.bodyS, color = c.inkMuted)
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
                item { SectionHeader(stringResource(R.string.camera_setup_checks), Modifier.padding(top = 8.dp)) }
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
