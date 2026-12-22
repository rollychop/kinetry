package app.klabs.kinetry.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.klabs.kinetry.core.log.CameraLog
import app.klabs.kinetry.core.log.CameraSet
import app.klabs.kinetry.data.ReplayStore
import app.klabs.kinetry.data.TrainingRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Tester pass: a version-1 log with real data (several sessions, camera results and hand-logged sets) opened
 * by today's app, then used with motion replays: nothing is lost, every old row has no replay, deletes and
 * new saves work.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplayMigrationEdgeTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), KinetryDatabase::class.java)
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aFullVersionOneLogMigratesAndWorksWithReplays() = runBlocking {
        val file = "v1-full-replays.db"
        helper.createDatabase(file, 1).apply {
            for (s in 1..5) {
                execSQL("INSERT INTO workout_session (id, uid, startedAt, endedAt, planId, planDay, title, feel, notes) VALUES ($s, 'u$s', ${s * 1000}, ${s * 1000 + 500}, NULL, NULL, 'S$s', NULL, NULL)")
                for (k in 0 until 3) {
                    val id = s * 10 + k
                    val source = if (k == 2) "manual" else "camera"
                    execSQL("INSERT INTO logged_set (id, sessionId, exerciseId, position, setIndex, weightKg, reps, holdSec, durationSec, rpe, completedAt, source) VALUES ($id, $s, 'squat', 0, $k, NULL, ${5 + k}, NULL, NULL, NULL, ${s * 1000 + k}, '$source')")
                    if (k < 2) execSQL("INSERT INTO camera_result (setId, exerciseId, reps, flaggedReps, topCue, angleTraceJson) VALUES ($id, 'squat', ${5 + k}, 1, 'cue.go_lower', '[]')")
                }
            }
            close()
        }
        val db = Room.databaseBuilder(RuntimeEnvironment.getApplication(), KinetryDatabase::class.java, file)
            .addMigrations(*KinetryDatabase.MIGRATIONS).allowMainThreadQueries().build()
        helper.closeWhenFinished(db)
        val store = ReplayStore(tmp.newFolder("recordings"))
        val log = TrainingRepository(db, replays = store)
        val history = log.historyNow()
        assertEquals(5, history.size)
        assertEquals(15, history.sumOf { it.sets.size })
        assertTrue(log.recordingIds().isEmpty())
        for (s in history) {
            assertTrue(log.recordingsForSession(s.id).isEmpty())
            for (set in s.sets) log.cameraResults(set.id).forEach { assertEquals(null, it.recordingId); assertEquals("cue.go_lower", it.topCue) }
        }
        assertEquals(10, history.flatMap { it.sets }.sumOf { log.cameraResults(it.id).size })
        // Old rows delete cleanly (no replay to delete), and a new set links its replay.
        log.deleteSession(history.first().id)
        log.deleteSet(history.last().sets.first().id)
        val id = "00000000-0000-4000-8000-000000000042"
        store.file(id).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(10)) }
        val (s, r) = CameraLog.standaloneSession("new", "Squat", "squat", CameraSet(reps = 3, flaggedReps = 0, recordingId = id), 9_000, 9_500)
        log.save(s, listOf(r))
        assertEquals(setOf(id), log.recordingIds())
        assertEquals(5, log.historyNow().size)
        // Delete all data drops the replay with everything else.
        log.deleteAll()
        assertTrue(store.dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun theV2SchemaColumnIsNullableTextWithNoDefault() {
        val file = "v2-schema.db"
        helper.createDatabase(file, 2).apply {
            query("PRAGMA table_info(camera_result)").use { c ->
                var found = false
                while (c.moveToNext()) {
                    if (c.getString(c.getColumnIndexOrThrow("name")) == "recordingId") {
                        found = true
                        assertEquals("TEXT", c.getString(c.getColumnIndexOrThrow("type")))
                        assertEquals(0, c.getInt(c.getColumnIndexOrThrow("notnull")))
                        assertTrue(c.isNull(c.getColumnIndexOrThrow("dflt_value")))
                    }
                }
                assertTrue(found)
            }
            close()
        }
    }
}
