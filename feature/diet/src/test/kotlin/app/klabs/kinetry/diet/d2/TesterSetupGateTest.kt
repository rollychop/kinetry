package app.klabs.kinetry.diet.d2

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.klabs.kinetry.core.diet.NoTargetsReason
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.SetupResult
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SetupStep
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's checks of the adults-only gate through the real setup screen (docs/diet-plan.md §2.1, §3.1): skipping,
 * the birthday question, future years, rotation or process death mid-setup, and what the saved result unlocks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TesterSetupGateTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private var result: SetupResult? = null

    private fun s(id: Int) = ctx.getString(id)

    private fun setup(step: SetupStep = SetupStep.ABOUT) {
        rule.setContent {
            Themed {
                SetupScreen(today, defaultAsian = true, downloadBytes = null, pounds = false, onFinish = { result = it }, onNotForMe = {}, initialStep = step)
            }
        }
        rule.waitForIdle()
    }

    private fun typeYear(y: String) {
        rule.onNodeWithContentDescription(s(R.string.diet_birth_year)).performTextInput(y)
        rule.waitForIdle()
    }

    /** What the Food tab would show from the saved result. */
    private fun uiFrom(r: SetupResult) = DietUi(
        settings = DietSettings(setupState = r.state, justTrack = r.justTrack, hideCalories = r.hideCalories),
        profile = r.profile, safety = r.safety?.reason, weightKg = r.weightKg, today = today,
    )

    /**
     * Skip on step 1 before a birth year is typed. The code's own comment says "without a valid birth year the
     * diary has no numbers", but the profile is saved with birth year 0, DietUi works out age 2026 (a senior), and
     * the Log shows kcal totals: no age was ever given.
     */
    // @Ignore("BUG: Skip on step 1 without a birth year saves birthYear 0 → age 2026 → kcal shown (no numbers before an age, §3.1)")
    @Test fun skipBeforeABirthYearShowsNoNumbers() {
        setup()
        rule.onNodeWithText(s(R.string.diet_setup_skip)).performClick()
        rule.waitForIdle()
        val r = assertNotNull(result)
        assertNull(r.safety, "no question was answered")
        val ui = uiFrom(r)
        assertTrue(ui.minor, "no age given: the diary without numbers (age worked out as ${ui.age})")
        assertFalse(ui.showKcal)
    }

    /**
     * Setup keeps its answers in `remember`, not `rememberSaveable`; the step is saveable. Rotating the phone (or
     * process death) on the under-18 message brings the message back with an empty draft, and "Start my food
     * diary" then saves birth year 0, which unlocks numbers for the teenager (see the Skip bug).
     */
    // @Ignore("BUG: setup answers aren't saveable; after rotation on the under-18 step the result has birthYear 0 (adult numbers)")
    @Test fun setupAnswersSurviveRecreation() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            Themed {
                SetupScreen(today, defaultAsian = true, downloadBytes = null, pounds = false, onFinish = { result = it }, onNotForMe = {}, initialStep = SetupStep.ABOUT)
            }
        }
        typeYear("2012")
        rule.onNodeWithText(s(R.string.diet_setup_next)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.diet_minor_start)).assertExists()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.diet_minor_start)).performClick()
        rule.waitForIdle()
        val r = assertNotNull(result)
        assertEquals(2012, r.profile.birthYear, "the birth year typed before the rotation")
        assertTrue(uiFrom(r).minor)
    }

    @Test fun birthdayQuestionOnlyAtExactlyEighteen() {
        setup()
        typeYear("2008")
        // The chips' label is an annotation (shown in capitals).
        rule.onNodeWithText(s(R.string.diet_birthday_q), ignoreCase = true).assertExists()
        rule.onNodeWithText(s(R.string.diet_setup_next)).assertIsNotEnabled()
        rule.onNodeWithText(s(R.string.diet_no)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.diet_setup_next)).assertIsEnabled().performClick()
        rule.waitForIdle()
        // "No" makes 17: the kind message, then the diary without numbers.
        rule.onNodeWithText(s(R.string.diet_minor_start)).performClick()
        rule.waitForIdle()
        val r = assertNotNull(result)
        assertEquals(2008, r.profile.birthYear)
        assertEquals(false, r.profile.birthdayPassed)
        assertEquals(SetupState.DIARY, r.state)
        assertNull(r.safety, "under-18s are never asked the health question")
        assertNull(r.weightKg)
        assertTrue(uiFrom(r).minor)
    }

    @Test fun eighteenWithABirthdayGoesOnToBodyAndActivity() {
        setup()
        typeYear("2008")
        rule.onNodeWithText(s(R.string.diet_yes)).performScrollTo().performClick()
        rule.waitForIdle()
        // The optional question shows for adults.
        rule.onNodeWithText(s(R.string.diet_condition_none)).performScrollTo().assertExists()
        rule.onNodeWithText(s(R.string.diet_setup_next)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.diet_body_title)).assertExists()
    }

    @Test fun nineteenByYearIsNotAsked() {
        setup()
        typeYear("2007")
        assertTrue(rule.onAllNodesWithText(s(R.string.diet_birthday_q), ignoreCase = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText(s(R.string.diet_setup_next)).assertIsEnabled()
    }

    @Test fun aFutureYearIsRefused() {
        setup()
        typeYear("2030")
        rule.onNodeWithText(s(R.string.diet_birth_year_check)).assertExists()
        rule.onNodeWithText(s(R.string.diet_setup_next)).assertIsNotEnabled()
    }

    @Test fun anAncientYearIsRefused() {
        setup()
        typeYear("1850")
        rule.onNodeWithText(s(R.string.diet_birth_year_check)).assertExists()
        rule.onNodeWithText(s(R.string.diet_setup_next)).assertIsNotEnabled()
    }

    @Test fun aYearIsFourDigitsAtMost() {
        setup()
        typeYear("199012")
        rule.onNodeWithText("1990").assertExists()
    }

    @Test fun underEighteenNeverSeesTheHealthQuestion() {
        setup()
        typeYear("2011")
        assertTrue(rule.onAllNodesWithText(s(R.string.diet_condition_pregnant)).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText(s(R.string.diet_condition_none)).fetchSemanticsNodes().isEmpty())
    }

    /**
     * A year that gave 17 at setup (no question then, so nothing stored) gives exactly 18 the next January. §3.1
     * asks "Have you had your birthday this year?" whenever the year alone gives 18; with no stored answer DietUi
     * counts 18 and shows adult targets to someone who may still be 17.
     */
    // @Ignore("BUG: at exactly 18 by year with no stored birthday answer (year rolled over) DietUi counts 18 and shows targets")
    @Test fun eighteenByYearWithoutAnAnswerShowsNoTargets() {
        val ui = DietUi(
            settings = DietSettings(setupState = SetupState.DONE),
            profile = DietProfile(birthYear = 2008, birthdayPassed = null, sexForEstimate = "F", heightCm = 160.0, activity = "LIGHT", goal = "MAINTAIN"),
            safety = NoTargetsReason.NONE, weightKg = 55.0, today = LocalDate.of(2026, 1, 3),
        )
        assertNull(ui.targets, "no targets until the birthday question is answered")
        assertFalse(ui.showKcal)
    }

    /**
     * Profile with Hide weight on: the weight is a plain number field (§2.8). It takes any number, so "0" saves a
     * 0 kg weigh-in, which then drives the targets (protein 0 g, BMI 0). The ruler it replaces allows 30–200 kg.
     */
    // @Ignore("BUG: the Hide weight number field saves any value, e.g. 0 kg, as a weigh-in (the ruler allows 30–200)")
    @Test fun hideWeightFieldRejectsAnImpossibleWeight() {
        var saved: Double? = null
        var called = false
        val ui = DietSamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true))
        rule.setContent { Themed { ProfileScreen(ui, true, onSave = { _, w -> saved = w; called = true }, onHealthQuestion = {}, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription(s(R.string.diet_weight_kg)).performScrollTo().performTextInput("0")
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.food_save)).performClick()
        rule.waitForIdle()
        assertTrue(!called || saved == null || saved!! in 25.0..350.0, "saved a weigh-in of $saved kg")
    }

    @Test fun hideWeightFieldStartsEmptyAndConvertsPounds() {
        var saved: Double? = null
        val ui = DietSamples.ui(DietSettings(setupState = SetupState.DONE, hideWeight = true)).copy(pounds = true)
        rule.setContent { Themed { ProfileScreen(ui, true, onSave = { _, w -> saved = w }, onHealthQuestion = {}, onBack = {}) } }
        rule.waitForIdle()
        val field = rule.onNodeWithContentDescription(s(R.string.diet_weight_lb)).performScrollTo()
        assertTrue(rule.allText().none { Regex("(?<!\\d)(72|159|158)(?!\\d)").containsMatchIn(it) }, "the saved weight never shows: ${rule.allText()}")
        field.performTextInput("150")
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.food_save)).performClick()
        rule.waitForIdle()
        assertEquals(150 * 0.45359237, saved!!, 1e-9)
    }
}
