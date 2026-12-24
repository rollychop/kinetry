package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.Activity
import app.klabs.kinetry.core.diet.AgeBand
import app.klabs.kinetry.core.diet.BmiCutoffs
import app.klabs.kinetry.core.diet.EstimateSex
import app.klabs.kinetry.core.diet.Goal
import app.klabs.kinetry.core.diet.Pace
import app.klabs.kinetry.core.diet.Safety
import app.klabs.kinetry.core.diet.SafetyAnswers
import app.klabs.kinetry.core.diet.TargetMath
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.RowGroup
import app.klabs.kinetry.ui.kit.StepTicks
import app.klabs.kinetry.ui.kit.TickRuler
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import java.time.LocalDate
import kotlin.math.roundToInt

/** Setup's answers while it runs (§2.1). Serializable so rotation and process death keep them ([SetupDraftSaver]). */
@kotlinx.serialization.Serializable
data class SetupDraft(
    val birthYear: String = "",
    val birthdayPassed: Boolean? = null,
    val safety: SafetyAnswers = SafetyAnswers(),
    val noneApply: Boolean = false,
    val sex: EstimateSex = EstimateSex.X,
    val heightCm: Int = 165,
    val weightKg: Double = 65.0,
    val skipWeight: Boolean = false,
    val activity: Activity = Activity.LIGHT,
    val dietPref: String = "ANY",
    val cutoffs: BmiCutoffs = BmiCutoffs.ASIAN,
    val goal: Goal = Goal.MAINTAIN,
    val pace: Pace = Pace.STEADY,
    val hideCalories: Boolean = false,
    val hideWeight: Boolean = false,
    val hideBodyFat: Boolean = false,
    val wifiOnly: Boolean = true,
    /** The height ruler was moved (Skip on step 2 saves no height the user never set). */
    val heightSet: Boolean = false,
    /** A goal chip was tapped (Skip on step 3 saves Just track unless a goal was chosen). */
    val goalSet: Boolean = false,
    /** Hide weight's number field holds something that isn't a plausible weight: Save waits. */
    val weightError: Boolean = false,
) {
    fun year(): Int? = parseWholeNumber(birthYear)

    /** The answer at exactly 18 counts for this year only, so it is stored with the year it was given in. */
    fun age(today: LocalDate): Int? = Safety.effectiveAge(year(), today.year, birthdayPassed, today.year)

    /** Step 1 can go on once the year is valid and, at exactly 18, the birthday question is answered. */
    fun ageReady(today: LocalDate): Boolean {
        val y = year() ?: return false
        if (!Safety.validBirthYear(y, today.year)) return false
        return !Safety.needsBirthdayQuestion(y, today.year) || birthdayPassed != null
    }

    fun loseAllowed(): Boolean = !skipWeight && TargetMath.loseAllowed(weightKg, heightCm.toDouble())

    /** The goal as it will be saved: Just track without a weight; never Lose below BMI 18.5. */
    fun effectiveGoal(): Goal = when {
        skipWeight -> Goal.TRACK
        goal == Goal.LOSE && !loseAllowed() -> Goal.MAINTAIN
        else -> goal
    }

    /** The profile to save; no valid birth year saves none (no age, no numbers). */
    fun toProfile(today: LocalDate): DietProfile = DietProfile(
        birthYear = year()?.takeIf { Safety.validBirthYear(it, today.year) },
        birthdayPassed = birthdayPassed,
        birthdayAnsweredYear = if (birthdayPassed != null) today.year else null,
        sexForEstimate = sex.name,
        heightCm = heightCm.toDouble(),
        activity = activity.name,
        goal = effectiveGoal().name,
        ratePctPerWeek = pace.pctPerWeek,
        dietPref = dietPref,
        bmiCutoffs = cutoffs.name,
    )

    companion object {
        /** An answer to the birthday question from an earlier year is not carried over (it no longer counts). */
        fun from(p: DietProfile, weightKg: Double?, cutoffsDefault: BmiCutoffs, today: LocalDate = LocalDate.now()): SetupDraft = SetupDraft(
            birthYear = p.birthYear?.takeIf { it > 0 }?.toString() ?: "",
            birthdayPassed = p.birthdayPassed?.takeIf { p.birthdayAnsweredYear == today.year },
            sex = EstimateSex.entries.firstOrNull { it.name == p.sexForEstimate } ?: EstimateSex.X,
            heightCm = p.heightCm?.roundToInt() ?: 165,
            heightSet = p.heightCm != null,
            weightKg = weightKg ?: 65.0,
            skipWeight = weightKg == null,
            activity = Activity.entries.firstOrNull { it.name == p.activity } ?: Activity.LIGHT,
            dietPref = p.dietPref,
            cutoffs = BmiCutoffs.entries.firstOrNull { it.name == p.bmiCutoffs } ?: cutoffsDefault,
            goal = Goal.entries.firstOrNull { it.name == p.goal } ?: Goal.MAINTAIN,
            goalSet = true,
            pace = Pace.of(p.ratePctPerWeek),
        )
    }
}

