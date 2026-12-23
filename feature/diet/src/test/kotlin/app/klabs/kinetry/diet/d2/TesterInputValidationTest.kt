package app.klabs.kinetry.diet.d2

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.core.diet.Nutrients
import app.klabs.kinetry.core.diet.Portions
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.user.CustomFood
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.QuickAddScreen
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Tester's checks of Quick add and custom food validation (docs/diet-plan.md §2.5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TesterInputValidationTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = RuntimeEnvironment.getApplication()
    private fun s(id: Int) = ctx.getString(id)

    private var quick: Triple<String, Nutrients, MealSlot>? = null
    private var custom: CustomFood? = null

    private fun quickAdd() {
        rule.setContent {
            Themed { QuickAddScreen(MealSlot.LUNCH, listOf(MealSlot.BREAKFAST, MealSlot.LUNCH, MealSlot.SNACKS, MealSlot.DINNER), onSave = { n, v, slot -> quick = Triple(n, v, slot) }, onBack = {}) }
        }
        rule.waitForIdle()
    }

    private fun field(label: Int) = rule.onNodeWithContentDescription(s(label)).performScrollTo()

    private fun type(label: Int, text: String) {
        field(label).performTextClearance()
        field(label).performTextInput(text)
        rule.waitForIdle()
    }

    private val addToLunch get() = rule.onNodeWithText(ctx.getString(R.string.food_add_to, s(R.string.food_slot_lunch)))

    @Test fun quickAddEnergyLimits() {
        quickAdd()
        addToLunch.assertIsNotEnabled()
        type(R.string.food_field_kcal, "0")
        addToLunch.assertIsNotEnabled()
        type(R.string.food_field_kcal, "1")
        addToLunch.assertIsEnabled()
        type(R.string.food_field_kcal, "9999")
        addToLunch.assertIsEnabled()
        type(R.string.food_field_kcal, "10000")
        addToLunch.assertIsNotEnabled()
        // Typing 100000 stops at five digits (10000), still refused.
        type(R.string.food_field_kcal, "100000")
        rule.onNodeWithText("10000").assertExists()
        addToLunch.assertIsNotEnabled()
        // A minus sign is dropped: -500 becomes 500.
        type(R.string.food_field_kcal, "-500")
        rule.onNodeWithText("500").assertExists()
        addToLunch.assertIsEnabled().performClick()
        rule.waitForIdle()
        val (name, n, slot) = assertNotNull(quick)
        assertEquals("", name, "name is optional")
        assertEquals(500.0, n.kcal)
        assertEquals(0.0, n.protein, "empty macros are 0")
        assertEquals(MealSlot.LUNCH, slot)
    }

    @Test fun quickAddMacrosKeepDecimalsAndDropMinus() {
        quickAdd()
        type(R.string.food_field_kcal, "350")
        type(R.string.food_field_protein, "-12.5")
        type(R.string.food_field_fat, "1.2.3")
        addToLunch.performClick()
        rule.waitForIdle()
        val n = assertNotNull(quick).second
        assertEquals(12.5, n.protein, "minus dropped, decimal kept")
        assertEquals(0.0, n.fat, "an unreadable number counts as 0, never as an error")
    }

    /**
     * Number fields drop every character but digits and '.', so a decimal comma (Decimal keyboards on phones set to
     * many European languages, and some Indian English keyboards) silently turns 62,5 g into 625 g.
     */
    // @Ignore("BUG: a decimal comma is dropped, so 62,5 g protein is saved as 625 g")
    @Test fun aDecimalCommaIsNotTenTimesTheValue() {
        quickAdd()
        type(R.string.food_field_kcal, "350")
        type(R.string.food_field_protein, "62,5")
        addToLunch.performClick()
        rule.waitForIdle()
        val p = quick?.second?.protein
        kotlin.test.assertTrue(p == null || p == 62.5, "62,5 g saved as $p g")
    }

    /**
     * The filter keeps any Unicode digit (Char.isDigit), so Devanagari digits typed on a Hindi keyboard show in the
     * field, but parsing reads only ASCII digits: kcal "३५०" leaves Add disabled with no message, and a protein
     * "१२" is saved as 0.
     */
    // @Ignore("BUG: Devanagari digits are kept in the field but parse as nothing (kcal can't be saved, macros saved as 0)")
    @Test fun devanagariDigitsAreReadOrRefused() {
        quickAdd()
        type(R.string.food_field_kcal, "३५०")
        type(R.string.food_field_protein, "१२")
        addToLunch.assertIsEnabled().performClick()
        rule.waitForIdle()
        val n = assertNotNull(quick).second
        assertEquals(350.0, n.kcal)
        assertEquals(12.0, n.protein)
    }

    private fun customFood(initial: CustomFood? = null) {
        rule.setContent { Themed { CustomFoodScreen(initial, "", onSave = { custom = it }, onBack = {}) } }
        rule.waitForIdle()
    }

    @Test fun customFoodNeedsANameAndAllowsZeroEnergy() {
        customFood()
        val save = rule.onNodeWithText(s(R.string.food_save))
        save.assertIsNotEnabled()
        type(R.string.food_field_kcal, "0")
        save.assertIsNotEnabled()
        type(R.string.food_field_name, "   ")
        save.assertIsNotEnabled()
        type(R.string.food_field_name, "Black tea")
        save.assertIsEnabled()
        type(R.string.food_field_kcal, "10000")
        save.assertIsNotEnabled()
        type(R.string.food_field_kcal, "0")
        save.performClick()
        rule.waitForIdle()
        val f = assertNotNull(custom)
        assertEquals("Black tea", f.name)
        assertEquals(0.0, f.kcal)
        assertEquals(Portions.Basis.PER_100G.name, f.basis)
        assertEquals(s(R.string.food_custom_default_serving), f.servingLabel, "an empty label gets the default")
    }

    @Test fun perServingWithoutGramsIsServingsOnly() {
        customFood()
        type(R.string.food_field_name, "Masala peanuts")
        rule.onNodeWithText(s(R.string.food_basis_serving)).performScrollTo().performClick()
        type(R.string.food_field_kcal, "250")
        type(R.string.food_field_serving_g, "0")
        rule.onNodeWithText(s(R.string.food_save)).performClick()
        rule.waitForIdle()
        val f = assertNotNull(custom)
        assertEquals(Portions.Basis.PER_SERVING.name, f.basis)
        assertNull(f.servingG, "0 g is no serving weight")
    }

    @Test fun editingKeepsTheIdAndCreatedTime() {
        val old = CustomFood(id = 9, name = "Sprouts", basis = "PER_100G", kcal = 100.0, servingLabel = "1 bowl", servingG = 100.0, createdAt = 123L, updatedAt = 123L)
        customFood(old)
        type(R.string.food_field_kcal, "120")
        rule.onNodeWithText(s(R.string.food_save)).performClick()
        rule.waitForIdle()
        val f = assertNotNull(custom)
        assertEquals(9L, f.id)
        assertEquals(123L, f.createdAt)
        assertEquals(120.0, f.kcal)
    }
}
