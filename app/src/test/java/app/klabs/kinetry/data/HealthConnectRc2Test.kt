package app.klabs.kinetry.data

import android.content.pm.PackageInfo
import androidx.health.connect.client.records.ExerciseSessionRecord
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.ui.health.HealthConnectRowState
import app.klabs.kinetry.ui.health.HealthConnectState
import app.klabs.kinetry.ui.health.healthConnectRowState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * rc2 tester: Health Connect mapping and idempotent writes (a stable client id), and the paths where
 * Health Connect is missing, out of date or the permission isn't granted. HealthConnectSync makes its
 * own client, so the missing / denied paths run against Robolectric's phone rather than a fake client.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthConnectRc2Test {
    private val m = HealthConnectMapping
    private fun set(id: String, at: Long, order: Int = 0) = LogSet(exerciseId = id, order = order, setIndex = 0, reps = 5, completedAt = at)
    private val session = LogSession(uid = "u-1", startedAt = 1_700_000_000_000L, endedAt = 1_700_000_000_000L + 30 * 60_000L, title = "Legs", sets = listOf(set("squat", 1_700_000_100_000L)))
    private val disc: (String) -> Discipline? = { id -> mapOf("squat" to Discipline.STRENGTH, "tree_pose" to Discipline.YOGA, "jumping_jack" to Discipline.CARDIO)[id] }

    @Test fun writingTheSameSessionAgainBuildsTheSameRecordId() {
        val a = m.record(session, disc, ZoneOffset.UTC)
        val b = m.record(session, disc, ZoneOffset.UTC)
        assertEquals(a.metadata.clientRecordId, b.metadata.clientRecordId)
        assertEquals(a.metadata.clientRecordVersion, b.metadata.clientRecordVersion)
        // An edited session (a set added later) keeps its id: it replaces, never doubles.
        val edited = m.record(session.copy(sets = session.sets + set("tree_pose", 1_700_000_200_000L, 1)), disc, ZoneOffset.UTC)
        assertEquals(a.metadata.clientRecordId, edited.metadata.clientRecordId)
        // Another session has another id.
        assertNotEquals(a.metadata.clientRecordId, m.record(session.copy(uid = "u-2"), disc, ZoneOffset.UTC).metadata.clientRecordId)
    }

    @Test fun theZoneOffsetFollowsDaylightSavingAtEachEnd() {
        // 30 Mar 2025, 00:30–01:30 UTC across London's clock change (01:00 UTC).
        val start = 1_743_294_600_000L
        val s = LogSession(uid = "dst", startedAt = start, endedAt = start + 60 * 60_000L, title = "", sets = listOf(set("squat", start + 1000)))
        val r = m.record(s, disc, ZoneId.of("Europe/London"))
        assertEquals(ZoneOffset.ofHours(0), r.startZoneOffset)
        assertEquals(ZoneOffset.ofHours(1), r.endZoneOffset)
    }

    @Test fun aLongTitleIsCutAndTheTypeFollowsTheSets() {
        val s = session.copy(title = "x".repeat(250), sets = listOf(set("tree_pose", 1L), set("tree_pose", 2L, 1), set("squat", 3L, 2)))
        val r = m.record(s, disc, ZoneOffset.UTC)
        assertEquals(100, r.title!!.length)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_YOGA, r.exerciseType)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING, m.exerciseType(listOf(Discipline.CARDIO, null)))
    }

    @Test fun anEndBeforeTheStartIsPushedToAMinuteAfter() {
        val s = session.copy(endedAt = session.startedAt - 5_000)
        val (a, b) = m.window(s)
        assertEquals(m.MIN_MS, b.toEpochMilli() - a.toEpochMilli())
    }

    @Test fun anEmptySessionIsNeverWritten() = runBlocking {
        val sync = HealthConnectSync(RuntimeEnvironment.getApplication())
        assertFalse(sync.writeIfOn(session.copy(sets = emptyList()), AppSettings(healthConnect = true), disc))
    }

    @Test fun withoutTheGrantedPermissionNothingIsWrittenAndNothingThrows() = runBlocking {
        val sync = HealthConnectSync(RuntimeEnvironment.getApplication())
        // Whatever this phone reports, the permission isn't granted here.
        sync.status()
        assertFalse(sync.granted())
        assertFalse(sync.writeIfOn(session, AppSettings(healthConnect = true), disc))
        assertEquals(HealthConnectRowState.PERMISSION_MISSING, healthConnectRowState(true, HealthConnectState(HealthConnectStatus.AVAILABLE, granted = false)))
    }

    @Config(sdk = [33])
    @Test fun androidThirteenWithoutTheAppIsNotInstalled() = runBlocking {
        val sync = HealthConnectSync(RuntimeEnvironment.getApplication())
        assertEquals(HealthConnectStatus.NOT_INSTALLED, sync.status())
        assertFalse(sync.granted())
        assertFalse(sync.writeIfOn(session, AppSettings(healthConnect = true), disc))
        // The row offers the Play Store whether or not the setting is on.
        assertEquals(HealthConnectRowState.NOT_INSTALLED, healthConnectRowState(false, HealthConnectState(sync.status(), false)))
    }

    @Config(sdk = [33])
    @Test fun androidThirteenWithTheAppButNoServiceIsNotAvailable() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = m.PROVIDER; longVersionCode = 1 })
        val sync = HealthConnectSync(app)
        assertNotEquals(HealthConnectStatus.AVAILABLE, sync.status())
        assertFalse(sync.writeIfOn(session, AppSettings(healthConnect = true), disc))
    }

    @Test fun aFakeClientThatCannotBeMadeIsNeverWrittenTo() = runBlocking {
        var asked = 0
        val sync = HealthConnectSync(
            RuntimeEnvironment.getApplication(),
            sdkStatus = { androidx.health.connect.client.HealthConnectClient.SDK_AVAILABLE },
            clientProvider = { asked++; throw IllegalStateException("no client") },
        )
        assertEquals(HealthConnectStatus.AVAILABLE, sync.status())
        assertFalse(sync.granted())
        assertFalse(sync.writeIfOn(session, AppSettings(healthConnect = true), disc))
        // Off: the client is never asked for.
        val before = asked
        assertFalse(sync.writeIfOn(session, AppSettings(healthConnect = false), disc))
        assertEquals(before, asked)
    }

    @Config(sdk = [33])
    @Test fun anUpdateRequiredWithTheAppInstalledStaysUpdateRequired() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = m.PROVIDER; longVersionCode = 1 })
        val sync = HealthConnectSync(app, sdkStatus = { androidx.health.connect.client.HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED })
        assertEquals(HealthConnectStatus.UPDATE_REQUIRED, sync.status())
    }
}
