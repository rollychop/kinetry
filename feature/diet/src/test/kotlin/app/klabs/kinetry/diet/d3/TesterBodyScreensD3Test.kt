package app.klabs.kinetry.diet.d3

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.klabs.kinetry.core.diet.FlagKind
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.d2.allText
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.LengthUnit
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.WeighInScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Texts that give a weight away: a number with a weight unit, a BMI number, or one of the weights itself. */
internal fun weightLeaks(texts: List<String>, weights: List<Double>, pounds: Boolean = false): List<String> {
    // "किलो कैलोरी" is kilocalories, not kilograms.
    val unit = Regex("\\d+([.,]\\d+)?\\s*(kg|lb|किलो(?!\\s*कैलोरी)|पाउंड)", RegexOption.IGNORE_CASE)
    val bmi = Regex("BMI\\s*\\d")
    val values = weights.flatMap { kg -> listOf(kg, kg / 0.45359237).map { String.format(java.util.Locale.US, "%.1f", it) } }
    return texts.filter { t -> unit.containsMatchIn(t) || bmi.containsMatchIn(t) || values.any { v -> t.contains(v) } }
}

/** D3 tester: Hide weight in pounds and with every flag on screen, Hide body fat, minors, and process death. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h6000dp-xxhdpi")
class TesterBodyScreensD3Test {
    @get:Rule val rule = createComposeRule()
    private val none = object : FoodActions {}

    @Test fun hideWeightInPoundsWithEveryFlagLeavesNoWeight() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true, lengthUnit = LengthUnit.IN))
            .copy(pounds = true, flags = FlagKind.entries.toList())
        rule.setContent { Themed { FoodScreen(ui, none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        val all = rule.allText()
        assertTrue(all.any { it.startsWith("Trend:") }, "the Body tab rendered: $all")
        assertEquals(emptyList(), weightLeaks(all, BodySamples.weighIns.map { it.kg } + ui.trend.map { it.trend }, pounds = true))
    }

    @Test fun hideWeightTodayCardInPoundsLeavesNoWeight() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true)).copy(pounds = true)
        rule.setContent { Themed { FoodTodayCard(ui, {}, {}) } }
        rule.waitForIdle()
        assertEquals(emptyList(), weightLeaks(rule.allText(), BodySamples.weighIns.map { it.kg }, pounds = true))
    }

    @Test fun hideBodyFatLeavesNoPercentOnTheBodyTab() {
        val ms = listOf(Measurement(1, BodySamples.today.toEpochDay() - 2, waistCm = 90.0, neckCm = 38.0, deviceBfPct = 24.0, deviceLabel = "Scale", createdAt = 0))
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideBodyFat = true), measurements = ms)
        rule.setContent { Themed { FoodScreen(ui, none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        val pct = Regex("\\d+([.,]\\d+)?\\s*%")
        val found = rule.allText().filter { pct.containsMatchIn(it) && !it.contains("a week") && !it.contains("weekly") }
        assertEquals(emptyList(), found)
    }

    /** Under 18 there is no Body tab: asking for it shows the diary without a single body or energy number. */
    @Test fun aMinorAskingForTheBodyTabSeesNoNumbers() {
        val ui = BodySamples.ui().copy(profile = DietProfile(birthYear = BodySamples.today.year - 15, sexForEstimate = "F", heightCm = 155.0, goal = "LOSE"), safety = null)
        assertTrue(ui.minor)
        rule.setContent { Themed { androidx.compose.foundation.layout.Column { FoodScreen(ui, none, initialTab = FoodTab.BODY); FoodTodayCard(ui, {}, {}) } } }
        rule.waitForIdle()
        val all = rule.allText()
        val numbers = Regex("\\d+([.,]\\d+)?\\s*(kg|lb|kcal|%|किलो)", RegexOption.IGNORE_CASE)
        assertEquals(emptyList(), all.filter { numbers.containsMatchIn(it) || it.contains("BMI") || it.startsWith("Trend:") })
    }

    /** Process death on the hidden weigh-in screen after Save: still only "Saved", never the value. */
    @Test fun hiddenWeighInAfterSaveSurvivesProcessDeathWithoutTheValue() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        val restore = StateRestorationTester(rule)
        var saved: Double? = null
        restore.setContent { Themed { WeighInScreen(ui, onSave = { saved = it }, onBack = {}) } }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("71.3")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(71.3, saved)
        restore.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        val after = rule.allText()
        assertTrue(after.contains("Saved"), "$after")
        assertFalse(after.any { it.contains("71.3") }, "$after")
        assertEquals(emptyList(), weightLeaks(after, BodySamples.weighIns.map { it.kg } + 71.3))
    }
}

/** The same Hide weight checks in Hindi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi-w360dp-h6000dp-xxhdpi")
class TesterBodyScreensHindiD3Test {
    @get:Rule val rule = createComposeRule()
    private val none = object : FoodActions {}

    @Test fun hideWeightInHindiLeavesNoWeightOnBodyOrToday() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true)).copy(flags = FlagKind.entries.toList())
        rule.setContent { Themed { androidx.compose.foundation.layout.Column { FoodScreen(ui, none, initialTab = FoodTab.BODY); FoodTodayCard(ui, {}, {}) } } }
        rule.waitForIdle()
        val all = rule.allText()
        assertTrue(all.any { t -> t.any { it in '\u0900'..'\u097F' } }, "Hindi strings are on screen: ${all.take(10)}")
        assertEquals(emptyList(), weightLeaks(all, BodySamples.weighIns.map { it.kg } + ui.trend.map { it.trend }))
    }

    @Test fun withoutHideWeightHindiShowsKiloNotKg() {
        val ui = BodySamples.ui()
        rule.setContent { Themed { FoodScreen(ui, none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        val all = rule.allText()
        assertTrue(all.any { it.contains("किलो") }, "the weight unit is in Hindi: $all")
        assertFalse(all.any { Regex("\\d\\s*kg\\b").containsMatchIn(it) }, "no English unit left: ${all.filter { it.contains("kg") }}")
    }
}
