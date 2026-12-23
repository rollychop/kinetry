package app.klabs.kinetry.diet.data.pack

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.klabs.kinetry.diet.BuildConfig
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The packs this app knows: id, Room class, the identity hash it was compiled with and its schema version. */
enum class PackKind(val id: String, val identityHash: String, val schemaVersion: Int) {
    FOOD_BASE("food-base", BuildConfig.FOOD_PACK_IDENTITY, 1),
    BARCODE_IN("food-barcode-in", BuildConfig.BARCODE_PACK_IDENTITY, 1);

    companion object {
        fun of(id: String): PackKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Owns the pack files in `noBackupFilesDir/diet/packs` (never backed up) and their read-only Room databases
 * (docs/diet-plan.md §6.2, §7):
 * - which packs are installed comes from [InstalledPacks] (files on disk), never from settings;
 * - the manifest is the one bundled in the APK, checked against [DataPins]; nothing is fetched to read it;
 * - a pack is opened in place with `NO_LOCALIZED_COLLATORS` (so Android never writes its locale into the file)
 *   and `journalMode(TRUNCATE)`, then `PRAGMA query_only = 1` (and `trusted_schema = OFF` where SQLite has it),
 *   and only when its identity hash is the one compiled into this app;
 * - a new file is checked by [validate] (`quick_check`, user_version, identity hash) before it is swapped in;
 * - queries run inside [withFoodDb] / [withBarcodeDb], which hold a read lock, and [close] / [remove] take the
 *   write lock, so a database is never closed under a running query;
 * - [installLock] is held by the download worker while it installs and by [remove], and [removals] tells a
 *   worker that a Remove happened since it started, so a finished download never puts a removed pack back.
 */
class PackManager(context: Context, private val manifestSource: () -> DataManifest? = { bundledManifest(context) }) {
    private val app = context.applicationContext
    val packsDir = File(app.noBackupFilesDir, "diet/packs")
    val tmpDir = File(app.noBackupFilesDir, "diet/tmp")
    val installed = InstalledPacks(packsDir)

    private val lock = Mutex()
    private var food: Pair<String, FoodPackDatabase>? = null
    private var barcode: Pair<String, BarcodePackDatabase>? = null
    /** Databases whose file changed while readers held them; closed by [close] / [remove] under the write lock. */
    private val retired = PackKind.entries.associateWith { mutableListOf<RoomDatabase>() }
    private val rw = PackKind.entries.associateWith { ReadWriteLock() }
    private val installLocks = PackKind.entries.associateWith { Mutex() }
    private val removalCounts = PackKind.entries.associateWith { AtomicInteger() }

    val manifest: DataManifest? by lazy { manifestSource() }

    /** The manifest entry this app can install for [kind], or null (no data published yet, or a mismatch). */
    fun entry(kind: PackKind): PackEntry? {
        if (kind.identityHash.isEmpty()) return null
        return manifest?.entryFor(kind.id, kind.identityHash, BuildConfig.DIET_DATA_COMPAT)
    }

    /** True when [kind]'s file is installed and was built for this app's schema. Reads a small file: call off Main. */
    fun isInstalled(kind: PackKind): Boolean = usableFile(kind) != null

    private fun usableFile(kind: PackKind): File? {
        val e = installed.entry(kind.id) ?: return null
        if (kind.identityHash.isEmpty() || e.roomIdentityHash != kind.identityHash) return null
        return File(packsDir, e.file)
    }

    /**
     * Runs [block] with the food database, or returns null when no usable pack is installed. The read lock is
     * taken, held and released on [Dispatchers.IO]: a caller on Main never holds it while waiting to be resumed
     * on Main, so a close() that blocks Main (a test's runBlocking) can't wait forever for its release.
     */
    suspend fun <R> withFoodDb(block: suspend (FoodPackDatabase) -> R): R? = withContext(Dispatchers.IO) {
        rw.getValue(PackKind.FOOD_BASE).read { foodDbLocked()?.let { block(it) } }
    }

    /** Runs [block] with the barcode database, or returns null when no usable pack is installed (see [withFoodDb]). */
    suspend fun <R> withBarcodeDb(block: suspend (BarcodePackDatabase) -> R): R? = withContext(Dispatchers.IO) {
        rw.getValue(PackKind.BARCODE_IN).read { barcodeDbLocked()?.let { block(it) } }
    }

    /** The open food database (tests). Production code uses [withFoodDb], so a swap can't close it under a query. */
    suspend fun foodDb(): FoodPackDatabase? = foodDbLocked()

    /** The open barcode database (tests). Production code uses [withBarcodeDb]. */
    suspend fun barcodeDb(): BarcodePackDatabase? = barcodeDbLocked()

    private suspend fun foodDbLocked(): FoodPackDatabase? = withContext(Dispatchers.IO) {
        lock.withLock {
            // Under the read lock other queries may still be running on the open database, so a database whose
            // file was swapped or removed is never closed here: it is retired, and close(kind) / remove(kind)
            // close it under the write lock, once those queries have ended.
            val f = usableFile(PackKind.FOOD_BASE)
            food?.let { (path, db) -> if (path == f?.path) return@withLock db else retired.getValue(PackKind.FOOD_BASE).add(db) }
            food = null
            if (f == null) return@withLock null
            open(f, FoodPackDatabase::class.java).also { food = f.path to it }
        }
    }

    private suspend fun barcodeDbLocked(): BarcodePackDatabase? = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = usableFile(PackKind.BARCODE_IN) // never closed under the read lock (see foodDbLocked)
            barcode?.let { (path, db) -> if (path == f?.path) return@withLock db else retired.getValue(PackKind.BARCODE_IN).add(db) }
            barcode = null
            if (f == null) return@withLock null
            open(f, BarcodePackDatabase::class.java).also { barcode = f.path to it }
        }
    }

