package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.settings.DietSettings
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.CustomFoodScreen
import app.klabs.kinetry.diet.ui.MeasureScreen
import app.klabs.kinetry.diet.ui.PlateNameSheet
import app.klabs.kinetry.diet.ui.ProfileScreen
import app.klabs.kinetry.diet.ui.QuickAddScreen
import app.klabs.kinetry.diet.ui.SetupDraft
import app.klabs.kinetry.diet.ui.SetupScreen
import app.klabs.kinetry.diet.ui.SetupStep
import app.klabs.kinetry.diet.ui.TapeSite
import app.klabs.kinetry.diet.ui.TargetsScreen
import app.klabs.kinetry.diet.ui.WeighInScreen
import app.klabs.kinetry.ui.glyph.LocalFreezeGlyphs
import app.klabs.kinetry.ui.kit.STICKY_BAR_TAG
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.PlanBuilderScreen
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.ui.video.VideoLinkSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The keyboard never covers the field being typed in (Rohit, release-13: the Body tab's waist and neck readings were
 * under it). Each screen with a text field gets the keyboard's insets (Ime: 320dp) with a field focused; the focused
 * field must then be whole, above the keyboard and above the screen's sticky bar, and the sticky bar (Save) above
 * the keyboard too. At 1.0× and 1.6× text.
 */
abstract class ImeBase {
    @get:Rule val rule = createComposeRule()
    private val f = DietFixtures
    private val px get() = rule.density.density

    private fun show(content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                CompositionLocalProvider(LocalFreezeGlyphs provides true) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** Focuses the [index]th text field (of all windows), then raises the keyboard. */
    private fun type(index: Int = 0, last: Boolean = false) {
        val fields = rule.onAllNodes(hasSetTextAction(), useUnmergedTree = true)
        val n = fields.fetchSemanticsNodes().size
        fields[if (last) n - 1 else index].focus()
        rule.mainClock.advanceTimeBy(500)
        Ime.dispatch(rule)
        rule.mainClock.advanceTimeBy(1_500)
    }

    private fun barsIn(root: SemanticsNode): List<SemanticsNode> =
        rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, STICKY_BAR_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes().filter { it.rootNode().id == root.id }

    private fun assertFieldClear(name: String) {
        val (node, b) = rule.focusedBounds()
        val root = node.rootNode()
        val keyboardTop = root.size.height - Ime.keyboardPx(px)
        assertTrue("$name: the field is cut or out of view (${b.height}px tall)", b.height >= 48 * px)
        assertTrue("$name: the field ends at ${b.bottom}, the keyboard starts at $keyboardTop", b.bottom <= keyboardTop + 1f)
        assertTrue("$name: the field starts at ${b.top}, off the top", b.top >= 0f)
        barsIn(root).forEach { bar ->
            val bb = bar.boundsInWindow
            assertTrue("$name: the field ends at ${b.bottom}, under the sticky bar at ${bb.top}", b.bottom <= bb.top + 1f)
            assertTrue("$name: the sticky bar ends at ${bb.bottom}, under the keyboard at $keyboardTop", bb.bottom <= keyboardTop + 1f)
            // Sits on the keyboard: no navigation-bar padding (or a second keyboard padding) under it.
            assertEquals("$name: gap under the sticky bar", keyboardTop, bb.bottom, 2f)
        }
    }

    // Body (the bug): the tape readings and the scale value.
    @Test fun measureWaistReading() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(0); assertFieldClear("waist reading 1")
    }

