package app.klabs.kinetry.diet.d2

import app.klabs.kinetry.diet.R
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.SearchRow
import app.klabs.kinetry.diet.data.pack.Food
import app.klabs.kinetry.diet.data.pack.Portion
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietSettingsActions
import app.klabs.kinetry.diet.ui.DietSettingsScreen
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.ui.SearchUi
import app.klabs.kinetry.diet.ui.ServingContent
import app.klabs.kinetry.diet.ui.TargetsScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertTrue

/** Sample diet state for screen tests: an adult with targets and a few logged foods. */
object DietSamples {
    val today: LocalDate = LocalDate.of(2026, 12, 22)

    fun food(id: String, name: String, hi: String?, kcal: Double, protein: Double, group: String, tag: String, oil: Double? = null, unit: String = "katori", grams: Double = 150.0, source: String = "kin"): FoodChoice =
        FoodChoice.fromPack(
            Food(id, source, id, name, hi, hi, null, "", group, tag, 1, 0, null, kcal, protein, kcal / 8, kcal / 30, 3.0, null, null, null, null, null, oil, 5, 900, 1),
            listOf(Portion(1, id, unit, null, "1 $unit", "1 $unit", grams)),
            1,
        )

    val roti = food("kin:roti", "Roti (chapati)", "रोटी", 280.0, 9.0, "CEREAL", "VEG", unit = "roti", grams = 40.0)
    val dal = food("kin:dal-tadka", "Dal tadka", "दाल तड़का", 110.0, 5.5, "PULSE_PROTEIN", "VEG", oil = 1.6)
    val rice = food("usda:168878", "Rice, white, cooked", null, 130.0, 2.7, "CEREAL", "UNKNOWN", source = "usda")

    val profile = DietProfile(birthYear = 1994, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "LOSE")

    fun ui(settings: DietSettings = DietSettings(setupState = SetupState.DONE)): DietUi {
        val day = today.toEpochDay()
        val entries = listOf(
            roti.toEntry(serving("roti", 2.0), MealSlot.BREAKFAST, day, 1L, "SEARCH").copy(id = 1),
            dal.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 2L, "SEARCH").copy(id = 2),
            rice.toEntry(serving("katori", 1.0), MealSlot.LUNCH, day, 3L, "SEARCH").copy(id = 3),
        )
        return DietUi(settings = settings, profile = profile, safety = NoTargetsReason.NONE, weightKg = 72.0, today = today, hour = 13, entries = entries, waterMl = 1250)
    }

    val search = SearchUi(query = "dal", slot = MealSlot.LUNCH, results = listOf(SearchRow.FoodRow(dal, true), SearchRow.FoodRow(rice)), searched = true)
}

/**
 * docs/diet-plan.md §2.10 acceptance 4: with Hide calories on, no diet screen's text (texts, content descriptions,
 * state descriptions) holds a kcal figure, in English or Hindi.
 */
abstract class HideCaloriesBase {
    @get:Rule val rule = createComposeRule()
    /**
     * Any "kcal" or Hindi "कैलोरी" (the app's Hindi word for kcal, so the Hindi run checks something), except in the
     * strings that name the Hide calories setting itself.
     */
    private val kcal = Regex("kcal|कैलोरी", RegexOption.IGNORE_CASE)
    private val settingNames: Set<String> by lazy {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        setOf(R.string.diet_hide_calories, R.string.diet_hide_calories_sub).map { ctx.getString(it) }.toSet()
    }
    private fun showsKcal(t: String) = kcal.containsMatchIn(t) && t !in settingNames

    private fun texts(content: @Composable () -> Unit): List<String> {
        rule.setContent { Themed(content) }
        rule.waitForIdle()
        return rule.allText()
    }

    private val hidden = DietSamples.ui(DietSettings(setupState = SetupState.DONE, hideCalories = true))

    private fun assertNoKcal(name: String, content: @Composable () -> Unit) {
        val found = texts(content).filter(::showsKcal)
        assertTrue(found.isEmpty(), "$name shows kcal with Hide calories on: $found")
    }

    @Test fun log() = assertNoKcal("Log") { FoodScreen(hidden, object : FoodActions {}) }
    @Test fun body() = assertNoKcal("Body") { FoodScreen(hidden, object : FoodActions {}, initialTab = FoodTab.BODY) }
    @Test fun search() = assertNoKcal("Search") { SearchScreen(DietSamples.search, true, 400_000, hidden.showKcal, object : SearchActions {}) }
    @Test fun sheet() = assertNoKcal("Serving sheet") {
        ServingContent(DietSamples.dal, DietSamples.dal.defaultServing(), MealSlot.LUNCH, hidden.slots, hidden.showKcal, { _, _ -> })
    }
    @Test fun today() = assertNoKcal("Today card") { FoodTodayCard(hidden, {}, {}) }
    @Test fun targets() = assertNoKcal("Targets") { TargetsScreen(hidden, {}, {}, {}) }
    @Test fun settings() = assertNoKcal("Settings") { DietSettingsScreen(hidden, object : DietSettingsActions {}) }

    /** The check isn't empty: with Hide calories off the log does show kcal. */
    @Test fun shownWhenNotHidden() {
        val found = texts { FoodScreen(DietSamples.ui(), object : FoodActions {}) }.filter(::showsKcal)
        assertTrue(found.isNotEmpty())
        // In Hindi the figures carry "कैलोरी", so the Hindi run's check matches real text too.
        val word = org.robolectric.RuntimeEnvironment.getApplication().getString(R.string.food_kcal_approx, "1")
        assertTrue(found.any { t -> t.contains(word.split(' ').last(), ignoreCase = true) }, "$found")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class HideCaloriesTextTest : HideCaloriesBase()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class HideCaloriesTextHindiTest : HideCaloriesBase()
