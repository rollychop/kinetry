package app.klabs.kinetry.human3d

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
import app.klabs.kinetry.core.human3d.Human3dManifest
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.MusclesManifest
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.Ktx1
import app.klabs.kinetry.core.render3d.StudioProbe
import app.klabs.kinetry.net.AllowedHosts
import app.klabs.kinetry.net.Fetcher
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.NetGuard
import app.klabs.kinetry.net.PackDownloader
import app.klabs.kinetry.net.PackEntry
import app.klabs.kinetry.net.SafeHttp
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
import java.lang.ref.SoftReference
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/**
 * Where a body download is. [error] says why a FAILED one failed, [wait] why a WAITING one waits, [body] which body
 * it fetches (null when unknown).
 */
data class H3dProgress(
    val state: State,
    val done: Long = 0,
    val total: Long = 0,
    val error: H3dError? = null,
    val wait: H3dWait? = null,
    val body: Body? = null,
) {
    enum class State { IDLE, WAITING, RUNNING, DONE, FAILED }
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Why a download failed, as the setup card words it; [FILES]: the files on the phone failed to load (F2). */
enum class H3dError { CHECK, NETWORK, SPACE, OTHER, FILES }

/**
 * Why a queued download waits (S3): for Wi-Fi (Wi-Fi only is on: the card offers mobile data once), for any
 * connection (none now, or a retry after a dropped one), or for free space (Android's low-storage hold).
 */
enum class H3dWait { WIFI, CONNECTION, SPACE }

/**
 * What the 3D view needs from its downloaded files; screens see only this, so tests use a fake. Nothing here
 * touches the network except [download], which only a Download tap (with the size on it) calls.
 */
interface BodyPackSource {
    /** A manifest with pinned packs is in this build. */
    fun available(): Boolean
    /** Bytes a [download] of [body] fetches (its pack, plus the studio light if that isn't there yet). */
    fun downloadBytes(body: Body): Long?
    fun installed(body: Body): Boolean
    /**
     * Forgets [body]'s pack and deletes its file (its files failed to load: F2), so the setup card offers it again.
     * The studio light stays.
     */
    suspend fun discard(body: Body) {}
    /** Bytes on disk for all 3D files (0 when none). */
    fun installedBytes(): Long
    fun progress(): Flow<H3dProgress>
    fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean)
    fun cancel()
    /** Deletes every 3D file (both bodies and the studio light) and any part-downloaded file. */
    suspend fun remove()
    /**
     * Reads [body]'s [lod] mesh, maps (albedo, skin mask; the normal map on LOD0 only), parts (eyes, hair) and the
     * probe from disk, every file checked against its pin.
     */
    suspend fun load(body: Body, lod: Int): HumanRenderer.Assets

    // M4 muscles pack (CC BY-SA 4.0 data, downloaded on a tap, never in the APK). Defaults: no pack.
    /** A muscles pack for [body] is pinned in this build and bound to the pinned body. */
    fun musclesAvailable(body: Body): Boolean = false
    /** Bytes a [downloadMuscles] of [body] fetches. */
    fun musclesBytes(body: Body): Long? = null
    fun musclesInstalled(body: Body): Boolean = false
    fun musclesProgress(): Flow<H3dProgress> = flowOf(H3dProgress(H3dProgress.State.IDLE))
    fun downloadMuscles(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {}
    fun cancelMuscles() {}
    /** Forgets [body]'s muscles pack (its files failed to load). */
    suspend fun discardMuscles(body: Body) {}
    /** Reads [body]'s muscles for [lod], checked against their pins and bound to that LOD's skin. */
    suspend fun loadMuscles(body: Body, lod: Int): KMuscles = throw IOException("no muscles pack")
    /** A view starts / stops using loaded muscles; the source may drop its copy when none does. */
    fun holdMuscles() {}
    fun releaseMuscles() {}
}

/**
 * The 3D files in `noBackupFilesDir/human3d` (never backed up), installed by [PackDownloader] with the diet packs'
 * checks: URL guard, GitHub hosts only, size caps, SHA-256 of the download against the manifest the APK carries
 * (tools/human3d/human3d-manifest.json, copied at build time), atomic rename. A body pack is a zip kept as is;
 * [validate] opens it before it is installed (plain entry names; each LOD, part and map against its pinned SHA and
 * readable). The renderer reads straight from the zip.
 */
class Human3dPacks(
    context: Context,
    private val manifestSource: () -> Human3dManifest? = { bundledManifest(context) },
    private val musclesSource: () -> MusclesManifest? = { bundledMuscles(context) },
) : BodyPackSource {
    private val app = context.applicationContext
    val dir = File(app.noBackupFilesDir, "human3d/packs")
    val tmpDir = File(app.noBackupFilesDir, "human3d/tmp")
    val installedPacks = InstalledPacks(dir)
    internal val installLock = Mutex()
    private val removals = AtomicInteger()

    val manifest: Human3dManifest? by lazy { runCatching { manifestSource() }.getOrNull() }
    /** M4: the muscles packs' pins, when this build has them. */
    val muscles: MusclesManifest? by lazy { runCatching { musclesSource() }.getOrNull() }

    /**
     * The 3D entries of installed.json as last read (S5: screens ask on every recomposition, so they read this,
     * not the disk); dropped after an install, a delete or a discard.
     */
    @Volatile private var snapshot: List<InstalledPacks.Entry>? = null

    private fun h3dEntries(): List<InstalledPacks.Entry> =
        snapshot ?: installedPacks.entries().filter { it.id.startsWith("h3d-") }.also { snapshot = it }

    /** installed.json changed (the worker installed a file): read it again next time. */
    fun invalidate() { snapshot = null }

    /** Reads installed.json now, so the first screen to ask finds it read (call off the main thread). */
    fun prime() { h3dEntries() }

    /** The pack entry (for [PackDownloader]) of [body]'s zip. */
    fun bodyEntry(body: Body): PackEntry? {
        val m = manifest ?: return null
        val b = m.bodies[body.sex] ?: return null
        return PackEntry(id = "h3d-body-${body.sex}", version = Human3dManifest.VERSION, file = b.zip.file, size = b.zip.bytes,
            sha256 = b.zip.sha256, licence = "Apache-2.0", urls = b.zip.urls)
    }

    /** The pack entry of [body]'s muscles zip (CC BY-SA 4.0), only when it was bound to the pinned body. */
    fun musclesEntry(body: Body): PackEntry? {
        val mm = muscles ?: return null
        val b = mm.bodies[body.sex] ?: return null
        val hb = manifest?.bodies?.get(body.sex) ?: return null
        if (!mm.fits(body.sex, hb)) return null
        return PackEntry(id = "h3d-muscles-${body.sex}", version = mm.version, file = b.zip.file, size = b.zip.bytes,
            sha256 = b.zip.sha256, licence = "CC-BY-SA-4.0", urls = b.zip.urls)
    }

    override fun musclesAvailable(body: Body): Boolean = musclesEntry(body) != null
    override fun musclesBytes(body: Body): Long? = musclesEntry(body)?.size
    override fun musclesInstalled(body: Body): Boolean = installedFile(musclesEntry(body)) != null

    override fun musclesProgress(): Flow<H3dProgress> =
        runCatching { progressOf(WorkManager.getInstance(app), WORK_MUSCLES) { storageLow(dir) } }.getOrElse { flowOf(H3dProgress(H3dProgress.State.IDLE)) }
            .catch { emit(H3dProgress(H3dProgress.State.IDLE)) }

    override fun downloadMuscles(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {
        if (musclesEntry(body) == null) return
        val network = if (wifiOnly && !mobileDataOnce) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<Human3dWorker>()
            .setInputData(workDataOf(Human3dWorker.KEY_BODY to body.name, Human3dWorker.KEY_KIND to Human3dWorker.KIND_MUSCLES))
            .addTag(TAG_BODY + body.name)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_MUSCLES, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancelMuscles() {
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK_MUSCLES) }
    }

    override suspend fun discardMuscles(body: Body) {
        musclesCache = null; musclesUsers = 0
        val e = musclesEntry(body) ?: return
        withContext(Dispatchers.IO) {
            installLock.withLock { installedPacks.remove(e.id) }
            invalidate()
        }
    }

    /**
     * The last loaded muscles (about 3 MB on the heap), kept while a 3D view in Muscles mode holds it (the inline view
     * hands it to full screen and back without a reload) and dropped when the last one lets go (S3); softly held, so
     * memory pressure can take it any time.
     */
    @Volatile private var musclesCache: Pair<String, SoftReference<KMuscles>>? = null
    private var musclesUsers = 0

    override fun holdMuscles() { synchronized(this) { musclesUsers++ } }

    override fun releaseMuscles() {
        synchronized(this) {
            musclesUsers = (musclesUsers - 1).coerceAtLeast(0)
            if (musclesUsers == 0) musclesCache = null
        }
    }

    override suspend fun loadMuscles(body: Body, lod: Int): KMuscles = withContext(Dispatchers.IO) {
        val key = "${body.sex}$lod"
        musclesCache?.takeIf { it.first == key }?.second?.get()?.let { return@withContext it }
        val mm = muscles ?: throw IOException("no muscles packs in this build")
        val hb = manifest?.bodies?.get(body.sex) ?: throw IOException("no body pins")
        if (!mm.fits(body.sex, hb)) throw IOException("muscles not bound to this body")
        val zip = installedFile(musclesEntry(body), fresh = true) ?: throw IOException("muscles not installed")
        val b = mm.bodies.getValue(body.sex)
        // fits() ties every body LOD to its own muscles LOD: never hand a LOD0 pack to a LOD1 body (S8)
        val pin = b.lods.getOrNull(lod) ?: throw IOException("no muscles for LOD $lod")
        val bytes = ZipFile(zip).use { z -> z.bytes(pin.file) }
        mm.verify(pin, bytes)
        KMuscles.read(bytes).also { musclesCache = key to SoftReference(it) }
    }

    fun probeEntry(): PackEntry? {
        val m = manifest ?: return null
        return PackEntry(id = PROBE_ID, version = Human3dManifest.VERSION, file = m.probe.file, size = m.probe.bytes,
            sha256 = m.probe.sha256, licence = "CC0-1.0", urls = m.probe.urls)
    }

    private fun installedFile(e: PackEntry?, fresh: Boolean = false): File? {
        e ?: return null
        val have = (if (fresh) installedPacks.entry(e.id) else h3dEntries().firstOrNull { it.id == e.id }) ?: return null
        if (!have.sha256.equals(e.sha256, ignoreCase = true)) return null
        return File(dir, have.file).takeIf { it.isFile }
    }

    override fun available(): Boolean = manifest != null

    override fun downloadBytes(body: Body): Long? {
        val b = bodyEntry(body) ?: return null
        val p = probeEntry() ?: return null
        return b.size + (if (installedFile(p) == null) p.size else 0L)
    }

    override fun installed(body: Body): Boolean = installedFile(bodyEntry(body)) != null && installedFile(probeEntry()) != null

    override fun installedBytes(): Long = h3dEntries().sumOf { it.size }

    override fun progress(): Flow<H3dProgress> =
        runCatching { progressOf(WorkManager.getInstance(app), WORK) { storageLow(dir) } }.getOrElse { flowOf(H3dProgress(H3dProgress.State.IDLE)) }
            .catch { emit(H3dProgress(H3dProgress.State.IDLE)) }

    override fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {
        if (bodyEntry(body) == null) return
        val network = if (wifiOnly && !mobileDataOnce) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request = OneTimeWorkRequestBuilder<Human3dWorker>()
            .setInputData(workDataOf(Human3dWorker.KEY_BODY to body.name))
            .addTag(TAG_BODY + body.name)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel() {
        // WorkManager isn't set up in some test processes; nothing can be running there
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK) }
    }

    /** Cancels both downloads (Delete in Settings). */
    private fun cancelAll() { cancel(); cancelMuscles() }

    override suspend fun remove() {
        cancelAll()
        removals.incrementAndGet()
        withContext(Dispatchers.IO) {
            installLock.withLock {
                installedPacks.entries().filter { it.id.startsWith("h3d-") }.forEach { installedPacks.remove(it.id) }
                dir.listFiles().orEmpty().filter { it.isFile && it.name != InstalledPacks.FILE }.forEach { it.delete() }
                tmpDir.listFiles().orEmpty().forEach { it.delete() }
            }
            invalidate()
        }
        cache = null
        musclesCache = null
    }

    override suspend fun discard(body: Body) {
        val e = bodyEntry(body) ?: return
        withContext(Dispatchers.IO) {
            installLock.withLock { installedPacks.remove(e.id) }
            invalidate()
        }
        cache = null
    }

    internal fun removals(): Int = removals.get()

    @Volatile private var cache: Pair<String, HumanRenderer.Assets>? = null

    override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = withContext(Dispatchers.IO) {
        val key = "${body.sex}$lod"
        cache?.takeIf { it.first == key }?.let { return@withContext it.second }
        val m = manifest ?: throw IOException("no 3D packs in this build")
        val zip = installedFile(bodyEntry(body), fresh = true) ?: throw IOException("body not installed")
        val probe = installedFile(probeEntry(), fresh = true) ?: throw IOException("studio light not installed")
        val b = m.bodies.getValue(body.sex)
        val pin = b.lods.getOrNull(lod) ?: b.lods.first()
        val probeBytes = probe.readBytes()
        m.verify(m.probe, probeBytes)
        val assets = ZipFile(zip).use { z ->
            val meshBytes = z.bytes(pin.file)
            m.verify(pin, meshBytes)
            fun tex(name: String): Ktx1 {
                val f = b.textures.firstOrNull { it.file == name } ?: throw IOException("no pin for $name")
                return Ktx1.read(z.bytes(f.file).also { m.verify(f, it) })
            }
            val parts = b.parts.map { (kind, f) ->
                val k = if (kind == "eyes") HumanRenderer.Part.Kind.EYES else HumanRenderer.Part.Kind.HAIR
                val mesh = KMesh.read(z.bytes(f.file).also { m.verify(f, it) })
                HumanRenderer.Part(k, mesh, tex(b.partTextures[kind] ?: throw IOException("no map for $kind")))
            }
            val mask = b.textures.firstOrNull { it.file == SKIN_MASK }?.let { tex(it.file) }
            // the skin's normal map (human3d-v3): the high tier only (LOD0), and only when the pack has one
            val normal = if (lod == 0) b.textures.firstOrNull { it.file == NORMAL_MAP }?.let { tex(it.file) } else null
            // baked occlusion (human3d-v4): every tier, when the pack has one
            val ao = b.textures.firstOrNull { it.file == AO_MAP }?.let { tex(it.file) }
            HumanRenderer.Assets(
                KMesh.read(meshBytes), body.sex, tex(ALBEDO), StudioProbe.read(probeBytes),
                skinMask = mask, skinSrgb = b.skinSrgb.takeIf { it.size == 3 }?.toIntArray(), parts = parts, normalMap = normal, ao = ao,
            )
        }
        cache = key to assets
        assets
    }

    /**
     * Checks a downloaded body zip before it is installed: only plain entry names, and every LOD, part (eyes, hair)
     * and map (albedo, skin mask, eyes, hair) the manifest pins present with its SHA-256 and readable. A probe file
     * must parse.
     */
    fun validate(entry: PackEntry, file: File): Boolean {
        if (entry.id == PROBE_ID) return runCatching { StudioProbe.read(file.readBytes()) }.isSuccess
        if (entry.id.startsWith("h3d-muscles-")) return validateMuscles(entry, file)
        val m = manifest ?: return false
        val body = Body.entries.firstOrNull { "h3d-body-${it.sex}" == entry.id } ?: return false
        return runCatching {
            ZipFile(file).use { z ->
                for (e in z.entries()) if (!PackDownloader.isPlainName(e.name) || e.isDirectory) return false
                val b = m.bodies.getValue(body.sex)
                for (lod in b.lods) {
                    val bytes = z.getInputStream(z.getEntry(lod.file) ?: return false).use { it.readBytes() }
                    m.verify(lod, bytes)
                    KMesh.read(bytes)
                }
                for (f in b.parts.values) KMesh.read(z.bytes(f.file).also { m.verify(f, it) })
                for (f in b.textures) Ktx1.read(z.bytes(f.file).also { m.verify(f, it) })
                if (b.textures.none { it.file == ALBEDO }) Ktx1.read(z.bytes(ALBEDO))
            }
            true
        }.getOrDefault(false)
    }

    /**
     * A muscles zip before it is installed: plain names, the licence text and ATTRIBUTION.md present (R16), every
     * .kmus LOD against its pin and readable.
     */
    private fun validateMuscles(entry: PackEntry, file: File): Boolean {
        val mm = muscles ?: return false
        val body = Body.entries.firstOrNull { "h3d-muscles-${it.sex}" == entry.id } ?: return false
        return runCatching {
            ZipFile(file).use { z ->
                for (e in z.entries()) if (!PackDownloader.isPlainName(e.name) || e.isDirectory) return false
                if (z.getEntry(MUSCLES_LICENCE) == null || z.getEntry(MUSCLES_ATTRIBUTION) == null) return false
                for (lod in mm.bodies.getValue(body.sex).lods) KMuscles.read(z.bytes(lod.file).also { mm.verify(lod, it) })
            }
            true
        }.getOrDefault(false)
    }

    private fun ZipFile.bytes(name: String): ByteArray =
        getInputStream(getEntry(name) ?: throw IOException("no $name")).use { it.readBytes() }

    companion object {
        const val WORK = "human3d-body"
        /** The muscles pack's own unique work (M4), so a body download and a muscles download never cancel each other. */
        const val WORK_MUSCLES = "human3d-muscles"
        const val MUSCLES_ASSET = "human3d/muscles3d-manifest.json"
        const val MUSCLES_LICENCE = "LICENSE-CC-BY-SA-4.0.txt"
        const val MUSCLES_ATTRIBUTION = "ATTRIBUTION.md"
        const val PROBE_ID = "h3d-probe"
        const val ALBEDO = "albedo.ktx"
        const val SKIN_MASK = "skinmask.ktx"
        const val NORMAL_MAP = "normal.ktx"
        const val AO_MAP = "ao.ktx"
        /** The work's tag that names its body: this plus [Body.name]. */
        const val TAG_BODY = "h3d-body:"
        const val MANIFEST_ASSET = "human3d/human3d-manifest.json"

        @Volatile private var instance: Human3dPacks? = null

        fun get(context: Context): Human3dPacks =
            instance ?: synchronized(this) { instance ?: Human3dPacks(context.applicationContext).also { instance = it } }

        /** Tests: replace the instance. */
        fun setForTest(p: Human3dPacks?) { instance = p }

        /** The URL guard's state; the downloader refuses unless INSTALLED. Tests replace it. */
        @Volatile var guardState: () -> NetGuard.State = { NetGuard.state }

        /** The download client; tests replace it. */
        @Volatile var fetcherFactory: (Context) -> Fetcher = { ctx ->
            SafeHttp(runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0")
        }

        fun bundledMuscles(context: Context): MusclesManifest? = runCatching {
            MusclesManifest.parse(context.assets.open(MUSCLES_ASSET).use { it.readBytes() }.decodeToString())
        }.getOrNull()

        fun bundledManifest(context: Context): Human3dManifest? = runCatching {
            Human3dManifest.parse(context.assets.open(MANIFEST_ASSET).use { it.readBytes() }.decodeToString())
        }.getOrNull()

        internal fun progressOf(wm: WorkManager, work: String = WORK, storageLow: () -> Boolean = { false }): Flow<H3dProgress> =
            wm.getWorkInfosForUniqueWorkFlow(work).map { infos ->
                val info = infos.lastOrNull() ?: return@map H3dProgress(H3dProgress.State.IDLE)
                progressOf(info, storageLow())
            }

        internal fun progressOf(info: WorkInfo, storageLow: Boolean): H3dProgress {
            val done = info.progress.getLong(Human3dWorker.KEY_DONE, 0)
            val total = info.progress.getLong(Human3dWorker.KEY_TOTAL, 0)
            val body = info.tags.firstNotNullOfOrNull { t -> if (t.startsWith(TAG_BODY)) Body.entries.firstOrNull { it.name == t.removePrefix(TAG_BODY) } else null }
            return when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                    // why it waits: the storage hold first (it holds whatever the network), then Wi-Fi only, else any
                    // connection (none now, or the backoff after a dropped one)
                    val wait = when {
                        storageLow -> H3dWait.SPACE
                        info.constraints.requiredNetworkType == NetworkType.UNMETERED && info.runAttemptCount == 0 -> H3dWait.WIFI
                        else -> H3dWait.CONNECTION
                    }
                    H3dProgress(H3dProgress.State.WAITING, done, total, wait = wait, body = body)
                }
                WorkInfo.State.RUNNING -> H3dProgress(H3dProgress.State.RUNNING, done, total, body = body)
                WorkInfo.State.SUCCEEDED -> H3dProgress(H3dProgress.State.DONE, total, total, body = body)
                WorkInfo.State.FAILED -> {
                    val e = info.outputData.getString(Human3dWorker.KEY_ERROR)
                    // Delete during a download: nothing failed, the card starts over
                    if (e != null && e.startsWith("removed")) H3dProgress(H3dProgress.State.IDLE)
                    else H3dProgress(H3dProgress.State.FAILED, error = errorOf(e), body = body)
                }
                WorkInfo.State.CANCELLED -> H3dProgress(H3dProgress.State.IDLE)
            }
        }

        /** A write that failed for want of space (ENOSPC), whatever wraps it. */
        internal fun isNoSpace(message: String?): Boolean =
            message != null && (message.contains("ENOSPC") || message.contains("No space left", ignoreCase = true))

        /**
         * Android's low-storage line (the hold WorkManager's storage-not-low waits on): free space under 10 % of the
         * volume, at most 500 MB.
         */
        fun storageLow(dir: File): Boolean = runCatching {
            val d = generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() } ?: return false
            d.usableSpace < minOf(d.totalSpace / 10, 500L shl 20)
        }.getOrDefault(false)

        internal fun errorOf(s: String?): H3dError = when {
            s == null -> H3dError.OTHER
            s.startsWith("bad") -> H3dError.CHECK
            s.startsWith("space") || isNoSpace(s) -> H3dError.SPACE
            s.startsWith("paused") || s.startsWith("host") -> H3dError.NETWORK
            else -> H3dError.OTHER
        }
    }
}

