package app.klabs.kinetry.human3d

import android.app.ActivityManager
import android.content.Context
import app.klabs.kinetry.core.human3d.Move3dRef
import app.klabs.kinetry.core.human3d.Moves3d
import app.klabs.kinetry.core.render3d.RenderTier

/** Which exercises show in 3D, and whether this phone can. */
object Human3d {
    /**
     * The exercise's 3D move ([Moves3d.forExercise]: its id first, then the squat family by glyph archetype); null keeps
     * the drawing. Cheap on the main thread; the move itself comes from [Move3dRef.load] off it (a gait move reads its data).
     */
    fun clipFor(exerciseId: String?, archetype: String?): Move3dRef? = Moves3d.forExercise(exerciseId, archetype)

    /** GLES 3.0 or newer (every API 28 phone should have it; without it the drawing stays). */
    fun gles3(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return am.deviceConfigurationInfo.reqGlEsVersion >= 0x30000
    }

    fun tier(context: Context, quality: Quality): RenderTier = when (quality) {
        Quality.HIGH -> RenderTier.HIGH
        Quality.SAVER -> RenderTier.LOW
        Quality.AUTO -> {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
            RenderTier.auto(mem.totalMem, am?.isLowRamDevice ?: true)
        }
    }

    /** Set when the GL side failed once in this process: the drawing shows, with a short note. */
    @Volatile var failedThisSession = false
}

/** What the 3D tile shows. */
sealed interface H3dTile {
    /** No GLES 3, no packs in this build, or the GL side failed: the drawing only. */
    data class Unavailable(val failed: Boolean) : H3dTile
    /**
     * First open, or the chosen body isn't here and nothing is fetching it: body pick, size, Wi-Fi only, Get 3D (or
     * Download when [auto] is off; Try again after an [error]) / Not now.
     */
    data class Setup(val body: Body, val bytes: Long?, val wifiOnly: Boolean, val error: H3dError?, val auto: Boolean = true) : H3dTile
    /** Queued; [dataSaver]: Android's Data Saver is why it waits for Wi-Fi (Wi-Fi only is off). */
    data class Waiting(val body: Body, val wifiOnly: Boolean, val wait: H3dWait? = null, val bytes: Long? = null, val dataSaver: Boolean = false) : H3dTile
    data class Downloading(val body: Body, val done: Long, val total: Long) : H3dTile
    data class Ready(val body: Body) : H3dTile
}

/**
 * The tile for the current settings and files (pure, so it is unit-tested). [picked] is the body chosen on the
 * setup card before it is saved; the saved body wins once there is one.
 */
fun tileFor(
    settings: Human3dSettings,
    picked: Body?,
    gles3: Boolean,
    failed: Boolean,
    available: Boolean,
    installed: (Body) -> Boolean,
    bytes: (Body) -> Long?,
    progress: H3dProgress,
    /** The installed files failed to load and were removed (F2): the setup card says so and offers Try again. */
    loadError: H3dError? = null,
    /** Android's Data Saver is on (a wait for Wi-Fi says so when Wi-Fi only is off). */
    dataSaver: Boolean = false,
): H3dTile {
    if (!gles3 || !available || failed) return H3dTile.Unavailable(failed)
    val body = settings.body ?: picked ?: Body.FEMALE
    if (settings.body != null && installed(body)) return H3dTile.Ready(body)
    // a running or queued download names its own body (the other body may be picked in Settings meanwhile)
    val fetching = progress.body ?: body
    return when (progress.state) {
        H3dProgress.State.WAITING -> H3dTile.Waiting(
            fetching, settings.wifiOnly, progress.wait, bytes(fetching),
            dataSaver = dataSaver && !settings.wifiOnly && progress.wait == H3dWait.WIFI,
        )
        H3dProgress.State.RUNNING -> H3dTile.Downloading(fetching, progress.done, progress.total)
        H3dProgress.State.FAILED -> H3dTile.Setup(body, bytes(body), settings.wifiOnly, progress.error, settings.autoDownload)
        else -> H3dTile.Setup(body, bytes(body), settings.wifiOnly, loadError, settings.autoDownload)
    }
}
