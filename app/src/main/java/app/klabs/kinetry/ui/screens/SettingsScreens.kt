package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.data.HapticsLevel
import app.klabs.kinetry.data.ThemeChoice
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtIcons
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

/** `1:30` for a rest time. */
fun restLabel(sec: Int): String = "%d:%02d".format(Locale.ROOT, sec / 60, sec % 60)

/** `2.5 kg`, `1.25 kg`, `5 lb`. */
fun plateLabel(v: Double, unit: WeightUnit): String {
    val n = if (v % 1.0 == 0.0) "%.0f".format(Locale.ROOT, v) else v.toString().trimEnd('0')
    return "$n ${unit.symbol}"
}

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
private fun <T> ChoiceRow(title: String, subtitle: String?, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val margin = screenMargin()
    Column(Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = Kt.type.titleS, color = Kt.colors.ink)
        if (subtitle != null) Text(subtitle, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        KtSegmented(options, selected, onSelect)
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
) {
    val margin = screenMargin()
    var restSheet by rememberSaveable { mutableStateOf(restSheetOpen) }
    val later = stringResource(R.string.settings_data_later)
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Headline(stringResource(R.string.settings_title), Modifier.padding(start = margin, end = margin, bottom = 8.dp)) }
            item { Header(R.string.settings_training) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    ChoiceRow(
                        stringResource(R.string.settings_units), null,
                        listOf(WeightUnit.KG to stringResource(R.string.unit_kg), WeightUnit.LB to stringResource(R.string.unit_lb)),
                        settings.unit,
                    ) { u -> onChange { withUnit(it, u) } }
                    RowDivider()
                    ChoiceRow(
                        stringResource(R.string.settings_plate), stringResource(R.string.settings_plate_sub),
                        plateOptions(settings.unit).map { it to plateLabel(it, settings.unit) },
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
                        stringResource(R.string.settings_voice), subtitle = stringResource(R.string.settings_voice_sub),
                        checked = settings.voiceCues, onCheckedChange = { v -> onChange { it.copy(voiceCues = v) } },
                        leading = { Icon(KtIcons.Voice, null, tint = Kt.colors.ink) },
                    )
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
                        leading = { Icon(KtIcons.CameraFlip, null, tint = Kt.colors.ink) },
                    )
                    RowDivider()
                    KtRow(
                        stringResource(R.string.settings_keep_on), subtitle = stringResource(R.string.settings_keep_on_sub),
                        checked = settings.cameraKeepOn, onCheckedChange = { v -> onChange { it.copy(cameraKeepOn = v) } },
                    )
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
                }
            }
            item { Header(R.string.settings_data) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.settings_export), subtitle = later, enabled = false, onClick = {})
                    RowDivider()
                    KtRow(stringResource(R.string.settings_import), subtitle = later, enabled = false, onClick = {})
                    RowDivider()
                    KtRow(stringResource(R.string.settings_delete), subtitle = later, enabled = false, onClick = {})
                }
            }
            item { Header(R.string.settings_about) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.settings_version), value = versionName)
                    RowDivider()
                    Note(R.string.settings_privacy_title, R.string.privacy_line)
                    RowDivider()
                    Note(R.string.settings_safety_title, R.string.safety_note)
                    RowDivider()
                    KtRow(stringResource(R.string.licences_title), subtitle = stringResource(R.string.settings_licences_sub), chevron = true, onClick = onLicences)
                    RowDivider()
                    KtRow(stringResource(R.string.more_apps_title), subtitle = stringResource(R.string.settings_more_apps_sub), chevron = true, onClick = onMoreApps)
                }
            }
        }
    }
    if (restSheet) RestSheet(settings.defaultRestSec, { v -> onChange { it.copy(defaultRestSec = v) } }, { restSheet = false })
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
        )
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.common_done), { onChange(v); onDismiss() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}