/**
 * Downloads the studio light (if missing) and one body pack. Started only by [Human3dPacks.download]; nothing at app
 * start, no periodic work.
 */
class Human3dWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val packs = Human3dPacks.get(applicationContext)
        val body = inputData.getString(KEY_BODY)?.let { v -> Body.entries.firstOrNull { it.name == v } }
            ?: return Result.failure(workDataOf(KEY_ERROR to "no body"))
        val muscles = inputData.getString(KEY_KIND) == KIND_MUSCLES
        val entries = if (muscles) listOfNotNull(packs.musclesEntry(body)) else listOfNotNull(packs.probeEntry(), packs.bodyEntry(body))
        if (entries.size != (if (muscles) 1 else 2)) return Result.failure(workDataOf(KEY_ERROR to "no packs in this build"))
        val total = entries.sumOf { it.size }
        val removalsAtStart = packs.removals()
        val downloader = PackDownloader(
            Human3dPacks.fetcherFactory(applicationContext), packs.dir, packs.tmpDir, Human3dPacks.guardState, installed = packs.installedPacks,
        )
        var before = 0L
        var lastReport = 0L
        return try {
            packs.installLock.withLock {
                for (e in entries) {
                    if (packs.removals() != removalsAtStart) return@withLock Result.failure(workDataOf(KEY_ERROR to "removed"))
                    val have = packs.installedPacks.entry(e.id)
                    if (have == null || !have.sha256.equals(e.sha256, ignoreCase = true) || !File(packs.dir, have.file).isFile) {
                        downloader.install(
                            e, Human3dManifest.VERSION,
                            validate = { packs.validate(e, it) },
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
                packs.invalidate()
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AllowedHosts.Refused) {
            Result.failure(workDataOf(KEY_ERROR to "host: ${e.message}"))
        } catch (e: PackDownloader.Refused) {
            val space = e.message?.contains("space", ignoreCase = true) == true
            Result.failure(workDataOf(KEY_ERROR to (if (space) "space: " else "refused: ") + e.message))
        } catch (e: PackDownloader.BadFile) {
            if (runAttemptCount < 1) Result.retry() else Result.failure(workDataOf(KEY_ERROR to "bad: ${e.message}"))
        } catch (e: Human3dPackException) {
            Result.failure(workDataOf(KEY_ERROR to "bad: ${e.message}"))
        } catch (e: IOException) {
            packs.invalidate()
            // a full disk is no network drop: say so at once, and don't retry it (T4)
            if (Human3dPacks.isNoSpace(e.message) || Human3dPacks.isNoSpace(e.cause?.message)) {
                packs.tmpDir.listFiles().orEmpty().forEach { it.delete() }
                return Result.failure(workDataOf(KEY_ERROR to "space: ${e.message}"))
            }
            if (runAttemptCount + 1 < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                packs.tmpDir.listFiles().orEmpty().forEach { it.delete() }
                Result.failure(workDataOf(KEY_ERROR to "paused: ${e.message}"))
            }
        }
    }

    companion object {
        const val KEY_BODY = "body"
        /** "muscles": the body's muscles pack (M4); none: the body pack and the studio light. */
        const val KEY_KIND = "kind"
        const val KIND_MUSCLES = "muscles"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val MAX_ATTEMPTS = 10
    }
}