/** Keeps a [SetupDraft] across rotation and process death (as JSON in the saved state). */
val SetupDraftSaver: Saver<SetupDraft, String> = Saver(
    save = { draftJson.encodeToString(SetupDraft.serializer(), it) },
    restore = { runCatching { draftJson.decodeFromString(SetupDraft.serializer(), it) }.getOrNull() },
)

/** Keeps the optional question's ticks across rotation and process death. */
val SafetyAnswersSaver: Saver<SafetyAnswers, String> = Saver(
    save = { draftJson.encodeToString(SafetyAnswers.serializer(), it) },
    restore = { runCatching { draftJson.decodeFromString(SafetyAnswers.serializer(), it) }.getOrNull() },
)

private val draftJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

/** A weight the Hide weight field accepts (the rulers allow 30–200 kg). */
const val MIN_WEIGHT_KG = 25.0
const val MAX_WEIGHT_KG = 350.0

/** Where setup is: the intro, the three steps, or the kind under-18 ending. */
enum class SetupStep { INTRO, ABOUT, BODY, GOAL, MINOR }

/**
 * The Food tab's first open (§2.1): intro, then at most three steps, skippable at every step. Under 18 the kind
 * message ends setup with the diary without numbers. The food data offer at the end is the first place the app
 * may touch the network, and only on that tap (§7).
 */
