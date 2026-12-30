package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.cue.VoiceDetail
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.HapticsLevel
import app.klabs.kinetry.data.ThemeChoice
import app.klabs.kinetry.ui.glyph.Vignettes
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import app.klabs.kinetry.ui.Licences
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.DISABLED_ALPHA
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.TickRuler
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import java.util.Locale
import kotlinx.coroutines.launch
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.first
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.core.cue.BreathPace
import app.klabs.kinetry.core.cue.BreathStyle
import app.klabs.kinetry.core.cue.Tempo
import app.klabs.kinetry.core.log.SetAdvance

/** `1:30` for a rest time. */
fun restLabel(sec: Int): String = "%d:%02d".format(Locale.ROOT, sec / 60, sec % 60)

/** `2.5`, `1.25`, `5`: the unit is named once, in the row title. */
fun plateLabel(v: Double): String =
    if (v % 1.0 == 0.0) "%.0f".format(Locale.ROOT, v) else v.toString().trimEnd('0')

fun plateOptions(unit: WeightUnit): List<Double> =
    if (unit == WeightUnit.KG) listOf(1.0, 1.25, 2.5, 5.0) else listOf(2.5, 5.0, 10.0)

/** Switches unit and maps the plate increment to the nearest sensible one. */
fun withUnit(s: AppSettings, unit: WeightUnit): AppSettings {
    if (s.unit == unit) return s
    val plate = if (unit == WeightUnit.LB) {
        when { s.plateIncrement <= 1.25 -> 2.5; s.plateIncrement <= 2.5 -> 5.0; else -> 10.0 }
    } else {
        when { s.plateIncrement <= 2.5 -> 1.25; s.plateIncrement <= 5.0 -> 2.5; else -> 5.0 }
    }
    return s.copy(unit = unit, plateIncrement = plate)
}

