package app.klabs.kinetry.diet.data.pack

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import app.klabs.kinetry.diet.BuildConfig
import app.klabs.kinetry.net.DataManifest
import app.klabs.kinetry.net.InstalledPacks
import app.klabs.kinetry.net.PackEntry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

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
 * - a pack is opened in place with `journalMode(TRUNCATE)`, then `PRAGMA query_only = 1` (and
 *   `trusted_schema = OFF` on Android 11+), and only when its identity hash is the one compiled into this app;
 * - a new file is checked by [validate] (`quick_check`, user_version, identity hash) before it is swapped in.
 */
class PackManager(context: Context, private val manifestSource: () -> DataManifest? = { bundledManifest(context) }) {
    private val app = context.applicationContext
    val packsDir = File(app.noBackupFilesDir, "diet/packs")
    val tmpDir = File(app.noBackupFilesDir, "diet/tmp")
    val installed = InstalledPacks(packsDir)

    private val lock = Mutex()
    private var food: Pair<String, FoodPackDatabase>? = null
    private var barcode: Pair<String, BarcodePackDatabase>? = null

    val manifest: DataManifest? by lazy { manifestSource() }

    /** The manifest entry this app can install for [kind], or null (no data published yet, or a mismatch). */
    fun entry(kind: PackKind): PackEntry? {
        if (kind.identityHash.isEmpty()) return null
        return manifest?.entryFor(kind.id, kind.identityHash, BuildConfig.DIET_DATA_COMPAT)
    }

    /** True when [kind]'s file is installed and was built for this app's schema. */
    fun isInstalled(kind: PackKind): Boolean = usableFile(kind) != null

    private fun usableFile(kind: PackKind): File? {
        val e = installed.entry(kind.id) ?: return null
        if (kind.identityHash.isEmpty() || e.roomIdentityHash != kind.identityHash) return null
        return File(packsDir, e.file)
    }

    suspend fun foodDb(): FoodPackDatabase? = lock.withLock {
        val f = usableFile(PackKind.FOOD_BASE) ?: run { food?.second?.close(); food = null; return null }
        food?.let { (path, db) -> if (path == f.path) return db else db.close() }
        open(f, FoodPackDatabase::class.java).also { food = f.path to it }
    }

    suspend fun barcodeDb(): BarcodePackDatabase? = lock.withLock {
        val f = usableFile(PackKind.BARCODE_IN) ?: run { barcode?.second?.close(); barcode = null; return null }
        barcode?.let { (path, db) -> if (path == f.path) return db else db.close() }
        open(f, BarcodePackDatabase::class.java).also { barcode = f.path to it }
    }

    /** Closes [kind]'s database, so the next call opens the newly installed file. */
    suspend fun close(kind: PackKind) = lock.withLock {
        when (kind) {
            PackKind.FOOD_BASE -> { food?.second?.close(); food = null }
            PackKind.BARCODE_IN -> { barcode?.second?.close(); barcode = null }
        }
    }

    /** Settings → Downloads → Remove: closes the database and deletes the file. History keeps its copies. */
    suspend fun remove(kind: PackKind) {
        close(kind)
        installed.remove(kind.id)
    }

    private fun <T : RoomDatabase> open(file: File, klass: Class<T>): T =
        Room.databaseBuilder(app, klass, file.absolutePath)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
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
        }
    }

    private object ReadOnlyCallback : RoomDatabase.Callback() {
        override fun onOpen(db: SupportSQLiteDatabase) {
            db.query("PRAGMA query_only = 1").close()
            if (Build.VERSION.SDK_INT >= 30) db.query("PRAGMA trusted_schema = OFF").close()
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
