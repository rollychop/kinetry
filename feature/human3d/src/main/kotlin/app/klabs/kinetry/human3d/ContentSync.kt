package app.klabs.kinetry.human3d

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.klabs.kinetry.core.packs.ContentEnvelope
import app.klabs.kinetry.core.packs.ContentIndexStore
import app.klabs.kinetry.core.packs.ContentSyncState
import app.klabs.kinetry.core.packs.ContentUrls
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.PackDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Automatic 3D downloads (P1, reviews/3d-packs-plan.md §6): on app open, at most once a day, fetch the one signed
 * index ("the hash file"), download only the files whose SHA-256 changed, and commit the index only once they are
 * all installed, so a failed or refused download keeps the old file in use. Then queue whatever the automatic set
 * still lacks ([Human3dPacks.ensureAuto]) and delete files no longer needed ([Human3dPacks.gc]).
 *
 * - Automatic downloads off: no automatic connection at all (taps still work).
 * - No trusted key in this build ([ContentIndexStore.canUpdate] false): the index is never fetched (nothing
 *   downloaded could be trusted); the bundled pins still drive the automatic set.
 * - Wi-Fi only or Data Saver on: everything automatic waits for Wi-Fi.
 * - Every URL is built by the app ([ContentUrls]); GET only, GitHub hosts only, nothing is uploaded.
 */
object ContentSync {
    const val WORK = "content-sync"
    const val KEY_MANUAL = "manual"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The app came to the foreground (KinetryApplication, ProcessLifecycleOwner ON_START). */
    fun onAppOpen(context: Context) {
        val app = context.applicationContext
        scope.launch { runCatching { open(app, manual = false) } }
    }

    /** How long Check now shows "Checking…" before it says the check waits for a connection. */
    internal const val CHECK_WAIT_MS = 30_000L

