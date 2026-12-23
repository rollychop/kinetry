package app.klabs.kinetry.diet.data.pack

import android.content.Context
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackDownloader
import app.klabs.kinetry.net.SafeHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads one pack (docs/diet-plan.md §7 Downloader). Started only from a user's tap on a button that shows
 * the size ([DietPacks.download]); there is no periodic work and nothing runs at app start.
 */
class PackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = PackKind.of(inputData.getString(KEY_ID).orEmpty()) ?: return fail("unknown pack")
        val packs = DietPacks.manager(applicationContext)
        val manifest = packs.manifest ?: return fail("no manifest")
        val entry = packs.entry(kind) ?: return fail("no entry for this app")
        val removalsAtStart = packs.removals(kind)
        val downloader = PackDownloader(
            DietPacks.fetcher(applicationContext), packs.packsDir, packs.tmpDir, DietPacks.guardState, installed = packs.installed,
        )
        var lastReport = 0L
        return try {
            packs.installLock(kind).withLock {
                // A Remove since this work started wins: don't download or install anything.
                if (packs.removals(kind) != removalsAtStart) return@withLock fail("removed")
                packs.cleanStaleTemp()
                downloader.install(
                    entry,
                    manifest.dataVersion,
                    // A Remove tapped during the install waits for the install lock and then deletes the result.
                    validate = { packs.validate(kind, it) },
                    onProgress = { done, total ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReport > 250 || done == total) {
                            lastReport = now
                            setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                        }
                    },
                    onInstalled = { packs.close(kind) },
                )
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: app.klabs.kinetry.net.AllowedHosts.Refused) {
            // A host or redirect off the allow-list (for example GitHub moved its storage host): fail closed.
            Result.failure(workDataOf(KEY_ERROR to "host: ${e.message}"))
        } catch (e: PackDownloader.Refused) {
            Result.failure(workDataOf(KEY_ERROR to "refused: ${e.message}"))
        } catch (e: PackDownloader.BadFile) {
            // A bad file is deleted. On a first attempt, one more try from scratch; after network retries it
            // fails at once (runAttemptCount counts every attempt), and the data card shows "paused".
            if (runAttemptCount < 1) Result.retry() else Result.failure(workDataOf(KEY_ERROR to "bad: ${e.message}"))
        } catch (e: IOException) {
            // Network trouble: the .part file stays and the next attempt resumes with Range, up to
            // MAX_ATTEMPTS; then the download pauses (failure) and its partial file is deleted, so a new tap
            // starts from zero (this also ends a server that keeps answering a resume the wrong way).
            if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                packs.deleteTemp(kind)
                Result.failure(workDataOf(KEY_ERROR to "paused: ${e.message}"))
            }
        }
    }

    private fun fail(why: String) = Result.failure(workDataOf(KEY_ERROR to why))

    companion object {
        const val KEY_ID = "id"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"

        /** Network attempts before a download pauses (WorkManager's backoff: 30 s doubling, so about 4 hours). */
        const val MAX_ATTEMPTS = 10
    }
}

/** A pack download's state, for the data card and Settings → Downloads (D2). */
data class PackProgress(val state: State, val done: Long = 0, val total: Long = 0) {
    enum class State { IDLE, WAITING, RUNNING, DONE, FAILED }
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Entry points for pack downloads. Nothing here touches the network until [download] is called. */
object DietPacks {
    @Volatile private var packs: PackManager? = null

    /** The URL guard's state; the downloader refuses unless it is INSTALLED. Tests replace it. */
    @Volatile var guardState: () -> NetGuard.State = { NetGuard.state }

    /** The download client; tests replace it with a fake. */
    @Volatile var fetcherFactory: (Context) -> Fetcher = { ctx -> SafeHttp(appVersion(ctx)) }

    fun manager(context: Context): PackManager =
        packs ?: synchronized(this) { packs ?: PackManager(context.applicationContext).also { packs = it } }

    /** Tests: use [manager] instead of the default one. */
    fun setManagerForTest(manager: PackManager?) { packs = manager }

    internal fun fetcher(context: Context): Fetcher = fetcherFactory(context)

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    private fun workName(kind: PackKind) = "diet-pack-${kind.id}"

    /**
     * Starts [kind]'s download. Wi-Fi only (the default setting) waits for an unmetered network;
     * [mobileDataOnce] ("Use mobile data this time") allows any network for this one request without changing
     * the setting.
     */
    fun download(context: Context, kind: PackKind, wifiOnly: Boolean, mobileDataOnce: Boolean = false) {
        val network = if (wifiOnly && !mobileDataOnce) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<PackWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(PackWorker.KEY_ID to kind.id))
            .build()
        val policy = if (mobileDataOnce) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(workName(kind), policy, request)
    }

    /** Cancel: stops the worker (its blocked read is closed at once); the partial file stays for a later resume. */
    fun cancel(context: Context, kind: PackKind) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(kind))
    }

    fun progress(context: Context, kind: PackKind): Flow<PackProgress> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(workName(kind)).map { infos ->
            val info = infos.lastOrNull() ?: return@map PackProgress(PackProgress.State.IDLE)
            val done = info.progress.getLong(PackWorker.KEY_DONE, 0)
            val total = info.progress.getLong(PackWorker.KEY_TOTAL, 0)
            when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> PackProgress(PackProgress.State.WAITING, done, total)
                WorkInfo.State.RUNNING -> PackProgress(PackProgress.State.RUNNING, done, total)
                WorkInfo.State.SUCCEEDED -> PackProgress(PackProgress.State.DONE, total, total)
                WorkInfo.State.FAILED -> PackProgress(PackProgress.State.FAILED)
                WorkInfo.State.CANCELLED -> PackProgress(PackProgress.State.IDLE)
            }
        }

    /**
     * Settings → Downloads → Remove: cancels the download, then waits for a running worker to let go of the
     * pack (see [PackManager.remove]) and deletes the file and its temporary files.
     */
    suspend fun remove(context: Context, kind: PackKind) {
        cancel(context, kind)
        manager(context).remove(kind)
    }
}
