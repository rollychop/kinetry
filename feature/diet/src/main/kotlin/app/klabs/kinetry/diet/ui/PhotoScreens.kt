package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.VisionScoring
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.vision.PhotoModelUi
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoSuggestion
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt

/** What Settings → Photo suggestions can ask for. */
interface PhotoSettingsActions {
    fun toggle(on: Boolean) {}
    fun wifiOnly(on: Boolean) {}
    fun download(mobileDataOnce: Boolean) {}
    fun cancelDownload() {}
    fun delete() {}
    fun licences() {}
    fun back() {}
}

/**
 * Settings → Food and body → Photo suggestions (Beta, docs/diet-plan.md §2.7): off by default; the model is
 * downloaded only after its own Download tap (size shown, Wi-Fi only respected), and can be deleted. Says plainly
 * that accuracy isn't measured, that the user always chooses, and that photos stay on the phone.
 */
@Composable
fun PhotoSettingsScreen(
    on: Boolean,
    wifiOnly: Boolean,
    model: PhotoModelUi,
    foodDataInstalled: Boolean,
    actions: PhotoSettingsActions,
) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = actions::back) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Headline(stringResource(R.string.photo_title))
                AnnotationText(stringResource(R.string.photo_beta))
            }
            Text(stringResource(R.string.photo_intro), style = Kt.type.body, color = c.ink)
            RowGroup {
                KtRow(
                    stringResource(R.string.photo_switch), subtitle = stringResource(R.string.photo_switch_sub),
                    checked = on, onCheckedChange = actions::toggle, horizontalPadding = 16.dp,
                )
            }
            if (on) {
                if (!model.available) {
                    KtCard(Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.photo_model_title), style = Kt.type.title, color = c.ink)
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.photo_model_unavailable), style = Kt.type.bodyS, color = c.inkMuted)
                    }
                } else if (model.installed) {
                    KtCard(Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.photo_model_title), style = Kt.type.title, color = c.ink)
                        Spacer(Modifier.height(6.dp))
                        val facts = listOfNotNull(
                            model.version?.let { stringResource(R.string.diet_pack_version, it) },
                            model.installedBytes?.let { stringResource(R.string.diet_pack_installed_size, DietFormat.mb(it)) },
                        )
                        AnnotationText(facts.joinToString(ANNOTATION_SEP))
                        Spacer(Modifier.height(12.dp))
                        KtButton(stringResource(R.string.photo_model_delete), actions::delete, style = KtButtonStyle.Outlined)
                    }
                } else {
                    DataCard(
                        PackUi(downloadBytes = model.downloadBytes, progress = model.progress, metered = model.metered),
                        wifiOnly,
                        object : FoodActions {
                            override fun download(mobileDataOnce: Boolean) = actions.download(mobileDataOnce)
                            override fun cancelDownload() = actions.cancelDownload()
                        },
                        wifiNote = false,
                        title = stringResource(R.string.photo_model_title),
                        about = stringResource(R.string.photo_model_body),
                        privacy = "",
                    )
                }
                if (!foodDataInstalled) {
                    Text(stringResource(R.string.photo_needs_food_data), style = Kt.type.bodyS, color = c.ink)
                }
                RowGroup {
                    KtRow(
                        stringResource(R.string.diet_wifi_only), subtitle = stringResource(R.string.diet_wifi_only_sub),
                        checked = wifiOnly, onCheckedChange = actions::wifiOnly, horizontalPadding = 16.dp,
                    )
                }
            }
            RowGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.photo_private_title), style = Kt.type.titleS, color = c.ink)
                    Text(stringResource(R.string.photo_private), style = Kt.type.bodyS, color = c.inkMuted)
                }
                RowDivider()
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.diet_about_estimates), style = Kt.type.titleS, color = c.ink)
                    Text(stringResource(R.string.photo_about_model), style = Kt.type.bodyS, color = c.inkMuted)
                }
                RowDivider()
                KtRow(stringResource(R.string.diet_licences), chevron = true, onClick = actions::licences, horizontalPadding = 16.dp)
            }
        }
    }
}

/** What the photo screen can ask for. */
interface PhotoActions {
    fun back() {}
    fun take() {}
    fun pick(s: PhotoSuggestion) {}
    fun search() {}
    fun retake() {}
}

/**
 * The photo screen (always dark, like the barcode scan): `PHOTO STAYS ON THIS PHONE`, `BETA`, a square guide, and a
 * panel underneath with the hint and Take photo, then "Is it one of these?" with up to three suggestions named in
 * plain words (Close match, Possible, Long shot; no percentages), the non-food line, Not here? Search and Take
 * another. A pick opens the serving sheet: nothing is logged without Add there. [preview] is the camera picture
 * (a plain dark box in screenshots and tests); [cameraFailed] leaves only Search.
 */
