package app.klabs.kinetry.diet.vision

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
import app.klabs.kinetry.core.diet.VisionIndex
import app.klabs.kinetry.diet.data.pack.DietPacks
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.net.AllowedHosts
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.PackDownloader
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * What Photo suggestions (Beta) needs from its downloaded files; the screens and view models see only this, so
 * tests use a fake. Nothing here touches the network except [download], which is called only from a tap on a
 * button that shows the size.
 */
interface PhotoModelSource {
    /** A model is pinned in this build (a vision release was published before it was made). */
    fun available(): Boolean
    /** Bytes [download] fetches (model and index together), or null when [available] is false. */
    fun downloadBytes(): Long?
    fun installed(): Boolean
    fun installedBytes(): Long?
    fun installedVersion(): Int?
    fun progress(): Flow<PackProgress>
    fun download(wifiOnly: Boolean, mobileDataOnce: Boolean)
    fun cancel()
    /** Deletes the model and index (and any part-downloaded file). */
    suspend fun remove()
    /** The installed index, or null when the files aren't there or don't belong together. */
    suspend fun index(): VisionIndex?
    /** Opens the installed model; the caller closes it. Throws when it isn't installed or can't be loaded. */
    suspend fun openEmbedder(): FoodEmbedder
}

/** The two files of a vision release, by their manifest ids. */
enum class VisionFile(val id: String) { MODEL("food-vision"), INDEX("food-vision-index") }

/**
 * The model files in `noBackupFilesDir/diet/vision` (never backed up), installed by [PackDownloader] with the same
 * checks as the food packs: the bundled manifest checked against [VisionPins], every file against its pinned
 * SHA-256 (downloaded and unpacked), Range resume, size caps, atomic rename. Installed means both files are there,
 * with the manifest's unpacked SHA-256 (whatever their version number), and the index names the installed model's
 * SHA-256. So a new index alone downloads only the index.
 */
class VisionPacks(
    private val context: Context,
    private val manifestSource: () -> DataManifest? = { bundledManifest(context) },
    private val embedderFactory: (Context, File) -> FoodEmbedder = { ctx, f -> MediaPipeFoodEmbedder(ctx, f) },
) : PhotoModelSource {
    private val app = context.applicationContext
    val dir = File(app.noBackupFilesDir, "diet/vision")
    val tmpDir = File(app.noBackupFilesDir, "diet/vision-tmp")
    val installedPacks = InstalledPacks(dir)
    internal val installLock = Mutex()
    private val removals = AtomicInteger()

    val manifest: DataManifest? by lazy { manifestSource() }

    fun entry(f: VisionFile): PackEntry? = manifest?.entryFor(f.id, null, COMPAT)

    override fun available(): Boolean = entry(VisionFile.MODEL) != null && entry(VisionFile.INDEX) != null

    override fun downloadBytes(): Long? {
        val m = entry(VisionFile.MODEL) ?: return null
        val i = entry(VisionFile.INDEX) ?: return null
        return m.size + i.size
    }

    private fun installedFile(f: VisionFile): File? {
        val want = entry(f) ?: return null
        val e = installedPacks.entry(f.id) ?: return null
        // By content, not version: a release that changes only the dish index keeps the model's entry, and even a
        // renumbered file with the same bytes is not fetched again (docs/diet-plan.md §11 D4 acceptance 2).
        if (!e.sha256.equals(want.unpackedSha256 ?: want.sha256, ignoreCase = true)) return null
        return File(dir, e.file).takeIf { it.isFile }
    }

    override fun installed(): Boolean = installedFile(VisionFile.MODEL) != null && installedFile(VisionFile.INDEX) != null

    override fun installedBytes(): Long? =
        if (!installed()) null else VisionFile.entries.sumOf { installedPacks.entry(it.id)?.size ?: 0L }

    override fun installedVersion(): Int? = if (installed()) installedPacks.entry(VisionFile.MODEL.id)?.version else null

    override fun progress(): Flow<PackProgress> =
        runCatching { progressOf(WorkManager.getInstance(app)) }.getOrElse { flowOf(PackProgress(PackProgress.State.IDLE)) }
            .catch { emit(PackProgress(PackProgress.State.IDLE)) }

    override fun download(wifiOnly: Boolean, mobileDataOnce: Boolean) {
        if (!available()) return
        val network = if (wifiOnly && !mobileDataOnce) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<VisionWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val policy = if (mobileDataOnce) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, policy, request)
    }

    override fun cancel() {
        WorkManager.getInstance(app).cancelUniqueWork(WORK)
    }

    override suspend fun remove() {
        cancel()
        removals.incrementAndGet()
        withContext(Dispatchers.IO) {
            installLock.withLock {
                for (f in VisionFile.entries) installedPacks.remove(f.id)
                dir.listFiles().orEmpty().filter { it.isFile && it.name != InstalledPacks.FILE }.forEach { it.delete() }
                tmpDir.listFiles().orEmpty().forEach { it.delete() }
            }
        }
    }

    internal fun removals(): Int = removals.get()

    override suspend fun index(): VisionIndex? = withContext(Dispatchers.IO) {
        val idx = installedFile(VisionFile.INDEX) ?: return@withContext null
        val model = installedPacks.entry(VisionFile.MODEL.id).takeIf { installedFile(VisionFile.MODEL) != null } ?: return@withContext null
        runCatching { VisionIndex.parse(idx.readBytes()) }.getOrNull()?.takeIf { it.modelSha256.equals(model.sha256, ignoreCase = true) }
    }

    override suspend fun openEmbedder(): FoodEmbedder = withContext(Dispatchers.IO) {
        val f = installedFile(VisionFile.MODEL) ?: throw IOException("photo model not installed")
        embedderFactory(app, f)
    }

    /** The downloaded model is a TFLite flatbuffer ("TFL3" at byte 4); the index parses and names that model. */
    fun validate(f: VisionFile, file: File): Boolean = when (f) {
        VisionFile.MODEL -> file.length() > 8 && file.inputStream().use { s -> ByteArray(8).also { s.read(it) } }.copyOfRange(4, 8).decodeToString() == "TFL3"
        VisionFile.INDEX -> {
            val modelSha = entry(VisionFile.MODEL)?.unpackedSha256
            modelSha != null && runCatching { VisionIndex.parse(file.readBytes()) }.getOrNull()?.modelSha256.equals(modelSha, ignoreCase = true)
        }
    }

    companion object {
        const val COMPAT = 1
        const val WORK = "diet-vision"
        const val MANIFEST_ASSET = "diet/vision-manifest.json"

        @Volatile private var instance: VisionPacks? = null

        fun get(context: Context): VisionPacks =
            instance?.takeIf { it.app === context.applicationContext }
                ?: synchronized(this) {
                    instance?.takeIf { it.app === context.applicationContext } ?: VisionPacks(context.applicationContext).also { instance = it }
                }

        /** Tests: replace the instance. */
        fun setForTest(p: VisionPacks?) { instance = p }

        /** The bundled vision manifest if it matches [VisionPins]; null when no model is pinned in this build. */
        fun bundledManifest(context: Context): DataManifest? {
            if (VisionPins.MANIFEST_SHA256.isEmpty()) return null
            return runCatching {
                val bytes = context.assets.open(MANIFEST_ASSET).use { it.readBytes() }
                DataManifest.pinned(bytes, VisionPins.MANIFEST_SHA256, VisionPins.FILE_SHA256)
            }.getOrNull()
        }

        internal fun progressOf(wm: WorkManager): Flow<PackProgress> = wm.getWorkInfosForUniqueWorkFlow(WORK).map { infos ->
            val info = infos.lastOrNull() ?: return@map PackProgress(PackProgress.State.IDLE)
            val done = info.progress.getLong(VisionWorker.KEY_DONE, 0)
            val total = info.progress.getLong(VisionWorker.KEY_TOTAL, 0)
            when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> PackProgress(PackProgress.State.WAITING, done, total)
                WorkInfo.State.RUNNING -> PackProgress(PackProgress.State.RUNNING, done, total)
                WorkInfo.State.SUCCEEDED -> PackProgress(PackProgress.State.DONE, total, total)
                WorkInfo.State.FAILED -> PackProgress(PackProgress.State.FAILED)
                WorkInfo.State.CANCELLED -> PackProgress(PackProgress.State.IDLE)
            }
        }
    }
}

