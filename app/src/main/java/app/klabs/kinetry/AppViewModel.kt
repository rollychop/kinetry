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

/** App state: content (read once from assets), settings (DataStore) and the Library's query. */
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

    private val _library = MutableStateFlow(LibraryQuery())
    val library: StateFlow<LibraryQuery> = _library.asStateFlow()

    init {
        viewModelScope.launch {
            _content.value = withContext(Dispatchers.Default) { container.content }
        }
    }

    fun setLibrary(q: LibraryQuery) {
        _library.value = q
    }

    fun updateSettings(change: (AppSettings) -> AppSettings) {
        viewModelScope.launch { container.settings.update(change) }
    }
}