/** A titled choice: title (and optional line), then a segmented control under it. */
@Composable
private fun <T> ChoiceRow(
    title: String,
    subtitle: String?,
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val margin = screenMargin()
    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val dim = if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)
        Text(title, dim, style = Kt.type.titleS, color = Kt.colors.ink)
        if (subtitle != null) Text(subtitle, dim, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        KtSegmented(options, selected, onSelect, enabled = enabled)
    }
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    versionName: String,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    onLicences: () -> Unit,
    onMoreApps: () -> Unit,
    restSheetOpen: Boolean = false,
    data: DataActions = DataActions.None,
    initialDataSheet: DataSheet? = null,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    /** Tests: open with the motion replay explainer showing. */
    replayExplainerOpen: Boolean = false,
    /** Settings → Food and body (the diet module's settings); null hides the row. */
    onDiet: (() -> Unit)? = null,
    /** Settings → 3D view (body, skin tone, quality, downloads); null hides the row. */
    on3d: (() -> Unit)? = null,
    /** Debug builds: Settings → Developer → Update simulator; null hides the section. */
    onUpdateSimulator: (() -> Unit)? = null,
    /** Debug builds: Settings → Developer → Sound lab (Real breath takes); null hides the row. */
    onSoundLab: (() -> Unit)? = null,
    /** Tests: open with a Sound & voice sheet showing. */
    soundSheetOpen: SoundSheet? = null,
    /** Plays the cue volume sheet's sample; null in previews and screenshots. */
    cueSampler: CueSampler? = null,
    /** The phone's voice as Sound & voice → More shows it; null: found out when the sheet opens (tests pass one). */
    voiceStatus: VoiceStatus? = null,
) {
    val margin = screenMargin()
    var restSheet by rememberSaveable { mutableStateOf(restSheetOpen) }
    var soundSheet by rememberSaveable { mutableStateOf(soundSheetOpen) }
    var replayExplainer by rememberSaveable { mutableStateOf(replayExplainerOpen) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val toast = app.klabs.kinetry.ui.kit.rememberToast()
    val dataCtrl = rememberDataController(data, toast, initialDataSheet)
    Box(Modifier.fillMaxSize()) {
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column {
                    Headline(stringResource(R.string.settings_title), Modifier.padding(start = margin, end = margin, bottom = 8.dp))
                    // While an update waits, its row comes first: where the dot on Home's gear leads (it stays in About
                    // too). Part of the first item, so the sections below keep their places.
                    val update = app.klabs.kinetry.update.LocalUpdateState.current
                    if (update != null && app.klabs.kinetry.update.settingsTopRowShown(update)) {
                        RowGroup(Modifier.padding(horizontal = margin).padding(bottom = 8.dp)) { app.klabs.kinetry.update.UpdateSettingsTopRow(update) }
                    }
                }
            }
            item { Header(R.string.settings_training) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    ChoiceRow(
                        stringResource(R.string.settings_units), null,
                        listOf(WeightUnit.KG to stringResource(R.string.unit_kg), WeightUnit.LB to stringResource(R.string.unit_lb)),
                        settings.unit,
                    ) { u -> onChange { withUnit(it, u) } }
                    RowDivider()
                    val unitName = stringResource(if (settings.unit == WeightUnit.KG) R.string.unit_kg else R.string.unit_lb)
                    ChoiceRow(
                        stringResource(R.string.settings_plate, unitName), stringResource(R.string.settings_plate_sub),
                        plateOptions(settings.unit).map { it to plateLabel(it) },
                        settings.plateIncrement,
                    ) { v -> onChange { it.copy(plateIncrement = v) } }
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_rest),
                        subtitle = stringResource(R.string.settings_rest_sub),
                        value = restLabel(settings.defaultRestSec),
                        chevron = true,
                        onClick = { restSheet = true },
                    )
                }
            }
            item { Header(R.string.settings_sound) }
            item {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                SoundGroup(
                    settings, onChange, onSheet = { soundSheet = it },
                    onHaptics = { scope.launch { listState.animateScrollToItem(FEEDBACK_ITEM) } },
                )
            }
            item { Header(R.string.settings_feedback) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    ChoiceRow(
                        stringResource(R.string.settings_haptics), stringResource(R.string.settings_haptics_sub),
                        listOf(
                            HapticsLevel.OFF to stringResource(R.string.common_off_choice),
                            HapticsLevel.LIGHT to stringResource(R.string.settings_haptics_light),
                            HapticsLevel.FULL to stringResource(R.string.settings_haptics_full),
                        ),
                        settings.haptics,
                    ) { v -> onChange { it.copy(haptics = v) } }
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_rest_over), subtitle = stringResource(R.string.settings_rest_over_sub),
                        checked = settings.restOverAlert, onCheckedChange = { v -> onChange { it.copy(restOverAlert = v) } },
                    )
                    RowDivider()
                    RestNotificationsRow()
                }
            }
            item { Header(R.string.settings_camera) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(
                        stringResource(R.string.settings_skeleton), subtitle = stringResource(R.string.settings_skeleton_sub),
                        checked = settings.cameraSkeleton, onCheckedChange = { v -> onChange { it.copy(cameraSkeleton = v) } },
                    )
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_mirror), subtitle = stringResource(R.string.settings_mirror_sub),
                        checked = settings.cameraMirror, onCheckedChange = { v -> onChange { it.copy(cameraMirror = v) } },
                    )
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_keep_on), subtitle = stringResource(R.string.settings_keep_on_sub),
                        checked = settings.cameraKeepOn, onCheckedChange = { v -> onChange { it.copy(cameraKeepOn = v) } },
                    )
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_perf), subtitle = stringResource(R.string.settings_perf_sub),
                        checked = settings.cameraPerf, onCheckedChange = { v -> onChange { it.copy(cameraPerf = v) } },
                    )
                    RowDivider()
                    // Off by default; turning it on the first time explains what is kept (never a picture) first.
                    KtRow(
                        stringResource(R.string.settings_replays), subtitle = stringResource(R.string.settings_replays_sub),
                        checked = settings.cameraReplays,
                        onCheckedChange = { v ->
                            app.klabs.kinetry.ui.replay.replaysToggle(settings.cameraReplaysExplained, v, { replayExplainer = true }) { on ->
                                onChange { it.copy(cameraReplays = on) }
                            }
                        },
                    )
                    RowDivider()
                    ProcessingRow(settings, onChange)
                }
            }
            // M-Y: the user's own YouTube links, off by default; what opens where, and whose terms apply.
            item { Header(R.string.settings_videos_header) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(
                        stringResource(R.string.settings_videos), subtitle = stringResource(R.string.settings_videos_sub),
                        checked = settings.formVideos, onCheckedChange = { v -> onChange { it.copy(formVideos = v) } },
                    )
                    if (settings.formVideos) {
                        RowDivider()
                        KtRow(
                            stringResource(R.string.settings_videos_ask), subtitle = stringResource(R.string.settings_videos_ask_sub),
                            checked = settings.videoAsk, onCheckedChange = { v -> onChange { it.copy(videoAsk = v) } },
                        )
                    }
                    RowDivider()
                    app.klabs.kinetry.ui.video.VideoTermsNote(Modifier.padding(horizontal = margin, vertical = 12.dp))
                }
            }
            item { Header(R.string.settings_appearance) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    ChoiceRow(
                        stringResource(R.string.settings_theme), null,
                        listOf(
                            ThemeChoice.SYSTEM to stringResource(R.string.settings_system),
                            ThemeChoice.LIGHT to stringResource(R.string.settings_theme_light),
                            ThemeChoice.DARK to stringResource(R.string.settings_theme_dark),
                        ),
                        settings.theme,
                    ) { v -> onChange { it.copy(theme = v) } }
                    RowDivider()
                    ChoiceRow(
                        stringResource(R.string.settings_motion), stringResource(R.string.settings_motion_sub),
                        listOf(
                            ReduceMotionChoice.SYSTEM to stringResource(R.string.settings_system),
                            ReduceMotionChoice.ON to stringResource(R.string.common_on_choice),
                            ReduceMotionChoice.OFF to stringResource(R.string.common_off_choice),
                        ),
                        settings.reduceMotion,
                    ) { v -> onChange { it.copy(reduceMotion = v) } }
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        RowDivider()
                        KtRow(
                            stringResource(R.string.settings_language), subtitle = stringResource(R.string.settings_language_sub),
                            chevron = true,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS)
                                            .setData(android.net.Uri.fromParts("package", context.packageName, null)),
                                    )
                                }
                            },
                        )
                    }
                }
            }
            if (on3d != null) {
                item { Header(R.string.settings_3d) }
                item {
                    RowGroup(Modifier.padding(horizontal = margin)) {
                        KtRow(
                            stringResource(app.klabs.kinetry.human3d.R.string.h3d_settings_title),
                            subtitle = stringResource(app.klabs.kinetry.human3d.R.string.h3d_settings_row_sub),
                            chevron = true, onClick = on3d,
                        )
                    }
                }
            }
            item { Header(R.string.settings_data) }
            item {
                Text(
                    stringResource(R.string.settings_data_sub), style = Kt.type.bodyS, color = Kt.colors.inkMuted,
                    modifier = Modifier.padding(start = margin, end = margin, bottom = 8.dp),
                )
            }
            item { DataRows(dataCtrl) }
            item {
                RowGroup(Modifier.padding(start = margin, end = margin, top = 12.dp)) {
                    app.klabs.kinetry.ui.health.HealthConnectRow(settings.healthConnect) { v -> onChange { it.copy(healthConnect = v) } }
                }
            }
            if (onDiet != null) {
                item { Header(R.string.settings_diet) }
                item {
                    RowGroup(Modifier.padding(horizontal = margin)) {
                        KtRow(stringResource(R.string.settings_diet_row), subtitle = stringResource(R.string.settings_diet_sub), chevron = true, onClick = onDiet)
                    }
                }
            }
            item { Header(R.string.settings_about) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.settings_version), value = versionName.substringBefore('-'))
                    app.klabs.kinetry.update.LocalUpdateState.current?.let { app.klabs.kinetry.update.UpdateAboutRows(it) }
                    RowDivider()
                    // A Play copy never talks to GitHub: its privacy note leaves that clause out.
                    val play = app.klabs.kinetry.update.LocalUpdateState.current?.ui?.distribution == app.klabs.kinetry.update.Distribution.PLAY
                    Note(R.string.settings_privacy_title, if (play) R.string.privacy_line_play else R.string.privacy_line)
                    RowDivider()
                    Note(R.string.settings_safety_title, R.string.safety_note)
                    RowDivider()
                    KtRow(stringResource(R.string.licences_title), subtitle = stringResource(R.string.settings_licences_sub), chevron = true, onClick = onLicences)
                    RowDivider()
                    KtRow(stringResource(R.string.more_apps_title), subtitle = stringResource(R.string.settings_more_apps_sub), chevron = true, onClick = onMoreApps)
                }
            }
            if (onUpdateSimulator != null || onSoundLab != null) {
                item { Header(R.string.settings_developer) }
                item {
                    RowGroup(Modifier.padding(horizontal = margin)) {
                        if (onUpdateSimulator != null) {
                            KtRow(stringResource(R.string.settings_update_sim), subtitle = stringResource(R.string.settings_update_sim_sub), chevron = true, onClick = onUpdateSimulator)
                        }
                        if (onSoundLab != null) {
                            if (onUpdateSimulator != null) RowDivider()
                            KtRow(stringResource(R.string.settings_sound_lab), subtitle = stringResource(R.string.settings_sound_lab_sub), chevron = true, onClick = onSoundLab)
                        }
                    }
                }
            }
        }
    }
    app.klabs.kinetry.ui.kit.KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
    if (restSheet) RestSheet(settings.defaultRestSec, { v -> onChange { it.copy(defaultRestSec = v) } }, { restSheet = false })
    when (soundSheet) {
        SoundSheet.VOLUME -> CueVolumeSheet(settings.cueVolume, cueSampler, { v -> onChange { it.copy(cueVolume = v) } }, { soundSheet = null })
        SoundSheet.MORE -> SoundMoreSheet(settings, onChange, { soundSheet = null }, onSpeed = { soundSheet = SoundSheet.SPEED }, status = voiceStatus)
        SoundSheet.BREATH -> BreathSheet(settings, onChange) { soundSheet = null }
        SoundSheet.SPEED -> VoiceSpeedSheet(settings.voiceRate, { v -> onChange { it.copy(voiceRate = v) } }, { soundSheet = SoundSheet.MORE })
        null -> Unit
    }
    if (replayExplainer) {
        app.klabs.kinetry.ui.replay.ReplayExplainerSheet(
            onTurnOn = {
                replayExplainer = false
                onChange { it.copy(cameraReplays = true, cameraReplaysExplained = true, replayHintDismissed = true) }
            },
            onDismiss = { replayExplainer = false },
        )
    }
    DataSheets(dataCtrl)
}

