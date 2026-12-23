package app.klabs.kinetry.diet.ui

import app.klabs.kinetry.core.diet.Activity
import app.klabs.kinetry.core.diet.AgeBand
import app.klabs.kinetry.core.diet.BmiCutoffs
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
import app.klabs.kinetry.diet.data.user.PlateWithItems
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
    val loaded: Boolean = true,
    /** The app's weight unit is pounds (weight follows the app's kg/lb). */
    val pounds: Boolean = false,
) {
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
        )
    }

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
