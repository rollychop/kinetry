@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Info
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.BfEstimate
import app.klabs.kinetry.core.diet.BfMethod
import app.klabs.kinetry.core.diet.BmiClass
import app.klabs.kinetry.core.diet.BodyComp
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.Goal
import app.klabs.kinetry.core.diet.Insight
import app.klabs.kinetry.core.diet.Trend
import app.klabs.kinetry.core.diet.TrendDirection
import app.klabs.kinetry.core.diet.WhtrBand
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.settings.LengthUnit
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.TrendChart
import app.klabs.kinetry.ui.kit.TrendDot
import app.klabs.kinetry.ui.kit.WhtrScale
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** The trend chart's ranges (§2.8 item 2). */
enum class TrendRange(val days: Int) { W4(28), M3(91), Y1(365) }

/** Which method sheet is open: the formula in words, its range, and what it can't tell. */
enum class MethodSheet { WHTR, BMI, BODY_FAT }

/** "70.4 kg" or "155.2 lb", one decimal, in the user's unit. */
@Composable
fun weightText(kg: Double, pounds: Boolean): String {
    val v = if (pounds) kg / 0.45359237 else kg
    return stringResource(if (pounds) R.string.body_lb else R.string.body_kg, oneDecimal(v))
}

/** A length in the user's unit: "84.0 cm" or "33.1 in". */
@Composable
fun lengthText(cm: Double, unit: LengthUnit): String =
    if (unit == LengthUnit.IN) stringResource(R.string.body_in, oneDecimal(cm / 2.54)) else stringResource(R.string.body_cm, oneDecimal(cm))

fun oneDecimal(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)
fun twoDecimals(v: Double): String = String.format(Locale.getDefault(), "%.2f", v)

/** "12 Dec" in the app's language. */
@Composable
fun shortDate(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("d MMM", LocalConfiguration.current.locales[0]))

/**
 * The Body tab (§2.8): gentle flags, the body composition card (waist-to-height first, BMI range words, body fat
 * with its method and range), the "higher body fat at a typical weight" insight, the weight trend, measurements,
 * targets, profile and support. Adults only (under 18 there is no Body tab). Hide weight, Hide body fat and Hide
 * calories remove every number they cover. The tab has no accent of its own except the trend's last point.
 */
