package app.klabs.kinetry.diet.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.BmiCutoffs
import app.klabs.kinetry.core.diet.Goal
import app.klabs.kinetry.core.diet.SafetyAnswers
import app.klabs.kinetry.core.diet.TargetMath
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.LengthUnit
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.EmptyState
import app.klabs.kinetry.ui.kit.EnergyArc
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.theme.Kt

/**
 * How this was worked out (`diet/targets`, §2.8 item 4): BMR method and value, activity, goal adjustment, the
 * floor note when it applied (neutral copy, BN §1.4), protein, fibre and water; and a custom energy target,
 * clamped at the floor with the same note, asking again above 5000. D2 shows the formula estimate only.
 */
@Composable
fun TargetsScreen(
    ui: DietUi,
    onSetCustom: (Int?) -> Unit,
    onSupport: () -> Unit,
    onBack: () -> Unit,
    onBodyFatForBmr: (Boolean) -> Unit = {},
    /** Tests: a scroll position (screenshots of the lower part). */
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val c = Kt.colors
    val margin = screenMargin()
    val t = ui.targets
    var typed by rememberSaveable { mutableStateOf(ui.profile?.customKcal?.toString() ?: "") }
    var confirm by remember { mutableStateOf<Int?>(null) }
    // Nothing worked out (no targets): the title says Targets and there is no ESTIMATE annotation.
    KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = if (t != null) stringResource(R.string.food_estimate) else null) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = margin).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(if (t != null) R.string.diet_targets_how else R.string.diet_targets_title))
            if (t == null) {
                Text(stringResource(noTargetsText(ui)), style = Kt.type.body, color = c.ink)
                KtButton(stringResource(R.string.diet_support_title), onSupport, style = KtButtonStyle.Outlined)
                return@Column
            }
            val input = ui.input!!
            val kcal = t.kcal ?: 0
            val custom = ui.profile?.customKcal
            // Hide weight: no energy-at-rest, energy-use or adjustment numbers and no "per kg" line, since each of
            // them gives the weight back with a little arithmetic (D2 review nit d).
            val hideW = ui.settings.hideWeight
            val bmrMethod = stringResource(if (t.bmrKatch != null) R.string.body_how_bmr_both else R.string.diet_how_bmr_method)
            RowGroup {
                if (ui.showKcal) {
                    if (!hideW) {
                        // Rounded to 10: "≈1,589" is false precision for an estimate (D3 UI #13).
                        Fact(stringResource(R.string.diet_how_bmr), stringResource(R.string.food_kcal_approx, DietFormat.int(round10(t.bmr))), bmrMethod)
                        RowDivider()
                    }
                    Fact(stringResource(R.string.diet_how_activity), activityLabel(input.activity), if (hideW) null else stringResource(R.string.diet_how_pal, input.activity.pal.toString()))
                    if (!hideW) {
                        RowDivider()
                        Fact(stringResource(R.string.diet_how_tdee), stringResource(R.string.food_kcal_approx, DietFormat.int(round10(t.tdee))), adaptiveMethod(ui))
                    }
                    if (t.adjustment > 0) {
                        RowDivider()
                        // In words, not a sign: the mono face draws a minus like a hyphen (D2 UI R4).
                        val words = if (input.goal == Goal.GAIN) R.string.food_kcal_more else R.string.food_kcal_less
                        val value = if (hideW) stringResource(if (input.goal == Goal.GAIN) R.string.body_goal_surplus else R.string.body_goal_deficit) else stringResource(words, DietFormat.int(round10(t.adjustment)))
                        Fact(stringResource(R.string.diet_how_goal), value, goalLine(input.goal, input.ratePctPerWeek))
                    }
                    if (t.floorApplied || t.customClamped) {
                        // The step that changed the sum: the floor, so the rows add up (TDEE − adjustment < floor).
                        RowDivider()
                        Fact(stringResource(R.string.diet_how_floor), stringResource(R.string.food_kcal_approx, DietFormat.int(t.floorKcal.toDouble())), stringResource(R.string.diet_how_floor_method))
                    }
                    RowDivider()
                    val targetLine = when {
                        t.customClamped && custom != null -> stringResource(R.string.diet_how_custom_raised, DietFormat.int(custom.toDouble()), DietFormat.int(t.floorKcal.toDouble()))
                        custom != null -> stringResource(R.string.diet_how_custom)
                        t.floorApplied -> stringResource(R.string.diet_how_raised, DietFormat.int(t.floorKcal.toDouble()))
                        else -> stringResource(R.string.diet_how_rounded)
                    }
                    Fact(stringResource(R.string.diet_how_target), stringResource(R.string.food_kcal_approx, DietFormat.int(kcal.toDouble())), targetLine)
                    RowDivider()
                }
                Fact(stringResource(R.string.food_protein), stringResource(R.string.food_grams, t.proteinG.toString()), stringResource(if (hideW) R.string.body_how_protein_hidden else R.string.diet_how_protein))
                RowDivider()
                Fact(stringResource(R.string.food_fibre), stringResource(R.string.food_grams, t.fibreG.toString()), stringResource(R.string.diet_how_fibre))
                RowDivider()
                Fact(stringResource(R.string.food_water), pluralStringResource(R.plurals.diet_glasses, t.waterGlasses, t.waterGlasses), stringResource(R.string.diet_how_water))
            }
            if (t.floorApplied || t.customClamped) {
                Text(stringResource(R.string.diet_floor_note), style = Kt.type.bodyS, color = c.ink)
            }
            // The status first, with how much it moved (not under Hide weight or Hide calories), then why.
            val adapted = ui.showKcal && ui.snapshot != null && ui.adaptiveFactor != 1.0
            if (adapted && !hideW) {
                Text(
                    stringResource(R.string.body_adaptive_on_amounts, DietFormat.int(round10(t.tdee)), DietFormat.int(round10(t.tdeePrior))),
                    style = Kt.type.bodyS, color = c.ink,
                )
            } else {
                adaptiveLine(ui)?.let { Text(it, style = Kt.type.bodyS, color = c.ink) }
            }
            Text(stringResource(if (adapted) R.string.body_how_adaptive else R.string.diet_how_prior), style = Kt.type.bodyS, color = c.inkMuted)
            // Katch–McArdle: only with a scale/scan value or a tape estimate, and only when the user chooses it.
            val bf = ui.bodyFat
            if (bf != null && bf.method.usableForBmr && !ui.settings.hideBodyFat && ui.showKcal) {
                RowGroup {
                    KtRow(
                        stringResource(R.string.body_use_bf), subtitle = stringResource(R.string.body_use_bf_sub),
                        checked = ui.profile?.bfForBmr == true, onCheckedChange = onBodyFatForBmr, horizontalPadding = 16.dp,
                    )
                }
            }
            if (ui.showKcal && t.kcal != null) {
                SectionHeader(stringResource(R.string.diet_custom_target))
                val saveCustom = {
                    val v = parseWholeNumber(typed)
                    if (v != null && TargetMath.needsConfirm(v)) confirm = v else onSetCustom(v)
                }
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                // The keyboard's Done saves (as the button does); its Save button stays in view above the keyboard.
                DietField(
                    stringResource(R.string.diet_custom_kcal), typed, { typed = it }, number = true, note = stringResource(R.string.diet_custom_note),
                    onDone = { focus.clearFocus(); if (parseWholeNumber(typed) != null) saveCustom() }, keepClearBelow = 72.dp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KtButton(stringResource(R.string.food_save), { saveCustom() }, style = KtButtonStyle.Outlined, enabled = parseWholeNumber(typed) != null)
                    if (ui.profile?.customKcal != null) KtButton(stringResource(R.string.diet_custom_clear), { typed = ""; onSetCustom(null) }, style = KtButtonStyle.Ghost)
                }
            }
        }
    }
    confirm?.let { v ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.diet_custom_confirm_title), style = Kt.type.title) },
            text = { Text(stringResource(R.string.diet_custom_confirm, DietFormat.int(v.toDouble())), style = Kt.type.body) },
            confirmButton = { KtButton(stringResource(R.string.food_save), { onSetCustom(v); confirm = null }, style = KtButtonStyle.Ink) },
            dismissButton = { KtButton(stringResource(R.string.diet_cancel), { confirm = null }, style = KtButtonStyle.Ghost) },
            containerColor = Kt.colors.surface,
        )
    }
}