@Composable
private fun Header(res: Int) {
    val margin = screenMargin()
    SectionHeader(stringResource(res), Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp))
}

@Composable
private fun Note(title: Int, body: Int) {
    val margin = screenMargin()
    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 14.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), style = Kt.type.titleS, color = Kt.colors.ink)
        Text(stringResource(body), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
    }
}

/** The sheets of Settings → Sound & voice. */
enum class SoundSheet { VOLUME, MORE, SPEED, BREATH }

/** The Feedback header's place in the settings list (Sound & voice's "Haptics" link scrolls to it). */
private const val FEEDBACK_ITEM = 5

/** Plays a cue at a volume for the cue volume sheet, and holds the sounds loaded while the sheet is open. */
interface CueSampler {
    fun hold()

    fun release()

    /** The go sound at [percent] of the media volume. */
    fun play(percent: Int)
}

/**
 * Settings → Sound & voice (critique R11): Sounds, Voice, Voice detail and Cue volume, with the rarer
 * options (silent mode, the phone's voice) under More. Haptics stay in Feedback. With Sounds and Voice
 * both off nothing is heard: Voice detail and Cue volume are disabled, and a line says how cues come now.
 */
@Composable
private fun SoundGroup(
    settings: AppSettings,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onSheet: (SoundSheet) -> Unit,
    onHaptics: () -> Unit,
) {
    val audible = settings.cueSounds || settings.voiceCues
    RowGroup(Modifier.padding(horizontal = screenMargin())) {
        KtRow(
            stringResource(R.string.settings_sounds), subtitle = stringResource(R.string.settings_sounds_sub),
            checked = settings.cueSounds, onCheckedChange = { v -> onChange { it.copy(cueSounds = v) } },
        )
        RowDivider()
        KtRow(
            stringResource(R.string.settings_voice), subtitle = stringResource(R.string.settings_voice_sub),
            checked = settings.voiceCues, onCheckedChange = { v -> onChange { it.copy(voiceCues = v) } },
        )
        if (!audible) SilentNote(hapticsOn = settings.haptics != HapticsLevel.OFF, onHaptics = onHaptics)
        RowDivider()
        ChoiceRow(
            stringResource(R.string.settings_voice_detail), stringResource(R.string.settings_voice_detail_sub),
            listOf(
                VoiceDetail.MINIMAL to stringResource(R.string.voice_detail_minimal),
                VoiceDetail.STANDARD to stringResource(R.string.voice_detail_standard),
                VoiceDetail.GUIDED to stringResource(R.string.voice_detail_guided),
            ),
            settings.voiceDetail,
            enabled = audible,
        ) { v -> onChange { it.copy(voiceDetail = v, voiceDetailPicked = true) } }
        RowDivider()
        // Guided mode G-A: how a set ends, and the breath sound (critique R13).
        ChoiceRow(
            stringResource(R.string.settings_set_advance), stringResource(R.string.settings_set_advance_sub),
            listOf(
                SetAdvance.AUTO to stringResource(R.string.set_advance_auto),
                SetAdvance.ASK to stringResource(R.string.set_advance_ask),
                SetAdvance.MANUAL to stringResource(R.string.set_advance_manual),
            ),
            settings.setAdvance,
        ) { v -> onChange { it.copy(setAdvance = v) } }
        RowDivider()
        KtRow(
            stringResource(R.string.settings_breath), subtitle = stringResource(R.string.settings_breath_sub),
            value = breathStyleLabel(settings.breathStyle), chevron = true,
            enabled = settings.cueSounds,
            onClick = { onSheet(SoundSheet.BREATH) },
        )
        RowDivider()
        KtRow(
            stringResource(R.string.settings_cue_volume), subtitle = stringResource(R.string.settings_cue_volume_sub),
            value = percentLabel(settings.cueVolume), chevron = true,
            enabled = audible,
            onClick = { onSheet(SoundSheet.VOLUME) },
        )
        RowDivider()
        KtRow(
            stringResource(R.string.settings_sound_more), subtitle = stringResource(R.string.settings_sound_more_sub),
            chevron = true, onClick = { onSheet(SoundSheet.MORE) },
        )
    }
}

