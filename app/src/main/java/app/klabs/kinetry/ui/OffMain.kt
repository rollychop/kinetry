package app.klabs.kinetry.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A value worked out from the training log, like `remember(keys) { compute() }` but with the work off
 * the main thread: the first value is computed at once (so the screen never opens empty), and when a key
 * changes the last value stays on screen while the next is computed on [Dispatchers.Default].
 *
 * [inline] computes in composition instead, for small inputs (a short history, tests, previews), where
 * the hop to another thread costs more than the work.
 */
@Composable
fun <T> rememberOffMain(vararg keys: Any?, inline: Boolean = false, compute: () -> T): T {
    val latest = rememberUpdatedState(compute)
    val keyList = keys.toList()
    if (inline) return remember(*keys) { compute() }
    val first = remember { keyList to compute() }
    val state = remember { mutableStateOf(first.second) }
    LaunchedEffect(*keys) {
        if (keyList == first.first && state.value === first.second) return@LaunchedEffect
        state.value = withContext(Dispatchers.Default) { latest.value() }
    }
    return state.value
}

/** Histories up to this many sessions are cheap enough to work out in composition. */
const val INLINE_HISTORY = 60
