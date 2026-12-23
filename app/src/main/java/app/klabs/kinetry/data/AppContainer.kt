package app.klabs.kinetry.data

import android.content.Context
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentOverride
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.ContentSource
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.data.db.KinetryDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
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

/**
 * Work that must finish even if the screen that started it goes away (an import, Delete all): lives as
 * long as the process.
 */
object AppScope : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** App-wide singletons: content (loaded lazily, per language), settings and the training log. */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    @Volatile private var loaded: Pair<String, ContentRepository>? = null

    /** Content in the app's current language, loaded once per language (reloaded after a language switch). */
    val content: ContentRepository
        get() = content(ContentLoader.appLocale(app))

    /** Content for [locale]'s language: the cached copy when it's the same language, else a fresh load. */
    fun content(locale: Locale): ContentRepository {
        val lang = locale.language
        loaded?.let { (l, repo) -> if (l == lang) return repo }
        return synchronized(this) {
            loaded?.takeIf { it.first == lang }?.second
                ?: ContentLoader.load(app, locale).also { loaded = lang to it }
        }
    }
    val settings: SettingsStore = SettingsStore(app)

    /** The cue scheduler with its sounds, voice and haptics (one for the app, so cues never overlap). */
    val cues: app.klabs.kinetry.audio.CueEngine by lazy { app.klabs.kinetry.audio.CueEngine(app) }
    val db: KinetryDatabase by lazy { KinetryDatabase.build(app) }


    /**
     * Motion replays, in `no_backup/recordings/`: Android leaves no_backup/ out of Auto Backup and device
     * transfer, so replays stay on this phone.
     */
    val replays: ReplayStore by lazy { ReplayStore(File(app.noBackupFilesDir, ReplayStore.DIR)) }

    /** The log; the workout in progress is kept in no_backup/, out of cloud backup and device transfer. */
    val training: TrainingRepository by lazy {
        TrainingRepository(
            db,
            drafts = FileDraftStore(File(app.noBackupFilesDir, DRAFT_FILE), legacy = RoomDraftStore(db)),
            dayName = { i -> app.getString(R.string.plan_day_label, CustomPlans.dayLetter(i)) },
            replays = replays,
        )
    }

    companion object {
        const val DRAFT_FILE = "session_draft.json"

        @Volatile private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { instance ?: AppContainer(context).also { instance = it } }
    }
}