/**
 * Downloads the photo model and its index (index first: it is small, and a failed model download then costs
 * nothing extra). Started only by [VisionPacks.download]; no periodic work, nothing at app start.
 */
class VisionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val packs = VisionPacks.get(applicationContext)
        val manifest = packs.manifest ?: return Result.failure(workDataOf(KEY_ERROR to "no model in this build"))
        val entries = listOf(VisionFile.INDEX, VisionFile.MODEL).map { f -> f to (packs.entry(f) ?: return Result.failure(workDataOf(KEY_ERROR to "no entry"))) }
        val total = entries.sumOf { it.second.size }
        val removalsAtStart = packs.removals()
        val downloader = PackDownloader(DietPacks.fetcher(applicationContext), packs.dir, packs.tmpDir, DietPacks.guardState, installed = packs.installedPacks)
        var before = 0L
        var lastReport = 0L
        return try {
            packs.installLock.withLock {
                for ((f, e) in entries) {
                    if (packs.removals() != removalsAtStart) return@withLock Result.failure(workDataOf(KEY_ERROR to "removed"))
                    val have = packs.installedPacks.entry(e.id)
                    if (have == null || !have.sha256.equals(e.unpackedSha256 ?: e.sha256, ignoreCase = true) || !File(packs.dir, have.file).isFile) {
                        downloader.install(
                            e, manifest.dataVersion,
                            validate = { packs.validate(f, it) },
                            onProgress = { done, _ ->
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastReport > 250) {
                                    lastReport = now
                                    setProgressAsync(workDataOf(KEY_DONE to before + done, KEY_TOTAL to total))
                                }
                            },
                        )
                    }
                    before += e.size
                }
                setProgressAsync(workDataOf(KEY_DONE to total, KEY_TOTAL to total))
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AllowedHosts.Refused) {
            Result.failure(workDataOf(KEY_ERROR to "host: ${e.message}"))
        } catch (e: PackDownloader.Refused) {
            Result.failure(workDataOf(KEY_ERROR to "refused: ${e.message}"))
        } catch (e: PackDownloader.BadFile) {
            if (runAttemptCount < 1) Result.retry() else Result.failure(workDataOf(KEY_ERROR to "bad: ${e.message}"))
        } catch (e: IOException) {
            if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                packs.tmpDir.listFiles().orEmpty().forEach { it.delete() }
                Result.failure(workDataOf(KEY_ERROR to "paused: ${e.message}"))
            }
        }
    }

    companion object {
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val MAX_ATTEMPTS = 10
    }
}
