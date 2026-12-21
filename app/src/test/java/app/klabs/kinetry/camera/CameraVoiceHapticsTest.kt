package app.klabs.kinetry.camera

import android.content.Context
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.view.View
import app.klabs.kinetry.data.HapticsLevel
import app.klabs.kinetry.ui.Haptics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

/**
 * M3 tester: the real Android voice ([AndroidSpeech] on Robolectric's TextToSpeech) behind
 * [CueSpeaker], and haptics levels. Flush, missing-language fallback, the toggle mid-set, shutdown,
 * audio ducking, and Haptics → Off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraVoiceHapticsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() = ShadowTextToSpeech.reset()

    /** Builds the speech engine and has the platform report [status] for its start-up. */
    private fun speech(locale: Locale, status: Int = TextToSpeech.SUCCESS): Pair<AndroidSpeech, ShadowTextToSpeech> {
        val s = AndroidSpeech(context, locale)
        val tts = ShadowTextToSpeech.getLastTextToSpeechInstance()
        assertNotNull(tts)
        val shadow = shadowOf(tts)
        shadow.onInitListener.onInit(status)
        return s to shadow
    }

    @Test fun notReadyUntilTheEngineHasStarted() {
        val s = AndroidSpeech(context, Locale.ENGLISH)
        assertFalse(s.ready)
        val speaker = CueSpeaker(s, enabled = true)
        assertFalse(speaker.say("Chest up"))
        assertTrue(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).spokenTextList.isEmpty())
    }

    @Test fun anEngineThatFailsToStartNeverSpeaks() {
        val (s, shadow) = speech(Locale.ENGLISH, TextToSpeech.ERROR)
        assertFalse(s.ready)
        assertFalse(CueSpeaker(s, true).say("Chest up"))
        assertTrue(shadow.spokenTextList.isEmpty())
    }

    @Test fun everyCueFlushesAndDucksOtherAudio() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val (s, shadow) = speech(Locale.ENGLISH)
        assertTrue(s.ready)
        assertFalse(s.usesEnglish)
        val speaker = CueSpeaker(s, true)
        assertTrue(speaker.say("Chest up"))
        assertTrue(speaker.say("Go a bit lower"))
        assertEquals(TextToSpeech.QUEUE_FLUSH, shadow.queueMode)
        assertEquals(listOf("Chest up", "Go a bit lower"), shadow.spokenTextList.toList())
        val audio = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        val focus = audio.lastAudioFocusRequest
        assertNotNull(focus)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, focus.audioFocusRequest.focusGain)
        // Stopping gives the focus back (music comes back up).
        speaker.stop()
        assertTrue(shadow.isStopped)
        assertEquals(focus.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
    }

    @Test fun noHindiVoiceFallsBackToEnglishWords() {
        // The phone has only an English voice; the app is in Hindi.
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val (s, shadow) = speech(Locale("hi", "IN"))
        assertTrue(s.ready)
        assertTrue(s.usesEnglish)
        assertEquals("en", shadow.currentLanguage.language)
        // The caller then speaks the English words, never Hindi read by an English voice.
        val hindi = app.klabs.kinetry.ui.CueText.English
        assertEquals("Chest up", app.klabs.kinetry.ui.camera.spokenWords(app.klabs.kinetry.core.coach.CueKey.CHEST_UP.cue, hindi, s.usesEnglish, "अब दूसरी तरफ़"))
    }

    @Test fun aHindiVoiceIsUsedWhenThePhoneHasOne() {
        ShadowTextToSpeech.addLanguageAvailability(Locale("hi", "IN"))
        val (s, shadow) = speech(Locale("hi", "IN"))
        assertFalse(s.usesEnglish)
        assertEquals("hi", shadow.currentLanguage.language)
    }

    @Test fun englishPhoneWithoutAnyVoiceDataIsNotMarkedAsFallback() {
        val (s, _) = speech(Locale.UK)
        assertFalse("English is not a fallback for English", s.usesEnglish)
    }

    @Test fun turningVoiceOffMidSetStopsAtOnceAndSilencesLaterCues() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val (s, shadow) = speech(Locale.ENGLISH)
        val speaker = CueSpeaker(s, true)
        speaker.say("Chest up")
        speaker.enabled = false
        assertTrue(shadow.isStopped)
        assertFalse(speaker.say("Slow it down"))
        assertEquals(listOf("Chest up"), shadow.spokenTextList.toList())
        speaker.enabled = true
        assertTrue(speaker.say("Slow it down"))
        assertEquals("Slow it down", shadow.lastSpokenText)
    }

    @Test fun afterShutdownNothingIsSpokenAndNothingThrows() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val (s, shadow) = speech(Locale.ENGLISH)
        val speaker = CueSpeaker(s, true)
        speaker.shutdown()
        assertTrue(shadow.isShutdown)
        assertFalse(s.ready)
        assertFalse(speaker.say("Chest up"))
        // Late calls from a screen that is going away.
        speaker.stop()
        speaker.enabled = false
        s.speakNow("late")
        s.shutdown()
        assertTrue(shadow.spokenTextList.isEmpty())
    }

    // --- Haptics ---------------------------------------------------------------------------------

    private class CountingView(context: Context) : View(context) {
        val fired = ArrayList<Int>()
        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            fired += feedbackConstant
            return true
        }
    }

    @Test fun hapticsOffNeverVibrates() {
        val v = CountingView(context)
        val h = Haptics(v, HapticsLevel.OFF)
        h.tick(); h.confirm(); h.reject()
        assertTrue(v.fired.isEmpty())
    }

    @Test fun hapticsLightKeepsConfirmAndRejectButNotTicks() {
        val v = CountingView(context)
        val h = Haptics(v, HapticsLevel.LIGHT)
        h.tick(); h.confirm(); h.reject()
        assertEquals(2, v.fired.size)
    }

    @Test fun hapticsFullAddsTicks() {
        val v = CountingView(context)
        val h = Haptics(v, HapticsLevel.FULL)
        h.tick(); h.confirm(); h.reject()
        assertEquals(3, v.fired.size)
    }
}
