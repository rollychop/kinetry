package app.klabs.kinetry.diet

import android.database.sqlite.SQLiteDatabase
import app.klabs.kinetry.diet.data.pack.PackKind
import app.klabs.kinetry.diet.data.search.FoodSearch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tester (D1): PackManager.validate/problem against broken files (truncated, corrupted pages, wrong
 * user_version, wrong or missing identity), and what happens when an installed pack goes bad or is removed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PackReaderRobustnessTest {
    private val context = RuntimeEnvironment.getApplication()
    private val packs = Fixtures.managerWithoutManifest(context)
    private val good = Fixtures.bytes("fixture-base.db")

    @After
    fun close() = runBlocking {
        packs.close(PackKind.FOOD_BASE)
        File(context.noBackupFilesDir, "diet").deleteRecursively()
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        Unit
    }

    private fun file(name: String, bytes: ByteArray) = File(context.cacheDir, name).apply { writeBytes(bytes) }

    /** Every row of food and portion, as text, read straight from SQLite. */
    private fun dump(f: File): String = SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        listOf("SELECT * FROM food ORDER BY id", "SELECT * FROM portion ORDER BY id", "SELECT rowid, * FROM food_fts WHERE food_fts MATCH 'dal*' ORDER BY rowid").joinToString("\n") { q ->
            db.rawQuery(q, null).use { c ->
                buildString { while (c.moveToNext()) { for (i in 0 until c.columnCount) append(c.getString(i)).append('|'); append('\n') } }
            }
        }
    }

    @Test
    fun theFixtureIsGood() {
        assertNull(packs.problem(PackKind.FOOD_BASE, file("good.db", good)))
    }

    @Test
    fun truncatedFilesAreRefusedWithoutThrowing() {
        for (n in listOf(0, 1, 15, 16, 99, 100, 101, 4095, 4096, 8192, good.size / 2, good.size - 4096)) {
            val f = file("cut-$n.db", good.copyOf(n))
            assertFalse(packs.validate(PackKind.FOOD_BASE, f), "truncated to $n bytes")
        }
        // Losing only trailing zero bytes of the last page reads the same (SQLite zero-fills a short read), so
        // quick_check may pass; the downloader's size and SHA-256 checks run before this and catch it anyway.
        val original = dump(file("orig.db", good))
        for (n in listOf(good.size - 1, good.size - 2)) {
            val f = file("cut-$n.db", good.copyOf(n))
            if (packs.validate(PackKind.FOOD_BASE, f)) assertEquals(original, dump(f), "truncated to $n passed but reads differently")
        }
    }

    @Test
    fun aCorruptHeaderIsRefused() {
        val b = good.copyOf().also { "Not a database!!".encodeToByteArray().copyInto(it) }
        assertFalse(packs.validate(PackKind.FOOD_BASE, file("hdr.db", b)))
        val ps = good.copyOf().also { it[16] = 0x13; it[17] = 0x37 } // nonsense page size
        assertFalse(packs.validate(PackKind.FOOD_BASE, file("ps.db", ps)))
    }

    @Test
    fun aCorruptedPageIsEitherRefusedOrHarmless() {
        // Overwrite each page in turn. quick_check must refuse the file, unless the page held nothing the app
        // reads (then every row and the FTS answers are unchanged).
        val pageSize = 4096
        val pages = good.size / pageSize
        val original = dump(file("orig.db", good))
        var refused = 0
        for (p in 1 until pages) { // page 0 holds the header, covered above
            for (fill in listOf(0xFF.toByte(), 0x00.toByte())) {
                val b = good.copyOf().also { java.util.Arrays.fill(it, p * pageSize, (p + 1) * pageSize, fill) }
                val f = file("page-$p-$fill.db", b)
                if (!packs.validate(PackKind.FOOD_BASE, f)) { refused++; continue }
                val after = runCatching { dump(f) }.getOrElse { "threw: $it" }
                assertEquals(original, after, "page $p filled with $fill passed quick_check but reads differently")
            }
        }
        assertTrue(refused > 0, "some corrupted pages are refused")
    }

    @Test
    fun wrongUserVersionIsRefused() {
        for (v in listOf(0, 2, 99, -1)) {
            val f = file("uv-$v.db", good)
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("PRAGMA user_version = $v") }
            assertEquals("user_version $v", packs.problem(PackKind.FOOD_BASE, f))
        }
    }

    @Test
    fun wrongOrMissingIdentityIsRefused() {
        val other = file("id.db", good)
        SQLiteDatabase.openDatabase(other.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE room_master_table SET identity_hash = 'deadbeef' WHERE id = 42")
        }
        assertEquals("identity hash deadbeef", packs.problem(PackKind.FOOD_BASE, other))

        val gone = file("noid.db", good)
        SQLiteDatabase.openDatabase(gone.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TABLE room_master_table") }
        assertNotNull(packs.problem(PackKind.FOOD_BASE, gone))

        val row = file("norow.db", good)
        SQLiteDatabase.openDatabase(row.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DELETE FROM room_master_table") }
        assertEquals("identity hash null", packs.problem(PackKind.FOOD_BASE, row))
    }

    @Test
    fun anEmptyDatabaseADirectoryAndAMissingFileAreRefused() {
        val empty = File(context.cacheDir, "empty.db")
        SQLiteDatabase.openOrCreateDatabase(empty, null).close()
        assertFalse(packs.validate(PackKind.FOOD_BASE, empty))
        val dir = File(context.cacheDir, "dir.db").apply { mkdirs() }
        assertFalse(packs.validate(PackKind.FOOD_BASE, dir))
        val missing = File(context.cacheDir, "missing.db")
        assertFalse(packs.validate(PackKind.FOOD_BASE, missing))
        assertFalse(missing.exists(), "checking a missing file must not create it")
    }

    @Test
    fun theBarcodePackIsNotAFoodPackAndViceVersa() {
        assertFalse(packs.validate(PackKind.FOOD_BASE, file("b.db", Fixtures.bytes("fixture-barcode.db"))))
        assertFalse(packs.validate(PackKind.BARCODE_IN, file("f.db", good)))
        assertNull(packs.problem(PackKind.BARCODE_IN, file("b2.db", Fixtures.bytes("fixture-barcode.db"))))
    }

    @Test
    fun validateLeavesTheFileUnchanged() {
        val f = file("same.db", good)
        packs.validate(PackKind.FOOD_BASE, f)
        assertTrue(good.contentEquals(f.readBytes()), "quick_check opens read-write but must not change the file")
        assertFalse(File(f.path + "-journal").exists())
        assertFalse(File(f.path + "-wal").exists())
    }

    @Test
    fun removeWhileOpenClosesTheDatabaseAndSearchGoesEmpty() = runBlocking {
        val installed = Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        val search = FoodSearch(packs)
        assertTrue(search.search("dal").isNotEmpty())
        packs.remove(PackKind.FOOD_BASE)
        assertFalse(installed.exists())
        assertFalse(packs.isInstalled(PackKind.FOOD_BASE))
        assertNull(packs.foodDb())
        assertTrue(search.search("dal").isEmpty())
    }

    @Test
    fun aNewFileIsOpenedAfterReinstall() = runBlocking {
        Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        val first = assertNotNull(packs.foodDb())
        val second = FoodSearchRankingTest.installBytes(packs, TestFoodPack.build(context), "r-food-base.db")
        assertTrue(second.exists())
        val reopened = assertNotNull(packs.foodDb())
        assertTrue(first !== reopened, "the path changed, so a new database is opened")
        assertEquals("kin:roasted-peanuts", reopened.foods().search("मूंगफली*", "मूंगफली", "मूंगफली", "मूंगफली", "मूंगफली", 5).single().id)
    }

    @Test
    fun aPackCorruptedAfterInstallDoesNotCrashSearch() = runBlocking {
        val f = Fixtures.install(packs, PackKind.FOOD_BASE, "fixture-base.db")
        RandomAccessFile(f, "rw").use { raf -> for (p in 1 until (f.length() / 4096).toInt()) { raf.seek(p * 4096L); raf.write(ByteArray(4096) { 0x7F }) } }
        val result = runCatching { FoodSearch(packs).search("dal") }
        assertTrue(result.isSuccess, "search threw ${result.exceptionOrNull()}")
    }
}
