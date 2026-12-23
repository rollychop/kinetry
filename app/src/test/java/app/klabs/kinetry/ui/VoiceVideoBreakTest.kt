package app.klabs.kinetry.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.klabs.kinetry.core.cue.VoiceMode
import app.klabs.kinetry.ui.player.LocalVoiceUi
import app.klabs.kinetry.ui.player.PlayerActions
import app.klabs.kinetry.ui.player.PlayerScreen
import app.klabs.kinetry.ui.player.VoiceUi
import app.klabs.kinetry.ui.screens.TTS_SETTINGS_ACTION
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import app.klabs.kinetry.ui.video.FormVideoIntents
import app.klabs.kinetry.ui.video.FormVideoSection
import app.klabs.kinetry.ui.video.FormVideoUi
import app.klabs.kinetry.ui.video.VideoLinkSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tester pass on M-Y (form videos) and the M-V voice notice on Android: which browser the Custom Tab goes to
 * (Robolectric's package manager with no browser, a browser without Custom Tabs, a Custom Tabs browser),
 * the fallbacks when each way fails, the consent sheet's "Don't ask again", the link sheet with hostile
 * input, and the voice-fallback notice with its way to the phone's voice settings.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class VoiceVideoBreakTest {
    @get:Rule val rule = createComposeRule()
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val id = "dQw4w9WgXcQ"
    private val url = "https://www.youtube.com/watch?v=$id"
    private val referrer get() = Uri.parse("android-app://" + app.packageName)

    // ---------------------------------------------------------------- which browser (package manager)

    private fun installBrowser(pkg: String, customTabs: Boolean) {
        val pm = shadowOf(app.packageManager)
        val main = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(main)
        pm.addIntentFilterForActivity(
            main,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("http")
                addDataScheme("https")
            },
        )
        if (customTabs) {
            val svc = ComponentName(pkg, "$pkg.TabsService")
            pm.addServiceIfNotPresent(svc)
            pm.addIntentFilterForService(svc, IntentFilter(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION))
        }
    }

    @Test fun noBrowserAtAllMeansNoCustomTabsPackage() {
        assertNull(FormVideoIntents.customTabsPackage(app))
    }

    @Test fun aBrowserWithoutCustomTabsIsNotUsedForTabs() {
        installBrowser("org.example.plainbrowser", customTabs = false)
        assertNull(FormVideoIntents.customTabsPackage(app))
    }

    @Test fun theDefaultCustomTabsBrowserIsChosen() {
        installBrowser("org.example.tabsbrowser", customTabs = true)
        assertEquals("org.example.tabsbrowser", FormVideoIntents.customTabsPackage(app))
    }

    // ---------------------------------------------------------------- fallbacks

    /** Records what it starts; throws what [fail] returns for an intent (null: starts it). */
    private class Recorder(base: Context, val fail: (Intent) -> RuntimeException?) : ContextWrapper(base) {
        val started = ArrayList<Intent>()
        override fun startActivity(intent: Intent) {
            fail(intent)?.let { throw it }
            started += intent
        }
    }

    @Test fun securityExceptionsFallThroughEveryWay() {
        val ctx = Recorder(app) { if (it.`package` != null) SecurityException("not exported") else null }
        assertTrue(FormVideoIntents.open(ctx, id, 900, 0, { throw SecurityException("no") }, pkg = "org.example.tabsbrowser"))
        val link = ctx.started.single()
        assertEquals(Intent.ACTION_VIEW, link.action)
        assertEquals(Uri.parse(url), link.data)
        assertNull(link.`package`)
    }

    @Test fun aNonActivityContextGetsNewTaskOnEveryIntentItStarts() {
        val ctx = Recorder(app) { if (it.`package` != null) ActivityNotFoundException() else null }
        assertFalse(ctx is Activity)
        assertTrue(FormVideoIntents.open(ctx, id, 900, 0, { throw ActivityNotFoundException() }, pkg = "org.example.tabsbrowser"))
        for (i in ctx.started) assertTrue("${i.action} has NEW_TASK", i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun nothingOpensWhenNoWayWorksAndOnlyTheWatchPageIsEverTried() {
        val tried = ArrayList<Intent>()
        val ctx = Recorder(app) { tried += it; ActivityNotFoundException() }
        assertFalse(FormVideoIntents.open(ctx, id, 900, 0, { tried += it; throw ActivityNotFoundException() }, pkg = "org.example.tabsbrowser"))
        assertEquals(3, tried.size)
        for (i in tried) {
            assertEquals(Uri.parse(url), i.data)
            assertEquals(referrer, i.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java))
        }
        // The sheet first, then the full tab, then the plain link.
        assertTrue(tried[0].hasExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX))
        assertFalse(tried[1].hasExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX))
        assertEquals("org.example.tabsbrowser", tried[1].`package`)
        assertNull(tried[2].`package`)
    }

    @Test fun anUnexpectedSheetFailureStillFallsBack() {
        val ctx = Recorder(app) { null }
        assertTrue(FormVideoIntents.open(ctx, id, 900, 0, { throw IllegalArgumentException("height") }, pkg = "org.example.tabsbrowser"))
        assertEquals(1, ctx.started.size)
    }

    @Test fun aJunkIdNeverStartsAnything() {
        val ctx = Recorder(app) { null }
        var sheet = 0
        for (bad in listOf("", "javascript:alert(1)", "$id&list=PL1", "https://evil.tld")) {
            runCatching { FormVideoIntents.open(ctx, bad, 900, 0, { sheet++ }, pkg = "org.example.tabsbrowser") }
        }
        assertEquals(0, sheet)
        assertTrue(ctx.started.isEmpty())
    }

    @Test fun policyPagesOpenOnlyTheirFixedAddresses() {
        val ctx = Recorder(app) { null }
        FormVideoIntents.openPage(ctx, FormVideoIntents.YOUTUBE_TERMS)
        FormVideoIntents.openPage(ctx, FormVideoIntents.GOOGLE_PRIVACY)
        assertEquals(listOf("https://www.youtube.com/t/terms", "https://policies.google.com/privacy"), ctx.started.map { it.dataString })
        // No browser: nothing crashes.
        FormVideoIntents.openPage(Recorder(app) { ActivityNotFoundException() }, FormVideoIntents.YOUTUBE_TERMS)
    }

    // ---------------------------------------------------------------- consent sheet ("Ask before opening")

    private class Calls {
        var dontAsk = 0
        val saved = ArrayList<String?>()
    }

    private fun section(videoId: String?, ask: Boolean): Calls {
        val calls = Calls()
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                FormVideoSection("Tree pose", FormVideoUi(videoId, ask, onSave = { calls.saved += it }, onDontAsk = { calls.dontAsk++ }))
            }
        }
        return calls
    }

    /**
     * The next intent the screen started that is ours to check (a video, a policy page or the voice
     * settings), skipping anything else the test host started (the compose host activity itself).
     */
    private fun nextStarted(): Intent? {
        val shadow = shadowOf(RuntimeEnvironment.getApplication())
        while (true) {
            val i = shadow.nextStartedActivity ?: return null
            if (i.action == Intent.ACTION_VIEW || i.action == TTS_SETTINGS_ACTION || i.hasExtra(CustomTabsIntent.EXTRA_SESSION)) return i
        }
    }

    @Test fun askBeforeOpeningShowsTheConsentAndDontAskIsSavedOnOpen() {
        val calls = section(id, ask = true)
        rule.onNodeWithText("Watch your form video").performClick()
        rule.onNodeWithText("Open on YouTube?").assertExists()
        rule.onNodeWithText("YouTube Terms of Service", substring = true).assertExists()
        rule.onNodeWithText("Google Privacy Policy", substring = true).assertExists()
        assertNull("nothing opens before the user agrees", nextStarted())
        rule.onNodeWithText("Don't ask again").performClick()
        rule.onNodeWithText("Open video").performClick()
        rule.waitForIdle()
        assertEquals(1, calls.dontAsk)
        val opened = nextStarted()
        assertEquals(Uri.parse(url), opened?.data)
        assertEquals(0, rule.onAllNodesWithText("Open on YouTube?").fetchSemanticsNodes().size)
    }

    @Test fun openingWithoutTickingKeepsAsking() {
        val calls = section(id, ask = true)
        rule.onNodeWithText("Watch your form video").performClick()
        rule.onNodeWithText("Open video").performClick()
        rule.waitForIdle()
        assertEquals(0, calls.dontAsk)
        assertEquals(Uri.parse(url), nextStarted()?.data)
    }

    @Test fun cancelOpensNothingAndSavesNothing() {
        val calls = section(id, ask = true)
        rule.onNodeWithText("Watch your form video").performClick()
        rule.onNodeWithText("Don't ask again").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(0, calls.dontAsk)
        assertNull(nextStarted())
    }

    @Test fun withoutAskingTheVideoOpensStraightAway() {
        section(id, ask = false)
        rule.onNodeWithText("Watch your form video").performClick()
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("Open on YouTube?").fetchSemanticsNodes().size)
        val opened = nextStarted()
        assertEquals(Uri.parse(url), opened?.data)
        assertEquals(referrer, opened?.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java))
    }

    // ---------------------------------------------------------------- the link sheet

    private fun linkSheet(current: String?): Calls {
        val calls = Calls()
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                VideoLinkSheet("Tree pose", current, onSave = { calls.saved += it }, onDismiss = {})
            }
        }
        return calls
    }

    private val hasError = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

    @Test fun hostileLinksAreRefusedWithAnErrorAndNeverSaved() {
        val calls = linkSheet(null)
        rule.onNodeWithText("Save").assertIsNotEnabled()
        for (bad in listOf(
            "javascript:alert(1)", "intent://youtu.be/$id#Intent;end", "https://youtube.com.evil.tld/watch?v=$id",
            "https://user@youtu.be/$id", "https://youtu.be:443/$id", "https://youtu.be/${id}X", "https://www.youtube.com/playlist?list=PL1",
        )) {
            rule.onNode(hasSetTextAction()).performTextReplacement(bad)
            rule.onNodeWithText("Save").performClick()
            rule.onNodeWithText("That isn't a YouTube video link", substring = true).assertExists()
            assertEquals(bad, 1, rule.onAllNodes(hasError, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        assertTrue(calls.saved.isEmpty())
    }

    @Test fun aGoodLinkSavesOnlyTheIdAndEditingClearsTheError() {
        val calls = linkSheet(null)
        rule.onNode(hasSetTextAction()).performTextReplacement("nope")
        rule.onNodeWithText("Save").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("https://youtu.be/$id?si=Abc123&t=95&list=PL1")
        assertEquals(0, rule.onAllNodesWithText("That isn't a YouTube video link", substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithText("Save").performClick()
        assertEquals(listOf<String?>(id), calls.saved)
    }

    @Test fun anExistingLinkCanBeRemoved() {
        val calls = linkSheet(id)
        rule.onNodeWithText("Remove link").performClick()
        assertEquals(listOf<String?>(null), calls.saved)
    }

    // ---------------------------------------------------------------- M-V: the voice fallback notice

    private fun readyHold(ui: VoiceUi, state: Pair<app.klabs.kinetry.core.log.PlayerState, Long> = M2Fixtures.opened) {
        val (s, now) = state
        rule.setContent {
            KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
                CompositionLocalProvider(LocalVoiceUi provides ui) {
                    PlayerScreen(s, { now }, M2Fixtures.env(), PlayerActions.None, summary = null, onSave = {}, onDiscard = {}, onCamera = {})
                }
            }
        }
    }

    @Test fun noVoiceNoticeLeadsToThePhonesVoiceSettings() {
        readyHold(VoiceUi(notice = VoiceMode.TONES, spoken = true))
        rule.onNodeWithText("No voice on this phone can speak the cues", substring = true).assertExists()
        rule.onNodeWithText("Voice settings", substring = true).performClick()
        assertEquals(TTS_SETTINGS_ACTION, nextStarted()?.action)
    }

    @Test fun englishFallbackNoticeSaysEnglish() {
        readyHold(VoiceUi(notice = VoiceMode.ENGLISH, spoken = true))
        rule.onNodeWithText("cues are spoken in English", substring = true).assertExists()
    }

    @Test fun theNoticeIsNotShownOnceTheHoldRuns() {
        readyHold(VoiceUi(notice = VoiceMode.TONES, spoken = true), M2Fixtures.hold)
        assertEquals(0, rule.onAllNodesWithText("No voice on this phone", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun okHidesTheNoticeForTheSession() {
        var hidden = 0
        readyHold(VoiceUi(notice = VoiceMode.TONES, spoken = true, onDismissNotice = { hidden++ }))
        rule.onNodeWithText("OK").performClick()
        assertEquals(1, hidden)
    }

    @Test fun withTheVoiceWorkingThereIsNoNotice() {
        readyHold(VoiceUi(notice = null, spoken = true))
        assertEquals(0, rule.onAllNodesWithText("Voice settings", substring = true).fetchSemanticsNodes().size)
    }
}