/** Sounds and Voice off: "Cues are haptic and on screen only." and a link to Haptics (or "on screen only"). */
@Composable
private fun SilentNote(hapticsOn: Boolean, onHaptics: () -> Unit) {
    val c = Kt.colors
    val text: @Composable (Modifier) -> Unit = { m ->
        Text(
            stringResource(if (hapticsOn) R.string.settings_cues_haptic_only else R.string.settings_cues_screen_only),
            m, style = Kt.type.bodyS, color = c.ink,
        )
    }
    val link: @Composable (Modifier) -> Unit = { m ->
        Text(
            stringResource(R.string.settings_cues_haptics_link) + "\u00A0\u2192",
            m
                .clip(KtShape.control)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onHaptics)
                .heightIn(min = 48.dp)
                .wrapContentHeight(Alignment.CenterVertically)
                .padding(horizontal = 8.dp),
            style = Kt.type.label, color = c.ink,
        )
    }
    val pad = Modifier.fillMaxWidth().padding(start = screenMargin(), end = screenMargin(), bottom = 12.dp)
    if (largeText()) {
        // Big text: the link goes under the sentence, as the player's voice notice does (UI critique #15).
        Column(pad) {
            text(Modifier)
            if (hapticsOn) link(Modifier.offset(x = (-8).dp))
        }
    } else {
        Row(pad, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            text(Modifier.weight(1f))
            if (hapticsOn) link(Modifier)
        }
    }
}

/** `80%`, in the app's language (Hindi keeps Western digits, as the rest of the app does). */
fun percentLabel(v: Int): String = "%d%%".format(Locale.ROOT, v)

@Composable
private fun CueVolumeSheet(value: Int, sampler: CueSampler?, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableIntStateOf(value) }
    // The sounds stay loaded while the sheet is open, so the sample plays at once.
    androidx.compose.runtime.DisposableEffect(sampler) {
        sampler?.hold()
        onDispose { sampler?.release() }
    }
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.settings_cue_volume), stringResource(R.string.settings_cue_volume_sheet_sub))
        TickRuler(
            value = v, range = 0..100, step = 10, isMajor = { it % 50 == 0 },
            onValueChange = { v = it },
            readout = percentLabel(v),
            description = stringResource(R.string.settings_cue_volume),
            tickLabel = { percentLabel(it) },
            stepUnit = "%",
        )
        Spacer(Modifier.height(12.dp))
        // Set it by ear: the go sound at this level, through the media volume (nothing during a call).
        // A quiet text button with a speaker, so Done below reads as the way out (sound critique M1).
        KtButton(
            stringResource(R.string.settings_cue_sample), { sampler?.play(v) }, Modifier.fillMaxWidth(),
            style = KtButtonStyle.Ghost, icon = KtIcons.Voice, enabled = v > 0,
        )
        Spacer(Modifier.height(8.dp))
        KtButton(stringResource(R.string.common_done), { onChange(v); onDismiss() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}

@Composable
private fun SoundMoreSheet(
    settings: AppSettings,
    onChange: ((AppSettings) -> AppSettings) -> Unit,
    onDismiss: () -> Unit,
    onSpeed: () -> Unit = {},
    status: VoiceStatus? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.settings_sound_more), null)
        KtRow(
            stringResource(R.string.settings_quiet_silent), subtitle = stringResource(R.string.settings_quiet_silent_sub),
            checked = settings.quietOnSilent, onCheckedChange = { v -> onChange { it.copy(quietOnSilent = v) } },
            horizontalPadding = 0.dp,
        )
        Hairline()
        KtRow(
            stringResource(R.string.settings_earphones), subtitle = stringResource(R.string.settings_earphones_sub),
            checked = settings.earphoneButtons, onCheckedChange = { v -> onChange { it.copy(earphoneButtons = v) } },
            horizontalPadding = 0.dp,
        )
        Hairline()
        SheetChoice(
            stringResource(R.string.settings_hands_free_mode), stringResource(R.string.settings_hands_free_mode_sub),
            listOf(
                app.klabs.kinetry.data.HANDS_FREE_FLOOR to stringResource(R.string.hands_free_floor),
                app.klabs.kinetry.data.HANDS_FREE_POCKET to stringResource(R.string.hands_free_pocket),
            ),
            settings.handsFreeMode ?: "",
        ) { v -> onChange { it.copy(handsFreeMode = v) } }
        Hairline()
        KtRow(
            stringResource(R.string.settings_hands_free_auto), subtitle = stringResource(R.string.settings_hands_free_auto_sub),
            checked = settings.handsFreeAutoOn, onCheckedChange = { v -> onChange { it.copy(handsFreeAutoOn = v) } },
            horizontalPadding = 0.dp,
        )
        Hairline()
        SheetChoice(
            stringResource(R.string.settings_tempo), stringResource(R.string.settings_tempo_sub),
            listOf(Tempo.NORMAL to stringResource(R.string.tempo_normal), Tempo.SLOW to stringResource(R.string.tempo_slow)),
            settings.tempo,
        ) { v -> onChange { it.copy(tempo = v) } }
        Hairline()
        KtRow(
            stringResource(R.string.settings_voice_speed), subtitle = stringResource(R.string.settings_voice_speed_sub),
            value = speedLabel(settings.voiceRate), chevron = true, horizontalPadding = 0.dp,
            enabled = settings.voiceCues, onClick = onSpeed,
        )
        Hairline()
        var missing by rememberSaveable { mutableStateOf(false) }
        // The phone's voice as the coach would use it (R20): own language, English instead, or none.
        val shown = status ?: rememberVoiceStatus(settings.voiceCues)
        KtRow(
            stringResource(R.string.settings_voice_status_title),
            subtitle = if (missing) stringResource(R.string.settings_tts_voice_none) else voiceStatusText(shown),
            chevron = !missing, horizontalPadding = 0.dp,
            onClick = { if (!openTtsSettings(context)) missing = true },
        )
        Text(
            stringResource(R.string.settings_voice_open_only), Modifier.padding(top = 4.dp),
            style = Kt.type.bodyS, color = Kt.colors.inkMuted,
        )
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.common_done), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}

