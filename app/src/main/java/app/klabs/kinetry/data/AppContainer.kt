package app.klabs.kinetry.data

import android.content.Context
import app.klabs.kinetry.core.content.ContentOverride
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.data.db.KinetryDatabase
import java.util.Locale

/** Reads the shipped content once from assets (and a per-language override when one ships). */
object ContentLoader {
    fun load(context: Context, locale: Locale = Locale.getDefault()): ContentRepository {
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
        )
    }
}

/** App-wide singletons: content (loaded lazily, once), settings and the training log. */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val content: ContentRepository by lazy { ContentLoader.load(app) }
    val settings: SettingsStore = SettingsStore(app)
    val db: KinetryDatabase by lazy { KinetryDatabase.build(app) }
    val training: TrainingRepository by lazy { TrainingRepository(db) }

    companion object {
        @Volatile private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { instance ?: AppContainer(context).also { instance = it } }
    }
}
