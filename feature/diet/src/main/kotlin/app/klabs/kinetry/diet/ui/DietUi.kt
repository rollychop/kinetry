package app.klabs.kinetry.diet.ui

import app.klabs.kinetry.core.diet.Activity
import app.klabs.kinetry.core.diet.AgeBand
import app.klabs.kinetry.core.diet.BfEstimate
import app.klabs.kinetry.core.diet.BfMethod
import app.klabs.kinetry.core.diet.BodySites
import app.klabs.kinetry.core.diet.SiteReading
import app.klabs.kinetry.core.diet.BmiClass
import app.klabs.kinetry.core.diet.BmiCutoffs
import app.klabs.kinetry.core.diet.BodyComp
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.core.diet.Insight
import app.klabs.kinetry.core.diet.Trend
import app.klabs.kinetry.core.diet.TrendPoint
import app.klabs.kinetry.core.diet.WeightPoint
import app.klabs.kinetry.core.diet.DaySummary
import app.klabs.kinetry.core.diet.Diary
import app.klabs.kinetry.core.diet.DiaryItem
import app.klabs.kinetry.core.diet.DietMode
import app.klabs.kinetry.core.diet.EstimateSex
import app.klabs.kinetry.core.diet.FoodGroup
import app.klabs.kinetry.core.diet.Goal
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.Safety
import app.klabs.kinetry.core.diet.TargetInput
import app.klabs.kinetry.core.diet.TargetMath
import app.klabs.kinetry.core.diet.Targets
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DayStatus
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.data.user.TargetSnapshot
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.DietSettings
import java.time.LocalDate

/** The base pack's state for the data card and Settings → Downloads. */
data class PackUi(
    val installed: Boolean = false,
    /** Download size from the bundled manifest. */
    val downloadBytes: Long? = null,
    val installedBytes: Long? = null,
    val version: Int? = null,
    val progress: PackProgress = PackProgress(PackProgress.State.IDLE),
    val metered: Boolean = false,
    /** The newest pack version in the bundled manifest (what an app update brings). */
    val latestVersion: Int? = null,
)

/** A measurement site's latest value and the day it was taken. */
data class Measured(val cm: Double, val day: Long)

/** Adaptive TDEE's progress for "Learning from your logs · 9 of 14 complete days" (§2.8 item 4). */
data class AdaptiveStatus(val completeDays: Int, val weighIns: Int, val ready: Boolean)

