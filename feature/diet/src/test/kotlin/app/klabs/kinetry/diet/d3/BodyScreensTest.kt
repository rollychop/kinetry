package app.klabs.kinetry.diet.d3

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.d2.allText
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.data.user.Measurement
import app.klabs.kinetry.diet.data.user.WeighIn
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.FoodActions
import app.klabs.kinetry.diet.ui.FoodScreen
import app.klabs.kinetry.diet.ui.FoodTab
import app.klabs.kinetry.diet.ui.FoodTodayCard
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.diet.ui.WeighInScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Sample Body state: an adult man, 175 cm, weighed over five weeks, with a waist that fires the insight. */
object BodySamples {
    val today: LocalDate = LocalDate.of(2026, 12, 22)
    private val day = today.toEpochDay()
    val profile = DietProfile(birthYear = 1990, sexForEstimate = "M", heightCm = 175.0, activity = "MODERATE", goal = "LOSE")
    val weighIns = listOf(35L, 31L, 28L, 24L, 21L, 17L, 14L, 10L, 7L, 3L, 0L).mapIndexed { i, back -> WeighIn(day - back, 70.0 - i * 0.12 + (if (i % 2 == 0) 0.3 else -0.2), 0) }
    val measurements = listOf(Measurement(1, day - 2, waistCm = 90.0, neckCm = 38.0, createdAt = 0))

    fun ui(settings: DietSettings = DietSettings(setupState = SetupState.DONE), measurements: List<Measurement> = this.measurements, weighIns: List<WeighIn> = this.weighIns) = DietUi(
        settings = settings, profile = profile, safety = NoTargetsReason.NONE, weightKg = weighIns.lastOrNull()?.kg, today = today, hour = 13,
        weighIns = weighIns, measurements = measurements,
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h2000dp-xxhdpi")
class BodyScreensTest {
    @get:Rule val rule = createComposeRule()
    private val none = object : FoodActions {}

    private fun weightLeaks(texts: List<String>, weights: List<Double>): List<String> {
        val unit = Regex("\\d+([.,]\\d+)?\\s*(kg|lb|किलो|पाउंड)", RegexOption.IGNORE_CASE)
        val bmi = Regex("BMI\\s*\\d")
        val values = weights.flatMap { listOf(String.format(java.util.Locale.US, "%.1f", it)) }
        return texts.filter { t -> unit.containsMatchIn(t) || bmi.containsMatchIn(t) || values.any { v -> t.contains(v) } }
    }

    /** Acceptance 2: Hide weight leaves no weight value or BMI number anywhere on the Body tab. */
    @Test fun hideWeightBodyTab() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        rule.setContent { Themed { FoodScreen(ui, none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        val all = mutableListOf<String>()
        all += rule.allText()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Profile"))
        all += rule.allText()
        assertEquals(emptyList(), weightLeaks(all, BodySamples.weighIns.map { it.kg } + ui.trend.map { it.trend }))
        assertTrue(all.any { it.startsWith("Trend:") }, "the direction in words stays")
    }

    @Test fun hideWeightTodayAndTargets() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        rule.setContent { Themed { androidx.compose.foundation.layout.Column { FoodTodayCard(ui, {}, {}); TargetsScreen(ui, {}, {}, {}) } } }
        rule.waitForIdle()
        val leaks = weightLeaks(rule.allText(), BodySamples.weighIns.map { it.kg })
        assertEquals(emptyList(), leaks)
        // Nit d: no energy-at-rest number and no "per kg" line under Hide weight.
        assertFalse(rule.allText().any { it.contains("Per kg") || it == "Energy use at rest" })
    }

    @Test fun hideWeightAndTrendWordsShowsNothingAboutTheTrend() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true, hideTrendWords = true))
        rule.setContent { Themed { FoodScreen(ui, none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Add weigh-in"))
        assertFalse(rule.allText().any { it.startsWith("Trend:") })
    }

    /** Acceptance 2: the hidden weigh-in field starts empty and never shows the saved value. */
    @Test fun hiddenWeighInFieldNeverShowsAValue() {
        val ui = BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        var saved: Double? = null
        rule.setContent { Themed { WeighInScreen(ui, onSave = { saved = it }, onBack = {}) } }
        rule.waitForIdle()
        val before = rule.allText()
        assertEquals(emptyList(), weightLeaks(before, BodySamples.weighIns.map { it.kg }))
        rule.onNode(hasSetTextAction()).performTextInput("69.8")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(69.8, saved)
        val after = rule.allText()
        assertTrue(after.contains("Saved"))
        assertFalse(after.any { it.contains("69.8") }, "the saved value is never shown: $after")
    }

    /** Acceptance 1: the insight with its one-time line, then never again. */
    @Test fun insightShowsAkaOnlyTheFirstTime() {
        var marked = 0
        val actions = object : FoodActions { override fun markAkaShown() { marked++ } }
        rule.setContent { Themed { FoodScreen(BodySamples.ui(), actions, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Higher body fat at a typical weight (estimate)"))
        assertTrue(rule.allText().any { it.contains("often called") })
        assertEquals(1, marked)
    }

    @Test fun insightWithoutAkaOnceShown() {
        rule.setContent { Themed { FoodScreen(BodySamples.ui(DietSettings(setupState = SetupState.DONE, akaShown = true)), none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Higher body fat at a typical weight (estimate)"))
        val all = rule.allText()
        assertFalse(all.any { it.contains("often called") || it.contains("skinny", ignoreCase = true) })
    }

    @Test fun noInsightWithoutAWaist() {
        rule.setContent { Themed { FoodScreen(BodySamples.ui(measurements = emptyList()), none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        assertFalse(rule.allText().any { it.contains("Higher body fat") })
        assertTrue(rule.allText().any { it.contains("Add your waist to see your waist-to-height ratio.") })
    }

    /** Hide body fat: the insight keeps its waist wording only, and no body fat value shows. */
    @Test fun hideBodyFatKeepsTheWaistWording() {
        rule.setContent { Themed { FoodScreen(BodySamples.ui(DietSettings(setupState = SetupState.DONE, hideBodyFat = true, akaShown = true)), none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Higher body fat at a typical weight (estimate)"))
        val all = rule.allText()
        assertTrue(all.any { it.contains("your waist measurement suggests") })
        assertFalse(all.any { it.contains("body fat estimate") })
        assertFalse(all.any { Regex("≈\\d+%").containsMatchIn(it) })
    }

    @Test fun trendNeedsTwoWeighIns() {
        rule.setContent { Themed { FoodScreen(BodySamples.ui(weighIns = BodySamples.weighIns.takeLast(1)), none, initialTab = FoodTab.BODY) } }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Your trend line starts after two weigh-ins."))
    }
}