    /**
     * Settings → 3D view → Check now: skips the daily wait (not twice in 30 s) and retries after a failed check; also
     * queues the automatic set as a tap would (a body cancelled on the card is fetched again). Returns once the check
     * ended, or [CheckResult.WAITING] when it still waits for a network after [CHECK_WAIT_MS].
     */
    suspend fun checkNowAndWait(context: Context): CheckResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val id = runCatching { open(app, manual = true) }.getOrNull() ?: return@withContext CheckResult.NOT_RUN
        var timedOut = true
        val info = withTimeoutOrNull(CHECK_WAIT_MS) {
            WorkManager.getInstance(app).getWorkInfoByIdFlow(id).first { it == null || it.state.isFinished }.also { timedOut = false }
        }
        if (timedOut) return@withContext CheckResult.WAITING
        when (info?.state) {
            WorkInfo.State.SUCCEEDED -> CheckResult.OK
            WorkInfo.State.FAILED -> CheckResult.FAILED
            else -> CheckResult.NOT_RUN
        }
    }

    /** The automatic set, gc, then the index check if due; returns the check's work id when one was queued. */
    private suspend fun open(app: Context, manual: Boolean): UUID? {
        val s = firstBody(Human3dSettingsStore.get(app))
        val packs = Human3dPacks.get(app)
        val store = ContentIndexes.get(app)
        val state = Human3dPacks.syncState(app)
        packs.ensureAuto(s, manual)
        packs.gc(s)
        if (!shouldCheck(s, store.canUpdate, state, System.currentTimeMillis(), manual)) return null
        val request = OneTimeWorkRequestBuilder<ContentSyncWorker>()
            .setInputData(workDataOf(KEY_MANUAL to manual))
            .setConstraints(Human3dPacks.constraints(s.wifiOnly, Human3dPacks.dataSaver(app), mobileDataOnce = false, auto = !manual))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, if (manual) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    /**
     * D2 (Rohit, Dec 31: "Download by itself"): on a new install, with automatic downloads on, the body the app
     * preselects ([Body.DEFAULT]) is chosen on the first app open, so it downloads under the automatic rules (Wi-Fi only,
     * Data Saver, battery, Cancel) with no tap; the user can change it on the 3D card or in Settings. Never after a
     * body was chosen once ([Human3dSettings.bodyChosenOnce]: a Delete in Settings waits for the next 3D open).
     * Returns the settings to use.
     */
    internal suspend fun firstBody(store: H3dSettingsSource): Human3dSettings {
        val s = store.settings.first()
        if (!needsFirstBody(s)) return s
        store.update { if (needsFirstBody(it)) it.copy(body = Body.DEFAULT) else it }
        return store.settings.first()
    }

    /** No body chosen ever, and automatic downloads on: [firstBody] picks the preselected one. */
    fun needsFirstBody(s: Human3dSettings): Boolean = s.body == null && !s.bodyChosenOnce && s.autoDownload

    /** The index may be fetched now: automatic downloads on (or a Check now tap), a trusted key, and the throttle. */
    fun shouldCheck(s: Human3dSettings, canUpdate: Boolean, state: ContentSyncState, now: Long, manual: Boolean): Boolean {
        if (!canUpdate) return false
        if (manual) return state.manualAllowed(now)
        return s.autoDownload && state.due(now)
    }

    /** The index this build fetches: index-beta.json on a debuggable build, index.json on a release build. */
    fun indexUrl(context: Context): String =
        ContentUrls.index(if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) "beta" else "stable")

    /** What one check did. */
    sealed interface Outcome {
        /** The index was the one in use, or older (nothing to do). */
        data object Same : Outcome
        /** A newer index is in use; [files] files were downloaded for it. */
        data class Updated(val seq: Long, val files: Int) : Outcome
        /** Nothing changed on the phone; the next check backs off. */
        data class Failed(val reason: String) : Outcome
    }

    /**
     * One check: fetch [url], peek it, download the changed files of what this phone has (the light and every pack
     * with some version installed; packs not yet here come from [Human3dPacks.ensureAuto] afterwards), each within the
     * daily budget unless [manual], then commit and read the pins again. Any failure leaves the index and the files in
     * use as they were. Records the outcome in [state].
     */
    suspend fun check(
        url: String,
        fetcher: Fetcher,
        store: ContentIndexStore,
        packs: Human3dPacks,
        state: ContentSyncState,
        manual: Boolean,
        now: () -> Long = System::currentTimeMillis,
    ): Outcome {
        state.started(now())
        // C-S3: a Delete from here on wins; checked again under the install lock before any file goes in
        val removalsAtStart = packs.removals()
        val outcome = try {
            val envelope = fetchCapped(fetcher, url)
            when (val p = store.peek(envelope)) {
                is ContentIndexStore.Peek.Same -> Outcome.Same
                is ContentIndexStore.Peek.Refused ->
                    // an older or equal seq is a replay or a lagging CDN: nothing wrong on our side
                    if (p.reason.startsWith("seq")) Outcome.Same else Outcome.Failed("refused: ${p.reason}")
                is ContentIndexStore.Peek.Newer -> {
                    val m = p.pins.human3d
                    val mm = p.pins.muscles
                    val mv = p.pins.moves
                    // what this phone has, at the new pins: the light and every pack with some version here; and (P2,
                    // R-B1) every move and prop file of a body that is here, new ones too, so a newer index that lists
                    // one more move commits only once it is in (they are tiny) and no exercise leaves 3D
                    val changed = LinkedHashMap<String, app.klabs.kinetry.net.PackEntry>()
                    fun want(e: app.klabs.kinetry.net.PackEntry?, always: Boolean = false) {
                        e ?: return
                        if ((always || packs.hasAnyVersion(e)) && packs.installedFile(e, fresh = true) == null) changed.putIfAbsent(e.id, e)
                    }
                    want(packs.probeEntry(m))
                    for (b in Body.entries) {
                        val be = packs.bodyEntry(b, m)
                        val bodyHere = be != null && packs.hasAnyVersion(be)
                        for (e in packs.moveEntries(b, mv, m)) want(e, always = bodyHere)
                        want(be)
                        want(packs.musclesEntry(b, mm, m))
                    }
                    val downloader = PackDownloader(fetcher, packs.dir, packs.tmpDir, Human3dPacks.guardState, installed = packs.installedPacks)
                    var files = 0
                    // one lock from the first download to the commit: gc (which keeps only the pins in use) never
                    // sees a file installed for pins that aren't committed yet
                    packs.installLock.withLock {
                        if (packs.removals() != removalsAtStart) return finish(state, now, Outcome.Failed("removed"))
                        for (e in changed.values) {
                            if (packs.removals() != removalsAtStart) return finish(state, now, Outcome.Failed("removed"))
                            if (!manual && e.size > state.budgetLeft(now())) return finish(state, now, Outcome.Failed("budget"))
                            if (!manual) state.spend(e.size, now())
                            downloader.install(e, e.version, validate = { packs.validate(e, it, m, mm) })
                            files++
                        }
                        when (val o = store.offer(envelope)) {
                            is ContentIndexStore.Offer.Accepted -> { packs.refreshPins(); Outcome.Updated(o.seq, files) }
                            is ContentIndexStore.Offer.Same -> { packs.refreshPins(); Outcome.Same }
                            is ContentIndexStore.Offer.Refused -> Outcome.Failed("commit: ${o.reason}")
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            packs.invalidate()
            Outcome.Failed("${e.javaClass.simpleName}: ${e.message}")
        }
        return finish(state, now, outcome)
    }

    private fun finish(state: ContentSyncState, now: () -> Long, o: Outcome): Outcome {
        if (o is Outcome.Failed) state.failed(now()) else state.succeeded(now())
        return o
    }

    /** GET [url] (200 only), at most [ContentEnvelope.MAX_ENVELOPE] bytes. */
    internal suspend fun fetchCapped(fetcher: Fetcher, url: String): ByteArray = fetcher.get(url).use { r ->
        if (r.code != 200) throw IOException("HTTP ${r.code}")
        val cap = ContentEnvelope.MAX_ENVELOPE
        if (r.contentLength > cap) throw IOException("index too big")
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = r.body.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > cap) throw IOException("index too big")
        }
        out.toByteArray()
    }
}

/** Runs one [ContentSync.check], then queues the rest of the automatic set and deletes files no longer needed. */
class ContentSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val manual = inputData.getBoolean(ContentSync.KEY_MANUAL, false)
        val s = Human3dSettingsStore.get(app).settings.first()
        if (!s.autoDownload && !manual) return Result.success()
        val store = ContentIndexes.get(app)
        if (!store.canUpdate) return Result.success()
        val packs = Human3dPacks.get(app)
        val o = ContentSync.check(ContentSync.indexUrl(app), Human3dPacks.fetcherFactory(app), store, packs, Human3dPacks.syncState(app), manual)
        runCatching {
            packs.ensureAuto(s, manual)
            packs.gc(s)
        }
        // a failure waits for the next app open (the throttle backs off), not for WorkManager's retries
        return if (o is ContentSync.Outcome.Failed) Result.failure(workDataOf("error" to o.reason)) else Result.success()
    }
}
