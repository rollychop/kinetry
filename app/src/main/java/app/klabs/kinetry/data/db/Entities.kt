package app.klabs.kinetry.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.TypeConverter
import app.klabs.kinetry.core.log.SetSource

/*
 * The training log's tables (docs/plan.md, Data model). Times are epoch milliseconds, weights kg.
 * The active plan stays in DataStore with the other settings (one row, read at start-up with them).
 */

/** A finished workout. [uid] is stable across export and import, so a merge never doubles it. */
@Entity(tableName = "workout_session", indices = [Index(value = ["uid"], unique = true), Index("startedAt")])
data class WorkoutSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String,
    val startedAt: Long,
    val endedAt: Long?,
    val planId: String?,
    val planDay: Int?,
    val title: String,
    /** 1–5, the optional "How did it feel?". */
    val feel: Int?,
    val notes: String?,
)

/** One set. [position] is the exercise's place in the session, [setIndex] the set's place in that exercise. */
@Entity(
    tableName = "logged_set",
    foreignKeys = [ForeignKey(WorkoutSessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId"), Index("exerciseId")],
)
data class LoggedSetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val exerciseId: String,
    val position: Int,
    val setIndex: Int,
    val weightKg: Double?,
    val reps: Int?,
    val holdSec: Int?,
    val durationSec: Int?,
    val rpe: Double?,
    val completedAt: Long,
    /** Stored as `manual` or `camera` ([Converters]). */
    val source: SetSource,
)

/** What the camera coach saw during a set (filled in by the camera coach, M3). */
@Entity(
    tableName = "camera_result",
    foreignKeys = [ForeignKey(LoggedSetEntity::class, ["id"], ["setId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("setId")],
)
data class CameraResultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val setId: Long,
    val exerciseId: String,
    val reps: Int,
    val flaggedReps: Int,
    val topCue: String?,
    /** Key-angle samples per rep, as JSON. */
    val angleTraceJson: String,
    /**
     * The set's motion replay file (`no_backup/recordings/<id>.krec`), when one was saved (schema 2). The
     * row may outlive its file (a restore on a new phone): the replay button then just doesn't show.
     */
    val recordingId: String? = null,
)

/** A plan the user built. [daysJson] is a JSON list of core's ProgramDay. */
@Entity(tableName = "custom_plan")
data class CustomPlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val weeks: Int,
    val daysJson: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/** The workout in progress, as the player's state JSON, so a closed app can pick it up again. One row. */
@Entity(tableName = "session_draft")
data class SessionDraftEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "stateJson") val json: String,
    val updatedAt: Long,
)

data class SessionWithSets(
    @Embedded val session: WorkoutSessionEntity,
    @Relation(parentColumn = "id", entityColumn = "sessionId") val sets: List<LoggedSetEntity>,
)

/** Column types Room can't store by itself. */
class Converters {
    /** `manual` / `camera`; anything else reads as manual rather than failing the whole query. */
    @TypeConverter
    fun sourceToText(s: SetSource): String = if (s == SetSource.CAMERA) "camera" else "manual"

    @TypeConverter
    fun textToSource(t: String?): SetSource = if (t == "camera") SetSource.CAMERA else SetSource.MANUAL
}