/** `1×`, `0.85×`: the voice speed setting (70 to 130 % of the session's pace). */
fun speedLabel(percent: Int): String {
    val v = percent / 100.0
    val t = "%.2f".format(Locale.ROOT, v).trimEnd('0').trimEnd('.')
    return t + "\u00D7"
}

/** Settings → Sound & voice → More → Voice speed: a ruler from 0.7× to 1.3×, and a sample to hear it. */
@Composable
private fun VoiceSpeedSheet(value: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableIntStateOf(value) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    // The phone's voice while the sheet is open, to say one real yoga line at the chosen speed (UI critique #10).
    val speech = remember(locale) { app.klabs.kinetry.camera.AndroidSpeech(context, locale, manageFocus = true) }
    androidx.compose.runtime.DisposableEffect(speech) { onDispose { speech.shutdown() } }
    var ready by remember(speech) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(speech) {
        repeat(50) {
            if (speech.ready || speech.failed) {
                ready = speech.ready
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(200)
        }
    }
    val ownLines = remember(context, locale) { app.klabs.kinetry.ui.player.holdLines(context) }
    val ownPose = stringResource(R.string.settings_voice_sample_pose)
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.settings_voice_speed), stringResource(R.string.settings_voice_speed_sheet_sub))
        TickRuler(
            value = v, range = app.klabs.kinetry.core.cue.VoiceRules.MIN_RATE..app.klabs.kinetry.core.cue.VoiceRules.MAX_RATE,
            step = 5, isMajor = { it % 10 == 0 },
            onValueChange = { v = it },
            readout = speedLabel(v),
            description = stringResource(R.string.settings_voice_speed),
            tickLabel = { speedLabel(it) },
            stepLabels = stringResource(R.string.settings_voice_slower) to stringResource(R.string.settings_voice_faster),
            // 1× is the reference the subtitle names, and the ends show the range: always labelled.
            alwaysLabel = { it == 100 || it == app.klabs.kinetry.core.cue.VoiceRules.MIN_RATE || it == app.klabs.kinetry.core.cue.VoiceRules.MAX_RATE },
            spokenValue = stringResource(R.string.settings_voice_speed_state, speedLabel(v).removeSuffix("\u00D7")),
        )
        Spacer(Modifier.height(12.dp))
        // "Tree pose. Hold for 30 seconds." at the yoga rate of the voice that will speak it.
        KtButton(
            stringResource(R.string.settings_voice_sample),
            {
                val english = speech.usesEnglish
                val lines = if (english) app.klabs.kinetry.core.cue.HoldLines.English else ownLines
                val pose = if (english) "Tree pose" else ownPose
                speech.rate = app.klabs.kinetry.core.cue.VoiceRules.yogaRate(speech.spokenLocale.language, v)
                speech.stop()
                speech.speakNow(lines.pose(pose) + " " + lines.holdFor(30))
            },
            Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, icon = KtIcons.Voice, enabled = ready,
        )
        Spacer(Modifier.height(8.dp))
        KtButton(stringResource(R.string.common_done), { onChange(v); onDismiss() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}

/** What the phone's voice can do for the app's language: [mode] once known (null while checking). */
data class VoiceStatus(val mode: app.klabs.kinetry.core.cue.VoiceMode?, val language: String)

@Composable
private fun voiceStatusText(s: VoiceStatus): String = when (s.mode) {
    null -> stringResource(R.string.settings_voice_status_checking)
    app.klabs.kinetry.core.cue.VoiceMode.OWN -> stringResource(R.string.settings_voice_status_own, s.language)
    app.klabs.kinetry.core.cue.VoiceMode.ENGLISH -> stringResource(R.string.coach_voice_english)
    app.klabs.kinetry.core.cue.VoiceMode.TONES -> stringResource(R.string.settings_voice_status_none)
}

/** Starts the phone's speech engine while the sheet is open, to say which step of the voice chain it is on. */
@Composable
private fun rememberVoiceStatus(voiceOn: Boolean): VoiceStatus {
    val context = androidx.compose.ui.platform.LocalContext.current
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val language = locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    val speech = remember(locale, voiceOn) { if (voiceOn) app.klabs.kinetry.camera.AndroidSpeech(context, locale, manageFocus = false) else null }
    androidx.compose.runtime.DisposableEffect(speech) { onDispose { speech?.shutdown() } }
    var mode by remember(speech) { mutableStateOf<app.klabs.kinetry.core.cue.VoiceMode?>(null) }
    androidx.compose.runtime.LaunchedEffect(speech) {
        val sp = speech ?: return@LaunchedEffect
        repeat(50) {
            if (sp.ready || sp.failed) {
                mode = sp.mode
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(200)
        }
        mode = app.klabs.kinetry.core.cue.VoiceMode.TONES
    }
    return VoiceStatus(mode, language)
}

@Composable
private fun RestSheet(value: Int, onChange: (Int) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableIntStateOf(value) }
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.settings_rest), stringResource(R.string.settings_rest_sheet_sub))
        TickRuler(
            value = v, range = 30..300, step = 15, isMajor = { it % 60 == 0 },
            onValueChange = { v = it },
            readout = restLabel(v),
            description = stringResource(R.string.settings_rest),
            tickLabel = { restLabel(it) },
            stepUnit = "\u00A0" + stringResource(R.string.unit_seconds),
        )
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.common_done), { onChange(v); onDismiss() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}