@Composable
fun SetupScreen(
    today: LocalDate,
    defaultAsian: Boolean,
    downloadBytes: Long?,
    pounds: Boolean,
    onFinish: (SetupResult) -> Unit,
    onNotForMe: () -> Unit,
    initialStep: SetupStep = SetupStep.INTRO,
    initial: SetupDraft = SetupDraft(cutoffs = if (defaultAsian) BmiCutoffs.ASIAN else BmiCutoffs.WHO),
    initialDiaryOnly: Boolean = false,
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.DIET_EDIT)
    var step by rememberSaveable { mutableStateOf(initialStep) }
    var diaryOnly by rememberSaveable { mutableStateOf(initialDiaryOnly) }
    var d by rememberSaveable(stateSaver = SetupDraftSaver) { mutableStateOf(initial) }
    val margin = screenMargin()

    /**
     * [skipped]: Skip in the top bar. What the user never set is not saved as if they had: no height unless the
     * ruler was moved or step 2 was passed with Next, and Just track unless a goal was chosen on step 3.
     */
    fun finish(state: SetupState, download: Boolean, skipped: Boolean = false) {
        val adult = d.age(today)?.let { Safety.band(it) != AgeBand.MINOR } == true
        val base = d.toProfile(today)
        val heightKnown = adult && !diaryOnly && (d.heightSet || step == SetupStep.GOAL)
        val goalKnown = adult && !diaryOnly && step == SetupStep.GOAL && (!skipped || d.goalSet)
        onFinish(
            SetupResult(
                profile = base.copy(
                    heightCm = if (heightKnown) base.heightCm else null,
                    goal = if (goalKnown) base.goal else Goal.TRACK.name,
                ),
                weightKg = if (adult && !d.skipWeight && !diaryOnly && step == SetupStep.GOAL) d.weightKg else null,
                safety = if (adult) d.safety else null,
                state = state,
                justTrack = diaryOnly || !adult,
                hideCalories = d.hideCalories,
                hideWeight = d.hideWeight,
                hideBodyFat = d.hideBodyFat,
                wifiOnly = d.wifiOnly,
                download = download,
            ),
        )
    }

    val index = when (step) {
        SetupStep.ABOUT -> 1
        SetupStep.BODY -> 2
        SetupStep.GOAL, SetupStep.MINOR -> 3
        SetupStep.INTRO -> 0
    }
    KtScreen(
        topBar = {
            KtTopBar(
                onBack = when (step) {
                    SetupStep.INTRO -> null
                    SetupStep.ABOUT -> ({ step = SetupStep.INTRO })
                    SetupStep.BODY -> ({ step = SetupStep.ABOUT })
                    SetupStep.GOAL -> ({ step = SetupStep.BODY })
                    SetupStep.MINOR -> ({ step = SetupStep.ABOUT })
                },
            ) {
                if (step != SetupStep.INTRO && step != SetupStep.MINOR) {
                    // Skip: what's known so far; without a valid birth year the diary has no numbers.
                    KtButton(stringResource(R.string.diet_setup_skip), { finish(SetupState.DIARY, false, skipped = true) }, style = KtButtonStyle.Ghost)
                }
            }
        },
        stickyBar = {
            Column(Modifier.fillMaxWidth()) {
                Hairline()
                Column(Modifier.navigationBarsPadding().padding(horizontal = margin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (step) {
                        SetupStep.INTRO -> {
                            KtButton(stringResource(R.string.diet_setup_start), { diaryOnly = false; step = SetupStep.ABOUT }, Modifier.fillMaxWidth(), tall = true)
                            KtButton(stringResource(R.string.diet_setup_diary), { diaryOnly = true; step = SetupStep.ABOUT }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                            KtButton(stringResource(R.string.diet_setup_not_for_me), onNotForMe, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                        }
                        SetupStep.ABOUT -> {
                            val ready = d.ageReady(today)
                            val minor = d.age(today)?.let { Safety.band(it) == AgeBand.MINOR } == true
                            if (diaryOnly && ready && !minor) {
                                FinishButtons(downloadBytes, { finish(SetupState.DIARY, true) }, { finish(SetupState.DIARY, false) })
                            } else {
                                KtButton(
                                    stringResource(R.string.diet_setup_next),
                                    { step = if (minor) SetupStep.MINOR else SetupStep.BODY },
                                    Modifier.fillMaxWidth(), enabled = ready, tall = true,
                                )
                            }
                        }
                        SetupStep.BODY -> KtButton(stringResource(R.string.diet_setup_next), { step = SetupStep.GOAL }, Modifier.fillMaxWidth(), tall = true)
                        SetupStep.GOAL -> FinishButtons(downloadBytes, { finish(SetupState.DONE, true) }, { finish(SetupState.DONE, false) })
                        SetupStep.MINOR -> KtButton(stringResource(R.string.diet_minor_start), { finish(SetupState.DIARY, false) }, Modifier.fillMaxWidth(), tall = true)
                    }
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).stickyBarPadding(),
            verticalArrangement = Arrangement.spacedBy(FormGap),
        ) {
            if (index > 0) StepTicks(index, 3)
            when (step) {
                SetupStep.INTRO -> Intro()
                SetupStep.ABOUT -> {
                    AboutYou(d, today) { d = it }
                    val minor = d.age(today)?.let { Safety.band(it) == AgeBand.MINOR } == true
                    if (diaryOnly && d.ageReady(today) && !minor) DataOfferCard(downloadBytes, d.wifiOnly) { d = d.copy(wifiOnly = it) }
                }
                SetupStep.BODY -> BodyFields(d, pounds, hideWeight = false) { d = it }
                SetupStep.GOAL -> {
                    GoalFields(d, today) { d = it }
                    DataOfferCard(downloadBytes, d.wifiOnly) { d = d.copy(wifiOnly = it) }
                }
                SetupStep.MINOR -> MinorMessage()
            }
        }
    }
}

@Composable
private fun Intro() {
    val c = Kt.colors
    PoseGlyph(Vignettes.restDay, Modifier.fillMaxWidth().height(160.dp), motion = GlyphMotion.Still(1), stroke = 3.5.dp)
    Headline(stringResource(R.string.diet_intro_title), style = Kt.type.displayS)
    Text(stringResource(R.string.diet_intro_body), style = Kt.type.body, color = c.ink)
    AnnotationText(stringResource(R.string.diet_privacy_chip), color = c.ink)
    Text(stringResource(R.string.diet_disclaimer), style = Kt.type.bodyS, color = c.inkMuted)
}

/** Step 1: birth year (and the birthday question at exactly 18), then the optional question. */
@Composable
fun AboutYou(d: SetupDraft, today: LocalDate, onChange: (SetupDraft) -> Unit) {
    val c = Kt.colors
    Headline(stringResource(R.string.diet_about_title))
    BirthYearFields(d, today, onChange, hint = stringResource(R.string.diet_birth_year_hint))
    val minor = d.age(today)?.let { Safety.band(it) == AgeBand.MINOR } == true
    if (!minor) {
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.diet_conditions_q), style = Kt.type.titleS, color = c.ink)
        Text(stringResource(R.string.diet_conditions_sub), style = Kt.type.bodyS, color = c.inkMuted)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CheckRow(stringResource(R.string.diet_condition_pregnant), d.safety.pregnantOrBreastfeeding) { onChange(d.copy(safety = d.safety.copy(pregnantOrBreastfeeding = it), noneApply = false)) }
            CheckRow(stringResource(R.string.diet_condition_ed), d.safety.eatingDisorder) { onChange(d.copy(safety = d.safety.copy(eatingDisorder = it), noneApply = false)) }
            CheckRow(stringResource(R.string.diet_condition_health), d.safety.healthCondition) { onChange(d.copy(safety = d.safety.copy(healthCondition = it), noneApply = false)) }
            CheckRow(stringResource(R.string.diet_condition_none), d.noneApply) { onChange(d.copy(noneApply = it, safety = if (it) SafetyAnswers() else d.safety)) }
        }
        Text(stringResource(R.string.diet_conditions_kept), style = Kt.type.bodyS, color = c.inkMuted)
    }
}

