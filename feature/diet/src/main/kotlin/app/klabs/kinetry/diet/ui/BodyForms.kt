@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.FittedFigure
import app.klabs.kinetry.core.glyph.GlyphAnimation
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.LengthUnit
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.WeightRuler
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import kotlin.math.roundToInt

/** The three tape sites (BN §2.1). */
enum class TapeSite { WAIST, NECK, HIP }

/** The standing figure the tape is drawn on: mountain pose, front view, arms a little away from the body. */
private val standing: GlyphAnimation by lazy { Archetypes.byId("mountain")!!.animation() }

/**
 * The measuring guide (§2.8 item 3): the app's own pose glyph standing front-on, with a hairline tape around the
 * site being measured (its front half solid, the back half dashed). No pictures. Decorative: the site's words say it.
 */
@Composable
fun TapeFigure(site: TapeSite?, modifier: Modifier = Modifier) {
    val ink = Kt.colors.ink
    val muted = Kt.colors.inkMuted
    val draw: (DrawScope.(FittedFigure) -> Unit)? = site?.let { s -> { f -> drawTape(f, s, ink, muted) } }
    PoseGlyph(standing, modifier, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 10.dp, overlay = draw)
}

private fun DrawScope.drawTape(f: FittedFigure, site: TapeSite, ink: androidx.compose.ui.graphics.Color, muted: androidx.compose.ui.graphics.Color) {
    fun p(g: GlyphPoint) = f[g].let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val head = p(GlyphPoint.HEAD)
    val neck = p(GlyphPoint.NECK)
    val sh = (p(GlyphPoint.L_SHOULDER) + p(GlyphPoint.R_SHOULDER)) / 2f
    val hipL = p(GlyphPoint.L_HIP)
    val hipR = p(GlyphPoint.R_HIP)
    val hip = (hipL + hipR) / 2f
    val knee = (p(GlyphPoint.L_KNEE) + p(GlyphPoint.R_KNEE)) / 2f
    val r = f.headRadius.toFloat()
    val hipHalf = kotlin.math.abs(hipL.x - hipR.x) / 2f
    val minHalf = 12.dp.toPx()
    val (cx, cy, half) = when (site) {
        // Just below the larynx: between the chin and the base of the neck.
        TapeSite.NECK -> Triple(neck.x, head.y + r + (neck.y - head.y - r) * 0.45f, maxOf(r * 0.8f, minHalf))
        // Men at the navel, women at the narrowest point: about a third of the way up from the hips.
        TapeSite.WAIST -> Triple(hip.x + (sh.x - hip.x) * 0.32f, hip.y + (sh.y - hip.y) * 0.32f, maxOf(hipHalf * 1.2f, r * 1.25f, minHalf))
        // The widest point of the buttocks: a little below the hip joints.
        TapeSite.HIP -> Triple(hip.x, hip.y + (knee.y - hip.y) * 0.14f, maxOf(hipHalf * 1.5f, r * 1.45f, minHalf))
    }
    val h = half * 0.42f
    val oval = Rect(cx - half, cy - h, cx + half, cy + h)
    // Back half dashed (behind the body), front half solid.
    drawArc(muted, 180f, 180f, false, oval.topLeft, oval.size, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
    drawArc(ink, 0f, 180f, false, oval.topLeft, oval.size, style = Stroke(2.5.dp.toPx()))
    // A dashed leader from the tape to the tile's edge, toward the words beside it, with an end tick.
    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
    val edge = if (rtl) 4.dp.toPx() else size.width - 4.dp.toPx()
    val from = if (rtl) cx - half - 3.dp.toPx() else cx + half + 3.dp.toPx()
    drawLine(muted, Offset(from, cy + h * 0.6f), Offset(edge, cy + h * 0.6f), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
    drawLine(ink, Offset(edge, cy + h * 0.6f - 5.dp.toPx()), Offset(edge, cy + h * 0.6f + 5.dp.toPx()), strokeWidth = 1.5.dp.toPx())
    // Tick marks on the tape's front, like a measuring tape.
    for (i in 1..4) {
        val a = Math.toRadians((180.0 * i / 5))
        val x = cx + half * kotlin.math.cos(a).toFloat()
        val y = cy + h * kotlin.math.sin(a).toFloat()
        drawLine(ink, Offset(x, y), Offset(x, y - 3.dp.toPx()), strokeWidth = 1.dp.toPx())
    }
}

/**
 * A weigh-in (`body/weight`, §2.8 item 2): a ruler in 0.1 kg (0.2 lb) steps starting at the last weigh-in. With
 * Hide weight it is a number field that starts empty, never shows the previous value and never the saved one:
 * afterwards only "Saved". "Once or twice a week is plenty." No reminders.
 */
@Composable
fun WeighInScreen(
    ui: DietUi,
    onSave: (Double) -> Unit,
    onBack: () -> Unit,
    initiallySaved: Boolean = false,
    /** True when a value is more than 5% from the recent trend: ask "Save anyway?" first (D3 review #8). */
    isOutlier: (Double) -> Boolean = { false },
    /** Tests: the "Save anyway?" question already open. */
    initiallyAsking: Boolean = false,
) {
    val c = Kt.colors
    val margin = screenMargin()
    val scroll = rememberScrollState()
    val hidden = ui.settings.hideWeight
    val lb = ui.pounds
    val start = ui.weighIns.lastOrNull()?.kg ?: 65.0
    var kg by rememberSaveable { mutableStateOf(start) }
    var typed by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(initiallySaved) }
    var asking by rememberSaveable { mutableStateOf(initiallyAsking) }
    val typedKg = parseNumber(typed)?.let { if (lb) it * 0.45359237 else it }
    val typedOk = typedKg != null && typedKg in MIN_WEIGHT_KG..MAX_WEIGHT_KG
    fun save() {
        val v = if (hidden) typedKg else kg
        if (v != null) {
            onSave(v)
            typed = ""
            saved = true
        }
    }
    KtScreen(
        topBar = {
            Column {
                KtTopBar(onBack = onBack, annotation = stringResource(R.string.body_today_date, shortDate(ui.today.toEpochDay())))
                if (scroll.value > 0) Hairline()
            }
        },
        stickyBar = if (saved) null else ({
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                KtButton(
                    stringResource(R.string.food_save),
                    {
                        val v = if (hidden) typedKg else kg
                        // Far from the recent trend: ask first, without showing either number (a typo guard).
                        if (v != null && isOutlier(v)) asking = true else save()
                    },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
                    enabled = !hidden || typedOk, tall = true,
                )
            }
        }),
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.body_weigh_title))
            if (saved) {
                // Only "Saved": no value, so Hide weight never shows it.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Filled.Check, null, tint = c.ink, modifier = Modifier.size(28.dp))
                    Text(stringResource(R.string.body_weigh_saved), style = Kt.type.title, color = c.ink)
                }
                Text(stringResource(R.string.body_weigh_often), style = Kt.type.body, color = c.inkMuted)
                // The one thing left to do: Done is the primary button (D3 UI #11).
                KtButton(stringResource(R.string.body_done), onBack, Modifier.fillMaxWidth(), style = KtButtonStyle.Ink, tall = true)
                return@Column
            }
            if (hidden) {
                DietField(
                    stringResource(if (lb) R.string.diet_weight_lb else R.string.diet_weight_kg), typed, { typed = it },
                    decimal = true, note = stringResource(R.string.body_weigh_hidden_note), last = true,
                )
                if (typed.isNotBlank() && !typedOk) Text(stringResource(R.string.diet_weight_check), style = Kt.type.bodyS, color = c.ink)
            } else {
                val shown = if (lb) kg / 0.45359237 else kg
                Text(
                    weightText(kg, lb), style = Kt.type.numeralL, color = c.ink,
                    modifier = Modifier.fillMaxWidth().semantics { },
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                WeightRuler(
                    value = shown,
                    increment = if (lb) 0.2 else 0.1,
                    onChange = { v -> kg = if (lb) v * 0.45359237 else v },
                    readout = weightText(kg, lb),
                    description = stringResource(R.string.body_weigh_title),
                    max = if (lb) 770.0 else 350.0,
                    stepLabel = stringResource(if (lb) R.string.body_step_lb else R.string.body_step_kg),
                    majorEvery = if (lb) 2.0 else 1.0,
                )
                ui.weighIns.lastOrNull()?.let { last ->
                    AnnotationText(stringResource(R.string.body_trend_last, weightText(last.kg, lb), shortDate(last.epochDay)), Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            Text(stringResource(R.string.body_weigh_often), style = Kt.type.bodyS, color = c.inkMuted)
            Text(stringResource(R.string.body_weigh_one_a_day), style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
    if (asking && !saved) OutlierDialog(onSave = { asking = false; save() }, onCheck = { asking = false })
}

/** "Save anyway?" for a weigh-in far from the recent trend: no number in it, so Hide weight shows none. */
@Composable
private fun OutlierDialog(onSave: () -> Unit, onCheck: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCheck,
        title = { Text(stringResource(R.string.body_weigh_outlier_title), style = Kt.type.title) },
        text = { Text(stringResource(R.string.body_weigh_outlier_body), style = Kt.type.body) },
        confirmButton = { KtButton(stringResource(R.string.body_weigh_outlier_save), onSave, style = KtButtonStyle.Ink) },
        dismissButton = { KtButton(stringResource(R.string.body_weigh_outlier_check), onCheck, style = KtButtonStyle.Ghost) },
        containerColor = Kt.colors.surface,
    )
}

/** A site's readings as typed (up to three) in the user's length unit. */
private data class Readings(val a: String = "", val b: String = "", val c: String = "") {
    fun values(): List<Double> = listOf(a, b, c).mapNotNull { parseNumber(it) }
}

/** Plausible ranges for one reading, in cm. */
private fun plausible(site: TapeSite, cm: Double): Boolean = when (site) {
    TapeSite.WAIST -> cm in 40.0..250.0
    TapeSite.NECK -> cm in 20.0..80.0
    TapeSite.HIP -> cm in 50.0..250.0
}

/**
 * Measure (`body/measure`, §2.8 item 3): pick a site, read how to place the tape beside the figure, type up to three
 * readings (their average is kept), and optionally a body fat value from a scale or scan. Women and "not said"
 * need the hip for the tape method; men can leave it.
 */
@Composable
fun MeasureScreen(
    ui: DietUi,
    onSave: (waist: Double?, neck: Double?, hip: Double?, device: Double?, label: String?) -> Unit,
    onBack: () -> Unit,
    initialSite: TapeSite = TapeSite.WAIST,
    /** Tests: a scroll position (screenshots of the lower part). */
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val c = Kt.colors
    val margin = screenMargin()
    val inches = ui.settings.lengthUnit == LengthUnit.IN
    var site by rememberSaveable { mutableStateOf(initialSite) }
    var waist by rememberSaveable(stateSaver = readingsSaver) { mutableStateOf(Readings()) }
    var neck by rememberSaveable(stateSaver = readingsSaver) { mutableStateOf(Readings()) }
    var hip by rememberSaveable(stateSaver = readingsSaver) { mutableStateOf(Readings()) }
    var device by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    fun cm(v: Double) = if (inches) v * 2.54 else v
    fun avg(r: Readings, s: TapeSite): Double? = r.values().map(::cm).takeIf { it.isNotEmpty() && it.all { v -> plausible(s, v) } }?.average()
    val bad = listOf(TapeSite.WAIST to waist, TapeSite.NECK to neck, TapeSite.HIP to hip).any { (s, r) -> r.values().map(::cm).any { !plausible(s, it) } }
    val deviceVal = parseNumber(device)
    val deviceBad = device.isNotBlank() && (deviceVal == null || deviceVal !in 2.0..70.0)
    val anything = avg(waist, TapeSite.WAIST) != null || avg(neck, TapeSite.NECK) != null || avg(hip, TapeSite.HIP) != null || (deviceVal != null && !deviceBad)
    KtScreen(
        topBar = {
            // A hairline under the bar once the content scrolls under it, as on the other screens (D3 UI #15).
            Column {
                KtTopBar(onBack = onBack, annotation = stringResource(R.string.body_today_date, shortDate(ui.today.toEpochDay())))
                if (scroll.value > 0) Hairline()
            }
        },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                KtButton(
                    stringResource(R.string.food_save),
                    {
                        onSave(avg(waist, TapeSite.WAIST), avg(neck, TapeSite.NECK), avg(hip, TapeSite.HIP), deviceVal?.takeIf { !deviceBad }, label)
                        onBack()
                    },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
                    enabled = anything && !bad && !deviceBad, tall = true,
                )
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.body_measure_title))
            Text(stringResource(R.string.body_measure_sub), style = Kt.type.bodyS, color = c.inkMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TapeSite.entries.forEach { s ->
                    val r = when (s) { TapeSite.WAIST -> waist; TapeSite.NECK -> neck; TapeSite.HIP -> hip }
                    val done = r.values().isNotEmpty()
                    KtChip(siteName(s), { site = s }, selected = site == s, showCheck = done, role = Role.RadioButton)
                }
            }
            // The figure and how to place the tape: side by side, stacked at big text.
            val how = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(siteName(site), style = Kt.type.title, color = c.ink)
                    Text(stringResource(siteHow(site, ui)), style = Kt.type.body, color = c.ink)
                    if (site == TapeSite.HIP && ui.sex == app.klabs.kinetry.core.diet.EstimateSex.M) Text(stringResource(R.string.body_hip_optional), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            if (largeText()) {
                TapeFigure(site, Modifier.fillMaxWidth().height(200.dp))
                how()
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                    TapeFigure(site, Modifier.size(width = 112.dp, height = 176.dp))
                    Box(Modifier.weight(1f)) { how() }
                }
            }
            Text(stringResource(R.string.body_measure_tips), style = Kt.type.bodyS, color = c.inkMuted)
            val current = when (site) { TapeSite.WAIST -> waist; TapeSite.NECK -> neck; TapeSite.HIP -> hip }
            fun set(r: Readings) { when (site) { TapeSite.WAIST -> waist = r; TapeSite.NECK -> neck = r; TapeSite.HIP -> hip = r } }
            val unit = stringResource(if (inches) R.string.diet_unit_in else R.string.diet_unit_cm)
            AnnotationText(stringResource(R.string.body_readings, unit))
            val fields = listOf(
                Triple(current.a, R.string.body_reading_1) { v: String -> set(current.copy(a = v)) },
                Triple(current.b, R.string.body_reading_2) { v: String -> set(current.copy(b = v)) },
                Triple(current.c, R.string.body_reading_3) { v: String -> set(current.copy(c = v)) },
            )
            // With the scale fields hidden, the third reading is the last field (Done closes the keyboard).
            val readingsLast = ui.settings.hideBodyFat
            if (largeText()) {
                fields.forEachIndexed { i, (v, res, on) -> DietField(stringResource(res), v, on, decimal = true, last = readingsLast && i == 2) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fields.forEachIndexed { i, (v, res, on) -> DietField(stringResource(res), v, on, Modifier.weight(1f), decimal = true, last = readingsLast && i == 2) }
                }
            }
            val values = current.values().map(::cm)
            if (values.isNotEmpty()) {
                if (values.any { !plausible(site, it) }) {
                    Text(stringResource(R.string.body_reading_check), style = Kt.type.bodyS, color = c.ink)
                } else {
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        AnnotationText(androidx.compose.ui.res.pluralStringResource(R.plurals.body_average_of, values.size, values.size))
                        Text(lengthText(values.average(), ui.settings.lengthUnit), style = Kt.type.numeralM, color = c.ink)
                    }
                    if (values.size > 1 && values.max() - values.min() > 2.0) Text(stringResource(R.string.body_reading_spread), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            if (!ui.settings.hideBodyFat) {
                Spacer(Modifier.height(4.dp))
                // "SCALE OR SCAN ———— OPTIONAL": the trailing annotation never wraps the header (D3 UI #4).
                SectionHeader(stringResource(R.string.body_device_title), trailing = stringResource(R.string.body_device_optional))
                Text(stringResource(R.string.body_device_sub), style = Kt.type.bodyS, color = c.inkMuted)
                DietField(stringResource(R.string.body_device_pct), device, { device = it }, decimal = true)
                if (deviceBad) Text(stringResource(R.string.body_device_check), style = Kt.type.bodyS, color = c.ink)
                DietField(stringResource(R.string.body_device_label), label, { label = it.take(40) }, hint = stringResource(R.string.body_device_label_hint), last = true)
            }
        }
    }
}

private val readingsSaver = androidx.compose.runtime.saveable.listSaver<Readings, String>(
    save = { listOf(it.a, it.b, it.c) },
    restore = { Readings(it.getOrElse(0) { "" }, it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) },
)

@Composable
fun siteName(s: TapeSite): String = stringResource(
    when (s) {
        TapeSite.WAIST -> R.string.body_site_waist
        TapeSite.NECK -> R.string.body_site_neck
        TapeSite.HIP -> R.string.body_site_hip
    },
)

private fun siteHow(s: TapeSite, ui: DietUi): Int = when (s) {
    TapeSite.WAIST -> when (ui.sex) {
        app.klabs.kinetry.core.diet.EstimateSex.M -> R.string.body_how_waist_m
        app.klabs.kinetry.core.diet.EstimateSex.F -> R.string.body_how_waist_f
        app.klabs.kinetry.core.diet.EstimateSex.X -> R.string.body_how_waist_x
    }
    TapeSite.NECK -> R.string.body_how_neck
    TapeSite.HIP -> R.string.body_how_hip
}

/**
 * Weigh-ins as a table (`body/weights`, "View as table"): date, weigh-in and trend in mono, newest first. A tap asks
 * to delete that day's weigh-in. Not reachable with Hide weight on.
 */
@Composable
fun WeightTableScreen(ui: DietUi, onDelete: (Long) -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    var confirm by remember { mutableStateOf<WeighIn?>(null) }
    val trend = ui.trend.associateBy { it.day }
    val big = largeText()
    val unit = stringResource(if (ui.pounds) R.string.body_unit_lb else R.string.body_unit_kg)
    fun num(kg: Double) = oneDecimal(if (ui.pounds) kg / 0.45359237 else kg)
    KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.body_trend_title)) }) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = 48.dp),
        ) {
            item {
                Headline(stringResource(R.string.body_table_title))
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.body_table_hint), style = Kt.type.bodyS, color = c.inkMuted)
                Spacer(Modifier.height(8.dp))
                // The unit is in the headers only, so the value columns never run together (D3 UI #3). Big text
                // has no column headers: each row says what its numbers are.
                if (!big) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        AnnotationText(stringResource(R.string.body_table_date), Modifier.weight(1f))
                        AnnotationText(stringResource(R.string.body_table_weigh, unit), Modifier.weight(1.2f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                        AnnotationText(stringResource(R.string.body_table_trend, unit), Modifier.weight(1.2f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            item {
                RowGroup {
                    val rows = ui.weighIns.asReversed()
                    rows.forEachIndexed { i, w ->
                        if (i > 0) RowDivider()
                        // A gap row where the chart draws a dashed line (more than two weeks with no weigh-in).
                        val older = rows.getOrNull(i + 1)
                        val t = trend[w.epochDay]?.trend
                        val delete = stringResource(R.string.body_table_delete_a11y, shortDate(w.epochDay))
                        val rowMod = Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(KtShape.plate)
                            .clickable(role = Role.Button, onClickLabel = delete) { confirm = w }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                        if (big) {
                            Column(rowMod.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(shortDate(w.epochDay), style = Kt.type.body, color = c.ink)
                                val parts = listOfNotNull(
                                    stringResource(R.string.body_table_weigh, unit) + " " + num(w.kg),
                                    t?.let { stringResource(R.string.body_table_trend, unit) + " " + num(it) },
                                )
                                AnnotationText(parts.joinToString(ANNOTATION_SEP), color = c.ink)
                            }
                        } else {
                            Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
                                Text(shortDate(w.epochDay), style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                                AnnotationText(num(w.kg), Modifier.weight(1.2f), color = c.ink, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                                AnnotationText(t?.let { num(it) } ?: "", Modifier.weight(1.2f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                            }
                        }
                        if (older != null && w.epochDay - older.epochDay > app.klabs.kinetry.core.diet.Trend.GAP_DAYS) {
                            RowDivider()
                            val weeks = ((w.epochDay - older.epochDay) / 7).toInt()
                            AnnotationText(
                                stringResource(R.string.body_table_gap, androidx.compose.ui.res.pluralStringResource(R.plurals.body_weeks, weeks, weeks)),
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.body_trend_water), style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
    }
    confirm?.let { w ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.body_table_delete_title), style = Kt.type.title) },
            text = { Text(stringResource(R.string.body_table_delete_body, shortDate(w.epochDay)), style = Kt.type.body) },
            confirmButton = { KtButton(stringResource(R.string.body_delete), { onDelete(w.epochDay); confirm = null }, style = KtButtonStyle.Ink) },
            dismissButton = { KtButton(stringResource(R.string.diet_cancel), { confirm = null }, style = KtButtonStyle.Ghost) },
            containerColor = Kt.colors.surface,
        )
    }
}
