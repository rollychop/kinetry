package app.klabs.kinetry.camera

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** Voice choice: the most natural installed offline voice for the language, never a network one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoicePickerTest {
    private fun voice(
        name: String,
        locale: Locale,
        quality: Int = Voice.QUALITY_NORMAL,
        latency: Int = Voice.LATENCY_NORMAL,
        network: Boolean = false,
        features: Set<String> = emptySet(),
    ) = Voice(name, locale, quality, latency, network, features)

    private val enIn = Locale("en", "IN")
    private val enUs = Locale("en", "US")
    private val hiIn = Locale("hi", "IN")

    @Test fun picksTheHighestQualityOfflineVoiceForTheRegion() {
        val voices = listOf(
            voice("en-in-normal", enIn),
            voice("en-in-best", enIn, quality = Voice.QUALITY_VERY_HIGH),
            voice("en-us-best", enUs, quality = Voice.QUALITY_VERY_HIGH),
            voice("hi-in-best", hiIn, quality = Voice.QUALITY_VERY_HIGH),
        )
        assertEquals("en-in-best", VoicePicker.pick(voices, Locale.ENGLISH, region = "IN")?.name)
        assertEquals("en-us-best", VoicePicker.pick(voices, enUs, region = "IN")?.name)
        assertEquals("hi-in-best", VoicePicker.pick(voices, hiIn)?.name)
    }

    @Test fun skipsNetworkAndNotInstalledVoices() {
        val voices = listOf(
            voice("net", hiIn, quality = Voice.QUALITY_VERY_HIGH, network = true),
            voice("missing", hiIn, quality = Voice.QUALITY_VERY_HIGH, features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)),
            voice("netsynth", hiIn, quality = Voice.QUALITY_VERY_HIGH, features = setOf(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS)),
            voice("local", hiIn, quality = Voice.QUALITY_LOW),
        )
        assertEquals("local", VoicePicker.pick(voices, hiIn)?.name)
    }

    @Test fun prefersLowerLatencyAtEqualQuality() {
        val voices = listOf(
            voice("slow", enIn, quality = Voice.QUALITY_HIGH, latency = Voice.LATENCY_HIGH),
            voice("fast", enIn, quality = Voice.QUALITY_HIGH, latency = Voice.LATENCY_LOW),
        )
        assertEquals("fast", VoicePicker.pick(voices, enIn)?.name)
    }

    @Test fun fallsBackToOtherRegionsThenNothing() {
        val gb = listOf(voice("en-gb", Locale("en", "GB")), voice("en-au", Locale("en", "AU"), quality = Voice.QUALITY_VERY_HIGH))
        assertEquals("en-gb", VoicePicker.pick(gb, Locale.ENGLISH, region = "IN")?.name)
        assertEquals("en-au", VoicePicker.pick(listOf(gb[1]), Locale.ENGLISH, region = "IN")?.name)
        assertNull(VoicePicker.pick(gb, hiIn))
        assertNull(VoicePicker.pick(null, hiIn))
        assertNull(VoicePicker.pick(listOf(voice("net", hiIn, network = true)), hiIn))
    }
}