/** The birth year field, its range note, and at exactly 18 "Have you had your birthday this year?" (setup and Profile). */
@Composable
fun BirthYearFields(d: SetupDraft, today: LocalDate, onChange: (SetupDraft) -> Unit, hint: String? = null, last: Boolean = true) {
    DietField(stringResource(R.string.diet_birth_year), d.birthYear, { onChange(d.copy(birthYear = it.take(4), birthdayPassed = null)) }, number = true, hint = hint, last = last)
    val y = d.year()
    if (y != null && d.birthYear.length == 4 && !Safety.validBirthYear(y, today.year)) {
        Text(stringResource(R.string.diet_birth_year_check), style = Kt.type.bodyS, color = Kt.colors.ink)
    }
    if (y != null && Safety.validBirthYear(y, today.year) && Safety.needsBirthdayQuestion(y, today.year)) {
        ChoiceChips(
            listOf(true to stringResource(R.string.diet_yes), false to stringResource(R.string.diet_no)),
            d.birthdayPassed, { onChange(d.copy(birthdayPassed = it)) }, label = stringResource(R.string.diet_birthday_q),
        )
    }
}

/** A tick-box row: 48dp+, the box shows a tick (never colour alone). */
@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Kt.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .focusRing(KtShape.plate)
            .clip(KtShape.plate)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(KtShape.plate)
                .then(if (checked) Modifier.background(c.ink, KtShape.plate) else Modifier.border(1.5.dp, c.outline, KtShape.plate)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(Icons.Filled.Check, null, tint = c.bg, modifier = Modifier.size(18.dp))
        }
        Text(text, style = Kt.type.body, color = c.ink, modifier = Modifier.weight(1f))
    }
}

