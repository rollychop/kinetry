package app.klabs.kinetry.update

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.compose.runtime.compositionLocalOf
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.RestNotifier
import app.klabs.kinetry.net.GitHubCheckResult
import app.klabs.kinetry.net.GitHubVersionCheck
import app.klabs.kinetry.net.SafeHttp
import app.klabs.kinetry.ui.session.ActiveSessionGuard
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.time.LocalDate

/**
 * The app's update wiring (docs/release-checklist.md "In-app updates"): Play installs get [PlayAppUpdater],
 * GitHub and debug builds get [NoOpAppUpdater] (debug builds can swap in the simulator, Settings → Developer).
 */
object AppUpdates {
    /** A GitHub build at least this old shows the build-age row in Settings → About (no network involved). */
    const val BUILD_AGE_DAYS = 30

    @Volatile private var controller: UpdateController? = null
    @Volatile private var coldStartChecked = false

    fun get(context: Context): UpdateController = controller ?: synchronized(this) {
        controller ?: create(context.applicationContext).also { controller = it }
    }

    private fun create(app: Context): UpdateController {
        val distribution = InstallerGate.of(app, BuildConfig.DEBUG)
        val updater = if (distribution == Distribution.PLAY) PlayAppUpdater(AppUpdateManagerFactory.create(app)) else NoOpAppUpdater
        return UpdateController(
            scope = AppScope,
            updater = updater,
            store = UpdateStore.get(app),
            distribution = distribution,
            installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
            defaultForceAfterDays = BuildConfig.UPDATE_FORCE_AFTER_DAYS,
            sessionActive = ActiveSessionGuard.holders.map { it.isNotEmpty() },
            restBusy = { RestNotifier.busy(app) },
            awayInAnotherApp = { AwayFromApp.away },
            today = { LocalDate.now().toEpochDay() },
        ).also { c ->
            // Process-scoped: the listener holds no Activity and lives as long as the process, so it is never
            // unregistered (the simulator swaps it through useUpdater).
            updater.register()
            // The silent install of a finished download runs only when the whole app goes to the background
            // (ProcessLifecycleOwner waits ~700 ms, so a rotation isn't one), never on one activity's ON_STOP.
            Handler(Looper.getMainLooper()).post {
                ProcessLifecycleOwner.get().lifecycle.addObserver(
                    LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) c.onBackground() },
                )
            }
        }
    }

    /**
     * The release number of a version code: release-N is built as 1000 + N (app/build.gradle.kts, the release
     * workflow), and its version name ends in .N. Null for codes outside that scheme (local builds).
     */
    fun releaseOf(versionCode: Long): Long? = (versionCode - RELEASE_CODE_OFFSET).takeIf { it > 0 }

    /**
     * The name of release [release] as CI names it (`<versionBase>.N`), with the versionBase of [installedName]
     * (`0.1.12` → `0.1`); null when the installed name has no base (a hand-made build).
     */
    fun nextVersionName(installedName: String, release: Long): String? {
        val base = installedName.substringBefore('-').substringBeforeLast('.', "")
        return if (base.matches(Regex("^[0-9]+\\.[0-9]+$"))) "$base.$release" else null
    }

    const val RELEASE_CODE_OFFSET = 1000L

    /** Android's storage settings (no permission needed): the forced screen's way past "not enough space". */
    fun openStorageSettings(context: Context): Boolean = try {
        context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** The first check of this process (a cold start); later calls do nothing. */
    fun coldStart(c: UpdateController) {
        if (coldStartChecked) return
        coldStartChecked = true
        c.requestCheck(CheckReason.COLD_START)
    }

    /**
     * True on a metered network, so the card suggests Wi-Fi. Only when the app holds ACCESS_NETWORK_STATE (it is
     * there for the food-pack downloads); updates never add a permission, and without it the card says nothing.
     */
    fun metered(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE) != PackageManager.PERMISSION_GRANTED) return false
        return runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }.getOrDefault(false)
    }

    /** Days since this build was made (both days in UTC: BUILD_EPOCH_DAY is the UTC day of the build). */
    fun buildAgeDays(today: Long = LocalDate.now(java.time.ZoneOffset.UTC).toEpochDay()): Int = (today - BuildConfig.BUILD_EPOCH_DAY).coerceAtLeast(0).toInt()

    /** SHA-256 of this app's signing certificate, lower-case hex (compared with version.json's certSha256). */
    fun certSha256(context: Context): String? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signers = info.signingInfo?.apkContentsSigners ?: return null
        val cert = signers.singleOrNull() ?: return null
        MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** The manual GitHub check: one GET, only when the user taps (built here, not before). */
    suspend fun checkGitHub(context: Context): GitHubCheckResult =
        GitHubVersionCheck(SafeHttp(BuildConfig.VERSION_NAME)).check(BuildConfig.VERSION_CODE.toLong(), certSha256(context))

    /**
     * Opens Kinetry's page in the Play Store app only (never another store, never the web): the update fallback
     * when Play says the update must finish in the store. An app intent, not a fetch, so the URL guard isn't involved.
     */
    fun openPlayListing(context: Context): Boolean = try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${context.packageName}"))
                .setPackage(InstallerGate.PLAY_STORE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** Opens a GitHub release page built from the tag (GitHubVersionCheck.releasePage) in the browser. */
    fun openReleasePage(context: Context, url: String): Boolean {
        if (!url.startsWith(GitHubVersionCheck.RELEASES)) return false
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

/** The manual GitHub check's state in Settings → About. */
sealed interface GitHubState {
    data object Idle : GitHubState
    data object Checking : GitHubState
    data object UpToDate : GitHubState
    data object CouldNotCheck : GitHubState
    data class Found(val versionName: String, val releasePage: String, val needsReinstall: Boolean) : GitHubState

    companion object {
        fun of(r: GitHubCheckResult): GitHubState = when (r) {
            is GitHubCheckResult.Newer -> Found(r.versionName, r.releasePage, r.needsReinstall)
            GitHubCheckResult.UpToDate -> UpToDate
            is GitHubCheckResult.CouldNotCheck -> CouldNotCheck
        }
    }
}

/** What the update UI does. The activity supplies the real one; screenshots and tests use [None] or their own. */
interface UpdateActions {
    fun update(forced: Boolean) = Unit
    fun later() = Unit
    fun dismissForToday() = Unit
    fun restart() = Unit
    fun continueForNow() = Unit
    fun openPlay() = Unit
    fun openStorage() = Unit
    fun backup() = Unit
    fun checkNow() = Unit

    /** The user is on Home with nothing in progress: a (throttled) check. */
    fun onHome() = Unit
    fun checkGitHub() = Unit
    fun openRelease(url: String) = Unit
    fun leave() = Unit

    object None : UpdateActions
}

/** Everything the update surfaces read. */
data class UpdateState(
    val ui: UpdateUi,
    val versionName: String,
    val metered: Boolean = false,
    val github: GitHubState = GitHubState.Idle,
    val buildAgeDays: Int = 0,
    val actions: UpdateActions = UpdateActions.None,
    /** "Restart" was tapped while a rest or timer notification is up: the restart rows say to finish it first. */
    val restBlocked: Boolean = false,
)

/**
 * Kinetry has opened another app's screen for the user (a file picker, a share sheet, the Chrome sheet, Play's
 * update screen) and the user hasn't come back yet. MainActivity sets it on every activity start and clears it on
 * resume. While it is set, the app being in the background is not a time for a silent install.
 */
object AwayFromApp {
    @Volatile var away: Boolean = false
        private set

    fun leaving() {
        away = true
    }

    fun back() {
        away = false
    }
}

/** Null outside the app (screen tests that don't set it show no update surface). */
val LocalUpdateState = compositionLocalOf<UpdateState?> { null }
