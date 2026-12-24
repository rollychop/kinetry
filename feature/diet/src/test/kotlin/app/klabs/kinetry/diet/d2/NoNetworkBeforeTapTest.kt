package app.klabs.kinetry.diet.d2

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.NavHostController
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackManager
import app.klabs.kinetry.diet.settings.SetupState
import app.klabs.kinetry.diet.ui.DietClock
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.net.FetchResult
import app.klabs.kinetry.net.Fetcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * docs/diet-plan.md §7, R7: no network request before the first Download tap. Food, setup, search, Body,
 * Settings → Diet and Downloads are opened with no pack: the download client is never made or called and no
 * download starts. Sizes come from the manifest bundled in the APK. Then one tap on Download starts one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class NoNetworkBeforeTapTest {
    @get:Rule val rule = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 12, 22)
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
        // The real pack manager: bundled manifest, nothing installed.
        c = TestDietContainer(context, PackManager(context))
        c.reset(SetupState.NONE)
    }

    @After fun tearDown() {
        DietPacks.fetcherFactory = oldFactory
        holder?.clear()
        rule.waitForIdle()
        Thread.sleep(200)
        c.db.close()
    }

    @Test fun everyDietScreenOpensWithoutTouchingTheNetwork() {
        val vm = VmHolder(c, DietClock(today = { today }, hour = { 9 })).also { holder = it }.vm
        var nav: NavHostController? = null
        rule.setContent { DietHarness(vm) { nav = it } }
        awaitTrue { vm.ui.value.loaded }
        // Setup: intro, about you, body, goal and the data offer; finish without the download.
        rule.onNodeWithText("Set up").performClick()
        rule.onNode(hasContentDescription("Year you were born")).performTextInput("1990")
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Next").performClick()
        val size = assertNotNull(vm.ui.value.pack.downloadBytes, "the size comes from the bundled manifest")
        rule.onNodeWithText("Finish without it").performClick()
        awaitTrue { vm.ui.value.settings.setupState == SetupState.DONE }
        rule.waitForIdle()
        // The log with its data card, search with no pack, Body, Settings → Diet, Downloads.
        rule.onNodeWithText("Add food").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("dal")
        rule.waitForIdle()
        rule.runOnUiThread { nav!!.popBackStack() }
        rule.onNodeWithText("Body").performClick()
        rule.runOnUiThread { nav!!.navigate(DietRoutes.SETTINGS) }
        rule.waitForIdle()
        rule.runOnUiThread { nav!!.navigate(DietRoutes.PACKS) }
        rule.waitForIdle()
        rule.runOnUiThread { nav!!.navigate(DietRoutes.SUPPORT) }
        rule.waitForIdle()
        assertEquals(0, clients, "no download client was made")
        assertEquals(0, requests)
        assertEquals(0, c.downloads, "no download started")
        // One tap on the Downloads screen's button that shows the size starts exactly one download.
        rule.runOnUiThread { nav!!.popBackStack() }
        rule.waitForIdle()
        // The food data card comes first; the barcode data (D4) has its own card and Download below it.
        rule.onAllNodesWithText("Download")[0].performClick()
        assertEquals(1, c.downloads)
        assertEquals(0, c.barcodeDownloads, "the barcode data needs its own tap")
        assert(size > 0)
    }
}