/** Step 2: sex for the estimate, height, weight (or skip), activity, diet preference, BMI cut-offs. */
@Composable
fun BodyFields(d: SetupDraft, pounds: Boolean, hideWeight: Boolean, onChange: (SetupDraft) -> Unit) {
    val c = Kt.colors
    Headline(stringResource(R.string.diet_body_title))
    ChoiceChips(
        listOf(EstimateSex.M to stringResource(R.string.diet_sex_m), EstimateSex.F to stringResource(R.string.diet_sex_f), EstimateSex.X to stringResource(R.string.diet_sex_x)),
        d.sex, { onChange(d.copy(sex = it)) }, label = stringResource(R.string.diet_sex_q),
    )
    AnnotationText(stringResource(R.string.diet_height))
    val inches = (d.heightCm / 2.54).roundToInt()
    TickRuler(
        value = d.heightCm.coerceIn(120, 220), range = 120..220, step = 1, isMajor = { it % 10 == 0 },
        onValueChange = { onChange(d.copy(heightCm = it, heightSet = true)) },
        readout = stringResource(R.string.diet_height_readout, d.heightCm),
        description = stringResource(R.string.diet_height),
        tickLabel = { it.toString() },
    )
    AnnotationText(stringResource(R.string.diet_height_ftin, inches / 12, inches % 12), Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    AnnotationText(stringResource(R.string.diet_weight))
    if (d.skipWeight) {
        Text(stringResource(R.string.diet_weight_skipped), style = Kt.type.bodyS, color = c.inkMuted)
        KtButton(stringResource(R.string.diet_weight_add), { onChange(d.copy(skipWeight = false)) }, style = KtButtonStyle.Outlined)
    } else {
        if (hideWeight) {
            // Hide weight: a numeric field that starts empty and never shows the saved value (§2.8).
            // Only a plausible weight (25–350 kg) is taken; anything else holds Save with a note.
            var typed by rememberSaveable { mutableStateOf("") }
            DietField(stringResource(if (pounds) R.string.diet_weight_lb else R.string.diet_weight_kg), typed, { v ->
                typed = v
                val kg = parseNumber(v)?.let { w -> if (pounds) w * 0.45359237 else w }
                val ok = kg != null && kg in MIN_WEIGHT_KG..MAX_WEIGHT_KG
                onChange(if (ok) d.copy(weightKg = kg!!, weightError = false) else d.copy(weightError = v.isNotBlank()))
            }, decimal = true, last = true)
            if (d.weightError) Text(stringResource(R.string.diet_weight_check), style = Kt.type.bodyS, color = c.ink)
        } else if (pounds) {
            val lb = (d.weightKg / 0.45359237).roundToInt().coerceIn(66, 440)
            TickRuler(
                value = lb, range = 66..440, step = 1, isMajor = { it % 40 == 0 },
                onValueChange = { onChange(d.copy(weightKg = it * 0.45359237)) },
                readout = stringResource(R.string.diet_weight_lb_readout, lb),
                description = stringResource(R.string.diet_weight),
                tickLabel = { it.toString() },
            )
        } else {
            val kg = d.weightKg.roundToInt().coerceIn(30, 200)
            TickRuler(
                value = kg, range = 30..200, step = 1, isMajor = { it % 20 == 0 },
                onValueChange = { onChange(d.copy(weightKg = it.toDouble())) },
                readout = stringResource(R.string.diet_weight_kg_readout, kg),
                description = stringResource(R.string.diet_weight),
                tickLabel = { it.toString() },
            )
        }
        KtButton(stringResource(R.string.diet_weight_skip), { onChange(d.copy(skipWeight = true)) }, style = KtButtonStyle.Ghost)
    }
    AnnotationText(stringResource(R.string.diet_activity))
    RowGroup {
        Activity.entries.forEachIndexed { i, a ->
            if (i > 0) RowDivider()
            RadioRow(activityLabel(a), activitySub(a), d.activity == a) { onChange(d.copy(activity = a)) }
        }
    }
    ChoiceChips(
        listOf("VEG" to stringResource(R.string.diet_pref_veg), "EGG" to stringResource(R.string.diet_pref_egg), "NONVEG" to stringResource(R.string.diet_pref_nonveg), "ANY" to stringResource(R.string.diet_pref_any)),
        d.dietPref, { onChange(d.copy(dietPref = it)) }, label = stringResource(R.string.diet_pref),
    )
    ChoiceChips(
        listOf(BmiCutoffs.ASIAN to stringResource(R.string.diet_cutoffs_asian), BmiCutoffs.WHO to stringResource(R.string.diet_cutoffs_who)),
        d.cutoffs, { onChange(d.copy(cutoffs = it)) }, label = stringResource(R.string.diet_cutoffs),
    )
    Text(stringResource(R.string.diet_cutoffs_note), style = Kt.type.bodyS, color = c.inkMuted)
}

@Composable
fun activityLabel(a: Activity): String = stringResource(
    when (a) {
        Activity.SEDENTARY -> R.string.diet_activity_sedentary
        Activity.LIGHT -> R.string.diet_activity_light
        Activity.MODERATE -> R.string.diet_activity_moderate
        Activity.VERY -> R.string.diet_activity_very
        Activity.EXTREME -> R.string.diet_activity_extreme
    },
)

@Composable
fun activitySub(a: Activity): String = stringResource(
    when (a) {
        Activity.SEDENTARY -> R.string.diet_activity_sedentary_sub
        Activity.LIGHT -> R.string.diet_activity_light_sub
        Activity.MODERATE -> R.string.diet_activity_moderate_sub
        Activity.VERY -> R.string.diet_activity_very_sub
        Activity.EXTREME -> R.string.diet_activity_extreme_sub
    },
)

/** A single-choice row in a group: title, subtitle, a ring that fills with a tick when chosen. */
@Composable
fun RadioRow(title: String, subtitle: String?, selected: Boolean, onSelect: () -> Unit) {
    val c = Kt.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing(KtShape.plate)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kt.type.titleS, color = c.ink)
            if (subtitle != null) Text(subtitle, style = Kt.type.bodyS, color = c.inkMuted)
        }
        Box(
            Modifier
                .size(24.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .then(
                    if (selected) Modifier.background(c.ink, androidx.compose.foundation.shape.CircleShape)
                    else Modifier.border(1.5.dp, c.outline, androidx.compose.foundation.shape.CircleShape),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Filled.Check, null, tint = c.bg, modifier = Modifier.size(16.dp))
        }
    }
}