/** An estimate shown to the nearest 10 kcal. */
private fun round10(v: Double): Double = kotlin.math.round(v / 10) * 10

/** The energy-use row's method: the formula alone, or adjusted from the logs (estimate). */
@Composable
private fun adaptiveMethod(ui: DietUi): String? =
    if (ui.snapshot != null && ui.adaptiveFactor != 1.0) stringResource(R.string.body_how_tdee_adaptive) else null

@Composable
private fun goalLine(goal: Goal, rate: Double): String = when (goal) {
    Goal.LOSE -> stringResource(R.string.diet_how_goal_lose, rate.toString())
    Goal.GAIN -> stringResource(R.string.diet_how_goal_gain)
    else -> ""
}

/**
 * A fact row: title and method on the left, the value in mono on the right with at least a 12dp gap (it never
 * butts against the method). Big text stacks the value under the title.
 */
@Composable
private fun Fact(title: String, value: String, method: String?) {
    // Big text: the value goes under the title, so neither column is squeezed into broken words.
    if (largeText()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kt.type.titleS, color = Kt.colors.ink)
            AnnotationText(value, color = Kt.colors.ink)
            if (!method.isNullOrEmpty()) Text(method, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kt.type.titleS, color = Kt.colors.ink)
            if (!method.isNullOrEmpty()) Text(method, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        }
        Spacer(Modifier.width(12.dp))
        AnnotationText(value, Modifier.widthIn(max = 140.dp).padding(top = 3.dp), color = Kt.colors.ink, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/** Profile (`body/profile`): edit the setup answers, goal and pace, cut-offs and diet preference. */
@Composable
fun ProfileScreen(
    ui: DietUi,
    defaultAsian: Boolean,
    onSave: (DietProfile, Double?) -> Unit,
    onHealthQuestion: () -> Unit,
    onBack: () -> Unit,
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    val margin = screenMargin()
    val base = ui.profile
    // Keyed on the row's id, not the whole row, so a re-emitted profile doesn't wipe the edits; saveable so
    // rotation and process death keep them.
    var d by rememberSaveable(base?.id, stateSaver = SetupDraftSaver) {
        mutableStateOf(base?.let { SetupDraft.from(it, ui.weightKg, if (defaultAsian) BmiCutoffs.ASIAN else BmiCutoffs.WHO, ui.today) } ?: SetupDraft())
    }
    KtScreen(
        topBar = { KtTopBar(onBack = onBack) },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                KtButton(
                    stringResource(R.string.food_save),
                    {
                        val p = d.toProfile(ui.today)
                        onSave(
                            (base ?: p).copy(
                                birthYear = p.birthYear, birthdayPassed = p.birthdayPassed, birthdayAnsweredYear = p.birthdayAnsweredYear,
                                sexForEstimate = p.sexForEstimate,
                                // The ruler's default isn't a height the user gave (N3).
                                heightCm = if (d.heightSet) p.heightCm else base?.heightCm, activity = p.activity, goal = p.goal, ratePctPerWeek = p.ratePctPerWeek,
                                dietPref = p.dietPref, bmiCutoffs = p.bmiCutoffs,
                            ),
                            if (d.skipWeight || d.weightKg == ui.weightKg) null else d.weightKg,
                        )
                        onBack()
                    },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
                    enabled = d.ageReady(ui.today) && !d.weightError, tall = true,
                )
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.diet_profile_title))
            // With Hide weight, Profile's weight field follows the birth year: Next goes on to it.
            BirthYearFields(d, ui.today, { d = it }, last = !(ui.settings.hideWeight && !d.skipWeight))
            KtButton(stringResource(R.string.diet_health_question), onHealthQuestion, style = KtButtonStyle.Outlined)
            BodyFields(d, ui.pounds, hideWeight = ui.settings.hideWeight) { d = it }
            GoalFields(d, ui.today, showDisplay = false) { d = it }
        }
    }
}

