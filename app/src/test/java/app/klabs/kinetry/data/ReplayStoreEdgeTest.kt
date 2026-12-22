package app.klabs.kinetry.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/** Tester pass on [ReplayStore]: the real 50 MB cap, sweep age limits, odd names, and a missing folder. */
class ReplayStoreEdgeTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_766_400_000_000L
    private val hour = 60 * 60 * 1000L
    private val mb = 1024L * 1024

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

    /** A file of [size] bytes without writing them (sparse), last changed [ageMs] ago. */
    private fun big(store: ReplayStore, id: String, size: Long, ageMs: Long, part: Boolean = false): File {
        store.dir.mkdirs()
        val f = if (part) store.partFile(id) else store.file(id)
        RandomAccessFile(f, "rw").use { it.setLength(size) }
        f.setLastModified(now - ageMs)
        return f
    }

    @Test fun pruneAtTheRealFiftyMegabyteCapRemovesTheOldestFirst() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        // 12 replays of 5 MB (60 MB), the first the oldest.
        val ids = (1..12).map(::uuid)
        ids.forEachIndexed { i, id -> big(store, id, 5 * mb, (20 - i) * hour) }
        // A set still being recorded (.part) doesn't count and is never pruned.
        big(store, uuid(99), 40 * mb, 30 * hour, part = true)
        val newest = ids.last()
        val removed = store.prune(keep = setOf(newest))
        assertEquals(ids.take(2), removed)
        assertEquals(ReplayUsage(10, 50 * mb), store.usage())
        assertTrue(store.partFile(uuid(99)).exists())
        // Under the cap: nothing more goes.
        assertTrue(store.prune(keep = setOf(newest)).isEmpty())
    }

    @Test fun pruneNeverRemovesTheKeptOneEvenWhenItIsTheOldestOrAloneOverTheCap() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        val ids = (1..4).map(::uuid)
        ids.forEachIndexed { i, id -> big(store, id, 20 * mb, (10 - i) * hour) }
        assertEquals(ids.drop(1).take(2), store.prune(keep = setOf(ids.first())))
        assertTrue(store.file(ids.first()).exists())
        val lone = ReplayStore(tmp.newFolder("r2")) { now }
        big(lone, uuid(7), 80 * mb, hour)
        assertTrue(lone.prune(keep = setOf(uuid(7))).isEmpty())
        assertTrue(lone.file(uuid(7)).exists())
        // Without keep, a single replay over the cap goes.
        assertEquals(listOf(uuid(7)), lone.prune())
    }

    @Test fun sweepAgeLimitsAreExact() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        val partOld = uuid(1); val partEdge = uuid(2); val orphanOld = uuid(3); val orphanEdge = uuid(4)
        big(store, partOld, 10, ReplayStore.PART_MAX_AGE_MS + 1000, part = true)
        big(store, partEdge, 10, ReplayStore.PART_MAX_AGE_MS - 1000, part = true)
        big(store, orphanOld, 10, ReplayStore.ORPHAN_MIN_AGE_MS + 1000)
        big(store, orphanEdge, 10, ReplayStore.ORPHAN_MIN_AGE_MS - 1000)
        assertEquals(setOf(partOld, orphanOld), store.sweep(emptySet()))
        assertTrue(store.exists(partEdge)); assertTrue(store.exists(orphanEdge))
    }

    @Test fun sweepKeepsWhatAWorkoutDraftRefersToHoweverOldAndLeavesOtherFilesAlone() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        val inDraft = uuid(5); val linked = uuid(6)
        big(store, inDraft, 10, 100 * hour)
        big(store, linked, 10, 100 * hour)
        val draft = """{"sets":[{"camera":{"reps":3, "recordingId" : "$inDraft"}}]}"""
        val other = File(store.dir, "notes.txt").apply { writeText("x"); setLastModified(now - 500 * hour) }
        val upper = File(store.dir, "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5f".uppercase() + ".krec").apply { writeText("x"); setLastModified(now - 500 * hour) }
        val traversal = File(store.dir, "..krec").apply { writeText("x"); setLastModified(now - 500 * hour) }
        assertEquals(setOf(inDraft), ReplayStore.idsIn(draft))
        assertTrue(store.sweep(ReplayStore.idsIn(draft) + linked).isEmpty())
        assertTrue(other.exists()); assertTrue(upper.exists()); assertTrue(traversal.exists())
        // A clock that went back (file "from the future") is not stale.
        val future = uuid(9)
        big(store, future, 10, -50 * hour)
        assertTrue(store.sweep(emptySet()).let { inDraft in it && linked in it && future !in it })
    }

    @Test fun aDayOldPartThatASetRefersToIsSavedNotDeleted() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        val referenced = uuid(1); val young = uuid(2)
        big(store, referenced, 10, ReplayStore.PART_MAX_AGE_MS + 1000, part = true)
        big(store, young, 10, 1000, part = true)
        assertTrue(store.sweep(setOf(referenced, young)).isEmpty())
        assertTrue(store.file(referenced).isFile); assertFalse(store.partFile(referenced).exists())
        // A young one may still be being written or renamed: left alone.
        assertTrue(store.partFile(young).isFile)
    }

    @Test fun aMissingFolderIsEmptyEverywhere() {
        val store = ReplayStore(File(tmp.root, "never-made")) { now }
        assertEquals(ReplayUsage(0, 0), store.usage())
        assertTrue(store.ids().isEmpty())
        assertTrue(store.sweep(emptySet()).isEmpty())
        assertTrue(store.prune().isEmpty())
        assertFalse(store.commit(uuid(1)))
        assertNull(store.open(uuid(1)))
        store.delete(uuid(1))
        store.deleteAll()
        assertTrue(store.usableSpace() > 0)
    }

    @Test fun commitReplacesAnOldSavedCopyAndBadIdsNeverTouchAFile() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        val id = "6f0c1d2e-3a4b-4c5d-8e9f-0a1b2c3d4e5f"
        store.file(id).writeText("old")
        store.partFile(id).writeText("new")
        assertTrue(store.commit(id))
        assertEquals("new", store.file(id).readText())
        assertFalse(store.partFile(id).exists())
        // Path tricks and anything not a lower-case UUID are refused.
        val outside = File(tmp.root, "victim.krec").apply { writeText("keep") }
        for (bad in listOf("../victim", "../" + id, id.uppercase(), "$id/..", "", " $id")) {
            assertFalse(bad, ReplayStore.valid(bad))
            assertFalse(bad, store.commit(bad))
            assertNull(bad, store.open(bad))
            store.delete(bad)
        }
        assertTrue(outside.exists())
        assertTrue(store.exists(id))
    }

    @Test fun usageCountsOnlySavedReplaysAndIdsListsBoth() {
        val store = ReplayStore(tmp.newFolder("r")) { now }
        big(store, uuid(1), 1000, 0)
        big(store, uuid(2), 2000, 0, part = true)
        File(store.dir, "x.tmp").writeText("zz")
        assertEquals(ReplayUsage(1, 1000), store.usage())
        assertEquals(setOf(uuid(1), uuid(2)), store.ids())
        store.deleteAll()
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
    }
}
