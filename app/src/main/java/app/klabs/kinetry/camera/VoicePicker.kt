package app.klabs.kinetry.camera

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Picks the most natural installed offline voice for a language. Never a voice that needs the network
 * (the app's network is download-only, for food data) or whose data isn't downloaded. Locales are tried in order: the user's own
 * region first (hi-IN for Hindi; en-IN, en-US, en-GB for English), then any region of the language.
 * Within a locale the highest quality wins, then the lowest latency.
 */
object VoicePicker {
    /** Google's speech engine: used only when the default engine has no voice for the language ([EngineChoice]). */
    const val GOOGLE_ENGINE = "com.google.android.tts"

    fun pick(voices: Collection<Voice>?, language: Locale, region: String = Locale.getDefault().country): Voice? {
        val lang = language.language
        val order = preferredRegions(lang, language.country.ifEmpty { region })
        return voices.orEmpty()
            .filter { it.locale?.language == lang && usable(it) }
            .minWithOrNull(
                compareBy<Voice>(
                    { order.indexOf(it.locale.country.uppercase(Locale.ROOT)).let { i -> if (i < 0) order.size else i } },
                    { -it.quality },
                    { it.latency },
                    { it.name },
                ),
            )
    }

    /** Offline and fully installed. */
    fun usable(v: Voice): Boolean =
        !v.isNetworkConnectionRequired &&
            v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true &&
            v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS) != true

    private fun preferredRegions(lang: String, region: String): List<String> {
        val defaults = when (lang) {
            "hi" -> listOf("IN")
            "en" -> listOf("IN", "US", "GB")
            else -> emptyList()
        }
        return (listOfNotNull(region.uppercase(Locale.ROOT).takeIf { it.isNotEmpty() }) + defaults).distinct()
    }
}