@Composable
fun BodyTab(ui: DietUi, actions: FoodActions, initialSheet: MethodSheet? = null, initialRange: TrendRange = TrendRange.W4) {
    val margin = screenMargin()
    var sheet by rememberSaveable { mutableStateOf(initialSheet) }
    // The one-time "often called 'skinny fat'" line: decided when the tab opens and kept across rotation, so it
    // stays while it is read; the setting is written once the line has really been on screen (InsightCard).
    val akaNow = rememberSaveable { !ui.settings.akaShown }
    val rows: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        item(key = "rows") {
            RowGroup {
                KtRow(stringResource(R.string.diet_profile_title), subtitle = stringResource(R.string.diet_profile_sub), chevron = true, onClick = actions::openProfile, horizontalPadding = 16.dp)
                RowDivider()
                KtRow(stringResource(R.string.diet_support_title), subtitle = stringResource(R.string.diet_support_sub), chevron = true, onClick = actions::openSupport, horizontalPadding = 16.dp)
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = 12.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (ui.noTargetsReason) {
            // Pregnancy or a health condition (eating disorders included): the no-targets card first, as in D2, and
            // no BMI, waist or body fat verdicts, insight or flags (D3 UI #1). The trend (no flags) and
            // measurements stay.
            item(key = "targets") { TargetsCard(ui, actions::openTargets) }
            item(key = "trend") { TrendCard(ui, actions, initialRange) }
            item(key = "measurements") { MeasurementsCard(ui, actions) }
            rows()
        } else {
            ui.flags.forEach { k -> item(key = "flag-$k") { FlagCard(k, ui, actions) } }
            item(key = "composition") { CompositionCard(ui, actions) { sheet = it } }
            ui.insight?.let { ins -> item(key = "insight") { InsightCard(ins, ui, akaNow, actions) } }
            item(key = "trend") { TrendCard(ui, actions, initialRange) }
            item(key = "measurements") { MeasurementsCard(ui, actions) }
            item(key = "targets") { TargetsCard(ui, actions::openTargets) }
            rows()
        }
    }
    sheet?.let { s -> MethodInfoSheet(s, ui) { sheet = null } }
}

/**
 * Body composition (§2.8 item 1): waist-to-height as the headline (a draughting scale with the plumb line at one
 * half), BMI as range words (its number hidden under Hide weight), body fat as ≈value with LIKELY range · METHOD.
 */
@Composable
private fun CompositionCard(ui: DietUi, actions: FoodActions, onInfo: (MethodSheet) -> Unit) {
    val c = Kt.colors
    KtCard {
        SectionHeader(stringResource(R.string.body_composition), trailing = stringResource(R.string.body_estimates))
        Spacer(Modifier.height(12.dp))
        // Readings over 90 days old: say when they are from (and the targets don't use them).
        val today = ui.today.toEpochDay()
        ui.sites.newestDay?.takeIf { ui.sites.old(today) }?.let { d ->
            Text(stringResource(R.string.body_readings_old, shortDate(d)), style = Kt.type.bodyS, color = c.ink)
            Spacer(Modifier.height(8.dp))
        }
        // Waist-to-height
        val r = ui.whtr
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnnotationText(stringResource(R.string.body_whtr), Modifier.weight(1f))
            KtIconButton(Icons.Outlined.Info, stringResource(R.string.body_method_open, stringResource(R.string.body_whtr_name)), { onInfo(MethodSheet.WHTR) }, tint = c.inkMuted)
        }
        if (r == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TapeFigure(TapeSite.WAIST, Modifier.size(width = 72.dp, height = 104.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.body_empty_waist), style = Kt.type.body, color = c.ink)
                    KtButton(stringResource(R.string.body_measure), actions::openMeasure, style = KtButtonStyle.Outlined)
                }
            }
        } else {
            // The band is decided on the number shown (rounded down to two decimals).
            val band = BodyComp.whtrBand(r)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(twoDecimals(BodyComp.whtrShown(r)), style = Kt.type.numeralM, color = c.ink)
                    Text(whtrWords(band), style = Kt.type.titleS, color = c.ink, modifier = Modifier.padding(bottom = 6.dp).weight(1f))
                }
                WhtrScale(r.toFloat(), stringResource(R.string.body_whtr_half))
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.body_whtr_rule), style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Hairline()
        Spacer(Modifier.height(4.dp))
        // BMI
        val bmi = ui.bmi
        val cls = ui.bmiClass
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AnnotationText(stringResource(R.string.body_bmi))
                if (bmi == null || cls == null) {
                    Text(stringResource(R.string.body_bmi_none), style = Kt.type.bodyS, color = c.inkMuted)
                } else {
                    Text(bmiWords(cls), style = Kt.type.titleS, color = c.ink)
                    // Hide weight hides the number too: BMI and height give the weight back.
                    val sub = listOfNotNull(
                        if (!ui.settings.hideWeight) stringResource(R.string.body_bmi_value, oneDecimal(BodyComp.bmiShown(bmi))) else null,
                        stringResource(if (ui.cutoffs == app.klabs.kinetry.core.diet.BmiCutoffs.ASIAN) R.string.body_bmi_asian else R.string.body_bmi_who),
                    ).joinToString(ANNOTATION_SEP)
                    AnnotationText(sub)
                }
            }
            KtIconButton(Icons.Outlined.Info, stringResource(R.string.body_method_open, stringResource(R.string.body_bmi)), { onInfo(MethodSheet.BMI) }, tint = c.inkMuted)
        }
        // Body fat
        if (!ui.settings.hideBodyFat) {
            Spacer(Modifier.height(4.dp))
            Hairline()
            Spacer(Modifier.height(4.dp))
            // Under Hide weight the BMI-only estimate isn't shown: with age and height it gives the weight back.
            val bf = ui.bodyFatShown
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnnotationText(stringResource(R.string.body_fat))
                    if (bf == null) {
                        Text(stringResource(if (ui.settings.hideWeight) R.string.body_fat_none_waist else R.string.body_fat_none), style = Kt.type.bodyS, color = c.inkMuted)
                    } else {
                        Text(stringResource(R.string.body_fat_value, DietFormat.int(bf.pct)), style = Kt.type.titleS, color = c.ink)
                        AnnotationText(
                            listOf(stringResource(R.string.body_fat_likely, DietFormat.int(bf.low), DietFormat.int(bf.high)), methodName(bf, ui)).joinToString(ANNOTATION_SEP),
                        )
                        if (bf.method == BfMethod.DEURENBERG) Text(stringResource(R.string.body_fat_rough), style = Kt.type.bodyS, color = c.inkMuted)
                        if (bf.remeasure) Text(stringResource(if (bf.method == BfMethod.RFM && ui.sites.neck == null) R.string.body_fat_remeasure_waist else R.string.body_fat_remeasure), style = Kt.type.bodyS, color = c.ink)
                        if (ui.sites.sitesDropped && bf.method == BfMethod.RFM) Text(stringResource(R.string.body_fat_sites_old), style = Kt.type.bodyS, color = c.ink)
                        // No low body fat note on a re-measure result: it is a tape slip, not a reading.
                        if (!bf.remeasure && BodyComp.lowBodyFat(bf, ui.sex)) Text(stringResource(R.string.body_fat_low_note), style = Kt.type.bodyS, color = c.ink)
                    }
                }
                KtIconButton(Icons.Outlined.Info, stringResource(R.string.body_method_open, stringResource(R.string.body_fat)), { onInfo(MethodSheet.BODY_FAT) }, tint = c.inkMuted)
            }
        }
    }
}

