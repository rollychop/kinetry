package app.klabs.kinetry.update

import android.content.Context
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.InstallState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where this copy of Kinetry came from, which decides how it is updated. */
enum class Distribution {
    /** Installed by Google Play: Play In-App Updates. */
    PLAY,

    /** A GitHub release APK, sideloaded or anything not installed by Play: a manual check in Settings only. */
    GITHUB,

    /** A debug build: nothing, apart from the developer update simulator. */
    DEBUG,
}

/** Picks the [Distribution] from the installing package (docs/release-checklist.md "In-app updates"). */
object InstallerGate {
    const val PLAY_STORE = "com.android.vending"

    fun of(installer: String?, debug: Boolean): Distribution = when {
        debug -> Distribution.DEBUG
        installer == PLAY_STORE -> Distribution.PLAY
        else -> Distribution.GITHUB
    }

    /** The package that installed this app (null for adb and some file managers). */
    fun installerOf(context: Context): String? = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= 30) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
    }.getOrNull()

    fun of(context: Context, debug: Boolean): Distribution = of(installerOf(context), debug)
}

/** What the updater last learned from Play. */
data class UpdateSnapshot(
    val availability: Availability = Availability.UNKNOWN,
    val install: InstallState = InstallState.NONE,
    val priority: Int = 0,
    val stalenessDays: Int? = null,
    val availableVersionCode: Long? = null,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
    val blockers: Set<Blocker> = emptySet(),
    /** The last check didn't reach Play (offline, timed out, Play didn't answer). */
    val checkFailed: Boolean = false,
    /** Play's last install error code (0 = none). */
    val installError: Int = 0,
    /** Play says this copy wasn't acquired from it (-10): hide everything. */
    val notOwned: Boolean = false,
)

/** The update type a flow is started with. */
enum class FlowType { FLEXIBLE, IMMEDIATE }

/** Talks to the update source. [PlayAppUpdater] for Play installs, [NoOpAppUpdater] everywhere else. */
interface AppUpdater {
    val state: StateFlow<UpdateSnapshot>

    /** Asks for fresh information; returns what it learned (with [UpdateSnapshot.checkFailed] when it couldn't). */
    suspend fun check(): UpdateSnapshot

    /**
     * Starts Play's flow of [type] with fresh information; returns the type Play's screen opened with (the forced
     * screen may get a flexible flow when Play allows only that), or null when no flow started.
     */
    suspend fun start(type: FlowType, launcher: ActivityResultLauncher<IntentSenderRequest>): FlowType?

    /** Installs a finished flexible download (Play restarts the app). */
    suspend fun completeUpdate(): Boolean

    /** Listens for download progress while the app runs. */
    fun register() = Unit

    fun unregister() = Unit
}

/** GitHub and debug builds: never reports an update. */
object NoOpAppUpdater : AppUpdater {
    private val none = MutableStateFlow(UpdateSnapshot(availability = Availability.NOT_AVAILABLE))
    override val state: StateFlow<UpdateSnapshot> = none.asStateFlow()
    override suspend fun check(): UpdateSnapshot = none.value
    override suspend fun start(type: FlowType, launcher: ActivityResultLauncher<IntentSenderRequest>): FlowType? = null
    override suspend fun completeUpdate() = false
}
