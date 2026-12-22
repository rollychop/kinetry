package app.klabs.kinetry.net

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PackStateRestoreTest of the plan: state comes from files on disk. */
class InstalledPacksTest {
    @Test
    fun entryCountsOnlyWhileItsFileIsThereWithItsSize() {
        val dir = Files.createTempDirectory("packs").toFile()
        try {
            val f = File(dir, "food-base-v1-s1.db").apply { writeBytes(ByteArray(100)) }
            val p = InstalledPacks(dir)
            p.put(InstalledPacks.Entry("food-base", 1, f.name, 100, "aa"), dataVersion = 1)
            assertEquals(f, p.file("food-base"))
            f.writeBytes(ByteArray(50))
            assertNull(p.entry("food-base"), "size changed")
            f.delete()
            assertNull(p.entry("food-base"), "file gone")
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun restoredPhoneWithEmptyNoBackupShowsNoPacks() {
        val dir = Files.createTempDirectory("packs").toFile()
        try {
            // A restore brings back app settings but no_backup/ stays empty: no installed.json, no files.
            assertTrue(InstalledPacks(dir).entries().isEmpty())
            // A stray installed.json without its files (e.g. copied by hand) also shows nothing.
            InstalledPacks(dir).put(InstalledPacks.Entry("food-base", 1, "missing.db", 10, "aa"), 1)
            assertTrue(InstalledPacks(dir).entries().isEmpty())
            File(dir, InstalledPacks.FILE).writeText("{ not json")
            assertTrue(InstalledPacks(dir).entries().isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun removeDeletesTheFile() {
        val dir = Files.createTempDirectory("packs").toFile()
        try {
            val f = File(dir, "a.db").apply { writeBytes(ByteArray(10)) }
            val p = InstalledPacks(dir)
            p.put(InstalledPacks.Entry("food-base", 1, f.name, 10, "aa"), 1)
            p.remove("food-base")
            assertTrue(!f.exists() && p.entries().isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