    /** Closes [kind]'s database once no query is using it, so the next call opens the newly installed file. */
    suspend fun close(kind: PackKind) = withContext(Dispatchers.IO) { rw.getValue(kind).write { closeLocked(kind) } }

    private suspend fun closeLocked(kind: PackKind) = lock.withLock {
        retired.getValue(kind).apply { forEach { it.close() }; clear() }
        when (kind) {
            PackKind.FOOD_BASE -> { food?.second?.close(); food = null }
            PackKind.BARCODE_IN -> { barcode?.second?.close(); barcode = null }
        }
    }

    /** Held by the download worker while it installs [kind], and by [remove]. */
    fun installLock(kind: PackKind): Mutex = installLocks.getValue(kind)

    /** How many times [kind] was removed in this process; a worker compares it before and after its download. */
    fun removals(kind: PackKind): Int = removalCounts.getValue(kind).get()

    /**
     * Settings → Downloads → Remove: closes the database (after running queries end), forgets the pack,
     * deletes its file and every temporary file of it (`.part`, `.tmp`). History keeps its copies.
     * Callers cancel the download first ([DietPacks.remove]); waiting for [installLock] means a worker that
     * is finishing either completes before this (and is removed here) or sees [removals] changed and stops.
     */
    suspend fun remove(kind: PackKind) = withContext(Dispatchers.IO) {
        removalCounts.getValue(kind).incrementAndGet()
        installLock(kind).withLock {
            rw.getValue(kind).write {
                closeLocked(kind)
                withContext(Dispatchers.IO) {
                    installed.remove(kind.id)
                    deleteTemp { it.startsWith(kind.id + "-v") }
                }
            }
        }
    }

    /** Deletes temporary files no current manifest entry names (older versions' `.part` files, leftovers). */
    fun cleanStaleTemp() {
        val keep = manifest?.packs.orEmpty().flatMap { listOf(it.file + ".part", it.installedName + ".tmp") }.toSet()
        deleteTemp { it !in keep }
    }

    /** Deletes [kind]'s temporary files (a download that gave up starts again from zero next time). */
    fun deleteTemp(kind: PackKind) = deleteTemp { it.startsWith(kind.id + "-v") }

    private fun deleteTemp(which: (String) -> Boolean) {
        tmpDir.listFiles().orEmpty().filter { it.isFile && which(it.name) }.forEach { it.delete() }
    }

    private fun <T : RoomDatabase> open(file: File, klass: Class<T>): T =
        Room.databaseBuilder(app, klass, file.absolutePath)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
            .openHelperFactory(PackOpenHelper.Factory)
            .addCallback(ReadOnlyCallback)
            .build()

    /**
     * A downloaded file may replace [kind]'s pack only if SQLite's `quick_check` says "ok", its user_version is
     * the schema version and its `room_master_table` holds this app's identity hash. Run on the downloaded
     * temporary file, before it is moved into place.
     */
    fun validate(kind: PackKind, file: File): Boolean = problem(kind, file) == null

