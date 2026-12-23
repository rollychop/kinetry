package app.klabs.kinetry.update

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import app.klabs.kinetry.core.update.Availability
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.InstallState
import com.google.android.gms.tasks.Task
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallException
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallErrorCode
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.install.model.UpdatePrecondition
import com.google.android.play.core.ktx.clientVersionStalenessDays
import com.google.android.play.core.ktx.isFlexibleUpdateAllowed
import com.google.android.play.core.ktx.isImmediateUpdateAllowed
import com.google.android.play.core.ktx.updatePriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Play In-App Updates (docs/release-checklist.md "In-app updates"). The library talks to the Play Store app over
 * IPC; the Play Store does the network work, so this process opens no connection for it.
 *
 * Each [AppUpdateInfo] can start one flow only, so every [start] fetches a fresh one. A check that Play doesn't
 * answer within [timeoutMs] (some ROMs never call back) counts as offline.
 */
class PlayAppUpdater(
    private val manager: AppUpdateManager,
    private val timeoutMs: Long = 5_000,
) : AppUpdater {
    private val snapshot = MutableStateFlow(UpdateSnapshot())
    override val state: StateFlow<UpdateSnapshot> = snapshot.asStateFlow()

    private val listener = InstallStateUpdatedListener { st ->
        val code = st.installErrorCode()
        val install = installState(st.installStatus())
        // A pending download hasn't started: its bar is at 0 (a retry doesn't show the last attempt's percentage).
        // While it runs, Play's numbers are the truth, 0 included. Other states (installing, failed) often report
        // 0: keep the last numbers then.
        snapshot.update {
            val next = it.copy(
                install = install,
                bytesDownloaded = when (install) {
                    InstallState.PENDING -> 0
                    InstallState.DOWNLOADING -> {
                        // Play (and its fake) can repeat the failed attempt's count until new bytes arrive.
                        val b = st.bytesDownloaded().coerceAtLeast(0)
                        if (staleBytes != null && b == staleBytes) 0 else b.also { staleBytes = null }
                    }
                    else -> st.bytesDownloaded().takeIf { b -> b > 0 } ?: it.bytesDownloaded
                },
                totalBytes = st.totalBytesToDownload().takeIf { b -> b > 0 } ?: it.totalBytes,
                installError = code,
            )
            if (code != InstallErrorCode.NO_ERROR) withError(next, code) else next
        }
    }

    @Volatile private var registered = false

    /** The last attempt's byte count while a retry hasn't moved past it yet (shown as 0). */
    @Volatile private var staleBytes: Long? = null

    override fun register() {
        if (registered) return
        registered = true
        manager.registerListener(listener)
    }

    override fun unregister() {
        if (!registered) return
        registered = false
        manager.unregisterListener(listener)
    }

    override suspend fun check(): UpdateSnapshot {
        val info = try {
            withTimeoutOrNull(timeoutMs) { manager.appUpdateInfo.awaitTask() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return set(withError(snapshot.value.copy(checkFailed = true), (e as? InstallException)?.errorCode ?: InstallErrorCode.ERROR_INTERNAL_ERROR))
        } ?: return set(snapshot.value.copy(checkFailed = true))
        return set(snapshotOf(info, snapshot.value))
    }

    override suspend fun start(type: FlowType, launcher: ActivityResultLauncher<IntentSenderRequest>): FlowType? {
        val info = try {
            withTimeoutOrNull(timeoutMs) { manager.appUpdateInfo.awaitTask() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: run {
            set(snapshot.value.copy(checkFailed = true))
            return null
        }
        val last = snapshot.value
        // A new flexible attempt (from the card, or Try again after a failed or cancelled one) starts its bar at
        // 0, not at the last attempt's percentage, in the same update as the fresh information.
        val retry = type == FlowType.FLEXIBLE && last.install in setOf(InstallState.NONE, InstallState.FAILED, InstallState.CANCELED)
        set(snapshotOf(info, last).let { if (retry) it.copy(bytesDownloaded = 0) else it })
        val inProgress = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
        val t = when {
            // Play's guide: an immediate update left in progress is resumed by starting the immediate flow again.
            type == FlowType.IMMEDIATE && inProgress -> AppUpdateType.IMMEDIATE
            type == FlowType.IMMEDIATE && info.isImmediateUpdateAllowed -> AppUpdateType.IMMEDIATE
            // The forced screen still updates when Play allows only a flexible flow now (the screen shows the
            // download, then "Restart to finish"). The soft card never falls back to an immediate flow.
            info.isFlexibleUpdateAllowed -> AppUpdateType.FLEXIBLE
            else -> return null
        }
        val options = if (inProgress) {
            AppUpdateOptions.defaultOptions(t)
        } else {
            AppUpdateOptions.newBuilder(t).setAllowAssetPackDeletion(false).build()
        }
        val started = try {
            manager.startUpdateFlowForResult(info, launcher, options)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!started) return null
        if (retry) {
            staleBytes = maxOf(last.bytesDownloaded, info.bytesDownloaded()).takeIf { it > 0 }
            snapshot.update { it.copy(bytesDownloaded = 0, installError = 0) }
        }
        return if (t == AppUpdateType.IMMEDIATE) FlowType.IMMEDIATE else FlowType.FLEXIBLE
    }

    override suspend fun completeUpdate(): Boolean = runCatching {
        manager.completeUpdate().awaitTask()
        true
    }.getOrElse { e -> if (e is CancellationException) throw e else false }

    private fun set(s: UpdateSnapshot): UpdateSnapshot {
        snapshot.value = s
        return s
    }

    companion object {
        /** Play's install error -8: an install is already running (not in InstallErrorCode's public constants). */
        const val ERROR_INSTALL_IN_PROGRESS = -8

        /** Play's update availability to the policy's. */
        fun availability(code: Int): Availability = when (code) {
            UpdateAvailability.UPDATE_AVAILABLE -> Availability.AVAILABLE
            UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS -> Availability.IMMEDIATE_IN_PROGRESS
            UpdateAvailability.UPDATE_NOT_AVAILABLE -> Availability.NOT_AVAILABLE
            else -> Availability.UNKNOWN
        }

        fun installState(code: Int): InstallState = when (code) {
            InstallStatus.PENDING -> InstallState.PENDING
            InstallStatus.DOWNLOADING -> InstallState.DOWNLOADING
            InstallStatus.DOWNLOADED -> InstallState.DOWNLOADED
            InstallStatus.INSTALLING -> InstallState.INSTALLING
            InstallStatus.INSTALLED -> InstallState.INSTALLED
            InstallStatus.FAILED -> InstallState.FAILED
            InstallStatus.CANCELED -> InstallState.CANCELED
            else -> InstallState.NONE
        }

        /** Play's failed update preconditions (AppUpdateInfo.getFailedUpdatePreconditions) to blockers. */
        fun preconditionBlocker(code: Int): Blocker = when (code) {
            UpdatePrecondition.NEED_STORE_TO_PROCEED -> Blocker.NEEDS_STORE
            UpdatePrecondition.INSUFFICIENT_STORAGE -> Blocker.LOW_STORAGE
            UpdatePrecondition.DEVICE_STATUS -> Blocker.LOW_BATTERY
            else -> Blocker.NOT_NOW // CANNOT_DISPLAY, APP_VERSION_FRESH and anything new
        }

        /**
         * What an install error code means for the snapshot: -10 hides everything; -8 means an install is already
         * running (not a reason to let the user go); -7 means the download is gone (the controller checks again);
         * others block a forced update.
         */
        fun withError(s: UpdateSnapshot, code: Int): UpdateSnapshot = when (code) {
            InstallErrorCode.NO_ERROR -> s
            ERROR_INSTALL_IN_PROGRESS -> s.copy(install = InstallState.INSTALLING, installError = code)
            InstallErrorCode.ERROR_DOWNLOAD_NOT_PRESENT -> s.copy(install = InstallState.NONE, bytesDownloaded = 0, installError = code)
            InstallErrorCode.ERROR_APP_NOT_OWNED -> s.copy(notOwned = true, availability = Availability.NOT_AVAILABLE, installError = code)
            InstallErrorCode.ERROR_PLAY_STORE_NOT_FOUND, InstallErrorCode.ERROR_API_NOT_AVAILABLE ->
                s.copy(blockers = s.blockers + Blocker.PLAY_UNREACHABLE, installError = code)
            InstallErrorCode.ERROR_INSTALL_NOT_ALLOWED -> s.copy(blockers = s.blockers + Blocker.NOT_NOW, installError = code)
            else -> s.copy(blockers = s.blockers + Blocker.NOT_NOW, installError = code)
        }

        internal fun snapshotOf(info: AppUpdateInfo, last: UpdateSnapshot): UpdateSnapshot {
            val availability = availability(info.updateAvailability())
            val immediate = info.isImmediateUpdateAllowed
            val flexible = info.isFlexibleUpdateAllowed
            val blockers = if (availability == Availability.AVAILABLE && !immediate && !flexible) {
                val failed = runCatching { info.getFailedUpdatePreconditions(AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE)) }
                    .getOrNull().orEmpty()
                failed.map(::preconditionBlocker).toSet().ifEmpty { setOf(Blocker.NOT_NOW) }
            } else emptySet()
            return UpdateSnapshot(
                availability = availability,
                install = installState(info.installStatus()),
                priority = info.updatePriority,
                stalenessDays = info.clientVersionStalenessDays,
                availableVersionCode = info.availableVersionCode().toLong().takeIf { it > 0 },
                bytesDownloaded = info.bytesDownloaded(),
                totalBytes = info.totalBytesToDownload(),
                blockers = blockers,
                checkFailed = false,
                installError = last.installError.takeIf { last.install == InstallState.FAILED } ?: 0,
            )
        }
    }
}

/**
 * Waits for a Play task. A task that is already complete returns at once (no main-thread hop, so tests and the
 * fake manager never wait on a looper); others resume on the thread that completes them.
 */
internal suspend fun <T> Task<T>.awaitTask(): T {
    if (isComplete) {
        exception?.let { throw it }
        if (isCanceled) throw CancellationException("Task cancelled")
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
    return suspendCancellableCoroutine { c ->
        addOnCompleteListener({ it.run() }) { t ->
            val e = t.exception
            when {
                e != null -> c.resumeWithException(e)
                t.isCanceled -> c.cancel()
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    c.resume(t.result as T)
                }
            }
        }
    }
}