/** The optional question on its own (after a restore, or changed from Profile). Only the outcome is kept. */
@Composable
fun SafetyQuestionScreen(onSave: (SafetyAnswers) -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    var a by rememberSaveable(stateSaver = SafetyAnswersSaver) { mutableStateOf(SafetyAnswers()) }
    var none by rememberSaveable { mutableStateOf(false) }
    KtScreen(
        topBar = { KtTopBar(onBack = onBack) },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                KtButton(
                    stringResource(R.string.food_save), { onSave(a); onBack() },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp),
                    enabled = none || a.reason != app.klabs.kinetry.core.diet.NoTargetsReason.NONE, tall = true,
                )
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.diet_conditions_q))
            Text(stringResource(R.string.diet_conditions_sub), style = Kt.type.bodyS, color = c.inkMuted)
            CheckRow(stringResource(R.string.diet_condition_pregnant), a.pregnantOrBreastfeeding) { a = a.copy(pregnantOrBreastfeeding = it); none = false }
            CheckRow(stringResource(R.string.diet_condition_ed), a.eatingDisorder) { a = a.copy(eatingDisorder = it); none = false }
            CheckRow(stringResource(R.string.diet_condition_health), a.healthCondition) { a = a.copy(healthCondition = it); none = false }
            CheckRow(stringResource(R.string.diet_condition_none), none) { none = it; if (it) a = SafetyAnswers() }
            Text(stringResource(R.string.diet_conditions_kept), style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
}

