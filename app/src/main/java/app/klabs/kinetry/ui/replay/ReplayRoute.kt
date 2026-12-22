package app.klabs.kinetry.ui.replay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.klabs.kinetry.R
import app.klabs.kinetry.designsystem.R as DsR
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.replay.ReplayReadResult
import app.klabs.kinetry.core.replay.ReplayReader
import app.klabs.kinetry.core.replay.ReplayTimeline
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.ReplayStore
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.ui.camera.CameraChrome
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.rememberCueText
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What opening a replay found. */
sealed interface ReplayLoad {
    data object Loading : ReplayLoad
    data class Ready(val timeline: ReplayTimeline) : ReplayLoad
    data object Missing : ReplayLoad
    data object Newer : ReplayLoad
    data object Unreadable : ReplayLoad
    data object Empty : ReplayLoad

    companion object {
        /** Reads replay [id] from [store] (blocking: call it on an I/O thread). */
        fun read(store: ReplayStore, id: String): ReplayLoad {
            val file = store.open(id) ?: return Missing
            val r = runCatching { file.inputStream().use { ReplayReader.read(it) } }.getOrNull() ?: return Unreadable
            return when (r) {
                is ReplayReadResult.Ok -> if (r.replay.frameCount == 0) Empty else Ready(ReplayTimeline(r.replay).also { it.frame }) // the framing box, worked out here off the main thread
                is ReplayReadResult.NewerFormat -> Newer
                ReplayReadResult.Empty -> Empty
                else -> Unreadable
            }
        }
    }
}

/** Reads one replay off the main thread and deletes it on request (the set stays). */
class ReplayViewModel(
    private val id: String,
    private val store: ReplayStore,
    private val training: TrainingRepository?,
) : ViewModel() {
    private val _load = MutableStateFlow<ReplayLoad>(ReplayLoad.Loading)
    val load: StateFlow<ReplayLoad> = _load.asStateFlow()

    init {
        viewModelScope.launch { _load.value = withContext(Dispatchers.IO) { ReplayLoad.read(store, id) } }
    }

    val files = object : ReplayFileActions {
        override suspend fun writeRaw(out: java.io.OutputStream) = withContext(Dispatchers.IO) {
            store.open(id)?.inputStream()?.use { it.copyTo(out) } ?: error("replay gone")
            out.flush()
        }

        override fun delete() {
            // Outlives the screen: the file and the set's link go together.
            AppScope.launch(Dispatchers.IO) {
                runCatching { store.delete(id) }
                runCatching { training?.clearRecordingIds(listOf(id)) }
            }
        }
    }
}

/** The replay destination: always dark, like the camera coach. */
@Composable
fun ReplayRoute(
    id: String,
    repo: ContentRepository,
    store: ReplayStore,
    training: TrainingRepository,
    mirrorPreference: Boolean,
    onBack: () -> Unit,
) {
    val vm: ReplayViewModel = viewModel(key = "replay-$id", factory = viewModelFactory { initializer { ReplayViewModel(id, store, training) } })
    val load by vm.load.collectAsStateWithLifecycle()
    val reduce = if (Kt.reduceMotion) ReduceMotionChoice.ON else ReduceMotionChoice.OFF
    KinetryTheme(darkTheme = true, reduceMotion = reduce) {
        val toast = rememberToast()
        Box(Modifier.fillMaxSize()) {
            when (val l = load) {
                is ReplayLoad.Ready -> {
                    val exercise = repo.exercise(l.timeline.replay.header.exerciseId)
                    val feeds = remember(l, exercise) { ReplayFeeds(l.timeline, exercise?.camera) }
                    ReplayScreen(feeds, exercise, mirrorPreference, rememberCueText(), onBack, vm.files, toast)
                }
                ReplayLoad.Loading -> Box(Modifier.fillMaxSize().background(CameraChrome.graphite))
                ReplayLoad.Missing -> ReplayMessage(R.string.replay_missing, onBack)
                ReplayLoad.Newer -> ReplayMessage(R.string.replay_newer, onBack)
                ReplayLoad.Empty -> ReplayMessage(R.string.replay_empty, onBack)
                ReplayLoad.Unreadable -> ReplayMessage(R.string.replay_unreadable, onBack)
            }
            KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
        }
    }
}

/** A replay that can't be shown: one line and Back. */
@Composable
fun ReplayMessage(text: Int, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(CameraChrome.graphite).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        KtIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(DsR.string.common_back), onBack, tint = Color.White)
        Text(stringResource(text), style = Kt.type.title, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp))
    }
}
