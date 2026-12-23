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
        snapshot.update {
            val next = it.copy(
                install = installState(st.installStatus()),
                bytesDownloaded = st.bytesDownloaded().takeIf { b -> b > 0 } ?: it.bytesDownloaded,
                totalBytes = st.totalBytesToDownload().takeIf { b -> b > 0 } ?: it.totalBytes,
                installError = code,
            )
            if (code != InstallErrorCode.NO_ERROR) withError(next, code) else next
        }
    }

    @Volatile private var registered = false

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

    override suspend fun start(type: FlowType, launcher: ActivityResultLauncher<IntentSenderRequest>): Boolean {
        val info = runCatching { withTimeoutOrNull(timeoutMs) { manager.appUpdateInfo.awaitTask() } }.getOrNull() ?: run {
            set(snapshot.value.copy(checkFailed = true))
            return false
        }
        set(snapshotOf(info, snapshot.value))
        // The forced screen asks for IMMEDIATE; when Play allows only a flexible flow now, that still updates
        // (the screen shows the download, then "Restart to finish").
        val t = when {
            type == FlowType.IMMEDIATE && info.isImmediateUpdateAllowed -> AppUpdateType.IMMEDIATE
            info.isFlexibleUpdateAllowed -> AppUpdateType.FLEXIBLE
            info.isImmediateUpdateAllowed -> AppUpdateType.IMMEDIATE
            info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS -> AppUpdateType.IMMEDIATE
            else -> return false
        }
        val options = AppUpdateOptions.newBuilder(t).setAllowAssetPackDeletion(false).build()
        return runCatching { manager.startUpdateFlowForResult(info, launcher, options) }.getOrDefault(false)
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
            2 -> Blocker.NEEDS_STORE // NEED_STORE_TO_PROCEED
            3 -> Blocker.LOW_STORAGE // INSUFFICIENT_STORAGE
            4 -> Blocker.LOW_BATTERY // DEVICE_STATUS
            else -> Blocker.NOT_NOW // CANNOT_DISPLAY, APP_VERSION_FRESH and anything new
        }

        /** What an install error code means for the snapshot: -10 hides everything; others block a forced update. */
        fun withError(s: UpdateSnapshot, code: Int): UpdateSnapshot = when (code) {
            InstallErrorCode.NO_ERROR -> s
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