/** Support (`diet/support`, §3.5): Tele-MANAS 14416 through the dialer (no permission), generic line, no claims. */
@Composable
fun SupportScreen(onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    val context = LocalContext.current
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.diet_support_title))
            Text(stringResource(R.string.diet_support_body), style = Kt.type.body, color = c.ink)
            PlumbCard(rule = c.inkMuted) {
                AnnotationText(stringResource(R.string.diet_support_india))
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.diet_support_telemanas), style = Kt.type.title, color = c.ink)
                Text(stringResource(R.string.diet_support_telemanas_sub), style = Kt.type.bodyS, color = c.inkMuted)
                Spacer(Modifier.height(12.dp))
                KtButton(
                    stringResource(R.string.diet_support_call),
                    {
                        try {
                            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:14416")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: ActivityNotFoundException) {
                        }
                    },
                    style = KtButtonStyle.Outlined, icon = Icons.Filled.Call,
                )
            }
            Text(stringResource(R.string.diet_support_elsewhere), style = Kt.type.bodyS, color = c.inkMuted)
            Hairline()
            Text(stringResource(R.string.diet_disclaimer), style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
}

/** What Settings → Diet can ask for. */
interface DietSettingsActions {
    fun settings(change: (DietSettings) -> DietSettings) {}
    fun profile(change: (DietProfile) -> DietProfile) {}
    fun packs() {}
    /** Settings → Photo suggestions (Beta). */
    fun photo() {}
    fun support() {}
    fun licences() {}
    fun deleteAll() {}
    fun back() {}
}

