package app.klabs.kinetry.diet.vision

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import app.klabs.kinetry.core.diet.VisionIndex
import app.klabs.kinetry.core.diet.VisionScoring
import app.klabs.kinetry.diet.DietContainer
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.pack.PackProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Settings → Photo suggestions: what is on the phone and the download's state. Reading it makes no request. */
data class PhotoModelUi(
    val available: Boolean = false,
    val downloadBytes: Long? = null,
    val installed: Boolean = false,
    val installedBytes: Long? = null,
    val version: Int? = null,
    val progress: PackProgress = PackProgress(PackProgress.State.IDLE),
    val metered: Boolean = false,
)

/** One suggestion: the food as the diary knows it and how close the guess is, in words (never a number). */
data class PhotoSuggestion(val choice: FoodChoice, val match: VisionScoring.Match)

/** The photo screen's state besides the camera. */
data class PhotoShot(
    val phase: Phase = Phase.OPENING,
    val suggestions: List<PhotoSuggestion> = emptyList(),
    val notFood: Boolean = false,
) {
    enum class Phase {
        /** The model is being opened. */
        OPENING,
        /** Ready for a photo. */
        READY,
        /** A photo is being looked at (the photo itself is already gone after this). */
        LOOKING,
        /** Suggestions (or the non-food line) are up. */
        RESULT,
        /** The model or the food data isn't on the phone. */
        NO_MODEL,
        /** The model is there but couldn't be opened or run. */
        FAILED,
    }
}

/**
 * Photo suggestions (Beta, docs/diet-plan.md §2.7, §9). Holds no photo: [captured] takes the camera's bitmap,
 * which [PhotoPipeline] recycles as soon as it is embedded, and keeps only the suggestions. Logging is never done
 * here: the user picks a suggestion and confirms the portion on the serving sheet, which logs on Add.
 * The model is opened by [prepare] (the photo screen) and closed when this view model is cleared.
 */