@Composable
private fun whtrWords(b: WhtrBand): String = stringResource(
    when (b) {
        WhtrBand.UNDER_HALF -> R.string.body_whtr_under
        WhtrBand.ABOVE_HALF -> R.string.body_whtr_above
        WhtrBand.WELL_ABOVE_HALF -> R.string.body_whtr_well_above
    },
)

@Composable
fun bmiWords(c: BmiClass): String = stringResource(
    when (c) {
        BmiClass.BELOW -> R.string.body_bmi_below
        BmiClass.TYPICAL -> R.string.body_bmi_typical
        BmiClass.ABOVE -> R.string.body_bmi_above
        BmiClass.HIGH -> R.string.body_bmi_high
    },
)

/** NAVY, WAIST (RFM), BMI, or the device's own label ("SMART SCALE"). */
@Composable
private fun methodName(bf: BfEstimate, ui: DietUi): String = when (bf.method) {
    BfMethod.DEVICE -> ui.device?.deviceLabel?.takeIf { it.isNotBlank() } ?: stringResource(R.string.body_method_device)
    BfMethod.NAVY -> stringResource(R.string.body_method_navy)
    BfMethod.RFM -> stringResource(R.string.body_method_rfm)
    BfMethod.NAVY_RFM -> stringResource(R.string.body_method_navy_rfm)
    BfMethod.DEURENBERG -> stringResource(R.string.body_method_bmi)
}

/**
 * "Higher body fat at a typical weight (estimate)" (BN §3.4): supportive, action-based copy; the waist wording and,
 * unless Hide body fat is on, the body-fat wording. The first time ever it adds "This is often called 'skinny
 * fat'." ([aka]). Actions: a strength plan, and Maintain with more protein instead of a deficit.
 */