/**
 * Licences: one row per component (name, version, licence, where it comes from). Every row opens its
 * notice and full licence text, bundled in the app, so they read offline. [onRead] takes an index
 * into [Licences.all].
 */
@Composable
fun LicencesScreen(onBack: () -> Unit, onRead: (Int) -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Headline(stringResource(R.string.licences_title), Modifier.padding(horizontal = margin)) }
            item {
                Text(
                    stringResource(R.string.licences_intro), style = Kt.type.bodyS, color = c.inkMuted,
                    modifier = Modifier.padding(start = margin, end = margin, top = 6.dp),
                )
            }
            item { Header(R.string.licences_fonts) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Licences.fonts.forEachIndexed { i, f ->
                        if (i > 0) RowDivider()
                        LicenceRow(f, onClick = { onRead(i) })
                    }
                }
            }
            item { Header(R.string.licences_software) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Licences.software.forEachIndexed { i, comp ->
                        if (i > 0) RowDivider()
                        LicenceRow(comp, onClick = { onRead(Licences.fonts.size + i) })
                    }
                }
            }
            item { Header(R.string.licences_data) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Licences.data.forEachIndexed { i, comp ->
                        if (i > 0) RowDivider()
                        LicenceRow(comp, onClick = { onRead(Licences.fonts.size + Licences.software.size + i) })
                    }
                }
            }
            item { Header(R.string.licences_sounds) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Licences.sounds.forEachIndexed { i, comp ->
                        if (i > 0) RowDivider()
                        LicenceRow(comp, onClick = { onRead(Licences.fonts.size + Licences.software.size + Licences.data.size + i) })
                    }
                }
            }
            item { Header(R.string.licences_3d) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Licences.models3d.forEachIndexed { i, comp ->
                        if (i > 0) RowDivider()
                        LicenceRow(comp, onClick = { onRead(Licences.fonts.size + Licences.software.size + Licences.data.size + Licences.sounds.size + i) })
                    }
                }
            }
            item {
                Column(Modifier.padding(start = margin, end = margin, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.licences_apache_note), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
        }
    }
}

@Composable
private fun LicenceRow(comp: Licences.Component, onClick: (() -> Unit)?) {
    val c = Kt.colors
    val margin = screenMargin()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = margin, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(comp.name, style = Kt.type.titleS, color = c.ink)
            AnnotationText(listOfNotNull(comp.version, comp.licence.label).joinToString(ANNOTATION_SEP))
            Text(comp.source, style = Kt.type.bodyS, color = c.inkMuted)
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = c.inkMuted)
    }
}

/** A licence text, wrapped to the screen, in the mono face with no tracking. */
@Composable
fun LicenceReaderScreen(
    title: String,
    text: String,
    onBack: () -> Unit,
    licence: String = stringResource(R.string.licences_ofl),
    /** The component's copyright notice and facts, shown above the licence text. */
    notice: String? = null,
    facts: List<Pair<String, String>> = emptyList(),
) {
    val c = Kt.colors
    val margin = screenMargin()
    // Plain-text licences use rows of dashes as rules; draw them as hairlines rather than wrapped dashes.
    val paragraphs = remember(text) {
        text.trim()
            .replace(Regex("(?m)^\\s*[-=_*]{5,}\\s*$"), "\n\n$RULE\n\n")
            .split(Regex("\\n\\s*\\n"))
            .map { it.replace(Regex("\\s*\\n\\s*"), " ").trim() }
            .filter { it.isNotEmpty() }
            .fold(mutableListOf<String>()) { acc, p -> if (!(p == RULE && acc.lastOrNull() == RULE)) acc += p; acc }
    }
    // At large text the licence name would wrap against the back arrow; the body names it anyway.
    val bar = if (largeText()) null else licence
    KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = bar) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Headline(title) }
            if (facts.isNotEmpty() || notice != null) {
                item {
                    Column(
                        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        facts.forEach { (k, v) ->
                            Column(Modifier.semantics(mergeDescendants = true) {}) {
                                AnnotationText(k)
                                Text(v, style = Kt.type.bodyS, color = c.ink)
                            }
                        }
                        if (notice != null) Text(notice, style = Kt.type.body, color = c.ink)
                    }
                }
            }
            items(paragraphs) { p ->
                when {
                    p == RULE -> Hairline(Modifier.padding(vertical = 4.dp))
                    // Short all-caps lines are the licence's own section titles.
                    p.length < 80 && p == p.uppercase() || p.startsWith("SIL OPEN FONT LICENSE") ->
                        Text(p, style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() })
                    else -> Text(p, style = Kt.type.bodyS.copy(lineHeight = 20.sp), color = c.ink, softWrap = true)
                }
            }
        }
    }
}

private const val RULE = "\u2014rule\u2014"

/** An app of ours on Play. */
data class OtherApp(val packageId: String, val name: String, val blurb: Int, val mark: (Color, Color) -> (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit))

private val quiltMark: (Color, Color) -> (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) = { ink, fill ->
    {
        val s = size.minDimension
        val h = s / 2
        // Four half-square triangles.
        for (r in 0..1) for (col in 0..1) {
            val x = col * h
            val y = r * h
            val p = Path().apply {
                if ((r + col) % 2 == 0) { moveTo(x, y); lineTo(x + h, y); lineTo(x, y + h) } else { moveTo(x + h, y); lineTo(x + h, y + h); lineTo(x, y + h) }
                close()
            }
            drawPath(p, fill)
        }
        drawRect(ink, size = Size(s, s), style = Stroke(1.5.dp.toPx()))
        drawLine(ink, Offset(h, 0f), Offset(h, s), strokeWidth = 1.dp.toPx())
        drawLine(ink, Offset(0f, h), Offset(s, h), strokeWidth = 1.dp.toPx())
    }
}

