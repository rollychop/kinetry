package app.klabs.kinetry.diet.d4

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.diet.ui.BarcodeActions
import app.klabs.kinetry.diet.ui.BarcodeScreen
import app.klabs.kinetry.diet.ui.BarcodeUi
import app.klabs.kinetry.diet.ui.PackUi
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI critique D4a #3: at 1.6× text on a small phone the scanner panel's buttons stay on screen without scrolling
 * (they are pinned under the panel's text), in every state the critique showed cut off (80b, 80c, 80e).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi", fontScale = 1.6f)
class BarcodeBigTextTest {
    @get:Rule val rule = createComposeRule()
    private val none = object : BarcodeActions {}
    private val packOut = PackUi(installed = false, downloadBytes = 519_342)

    @Test fun noDataShowsDownloadAndTypeTheNumber() {
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packOut, hasTorch = true), none, preview = {}) } }
        rule.onNodeWithText("Download").assertIsDisplayed()
        rule.onNodeWithText("Type the number").assertIsDisplayed()
    }

    @Test fun downloadingShowsCancelAndTypeTheNumber() {
        val running = packOut.copy(progress = PackProgress(PackProgress.State.RUNNING, 210_000, 519_342))
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = running), none, preview = {}) } }
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        rule.onNodeWithText("Type the number").assertIsDisplayed()
    }

    @Test fun notFoundWithoutDataShowsAllThreeActions() {
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packOut, notFound = BarcodeLookup.NotFound("8901234567890", false)), none, preview = {}) } }
        rule.onNodeWithText("Add as my food").assertIsDisplayed()
        rule.onNodeWithText("Download barcode data · 0.5 MB").assertIsDisplayed()
        rule.onNodeWithText("Scan again").assertIsDisplayed()
    }

    @Test fun bigTextDropsTheSecondParagraph() {
        rule.setContent { Themed { BarcodeScreen(BarcodeUi(pack = packOut), none, preview = {}) } }
        rule.onNodeWithText("Nothing is uploaded.").assertDoesNotExist()
    }
}
