package app.klabs.kinetry.data

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.log.LogSession
import java.time.Instant
import java.time.ZoneId

/**
 * Settings → Health Connect (optional, off by default): finished workouts are written to Health Connect
 * as exercise sessions. Kinetry asks only to write exercise sessions and never reads health data. Nothing
 * leaves the phone: Health Connect is a store on the phone that other apps the user allows can read.
 */
object HealthConnectMapping {
    /** The only permission asked for: write exercise sessions. */
    val WRITE_EXERCISE: String = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
    val PERMISSIONS: Set<String> = setOf(WRITE_EXERCISE)

    /**
     * Writing weigh-ins to Health Connect is built but OFF: the owner hasn't approved it (diet-plan §10 keeps
     * nutrition and weight out of Health Connect in v1; docs/TODO.md "Allow writing weight to Health Connect?").
     * Off means no WRITE_WEIGHT permission in the manifest, no Settings row and no writes. To turn it on: set this
     * true, add the permission back to AndroidManifest.xml and tools/net/check_merged_manifest.py, restore the
     * Settings row and update the rationale text, privacy policy and Data safety form.
     */
    const val WEIGHT_WRITES = false

    /** Asked for only by Settings → Food and body → Save weigh-ins to Health Connect: write weight, never read. */
    val WRITE_WEIGHT: String = HealthPermission.getWritePermission(WeightRecord::class)
    val WEIGHT_PERMISSIONS: Set<String> = setOf(WRITE_WEIGHT)

    /** A weigh-in's client id: one record per day, so writing a day again replaces it. */
    fun weightId(epochDay: Long): String = "kinetry-weight-$epochDay"

    /**
     * A day's weigh-in as a Health Connect weight record, at 08:00 on that day in [zone] (Kinetry keeps one weigh-in
     * per day, not its time). [version] must grow for a rewrite to replace the old record.
     */
    fun weightRecord(epochDay: Long, kg: Double, version: Long, zone: ZoneId = ZoneId.systemDefault()): WeightRecord {
        val time = java.time.LocalDate.ofEpochDay(epochDay).atTime(8, 0).atZone(zone).toInstant()
        return WeightRecord(
            time = time,
            zoneOffset = zone.rules.getOffset(time),
            weight = Mass.kilograms(kg),
            metadata = Metadata.manualEntry(clientRecordId = weightId(epochDay), clientRecordVersion = version),
        )
    }

    /** Health Connect's app on Android 9–13 (built into the system from Android 14). */
    const val PROVIDER = "com.google.android.apps.healthdata"

    /** A session shorter than this (or with no end) is written as this long: Health Connect needs end > start. */
    const val MIN_MS = 60_000L

    /** Health Connect's exercise type for one discipline. */
    fun typeOf(d: Discipline): Int = when (d) {
        Discipline.STRENGTH -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        Discipline.YOGA -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        Discipline.MOBILITY -> ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING
        Discipline.CARDIO -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
    }

    /**
     * The session's exercise type: the discipline with the most logged sets (ties go to the earlier one in
     * strength, yoga, mobility, cardio order); a session whose moves are all unknown is "other workout".
     */
    fun exerciseType(disciplines: List<Discipline?>): Int {
        val counts = disciplines.filterNotNull().groupingBy { it }.eachCount()
        val top = Discipline.entries.filter { it in counts }.maxByOrNull { counts.getValue(it) }
            ?: return ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
        // maxByOrNull keeps the first of equal counts, so ties follow the enum order.
        return typeOf(top)
    }

    /** Start and end to write: the session's own, with the end at least [MIN_MS] after the start. */
    fun window(s: LogSession): Pair<Instant, Instant> {
        val start = s.startedAt
        val end = maxOf(s.endedAt ?: s.sets.maxOfOrNull { it.completedAt } ?: start, start + MIN_MS)
        return Instant.ofEpochMilli(start) to Instant.ofEpochMilli(end)
    }

    /** The record for [s]. Its client id is the session's uid, so writing it again replaces, never doubles. */
    fun record(s: LogSession, disciplineOf: (String) -> Discipline?, zone: ZoneId = ZoneId.systemDefault()): ExerciseSessionRecord {
        val (start, end) = window(s)
        return ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = zone.rules.getOffset(start),
            endTime = end,
            endZoneOffset = zone.rules.getOffset(end),
            metadata = Metadata.manualEntry(clientRecordId = "kinetry-${s.uid}", clientRecordVersion = 1L),
            exerciseType = exerciseType(s.sets.map { disciplineOf(it.exerciseId) }),
            title = s.title.takeIf { it.isNotBlank() }?.take(TITLE_MAX),
        )
    }

    private const val TITLE_MAX = 100
}

