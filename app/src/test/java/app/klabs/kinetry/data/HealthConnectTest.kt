package app.klabs.kinetry.data

import androidx.health.connect.client.records.ExerciseSessionRecord
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.ui.health.HealthConnectRowState
import app.klabs.kinetry.ui.health.HealthConnectState
import app.klabs.kinetry.ui.health.healthConnectRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Settings → Health Connect: the exercise-type mapping, the record written and the row's states. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthConnectTest {
    private val m = HealthConnectMapping

    private fun set(id: String, at: Long) = LogSet(exerciseId = id, order = 0, setIndex = 0, reps = 5, completedAt = at)

    @Test fun eachDisciplineHasItsType() {
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, m.typeOf(Discipline.STRENGTH))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_YOGA, m.typeOf(Discipline.YOGA))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING, m.typeOf(Discipline.MOBILITY))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING, m.typeOf(Discipline.CARDIO))
    }

    @Test fun aMixedSessionTakesTheDisciplineWithMostSets() {
        val d = listOf(Discipline.YOGA, Discipline.STRENGTH, Discipline.YOGA, null)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_YOGA, m.exerciseType(d))
        // A tie goes to the earlier discipline (strength before cardio).
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, m.exerciseType(listOf(Discipline.CARDIO, Discipline.STRENGTH)))
        // Unknown moves only: other workout.
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, m.exerciseType(listOf(null, null)))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, m.exerciseType(emptyList()))
    }

    @Test fun theRecordCarriesTheSessionTimesTitleAndAStableId() {
        val s = LogSession(uid = "abc", startedAt = 1_000_000L, endedAt = 1_000_000L + 26 * 60_000L, title = "Barbell basics", sets = listOf(set("back_squat", 1_100_000L)))
        val r = m.record(s, { Discipline.STRENGTH }, ZoneOffset.ofHours(5))
        assertEquals(1_000_000L, r.startTime.toEpochMilli())
        assertEquals(1_000_000L + 26 * 60_000L, r.endTime.toEpochMilli())
        assertEquals(ZoneOffset.ofHours(5), r.startZoneOffset)
        assertEquals("Barbell basics", r.title)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, r.exerciseType)
        assertEquals("kinetry-abc", r.metadata.clientRecordId)
    }

    @Test fun aSessionWithNoEndOrAnInstantOneStillEndsAfterItStarts() {
        val open = LogSession(uid = "x", startedAt = 0L, title = "", sets = listOf(set("plank", 5_000L)))
        val (a, b) = m.window(open)
        assertEquals(m.MIN_MS, b.toEpochMilli() - a.toEpochMilli())
        val long = open.copy(endedAt = null, sets = listOf(set("plank", 600_000L)))
        assertEquals(600_000L, m.window(long).second.toEpochMilli())
        assertNull(m.record(open, { null }).title)
    }

    @Test fun onlyTheWritePermissionIsAskedFor() {
        assertEquals(setOf("android.permission.health.WRITE_EXERCISE"), m.PERMISSIONS)
    }

    @Test fun nothingIsWrittenWhenOffOrWithoutHealthConnect() = kotlinx.coroutines.runBlocking {
        val sync = HealthConnectSync(RuntimeEnvironment.getApplication())
        val s = LogSession(uid = "abc", startedAt = 0L, endedAt = 60_000L, title = "T", sets = listOf(set("plank", 1L)))
        assertFalse(sync.writeIfOn(s, AppSettings(healthConnect = false)) { null })
        // Robolectric has no Health Connect: the setting on still writes nothing, and nothing throws.
        assertFalse(sync.writeIfOn(s, AppSettings(healthConnect = true)) { null })
    }

    @Test fun theRowSaysWhatIsTrueOnThisPhone() {
        val ok = HealthConnectState(HealthConnectStatus.AVAILABLE, granted = true)
        val none = HealthConnectState(HealthConnectStatus.AVAILABLE, granted = false)
        assertEquals(HealthConnectRowState.ON, healthConnectRowState(true, ok))
        assertEquals(HealthConnectRowState.OFF, healthConnectRowState(false, ok))
        assertEquals(HealthConnectRowState.OFF, healthConnectRowState(false, none))
        assertEquals(HealthConnectRowState.PERMISSION_MISSING, healthConnectRowState(true, none))
        assertEquals(HealthConnectRowState.NOT_INSTALLED, healthConnectRowState(true, HealthConnectState(HealthConnectStatus.NOT_INSTALLED, false)))
        assertEquals(HealthConnectRowState.UPDATE_REQUIRED, healthConnectRowState(false, HealthConnectState(HealthConnectStatus.UPDATE_REQUIRED, false)))
        assertTrue(AppSettings().healthConnect.not())
    }
}
