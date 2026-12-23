package app.klabs.kinetry.diet.d2

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.editsAsQuickAdd
import app.klabs.kinetry.diet.data.quickAddEntry
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.DietUi
import app.klabs.kinetry.diet.ui.SetupDraft
import app.klabs.kinetry.diet.ui.SetupResult
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SetupStep
import app.klabs.kinetry.diet.ui.parseNumber
import app.klabs.kinetry.diet.ui.parseWholeNumber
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

/** Checks added with D2 fix round 1 (d2-code-review.md 1, 4, 5, 14; d2-tests.md 11, 12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class FixRoundOneTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)

    /** Review 1: a birth year saved as 0 (or none) is no age, so no numbers. */
    @Test fun noValidBirthYearShowsNoNumbers() {
        for (year in listOf(null, 0, 2030)) {
            val ui = DietSamples.ui().copy(profile = DietSamples.profile.copy(birthYear = year))
            assertTrue(ui.minor, "birth year $year")
            assertFalse(ui.showKcal)
            assertFalse(ui.showNutrients)
            assertNull(ui.targets)
        }
    }

    /** Review 3: a year that gives 18 asks again each year; the card is due until it is answered this year. */
    @Test fun theBirthdayCardIsDueAtEighteenUntilAnswered() {
        val p = DietSamples.profile.copy(birthYear = 2008)
        val due = DietSamples.ui().copy(profile = p)
        assertTrue(due.birthdayAnswerDue)
        assertTrue(due.minor)
        val answered = due.copy(profile = p.copy(birthdayPassed = true, birthdayAnsweredYear = today.year))
        assertFalse(answered.birthdayAnswerDue)
        assertFalse(answered.minor)
        val lastYear = due.copy(profile = p.copy(birthdayPassed = true, birthdayAnsweredYear = today.year - 1))
        assertTrue(lastYear.birthdayAnswerDue)
        assertTrue(lastYear.minor)
    }

    /** Review 5: what the Log opens is chosen by what the entry holds, so copies of a quick add edit as totals. */
    @Test fun quickAddCopiesEditAsQuickAdds() {
        val quick = quickAddEntry("Thali", Nutrients(650.0), MealSlot.LUNCH, 1, 1)
        assertTrue(quick.editsAsQuickAdd())
        assertTrue(quick.copy(method = "REPEAT").editsAsQuickAdd())
        assertTrue(quick.copy(method = "PLATE").editsAsQuickAdd())
        val roti = DietSamples.roti.toEntry(serving("roti", 2.0), MealSlot.LUNCH, 1, 1, "SEARCH")
        assertFalse(roti.editsAsQuickAdd())
        assertFalse(roti.copy(method = "PLATE").editsAsQuickAdd())
    }

    /** Tests 11 and 12: a decimal comma and digits in other scripts are read, never ten times the value. */
    @Test fun numbersParseInAnyScriptAndWithADecimalComma() {
        assertEquals(62.5, parseNumber("62,5"))
        assertEquals(62.5, parseNumber("62.5"))
        assertEquals(350.0, parseNumber("३५०"))
        assertEquals(12.5, parseNumber("१२.५"))
        assertNull(parseNumber("1.2.3"))
        assertNull(parseNumber(""))
        assertEquals(1994, parseWholeNumber("१९९४"))
        assertNull(parseWholeNumber("19a4"))
    }

    /** Review 4: under 18 a custom food asks only its name and serving; no energy, no nutrients. */
    @Test fun underEighteenCustomFoodAsksForNoNumbers() {
        var saved: CustomFood? = null
        rule.setContent { Themed { CustomFoodScreen(null, "Poha", onSave = { saved = it }, onBack = {}, numbers = false) } }
        rule.waitForIdle()
        val kcal = Regex("kcal|कैलोरी", RegexOption.IGNORE_CASE)
        assertTrue(rule.allText().none { kcal.containsMatchIn(it) }, "${rule.allText()}")
        assertTrue(rule.allText().none { it.contains(ctx.getString(R.string.food_field_protein)) })
        rule.onNodeWithText(ctx.getString(R.string.food_save)).performClick()
        rule.waitForIdle()
        val f = assertNotNull(saved)
        assertEquals("Poha", f.name)
        assertEquals(0.0, f.kcal)
    }

    private fun skipFrom(step: SetupStep, draft: SetupDraft): SetupResult {
        var result: SetupResult? = null
        rule.setContent {
            Themed { SetupScreen(today, true, null, false, onFinish = { result = it }, onNotForMe = {}, initialStep = step, initial = draft) }
        }
        rule.waitForIdle()
        rule.onNodeWithText(ctx.getString(R.string.diet_setup_skip)).performClick()
        rule.waitForIdle()
        return assertNotNull(result)
    }

    /** Review 14: Skip on step 2 saves no height the user never set, and Just track. */
    @Test fun skipOnBodyKeepsNoUntouchedHeight() {
        val r = skipFrom(SetupStep.BODY, SetupDraft(birthYear = "1994", noneApply = true))
        assertNull(r.profile.heightCm)
        assertEquals("TRACK", r.profile.goal)
        assertNull(r.weightKg)
    }

    /** Review 14: Skip on step 3 without choosing a goal saves Just track, not the default Maintain. */
    @Test fun skipOnGoalWithoutAGoalIsJustTrack() {
        val r = skipFrom(SetupStep.GOAL, SetupDraft(birthYear = "1994", noneApply = true))
        assertEquals("TRACK", r.profile.goal)
        val ui = DietUi(
            settings = DietSettings(setupState = r.state, justTrack = r.justTrack), profile = r.profile, safety = r.safety?.reason,
            weightKg = r.weightKg, today = today,
        )
        assertNull(ui.targets, "no targets from answers that were skipped")
    }

    /** Review 1: the setup result never carries a birth year of 0. */
    @Test fun setupSavesNoBirthYearWhenNoneWasTyped() {
        val p: DietProfile = SetupDraft().toProfile(today)
        assertNull(p.birthYear)
        assertEquals(1994, SetupDraft(birthYear = "1994").toProfile(today).birthYear)
        assertEquals(SetupState.DIARY, skipFrom(SetupStep.ABOUT, SetupDraft()).state)
    }
}