/** Whether Health Connect can be used on this phone. */
enum class HealthConnectStatus { AVAILABLE, NOT_INSTALLED, UPDATE_REQUIRED }

/**
 * Talks to Health Connect for [HealthConnectMapping]; every call is safe when it is missing.
 *
 * @param sdkStatus Health Connect's availability ([HealthConnectClient.getSdkStatus] unless a test fakes it).
 * @param clientProvider makes the client ([HealthConnectClient.getOrCreate] unless a test passes a fake).
 */
class HealthConnectSync(
    context: Context,
    private val sdkStatus: (Context) -> Int = { HealthConnectClient.getSdkStatus(it, HealthConnectMapping.PROVIDER) },
    private val clientProvider: (Context) -> HealthConnectClient = { HealthConnectClient.getOrCreate(it) },
    /** [HealthConnectMapping.WEIGHT_WRITES]; tests turn it on to check the code that stays out of use. */
    private val weightWrites: Boolean = HealthConnectMapping.WEIGHT_WRITES,
) {
    private val app = context.applicationContext

    fun status(): HealthConnectStatus {
        val sdk = runCatching { sdkStatus(app) }.getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
        return when {
            sdk == HealthConnectClient.SDK_AVAILABLE -> HealthConnectStatus.AVAILABLE
            // Android 9–13 without Health Connect's app also reports "update required": it isn't here at all.
            sdk == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED && !providerOnPhone() -> HealthConnectStatus.NOT_INSTALLED
            sdk == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectStatus.UPDATE_REQUIRED
            else -> HealthConnectStatus.NOT_INSTALLED
        }
    }

    /** True from Android 14 (Health Connect is part of the system), or when its app is installed. */
    private fun providerOnPhone(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        return runCatching { app.packageManager.getPackageInfo(HealthConnectMapping.PROVIDER, 0) }.isSuccess
    }

    private fun client(): HealthConnectClient? =
        if (status() == HealthConnectStatus.AVAILABLE) runCatching { clientProvider(app) }.getOrNull() else null

    /** True when the write permission is granted on this phone. */
    suspend fun granted(): Boolean =
        runCatching { client()?.permissionController?.getGrantedPermissions()?.containsAll(HealthConnectMapping.PERMISSIONS) }.getOrNull() == true

    /** True when the write-weight permission is granted on this phone. */
    suspend fun weightGranted(): Boolean =
        runCatching { client()?.permissionController?.getGrantedPermissions()?.containsAll(HealthConnectMapping.WEIGHT_PERMISSIONS) }.getOrNull() == true

    private fun weightOn(settings: AppSettings) = weightWrites && settings.healthConnect && settings.healthConnectWeight

    /** Writes a weigh-in when both settings are on and the permission is granted. Never throws. */
    suspend fun writeWeightIfOn(epochDay: Long, kg: Double, settings: AppSettings, now: Long = System.currentTimeMillis()): Boolean {
        if (!weightOn(settings)) return false
        val c = client() ?: return false
        if (!weightGranted()) return false
        return runCatching { c.insertRecords(listOf(HealthConnectMapping.weightRecord(epochDay, kg, now))) }.isSuccess
    }

    /** Deletes the day's weigh-in that Kinetry wrote (only its own record), when the settings are on. Never throws. */
    suspend fun deleteWeightIfOn(epochDay: Long, settings: AppSettings): Boolean {
        if (!weightOn(settings)) return false
        val c = client() ?: return false
        if (!weightGranted()) return false
        return runCatching {
            c.deleteRecords(WeightRecord::class, recordIdsList = emptyList(), clientRecordIdsList = listOf(HealthConnectMapping.weightId(epochDay)))
        }.isSuccess
    }

    /**
     * Writes [session] when the setting is on and the permission is granted; otherwise does nothing.
     * Returns true when written. Failures are swallowed: the workout is already saved in Kinetry.
     */
    suspend fun writeIfOn(session: LogSession, settings: AppSettings, disciplineOf: (String) -> Discipline?): Boolean {
        if (!settings.healthConnect || session.sets.isEmpty()) return false
        val c = client() ?: return false
        if (!granted()) return false
        return runCatching { c.insertRecords(listOf(HealthConnectMapping.record(session, disciplineOf))) }.isSuccess
    }
}