@Composable
private fun InsightCard(insight: Insight, ui: DietUi, aka: Boolean, actions: FoodActions) {
    val c = Kt.colors
    var marked by rememberSaveable { mutableStateOf(false) }
    PlumbCard(rule = c.inkMuted) {
        // The title already says "(estimate)".
        Text(stringResource(R.string.body_insight_title), style = Kt.type.title, color = c.ink, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(8.dp))
        val why = when {
            insight.waist && insight.bodyFat -> R.string.body_insight_both
            insight.waist -> R.string.body_insight_waist
            else -> R.string.body_insight_fat
        }
        Text(stringResource(why), style = Kt.type.body, color = c.ink)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.body_insight_body), style = Kt.type.body, color = c.ink)
        if (aka) {
            Spacer(Modifier.height(8.dp))
            // Marked shown only once it is laid out inside the window (a prefetched item isn't placed).
            Text(
                stringResource(R.string.diet_insight_aka), style = Kt.type.bodyS, color = c.inkMuted,
                modifier = Modifier.onGloballyPositioned { co ->
                    if (!marked && co.isAttached && co.boundsInWindow().height > 0f) {
                        marked = true
                        actions.markAkaShown()
                    }
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.body_insight_suggest), style = Kt.type.bodyS, color = c.inkMuted)
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KtButton(stringResource(R.string.body_insight_plan), actions::openPlans, style = KtButtonStyle.Outlined)
            // Pulled back by the Ghost button's inset, so its label lines up with the text (D3 UI #9).
            if (ui.goal == Goal.LOSE || ui.goal == Goal.GAIN) KtButton(stringResource(R.string.body_insight_maintain), actions::useMaintain, Modifier.offset(x = (-12).dp), style = KtButtonStyle.Ghost)
        }
    }
}

/**
 * The weight trend (§2.8 item 2): range 4W · 3M · 1Y, the time-true chart, one sentence, the copy about water, and
 * Add weigh-in / View as table. Hide weight: the direction in words only (or nothing, Settings), no chart.
 */
@Composable
private fun TrendCard(ui: DietUi, actions: FoodActions, initialRange: TrendRange) {
    val c = Kt.colors
    var range by rememberSaveable { mutableStateOf(initialRange) }
    val trend = ui.trend
    val today = ui.today.toEpochDay()
    KtCard {
        SectionHeader(stringResource(R.string.body_trend_title), trailing = if (ui.settings.hideWeight) null else stringResource(R.string.food_estimate))
        Spacer(Modifier.height(8.dp))
        val summary = Trend.summary(trend, today)
        when {
            ui.settings.hideWeight -> {
                if (!ui.settings.hideTrendWords) {
                    val words = when {
                        trend.size < 2 -> stringResource(R.string.body_trend_words_none)
                        summary != null -> stringResource(directionWords(summary.direction))
                        Trend.stale(trend, today) -> stringResource(R.string.body_trend_words_paused)
                        else -> stringResource(R.string.body_trend_words_early)
                    }
                    Text(words, style = Kt.type.titleS, color = c.ink)
                    Spacer(Modifier.height(4.dp))
                }
                Text(stringResource(R.string.body_weigh_often), style = Kt.type.bodyS, color = c.inkMuted)
                Spacer(Modifier.height(12.dp))
                KtButton(stringResource(R.string.body_weigh_add), actions::openWeighIn, style = KtButtonStyle.Outlined)
            }
            trend.size < 2 -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        trend.lastOrNull()?.let { AnnotationText(stringResource(R.string.body_trend_last, weightText(it.raw, ui.pounds), shortDate(it.day)), color = c.ink) }
                        Text(stringResource(R.string.body_empty_trend), style = Kt.type.body, color = c.ink)
                        KtButton(stringResource(R.string.body_weigh_add), actions::openWeighIn, style = KtButtonStyle.Outlined)
                    }
                }
            }
            else -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(TrendRange.W4 to R.string.body_range_4w, TrendRange.M3 to R.string.body_range_3m, TrendRange.Y1 to R.string.body_range_1y).forEach { (r, res) ->
                        KtChip(stringResource(res), { range = r }, selected = range == r, role = androidx.compose.ui.semantics.Role.RadioButton)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val from = today - range.days
                val shown = trend.filter { it.day > from }
                // Carried in only from a recent weigh-in (not across a gap), as the trend sentence does.
                val carried = Trend.startAt(trend, from)?.takeIf { it.carried }?.trend
                if (shown.isEmpty()) {
                    Text(stringResource(R.string.body_trend_none_in_range), style = Kt.type.bodyS, color = c.inkMuted)
                } else {
                    val unit = ui.pounds
                    fun conv(kg: Double) = if (unit) kg / 0.45359237 else kg
                    val sentence = trendSentence(Trend.summary(trend, today, range.days), ui)
                    val label: (Float) -> String = { v -> oneDecimal(v.toDouble()) }
                    TrendChart(
                        dots = shown.map { TrendDot(it.day, conv(it.raw).toFloat(), conv(it.trend).toFloat(), it.gapBefore) },
                        fromDay = if (carried != null) from else shown.first().day,
                        toDay = maxOf(today, shown.last().day),
                        description = listOf(stringResource(R.string.body_trend_chart_a11y, shown.size), sentence).joinToString(". "),
                        valueLabel = label,
                        xFirst = shortDate(if (carried != null) from else shown.first().day).uppercase(LocalConfiguration.current.locales[0]),
                        xLast = shortDate(today).uppercase(LocalConfiguration.current.locales[0]),
                        carriedIn = carried?.let { conv(it).toFloat() },
                        unit = stringResource(if (unit) R.string.body_unit_lb else R.string.body_unit_kg),
                    )
                    if (shown.any { it.gapBefore }) AnnotationText(stringResource(R.string.body_trend_gap))
                    Spacer(Modifier.height(8.dp))
                    Text(sentence, style = Kt.type.body, color = c.ink)
                }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.body_trend_water), style = Kt.type.bodyS, color = c.inkMuted)
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KtButton(stringResource(R.string.body_weigh_add), actions::openWeighIn, style = KtButtonStyle.Outlined)
                    KtButton(stringResource(R.string.body_trend_table), actions::openWeightTable, style = KtButtonStyle.Ghost)
                }
            }
        }
    }
}

