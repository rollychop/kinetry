package app.klabs.kinetry.data

import android.content.Context
import app.klabs.kinetry.core.content.ContentOverride
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.data.db.KinetryDatabase
import java.util.Locale

/**
 * Reads the shipped content from assets, with the per-language text in `content/<lang>/` when one
 * ships (Hindi: `content/hi/`). Missing fields and ids fall back to English.
 */
object ContentLoader {
    /** The app's UI language: the per-app language (Android 13+ settings) or the phone's. */
    fun appLocale(context: Context): Locale =
        context.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()

    fun load(context: Context, locale: Locale = appLocale(context)): ContentRepository {
        val assets = context.assets
        fun read(path: String): String = assets.open(path).bufferedReader().use { it.readText() }
        fun readOrNull(path: String): String? = runCatching { read(path) }.getOrNull()
        val lang = locale.language
        val override = if (lang != "en") {
            ContentOverride(readOrNull("content/$lang/exercises.json"), readOrNull("content/$lang/programs.json"))
                .takeIf { it.exercisesJson != null || it.programsJson != null }
        } else null
        return ContentRepository.load(
            ContentSource(read("content/exercises.json"), read("content/programs.json")),
            override,
            onWarning = { android.util.Log.w("Kinetry", "content/$lang: $it") },
        )
    }
}

/** App-wide singletons: content (loaded lazily, per language), settings and the training log. */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    @Volatile private var loaded: Pair<String, ContentRepository>? = null

    /** Content in the app's current language, loaded once per language (reloaded after a language switch). */
    val content: ContentRepository
        get() {
            val lang = ContentLoader.appLocale(app).language
            loaded?.let { (l, repo) -> if (l == lang) return repo }
            return synchronized(this) {
                loaded?.takeIf { it.first == lang }?.second
                    ?: ContentLoader.load(app, ContentLoader.appLocale(app)).also { loaded = lang to it }
            }
        }
    val settings: SettingsStore = SettingsStore(app)
    val db: KinetryDatabase by lazy { KinetryDatabase.build(app) }
    val training: TrainingRepository by lazy { TrainingRepository(db) }

    companion object {
        @Volatile private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { instance ?: AppContainer(context).also { instance = it } }
    }
}
