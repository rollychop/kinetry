package app.klabs.kinetry.ui

import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.core.diet.OilLevel
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.Serving
import app.klabs.kinetry.diet.data.pack.Food
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.pack.Portion
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.TargetSnapshot
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.ui.AdaptiveStatus
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Plate
import app.klabs.kinetry.diet.data.user.PlateWithItems
import app.klabs.kinetry.diet.data.asPlateItem
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.ChoiceRow
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.PackUi
import app.klabs.kinetry.diet.ui.SearchTab
import app.klabs.kinetry.diet.ui.SearchUi
import java.time.LocalDate

/** Diet screens' sample state for screenshots: an adult in Pune logging a usual Tuesday. */
object DietFixtures {
    val today: LocalDate = LocalDate.of(2026, 12, 22)
    private val day = today.toEpochDay()

    private fun food(
        id: String, name: String, hi: String?, kcal: Double, p: Double, c: Double, f: Double, fibre: Double, group: String, tag: String,
        portions: List<Triple<String, String?, Double>>, oil: Double? = null, source: String = "kin", low: Double? = null, high: Double? = null,
    ): FoodChoice {
        val rows = portions.mapIndexed { i, (u, size, g) -> Portion(i + 1, id, u, size, "1 $u", "1 $u", g) }
        return FoodChoice.fromPack(
            Food(id, source, id, name, hi, hi, null, "", group, tag, if (source == "kin") 1 else 0, 0, null, kcal, p, c, f, fibre, null, null, null, low, high, oil, 5, 900, 1),
            rows, 1,
        )
    }

    val roti = food("kin:roti", "Roti (chapati)", "रोटी", 280.0, 9.0, 52.0, 4.0, 9.0, "CEREAL", "VEG", listOf(Triple("roti", "S", 30.0), Triple("roti", "M", 40.0), Triple("roti", "L", 55.0)))
    val dal = food("kin:dal-tadka", "Dal tadka", "दाल तड़का", 110.0, 5.5, 14.0, 3.6, 3.0, "PULSE_PROTEIN", "VEG", listOf(Triple("katori", null, 150.0), Triple("bowl", null, 250.0)), oil = 1.6, low = 95.0, high = 135.0)
    val rice = food("kin:steamed-rice", "Steamed rice", "चावल", 130.0, 2.6, 28.0, 0.3, 0.4, "CEREAL", "VEG", listOf(Triple("katori", null, 150.0), Triple("plate", null, 250.0)))
    val curd = food("kin:curd", "Curd (dahi)", "दही", 60.0, 3.1, 4.4, 3.3, 0.0, "DAIRY", "VEG", listOf(Triple("katori", null, 120.0)))
    val chicken = food("kin:chicken-curry", "Chicken curry", "चिकन करी", 160.0, 14.0, 4.0, 9.5, 1.0, "PULSE_PROTEIN", "NONVEG", listOf(Triple("katori", null, 150.0)), oil = 3.0)
    val usdaRice = food("usda:168878", "Rice, white, cooked", null, 130.0, 2.7, 28.2, 0.3, 0.4, "CEREAL", "UNKNOWN", listOf(Triple("serving", null, 158.0)), source = "usda")
    val poha = food("kin:poha", "Poha", "पोहा", 180.0, 3.5, 30.0, 5.0, 2.0, "CEREAL", "VEG", listOf(Triple("plate", null, 200.0)), oil = 4.0)

    private fun e(f: FoodChoice, s: Serving, slot: MealSlot, id: Long) = f.toEntry(s, slot, day, id, "SEARCH").copy(id = id)

    val entries = listOf(
        e(poha, Serving("plate", 1.0), MealSlot.BREAKFAST, 1),
        e(roti, Serving("roti", 2.0, null), MealSlot.LUNCH, 2),
        e(dal, Serving("katori", 1.0, oil = OilLevel.MEDIUM), MealSlot.LUNCH, 3),
        e(rice, Serving("katori", 1.0), MealSlot.LUNCH, 4),
        e(curd, Serving("katori", 1.0), MealSlot.LUNCH, 5),
    )

    val profile = DietProfile(birthYear = 1994, sexForEstimate = "M", heightCm = 172.0, activity = "MODERATE", goal = "LOSE", dietPref = "VEG")

    val installed = PackUi(installed = true, downloadBytes = 406_317, installedBytes = 1_617_920, version = 1)
    val notInstalled = PackUi(installed = false, downloadBytes = 406_317)