private fun directionWords(d: TrendDirection): Int = when (d) {
    TrendDirection.DOWN -> R.string.body_trend_words_down
    TrendDirection.STEADY -> R.string.body_trend_words_steady
    TrendDirection.UP -> R.string.body_trend_words_up
}

/** One plain sentence for the chart (B1): "Your trend is down 0.6 kg in 4 weeks.", or why there isn't one. */
@Composable
private fun trendSentence(s: app.klabs.kinetry.core.diet.TrendSummary?, ui: DietUi): String {
    if (s == null) return stringResource(if (Trend.stale(ui.trend, ui.today.toEpochDay())) R.string.body_trend_paused else R.string.body_trend_early)
    val amount = weightText(abs(s.deltaKg), ui.pounds)
    val weeks = androidx.compose.ui.res.pluralStringResource(R.plurals.body_weeks, s.weeks, s.weeks)
    return when (s.direction) {
        TrendDirection.DOWN -> stringResource(R.string.body_trend_down, amount, weeks)
        TrendDirection.UP -> stringResource(R.string.body_trend_up, amount, weeks)
        TrendDirection.STEADY -> stringResource(R.string.body_trend_steady, weeks)
    }
}

/** Measurements (§2.8 item 3): the last waist, neck and hip with their dates, a scale or scan value, and Measure. */
@Composable
private fun MeasurementsCard(ui: DietUi, actions: FoodActions) {
    val c = Kt.colors
    KtCard {
        SectionHeader(stringResource(R.string.body_measurements))
        Spacer(Modifier.height(8.dp))
        val rows = listOf(
            R.string.body_site_waist to ui.waist,
            R.string.body_site_neck to ui.neck,
            R.string.body_site_hip to ui.hip,
        )
        if (rows.all { it.second == null } && ui.device == null) {
            Text(stringResource(R.string.body_measurements_none), style = Kt.type.body, color = c.ink)
        } else {
            rows.forEach { (res, m) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(res), style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                    if (m == null) AnnotationText(stringResource(R.string.body_not_measured))
                    else AnnotationText(listOf(lengthText(m.cm, ui.settings.lengthUnit), shortDate(m.day)).joinToString(ANNOTATION_SEP), color = c.ink)
                }
            }
            val d = ui.device
            if (d != null && !ui.settings.hideBodyFat) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(d.deviceLabel?.takeIf { it.isNotBlank() } ?: stringResource(R.string.body_device), style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
                    AnnotationText(listOf(stringResource(R.string.body_fat_value, DietFormat.int(d.deviceBfPct ?: 0.0)), shortDate(d.epochDay)).joinToString(ANNOTATION_SEP), color = c.ink)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.body_measure), actions::openMeasure, style = KtButtonStyle.Outlined)
    }
}

/**
 * A gentle flag (§3.4): a plain surface card with the info icon, never accent or error colours, with a dismiss
 * button and, where it helps, one action (gentle pace, Support).
 */
