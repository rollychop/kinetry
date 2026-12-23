package app.klabs.kinetry.diet.d4

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.Fixtures
import app.klabs.kinetry.diet.d2.DietHarness
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.allText
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.BarcodeActions
import app.klabs.kinetry.diet.ui.BarcodeScreen
import app.klabs.kinetry.diet.ui.BarcodeUi
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.PackUi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The barcode screen and route (§2.6): the typed-number check, Not found → Add as my food, the barcode data
 * offered only by a tap, and the whole flow without the camera (Robolectric has none, so the route shows the
 * camera explainer, and Type the number goes on from there). Nothing is logged without Add.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class BarcodeFlowTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 23)
    private var c: TestDietContainer? = null
    private var holder: VmHolder? = null

    @After fun tearDown() = runBlocking {
        holder?.clear()
        rule.waitForIdle()
        Thread.sleep(150)
        c?.packs?.close(PackKind.BARCODE_IN)
        c?.db?.close()
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        Unit
    }

    private class Recorder : BarcodeActions {
        val looked = mutableListOf<String>()
        val mine = mutableListOf<String>()
        var again = 0
        val downloads = mutableListOf<Boolean>()
        override fun lookUp(code: String) { looked += code }
        override fun addAsMine(code: String) { mine += code }
        override fun scanAgain() { again++ }
        override fun download(mobileDataOnce: Boolean) { downloads += mobileDataOnce }
    }

    private val packIn = PackUi(installed = true, downloadBytes = 519_342)

    @Test fun typedNumberIsCheckedBeforeLookup() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("8901058000291")
        rule.onNodeWithText("Look up").performClick()
        rule.onNodeWithText("Check the number: the last digit doesn’t match the others.").assertExists()
        assertTrue(r.looked.isEmpty())
        field.performTextClearance()
        field.performTextInput("89010")
        rule.onNodeWithText("Look up").performClick()
        rule.onNodeWithText("A barcode number has 8, 12 or 13 digits.").assertExists()
        field.performTextClearance()
        field.performTextInput("8901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        assertEquals(listOf("8901058000290"), r.looked)
    }

    @Test fun notFoundOffersAddAsMineAndScanAgain() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn, notFound = BarcodeLookup.NotFound("012345678905", true)), r, preview = {}) } }
        rule.onNodeWithText("This barcode isn’t in the offline data yet.").assertExists()
        assertTrue(rule.allText().any { it.contains("012345678905") }, "the number is shown")
        rule.onNodeWithText("Add as my food").performClick()
        assertEquals(listOf("012345678905"), r.mine)
        rule.onNodeWithText("Scan again").performScrollTo().performClick()
        assertEquals(1, r.again)
    }

    @Test fun barcodeDataIsOfferedAndFetchedOnlyOnTap() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = PackUi(installed = false, downloadBytes = 519_342)), r, preview = {}) } }
        rule.onNodeWithText("Download barcode data (India)").assertExists()
        assertTrue(r.downloads.isEmpty())
        rule.onNodeWithText("Download").performScrollTo().performClick()
        assertEquals(listOf(false), r.downloads)
    }

    @Test fun notFoundWithoutDataOffersOneOutlinedDownload() {
        val r = Recorder()
        rule.setContent {
            Themed { BarcodeScreen(BarcodeUi(pack = PackUi(installed = false, downloadBytes = 519_342), notFound = BarcodeLookup.NotFound("012345678905", false)), r, preview = {}) }
        }
        // The full data card steps aside for the Not found card's own line.
        rule.onNodeWithText("Download barcode data (India)").assertDoesNotExist()
        rule.onNodeWithText("Download barcode data · 0.5 MB").performScrollTo().performClick()
        assertEquals(listOf(false), r.downloads)
    }

    @Test fun routeWithoutCameraTypesLooksUpAndLogsOnlyOnAdd() {
        val packs = Fixtures.managerWithoutManifest(context)
        Fixtures.install(packs, PackKind.BARCODE_IN, "fixture-barcode.db")
        val cont = TestDietContainer(context, packs).also { it.reset(SetupState.DONE); c = it }
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 }, now = { 7_000L })).also { holder = it }
        val vm = h.vm
        var nav: NavHostController? = null
        rule.setContent { DietHarness(vm, start = DietRoutes.FOOD) { nav = it } }
        awaitTrue { vm.ui.value.loaded }
        rule.runOnIdle { nav!!.navigate(DietRoutes.barcode(MealSlot.SNACKS)) }
        rule.waitForIdle()
        // No camera permission in Robolectric: the explainer, with Type the number.
        rule.onNodeWithText("Scan packaged food").assertExists()
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("8901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Fixture biscuits")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Data from Open Food Facts, ODbL").assertExists()
        assertNoEntries(cont)
        rule.onNode(hasText("Add to", substring = true)).performClick()
        awaitTrue { entries(cont).size == 1 }
        val e = entries(cont).single()
        assertEquals("BARCODE", e.method)
        assertEquals("8901058000290", e.barcode)
        assertEquals(MealSlot.SNACKS.name, e.slot)
        assertEquals(0, cont.barcodeDownloads + cont.downloads, "no download from any of this")
    }

    @Test fun routeNotFoundGoesToMyFoodWithTheNumber() {
        val cont = TestDietContainer(context, Fixtures.managerWithoutManifest(context)).also { it.reset(SetupState.DONE); c = it }
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 })).also { holder = it }
        val vm = h.vm
        var nav: NavHostController? = null
        rule.setContent { DietHarness(vm, start = DietRoutes.FOOD) { nav = it } }
        awaitTrue { vm.ui.value.loaded }
        rule.runOnIdle { nav!!.navigate(DietRoutes.barcode(MealSlot.SNACKS)) }
        rule.waitForIdle()
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("012345678905")
        rule.onNodeWithText("Look up").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Add as my food")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("None of your own foods has this barcode, and barcode data isn’t on this phone yet.").assertExists()
        rule.onNodeWithText("Add as my food").performClick()
        rule.waitForIdle()
        assertTrue(nav!!.currentDestination?.route?.startsWith("food/custom") == true)
        assertTrue("012345678905" in rule.allText(), "the number is filled in")
        assertNoEntries(cont)
    }

    @Test fun hideCaloriesShowsNoKcalOnTheProduct() {
        val packs = Fixtures.managerWithoutManifest(context)
        Fixtures.install(packs, PackKind.BARCODE_IN, "fixture-barcode.db")
        val cont = TestDietContainer(context, packs).also { it.reset(SetupState.DONE); c = it }
        runBlocking { cont.settings.update { it.copy(hideCalories = true) } }
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 })).also { holder = it }
        val vm = h.vm
        var nav: NavHostController? = null
        rule.setContent { DietHarness(vm, start = DietRoutes.FOOD) { nav = it } }
        awaitTrue { vm.ui.value.loaded && vm.ui.value.settings.hideCalories }
        rule.runOnIdle { nav!!.navigate(DietRoutes.barcode(MealSlot.SNACKS)) }
        rule.waitForIdle()
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("8901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Fixture biscuits")).fetchSemanticsNodes().isNotEmpty() }
        // The sheet is its own window: every root's text.
        val text = textOfAllRoots()
        assertTrue(text.any { it.contains("Fixture biscuits") })
        assertFalse(text.any { it.contains("kcal", ignoreCase = true) || it.contains("किलो कैलोरी") }, text.toString())
    }

    private fun textOfAllRoots(): List<String> {
        val out = mutableListOf<String>()
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.forEach { out += it.text }
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.let { out += it }
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)?.let { out += it }
            n.children.forEach(::walk)
        }
        rule.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }

    private fun entries(cont: TestDietContainer) = runBlocking { cont.db.diet().slotEntries(today.toEpochDay(), MealSlot.SNACKS.name) }

    private fun assertNoEntries(cont: TestDietContainer) = assertNull(entries(cont).firstOrNull(), "nothing logged without Add")
}
