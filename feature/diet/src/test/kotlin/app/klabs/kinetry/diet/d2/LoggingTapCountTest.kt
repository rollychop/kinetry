package app.klabs.kinetry.diet.d2

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Logging speed (docs/diet-plan.md §2.3, R17): "2 roti + 1 katori dal to Lunch" takes ≤ 5 taps from Recent and
 * ≤ 7 with typing, through the real screens, ViewModel, diet.db and the fixture pack. Typing and scrolling are not
 * taps; focusing the search field is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LoggingTapCountTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
    private lateinit var c: TestDietContainer
    private lateinit var vm: DietViewModel
    private lateinit var holder: VmHolder
    private var taps = 0

    @Before fun setUp() {
        val packs = TestPacks.withFixture(context)
        c = TestDietContainer(context, packs)
        c.reset()
        c.adult(today)
        holder = VmHolder(c, DietClock(today = { today }, hour = { 13 }, now = { System.currentTimeMillis() }))
        vm = holder.vm
    }

    @After fun tearDown() = runBlocking {
        holder.clear()
        rule.waitForIdle()
        Thread.sleep(200)
        c.packs?.close(PackKind.FOOD_BASE)
        c.db.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private fun tap(n: SemanticsNodeInteraction) {
        n.performScrollTo()
        n.performClick()
        taps++
        rule.waitForIdle()
    }

    /** The sheet's Add sits in its pinned footer: visible and tapped without any scroll (UI critique D2 major 1). */
    private fun tapUnscrolled(n: SemanticsNodeInteraction) {
        n.performClick()
        taps++
        rule.waitForIdle()
    }

    private fun lunch() = runBlocking { c.db.diet().slotEntries(today.toEpochDay(), MealSlot.LUNCH.name) }

    private fun assertLogged() {
        awaitTrue { lunch().size == 2 }
        val l = lunch()
        val roti = l.single { it.foodRef == "base:kin:roti" }
        val dal = l.single { it.foodRef == "base:kin:dal-tadka" }
        assertEquals(2.0, roti.unitCount)
        assertEquals("roti", roti.unit)
        assertEquals(1.0, dal.unitCount)
        assertEquals("katori", dal.unit)
        // The summary (arc, bars, Today card) reads the same entries.
        awaitTrue { vm.ui.value.entries.size == 2 }
        assertEquals(roti.kcal + dal.kcal, vm.ui.value.summary.totals.kcal, 1e-6)
    }

    @Test fun fromRecentInFiveTaps() {
        // Yesterday's roti and dal are in Recent.
        val packs = c.packs!!
        runBlocking {
            c.repo.log(TestPacks.choice(packs, "kin:roti").toEntry(serving("roti", 3.0), MealSlot.DINNER, today.toEpochDay() - 1, 1L, "SEARCH"))
            c.repo.log(TestPacks.choice(packs, "kin:dal-tadka").toEntry(serving("katori", 1.0), MealSlot.DINNER, today.toEpochDay() - 1, 2L, "SEARCH"))
        }
        rule.setContent { DietHarness(vm) }
        awaitTrue { vm.ui.value.loaded && vm.ui.value.profile != null }
        rule.waitForIdle()
        tapUnscrolled(rule.onNodeWithText("Add food"))                       // 1: search opens on Lunch (13:00)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Roti (chapati)").fetchSemanticsNodes().isNotEmpty() }
        tapUnscrolled(rule.onAllNodesWithText("Roti (chapati)")[0])         // 2: serving sheet
        tap(rule.onNodeWithText("2 roti"))                                   // 3
        tapUnscrolled(rule.onNodeWithText("Add to Lunch").assertIsDisplayed())                             // 4: search stays open
        rule.waitUntil(5_000) { rule.onAllNodes(hasContentDescription("Add Dal tadka")).fetchSemanticsNodes().isNotEmpty() }
        tapUnscrolled(rule.onNode(hasContentDescription("Add Dal tadka")))  // 5: default portion, 1 katori
        assertLogged()
        assertTrue(taps <= 5, "$taps taps")
    }

    @Test fun withTypingInSevenTaps() {
        rule.setContent { DietHarness(vm) }
        awaitTrue { vm.ui.value.loaded && vm.ui.value.profile != null }
        rule.waitForIdle()
        tapUnscrolled(rule.onNodeWithText("Add food"))                       // 1
        val field = rule.onNode(hasSetTextAction())
        tapUnscrolled(field)                                                 // 2: focus the field
        field.performTextInput("roti")
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Roti (chapati)")).fetchSemanticsNodes().isNotEmpty() }
        tapUnscrolled(rule.onAllNodesWithText("Roti (chapati)")[0])         // 3
        tap(rule.onNodeWithText("2 roti"))                                   // 4
        tapUnscrolled(rule.onNodeWithText("Add to Lunch").assertIsDisplayed())                             // 5
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("dal")
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Dal tadka")).fetchSemanticsNodes().isNotEmpty() }
        tapUnscrolled(rule.onAllNodesWithText("Dal tadka")[0])              // 6
        tapUnscrolled(rule.onNodeWithText("Add to Lunch").assertIsDisplayed())                             // 7
        assertLogged()
        assertTrue(taps <= 7, "$taps taps")
    }
}