    @Test fun measureNeckThirdReading() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}, initialSite = TapeSite.NECK) }
        type(2); assertFieldClear("neck reading 3")
    }

    @Test fun measureScaleLabel() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(last = true); assertFieldClear("scale label")
    }

    @Test fun weighInHidden() {
        show { WeighInScreen(f.body(DietSettings(setupState = SetupState.DONE, hideWeight = true)), {}, {}) }
        type(0); assertFieldClear("weigh-in")
    }

    // Diet forms.
    @Test fun quickAddLast() {
        show { QuickAddScreen(MealSlot.SNACKS, app.klabs.kinetry.core.diet.Diary.DEFAULT_SLOTS, { _, _, _ -> }, {}) }
        type(last = true); assertFieldClear("quick add, last field")
    }

    @Test fun customFoodLast() {
        show { CustomFoodScreen(null, "Masala peanuts", {}, {}) }
        type(last = true); assertFieldClear("custom food, last field")
    }

    @Test fun setupBody() {
        show { SetupScreen(f.today, true, 406_317, false, {}, {}, initialStep = SetupStep.BODY, initial = SetupDraft(birthYear = "1994", heightCm = 172)) }
        type(last = true); assertFieldClear("setup, body")
    }

    @Test fun setupAbout() {
        show { SetupScreen(f.today, true, 406_317, false, {}, {}, initialStep = SetupStep.ABOUT, initial = SetupDraft(birthYear = "1994", noneApply = true)) }
        type(0); assertFieldClear("setup, birth year")
    }

    @Test fun profileLast() {
        show { ProfileScreen(f.ui(), true, { _, _ -> }, {}, {}) }
        type(last = true); assertFieldClear("profile, last field")
    }

    @Test fun targetsCustomKcal() {
        show { TargetsScreen(f.ui(), {}, {}, {}) }
        type(last = true); assertFieldClear("targets, custom kcal")
        // Its inline Save stays above the keyboard too.
        val (node, _) = rule.focusedBounds()
        val keyboardTop = node.rootNode().size.height - Ime.keyboardPx(px)
        val save = rule.onAllNodes(hasText(rule.activityString(app.klabs.kinetry.diet.R.string.food_save)), useUnmergedTree = true)
            .fetchSemanticsNodes().maxBy { it.boundsInWindow.top }
        assertTrue("targets: Save ends at ${save.boundsInWindow.bottom}, keyboard at $keyboardTop", save.boundsInWindow.bottom <= keyboardTop + 1f && save.boundsInWindow.height > 0f)
    }

    // Sheets: their own window, padded by the keyboard.
    @Test fun plateNameSheet() {
        show { PlateNameSheet({}, {}) }
        type(0); assertFieldClear("plate name sheet")
    }

    @Test fun videoLinkSheet() {
        show { VideoLinkSheet("Tree pose", null, {}, {}) }
        type(0); assertFieldClear("video link sheet")
    }

    // Plan builder and the Library tab (under the app's bottom bar).
    @Test fun planBuilderName() {
        show { PlanBuilderScreen(null, TestData.repo, 90, {}, {}) }
        type(0); assertFieldClear("plan builder, name")
    }

    @Test fun libraryTabPadsOnlyOnce() {
        show { AppFrame(Routes.LIBRARY) { LibraryScreen(TestData.repo, LibraryQuery(), {}, {}) } }
        type(0); assertFieldClear("library search")
        // The list ends right on the keyboard: the bottom bar's height is not padded again.
        val list = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
            .fetchSemanticsNodes().single()
        val keyboardTop = list.rootNode().size.height - Ime.keyboardPx(px)
        assertEquals("library list bottom", keyboardTop, list.boundsInWindow.bottom, 2f)
    }

    @Test fun keyboardDownGivesTheRoomBack() {
        show { MeasureScreen(f.body(), { _, _, _, _, _ -> }, {}) }
        type(0)
        Ime.dispatch(rule, keyboard = false)
        rule.mainClock.advanceTimeBy(1_000)
        val root = rule.focusedBounds().first.rootNode()
        val bar = barsIn(root).single().boundsInWindow
        // Back to the gesture bar's 24dp under the bar.
        assertEquals("sticky bar bottom with the keyboard down", root.size.height - Ime.NAV_DP * px, bar.bottom, 2f)
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.activityString(id: Int): String =
    androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class ImeTest : ImeBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class ImeTestBig : ImeBase()