/** Step 3: goal (Lose only at BMI 18.5 and above; only Just track without a weight), pace, display choices. */
@Composable
fun GoalFields(d: SetupDraft, today: LocalDate, showDisplay: Boolean = true, onChange: (SetupDraft) -> Unit) {
    val c = Kt.colors
    Headline(stringResource(R.string.diet_goal_title))
    val goals = buildList {
        if (!d.skipWeight) {
            if (d.loseAllowed()) add(Goal.LOSE to stringResource(R.string.diet_goal_lose))
            add(Goal.MAINTAIN to stringResource(R.string.diet_goal_maintain))
            add(Goal.GAIN to stringResource(R.string.diet_goal_gain))
        }
        add(Goal.TRACK to stringResource(R.string.diet_goal_track))
    }
    ChoiceChips(goals, d.effectiveGoal(), { onChange(d.copy(goal = it, goalSet = true)) }, label = stringResource(R.string.diet_goal))
    if (d.skipWeight) Text(stringResource(R.string.diet_goal_weight_later), style = Kt.type.bodyS, color = c.inkMuted)
    if (!d.skipWeight && !d.loseAllowed()) Text(stringResource(R.string.diet_goal_no_lose), style = Kt.type.bodyS, color = c.inkMuted)
    if (d.effectiveGoal() == Goal.LOSE) {
        ChoiceChips(
            listOf(
                Pace.GENTLE to stringResource(R.string.diet_pace_gentle),
                Pace.STEADY to stringResource(R.string.diet_pace_steady),
                Pace.FASTER to stringResource(R.string.diet_pace_faster),
            ),
            d.pace, { onChange(d.copy(pace = it)) }, label = stringResource(R.string.diet_pace),
        )
    }
    if (d.age(today)?.let { Safety.band(it) == AgeBand.SENIOR } == true) {
        Text(stringResource(R.string.diet_senior_note), style = Kt.type.bodyS, color = c.ink)
    }
    if (!showDisplay) return
    AnnotationText(stringResource(R.string.diet_display))
    RowGroup {
        KtRow(stringResource(R.string.diet_hide_calories), checked = d.hideCalories, onCheckedChange = { onChange(d.copy(hideCalories = it)) }, horizontalPadding = 16.dp)
        RowDivider()
        KtRow(stringResource(R.string.diet_hide_weight), checked = d.hideWeight, onCheckedChange = { onChange(d.copy(hideWeight = it)) }, horizontalPadding = 16.dp)
        RowDivider()
        KtRow(stringResource(R.string.diet_hide_body_fat), checked = d.hideBodyFat, onCheckedChange = { onChange(d.copy(hideBodyFat = it)) }, horizontalPadding = 16.dp)
    }
}