/** Settings → Diet (`settings/diet`, §2.10). */
@Composable
fun DietSettingsScreen(
    ui: DietUi,
    actions: DietSettingsActions,
    confirmOpen: Boolean = false,
    /** The app's "Save weigh-ins to Health Connect" row (shown only when Health Connect is on in the app). */
    healthRow: (@Composable () -> Unit)? = null,
    /** The first list item shown (screenshots of the lower sections). */
    initialFirstItem: Int = 0,
    /** Photo suggestions is on and its model is on the phone (true), not yet (false), or unknown (null). */
    photoReady: Boolean? = null,
) {
    val margin = screenMargin()
    val s = ui.settings
    var confirm by remember { mutableStateOf(confirmOpen) }
    val list = rememberLazyListState(initialFirstItem)
    KtScreen(
        topBar = {
            Column {
                KtTopBar(onBack = actions::back)
                // Content scrolled under the bar: a hairline edge, so a header half under it reads as scrolled.
                if (list.canScrollBackward) Hairline()
            }
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
            item { Headline(stringResource(R.string.diet_settings_title), Modifier.padding(start = margin, end = margin, bottom = 8.dp)) }
            item { Header(R.string.diet_settings_tab) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.diet_show_tab), subtitle = stringResource(R.string.diet_show_tab_sub), checked = s.showFoodTab, onCheckedChange = { v -> actions.settings { it.copy(showFoodTab = v) } })
                }
            }
            item { Header(R.string.diet_display) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.diet_hide_calories), subtitle = stringResource(R.string.diet_hide_calories_sub), checked = s.hideCalories, onCheckedChange = { v -> actions.settings { it.copy(hideCalories = v) } })
                    RowDivider()
                    KtRow(stringResource(R.string.diet_hide_weight), subtitle = stringResource(R.string.diet_hide_weight_sub), checked = s.hideWeight, onCheckedChange = { v -> actions.settings { it.copy(hideWeight = v) } })
                    if (s.hideWeight) {
                        RowDivider()
                        KtRow(stringResource(R.string.body_hide_trend_words), subtitle = stringResource(R.string.body_hide_trend_words_sub), checked = s.hideTrendWords, onCheckedChange = { v -> actions.settings { it.copy(hideTrendWords = v) } })
                    }
                    RowDivider()
                    KtRow(stringResource(R.string.diet_hide_body_fat), checked = s.hideBodyFat, onCheckedChange = { v -> actions.settings { it.copy(hideBodyFat = v) } })
                    RowDivider()
                    KtRow(stringResource(R.string.diet_just_track), subtitle = stringResource(R.string.diet_just_track_sub), checked = s.justTrack, onCheckedChange = { v -> actions.settings { it.copy(justTrack = v) } })
                }
            }
            item { Header(R.string.diet_settings_meals) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.diet_show_early_tea), checked = s.showEarlyTea, onCheckedChange = { v -> actions.settings { it.copy(showEarlyTea = v) } })
                    RowDivider()
                    KtRow(stringResource(R.string.diet_show_late_night), checked = s.showLateNight, onCheckedChange = { v -> actions.settings { it.copy(showLateNight = v) } })
                }
            }
            item { Header(R.string.diet_settings_units) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Column(Modifier.padding(16.dp)) {
                        ChoiceChips(
                            listOf(LengthUnit.CM to stringResource(R.string.diet_unit_cm), LengthUnit.IN to stringResource(R.string.diet_unit_in)),
                            s.lengthUnit, { v -> actions.settings { it.copy(lengthUnit = v) } }, label = stringResource(R.string.diet_length_unit),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.diet_units_note), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                    }
                }
            }
            if (ui.profile != null && !ui.minor) {
                item { Header(R.string.diet_settings_estimates) }
                item {
                    RowGroup(Modifier.padding(horizontal = margin)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ChoiceChips(
                                listOf(BmiCutoffs.ASIAN.name to stringResource(R.string.diet_cutoffs_asian), BmiCutoffs.WHO.name to stringResource(R.string.diet_cutoffs_who)),
                                ui.profile.bmiCutoffs, { v -> actions.profile { it.copy(bmiCutoffs = v) } }, label = stringResource(R.string.diet_cutoffs),
                            )
                            ChoiceChips(
                                listOf("VEG" to stringResource(R.string.diet_pref_veg), "EGG" to stringResource(R.string.diet_pref_egg), "NONVEG" to stringResource(R.string.diet_pref_nonveg), "ANY" to stringResource(R.string.diet_pref_any)),
                                ui.profile.dietPref, { v -> actions.profile { it.copy(dietPref = v) } }, label = stringResource(R.string.diet_pref),
                            )
                        }
                    }
                }
            }
            if (healthRow != null && !ui.minor) {
                item { Header(R.string.body_settings_health) }
                item { RowGroup(Modifier.padding(horizontal = margin)) { healthRow() } }
            }
            item { Header(R.string.diet_settings_more) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    KtRow(stringResource(R.string.diet_downloads), subtitle = stringResource(R.string.diet_downloads_sub), chevron = true, onClick = actions::packs)
                    RowDivider()
                    KtRow(
                        stringResource(R.string.photo_settings_row),
                        subtitle = stringResource(
                            when {
                                !s.photoBeta -> R.string.photo_settings_row_off
                                photoReady == true -> R.string.photo_settings_row_ready
                                photoReady == false -> R.string.photo_settings_row_no_model
                                else -> R.string.photo_settings_row_on
                            },
                        ),
                        chevron = true, onClick = actions::photo,
                    )
                    RowDivider()
                    KtRow(stringResource(R.string.diet_support_title), subtitle = stringResource(R.string.diet_support_sub), chevron = true, onClick = actions::support)
                    RowDivider()
                    KtRow(stringResource(R.string.diet_delete), subtitle = stringResource(R.string.diet_delete_sub), onClick = { confirm = true })
                }
            }
            item { Header(R.string.diet_settings_about) }
            item {
                RowGroup(Modifier.padding(horizontal = margin)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.diet_about_estimates), style = Kt.type.titleS, color = Kt.colors.ink)
                        Text(stringResource(R.string.diet_disclaimer), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                    }
                    RowDivider()
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.diet_about_privacy), style = Kt.type.titleS, color = Kt.colors.ink)
                        Text(stringResource(R.string.diet_privacy_line), style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                    }
                    RowDivider()
                    KtRow(stringResource(R.string.diet_licences), subtitle = stringResource(R.string.diet_licences_sub), chevron = true, onClick = actions::licences)
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.diet_delete_confirm_title), style = Kt.type.title) },
            text = { Text(stringResource(R.string.diet_delete_confirm), style = Kt.type.body) },
            confirmButton = { KtButton(stringResource(R.string.diet_delete_action), { confirm = false; actions.deleteAll() }, style = KtButtonStyle.Ink) },
            dismissButton = { KtButton(stringResource(R.string.diet_cancel), { confirm = false }, style = KtButtonStyle.Ghost) },
            containerColor = Kt.colors.surface,
        )
    }
}

