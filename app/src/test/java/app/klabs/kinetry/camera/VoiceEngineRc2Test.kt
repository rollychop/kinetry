package app.klabs.kinetry.camera

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** rc2 tester: which engine speaks (the user's default, with or without a voice for the language). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceEngineRc2Test {
    private val google = VoicePicker.GOOGLE_ENGINE
    private val samsung = "com.samsung.SMT"
    private val hi = Locale("hi", "IN")

    private fun voice(name: String, locale: Locale, network: Boolean = false, features: Set<String> = emptySet()) =
        Voice(name, locale, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, network, features)

    /** The default engine "has a voice" as AndroidSpeech decides it, from its voice list alone. */
    private fun defaultHasVoice(voices: List<Voice>, locale: Locale) = VoicePicker.pick(voices, locale) != null

    @Test fun aDefaultEngineWithAHindiVoiceSpeaksHindiItself() {
        val voices = listOf(voice("sam-hi", hi), voice("sam-en", Locale.US))
        val has = defaultHasVoice(voices, hi)
        assertTrue(has)
        assertFalse(EngineChoice.tryGoogle(true, samsung, has, listOf(samsung, google)))
    }

    @Test fun aDefaultEngineWithOnlyEnglishTriesGoogleForHindi() {
        val voices = listOf(voice("sam-en-us", Locale.US), voice("sam-en-in", Locale("en", "IN")))
        val has = defaultHasVoice(voices, hi)
        assertFalse(has)
        assertTrue(EngineChoice.tryGoogle(true, samsung, has, listOf(samsung, google)))
        // The same engine is fine for English.
        assertFalse(EngineChoice.tryGoogle(true, samsung, defaultHasVoice(voices, Locale.ENGLISH), listOf(samsung, google)))
    }

    @Test fun aNetworkOrUndownloadedHindiVoiceIsNoVoice() {
        val voices = listOf(
            voice("net", hi, network = true),
            voice("missing", hi, features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)),
        )
        assertNull(VoicePicker.pick(voices, hi))
        assertTrue(EngineChoice.tryGoogle(true, samsung, defaultHasVoice(voices, hi), listOf(samsung, google)))
    }

    @Test fun anUnknownDefaultEngineOrNoEngineList() {
        // The default engine's name couldn't be read: still try Google's when the voice is missing.
        assertTrue(EngineChoice.tryGoogle(true, null, false, listOf(google)))
        // Nothing installed to try.
        assertFalse(EngineChoice.tryGoogle(true, null, false, emptyList()))
        // Default failed to start and Google's isn't there: nothing to try (the screen ticks instead).
        assertFalse(EngineChoice.tryGoogle(false, samsung, false, listOf(samsung)))
        // Google's default failed to start: Google's isn't tried again.
        assertFalse(EngineChoice.tryGoogle(false, google, false, listOf(google)))
    }

    @Test fun aHindiVoiceWithNoRegionStillCounts() {
        assertEquals("hi-bare", VoicePicker.pick(listOf(voice("hi-bare", Locale("hi"))), hi)?.name)
    }

    @Test fun theOrderDoesNotDecideBetweenEqualVoices() {
        val a = voice("a", hi)
        val b = voice("b", hi)
        assertEquals(VoicePicker.pick(listOf(a, b), hi)?.name, VoicePicker.pick(listOf(b, a), hi)?.name)
    }
}
