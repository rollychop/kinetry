package app.klabs.kinetry.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.camera.AndroidSpeech
import app.klabs.kinetry.core.cue.VoiceMode
import app.klabs.kinetry.ui.player.LocalVoiceUi
import app.klabs.kinetry.ui.player.PlayerActions
import app.klabs.kinetry.ui.player.PlayerScreen
import app.klabs.kinetry.ui.player.VoiceUi
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.video.FormVideoIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

/**
 * M-V and M-Y on Android: the voice fallback chain on a real (shadowed) engine, the TalkBack live-region
 * rule on the rest timer, and how a form video's Custom Tab intent is built and falls back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class VoiceVideoTest {
    @get:Rule val rule = createComposeRule()
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() = ShadowTextToSpeech.reset()

    private fun started(locale: Locale): AndroidSpeech {
        val s = AndroidSpeech(app, locale, manageFocus = false, rate = 0.9f)
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(TextToSpeech.SUCCESS)
        return s
    }

    // ---------------------------------------------------------------- R20: Hindi → English → tones

    @Test fun hindiVoiceSpeaksHindi() {
        ShadowTextToSpeech.addLanguageAvailability(Locale("hi", "IN"))
        val s = started(Locale("hi", "IN"))
        assertEquals(VoiceMode.OWN, s.mode)
        assertTrue(s.ready)
        assertEquals("hi", s.spokenLocale.language)
    }

    @Test fun noHindiVoiceFallsToEnglish() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val s = started(Locale("hi", "IN"))
        assertEquals(VoiceMode.ENGLISH, s.mode)
        assertTrue(s.ready)
        assertTrue(s.usesEnglish)
        assertEquals("en", s.spokenLocale.language)
    }

    @Test fun noVoiceAtAllIsTonesOnly() {
        val s = started(Locale("hi", "IN"))
        assertEquals(VoiceMode.TONES, s.mode)
        assertTrue(s.failed)
        assertFalse(s.ready)
    }

    @Test fun theRateChangesFromTheNextLine() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val s = started(Locale.ENGLISH)
        s.rate = 1.2f
        s.speakNow("Halfway.")
        assertEquals(listOf("Halfway."), shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).spokenTextList.toList())
    }

    // ---------------------------------------------------------------- R19: the rest timer's live region

    private fun restScreen(ui: VoiceUi) {
        val (s, now) = M2Fixtures.resting
        rule.setContent {
            KinetryTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVoiceUi provides ui) {
                    PlayerScreen(s, { now }, M2Fixtures.env(), PlayerActions.None, summary = null, onSave = {}, onDiscard = {}, onCamera = {})
                }
            }
        }
    }

    private val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Test fun restTimerAnnouncesItselfWithoutOurVoice() {
        restScreen(VoiceUi(liveTimer = true))
        assertEquals(1, rule.onAllNodes(live, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun withTalkBackAndOurVoiceTheRestTimerHasNoLiveRegion() {
        restScreen(VoiceUi(liveTimer = false, spoken = true))
        assertEquals(0, rule.onAllNodes(live, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    // ---------------------------------------------------------------- R1: Custom Tab intents and fallbacks

    private val id = "dQw4w9WgXcQ"
    private val url = "https://www.youtube.com/watch?v=$id"

    @Test fun partialTabCarriesHeightReferrerAndPackage() {
        val i = FormVideoIntents.customTab(app, "com.android.chrome", url, 1_120, 0xFF202020.toInt())
        assertEquals(Uri.parse(url), i.data)
        assertEquals("com.android.chrome", i.`package`)
        assertEquals(Uri.parse("android-app://" + app.packageName), i.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java))
        assertEquals(1_120, i.getIntExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX, -1))
        assertEquals(CustomTabsIntent.ACTIVITY_HEIGHT_ADJUSTABLE, i.getIntExtra(CustomTabsIntent.EXTRA_ACTIVITY_HEIGHT_RESIZE_BEHAVIOR, -1))
        assertTrue(i.hasExtra(CustomTabsIntent.EXTRA_SESSION))
        val full = FormVideoIntents.customTab(app, "com.android.chrome", url, null, 0)
        assertFalse(full.hasExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX))
        assertEquals(Uri.parse("android-app://" + app.packageName), full.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java))
    }

    /** A context that records what it starts, and refuses intents [refuse] matches (as a phone without that app). */
    private class Recorder(base: Context, val refuse: (Intent) -> Boolean) : ContextWrapper(base) {
        val started = ArrayList<Intent>()
        override fun startActivity(intent: Intent) {
            if (refuse(intent)) throw ActivityNotFoundException()
            started += intent
        }
    }

    @Test fun theSheetIsTriedFirst() {
        val ctx = Recorder(app) { false }
        val forResult = ArrayList<Intent>()
        assertTrue(FormVideoIntents.open(ctx, id, 1_000, 0, { forResult += it }, pkg = "com.android.chrome"))
        assertEquals(1, forResult.size)
        assertEquals(1_000, forResult[0].getIntExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX, -1))
        assertTrue(ctx.started.isEmpty())
    }

    @Test fun aSheetThatWontStartFallsToAFullTabThenToTheLink() {
        val ctx = Recorder(app) { false }
        assertTrue(FormVideoIntents.open(ctx, id, 1_000, 0, { throw ActivityNotFoundException() }, pkg = "com.android.chrome"))
        assertEquals("com.android.chrome", ctx.started.single().`package`)
        assertFalse(ctx.started.single().hasExtra(CustomTabsIntent.EXTRA_INITIAL_ACTIVITY_HEIGHT_PX))

        val noTabs = Recorder(app) { it.`package` != null }
        assertTrue(FormVideoIntents.open(noTabs, id, 1_000, 0, { throw ActivityNotFoundException() }, pkg = "com.android.chrome"))
        val link = noTabs.started.single()
        assertEquals(Intent.ACTION_VIEW, link.action)
        assertNull(link.`package`)
        assertEquals(Uri.parse(url), link.data)
        assertTrue(link.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(Uri.parse("android-app://" + app.packageName), link.getParcelableExtra(Intent.EXTRA_REFERRER, Uri::class.java))
    }

    @Test fun withoutACustomTabsBrowserOnlyTheLinkIsTried() {
        val ctx = Recorder(app) { false }
        var sheet = false
        assertTrue(FormVideoIntents.open(ctx, id, 1_000, 0, { sheet = true }, pkg = null))
        assertFalse(sheet)
        assertEquals(Intent.ACTION_VIEW, ctx.started.single().action)
        // Nothing at all can open it: the caller shows "No browser…".
        val nothing = Recorder(app) { true }
        assertFalse(FormVideoIntents.open(nothing, id, 1_000, 0, { throw ActivityNotFoundException() }, pkg = null))
    }
}
