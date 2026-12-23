package app.klabs.kinetry.diet.d4

import android.Manifest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.d2.DietHarness
import app.klabs.kinetry.diet.d2.TestDietContainer
import app.klabs.kinetry.diet.d2.VmHolder
import app.klabs.kinetry.diet.d2.awaitTrue
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals

/**
 * Tester's check of docs/diet-plan.md §7 R7 for the barcode route (code review #10: NoNetworkBeforeTapTest
 * doesn't open food/barcode): with the real pack manager and nothing installed, opening the scan, typing a number
 * and reaching Not found makes no download client and no request. Only the Download tap starts one download,
 * of the barcode data only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class TesterBarcodeNoNetworkTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 23)
    private var clients = 0
    private var requests = 0
    private val oldFactory = DietPacks.fetcherFactory
    private lateinit var c: TestDietContainer
    private var holder: VmHolder? = null

    @Before fun setUp() {
        DietPacks.fetcherFactory = {
            clients++
            object : Fetcher {
                override suspend fun get(url: String, rangeFrom: Long?): FetchResult { requests++; error("no network in this test") }
            }
        }
        c = TestDietContainer(context, PackManager(context))
        c.reset(SetupState.DONE)
    }

    @After fun tearDown() {
        DietPacks.fetcherFactory = oldFactory
        holder?.clear()
        rule.waitForIdle()
        Thread.sleep(200)
        c.db.close()
    }

    private fun open(): NavHostController {
        val vm = VmHolder(c, DietClock(today = { today }, hour = { 16 })).also { holder = it }.vm
        var nav: NavHostController? = null
        rule.setContent { DietHarness(vm) { nav = it } }
        awaitTrue { vm.ui.value.loaded }
        rule.runOnIdle { nav!!.navigate(DietRoutes.barcode(MealSlot.SNACKS)) }
        rule.waitForIdle()
        return nav!!
    }

    @Test fun permissionScreenTouchesNoNetwork() {
        open()
        rule.onNodeWithText("Scan packaged food").assertExists()
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        assertEquals(0, clients, "no download client was made")
        assertEquals(0, requests)
        assertEquals(0, c.downloads + c.barcodeDownloads)
    }

    @Test fun scanTypeAndNotFoundTouchNoNetworkUntilDownloadIsTapped() {
        shadowOf(context).grantPermissions(Manifest.permission.CAMERA)
        open()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("The camera couldn’t start. You can type the number instead.")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Type the number").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("8901058000290")
        rule.onNodeWithText("Look up").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Add as my food")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, clients, "no download client was made")
        assertEquals(0, requests)
        assertEquals(0, c.downloads + c.barcodeDownloads, "offered, not started")
        // The one button that shows the size starts exactly one download: the barcode data, not the food data.
        rule.onNode(hasText("Download barcode data ·", substring = true)).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, c.barcodeDownloads)
        assertEquals(0, c.downloads)
    }
}