@Composable
fun PhotoScreen(
    shot: PhotoShot,
    actions: PhotoActions,
    preview: @Composable () -> Unit,
    cameraFailed: Boolean = false,
    toast: ToastState = rememberToast(),
) {
    val c = Kt.colors
    val margin = screenMargin()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(c.bg)) {
        // Once a photo is taken the square only frames the next one: it gives the suggestions the room.
        val result = shot.phase == PhotoShot.Phase.RESULT
        val side = minOf(maxWidth * if (result) 0.5f else 0.78f, maxHeight * if (result) 0.24f else 0.42f, 400.dp)
        if (!cameraFailed) preview()
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().background(c.bg.copy(alpha = 0.72f)).windowInsetsPadding(WindowInsets.statusBars)) {
                Column {
                    KtTopBar(onBack = actions::back, annotation = stringResource(R.string.photo_title))
                    Row(
                        Modifier.fillMaxWidth().padding(start = margin, end = margin, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AnnotationText(stringResource(R.string.photo_on_phone_label), Modifier.weight(1f, fill = false), maxLines = 2)
                        AnnotationText(stringResource(R.string.photo_beta), color = c.accent)
                    }
                }
            }
            val area = Modifier.fillMaxWidth().height(side + 32.dp)
            if (!cameraFailed) ScanGuide(side, side, area, plumb = false) else Spacer(area)
            Box(Modifier.fillMaxWidth().weight(1f).background(if (cameraFailed) Color.Transparent else Color.Black.copy(alpha = 0.45f))) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.bg.copy(alpha = 0.9f)).navigationBarsPadding()) {
                    val scroll = rememberScrollState()
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll)
                            .padding(start = margin, end = margin, top = 12.dp, bottom = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PanelText(shot, cameraFailed, actions)
                    }
                    if (scroll.maxValue > 0) Hairline()
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PanelButtons(shot, cameraFailed, actions, bigText = density.fontScale >= 1.3f)
                    }
                }
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

@Composable
private fun PanelText(shot: PhotoShot, cameraFailed: Boolean, actions: PhotoActions) {
    val c = Kt.colors
    @Composable fun centred(text: String, muted: Boolean = false) =
        Text(text, style = if (muted) Kt.type.bodyS else Kt.type.body, color = if (muted) c.inkMuted else c.ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    when {
        cameraFailed -> Text(stringResource(R.string.photo_no_camera), style = Kt.type.body, color = c.ink)
        shot.phase == PhotoShot.Phase.NO_MODEL -> Text(stringResource(R.string.photo_no_model), style = Kt.type.body, color = c.ink)
        shot.phase == PhotoShot.Phase.FAILED -> Text(stringResource(R.string.photo_failed), style = Kt.type.body, color = c.ink)
        shot.phase == PhotoShot.Phase.OPENING -> centred(stringResource(R.string.photo_opening), muted = true)
        shot.phase == PhotoShot.Phase.LOOKING -> centred(stringResource(R.string.photo_looking))
        shot.phase == PhotoShot.Phase.READY -> centred(stringResource(R.string.photo_hint))
        else -> {
            if (shot.notFood) {
                Text(stringResource(R.string.photo_not_food), style = Kt.type.body, color = c.ink)
            }
            if (shot.suggestions.isEmpty()) {
                if (!shot.notFood) Text(stringResource(R.string.photo_none), style = Kt.type.body, color = c.ink)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.photo_result_title), style = Kt.type.title, color = c.ink)
                    Text(stringResource(R.string.photo_result_sub), style = Kt.type.bodyS, color = c.inkMuted)
                }
                RowGroup {
                    shot.suggestions.forEachIndexed { i, s ->
                        if (i > 0) RowDivider()
                        KtRow(
                            displayName(s.choice.name, s.choice.nameHi),
                            subtitle = stringResource(matchWord(s.match)),
                            chevron = true, onClick = { actions.pick(s) }, horizontalPadding = 16.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelButtons(shot: PhotoShot, cameraFailed: Boolean, actions: PhotoActions, bigText: Boolean) {
    val unusable = cameraFailed || shot.phase == PhotoShot.Phase.NO_MODEL || shot.phase == PhotoShot.Phase.FAILED
    when {
        unusable -> KtButton(stringResource(R.string.photo_search), actions::search, Modifier.fillMaxWidth(), tall = true)
        shot.phase == PhotoShot.Phase.RESULT -> {
            KtButton(stringResource(R.string.photo_search), actions::search, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.photo_retake), actions::retake, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, icon = if (bigText) null else KtIcons.Camera)
        }
        else -> {
            KtButton(
                stringResource(R.string.photo_take), actions::take, Modifier.fillMaxWidth(), tall = true,
                icon = KtIcons.Camera, enabled = shot.phase == PhotoShot.Phase.READY,
            )
            KtButton(stringResource(R.string.photo_search), actions::search, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
        }
    }
}

fun matchWord(m: VisionScoring.Match): Int = when (m) {
    VisionScoring.Match.CLOSE -> R.string.photo_match_close
    VisionScoring.Match.POSSIBLE -> R.string.photo_match_possible
    VisionScoring.Match.UNSURE -> R.string.photo_match_unsure
}