private val lumberMark: (Color, Color) -> (androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) = { ink, fill ->
    {
        val s = size.minDimension
        val top = s * 0.3f
        val bottom = s * 0.7f
        drawRect(fill, Offset(0f, top), Size(s, bottom - top))
        drawRect(ink, Offset(0f, top), Size(s, bottom - top), style = Stroke(1.5.dp.toPx()))
        // Ruler ticks along the board.
        var x = s / 8
        var i = 1
        while (x < s) {
            val h = if (i % 4 == 0) (bottom - top) * 0.5f else (bottom - top) * 0.25f
            drawLine(ink, Offset(x, top), Offset(x, top + h), strokeWidth = 1.dp.toPx())
            x += s / 8; i++
        }
    }
}

val OtherApps = listOf(
    OtherApp("in.klabs.quilttally", "Quilt Tally", R.string.more_apps_quilt, quiltMark),
    OtherApp("in.klabs.lumbertally", "Lumber Tally", R.string.more_apps_lumber, lumberMark),
)

@Composable
fun MoreAppsScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Headline(stringResource(R.string.more_apps_title)) }
            item { Text(stringResource(R.string.more_apps_intro), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(bottom = 8.dp)) }
            items(OtherApps, key = { it.packageId }) { app ->
                KtCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(56.dp).clip(KtShape.plate).background(c.surfaceSunk).padding(10.dp)) {
                            Canvas(Modifier.fillMaxSize(), onDraw = app.mark(c.ink, c.inkMuted.copy(alpha = 0.35f)))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(app.name, style = Kt.type.title, color = c.ink)
                            Text(stringResource(app.blurb), style = Kt.type.bodyS, color = c.inkMuted)
                            AnnotationText(stringResource(R.string.more_apps_offline))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    KtButton(
                        stringResource(R.string.more_apps_open),
                        { onOpen(app.packageId) },
                        Modifier.fillMaxWidth(),
                        style = KtButtonStyle.Outlined,
                        icon = KtIcons.OpenOut,
                    )
                }
            }
        }
    }
}

/**
 * Settings → Camera coach → Processing: Automatic (times the graphics chip once on this phone and keeps
 * the faster), the phone's CPU, or the graphics chip (GPU, back to the CPU if it can't run). Picking one
 * forgets Automatic's result, so going back to Automatic times the phone again.
 */
@Composable
private fun ProcessingRow(settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit) {
    val auto = stringResource(R.string.settings_processing_auto)
    val cpu = stringResource(R.string.settings_processing_cpu)
    val gpu = stringResource(R.string.settings_processing_gpu)
    val chosen = if (settings.cameraProcessing == app.klabs.kinetry.camera.ProcessingChoice.AUTO) {
        app.klabs.kinetry.camera.ProcessorMemory.decode(settings.cameraAutoProcessor, remember { app.klabs.kinetry.camera.ProcessorMemory.deviceKey() })
    } else {
        null
    }
    val base = stringResource(R.string.settings_processing_sub)
    val subtitle = chosen?.let {
        base + " " + stringResource(R.string.settings_processing_now, if (it == app.klabs.kinetry.camera.Processor.GPU) gpu else cpu)
    } ?: base
    ChoiceRow(
        stringResource(R.string.settings_processing), subtitle,
        listOf(
            app.klabs.kinetry.camera.ProcessingChoice.AUTO to auto,
            app.klabs.kinetry.camera.ProcessingChoice.CPU to cpu,
            app.klabs.kinetry.camera.ProcessingChoice.GPU to gpu,
        ),
        settings.cameraProcessing,
    ) { v -> onChange { it.copy(cameraProcessing = v, cameraAutoProcessor = null) } }
}

/** Opens the text-to-speech settings screen; false when the phone has none (or it won't open). */
fun openTtsSettings(context: android.content.Context): Boolean = runCatching {
    context.startActivity(
        android.content.Intent(TTS_SETTINGS_ACTION).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}.isSuccess

/** The system's text-to-speech settings screen (not in the public SDK constants). */
const val TTS_SETTINGS_ACTION = "com.android.settings.TTS_SETTINGS"

/**
 * Whether the rest countdown can show as a notification. The app can't turn it on itself: when it's off
 * the row says so and opens the system's notification settings for Kinetry. Read again on every return.
 */
@Composable
private fun RestNotificationsRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    fun allowed() = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
    var on by remember { mutableStateOf(allowed()) }
    androidx.compose.runtime.LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) { on = allowed() }
    }
    val openSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    KtRow(
        stringResource(R.string.settings_notifications),
        subtitle = if (on) null else stringResource(R.string.settings_notifications_off),
        value = if (on) stringResource(R.string.settings_notifications_on) else null,
        chevron = !on,
        onClick = if (on) null else openSettings,
    )
}

/** A choice inside a sheet (no side margin: the sheet has its own). */
@Composable
private fun <T> SheetChoice(title: String, subtitle: String?, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = Kt.type.titleS, color = Kt.colors.ink)
        if (subtitle != null) Text(subtitle, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        KtSegmented(options, selected, onSelect)
    }
}

/** The breath guide's name as Settings shows it. */
@Composable
fun breathStyleLabel(style: BreathStyle): String = stringResource(
    when (style) {
        BreathStyle.AUTO -> R.string.breath_auto
        BreathStyle.REAL -> R.string.breath_real
        BreathStyle.AIR -> R.string.breath_air
        BreathStyle.AIR_TONE -> R.string.breath_air_tone
        BreathStyle.BELL -> R.string.breath_bell
        BreathStyle.OFF -> R.string.breath_off
    },
)

/**
 * Settings → Sound & voice → Breath guide (critique R11–R13; real-breath critique B4): the sound (Auto, Real breath,
 * Air, Air + tone, Bell, Off), Real breath's voice (only once a second voice ships: item 12), the pace (4 · 6, 4 · 4, 5 · 5 or your own, 3–8 s in, 3–10 s out, a cycle of 16 s at most). No names for
 * the presets and nothing about what a pace does: only "follow your own breath" if it doesn't suit you. Then
 * "Guide the first six breaths only" (off) and "Breath on reps" (off: the tempo count's exhale on each lift, item 13).
 */
