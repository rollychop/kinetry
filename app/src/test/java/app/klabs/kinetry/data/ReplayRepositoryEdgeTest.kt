package app.klabs.kinetry.data

import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.SetSource
import app.klabs.kinetry.data.db.KinetryDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Tester pass: replay files and the log's delete paths with several sets, undo, Merge vs Replace import,
 * Delete all replays and long id lists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplayRepositoryEdgeTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: KinetryDatabase
    private lateinit var store: ReplayStore
    private lateinit var log: TrainingRepository
    private val now = 1_766_400_000_000L

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

    @Before fun open() {
        db = KinetryDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = ReplayStore(tmp.newFolder("recordings")) { now }
        log = TrainingRepository(db, replays = store)
    }

    @After fun close() = db.close()

    private fun file(id: String) = store.file(id).apply { writeBytes(ByteArray(64)) }

    /** A workout with three camera squat sets (replays [ids], null for none) and a hand-logged one. */
    private suspend fun workout(uid: String, ids: List<String?>): Long {
        val sets = ids.indices.map { i -> LogSet(exerciseId = "squat", order = 0, setIndex = i, reps = 5, completedAt = now + i, source = SetSource.CAMERA) } +
            LogSet(exerciseId = "push_up", order = 1, setIndex = 0, reps = 10, completedAt = now + 10, source = SetSource.MANUAL)
        val session = LogSession(uid = uid, startedAt = now, endedAt = now + 100, title = "Workout", sets = sets)
        val results = ids.mapIndexed { i, id -> CameraLog.result(uid, 0, i, "squat", CameraSet(reps = 5, flaggedReps = 0, recordingId = id)) }
        return log.save(session, results)
    }

    @Test fun deletingOneSetOfManyDeletesOnlyItsReplayAndUndoDoesNotRelinkIt() = runBlocking {
        val a = uuid(1); val b = uuid(2)
        file(a); file(b)
        val sid = workout("w1", listOf(a, null, b))
        val sets = log.session(sid).first()!!.sets
        val first = sets.first { it.exerciseId == "squat" && it.setIndex == 0 }
        assertEquals(mapOf(first.id to a), log.recordingsForSession(sid).filterValues { it == a })
        log.deleteSet(first.id)
        assertFalse(store.exists(a))
        assertTrue(store.exists(b))
        assertEquals(setOf(b), log.recordingIds())
        // Undo puts the set back, without its camera result or replay.
        log.restoreSet(sid, first)
        assertEquals(setOf(b), log.recordingIds())
        assertEquals(4, log.session(sid).first()!!.sets.size)
        // Deleting the hand-logged set or the set with no replay touches no file.
        val after = log.session(sid).first()!!.sets
        log.deleteSet(after.first { it.exerciseId == "push_up" }.id)
        log.deleteSet(after.first { it.exerciseId == "squat" && it.setIndex == 1 && it.id != first.id }.id)
        assertTrue(store.exists(b))
    }

    @Test fun deletingAMissingSessionOrSetIsHarmless() = runBlocking {
        val a = uuid(3)
        file(a)
        workout("w1", listOf(a))
        log.deleteSession(9_999)
        log.deleteSet(9_999)
        assertTrue(store.exists(a))
        assertEquals(setOf(a), log.recordingIds())
    }

    @Test fun aRowWhoseFileIsGoneDeletesCleanly() = runBlocking {
        // Restored on a new phone: the row has an id, the file never came.
        val sid = workout("w1", listOf(uuid(4)))
        log.deleteSession(sid)
        assertTrue(log.recordingIds().isEmpty())
    }

    @Test fun mergeImportKeepsEveryReplayAndReplaceDropsOnlyLinkedOnes() = runBlocking {
        val a = uuid(5); val inProgress = uuid(6); val unlinked = uuid(7)
        file(a); store.partFile(inProgress).writeBytes(ByteArray(8)); file(unlinked)
        workout("w1", listOf(a))
        val export = log.exportFile(null, now)
        log.import(export, ImportMode.MERGE, now)
        assertTrue(store.exists(a))
        assertEquals(setOf(a), log.recordingIds())
        // An imported copy of a session never brings a replay link.
        val other = export.copy(sessions = export.sessions.map { it.copy(uid = "other") }, cameraResults = export.cameraResults.map { it.copy(sessionUid = "other") })
        log.import(other, ImportMode.MERGE, now)
        assertEquals(setOf(a), log.recordingIds())
        log.import(ExportFile(exportedAt = now, sessions = emptyList()), ImportMode.REPLACE, now)
        assertFalse(store.exists(a))
        // Replace removes the files of the sets it dropped, not a set being recorded or an unlinked file (the sweep's job).
        assertTrue(store.partFile(inProgress).exists())
        assertTrue(store.exists(unlinked))
    }

    @Test fun deleteAllReplaysKeepsEverySetAndForgetsEveryLink() = runBlocking {
        val ids = (10 until 14).map(::uuid)
        ids.forEach(::file)
        val sid = workout("w1", ids.take(3))
        workout("w2", ids.drop(3))
        log.deleteAllReplays()
        assertTrue(log.recordingIds().isEmpty())
        assertTrue(log.recordingsForSession(sid).isEmpty())
        assertEquals(ReplayUsage(0, 0), store.usage())
        assertEquals(2, log.historyNow().size)
        assertEquals(8, log.historyNow().sumOf { it.sets.size })
        assertTrue(log.historyNow().flatMap { it.sets }.mapNotNull { s -> log.cameraResults(s.id).singleOrNull() }.all { it.recordingId == null })
    }

    @Test fun clearingMoreIdsThanSqliteTakesInOneStatementWorks() = runBlocking {
        val ids = (100 until 1_350).map(::uuid)
        workout("w1", ids.take(3))
        log.clearRecordingIds(ids)
        assertTrue(log.recordingIds().isEmpty())
        log.clearRecordingIds(emptyList())
    }

    @Test fun aCameraResultWithoutAReplayHasANullIdEverywhere() = runBlocking {
        val sid = workout("w1", listOf(null))
        val set = log.session(sid).first()!!.sets.first { it.exerciseId == "squat" }
        assertNull(log.cameraResults(set.id).single().recordingId)
        assertTrue(log.recordingIds().isEmpty())
        assertTrue(log.recordingsForSession(sid).isEmpty())
    }
}
