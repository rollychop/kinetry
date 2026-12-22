package app.klabs.kinetry.net

import org.junit.Ignore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tester (D1): installed.json under concurrent writers. PackWorker makes a new PackDownloader (and so a new
 * InstalledPacks) per run, and PackManager has its own, so two pack downloads finishing together (base and
 * barcode are separate unique works) write the same file from different instances.
 */
class InstalledPacksConcurrencyTest {
    private fun entry(dir: File, id: String): InstalledPacks.Entry {
        val f = File(dir, "$id.db").apply { if (!exists()) writeBytes(ByteArray(10)) }
        return InstalledPacks.Entry(id, 1, f.name, 10, "aa")
    }

    @Test
    fun oneInstanceIsSafeAcrossThreads() {
        val dir = Files.createTempDirectory("ip-one").toFile()
        try {
            val p = InstalledPacks(dir)
            val ids = (1..8).map { "pack$it" }
            val barrier = CyclicBarrier(ids.size)
            ids.map { id -> thread { barrier.await(); repeat(50) { p.put(entry(dir, id), 1) } } }.forEach { it.join() }
            assertEquals(ids.toSet(), p.entries().map { it.id }.toSet())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun highestDataVersionNeverGoesDown() {
        val dir = Files.createTempDirectory("ip-ver").toFile()
        try {
            val p = InstalledPacks(dir)
            p.put(entry(dir, "a"), 5)
            p.put(entry(dir, "a"), 3)
            val raw = File(dir, InstalledPacks.FILE).readText()
            assertTrue(Regex("\"highestDataVersion\"\\s*:\\s*5").containsMatchIn(raw), raw)
        } finally { dir.deleteRecursively() }
    }

    @Ignore("BUG: two InstalledPacks instances on the same folder (PackDownloader's and PackManager's, or two workers) lose updates and race on installed.json.tmp; @Synchronized is per instance")
    @Test
    fun twoInstancesWritingAtOnceKeepBothPacks() {
        var lost = 0
        var crashed = 0
        repeat(200) { round ->
            val dir = Files.createTempDirectory("ip-two").toFile()
            try {
                val barrier = CyclicBarrier(2)
                val errors = mutableListOf<Throwable>()
                val ts = listOf("food-base", "food-barcode-in").map { id ->
                    thread {
                        val p = InstalledPacks(dir)
                        val e = entry(dir, id)
                        barrier.await()
                        try { p.put(e, round) } catch (t: Throwable) { synchronized(errors) { errors += t } }
                    }
                }
                ts.forEach { it.join() }
                if (errors.isNotEmpty()) crashed++
                if (InstalledPacks(dir).entries().size != 2) lost++
            } finally { dir.deleteRecursively() }
        }
        assertEquals(0 to 0, lost to crashed, "rounds that lost a pack / threw, of 200")
    }
}
