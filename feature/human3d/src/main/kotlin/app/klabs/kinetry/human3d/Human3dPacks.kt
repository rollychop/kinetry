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
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.MusclesManifest
import app.klabs.kinetry.core.packs.ContentIndex
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.KProp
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
import kotlinx.coroutines.flow.first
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
 * connection (none now, or a retry after a dropped one), for free space (Android's low-storage hold), or for a
 * battery that isn't low (automatic downloads only, P1).
 */
enum class H3dWait { WIFI, CONNECTION, SPACE, BATTERY }

/** What a Check now tap came to (P1, Settings → 3D view). */
enum class CheckResult {
    /** The index was checked (newer or the same). */
    OK,
    /** The check failed; nothing changed. */
    FAILED,
    /** Queued, but it waits for a connection (or Wi-Fi). */
    WAITING,
    /** Nothing was checked (no trusted key in this build, or a check moments ago). */
    NOT_RUN,
}

/**
 * What the 3D view needs from its downloaded files; screens see only this, so tests use a fake. Downloads start from
 * a tap ([download], [downloadMuscles]) or from the automatic set ([ensureAuto], P1).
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
    /** Android's Data Saver is on (automatic downloads wait for Wi-Fi; the card says why). */
    fun dataSaverOn(): Boolean = false
    /** Queues what the automatic set is missing for [s] (P1); [manual]: a Try again / Check now tap. */
    fun ensureAuto(s: Human3dSettings, manual: Boolean) {}
    /**
     * Settings changed Automatic 3D downloads or Wi-Fi only to [s] (already saved): off stops what the automatic set
     * queued (and the index check); a changed Wi-Fi only reaches a download that is still waiting; on queues the rest.
     */
    suspend fun applySwitches(s: Human3dSettings) {}
    /** This build can check for updates (it has a trusted key): Settings shows Check now only then (P1). */
    fun canCheck(): Boolean = false
    /** Settings → Check now (P1): runs one check and returns when it ended (or waits for a connection). */
    suspend fun checkNow(): CheckResult = CheckResult.NOT_RUN
    /** When the index was last checked successfully (0: never). */
    fun lastChecked(): Long = 0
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

    // Packs P2: the moves are data (baked .kmove files from the content index), downloaded with the body.
    /** What [exerciseId] plays in 3D (by id, then the squat family by [archetype]), or null: the drawing stays. Cheap. */
    fun moveFor(exerciseId: String?, archetype: String?): ContentIndex.MoveRef? = null
    /**
     * Reads [ref]'s baked move for [body] at [lod], checked against its pin and bound to that LOD's mesh. Throws
     * [MoveUnavailable] when nothing on the phone is wrong but the move can't play from what is here (not downloaded
     * yet, not listed, no file for this body); a file or pin error of the move itself is a pack file error of that
     * move only ([discardMove]), never of the body.
     */
    suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = throw MoveUnavailable("no moves", missing = false)
    /** [ref]'s move, already read for [body] at [lod] (a small cache), so a view opens on it at once; else null. Cheap. */
    fun cachedMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d? = null
    /** [ref]'s file for [body] at [lod] (and every prop it holds) is installed. Cheap. */
    fun moveInstalled(body: Body, lod: Int, ref: ContentIndex.MoveRef): Boolean = true
    /** Bytes of [body]'s move and prop files that aren't installed yet (0: every move it plays is here). Cheap. */
    fun movesMissingBytes(body: Body): Long = 0
    /** Forgets [ref]'s files for [body] (they failed their check on load); the body and the other moves stay. */
    suspend fun discardMove(body: Body, ref: ContentIndex.MoveRef) {}
    /** The user cancelled the body's download on a card: the automatic set waits for a tap (U-S1). Cheap. */
    fun heldForTap(): Boolean = false
    /** The moves' data credits (Settings lists them with the body's). */
    fun moveCredits(): List<ContentIndex.Credit> = emptyList()
}

/**
 * [BodyPackSource.loadMove] can't play the move from what is on the phone, and nothing there is wrong: [missing] its
 * file (or a prop it holds) isn't downloaded yet (it is fetched with the body's set), else this build or index has no
 * file of it for this body (the drawing stays).
 */
open class MoveUnavailable(message: String, val missing: Boolean) : Exception(message)

/**
 * The 3D files in `noBackupFilesDir/human3d` (never backed up), installed by [PackDownloader] with the diet packs'
 * checks: URL guard, GitHub hosts only, size caps, SHA-256 of the download against the pins of the content index
 * ([ContentIndexes]: the index bundled in the APK, or a newer signed one; the app builds every URL itself), atomic
 * rename. A body pack is a zip kept as is;
 * [validate] opens it before it is installed (plain entry names; each LOD, part and map against its pinned SHA and
 * readable). The renderer reads straight from the zip.
 */