@Composable
private fun Header(res: Int) {
    val margin = screenMargin()
    SectionHeader(stringResource(res), Modifier.padding(start = margin, end = margin, top = 24.dp, bottom = 8.dp))
}

/** Settings → Diet → Downloads (`settings/diet/packs`, §2.10): what is on the phone, read from disk. */
@Composable
fun PacksScreen(
    ui: DietUi,
    wifiOnly: Boolean,
    onWifi: (Boolean) -> Unit,
    actions: FoodActions,
    onRemove: () -> Unit,
    onBack: () -> Unit,
    /** The India barcode pack's download (D4). */
    barcodeActions: FoodActions = object : FoodActions {},
    onRemoveBarcode: () -> Unit = {},
) {
    val c = Kt.colors
    val margin = screenMargin()
    val pack = ui.pack
    var checked by rememberSaveable { mutableStateOf(false) }
    KtScreen(topBar = { KtTopBar(onBack = onBack) }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            Headline(stringResource(R.string.diet_downloads))
            Text(stringResource(R.string.diet_downloads_line), style = Kt.type.bodyS, color = c.inkMuted)
            if (!pack.installed) {
                if (pack.progress.state == PackProgress.State.IDLE || pack.progress.state == PackProgress.State.FAILED) {
                    EmptyState(Vignettes.restDay, stringResource(R.string.diet_packs_empty), frame = 1)
                }
                DataCard(pack, wifiOnly, actions, wifiNote = false)
            } else {
                KtCard {
                    Text(stringResource(R.string.diet_pack_base), style = Kt.type.title, color = c.ink)
                    Spacer(Modifier.height(6.dp))
                    val facts = listOfNotNull(
                        pack.version?.let { stringResource(R.string.diet_pack_version, it) },
                        pack.installedBytes?.let { stringResource(R.string.diet_pack_installed_size, DietFormat.mb(it)) },
                        pack.downloadBytes?.let { stringResource(R.string.diet_pack_download_size, DietFormat.mb(it)) },
                    )
                    AnnotationText(facts.joinToString(ANNOTATION_SEP))
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.diet_pack_sources), style = Kt.type.bodyS, color = c.inkMuted)
                    Spacer(Modifier.height(12.dp))
                    KtButton(stringResource(R.string.diet_pack_remove), onRemove, style = KtButtonStyle.Outlined)
                }
            }
            // The India barcode pack (D4): its own download, its own licence (ODbL).
            val b = ui.barcodePack
            if (!b.installed) {
                DataCard(
                    b, wifiOnly, barcodeActions, wifiNote = false,
                    title = stringResource(R.string.barcode_data_title), about = stringResource(R.string.barcode_data_body),
                )
            } else {
                KtCard {
                    Text(stringResource(R.string.diet_pack_barcode), style = Kt.type.title, color = c.ink)
                    Spacer(Modifier.height(6.dp))
                    val facts = listOfNotNull(
                        b.version?.let { stringResource(R.string.diet_pack_version, it) },
                        b.installedBytes?.let { stringResource(R.string.diet_pack_installed_size, DietFormat.mb(it)) },
                        b.downloadBytes?.let { stringResource(R.string.diet_pack_download_size, DietFormat.mb(it)) },
                    )
                    AnnotationText(facts.joinToString(ANNOTATION_SEP))
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.diet_pack_barcode_sources), style = Kt.type.bodyS, color = c.inkMuted)
                    Spacer(Modifier.height(12.dp))
                    val newer = b.latestVersion != null && b.version != null && b.latestVersion > b.version
                    if (checked && newer) {
                        KtButton(stringResource(R.string.food_data_download), { barcodeActions.download(false) })
                        Spacer(Modifier.height(8.dp))
                    }
                    KtButton(stringResource(R.string.diet_pack_remove), onRemoveBarcode, style = KtButtonStyle.Outlined)
                }
            }
            // Nothing is checked automatically; the row checks on a tap and says what it found. It sits under both
            // packs because it checks both. New data comes with app updates, so it compares with the bundled manifest.
            if (pack.installed || b.installed) {
                val baseNewer = pack.installed && pack.latestVersion != null && pack.version != null && pack.latestVersion > pack.version
                val barcodeNewer = b.installed && b.latestVersion != null && b.version != null && b.latestVersion > b.version
                RowGroup {
                    KtRow(
                        stringResource(R.string.diet_pack_check),
                        subtitle = stringResource(
                            when {
                                !checked -> R.string.diet_pack_check_sub
                                baseNewer || barcodeNewer -> R.string.diet_pack_newer
                                else -> R.string.diet_pack_up_to_date
                            },
                        ),
                        onClick = { checked = true },
                        horizontalPadding = 16.dp,
                    )
                }
                if (checked && baseNewer) KtButton(stringResource(R.string.food_data_download), { actions.download(false) })
            }
            RowGroup {
                KtRow(stringResource(R.string.diet_wifi_only), subtitle = stringResource(R.string.diet_wifi_only_sub), checked = wifiOnly, onCheckedChange = onWifi, horizontalPadding = 16.dp)
            }
        }
    }
}