    fun ui(
        settings: DietSettings = DietSettings(setupState = SetupState.DONE),
        entries: List<app.klabs.kinetry.diet.data.user.FoodLogEntry> = this.entries,
        pack: PackUi = installed,
        profile: DietProfile? = this.profile,
        safety: NoTargetsReason? = NoTargetsReason.NONE,
        weight: Double? = 71.0,
        water: Int = 1250,
        weighIns: List<WeighIn> = emptyList(),
        measurements: List<Measurement> = emptyList(),
        flags: List<FlagKind> = emptyList(),
        snapshot: TargetSnapshot? = null,
        adaptive: AdaptiveStatus? = null,
    ) = DietUi(
        settings = settings, profile = profile, safety = safety, weightKg = weighIns.lastOrNull()?.kg ?: weight, today = today, hour = 13, entries = entries,
        waterMl = water, pack = pack, weighIns = weighIns, measurements = measurements, flags = flags, snapshot = snapshot, adaptive = adaptive,
    )

    /**
     * About four months of weigh-ins, mostly twice a week, with a three-week break in the autumn (the chart's dashed
     * gap) and a slow downward drift with day-to-day water swings.
     */
    val weighIns: List<WeighIn> = run {
        val days = (0..120 step 3).map { 120 - it }.filter { it !in 58..80 } + listOf(1, 0)
        days.distinct().sortedDescending().map { back ->
            val i = 120 - back
            val swing = listOf(0.35, -0.2, 0.1, -0.3, 0.25, -0.05)[i % 6]
            WeighIn(day - back, 68.2 - i * 0.014 + swing, 0)
        }
    }

    val measurements = listOf(
        Measurement(1, day - 30, waistCm = 89.5, neckCm = 37.5, createdAt = 0),
        Measurement(2, day - 3, waistCm = 88.0, createdAt = 0),
    )

    /** An adult with body data: waist, neck and weigh-ins (the insight shows). */
    fun body(settings: DietSettings = DietSettings(setupState = SetupState.DONE, akaShown = false), flags: List<FlagKind> = emptyList()) =
        ui(settings = settings, weighIns = weighIns, measurements = measurements, flags = flags)

    val plate = PlateWithItems(Plate(1, "Usual lunch", 0, 0), entries.filter { it.slot == "LUNCH" }.mapIndexed { i, en -> en.asPlateItem(i) })

    val custom = CustomFood(7, "Masala peanuts", "मसाला मूंगफली", "PER_SERVING", 250.0, 9.0, 12.0, 18.0, 3.0, "1 packet", null, null, 0, 0)

    val searchResults = SearchUi(
        query = "dal", slot = MealSlot.LUNCH, searched = true,
        results = listOf(
            SearchRow.FoodRow(dal, loggedBefore = true),
            SearchRow.FoodRow(food("kin:moong-dal", "Moong dal", "मूँग दाल", 95.0, 6.0, 12.0, 2.2, 3.4, "PULSE_PROTEIN", "VEG", listOf(Triple("katori", null, 150.0)))),
            SearchRow.FoodRow(food("kin:dal-makhani", "Dal makhani", "दाल मखनी", 150.0, 6.0, 15.0, 7.5, 4.0, "PULSE_PROTEIN", "VEG", listOf(Triple("katori", null, 150.0)), oil = 4.0)),
            SearchRow.FoodRow(food("cofid:13-030", "Lentils, red, split, dried, boiled in unsalted water", null, 100.0, 7.6, 17.5, 0.4, 1.9, "PULSE_PROTEIN", "UNKNOWN", listOf(Triple("katori", null, 150.0)), source = "cofid")),
        ),
        favouriteRefs = setOf("base:kin:dal-tadka"),
    )

    val searchRecent = SearchUi(
        slot = MealSlot.LUNCH, tab = SearchTab.RECENT,
        recent = listOf(ChoiceRow(roti, true), ChoiceRow(dal, true), ChoiceRow(rice, false), ChoiceRow(curd, false), ChoiceRow(poha, false), ChoiceRow(usdaRice, false)),
        favouriteRefs = setOf("base:kin:roti", "base:kin:dal-tadka"),
    )

    val searchMine = SearchUi(slot = MealSlot.LUNCH, tab = SearchTab.MINE, plates = listOf(plate), customs = listOf(custom))

    val downloading = notInstalled.copy(progress = PackProgress(PackProgress.State.RUNNING, 162_000, 406_317))
}