class Human3dPacks(
    context: Context,
    private val manifestSource: () -> Human3dManifest? = { ContentIndexes.get(context).human3d() },
    private val musclesSource: () -> MusclesManifest? = { ContentIndexes.get(context).muscles() },
    /** The index whose baked moves pair with the body pins (packs P2). */
    private val movesSource: () -> ContentIndex? = { ContentIndexes.get(context).moves() },
) : BodyPackSource {
    private val app = context.applicationContext
    val dir = File(app.noBackupFilesDir, "human3d/packs")
    val tmpDir = File(app.noBackupFilesDir, "human3d/tmp")
    val installedPacks = InstalledPacks(dir)
    internal val installLock = Mutex()
    private val removals = AtomicInteger()

    /**
     * Which automatic downloads the user cancelled on a card (U-S1): "body" and/or "muscles". The automatic set
     * leaves them alone, also across app opens, until a tap (Get 3D, Try again, Download, Check now) or Delete.
     */
    private val heldFile = File(app.noBackupFilesDir, "human3d/held")

    internal fun held(kind: String): Boolean = kind in heldNow()

    /** The held kinds as last read or written (screens ask on every recomposition: read the file once). */
    @Volatile private var heldCache: Set<String>? = null

    private fun heldNow(): Set<String> =
        heldCache ?: runCatching { heldFile.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet()).also { heldCache = it }

    private fun setHeld(kind: String, on: Boolean) {
        runCatching {
            val now = heldNow().toMutableSet()
            if (on) now += kind else now -= kind
            heldCache = now
            if (now.isEmpty()) heldFile.delete() else { heldFile.parentFile?.mkdirs(); heldFile.writeText(now.joinToString("\n")) }
        }
    }

    private fun clearHeld() { heldCache = emptySet(); runCatching { heldFile.delete() } }

    override fun heldForTap(): Boolean = held(HELD_BODY)

    /** Tests (C-S4): runs after load resolved its files, before it opens them. */
    @Volatile internal var beforeOpen: ((File) -> Unit)? = null

    /** The pins as last read from the content index; [refreshPins] reads them again (a newer index was committed). */
    @Volatile private var pins: Triple<Human3dManifest?, MusclesManifest?, ContentIndex?>? = null

    private fun pins(): Triple<Human3dManifest?, MusclesManifest?, ContentIndex?> =
        pins ?: Triple(runCatching { manifestSource() }.getOrNull(), runCatching { musclesSource() }.getOrNull(), runCatching { movesSource() }.getOrNull())
            .also { pins = it }

    val manifest: Human3dManifest? get() = pins().first
    /** M4: the muscles packs' pins, when this build has them. */
    val muscles: MusclesManifest? get() = pins().second
    /** P2: the index whose baked moves, props, maps, captions and credits pair with [manifest]. */
    val moves: ContentIndex? get() = pins().third

    /**
     * A newer index is in use (P1 sync): read the pins again. Loaded assets stay with the views that hold them; the
     * next load reads the new files.
     */
    fun refreshPins() {
        pins = null
        cache = null
        musclesCache = null
        synchronized(moveCache) { moveCache.clear() }
        invalidate()
    }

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

    /**
     * The pack entry (for [PackDownloader]) of [body]'s zip under the pins [m]. Every entry's id and file name carry
     * the first 12 hex digits of its SHA-256 (P1), so a newer version installs next to the one in use and the old
     * one is deleted only by [gc]; [installedFile] also finds a file installed before P1 under its plain id.
     */
    fun bodyEntry(body: Body, m: Human3dManifest? = manifest): PackEntry? {
        m ?: return null
        val b = m.bodies[body.sex] ?: return null
        return keyed(PackEntry(id = "h3d-body-${body.sex}", version = Human3dManifest.VERSION, file = b.zip.file, size = b.zip.bytes,
            sha256 = b.zip.sha256, licence = "Apache-2.0", urls = b.zip.urls))
    }

    /** The pack entry of [body]'s muscles zip (CC BY-SA 4.0), only when it was bound to the pinned body. */
    fun musclesEntry(body: Body, mm: MusclesManifest? = muscles, m: Human3dManifest? = manifest): PackEntry? {
        mm ?: return null
        val b = mm.bodies[body.sex] ?: return null
        val hb = m?.bodies?.get(body.sex) ?: return null
        if (!mm.fits(body.sex, hb)) return null
        return keyed(PackEntry(id = "h3d-muscles-${body.sex}", version = mm.version, file = b.zip.file, size = b.zip.bytes,
            sha256 = b.zip.sha256, licence = "CC-BY-SA-4.0", urls = b.zip.urls))
    }

    /**
     * The baked move files [body] plays (packs P2), one per move per LOD, and the prop meshes they hold: every move of
     * [idx] that has a file for each of the body's LODs ([playable]). Smallest first in the download: they are tiny.
     */
    fun moveEntries(body: Body, idx: ContentIndex? = moves, m: Human3dManifest? = manifest): List<PackEntry> {
        idx ?: return emptyList()
        val out = ArrayList<PackEntry>()
        val props = LinkedHashSet<String>()
        for (mv in playable(body, idx, m)) {
            // the move's data licence when it has a credit (walk and jog: CC BY 4.0, Bath gait data), else ours
            val licence = mv.credit?.let { idx.credits[it]?.licence } ?: "Kitewise"
            for ((key, f) in mv.files.entries.sortedBy { it.key }) {
                if (f.sex != body.sex) continue
                out += keyed(PackEntry(id = "h3d-move-${mv.id}-$key", version = mv.format, file = f.file, size = f.bytes, sha256 = f.sha256,
                    licence = licence, urls = listOf(f.url)))
            }
            props += mv.props
        }
        for (id in props) {
            val p = idx.props[id] ?: continue
            out += keyed(PackEntry(id = "h3d-prop-$id", version = p.format, file = p.file, size = p.bytes, sha256 = p.sha256, licence = "Kitewise", urls = listOf(p.url)))
        }
        return out
    }

    /** The moves of [idx] with a file for every LOD of [body] (and every prop they hold listed), in the index's order. */
    internal fun playable(body: Body, idx: ContentIndex? = moves, m: Human3dManifest? = manifest): List<ContentIndex.Move> {
        idx ?: return emptyList()
        val lods = m?.bodies?.get(body.sex)?.lods?.size ?: return emptyList()
        return idx.moves.values.filter { mv -> (0 until lods).all { ContentIndex.variant(body.sex, it) in mv.files } && mv.props.all { it in idx.props } }
            .sortedBy { it.order }
    }

    override fun moveFor(exerciseId: String?, archetype: String?): ContentIndex.MoveRef? = runCatching { moves?.moveFor(exerciseId, archetype) }.getOrNull()

    override fun moveCredits(): List<ContentIndex.Credit> = moves?.credits?.values?.toList().orEmpty()

    override suspend fun loadMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d = withContext(Dispatchers.IO) {
        try { loadMoveOnce(body, lod, ref) } catch (_: Gone) { loadMoveOnce(body, lod, ref) }
    }

    /**
     * The LOD whose files [lod] plays: [lod] when the body has it, else LOD0 (the same rule as [load], so a body
     * and its move never disagree on the mesh).
     */
    private fun lodOf(body: Body, lod: Int, m: Human3dManifest?): Int {
        val n = m?.bodies?.get(body.sex)?.lods?.size ?: return 0
        return if (lod in 0 until n) lod else 0
    }

    /** [ref]'s move file for [body] at [lod] and the prop entries it holds; null: no file of it for this body. */
    private fun entriesOf(body: Body, lod: Int, ref: ContentIndex.MoveRef, idx: ContentIndex?, m: Human3dManifest?): Pair<PackEntry, List<PackEntry>>? {
        idx ?: return null
        val mv = idx.moves[ref.id] ?: return null
        val key = ContentIndex.variant(body.sex, lodOf(body, lod, m))
        val all = moveEntries(body, idx, m)
        val e = all.firstOrNull { baseId(it.id) == "h3d-move-${mv.id}-$key" } ?: return null
        val props = all.filter { p -> mv.props.any { baseId(p.id) == "h3d-prop-$it" } }
        return e to props
    }

    override fun moveInstalled(body: Body, lod: Int, ref: ContentIndex.MoveRef): Boolean {
        val (e, props) = entriesOf(body, lod, ref, moves, manifest) ?: return false
        return installedFile(e) != null && props.all { installedFile(it) != null }
    }

    override fun movesMissingBytes(body: Body): Long = moveEntries(body).filter { installedFile(it) == null }.sumOf { it.size }

    override fun cachedMove(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d? {
        val (e, _) = entriesOf(body, lod, ref, moves, manifest) ?: return null
        if (!moveInstalled(body, lod, ref)) return null
        return synchronized(moveCache) { moveCache[e.sha256.lowercase()] }
    }

    /** The last few moves read (a few KB each, parsed), by file SHA-256: reopening a view never waits on the disk. */
    private val moveCache = object : LinkedHashMap<String, Move3d>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Move3d>?) = size > MOVE_CACHE
    }

    private fun loadMoveOnce(body: Body, lod: Int, ref: ContentIndex.MoveRef): Move3d {
        val idx = moves ?: throw MoveUnavailable("no moves in this build", missing = false)
        val m = manifest ?: throw MoveUnavailable("no body pins", missing = false)
        val mv = idx.moves[ref.id] ?: throw MoveUnavailable("move ${ref.id} not listed", missing = false)
        val l = lodOf(body, lod, m)
        val key = ContentIndex.variant(body.sex, l)
        val f = mv.files[key] ?: throw NoMoveForBody(ref.id, key)
        val pin = m.bodies[body.sex]?.lods?.getOrNull(l) ?: throw NoMoveForBody(ref.id, key)
        val (entry, props) = entriesOf(body, l, ref, idx, m) ?: throw NoMoveForBody(ref.id, key)
        val file = installedFile(entry, fresh = true) ?: throw MoveUnavailable("move ${ref.id} not downloaded yet", missing = true)
        if (props.any { installedFile(it, fresh = true) == null }) throw MoveUnavailable("move ${ref.id}: its prop isn't downloaded yet", missing = true)
        synchronized(moveCache) { moveCache[f.sha256.lowercase()] }?.let { return it }
        val bytes = opening(file) { file.readBytes() }
        if (bytes.size.toLong() != f.bytes || Human3dManifest.sha256Hex(bytes) != f.sha256) throw Human3dPackException("move ${ref.id}: file does not match its pin")
        val baked = try { KMove.read(bytes, mv.id) } catch (e: app.klabs.kinetry.core.human3d.KMoveFormatException) { throw Human3dPackException(e.message ?: "kmove") }
        // bound to this exact mesh: a move for another LOD or body version would bend wrong
        if (baked.rig != pin.sha256 || f.rig != pin.sha256) throw Human3dPackException("move ${ref.id}: baked for another mesh")
        synchronized(moveCache) { moveCache[f.sha256.lowercase()] = baked }
        return baked
    }

    /** The index lists the move but not for this body's LOD: no 3D for this exercise here (the drawing stays). */
    class NoMoveForBody(id: String, key: String) : MoveUnavailable("move $id has no file for $key", missing = false)

    override suspend fun discardMove(body: Body, ref: ContentIndex.MoveRef) {
        val idx = moves ?: return
        val mv = idx.moves[ref.id] ?: return
        // every LOD of this move for this body, and the props it holds (a few KB: they come again with the next fetch)
        val gone = moveEntries(body, idx, manifest).filter { e ->
            val b = baseId(e.id)
            b.startsWith("h3d-move-${mv.id}-") || mv.props.any { b == "h3d-prop-$it" }
        }
        withContext(Dispatchers.IO) {
            installLock.withLock { gone.forEach { removeAllOf(it) } }
            invalidate()
        }
        synchronized(moveCache) { moveCache.clear() }
        cache = null
    }

    /** [body]'s held-prop mesh (our dumbbell), when its moves hold one and it is installed. */
    private fun propFor(body: Body): KProp? {
        val idx = moves ?: return null
        val e = moveEntries(body).firstOrNull { baseId(it.id).startsWith("h3d-prop-") } ?: return null
        val pin = idx.props[baseId(e.id).removePrefix("h3d-prop-")] ?: return null
        // not here yet: the body draws without it (a move that holds it waits for it: [moveInstalled]); a bad file
        // throws, and the view drops the moves that hold it, never the body
        val file = installedFile(e, fresh = true) ?: return null
        val bytes = opening(file) { file.readBytes() }
        if (bytes.size.toLong() != pin.bytes || Human3dManifest.sha256Hex(bytes) != pin.sha256) throw Human3dPackException("prop: file does not match its pin")
        return try { KProp.read(bytes) } catch (e: app.klabs.kinetry.core.render3d.RenderException) { throw Human3dPackException(e.message ?: "kprop") }
    }

    override fun musclesAvailable(body: Body): Boolean = musclesEntry(body) != null
    override fun musclesBytes(body: Body): Long? = musclesEntry(body)?.size
    override fun musclesInstalled(body: Body): Boolean = installedFile(musclesEntry(body)) != null

    override fun musclesProgress(): Flow<H3dProgress> =
        runCatching { progressOf(WorkManager.getInstance(app), WORK_MUSCLES, { storageLow(dir) }, { batteryLow(app) }) }.getOrElse { flowOf(H3dProgress(H3dProgress.State.IDLE)) }
            .catch { emit(H3dProgress(H3dProgress.State.IDLE)) }

    override fun downloadMuscles(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {
        if (musclesEntry(body) == null) return
        setHeld(HELD_MUSCLES, false)
        enqueue(WORK_MUSCLES, body, muscles = true, wifiOnly, mobileDataOnce, auto = false, ExistingWorkPolicy.REPLACE)
    }

    /**
     * Queues [body]'s body (with the light) or muscles download. It waits for Wi-Fi when Wi-Fi only is on or Android's
     * Data Saver is on, unless [mobileDataOnce] (the card's "Use mobile data this time"). [auto]: started by the
     * automatic set (counts against the daily budget, and also waits for a battery that isn't low).
     */
    internal fun enqueue(work: String, body: Body, muscles: Boolean, wifiOnly: Boolean, mobileDataOnce: Boolean, auto: Boolean, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<Human3dWorker>()
            .setInputData(workDataOf(
                Human3dWorker.KEY_BODY to body.name,
                Human3dWorker.KEY_KIND to (if (muscles) Human3dWorker.KIND_MUSCLES else null),
                Human3dWorker.KEY_AUTO to auto,
            ))
            .addTag(TAG_BODY + body.name)
            .apply { if (auto) addTag(TAG_AUTO) }
            .setConstraints(constraints(wifiOnly, dataSaver(app), mobileDataOnce, auto))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(work, policy, request)
    }

    /**
     * The automatic set for [s] (P1, plan §6.1): the chosen body (D2: on a new install the preselected body is chosen
     * on the first app open, [ContentSync]) with its light and move files, then its muscles pack, each queued only when
     * missing and not already queued. Nothing when
     * automatic downloads are off or no body was chosen yet. After a failed safety check (a file that didn't match its
     * pin) it waits for a tap ([manual]) instead of fetching the same bad bytes on every app open, and it stays inside
     * the daily budget. A download the user cancelled on a card waits for a tap too (U-S1). First the switches reach
     * work already queued ([applyToQueued]). Call off the main thread.
     */
    override fun ensureAuto(s: Human3dSettings, manual: Boolean) = ensureAuto(s, manual, System.currentTimeMillis())

    fun ensureAuto(s: Human3dSettings, manual: Boolean, now: Long) {
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull()
        if (wm != null) applyToQueued(wm, s)
        if (!s.autoDownload && !manual) return
        val body = s.body ?: return
        if (manual) clearHeld()
        invalidate()
        wm ?: return
        fun lastOf(work: String): WorkInfo? = runCatching { wm.getWorkInfosForUniqueWork(work).get().lastOrNull() }.getOrNull()
        fun pending(i: WorkInfo?) = i != null && !i.state.isFinished
        fun badCheck(i: WorkInfo?) = i?.state == WorkInfo.State.FAILED && i.outputData.getString(Human3dWorker.KEY_ERROR)?.startsWith("bad") == true
        val budget = Human3dPacks.syncState(app).budgetLeft(now)
        // the body set (body, light, then each move file it plays that isn't here yet: R-B1, M1)
        if (!installed(body) || movesMissingBytes(body) > 0) {
            val i = lastOf(WORK)
            val bytes = downloadBytes(body) ?: return
            if (pending(i) || (!manual && (badCheck(i) || held(HELD_BODY) || bytes > budget))) return
            enqueue(WORK, body, muscles = false, s.wifiOnly, mobileDataOnce = false, auto = !manual, ExistingWorkPolicy.KEEP)
        } else if (musclesAvailable(body) && !musclesInstalled(body)) {
            val i = lastOf(WORK_MUSCLES)
            val bytes = musclesBytes(body) ?: return
            if (pending(i) || (!manual && (badCheck(i) || held(HELD_MUSCLES) || bytes > budget))) return
            enqueue(WORK_MUSCLES, body, muscles = true, s.wifiOnly, mobileDataOnce = false, auto = !manual, ExistingWorkPolicy.KEEP)
        }
    }

    /**
     * The download switches reach work already queued: with Automatic 3D downloads off, what the automatic set queued
     * is cancelled (C-B1: no automatic connection at all); a download still waiting for a network that Wi-Fi only (or
     * Data Saver) no longer asks for is queued again with the network asked for now (C-S1). A tapped download is only
     * ever let go sooner (its "Use mobile data this time" stays), never held back more. Running work keeps going.
     */
    internal fun applyToQueued(wm: WorkManager, s: Human3dSettings) {
        val saver = dataSaver(app)
        for (work in listOf(WORK, WORK_MUSCLES)) {
            val i = runCatching { wm.getWorkInfosForUniqueWork(work).get().lastOrNull() }.getOrNull() ?: continue
            if (i.state.isFinished) continue
            val auto = TAG_AUTO in i.tags
            if (auto && !s.autoDownload) {
                runCatching { wm.cancelUniqueWork(work) }
                continue
            }
            if (i.state != WorkInfo.State.ENQUEUED) continue
            val body = bodyOf(i) ?: continue
            val want = constraints(s.wifiOnly, saver, mobileDataOnce = false, auto = auto).requiredNetworkType
            val have = i.constraints.requiredNetworkType
            if (want != have && (auto || want == NetworkType.CONNECTED)) {
                enqueue(work, body, muscles = work == WORK_MUSCLES, s.wifiOnly, mobileDataOnce = false, auto = auto, ExistingWorkPolicy.REPLACE)
            }
        }
    }

    override suspend fun applySwitches(s: Human3dSettings) = withContext(Dispatchers.IO) {
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return@withContext
        // the index check is automatic too (Check now is hidden while automatic downloads are off)
        if (!s.autoDownload) runCatching { wm.cancelUniqueWork(ContentSync.WORK) }
        ensureAuto(s, manual = false)
        // on: the index check too, when it is due (as on an app open)
        if (s.autoDownload) ContentSync.onAppOpen(app)
    }

    /**
     * Deletes 3D files no longer needed (P1, plan §6.4): every installed version that isn't the current pin of the
     * light, the chosen body or its muscles (a superseded file once its replacement is in, the other body after a
     * switch). While the chosen body isn't installed yet, the other body's current files stay (it keeps working until
     * the new one is in); with no body chosen nothing is deleted. Then any file in the folder that no entry names. It
     * runs under the install lock, so never during an install; loaded views hold their data in memory.
     */
    suspend fun gc(s: Human3dSettings) = withContext(Dispatchers.IO) {
        val chosen = s.body ?: return@withContext
        installLock.withLock {
            // in = the body and the light (R-B1: a move still on its way is no reason to keep the other body)
            val chosenIn = installedFile(bodyEntry(chosen), fresh = true) != null && installedFile(probeEntry(), fresh = true) != null
            val keep = keepSet(chosen, chosenIn)
            for (e in installedPacks.entries().filter { it.id.startsWith("h3d-") }) {
                if ((baseId(e.id) to e.sha256.lowercase()) !in keep) installedPacks.remove(e.id)
            }
            val named = installedPacks.entries().map { it.file }.toSet()
            dir.listFiles().orEmpty().filter { it.isFile && it.name != InstalledPacks.FILE && !it.name.endsWith(".tmp") && it.name !in named }
                .forEach { it.delete() }
        }
        invalidate()
    }

    /** (pack id, SHA-256) pairs [gc] keeps. */
    internal fun keepSet(chosen: Body, chosenInstalled: Boolean): Set<Pair<String, String>> {
        val bodies = if (chosenInstalled) listOf(chosen) else Body.entries
        return (listOfNotNull(probeEntry()) + bodies.flatMap { listOfNotNull(bodyEntry(it), musclesEntry(it)) + moveEntries(it) })
            .map { baseId(it.id) to it.sha256.lowercase() }.toSet()
    }

    /** The card's Cancel: stops the muscles download, and the automatic set leaves it until a tap (U-S1). */
    override fun cancelMuscles() {
        setHeld(HELD_MUSCLES, true)
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK_MUSCLES) }
    }

    override suspend fun discardMuscles(body: Body) {
        musclesCache = null; musclesUsers = 0
        val e = musclesEntry(body) ?: return
        withContext(Dispatchers.IO) {
            installLock.withLock { removeAllOf(e) }
            invalidate()
        }
    }

    /** Forgets every installed version of [e]'s pack and deletes its files. */
    private fun removeAllOf(e: PackEntry) {
        val base = baseId(e.id)
        installedPacks.entries().filter { baseId(it.id) == base }.forEach { installedPacks.remove(it.id) }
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
        try { loadMusclesOnce(body, lod) } catch (_: Gone) { loadMusclesOnce(body, lod) }
    }

    private fun loadMusclesOnce(body: Body, lod: Int): KMuscles {
        val key = "${body.sex}$lod"
        musclesCache?.takeIf { it.first == key }?.second?.get()?.let { return it }
        val mm = muscles ?: throw IOException("no muscles packs in this build")
        val hb = manifest?.bodies?.get(body.sex) ?: throw IOException("no body pins")
        if (!mm.fits(body.sex, hb)) throw IOException("muscles not bound to this body")
        val zip = installedFile(musclesEntry(body), fresh = true) ?: throw IOException("muscles not installed")
        val b = mm.bodies.getValue(body.sex)
        // fits() ties every body LOD to its own muscles LOD: never hand a LOD0 pack to a LOD1 body (S8)
        val pin = b.lods.getOrNull(lod) ?: throw IOException("no muscles for LOD $lod")
        val bytes = opening(zip) { ZipFile(zip).use { z -> z.bytes(pin.file) } }
        mm.verify(pin, bytes)
        return KMuscles.read(bytes).also { musclesCache = key to SoftReference(it) }
    }

    fun probeEntry(m: Human3dManifest? = manifest): PackEntry? {
        m ?: return null
        return keyed(PackEntry(id = PROBE_ID, version = Human3dManifest.VERSION, file = m.probe.file, size = m.probe.bytes,
            sha256 = m.probe.sha256, licence = "CC0-1.0", urls = m.probe.urls))
    }

    /** The installed file of [e]: an entry of the same pack (its id, or its pre-P1 plain id) with [e]'s SHA-256. */
    internal fun installedFile(e: PackEntry?, fresh: Boolean = false): File? {
        e ?: return null
        val base = baseId(e.id)
        val list = if (fresh) installedPacks.entries().filter { it.id.startsWith("h3d-") } else h3dEntries()
        val have = list.firstOrNull { baseId(it.id) == base && it.sha256.equals(e.sha256, ignoreCase = true) } ?: return null
        return File(dir, have.file).takeIf { it.isFile }
    }

    /** Some version of [e]'s pack is installed (an older one counts: the sync updates it). */
    internal fun hasAnyVersion(e: PackEntry): Boolean = installedPacks.entries().any { baseId(it.id) == baseId(e.id) }

    override fun available(): Boolean = manifest != null

    /** What a [download] of [body] still fetches: its pack, the studio light and its moves (P2), each only if missing. */
    override fun downloadBytes(body: Body): Long? {
        val b = bodyEntry(body) ?: return null
        val p = probeEntry() ?: return null
        return (listOf(b, p) + moveEntries(body)).filter { installedFile(it) == null }.sumOf { it.size }
    }

    /**
     * The body and the studio light are in (R-B1: its moves are not part of this; each move plays once its own file is
     * in, so a newer index that lists one more move never takes the others out of 3D).
     */
    override fun installed(body: Body): Boolean =
        installedFile(bodyEntry(body)) != null && installedFile(probeEntry()) != null

    override fun installedBytes(): Long = h3dEntries().sumOf { it.size }

    override fun progress(): Flow<H3dProgress> =
        runCatching { progressOf(WorkManager.getInstance(app), WORK, { storageLow(dir) }, { batteryLow(app) }) }.getOrElse { flowOf(H3dProgress(H3dProgress.State.IDLE)) }
            .catch { emit(H3dProgress(H3dProgress.State.IDLE)) }

    override fun download(body: Body, wifiOnly: Boolean, mobileDataOnce: Boolean) {
        if (bodyEntry(body) == null) return
        setHeld(HELD_BODY, false)
        enqueue(WORK, body, muscles = false, wifiOnly, mobileDataOnce, auto = false, ExistingWorkPolicy.REPLACE)
    }

    /** Android's Data Saver is on for this app (automatic downloads then wait for Wi-Fi). */
    override fun dataSaverOn(): Boolean = dataSaver(app)

    override fun canCheck(): Boolean = runCatching { ContentIndexes.get(app).canUpdate }.getOrDefault(false)

    override suspend fun checkNow(): CheckResult = ContentSync.checkNowAndWait(app)

    override fun lastChecked(): Long = syncState(app).read().lastOk

    /** The card's Cancel: stops the body download, and the automatic set leaves it until a tap (U-S1). */
    override fun cancel() {
        setHeld(HELD_BODY, true)
        // WorkManager isn't set up in some test processes; nothing can be running there
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(WORK) }
    }

    /**
     * Delete in Settings: cancels both downloads and the index check (C-S3: a check that already passed its start sees
     * the removal under the install lock and installs nothing). No hold: the body is asked again on the next 3D open.
     */
    private fun cancelAll() {
        runCatching {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork(WORK); wm.cancelUniqueWork(WORK_MUSCLES); wm.cancelUniqueWork(ContentSync.WORK)
        }
        clearHeld()
    }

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
        synchronized(moveCache) { moveCache.clear() }
    }

    override suspend fun discard(body: Body) {
        val e = bodyEntry(body) ?: return
        // its moves and prop too (P2): a bad move file is fetched again with the body
        val moves = moveEntries(body)
        withContext(Dispatchers.IO) {
            installLock.withLock { removeAllOf(e); moves.forEach { removeAllOf(it) } }
            invalidate()
        }
        cache = null
    }

    internal fun removals(): Int = removals.get()

    @Volatile private var cache: Pair<String, HumanRenderer.Assets>? = null

    /**
     * A file this load resolved was deleted before it was opened: the sync committed newer pins and [gc] removed the
     * old version meanwhile (C-S4). Not a bad pack: the load resolves again.
     */
    private class Gone(cause: IOException) : IOException("file replaced while loading", cause)

    /** Runs [open] on [files]; a failure after one of them vanished is [Gone]. */
    private inline fun <T> opening(vararg files: File, open: () -> T): T {
        beforeOpen?.let { hook -> files.forEach(hook) }
        return try {
            open()
        } catch (e: IOException) {
            if (files.any { !it.isFile }) throw Gone(e) else throw e
        }
    }

    override suspend fun load(body: Body, lod: Int): HumanRenderer.Assets = withContext(Dispatchers.IO) {
        try { loadOnce(body, lod) } catch (_: Gone) { loadOnce(body, lod) }
    }

    private fun loadOnce(body: Body, lod: Int): HumanRenderer.Assets {
        // the prop counts in the key: assets read before the dumbbell arrived are read again once it is in
        val key = "${body.sex}$lod:" + (moveEntries(body).firstOrNull { baseId(it.id).startsWith("h3d-prop-") }?.let { installedFile(it)?.name } ?: "-")
        cache?.takeIf { it.first == key }?.let { return it.second }
        val m = manifest ?: throw IOException("no 3D packs in this build")
        val zip = installedFile(bodyEntry(body), fresh = true) ?: throw IOException("body not installed")
        val probe = installedFile(probeEntry(), fresh = true) ?: throw IOException("studio light not installed")
        val b = m.bodies.getValue(body.sex)
        val pin = b.lods.getOrNull(lod) ?: b.lods.first()
        val prop = propFor(body)
        return opening(zip, probe) { readAssets(body, lod, m, b, pin, zip, probe, prop) }.also { cache = key to it }
    }

    private fun readAssets(
        body: Body, lod: Int, m: Human3dManifest, b: Human3dManifest.Body, pin: Human3dManifest.Lod, zip: File, probe: File, prop: KProp?,
    ): HumanRenderer.Assets {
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
                prop = prop,
            )
        }
        return assets
    }

    /**
     * Checks a downloaded body zip before it is installed: only plain entry names, and every LOD, part (eyes, hair)
     * and map (albedo, skin mask, eyes, hair) the manifest pins present with its SHA-256 and readable. A probe file
     * must parse.
     */
    fun validate(entry: PackEntry, file: File, m0: Human3dManifest? = manifest, mm: MusclesManifest? = muscles): Boolean {
        val id = baseId(entry.id)
        if (id == PROBE_ID) return runCatching { StudioProbe.read(file.readBytes()) }.isSuccess
        if (id.startsWith("h3d-muscles-")) return validateMuscles(id, file, mm)
        // P2: a baked move must read and be bound to its body LOD's mesh; a prop mesh must read
        if (id.startsWith("h3d-move-")) return runCatching {
            val mv = KMove.read(file.readBytes(), id)
            val pins = m0?.bodies?.values?.flatMap { it.lods }?.map { it.sha256 }.orEmpty()
            mv.rig in pins
        }.getOrDefault(false)
        if (id.startsWith("h3d-prop-")) return runCatching { KProp.read(file.readBytes()) }.isSuccess
        val m = m0 ?: return false
        val body = Body.entries.firstOrNull { "h3d-body-${it.sex}" == id } ?: return false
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
    private fun validateMuscles(id: String, file: File, mm: MusclesManifest?): Boolean {
        mm ?: return false
        val body = Body.entries.firstOrNull { "h3d-muscles-${it.sex}" == id } ?: return false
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
        const val MUSCLES_LICENCE = "LICENSE-CC-BY-SA-4.0.txt"
        const val MUSCLES_ATTRIBUTION = "ATTRIBUTION.md"
        const val PROBE_ID = "h3d-probe"
        const val ALBEDO = "albedo.ktx"
        const val SKIN_MASK = "skinmask.ktx"
        const val NORMAL_MAP = "normal.ktx"
        const val AO_MAP = "ao.ktx"
        /** The work's tag that names its body: this plus [Body.name]. */
        const val TAG_BODY = "h3d-body:"
        /** The tag of work the automatic set queued (P1): the switches reach it ([applyToQueued]). */
        const val TAG_AUTO = "h3d-auto"
        internal const val HELD_BODY = "body"
        /** Parsed moves kept in memory ([cachedMove]). */
        private const val MOVE_CACHE = 8
        internal const val HELD_MUSCLES = "muscles"

        /** The body a queued download fetches, from its tag. */
        internal fun bodyOf(info: WorkInfo): Body? =
            info.tags.firstNotNullOfOrNull { t -> if (t.startsWith(TAG_BODY)) Body.entries.firstOrNull { it.name == t.removePrefix(TAG_BODY) } else null }

        private val SHA_SUFFIX = Regex("-[0-9a-f]{12}$")

        /** A pack's id without its version suffix ("h3d-body-f-0123456789ab" -> "h3d-body-f"). */
        internal fun baseId(id: String): String = id.replace(SHA_SUFFIX, "")

        /** [e] with its SHA-256's first 12 hex digits in its id and installed file name (P1). */
        internal fun keyed(e: PackEntry): PackEntry {
            val h = e.sha256.lowercase().take(12)
            return e.copy(id = "${e.id}-$h", file = "$h-${e.file}")
        }

        /**
         * The network a download waits for: Wi-Fi (unmetered) when Wi-Fi only is on or Data Saver is on, unless the
         * user chose mobile data this once; always storage that isn't low; automatic runs also a battery that isn't low.
         */
        internal fun constraints(wifiOnly: Boolean, dataSaver: Boolean, mobileDataOnce: Boolean, auto: Boolean): Constraints =
            Constraints.Builder()
                .setRequiredNetworkType(if ((wifiOnly || dataSaver) && !mobileDataOnce) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .setRequiresBatteryNotLow(auto)
                .build()

        /** Data Saver on for this app (RESTRICT_BACKGROUND_STATUS_ENABLED); tests replace it. */
        @Volatile var dataSaver: (Context) -> Boolean = { ctx ->
            runCatching {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                cm.restrictBackgroundStatus == android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            }.getOrDefault(false)
        }

        @Volatile private var state: app.klabs.kinetry.core.packs.ContentSyncState? = null

        /** The sync's throttle and byte budget (`noBackupFilesDir/content/sync`). */
        fun syncState(context: Context): app.klabs.kinetry.core.packs.ContentSyncState =
            state ?: synchronized(this) {
                state ?: app.klabs.kinetry.core.packs.ContentSyncState(File(context.applicationContext.noBackupFilesDir, "content/sync")).also { state = it }
            }

        /** Tests: a fresh throttle file. */
        fun setSyncStateForTest(s: app.klabs.kinetry.core.packs.ContentSyncState?) { state = s }

        @Volatile private var instance: Human3dPacks? = null

        fun get(context: Context): Human3dPacks =
            instance ?: synchronized(this) { instance ?: Human3dPacks(context.applicationContext).also { instance = it } }

        /** Tests: replace the instance. */
        fun setForTest(p: Human3dPacks?) { instance = p }

        /** The URL guard's state; the downloader refuses unless INSTALLED. Tests replace it. */
        @Volatile var guardState: () -> NetGuard.State = { NetGuard.state }

        /** The download client (User-Agent `Kinetry`, no app version: plan §6.6); tests replace it. */
        @Volatile var fetcherFactory: (Context) -> Fetcher = { SafeHttp.noVersion() }

        internal fun progressOf(
            wm: WorkManager, work: String = WORK, storageLow: () -> Boolean = { false }, batteryLow: () -> Boolean = { false },
        ): Flow<H3dProgress> =
            wm.getWorkInfosForUniqueWorkFlow(work).map { infos ->
                val info = infos.lastOrNull() ?: return@map H3dProgress(H3dProgress.State.IDLE)
                progressOf(info, storageLow(), batteryLow = info.state == WorkInfo.State.ENQUEUED && info.constraints.requiresBatteryNotLow() && batteryLow())
            }

        internal fun progressOf(info: WorkInfo, storageLow: Boolean, batteryLow: Boolean = false): H3dProgress {
            val done = info.progress.getLong(Human3dWorker.KEY_DONE, 0)
            val total = info.progress.getLong(Human3dWorker.KEY_TOTAL, 0)
            val body = bodyOf(info)
            return when (info.state) {
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                    // why it waits: the storage hold first (it holds whatever the network), then the battery hold of
                    // an automatic download (C-S2), then Wi-Fi only, else any connection (none now, or the backoff
                    // after a dropped one)
                    val wait = when {
                        storageLow -> H3dWait.SPACE
                        batteryLow && info.constraints.requiresBatteryNotLow() -> H3dWait.BATTERY
                        info.constraints.requiredNetworkType == NetworkType.UNMETERED && info.runAttemptCount == 0 -> H3dWait.WIFI
                        else -> H3dWait.CONNECTION
                    }
                    H3dProgress(H3dProgress.State.WAITING, done, total, wait = wait, body = body)
                }
                WorkInfo.State.RUNNING -> H3dProgress(H3dProgress.State.RUNNING, done, total, body = body)
                WorkInfo.State.SUCCEEDED -> H3dProgress(H3dProgress.State.DONE, total, total, body = body)
                WorkInfo.State.FAILED -> {
                    val e = info.outputData.getString(Human3dWorker.KEY_ERROR)
                    // Delete during a download, or an automatic download stopped by the switch or a Cancel: nothing
                    // failed, the card starts over
                    if (e != null && (e.startsWith("removed") || e.startsWith(Human3dWorker.ERROR_OFF))) H3dProgress(H3dProgress.State.IDLE)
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
        /**
         * The battery is low as WorkManager's battery-not-low hold sees it (charge at most 15 %, status known); tests
         * replace it.
         */
        @Volatile var batteryLow: (Context) -> Boolean = { ctx ->
            runCatching {
                val i = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return@runCatching false
                val status = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                status != android.os.BatteryManager.BATTERY_STATUS_UNKNOWN && level >= 0 && scale > 0 && level.toFloat() / scale <= 0.15f
            }.getOrDefault(false)
        }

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
 * Downloads the studio light (if missing) and one body pack, or one muscles pack. Started by a tap
 * ([Human3dPacks.download]) or by the automatic set ([Human3dPacks.ensureAuto], P1). After an install it queues the
 * rest of the automatic set (the muscles after the body) and deletes files no longer needed ([Human3dPacks.gc]).
 * No periodic work.
 */
class Human3dWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val packs = Human3dPacks.get(applicationContext)
        val body = inputData.getString(KEY_BODY)?.let { v -> Body.entries.firstOrNull { it.name == v } }
            ?: return Result.failure(workDataOf(KEY_ERROR to "no body"))
        val muscles = inputData.getString(KEY_KIND) == KIND_MUSCLES
        // P2: the body's baked moves (and the dumbbell) come first with the body: they are tiny, and the view needs them
        val entries = if (muscles) listOfNotNull(packs.musclesEntry(body))
            else packs.moveEntries(body) + listOfNotNull(packs.probeEntry(), packs.bodyEntry(body))
        if (muscles && entries.size != 1 || !muscles && (packs.probeEntry() == null || packs.bodyEntry(body) == null)) {
            return Result.failure(workDataOf(KEY_ERROR to "no packs in this build"))
        }
        // only what isn't here yet: an upgrade that fetches the moves for a body already in starts at 0 % (P2 nit)
        val todo = entries.filter { packs.installedFile(it, fresh = true) == null }
        val total = todo.sumOf { it.size }
        val auto = inputData.getBoolean(KEY_AUTO, false)
        if (auto) {
            // C-B1: queued by the automatic set, which the user has since turned off (or cancelled on the card): no
            // connection at all
            val on = runCatching { Human3dSettingsStore.get(applicationContext).settings.first().autoDownload }.getOrDefault(false)
            if (!on || packs.held(if (muscles) Human3dPacks.HELD_MUSCLES else Human3dPacks.HELD_BODY)) {
                return Result.failure(workDataOf(KEY_ERROR to ERROR_OFF))
            }
        }
        val removalsAtStart = packs.removals()
        val downloader = PackDownloader(
            Human3dPacks.fetcherFactory(applicationContext), packs.dir, packs.tmpDir, Human3dPacks.guardState, installed = packs.installedPacks,
        )
        var before = 0L
        var lastReport = 0L
        return try {
            packs.installLock.withLock {
                for (e in todo) {
                    if (packs.removals() != removalsAtStart) return@withLock Result.failure(workDataOf(KEY_ERROR to "removed"))
                    if (packs.installedFile(e, fresh = true) == null) {
                        if (auto) Human3dPacks.syncState(applicationContext).spend(e.size, System.currentTimeMillis())
                        downloader.install(
                            e, e.version,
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
            }.also { if (it is Result.Success) afterInstall(packs) }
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

    /** The rest of the automatic set (the muscles after the body), then the files no longer needed. */
    private suspend fun afterInstall(packs: Human3dPacks) {
        runCatching {
            val s = Human3dSettingsStore.get(applicationContext).settings.first()
            packs.ensureAuto(s, manual = false)
            packs.gc(s)
        }
    }

    companion object {
        /** True: queued by the automatic set (its bytes count against the daily budget). */
        const val KEY_AUTO = "auto"
        const val KEY_BODY = "body"
        /** "muscles": the body's muscles pack (M4); none: the body pack and the studio light. */
        const val KEY_KIND = "kind"
        const val KIND_MUSCLES = "muscles"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        /** The automatic download was stopped before it connected (switch off, or a Cancel): the card starts over. */
        const val ERROR_OFF = "off"
        const val MAX_ATTEMPTS = 10
    }
}
