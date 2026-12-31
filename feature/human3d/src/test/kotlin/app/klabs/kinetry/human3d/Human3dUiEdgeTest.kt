package app.klabs.kinetry.human3d

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.ui.theme.KinetryTheme
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Tester (M2): the 3D tile and Settings → 3D view at their edges: the GL side failing (no GLES 3 path, a load that
 * fails), TalkBack's actions and spoken state, state kept across an activity re-creation (process death), and
 * Settings' body pick, tone, Delete, Cancel and credits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1800dp")
class Human3dUiEdgeTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
    private val poster = BitmapPainter(Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888).asImageBitmap())

    @After fun tearDown() { Human3d.failedThisSession = false }

    @Composable
    private fun Header(packs: BodyPackSource, settings: FakeSettings, gl: Boolean = true) {
        KinetryTheme(darkTheme = false) {
            CompositionLocalProvider(LocalH3dPoster provides H3dPosters(poster, poster)) {
                Human3dHeader("Bodyweight squat", "squat", withoutWeight = false, source = packs, store = settings, gles3 = gl) { m ->
                    Box(m.fillMaxWidth().height(200.dp)) { Text("DRAWING") }
                }
            }
        }
    }

    private fun viewNode() = rule.onNode(SemanticsMatcher("3D view") { n ->
        n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("3D view of Bodyweight squat") }
    })

    /** Installed, but every load fails (a bad file on the phone): F2 removes it and asks again. */
    private class FailingPacks(val inner: FakePacks = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))) : BodyPackSource by inner {
        override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = throw IOException("bent file")
    }

    @Test fun aLoadThatFailsRemovesTheFilesAndOffersTheDownloadAgain() {
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE))
        val packs = FailingPacks()
        rule.setContent { Header(packs, settings) }
        rule.waitForIdle()
        // fix round 1 (F2): a file problem is not a phone problem; 3D stays on for the session
        assertTrue("not a GL failure", !Human3d.failedThisSession)
        assertEquals(listOf(Body.FEMALE), packs.inner.discards)
        rule.onNodeWithText(s(R.string.h3d_failed_files)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_try_again)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(Body.FEMALE, packs.inner.downloads.single().first)
    }

    /** R1-a: out of memory while loading is not a file problem: the files stay and 3D is off for the session. */
    @Test fun aLoadThatRunsOutOfMemoryKeepsTheFilesAndShowsTheDrawing() {
        val inner = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val packs = object : BodyPackSource by inner {
            override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = throw OutOfMemoryError("direct buffers")
        }
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE))) }
        rule.waitForIdle()
        assertTrue("3D off for the session", Human3d.failedThisSession)
        assertTrue("files kept", inner.discards.isEmpty())
        assertTrue(inner.installed(Body.FEMALE))
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_unavailable)).assertIsDisplayed()
        assertTrue(inner.downloads.isEmpty())
    }

    @Test fun fileAndFormatErrorsAreTheOnlyOnesThatRemoveTheFiles() {
        assertTrue(isPackFileError(IOException("bent")))
        assertTrue(isPackFileError(java.util.zip.ZipException("bad zip")))
        assertTrue(isPackFileError(app.klabs.kinetry.core.human3d.Human3dPackException("pin")))
        assertTrue(isPackFileError(app.klabs.kinetry.core.human3d.KMeshFormatException("kmesh")))
        assertTrue(isPackFileError(app.klabs.kinetry.core.render3d.TextureFormatException("ktx")))
        assertTrue(!isPackFileError(OutOfMemoryError()))
        assertTrue(!isPackFileError(IllegalStateException("bug")))
    }

    /** UI 14 nit: with GL failed, the 3D segment is greyed and can't be picked. */
    @Test fun aGlFailureGreysTheThreeDSegment() {
        Human3d.failedThisSession = true
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE, prefer3d = true))) }
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).assertIsNotEnabled().assertIsNotSelected()
        rule.onNodeWithText(s(R.string.h3d_unavailable)).assertIsDisplayed()
    }

    @Test fun aFailureEarlierInTheSessionKeepsOtherSquatsOnTheDrawing() {
        Human3d.failedThisSession = true
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE))) }
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_unavailable)).assertIsDisplayed()
        assertTrue(packs.downloads.isEmpty())
    }

    @Test fun noGles3MeansNoTabsAndNoDownloadEvenWithAChosenBody() {
        val packs = FakePacks()
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.MALE)), gl = false) }
        rule.onNodeWithText("DRAWING").assertIsDisplayed()
        assertEquals(0, rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().size)
        assertTrue(packs.downloads.isEmpty())
    }

    @Test fun talkBackCanTurnZoomJumpToEverySideAndPauseAndHearsThePause() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        rule.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE))) }
        val actions = viewNode().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val labels = actions.map { it.label }
        val want = listOf(s(R.string.h3d_turn_left), s(R.string.h3d_turn_right), s(R.string.h3d_zoom_in), s(R.string.h3d_zoom_out), s(R.string.h3d_pause)) +
            listOf(R.string.h3d_facing_front, R.string.h3d_facing_three_quarter, R.string.h3d_facing_side, R.string.h3d_facing_back, R.string.h3d_facing_top)
                .map { s(R.string.h3d_show_from, s(it)) }
        for (l in want) assertTrue("$l in $labels", l in labels)
        assertEquals("no duplicate action labels", labels.size, labels.toSet().size)
        for (a in actions) assertTrue("${a.label} handled", a.action())
        // the Pause action ran: the description says Paused once the controls catch up
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        val desc = viewNode().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertTrue(desc, desc.contains(s(R.string.h3d_state_paused)))
        val labels2 = viewNode().fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertTrue("the action now says Play: $labels2", s(R.string.h3d_play) in labels2)
    }

    @Test fun theFullScreenViewerAndThePickedBodySurviveProcessDeath() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val tester = StateRestorationTester(rule)
        tester.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE))) }
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.h3d_full_screen)))).performClick()
        rule.onNodeWithText(s(R.string.h3d_hint_full)).assertExists()
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(s(R.string.h3d_hint_full)).assertExists()
    }

    @Test fun theSetupCardKeepsThePickedBodyAcrossProcessDeath() {
        val packs = FakePacks()
        // the setup card (a tap) shows with automatic downloads off; on, the body downloads by itself (D2)
        val settings = FakeSettings(Human3dSettings(autoDownload = false))
        val tester = StateRestorationTester(rule)
        tester.setContent { Header(packs, settings) }
        rule.onNodeWithText(s(R.string.h3d_tab_3d)).performClick()
        rule.onNodeWithText(s(R.string.h3d_body_male)).performClick()
        tester.emulateSavedInstanceStateRestore()
        rule.onNode(SemanticsMatcher("download button") { n ->
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.startsWith(s(R.string.h3d_download_size, "\u0000").substringBefore("\u0000")) }
        }).performClick()
        rule.waitForIdle()
        assertEquals(Body.MALE, packs.downloads.single().first)
    }

    /**
     * The viewer's controller (play/pause, half speed, the camera's angle and zoom) lives in a plain `remember`, so
     * after the system kills the app in the background and the user returns, a paused view plays again and the
     * camera is back at its default angle. Rotation itself keeps it (the activity handles orientation changes).
     */
    @Test fun aPausedViewStaysPausedAcrossProcessDeath() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val tester = StateRestorationTester(rule)
        tester.setContent { Header(packs, FakeSettings(Human3dSettings(body = Body.FEMALE))) }
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.h3d_pause)))).performClick()
        rule.onNodeWithText("½×").performClick()
        rule.mainClock.advanceTimeBy(700)
        tester.emulateSavedInstanceStateRestore()
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.h3d_play)))).assertExists()
        val desc = viewNode().fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertTrue(desc, desc.contains(s(R.string.h3d_state_paused)))
    }

    // ---- Settings → 3D view

    private fun settingsScreen(packs: FakePacks, settings: FakeSettings) = rule.setContent {
        KinetryTheme(darkTheme = false) { Human3dSettingsScreen(onBack = {}, source = packs, store = settings) }
    }

    @Test fun settingsBodyPickWithAutomaticDownloadsOnDownloadsTheNewBodyAtOnce() {
        // P1: the new body arrives by itself (the one in use stays until it's in)
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE, wifiOnly = true))
        settingsScreen(packs, settings)
        rule.onNodeWithText(s(R.string.h3d_body_male)).performClick()
        rule.waitForIdle()
        assertEquals(Body.MALE, settings.state.value.body)
        assertEquals(listOf(Triple(Body.MALE, true, false)), packs.downloads)
        rule.onNodeWithText(s(R.string.h3d_body_downloads_auto)).assertIsDisplayed()
    }

    @Test fun settingsBodyPickAsksBeforeDownloadingAndDownloadsOnlyOnTap() {
        // with automatic downloads off, a tap is still needed
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE))
        val settings = FakeSettings(Human3dSettings(body = Body.FEMALE, wifiOnly = true, autoDownload = false))
        settingsScreen(packs, settings)
        rule.onNodeWithText(s(R.string.h3d_body_male)).performClick()
        rule.waitForIdle()
        assertEquals(Body.MALE, settings.state.value.body)
        rule.onNodeWithText(s(R.string.h3d_body_needs_download)).assertIsDisplayed()
        assertTrue("switching body downloads nothing by itself", packs.downloads.isEmpty())
        rule.onNode(SemanticsMatcher("download button") { n ->
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.startsWith(s(R.string.h3d_download) + " (") }
        }).performClick()
        assertEquals(listOf(Triple(Body.MALE, true, false)), packs.downloads)
    }

    @Test fun settingsToneQualityAndWifiAreSaved() {
        val settings = FakeSettings()
        settingsScreen(FakePacks(), settings)
        rule.onNodeWithText(s(R.string.h3d_tone_deep)).performClick()
        rule.onNodeWithText(s(R.string.h3d_quality_saver)).performClick()
        rule.onNodeWithText(s(R.string.h3d_wifi_only)).performClick()
        rule.waitForIdle()
        assertEquals(3, settings.state.value.skinTone)
        assertEquals(Quality.SAVER, settings.state.value.quality)
        // P1: Wi-Fi only is off by default, so the tap turns it on
        assertEquals(true, settings.state.value.wifiOnly)
    }

    @Test fun settingsDeleteRemovesEveryFileAndSaysSo() {
        val packs = FakePacks(installedBodies = mutableSetOf(Body.FEMALE, Body.MALE))
        settingsScreen(packs, FakeSettings(Human3dSettings(body = Body.FEMALE)))
        rule.onNodeWithText(s(R.string.h3d_delete)).performClick()
        rule.waitForIdle()
        assertEquals(1, packs.removes)
        rule.onNodeWithText(s(R.string.h3d_deleted)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.h3d_none_installed)).assertIsDisplayed()
    }

    @Test fun settingsCancelsARunningDownload() {
        val packs = FakePacks(progressFlow = MutableStateFlow(H3dProgress(H3dProgress.State.RUNNING, 100_000, 659_000)))
        settingsScreen(packs, FakeSettings(Human3dSettings(body = Body.MALE)))
        rule.onNodeWithText(s(R.string.h3d_cancel)).performClick()
        assertEquals(1, packs.cancels)
        assertTrue(packs.downloads.isEmpty())
    }

    @Test fun settingsShowEveryCredit() {
        settingsScreen(FakePacks(), FakeSettings())
        for (r in listOf(R.string.h3d_credit_gnm, R.string.h3d_credit_skin, R.string.h3d_credit_light)) rule.onNodeWithText(s(r)).assertExists()
    }

    @Test fun theStoreReadsUnknownOrOutOfRangeValuesAsDefaults() {
        val dir = createTempDirectory("h3d").toFile()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val ds = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "h.preferences_pb") }
        runBlocking {
            ds.updateData { p ->
                p.toMutablePreferences().apply {
                    this[stringPreferencesKey("body")] = "ALIEN"
                    this[intPreferencesKey("skin_tone")] = 9
                    this[stringPreferencesKey("quality")] = "ULTRA"
                }
            }
            val store = Human3dSettingsStore(ds)
            val s0 = store.settings.first()
            assertEquals(null, s0.body); assertEquals(3, s0.skinTone); assertEquals(Quality.AUTO, s0.quality)
            // P1: Wi-Fi only off and automatic downloads on by default
            assertEquals(false, s0.wifiOnly); assertEquals(true, s0.prefer3d); assertEquals(true, s0.autoDownload)
            store.update { it.copy(body = Body.MALE, skinTone = -4) }
            val s1 = store.settings.first()
            assertEquals(Body.MALE, s1.body); assertEquals(0, s1.skinTone)
            store.update { it.copy(body = null) }
            assertEquals(null, store.settings.first().body)
        }
        scope.cancel()
    }
}
