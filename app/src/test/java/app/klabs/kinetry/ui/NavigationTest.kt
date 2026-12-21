package app.klabs.kinetry.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.screens.FirstRunScreen
import app.klabs.kinetry.ui.screens.FiltersSheet
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Navigation and filter behaviour, driven through the real screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class NavigationTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var db: app.klabs.kinetry.data.db.KinetryDatabase
    private lateinit var training: app.klabs.kinetry.data.TrainingRepository

    @org.junit.Before fun openDb() {
        db = app.klabs.kinetry.data.db.KinetryDatabase.inMemory(org.robolectric.RuntimeEnvironment.getApplication())
        training = app.klabs.kinetry.data.TrainingRepository(db)
    }

    @org.junit.After fun closeDb() = db.close()

    private fun app(settings: AppSettings = TestData.fresh) {
        rule.setContent {
            var library by remember { mutableStateOf(LibraryQuery()) }
            var s by remember { mutableStateOf(settings) }
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                KinetryApp(TestData.repo, s, library, { library = it }, { change -> s = change(s) }, training)
            }
        }
    }

    @Test fun bottomBarSwitchesDestinations() {
        app()
        rule.onNodeWithText("Start session").assertIsDisplayed()
        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithText("Search moves, muscles, kit").assertIsDisplayed()
        rule.onNodeWithText("Plans").performClick()
        rule.onNodeWithText("ALL PLANS").assertIsDisplayed()
        rule.onNodeWithText("Progress").performClick()
        rule.onNodeWithText("Your first session will draw here.").assertIsDisplayed()
    }

    @Test fun libraryOpensExerciseDetailAndBack() {
        app()
        rule.onNodeWithText("Library").performClick()
        rule.onNodeWithContentDescription("Bodyweight squat", substring = true).performClick()
        rule.onNodeWithText("How").assertIsDisplayed()
        rule.onNodeWithText("Add to my next workout").performClick()
        rule.onNodeWithText("In my next workout").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Search moves, muscles, kit").assertIsDisplayed()
    }

    @Test fun addedMovesShowOnToday() {
        app()
        rule.onNodeWithText("Library").performClick()
        // A move that today's suggested session doesn't already have.
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Goblet squat", substring = true))
        rule.onNodeWithContentDescription("Goblet squat", substring = true).performClick()
        rule.onNodeWithText("Add to my next workout").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Today").performClick()
        // The added move joins the next workout: counted on the session card, listed in its overview.
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("See the moves"))
        rule.onNodeWithText("See the moves").performClick()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Added by you", ignoreCase = true))
        rule.onNodeWithText("Added by you", ignoreCase = true).assertIsDisplayed()
    }

    @Test fun formCheckOpensTheCameraSetup() {
        app()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Check your squat with the camera"))
        rule.onNodeWithText("Check your squat with the camera").performClick()
        // First entry without the camera permission: the explainer, before any system prompt.
        rule.onNodeWithText("Set up the camera coach").assertIsDisplayed()
        rule.onNodeWithText("Allow camera").assertIsDisplayed()
        rule.onNodeWithText("Log manually instead").assertIsDisplayed()
    }

    @Test fun todayGearOpensSettings() {
        app()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithText("Units").assertIsDisplayed()
    }

    @Test fun quickStartFiltersLibrary() {
        app()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Yoga") and hasClickAction())
        rule.onNode(hasText("Yoga") and hasClickAction()).performClick()
        rule.onNodeWithText("Search moves, muscles, kit").assertIsDisplayed()
        rule.onNodeWithText("STANDING POSES").assertIsDisplayed()
    }

    @Test fun firstRunSkipsToFinish() {
        var done: AppSettings? = null
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                FirstRunScreen(AppSettings(), onFinish = { done = it })
            }
        }
        rule.onNodeWithText("Get started").performClick()
        rule.onNodeWithText("What do you practise?").assertIsDisplayed()
        rule.onNodeWithText("Yoga").performClick()
        rule.onNodeWithText("Skip").performClick()
        assertNotNull(done)
        assertTrue(done!!.onboarded)
        assertEquals(setOf(app.klabs.kinetry.core.content.Discipline.YOGA), done!!.disciplines)
    }

    @Test fun filtersSheetCountsAndApplies() {
        var applied: LibraryQuery? = null
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                FiltersSheet(TestData.repo, LibraryQuery(), onApply = { applied = it }, onDismiss = {})
            }
        }
        val all = TestData.repo.exercises.size
        rule.onNodeWithText("Show $all results").assertExists()
        rule.onNode(hasText("Dumbbells")).performClick()
        val n = LibraryModel.results(TestData.repo, LibraryQuery(filter = app.klabs.kinetry.core.content.ContentFilter(equipment = setOf(app.klabs.kinetry.core.content.Equipment.DUMBBELL)))).size
        rule.onNodeWithText("Show $n results").performClick()
        assertEquals(setOf(app.klabs.kinetry.core.content.Equipment.DUMBBELL), applied!!.filter.equipment)
    }

    @Test fun startSessionOpensThePlayerAndBackAsksToFinish() {
        app()
        rule.onNodeWithText("Start session").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Log set").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Log set").assertIsDisplayed()
        rule.onNodeWithContentDescription("End workout").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Leave without saving").fetchSemanticsNodes().isNotEmpty() }
    }
}
