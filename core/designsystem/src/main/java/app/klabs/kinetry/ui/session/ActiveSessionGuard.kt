package app.klabs.kinetry.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * True while something the user is in the middle of is on screen or running: the workout player and its rest or
 * hold timers (their notification counts too, see RestNotifier.busy), the camera coach, the diet forms and sheets, an import, export or Delete all, the Health Connect
 * permission flow. While it is true no update surface shows, no forced screen opens and no update restarts the
 * app (docs/release-checklist.md "In-app updates").
 *
 * Built from live state only: each holder adds its [Holder] while its screen is composed (or its work runs) and
 * removes it when it goes, so a crash or a missed clear can't leave it stuck. A workout left unfinished and saved
 * as a draft holds nothing: the app can restart safely and offers to resume it.
 */
object ActiveSessionGuard {
    /** Who holds the guard. One entry per feature, so each one is tested on its own. */
    enum class Holder {
        PLAYER, CAMERA_COACH, DIET_EDIT, DATA_TRANSFER, HEALTH_CONNECT,

        /** The food photo camera (D3); held by its screen once it lands. */
        DIET_CAMERA,
    }

    private val counts = MutableStateFlow<Map<Holder, Int>>(emptyMap())

    /** The holders now on (each with how many of its screens are up). */
    val holders: StateFlow<Map<Holder, Int>> = counts.asStateFlow()

    /** True while any holder is on. */
    val active: Boolean get() = counts.value.isNotEmpty()

    fun acquire(holder: Holder) = counts.update { it + (holder to ((it[holder] ?: 0) + 1)) }

    fun release(holder: Holder) = counts.update { m ->
        val n = (m[holder] ?: 0) - 1
        if (n <= 0) m - holder else m + (holder to n)
    }

    /** Runs [block] holding the guard (an import, export or Delete all). */
    inline fun <T> holding(holder: Holder, block: () -> T): T {
        acquire(holder)
        try {
            return block()
        } finally {
            release(holder)
        }
    }

    /** Tests only. */
    fun resetForTest() {
        counts.value = emptyMap()
    }
}

/** Holds the guard for as long as this is composed and [active] is true. */
@Composable
fun HoldsSession(holder: ActiveSessionGuard.Holder, active: Boolean = true) {
    DisposableEffect(holder, active) {
        if (active) ActiveSessionGuard.acquire(holder)
        onDispose { if (active) ActiveSessionGuard.release(holder) }
    }
}