/** Progress in M1: the empty state only; charts arrive with the workout log. */
@Composable
fun ProgressScreen(onStartSession: () -> Unit) {
    val margin = screenMargin()
    KtScreen(navBarInset = false) {
        Column(Modifier.fillMaxSize().padding(horizontal = margin)) {
            Headline(stringResource(R.string.progress_title), Modifier.padding(top = 12.dp, bottom = 8.dp))
            Text(stringResource(R.string.progress_intro), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
            Spacer(Modifier.weight(0.6f))
            EmptyState(Vignettes.rest, stringResource(R.string.progress_empty), action = stringResource(R.string.progress_start), onAction = onStartSession)
            Spacer(Modifier.weight(1f))
        }
    }
}

/** Licences: THIRD_PARTY_LICENSES.md rendered simply, then each font's OFL text. */
@Composable
fun LicencesScreen(thirdParty: String, fonts: List<Pair<String, String>>, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    val blocks = remember(thirdParty) { MarkdownLite.parse(thirdParty) }
    var open by rememberSaveable { mutableIntStateOf(-1) }
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Headline(stringResource(R.string.licences_title)) }
            item { Text(stringResource(R.string.licences_intro), style = Kt.type.bodyS, color = c.inkMuted) }
            item { SectionHeader(stringResource(R.string.licences_fonts), Modifier.padding(top = 12.dp)) }
            items(fonts.size) { i ->
                val (name, text) = fonts[i]
                KtCard(onClick = { open = if (open == i) -1 else i }) {
                    Text(name, style = Kt.type.titleS, color = c.ink)
                    AnnotationText(stringResource(R.string.licences_ofl))
                    if (open == i) {
                        Spacer(Modifier.height(10.dp))
                        Text(text.trim(), style = Kt.type.annotation.copy(letterSpacing = 0.sp), color = c.ink)
                    }
                }
            }
            item { SectionHeader(stringResource(R.string.licences_software), Modifier.padding(top = 12.dp)) }
            items(blocks.size) { i ->
                val b = blocks[i]
                when (b) {
                    is MarkdownLite.Block.Heading -> Text(
                        b.text, style = if (b.level <= 1) Kt.type.title else Kt.type.titleS, color = c.ink,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                    is MarkdownLite.Block.Code -> Box(
                        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surfaceSunk)
                            .horizontalScroll(rememberScrollState()).padding(12.dp),
                    ) { Text(b.text, style = Kt.type.annotation.copy(letterSpacing = 0.sp), color = c.ink, softWrap = false) }
                    is MarkdownLite.Block.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("·", style = Kt.type.bodyS, color = c.inkMuted)
                        Text(b.text, style = Kt.type.bodyS, color = c.ink)
                    }
                    is MarkdownLite.Block.Paragraph -> Text(b.text, style = Kt.type.bodyS, color = c.ink)
                }
            }
        }
    }
}

/** Just enough Markdown for the licences file: headings, paragraphs, bullets, code blocks, tables as text. */
object MarkdownLite {
    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        data class Bullet(val text: String) : Block
        data class Code(val text: String) : Block
    }

    private val link = Regex("\\[([^\\]]+)]\\(([^)]+)\\)")

    private fun inline(s: String): String = s.replace(link) { "${it.groupValues[1]} (${it.groupValues[2]})" }
        .replace("**", "").replace("`", "")

    fun parse(md: String): List<Block> {
        val out = mutableListOf<Block>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out += Block.Paragraph(inline(para.toString().trim()))
            para.clear()
        }
        val lines = md.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            when {
                line.trimStart().startsWith("```") -> {
                    flush()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                        code.appendLine(lines[i]); i++
                    }
                    out += Block.Code(code.toString().trimEnd())
                }
                line.startsWith("#") -> {
                    flush()
                    val level = line.takeWhile { it == '#' }.length
                    out += Block.Heading(level, inline(line.drop(level).trim()))
                }
                line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                    flush()
                    out += Block.Bullet(inline(line.trimStart().drop(2)))
                }
                line.trimStart().startsWith("|") -> {
                    flush()
                    if (!line.contains("---")) out += Block.Paragraph(inline(line.trim().trim('|').split('|').joinToString(" · ") { it.trim() }))
                }
                line.isBlank() -> flush()
                else -> para.append(line.trim()).append(' ')
            }
            i++
        }
        flush()
        return out
    }
}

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

/** A sheet for features that land in a later build, so the entry points exist now. */
@Composable
fun ComingSoonSheet(title: String, body: String, chip: String? = null, onDismiss: () -> Unit) {
    val c = Kt.colors
    KtSheet(onDismiss) {
        SheetTitle(title)
        Text(body, style = Kt.type.body, color = c.ink)
        if (chip != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.clip(KtShape.control).background(if (c.isDark) c.bg else c.surfaceSunk).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(KtIcons.Camera, null, tint = c.ink, modifier = Modifier.size(18.dp))
                AnnotationText(chip, color = c.ink)
            }
        }
        Spacer(Modifier.height(20.dp))
        KtButton(stringResource(R.string.common_got_it), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true)
    }
}