class PhotoViewModel(
    private val source: PhotoModelSource,
    /** The diary's foods for refs (`base:kin:…`); the repository's batch lookup. */
    private val choices: suspend (List<String>) -> Map<String, FoodChoice>,
    private val metered: () -> Boolean = { false },
    private val work: CoroutineDispatcher = Dispatchers.Default,
    /** Reads of installed.json and the bundled manifest (small files, still kept off Main). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _model = MutableStateFlow(PhotoModelUi())
    val model: StateFlow<PhotoModelUi> = _model.asStateFlow()

    private val _shot = MutableStateFlow(PhotoShot())
    val shot: StateFlow<PhotoShot> = _shot.asStateFlow()

    private val lock = Any()
    private var embedder: FoodEmbedder? = null
    private var busy = false
    private var cleared = false
    private var index: VisionIndex? = null
    private var foods: Map<String, FoodChoice> = emptyMap()
    private var prepared = false
    /** An open (first or Try again) is running; a second Try again in the same frame must not start another. */
    private var opening = false

    init {
        viewModelScope.launch {
            source.progress().collect { p ->
                _model.value = withContext(io) { readModel(p) }
            }
        }
    }

    private fun readModel(progress: PackProgress) = PhotoModelUi(
        available = source.available(),
        downloadBytes = source.downloadBytes(),
        installed = source.installed(),
        installedBytes = source.installedBytes(),
        version = source.installedVersion(),
        progress = progress,
        metered = runCatching { metered() }.getOrDefault(false),
    )

    /** Only from a tap on a button that shows the size. */
    fun download(wifiOnly: Boolean, mobileDataOnce: Boolean = false) {
        source.download(wifiOnly, mobileDataOnce)
    }

    fun cancelDownload() {
        source.cancel()
    }

    fun remove(done: () -> Unit = {}) {
        viewModelScope.launch {
            source.remove()
            _model.value = withContext(io) { readModel(PackProgress(PackProgress.State.IDLE)) }
            done()
        }
    }

    /** The photo screen opened: load the index and the foods it names, and open the model. */
    fun prepare() {
        if (prepared) return
        prepared = true
        synchronized(lock) { opening = true }
        viewModelScope.launch {
            try {
                val idx = source.index()
                if (idx == null) {
                    _shot.value = PhotoShot(PhotoShot.Phase.NO_MODEL)
                    return@launch
                }
                val found = runCatching { choices(idx.ids.map { REF + it }) }.getOrDefault(emptyMap())
                if (found.isEmpty()) {
                    _shot.value = PhotoShot(PhotoShot.Phase.NO_MODEL)
                    return@launch
                }
                ensureActive() // the screen already left: don't open the model at all
                // Opened and handed over (or closed) in one non-cancellable step: leaving the screen while a 0.5–2 s
                // open runs must not drop the native model on the floor (withContext would throw on return and lose it).
                val opened = withContext(NonCancellable + io) {
                    val e = try { source.openEmbedder() } catch (t: Throwable) { null }
                    val keep = synchronized(lock) {
                        // embedder == null: never overwrite (and leak) a model another open already handed over.
                        if (cleared || e == null || embedder != null) {
                            false
                        } else {
                            embedder = e; index = idx; foods = found; true
                        }
                    }
                    if (!keep) e?.let { runCatching { it.close() } }
                    e != null
                }
                _shot.value = PhotoShot(if (opened) PhotoShot.Phase.READY else PhotoShot.Phase.FAILED)
            } finally {
                synchronized(lock) { opening = false }
            }
        }
    }

    /** After a failure: open the model again (Try again on the failed screen). */
    fun retry() {
        val reopen = synchronized(lock) {
            if (cleared || busy || opening || embedder != null) false else { prepared = false; true }
        }
        if (reopen) {
            _shot.value = PhotoShot(PhotoShot.Phase.OPENING)
            prepare()
        } else {
            _shot.update { if (it.phase == PhotoShot.Phase.FAILED) PhotoShot(PhotoShot.Phase.READY) else it }
        }
    }

    /**
     * A photo was taken. [photo] is recycled here in every case (looked at, refused because a look is already
     * running, or the screen closed meanwhile); only the suggestions are kept.
     */
    @OptIn(DelicateCoroutinesApi::class)
    fun captured(photo: Bitmap, rotationDegrees: Int) {
        val e: FoodEmbedder
        val idx: VisionIndex
        synchronized(lock) {
            val em = embedder
            val ix = index
            if (cleared || busy || em == null || ix == null) {
                photo.recycle()
                return
            }
            busy = true
            e = em
            idx = ix
        }
        _shot.update { it.copy(phase = PhotoShot.Phase.LOOKING, suggestions = emptyList(), notFood = false) }
        val known = foods
        // ATOMIC: the body runs even when the screen closed between the tap and here (the scope is cancelled
        // before onCleared), so the finally below always frees the photo, the busy flag and, if needed, the model.
        viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            val taken = AtomicBoolean(false)
            try {
                val result = withContext(work) {
                    taken.set(true)
                    try {
                        val emb = PhotoPipeline.embed(photo, rotationDegrees, e)
                        VisionScoring.score(emb, idx) { (REF + it) in known }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        // A model that fails or runs out of memory, or a model and index out of step: FAILED.
                        null
                    }
                }
                _shot.value = when (result) {
                    null -> PhotoShot(PhotoShot.Phase.FAILED)
                    else -> PhotoShot(
                        PhotoShot.Phase.RESULT,
                        result.suggestions.mapNotNull { s -> known[REF + s.id]?.let { PhotoSuggestion(it, s.match) } },
                        result.notFood,
                    )
                }
            } finally {
                if (!taken.get()) photo.recycle()
                synchronized(lock) {
                    busy = false
                    // The screen closed while this ran: close the model now that it is free.
                    if (cleared) { embedder?.close(); embedder = null }
                }
            }
        }
    }

    /** Back to the camera for another photo. */
    fun retake() {
        _shot.update { if (it.phase == PhotoShot.Phase.RESULT) PhotoShot(PhotoShot.Phase.READY) else it }
    }

    override fun onCleared() {
        synchronized(lock) {
            cleared = true
            if (!busy) { embedder?.close(); embedder = null }
        }
    }

    /** Test hook: whether the model is open now. */
    internal fun embedderOpen(): Boolean = synchronized(lock) { embedder != null }

    companion object {
        const val REF = "base:"

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = context.applicationContext
                val repo = DietContainer.get(app).repo
                return PhotoViewModel(
                    VisionPacks.get(app),
                    choices = { refs -> repo.choices(refs) },
                    metered = {
                        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
                    },
                ) as T
            }
        }
    }
}
