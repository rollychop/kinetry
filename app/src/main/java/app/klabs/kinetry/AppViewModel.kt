package app.klabs.kinetry

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.data.AppContainer
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.LibraryQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * App state: content (read from assets in the UI's language, again whenever that language changes),
 * settings (DataStore) and the Library's query.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = AppContainer.get(app)

    private val _content = MutableStateFlow<ContentRepository?>(null)
    val content: StateFlow<ContentRepository?> = _content.asStateFlow()

    /** Null until DataStore has been read, so first run never flashes. */
    val settings: StateFlow<AppSettings?> = container.settings.settings
        .map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The training log (Room), opened on first use. */
    val training get() = container.training
    val replays get() = container.replays

    private val _library = MutableStateFlow(LibraryQuery())
    val library: StateFlow<LibraryQuery> = _library.asStateFlow()

    /** The language [content] was last asked for; this ViewModel outlives the activity a language switch recreates. */
    private var language: String? = null

    /**
     * Loads the content for [locale] unless it is already loaded (call with the composition's locale, so a
     * per-app language switch brings Hindi or English names, cues and plans without a restart).
     */
    fun useLocale(locale: Locale) {
        if (locale.language == language) return
        language = locale.language
        viewModelScope.launch {
            val repo = withContext(Dispatchers.Default) { container.content(locale) }
            if (language == locale.language) _content.value = repo
        }
    }

    fun setLibrary(q: LibraryQuery) {
        _library.value = q
    }

    fun updateSettings(change: (AppSettings) -> AppSettings) {
        viewModelScope.launch { container.settings.update(change) }
    }

    /** Changes the settings and returns once written; for work in [app.klabs.kinetry.data.AppScope] (N9). */
    suspend fun updateSettingsNow(change: (AppSettings) -> AppSettings) = container.settings.update(change)
}
