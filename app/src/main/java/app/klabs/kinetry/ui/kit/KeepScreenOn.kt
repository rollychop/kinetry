package app.klabs.kinetry.ui.kit

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap

/**
 * Keeps the screen on while this is in the composition (and [enabled]). Holders are counted per window,
 * so two screens that both want the screen on can hand over in any order: the player opening the camera
 * coach (or coming back from it) leaves the flag on, because Navigation disposes the outgoing screen
 * after the incoming one has taken hold.
 */
@Composable
fun KeepScreenOn(enabled: Boolean = true) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val root = view.rootView
        ScreenOnHolds.acquire(root)
        onDispose { ScreenOnHolds.release(root) }
    }
}

/** The count of screens holding the screen on, per window root view. Main thread only. */
object ScreenOnHolds {
    private val holds = WeakHashMap<View, Int>()

    fun acquire(root: View) {
        val n = (holds[root] ?: 0) + 1
        holds[root] = n
        root.keepScreenOn = true
    }

    fun release(root: View) {
        val n = ((holds[root] ?: 0) - 1).coerceAtLeast(0)
        if (n == 0) holds.remove(root) else holds[root] = n
        root.keepScreenOn = n > 0
    }

    /** How many holders [root] has now (tests). */
    fun count(root: View): Int = holds[root] ?: 0
}