    /** Why [file] can't be [kind]'s pack, or null when it passes [validate]'s checks. */
    fun problem(kind: PackKind, file: File): String? {
        if (kind.identityHash.isEmpty()) return "no compiled identity hash"
        return try {
            // Read-write on the downloaded temp copy only: SQLite's quick_check runs FTS4's integrity check, which
            // is a write statement (it changes nothing, but a read-only connection refuses it). No locale table.
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                val check = db.rawQuery("PRAGMA quick_check", null).use { if (it.moveToFirst()) it.getString(0) else null }
                val version = db.rawQuery("PRAGMA user_version", null).use { if (it.moveToFirst()) it.getInt(0) else -1 }
                val hash = db.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null)
                    .use { if (it.moveToFirst()) it.getString(0) else null }
                when {
                    !check.equals("ok", ignoreCase = true) -> "quick_check: $check"
                    version != kind.schemaVersion -> "user_version $version"
                    hash != kind.identityHash -> "identity hash $hash"
                    else -> null
                }
            }
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            File(file.path + "-journal").delete()
        }
    }

    private object ReadOnlyCallback : RoomDatabase.Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            db.query("PRAGMA query_only = 1").close()
            // trusted_schema needs SQLite 3.31; Android 11 (API 30) ships 3.28, where it would be a silent no-op.
            if (Build.VERSION.SDK_INT >= 31) db.query("PRAGMA trusted_schema = OFF").close()
        }
    }

    companion object {
        const val MANIFEST_ASSET = "diet/manifest.json"

        /** The manifest in the APK, if it matches [DataPins]; null otherwise (and before data is published). */
        fun bundledManifest(context: Context): DataManifest? = runCatching {
            val bytes = context.assets.open(MANIFEST_ASSET).use { it.readBytes() }
            DataManifest.pinned(bytes, DataPins.MANIFEST_SHA256, DataPins.PACK_SHA256)
        }.getOrNull()
    }
}

/**
 * A small coroutine read-write lock: any number of readers, or one writer. A writer takes every permit, one
 * at a time under [writers], so two writers can't each hold half of them.
 */
internal class ReadWriteLock(private val permits: Int = 64) {
    private val sem = Semaphore(permits)
    private val writers = Mutex()

    suspend fun <R> read(block: suspend () -> R): R {
        sem.acquire()
        try { return block() } finally { sem.release() }
    }

    suspend fun <R> write(block: suspend () -> R): R = writers.withLock {
        var held = 0
        try {
            repeat(permits) { sem.acquire(); held++ }
            block()
        } finally {
            repeat(held) { sem.release() }
        }
    }
}

/**
 * Opens a pack the way Room's default helper does, but with [SQLiteDatabase.NO_LOCALIZED_COLLATORS], so Android
 * doesn't write the phone's locale into `android_metadata` (which would change the file away from its recorded
 * SHA-256 on any phone not set to en_US). The pack's user_version must already be Room's version: nothing is
 * created or migrated. If androidx.sqlite's wrapper class can't be reached, falls back to Room's own helper
 * (which still works; only the locale row may then change).
 */
internal class PackOpenHelper(private val config: SupportSQLiteOpenHelper.Configuration) : SupportSQLiteOpenHelper {
    private var db: SupportSQLiteDatabase? = null

    override val databaseName: String? get() = config.name
    override fun setWriteAheadLoggingEnabled(enabled: Boolean) = Unit
    override val writableDatabase: SupportSQLiteDatabase get() = open()
    override val readableDatabase: SupportSQLiteDatabase get() = open()

    @Synchronized
    private fun open(): SupportSQLiteDatabase {
        db?.let { if (it.isOpen) return it }
        val path = requireNotNull(config.name) { "a pack is opened from a file" }
        val raw = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        val wrapped = try {
            wrap(raw)
        } catch (e: Exception) {
            raw.close()
            throw e
        }
        try {
            config.callback.onConfigure(wrapped)
            check(raw.version == config.callback.version) { "pack user_version ${raw.version} != ${config.callback.version}" }
            config.callback.onOpen(wrapped)
        } catch (e: Exception) {
            raw.close()
            throw e
        }
        db = wrapped
        return wrapped
    }

    @Synchronized
    override fun close() {
        db?.close()
        db = null
    }

    object Factory : SupportSQLiteOpenHelper.Factory {
        private val fallback = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()

        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
            if (wrapper != null) PackOpenHelper(configuration) else fallback.create(configuration)
    }

    companion object {
        /** androidx.sqlite's own SupportSQLiteDatabase over a framework database (an internal class; kept by R8). */
        private val wrapper = runCatching {
            Class.forName("androidx.sqlite.db.framework.FrameworkSQLiteDatabase")
                .getDeclaredConstructor(SQLiteDatabase::class.java).apply { isAccessible = true }
        }.getOrNull()

        /** True when packs open without the locale write (the wrapper was found). Tests check it. */
        val noLocaleWrites: Boolean get() = wrapper != null

        private fun wrap(raw: SQLiteDatabase): SupportSQLiteDatabase = wrapper!!.newInstance(raw) as SupportSQLiteDatabase
    }
}