/** Under 18: the kind message (BN §4.1); setup ends with the diary without numbers. */
@Composable
private fun MinorMessage() {
    PoseGlyph(Vignettes.restDay, Modifier.fillMaxWidth().height(144.dp), motion = GlyphMotion.Still(1), stroke = 3.5.dp)
    Headline(stringResource(R.string.diet_minor_title))
    Text(stringResource(R.string.diet_minor_body), style = Kt.type.body, color = Kt.colors.ink)
}

/** The food data offer (§2.1): size from the bundled manifest, nothing uploaded, Wi-Fi only (on). */
@Composable
fun DataOfferCard(downloadBytes: Long?, wifiOnly: Boolean, onWifi: (Boolean) -> Unit) {
    val c = Kt.colors
    KtCard(padding = 0.dp) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text(
                stringResource(if (downloadBytes != null) R.string.food_data_title else R.string.food_data_title_nosize),
                style = Kt.type.title, color = c.ink,
            )
            if (downloadBytes != null) {
                Spacer(Modifier.height(4.dp))
                AnnotationText(stringResource(R.string.food_data_size, DietFormat.mb(downloadBytes)))
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.diet_offer_body), style = Kt.type.bodyS, color = c.inkMuted)
        }
        KtRow(stringResource(R.string.diet_wifi_only), checked = wifiOnly, onCheckedChange = onWifi, horizontalPadding = 16.dp)
    }
}

@Composable
private fun FinishButtons(downloadBytes: Long?, onDownload: () -> Unit, onFinish: () -> Unit) {
    if (downloadBytes != null) {
        KtButton(stringResource(R.string.diet_download_finish), onDownload, Modifier.fillMaxWidth(), tall = true)
        KtButton(stringResource(R.string.diet_finish_without), onFinish, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    } else {
        KtButton(stringResource(R.string.diet_finish), onFinish, Modifier.fillMaxWidth(), tall = true)
    }
}