@Composable
fun FlagCard(kind: FlagKind, ui: DietUi, actions: FoodActions) {
    val c = Kt.colors
    val (title, body) = when (kind) {
        FlagKind.FAST_LOSS -> R.string.body_flag_fast_title to R.string.body_flag_fast_body
        FlagKind.LOW_INTAKE -> R.string.body_flag_low_title to R.string.body_flag_low_body
        FlagKind.BELOW_FLOOR_EDITS -> R.string.body_flag_floor_title to R.string.body_flag_floor_body
        FlagKind.GOAL_SWITCHED -> R.string.body_flag_switched_title to R.string.body_flag_switched_body
    }
    KtCard {
        // Title row with the dismiss button; the message below takes the card's full width.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.Info, null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
            Text(stringResource(title), style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f).semantics { heading() })
            KtIconButton(Icons.Filled.Close, stringResource(R.string.body_flag_dismiss), { actions.dismissFlag(kind) }, tint = c.inkMuted)
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(body), style = Kt.type.body, color = c.ink, modifier = Modifier.padding(start = 32.dp))
        val gentle = kind == FlagKind.FAST_LOSS && ui.goal == Goal.LOSE && (ui.profile?.ratePctPerWeek ?: 0.0) > 0.25
        // Every flag offers Support, the goal switch included (D3 UI #12).
        run {
            Spacer(Modifier.height(12.dp))
            // Buttons start at the text column; a Ghost button is pulled back by its 12dp inset so its label lines up
            // with the text (D3 UI #9).
            FlowRow(
                Modifier.padding(start = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (gentle) KtButton(stringResource(R.string.body_flag_gentle), actions::useGentlePace, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.diet_support_title), actions::openSupport, Modifier.offset(x = (-12).dp), style = KtButtonStyle.Ghost)
            }
        }
    }
}

/** How each number is worked out (§2.8 "every number has an info icon"): the formula in words, range, limits. */
@Composable
private fun MethodInfoSheet(s: MethodSheet, ui: DietUi, onDismiss: () -> Unit) {
    val c = Kt.colors
    KtSheet(onDismiss) {
        // The text scrolls and Close stays on screen, even at big text (D3 UI #15).
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            when (s) {
                MethodSheet.WHTR -> {
                    SheetTitle(stringResource(R.string.body_whtr_name), annotation = stringResource(R.string.food_estimate))
                    Para(stringResource(R.string.body_method_whtr_how))
                    Para(stringResource(R.string.body_method_whtr_bands))
                    Para(stringResource(R.string.body_method_whtr_why))
                }
                MethodSheet.BMI -> {
                    SheetTitle(stringResource(R.string.body_bmi_name), annotation = stringResource(R.string.food_estimate))
                    Para(stringResource(R.string.body_method_bmi_how))
                    Para(stringResource(if (ui.cutoffs == app.klabs.kinetry.core.diet.BmiCutoffs.ASIAN) R.string.body_method_bmi_asian else R.string.body_method_bmi_who))
                    Para(stringResource(R.string.body_method_bmi_india))
                    Para(stringResource(R.string.body_method_bmi_limits))
                }
                MethodSheet.BODY_FAT -> {
                    SheetTitle(stringResource(R.string.body_fat), annotation = stringResource(R.string.food_estimate))
                    Para(stringResource(R.string.body_method_fat_order))
                    Para(stringResource(R.string.body_method_navy_how))
                    Para(stringResource(R.string.body_method_rfm_how))
                    Para(stringResource(R.string.body_method_bmi_fat_how))
                    Para(stringResource(R.string.body_method_fat_typical, DietFormat.int(BodyComp.aboveTypical(ui.age ?: 30, app.klabs.kinetry.core.diet.EstimateSex.M)), DietFormat.int(BodyComp.aboveTypical(ui.age ?: 30, app.klabs.kinetry.core.diet.EstimateSex.F))))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.body_disclaimer_short), style = Kt.type.bodyS, color = c.inkMuted)
        }
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.body_close), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Para(text: String) {
    Text(text, style = Kt.type.body, color = Kt.colors.ink)
    Spacer(Modifier.height(10.dp))
}
