package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.robolectric.RuntimeEnvironment
import app.klabs.kinetry.ui.theme.KinetryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The detail screen's 3D tile: the switch, the first body by itself (D2) or on a tap, the view and its TalkBack. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class Human3dHeaderTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
    private val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())

    private fun show(packs: FakePacks, settings: FakeSettings, gl: Boolean = true, archetype: String = "squat") {
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                    Human3dHeader("Bodyweight squat", archetype, withoutWeight = false, source = packs, store = settings, gles3 = gl) { m ->
                        Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                    }
                }
            }
        }
    }

    @Test fun withoutGles3OrA3dClipOnlyTheDrawingShows() {
        show(FakePacks(), FakeSettings(), gl = false)
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_tab_3d)).fetchSemanticsNodes().size)
    }

    @Test fun firstOpenShowsTheDrawingThenDownloadsTheFemaleBodyByItselfWithNoTap() {
        // D2 (Rohit, Dec 31: "Download by itself"): no Get 3D step; the preselected body is chosen and queued under the
        // automatic rules as the 3D card shows, and the body can still be changed there
        val packs = FakePacks(); val settings = FakeSettings()
        show(packs, settings)
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.waitForIdle()
        val size = android.text.format.Formatter.formatShortFileSize(ctx, 659_000L)
        rule.onNodeWithText(s(R.string.h3d_starting, s(R.string.h3d_body_female), size)).assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText(s(R.string.h3d_setup_title)).fetchSemanticsNodes().size)
        rule.waitUntil(5_000) { synchronized(packs.autos) { packs.autos.isNotEmpty() } }
        assertEquals(Body.FEMALE, settings.state.value.body)
        val (auto, manual) = synchronized(packs.autos) { packs.autos.last() }
        assertEquals(Body.FEMALE, auto.body); assertEquals(false, manual)
        assertTrue("no tap download", packs.downloads.isEmpty())
        // the body can be changed on the card: the other one downloads instead
        rule.onNodeWithText(s(R.string.h3d_body_male)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple(Body.MALE, false, false)), packs.downloads)
        assertEquals(Body.MALE, settings.state.value.body)
    }

    @Test fun withAutomaticDownloadsOffTheSetupCardAsksAndDownloadsOnlyOnTap() {
        val packs = FakePacks(); val settings = FakeSettings(Human3dSettings(autoDownload = false))
        show(packs, settings)
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_setup_title)).assertIsDisplayed()
        assertTrue("no download before the tap", packs.downloads.isEmpty())
        rule.onNode(SemanticsMatcher("download button") { n ->
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.startsWith(downloadPrefix()) } == true
        }).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple(Body.FEMALE, false, false)), packs.downloads)
        assertEquals(Body.FEMALE, settings.state.value.body)
        assertTrue("nothing automatic with the switch off", synchronized(packs.autos) { packs.autos.isEmpty() })
    }

    @Test fun aCancelledDownloadWaitsForADownloadTap() {
        val packs = FakePacks().apply { held = true }
        show(packs, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_auto_held)).assertIsDisplayed()
        assertTrue(synchronized(packs.autos) { packs.autos.isEmpty() })
        rule.onNode(SemanticsMatcher("download button") { n ->
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.startsWith(downloadPrefix()) } == true
        }).performClick()
        rule.waitForIdle()
        assertEquals(listOf(Triple(Body.FEMALE, false, false)), packs.downloads)
    }

    private fun downloadPrefix(): String = s(R.string.h3d_download_size, "\u0000").substringBefore("\u0000")

    @Test fun notNowGoesBackToTheDrawingAndRemembersIt() {
        val settings = FakeSettings(Human3dSettings(autoDownload = false))
        show(FakePacks(), settings)
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_not_now)).performClick()
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(false, settings.state.value.prefer3d)
    }

    @Test fun downloadingShowsProgressAndCancel() {
        val packs = FakePacks(progressFlow = kotlinx.coroutines.flow.MutableStateFlow(H3dProgress(H3dProgress.State.RUNNING, 200_000, 659_000)))
        show(packs, FakeSettings(Human3dSettings(body = Body.MALE)))
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_cancel)).performClick()
        assertEquals(1, packs.cancels)
    }

    @Test fun readyOpensIn3dWithADescriptionAndTurnActions() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        show(packs, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        val view = rule.onNode(SemanticsMatcher("3D view") { n ->
            n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("3D view of Bodyweight squat") } == true
        })
        view.assertExists()
        val actions = view.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        for (l in listOf(s(R.string.h3d_turn_left), s(R.string.h3d_turn_right), s(R.string.h3d_pause))) assertTrue("$l in $actions", l in actions)
        rule.onNodeWithText("½×").performClick()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.h3d_full_screen)))).performClick()
        rule.onNodeWithText(s(R.string.h3d_hint_full)).assertExists()
        assertTrue(packs.downloads.isEmpty())
    }
}