/**
 * The Food today card (§2.9): compact arc (or plate balance, or totals) with one line and an outlined Add food;
 * Today's accent stays on Start session. Under 18 or without targets: "3 meals logged today".
 */
@Composable
fun FoodTodayCard(ui: DietUi, onAdd: () -> Unit, onOpen: () -> Unit) {
    val c = Kt.colors
    val s = ui.summary
    val t = ui.targets
    val kcalTarget = t?.kcal
    val meals = ui.slots.count { slot -> ui.slotEntries(slot).isNotEmpty() }
    KtCard(onClick = onOpen) {
        SectionHeader(stringResource(R.string.food_today_card))
        Spacer(Modifier.height(8.dp))
        val line: String
        when {
            ui.minor || t == null || ui.occasion || kcalTarget == null -> {
                line = if (ui.showKcal && !ui.minor && s.items > 0) {
                    listOf(
                        stringResource(R.string.food_kcal_total, DietFormat.int(s.totals.kcal)),
                        androidx.compose.ui.res.pluralStringResource(R.plurals.food_meals_logged, meals, meals),
                    ).joinToString(ANNOTATION_SEP)
                } else androidx.compose.ui.res.pluralStringResource(R.plurals.food_meals_logged, meals, meals)
                Text(line, style = Kt.type.titleS, color = c.ink)
            }
            ui.settings.hideCalories -> {
                line = stringResource(R.string.food_today_protein, DietFormat.int(s.totals.protein), t.proteinG)
                Text(line, style = Kt.type.titleS, color = c.ink)
            }
            else -> {
                val big = largeText()
                val arc: @Composable () -> Unit = {
                    EnergyArc(
                        s.totals.kcal.toFloat(), kcalTarget.toFloat(), DietFormat.approx(s.totals.kcal),
                        stringResource(R.string.food_of_target, DietFormat.int(kcalTarget.toDouble())),
                        stringResource(R.string.food_energy_a11y, DietFormat.int(s.totals.kcal), DietFormat.int(kcalTarget.toDouble())),
                        diameter = 120.dp, compact = true,
                    )
                }
                // Energy and protein on lines of their own: no separator dot left at a line's end.
                val words: @Composable (Modifier) -> Unit = { m ->
                    Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.food_today_kcal, DietFormat.int(s.totals.kcal), DietFormat.int(kcalTarget.toDouble())), style = Kt.type.body, color = c.ink)
                        Text(stringResource(R.string.food_today_protein, DietFormat.int(s.totals.protein), t.proteinG), style = Kt.type.body, color = c.ink)
                    }
                }
                if (big) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { arc(); words(Modifier) }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { arc(); words(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.food_add), onAdd, style = KtButtonStyle.Outlined, icon = Icons.Filled.Add)
    }
}

