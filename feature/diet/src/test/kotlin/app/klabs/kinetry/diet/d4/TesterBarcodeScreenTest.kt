package app.klabs.kinetry.diet.d4

import android.Manifest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import androidx.work.testing.WorkManagerTestInitHelper
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.Fixtures
import app.klabs.kinetry.diet.d2.DietHarness
import app.klabs.kinetry.diet.d2.NumberText
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.allText
import app.klabs.kinetry.diet.d2.allTextEveryRoot
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.data.user.DietProfile
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.BarcodeActions
import app.klabs.kinetry.diet.ui.BarcodePermissionScreen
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester's checks of the barcode screens (D4a, docs/diet-plan.md §2.6): the camera explainer when denied and when
 * the phone won't ask again, the camera that can't start, the typed number, Not found after the data arrives,
 * Add as my food then a new look-up, the pack removed on the way, nothing downloaded without a tap, and the
 * under-18 diary (no numbers on a scanned product either).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TesterBarcodeScreenTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 23)
    private var c: TestDietContainer? = null
    private var holder: VmHolder? = null

    @After fun tearDown() = runBlocking {
        DietPacks.setManagerForTest(null)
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
        val downloads = mutableListOf<Boolean>()
        var again = 0
        override fun lookUp(code: String) { looked += code }
        override fun scanAgain() { again++ }
        override fun download(mobileDataOnce: Boolean) { downloads += mobileDataOnce }
    }

    private val packIn = PackUi(installed = true, downloadBytes = 519_342)

    private fun container(withPack: Boolean): TestDietContainer {
        val packs = Fixtures.managerWithoutManifest(context)
        if (withPack) Fixtures.install(packs, PackKind.BARCODE_IN, "fixture-barcode.db")
        return TestDietContainer(context, packs).also { it.reset(SetupState.DONE); c = it }
    }

    private fun openBarcode(cont: TestDietContainer): Pair<VmHolder, () -> NavHostController> {
        val h = VmHolder(cont, DietClock(today = { today }, hour = { 16 }, now = { 8_000L })).also { holder = it }
        var nav: NavHostController? = null
        rule.setContent { DietHarness(h.vm, start = DietRoutes.FOOD) { nav = it } }
        awaitTrue { h.vm.ui.value.loaded }
        rule.runOnIdle { nav!!.navigate(DietRoutes.barcode(MealSlot.SNACKS)) }
        rule.waitForIdle()
        return h to { nav!! }
    }

    private fun typeAndLookUp(code: String) {
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput(code)
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
    }

    // ---- Camera permission ----

    @Test fun firstAskShowsAllowAndNoDeniedLine() {
        var allow = 0
        var type = 0
        rule.setContent { Themed { BarcodePermissionScreen(denied = false, settingsOnly = false, onAllow = { allow++ }, onType = { type++ }, onBack = {}) } }
        rule.onNodeWithText("Allow camera").performClick()
        rule.onNodeWithText("Camera access is off. You can still type the number.").assertDoesNotExist()
        rule.onNodeWithText("Type the number").performClick()
        assertEquals(1, allow)
        assertEquals(1, type)
        assertTrue(rule.allText().any { it.contains("no photo is saved or sent") }, "the explainer says frames are dropped")
    }

    @Test fun deniedOnceStillOffersAllow() {
        rule.setContent { Themed { BarcodePermissionScreen(denied = true, settingsOnly = false, onAllow = {}, onType = {}, onBack = {}) } }
        rule.onNodeWithText("Allow camera").assertExists()
        rule.onNodeWithText("Camera access is off. You can still type the number.").assertExists()
        rule.onNodeWithText("Open settings").assertDoesNotExist()
    }

    @Test fun dontAskAgainOffersSettingsAndTyping() {
        var allow = 0
        var type = 0
        rule.setContent { Themed { BarcodePermissionScreen(denied = true, settingsOnly = true, onAllow = { allow++ }, onType = { type++ }, onBack = {}) } }
        rule.onNodeWithText("Allow camera").assertDoesNotExist()
        rule.onNodeWithText("Open settings").performClick()
        rule.onNodeWithText("Type the number").performClick()
        assertEquals(1, allow)
        assertEquals(1, type)
    }

    @Test fun routeWithoutPermissionNeverStartsTheCameraOrADownload() {
        val cont = container(withPack = false)
        openBarcode(cont)
        rule.onNodeWithText("Scan packaged food").assertExists()
        rule.onNodeWithText("Hold the barcode inside the box").assertDoesNotExist()
        assertEquals(0, cont.barcodeDownloads + cont.downloads)
    }

    @Test fun cameraThatCannotStartOffersTyping() {
        // Allowed, but Robolectric has no camera: the screen says so and typing still works.
        shadowOf(context).grantPermissions(Manifest.permission.CAMERA)
        val cont = container(withPack = true)
        openBarcode(cont)
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("The camera couldn’t start. You can type the number instead.")).fetchSemanticsNodes().isNotEmpty() }
        typeAndLookUp("8901058000290")
        rule.waitUntil(5_000) { rule.allTextEveryRoot().any { it.contains("Fixture biscuits") } }
        assertEquals(0, cont.barcodeDownloads)
    }

    // ---- Typing the number ----

    @Test fun lookUpIsOffUntilSomethingIsTypedAndFieldKeepsDigitsOnly() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        rule.onNodeWithText("Look up").assertIsNotEnabled()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("89O1-O58 abc")
        val shown = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        assertTrue(shown != null && shown.all { it.isDigit() }, "kept: $shown")
        field.performTextClearance()
        field.performTextInput("८९०१०५८०००२९०") // Devanagari digits
        rule.onNodeWithText("Look up").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("8901058000290"), r.looked)
    }

    @Test fun tooManyDigitsAreCutAt14() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("8901058000290123456")
        val shown = field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text
        assertEquals(14, shown?.length)
        rule.onNodeWithText("Look up").performClick()
        assertTrue(r.looked.isEmpty(), "a cut number with a wrong check digit isn't looked up")
    }

    @Test fun eightAndFourteenDigitNumbersAreLookedUp() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("12345670")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Type the number").performClick()
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("08901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        assertEquals(listOf("12345670", "08901058000290"), r.looked)
    }

    @Test fun typedUpcEIsLookedUp() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("04252614")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Check the number: the last digit doesn’t match the others.").assertDoesNotExist()
        assertEquals(1, r.looked.size, "the number printed under a UPC-E code is looked up")
    }

    @Test fun keyboardActionLooksUp() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("8901058000290")
        runCatching { field.performImeAction() }
        rule.waitForIdle()
        assertEquals(listOf("8901058000290"), r.looked)
    }

    @Test fun aWrongNumberIsAnnouncedAsAnError() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("8901058000291")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        val error = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)
        val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
        val nodes = rule.onAllNodes(error or live, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty(), "no error or live-region node for the check-digit message")
    }

    // ---- Not found ----

    @Test fun notFoundDoesNotSayTheDataIsMissingOnceItIsThere() {
        val r = Recorder()
        rule.setContent {
            Themed { BarcodeScreen(BarcodeUi(pack = packIn, notFound = BarcodeLookup.NotFound("8901058000290", packInstalled = false)), r, preview = {}) }
        }
        rule.onNodeWithText("Not in your foods, and barcode data isn’t downloaded yet.").assertDoesNotExist()
    }

    @Test fun notFoundWhileDownloadingShowsProgressNotASecondButton() {
        val r = Recorder()
        val running = PackUi(installed = false, downloadBytes = 519_342, progress = PackProgress(PackProgress.State.RUNNING, done = 40, total = 100))
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = running, notFound = BarcodeLookup.NotFound("012345678905", false)), r, preview = {}) } }
        rule.onNodeWithText("Download barcode data · 0.5 MB").assertDoesNotExist()
        assertTrue(rule.allText().any { it.contains("40") }, "progress is shown")
        assertTrue(r.downloads.isEmpty())
    }

    @Test fun notFoundWithoutCameraOffersTypingAgain() {
        val r = Recorder()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn, typingOnly = true, notFound = BarcodeLookup.NotFound("012345678905", true)), r, preview = {}) } }
        rule.onNodeWithText("Scan again").assertDoesNotExist()
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        assertEquals(1, r.again)
        rule.onNode(hasSetTextAction()).assertExists()
    }

    @Test fun addAsMyFoodThenLookUpAgainFindsIt() {
        val cont = container(withPack = false)
        val (h, nav) = openBarcode(cont)
        typeAndLookUp("012345678905")
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Add as my food")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Add as my food").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Name").performScrollTo().performTextInput("Masala peanuts")
        // The energy field shows only when this profile shows numbers; fill it when it is there.
        if (rule.onAllNodesWithContentDescription("Energy (kcal)").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithContentDescription("Energy (kcal)").performScrollTo().performTextInput("560")
        }
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        awaitTrue { runBlocking { cont.repo.lookupBarcode("012345678905") } is BarcodeLookup.Found }
        assertTrue(nav().currentDestination?.route?.startsWith("food/barcode") == true, "Save goes back to the scan")
        typeAndLookUp("0012345678905")
        rule.waitUntil(5_000) { rule.allTextEveryRoot().any { it.contains("Masala peanuts") } }
        assertTrue(rule.allTextEveryRoot().none { it.contains("Data from Open Food Facts") }, "own food isn't attributed to OFF")
        assertNull(runBlocking { cont.db.diet().slotEntries(today.toEpochDay(), MealSlot.SNACKS.name) }.firstOrNull(), "nothing logged without Add")
        assertEquals(0, cont.barcodeDownloads + cont.downloads)
        assertFalse(h.vm.ui.value.barcodePack.installed)
    }

    @Test fun packRemovedThenTypedNumberOffersTheDownloadAgain() {
        val cont = container(withPack = true)
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        DietPacks.setManagerForTest(cont.packs)
        val (h, _) = openBarcode(cont)
        awaitTrue { h.vm.ui.value.barcodePack.installed }
        h.vm.removeBarcodePack()
        awaitTrue { !h.vm.ui.value.barcodePack.installed }
        typeAndLookUp("8901058000290")
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Add as my food")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Not in your foods, and barcode data isn’t downloaded yet.").assertExists()
        assertEquals(0, cont.barcodeDownloads, "offered, not started")
    }

    // ---- Under 18 ----

    @Test fun underEighteenSeesNoNumbersOnAScannedProduct() {
        val cont = container(withPack = true)
        cont.reset(SetupState.DIARY)
        runBlocking {
            cont.settings.update { it.copy(justTrack = true) }
            cont.repo.saveProfile(DietProfile(birthYear = today.year - 15))
        }
        openBarcode(cont)
        typeAndLookUp("8901058000290")
        rule.waitUntil(5_000) { rule.allTextEveryRoot().any { it.contains("Fixture biscuits") } }
        val text = rule.allTextEveryRoot()
        assertTrue(text.none { NumberText.kcal.containsMatchIn(it) }, "kcal shown to an under-18: $text")
        assertTrue(text.none { it.contains("FIBRE", ignoreCase = true) || Regex("""\bP \d""").containsMatchIn(it) }, "macros shown to an under-18: $text")
        assertTrue(text.any { it.contains("Open Food Facts") }, "the attribution still shows")
    }

    // ---- Fixer's checks (D4a fix round 1) ----

    @Test fun notFoundIsLookedUpAgainOnceTheDataArrives() {
        val cont = container(withPack = false)
        val (h, _) = openBarcode(cont)
        typeAndLookUp("8901058000290")
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Not in your foods, and barcode data isn’t downloaded yet.")).fetchSemanticsNodes().isNotEmpty() }
        // The download finishes while Not found is up: the same number is looked up again and the product opens.
        Fixtures.install(cont.packs!!, PackKind.BARCODE_IN, "fixture-barcode.db")
        h.vm.refreshPacks()
        rule.waitUntil(5_000) { rule.allTextEveryRoot().any { it.contains("Fixture biscuits") } }
        assertEquals(0, cont.barcodeDownloads, "no download from the refresh")
    }

    private class Typing : BarcodeActions {
        val events = mutableListOf<Boolean>()
        val looked = mutableListOf<String>()
        override fun typing(open: Boolean) { events += open }
        override fun lookUp(code: String) { looked += code }
    }

    @Test fun readingPausesWhileTheNumberSheetIsOpen() {
        // Code review #4: the screen says when the sheet opens and closes, and the route pauses the analyzer.
        val r = Typing()
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        assertEquals(listOf(true), r.events)
        rule.onNode(hasSetTextAction()).performTextInput("8901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitForIdle()
        // A look-up keeps reading paused (the result is about to show): no "closed" event that would resume it.
        assertEquals(listOf(true), r.events)
        assertEquals(listOf("8901058000290"), r.looked)
    }

    @Test fun theGuideBoxIsReportedInsideTheScreen() {
        var got: Triple<app.klabs.kinetry.diet.barcode.BarcodeReader.Box, Float, Float>? = null
        val r = object : BarcodeActions {
            override fun guide(box: app.klabs.kinetry.diet.barcode.BarcodeReader.Box, viewW: Float, viewH: Float) { got = Triple(box, viewW, viewH) }
        }
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packIn), r, preview = {}) } }
        rule.waitForIdle()
        val (box, w, h) = assertNotNull(got)
        assertTrue(box.left > 0f && box.right < w && box.top > 0f && box.bottom < h / 2, "$box in $w × $h: in the upper half")
        assertEquals(0.46f, (box.bottom - box.top) / (box.right - box.left), 0.01f)
    }

    @Test fun theGuideBoxDoesNotMoveBetweenStates() {
        val boxes = mutableListOf<app.klabs.kinetry.diet.barcode.BarcodeReader.Box>()
        val r = object : BarcodeActions {
            override fun guide(box: app.klabs.kinetry.diet.barcode.BarcodeReader.Box, viewW: Float, viewH: Float) { boxes += box }
        }
        var ui by androidx.compose.runtime.mutableStateOf(BarcodeUi(pack = packIn))
        rule.setContent { Themed { BarcodeScreen(ui, r, preview = {}) } }
        rule.waitForIdle()
        ui = BarcodeUi(pack = PackUi(installed = false, downloadBytes = 519_342))
        rule.waitForIdle()
        ui = BarcodeUi(pack = packIn, notFound = BarcodeLookup.NotFound("012345678905", true))
        rule.waitForIdle()
        assertTrue(boxes.isNotEmpty())
        assertEquals(1, boxes.distinct().size, "the box stays put: $boxes")
    }

    @Test fun customFoodSaysWhenTheBarcodeIsOnAnotherFood() {
        rule.setContent {
            Themed {
                app.klabs.kinetry.diet.ui.CustomFoodScreen(null, "", {}, {}, initialBarcode = "8901058000290", barcodeOwner = { "Glucose biscuits" })
            }
        }
        rule.waitUntil(3_000) { rule.allText().any { it.contains("Now on “Glucose biscuits”. Saving moves it here.") } }
    }

    @Test fun customFoodFromAScanSaysWhyTheNumberIsThere() {
        rule.setContent { Themed { app.klabs.kinetry.diet.ui.CustomFoodScreen(null, "", {}, {}, initialBarcode = "8901058000290") } }
        rule.waitForIdle()
        assertTrue(rule.allText().any { it.contains("From your scan. The next scan finds this food.") })
    }

    @Test fun customFoodWithAWrongBarcodeShowsAnError() {
        rule.setContent { Themed { app.klabs.kinetry.diet.ui.CustomFoodScreen(null, "", {}, {}, initialBarcode = "8901058000291") } }
        rule.waitForIdle()
        val error = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)
        assertTrue(rule.onAllNodes(error, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