@Composable
private fun BreathSheet(settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit, onDismiss: () -> Unit) {
    val c = Kt.colors
    var style by remember { mutableStateOf(settings.breathStyle) }
    var pace by remember { mutableStateOf(BreathPace.decode(settings.breathPace)) }
    var custom by remember { mutableStateOf(pace !in BreathPace.PRESETS) }
    var voice by remember { mutableStateOf(settings.breathVoice) }
    var firstMinute by remember { mutableStateOf(settings.breathFirstMinute) }
    var repBreath by remember { mutableStateOf(settings.repBreath) }
    KtSheet(onDismiss) {
        val scroll = rememberScrollState()
        // A custom pace opens at its steppers (at big text they sit below the styles).
        LaunchedEffect(Unit) {
            if (custom) {
                val max = androidx.compose.runtime.snapshotFlow { scroll.maxValue }.first { it in 1 until Int.MAX_VALUE }
                scroll.scrollTo(max)
            }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
            SheetTitle(stringResource(R.string.settings_breath), stringResource(R.string.settings_breath_sub))
            for (option in BreathStyle.entries) {
                val sub = when (option) {
                    BreathStyle.AUTO -> R.string.breath_auto_sub
                    BreathStyle.REAL -> R.string.breath_real_sub
                    BreathStyle.AIR -> R.string.breath_air_sub
                    BreathStyle.AIR_TONE -> R.string.breath_air_tone_sub
                    BreathStyle.BELL -> R.string.breath_bell_sub
                    BreathStyle.OFF -> R.string.breath_off_sub
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(selected = style == option, role = androidx.compose.ui.semantics.Role.RadioButton) { style = option }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    androidx.compose.material3.RadioButton(selected = style == option, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(breathStyleLabel(option), style = Kt.type.titleS, color = c.ink)
                        Text(stringResource(sub), style = Kt.type.bodyS, color = c.inkMuted)
                    }
                }
            }
            Hairline()
            val customKey = BreathPace(0, 0)
            SheetChoice(
                stringResource(R.string.settings_breath_pace), null,
                BreathPace.PRESETS.map { it to it.label() } + (customKey to stringResource(R.string.breath_pace_custom)),
                if (custom) customKey else pace,
            ) { v -> if (v == customKey) custom = true else { custom = false; pace = v } }
            if (custom) {
                val secs = { ms: Long -> BreathPace(ms, ms).label().substringBefore(" ") }
                Text(stringResource(R.string.breath_pace_in), style = Kt.type.label, color = c.inkMuted)
                PillStepper(
                    value = (pace.inMs / BreathPace.STEP_MS).toInt(),
                    onChange = { pace = BreathPace.of(it * BreathPace.STEP_MS, pace.outMs) },
                    range = (BreathPace.MIN_IN_MS / BreathPace.STEP_MS).toInt()..(BreathPace.MAX_IN_MS / BreathPace.STEP_MS).toInt(),
                    spoken = stringResource(R.string.breath_pace_spoken, secs(pace.inMs)),
                    name = stringResource(R.string.breath_pace_in),
                    shown = stringResource(R.string.breath_pace_secs, secs(pace.inMs)),
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.breath_pace_out), style = Kt.type.label, color = c.inkMuted)
                PillStepper(
                    value = (pace.outMs / BreathPace.STEP_MS).toInt(),
                    onChange = { pace = BreathPace.of(pace.inMs, it * BreathPace.STEP_MS) },
                    range = (BreathPace.MIN_OUT_MS / BreathPace.STEP_MS).toInt()..((BreathPace.MAX_CYCLE_MS - pace.inMs).coerceAtMost(BreathPace.MAX_OUT_MS) / BreathPace.STEP_MS).toInt(),
                    spoken = stringResource(R.string.breath_pace_spoken, secs(pace.outMs)),
                    name = stringResource(R.string.breath_pace_out),
                    shown = stringResource(R.string.breath_pace_secs, secs(pace.outMs)),
                )
            }
            Spacer(Modifier.height(8.dp))
            // Always shown, on every pace (critique §17).
            Text(stringResource(R.string.breath_pace_note), style = Kt.type.bodyS, color = c.inkMuted)
            // Real breath's voice: only when more than one ships (v1 ships Deeper only; never Male/Female).
            val voices = app.klabs.kinetry.core.cue.BreathPins.TAKES.map { it.voice }.distinct()
            if (voices.size > 1 && (style == BreathStyle.REAL || (style == BreathStyle.AUTO && BreathStyle.AUTO_IS_REAL))) {
                Hairline()
                SheetChoice(
                    stringResource(R.string.breath_voice), null,
                    voices.map { v ->
                        v to stringResource(if (v == app.klabs.kinetry.core.cue.BreathVoice.LIGHTER) R.string.breath_voice_lighter else R.string.breath_voice_deeper)
                    },
                    voice,
                ) { voice = it }
            }
            Hairline()
            KtRow(
                stringResource(R.string.breath_first_minute), subtitle = stringResource(R.string.breath_first_minute_sub),
                checked = firstMinute, onCheckedChange = { firstMinute = it }, horizontalPadding = 0.dp,
                enabled = style.isBed,
            )
            Hairline()
            KtRow(
                stringResource(R.string.rep_breath), subtitle = stringResource(R.string.rep_breath_sub),
                checked = repBreath, onCheckedChange = { repBreath = it }, horizontalPadding = 0.dp,
            )
        }
        Spacer(Modifier.height(16.dp))
        KtButton(
            stringResource(R.string.common_done),
            {
                onChange {
                    it.copy(
                        breathStyle = style, breathPace = pace.encode(), breathVoice = voice,
                        breathFirstMinute = firstMinute, repBreath = repBreath,
                    )
                }
                onDismiss()
            },
            Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true,
        )
    }
}