/** Everything the Food tab, its Today card and Settings → Diet show. Pure data, so screenshots can build it. */
data class DietUi(
    val settings: DietSettings = DietSettings(),
    val profile: DietProfile? = null,
    /** The stored safety outcome; null when it hasn't been answered on this phone (after a restore). */
    val safety: NoTargetsReason? = null,
    val weightKg: Double? = null,
    val today: LocalDate = LocalDate.now(),
    val hour: Int = 12,
    val entries: List<FoodLogEntry> = emptyList(),
    val waterMl: Int = 0,
    val day: DayStatus? = null,
    val pack: PackUi = PackUi(),
    /** The India barcode pack (D4), downloaded on its own from the barcode screen or Downloads. */
    val barcodePack: PackUi = PackUi(),
    val loaded: Boolean = true,
    /** The app's weight unit is pounds (weight follows the app's kg/lb). */
    val pounds: Boolean = false,
    /** Every weigh-in, oldest first (D3). */
    val weighIns: List<WeighIn> = emptyList(),
    /** Every measurement, oldest first. */
    val measurements: List<Measurement> = emptyList(),
    /** The latest adaptive TDEE snapshot (null: the formula alone). */
    val snapshot: TargetSnapshot? = null,
    /** The gentle flags on screen now (already throttled). */
    val flags: List<FlagKind> = emptyList(),
    /** Adaptive TDEE's counts, read when the Food tab opens. */
    val adaptive: AdaptiveStatus? = null,
) {
    val sex: EstimateSex get() = EstimateSex.entries.firstOrNull { it.name == profile?.sexForEstimate } ?: EstimateSex.X
    val cutoffs: BmiCutoffs get() = if (profile?.bmiCutoffs == BmiCutoffs.WHO.name) BmiCutoffs.WHO else BmiCutoffs.ASIAN

    /** The latest value of each site (sites are measured on their own days; the Measurements card lists these). */
    val waist: Measured? get() = measurements.lastOrNull { it.waistCm != null }?.let { Measured(it.waistCm!!, it.epochDay) }
    val neck: Measured? get() = measurements.lastOrNull { it.neckCm != null }?.let { Measured(it.neckCm!!, it.epochDay) }
    val hip: Measured? get() = measurements.lastOrNull { it.hipCm != null }?.let { Measured(it.hipCm!!, it.epochDay) }
    val device: Measurement? get() = measurements.lastOrNull { it.deviceBfPct != null }

    /**
     * The readings the body fat estimate may combine (D3 review #3): neck and hip within 30 days of the waist, a
     * scale or scan value at most 90 days old and not older than the waist.
     */
    val sites: BodySites by lazy {
        BodySites.pick(
            waist?.let { SiteReading(it.cm, it.day) }, neck?.let { SiteReading(it.cm, it.day) }, hip?.let { SiteReading(it.cm, it.day) },
            device?.let { d -> d.deviceBfPct?.let { SiteReading(it, d.epochDay) } }, today.toEpochDay(),
        )
    }

    /**
     * Pregnancy or a health condition (which includes the eating-disorder answer) was given: no targets, and no
     * BMI, waist or body fat verdicts either (they don't apply in pregnancy and read as judgement; D3 UI #1).
     */
    val noTargetsReason: Boolean get() = safety == NoTargetsReason.PREGNANCY_OR_BREASTFEEDING || safety == NoTargetsReason.HEALTH_CONDITION

    /** The trend at each weigh-in (time-aware EMA). */
    val trend: List<TrendPoint> by lazy { Trend.ema(weighIns.map { WeightPoint(it.epochDay, it.kg) }) }

    /** Adults only: under 18 there are no body numbers at all (§3.1); none either with a no-targets reason. */
    private val bodyNumbers: Boolean get() = age?.let { it >= Safety.ADULT_AGE } == true && !noTargetsReason

    val bmi: Double? get() = if (bodyNumbers) weightKg?.let { w -> profile?.heightCm?.let { h -> BodyComp.bmi(w, h) } } else null
    val bmiClass: BmiClass? get() = bmi?.let { BodyComp.bmiClass(it, cutoffs) }
    val whtr: Double? get() = if (bodyNumbers) waist?.let { w -> profile?.heightCm?.let { h -> BodyComp.whtr(w.cm, h) } } else null

    /** The body fat estimate (device, tape or BMI), or null; adults only. */
    val bodyFat: BfEstimate? by lazy {
        if (!bodyNumbers) null
        else BodyComp.estimate(sex, profile?.heightCm, weightKg, age, sites.waist?.value, sites.neck?.value, sites.hip?.value, sites.device?.value)
    }

    /**
     * The body fat estimate as the Body tab shows it: under Hide weight the BMI-only one is left out, since with age
     * and height it gives the weight back (D3 review #9); the screen asks for the waist instead.
     */
    val bodyFatShown: BfEstimate? get() = bodyFat?.takeIf { !(settings.hideWeight && it.method == BfMethod.DEURENBERG) }

    /** "Higher body fat at a typical weight" as shown (Hide body fat drops its body-fat reason). */
    val insight: Insight? by lazy {
        if (!bodyNumbers) null else BodyComp.insight(sex, age, weightKg, profile?.heightCm, sites.waist?.value, bodyFat, cutoffs, settings.hideBodyFat)
    }

    /** The same rule for the protein target, which doesn't depend on what is shown. */
    private val insightForTargets: Insight? by lazy {
        if (!bodyNumbers) null else BodyComp.insight(sex, age, weightKg, profile?.heightCm, sites.waist?.value, bodyFat, cutoffs, hideBodyFat = false)
    }

    /**
     * A body fat value Katch–McArdle may use (device or tape; never BMI only, never a re-measure result, never
     * readings over 90 days old), when the user chose to use it.
     */
    val bodyFatForBmr: Double? get() = bodyFat?.takeIf {
        profile?.bfForBmr == true && it.method.usableForBmr && !it.remeasure && !sites.old(today.toEpochDay())
    }?.pct

    /** Null without a valid birth year (no numbers); 17 at exactly 18 by year until this year's birthday answer. */
    val age: Int? get() = profile?.let { Safety.effectiveAge(it.birthYear, today.year, it.birthdayPassed, it.birthdayAnsweredYear) }

    /** "Have you had your birthday this year?" is due (exactly 18 by year, no answer given this year): a card in the Log. */
    val birthdayAnswerDue: Boolean get() = profile?.let { Safety.birthdayAnswerDue(it.birthYear, today.year, it.birthdayAnsweredYear) } == true
    val band: AgeBand? get() = age?.let(Safety::band)
    val goal: Goal? get() = profile?.goal?.let { g -> Goal.entries.firstOrNull { it.name == g } }

    val mode: DietMode get() = Safety.mode(age, safety, settings.justTrack, goal, weightKg != null && profile?.heightCm != null)

    val minor: Boolean get() = mode == DietMode.DIARY_NO_NUMBERS

    /** The safety question must be asked again (the answer is missing, as after a restore) before targets show. */
    val needsSafetyAnswer: Boolean get() = safety == null && !minor && profile != null

    val input: TargetInput? get() {
        val p = profile ?: return null
        val a = age ?: return null
        val kg = weightKg ?: return null
        val cm = p.heightCm ?: return null
        return TargetInput(
            sex = EstimateSex.entries.firstOrNull { it.name == p.sexForEstimate } ?: EstimateSex.X,
            kg = kg, cm = cm, age = a,
            activity = Activity.entries.firstOrNull { it.name == p.activity } ?: Activity.LIGHT,
            goal = goal ?: Goal.TRACK,
            ratePctPerWeek = p.ratePctPerWeek,
            gainPct = p.gainPct,
            cutoffs = if (p.bmiCutoffs == BmiCutoffs.WHO.name) BmiCutoffs.WHO else BmiCutoffs.ASIAN,
            customKcal = p.customKcal,
            bodyFatPct = bodyFatForBmr,
            higherFatAtTypicalWeight = insightForTargets != null,
            tdeeFactor = adaptiveFactor,
        )
    }

    /** Adaptive energy use as a factor on the formula's prior (1 until a snapshot says otherwise). */
    val adaptiveFactor: Double get() = snapshot?.takeIf { it.tdeePrior > 0 && it.tdeeUsed > 0 }?.let { it.tdeeUsed / it.tdeePrior } ?: 1.0

    /** Targets, only in targets mode. */
    val targets: Targets? get() = if (mode == DietMode.TARGETS) input?.let(TargetMath::compute) else null

    /** kcal shows nowhere for under-18s or with Hide calories on. */
    val showKcal: Boolean get() = !minor && !settings.hideCalories

    /** Nutrient amounts (protein, carbs, fat, fibre) show nowhere in the diary without numbers. */
    val showNutrients: Boolean get() = !minor

    /** An occasion day hides the target for the day (§2.2). */
    val occasion: Boolean get() = day?.occasion == true

    val slots: List<MealSlot> get() = Diary.slots(settings.showEarlyTea, settings.showLateNight)
    val currentSlot: MealSlot get() = Diary.slotAt(hour, slots)
    val nextSlot: MealSlot? get() = Diary.nextSlot(hour, slots)

    val summary: DaySummary get() = Diary.summary(entries.map { it.diaryItem() })

    fun slotEntries(slot: MealSlot): List<FoodLogEntry> = entries.filter { it.slot == slot.name }

    /** Glasses of water: the target's count, or the estimate for the sex (shown without being a target). */
    val glassesTotal: Int get() = targets?.waterGlasses
        ?: TargetMath.glasses(TargetMath.waterMl(EstimateSex.entries.firstOrNull { it.name == profile?.sexForEstimate } ?: EstimateSex.X))
    val glasses: Int get() = (waterMl / TargetMath.GLASS_ML).coerceAtMost(glassesTotal)
}

fun FoodLogEntry.diaryItem(): DiaryItem = DiaryItem(
    slot = MealSlot.entries.firstOrNull { it.name == slot } ?: MealSlot.SNACKS,
    totals = Nutrients(kcal, proteinG, carbsG, fatG, fibreG),
    group = FoodGroup.of(foodGroup),
    unit = unit,
    count = unitCount,
)

/** Search's three tabs under the field (§2.3). */
enum class SearchTab { RECENT, FAVOURITES, MINE }

/** A row in Recent or Favourites: the food and whether it is starred. */
data class ChoiceRow(val choice: FoodChoice, val favourite: Boolean)

data class SearchUi(
    val query: String = "",
    val tab: SearchTab = SearchTab.RECENT,
    val slot: MealSlot = MealSlot.LUNCH,
    val results: List<SearchRow> = emptyList(),
    val searched: Boolean = false,
    val recent: List<ChoiceRow> = emptyList(),
    val favourites: List<ChoiceRow> = emptyList(),
    val customs: List<CustomFood> = emptyList(),
    val plates: List<PlateWithItems> = emptyList(),
    val favouriteRefs: Set<String> = emptySet(),
)
