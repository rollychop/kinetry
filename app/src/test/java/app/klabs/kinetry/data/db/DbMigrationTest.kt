package app.klabs.kinetry.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import app.klabs.kinetry.core.log.SetSource

/**
 * Every schema version opens with today's code: a database made from each version's exported schema
 * (app/schemas, carried in debug assets) is filled with a row, then opened through Room with
 * [KinetryDatabase.MIGRATIONS]. Raising [KinetryDatabase.VERSION] without a migration and its schema
 * file fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DbMigrationTest {
    private val name = "migration-test.db"

    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), KinetryDatabase::class.java)

    @Test fun everyVersionHasItsSchemaFile() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (v in 1..KinetryDatabase.VERSION) {
            val ok = runCatching { assets.open("${KinetryDatabase::class.java.canonicalName}/$v.json").close() }.isSuccess
            assertTrue("schema $v.json is missing from app/schemas", ok)
        }
    }

    @Test fun eachOldVersionOpensWithTheMigrations() {
        for (v in 1..KinetryDatabase.VERSION) {
            val file = "v$v-$name"
            helper.createDatabase(file, v).apply {
                execSQL("INSERT INTO workout_session (id, uid, startedAt, endedAt, planId, planDay, title, feel, notes) VALUES (1, 'u1', 1000, 2000, NULL, NULL, 'Old', NULL, NULL)")
                execSQL("INSERT INTO logged_set (id, sessionId, exerciseId, position, setIndex, weightKg, reps, holdSec, durationSec, rpe, completedAt, source) VALUES (1, 1, 'back_squat', 0, 0, 60.0, 5, NULL, NULL, NULL, 1500, 'camera')")
                execSQL("INSERT INTO camera_result (setId, exerciseId, reps, flaggedReps, topCue, angleTraceJson) VALUES (1, 'back_squat', 5, 1, NULL, '[]')")
                close()
            }
            val db = Room.databaseBuilder(RuntimeEnvironment.getApplication(), KinetryDatabase::class.java, file)
                .addMigrations(*KinetryDatabase.MIGRATIONS)
                .allowMainThreadQueries()
                .build()
            helper.closeWhenFinished(db)
            val sessions = runBlocking { db.sessions().allNow() }
            assertEquals(1, sessions.size)
            assertEquals(SetSource.CAMERA, sessions.single().sets.single().source)
            assertEquals(1, runBlocking { db.cameraResults().forSet(1) }.size)
        }
    }

    /** The oldest schema in the field straight to the newest, validated column by column (in-app updates). */
    @Test fun oldestStepsToNewestInOneGo() {
        val file = "oldest-$name"
        helper.createDatabase(file, 1).apply {
            execSQL("INSERT INTO workout_session (id, uid, startedAt, endedAt, planId, planDay, title, feel, notes) VALUES (1, 'u1', 1000, 2000, NULL, NULL, 'Old', NULL, NULL)")
            close()
        }
        helper.runMigrationsAndValidate(file, KinetryDatabase.VERSION, true, *KinetryDatabase.MIGRATIONS).close()
    }

    /** 1 → 2 (motion replays): the column is added, a version-1 camera result reads with no replay. */
    @Test fun version1MigratesTo2WithNoReplayLinks() {
        val file = "v1-to-2-$name"
        helper.createDatabase(file, 1).apply {
            execSQL("INSERT INTO workout_session (id, uid, startedAt, endedAt, planId, planDay, title, feel, notes) VALUES (1, 'u1', 1000, 2000, NULL, NULL, 'Old', NULL, NULL)")
            execSQL("INSERT INTO logged_set (id, sessionId, exerciseId, position, setIndex, weightKg, reps, holdSec, durationSec, rpe, completedAt, source) VALUES (1, 1, 'squat', 0, 0, NULL, 5, NULL, NULL, NULL, 1500, 'camera')")
            execSQL("INSERT INTO camera_result (setId, exerciseId, reps, flaggedReps, topCue, angleTraceJson) VALUES (1, 'squat', 5, 1, NULL, '[]')")
            close()
        }
        val db = helper.runMigrationsAndValidate(file, 2, true, KinetryDatabase.MIGRATION_1_2)
        db.query("SELECT reps, recordingId FROM camera_result").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(5, c.getInt(0))
            assertTrue(c.isNull(1))
        }
        db.execSQL("UPDATE camera_result SET recordingId = '00000000-0000-4000-8000-000000000001'")
        db.close()
        val room = Room.databaseBuilder(RuntimeEnvironment.getApplication(), KinetryDatabase::class.java, file)
            .addMigrations(*KinetryDatabase.MIGRATIONS).allowMainThreadQueries().build()
        helper.closeWhenFinished(room)
        assertEquals(listOf("00000000-0000-4000-8000-000000000001"), runBlocking { room.cameraResults().recordingIds() })
    }
}
