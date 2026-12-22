package app.klabs.kinetry.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Transaction
    @Query("SELECT * FROM workout_session ORDER BY startedAt DESC")
    fun all(): Flow<List<SessionWithSets>>

    @Transaction
    @Query("SELECT * FROM workout_session ORDER BY startedAt DESC")
    suspend fun allNow(): List<SessionWithSets>

    @Transaction
    @Query("SELECT * FROM workout_session WHERE id = :id")
    fun byId(id: Long): Flow<SessionWithSets?>

    @Query("SELECT uid FROM workout_session")
    suspend fun uids(): List<String>

    @Query("SELECT id FROM workout_session WHERE uid = :uid")
    suspend fun idOf(uid: String): Long?

    @Insert
    suspend fun insert(session: WorkoutSessionEntity): Long

    /**
     * New sets. Never REPLACE: in SQLite that is a delete and an insert, which would cascade-delete
     * the set's camera results (M3).
     */
    @Insert
    suspend fun insertSets(sets: List<LoggedSetEntity>)

    /** Puts a set back (undo): inserted, or updated in place if it is still there, never deleted first. */
    @Upsert
    suspend fun upsertSet(set: LoggedSetEntity)

    @Update
    suspend fun update(session: WorkoutSessionEntity)

    /** Moves a session's end later (never earlier), for sets added to it after it was saved. */
    @Query("UPDATE workout_session SET endedAt = :endedAt WHERE id = :id AND (endedAt IS NULL OR endedAt < :endedAt)")
    suspend fun extendEnd(id: Long, endedAt: Long)

    @Update
    suspend fun updateSet(set: LoggedSetEntity)

    @Query("SELECT * FROM logged_set WHERE id = :id")
    suspend fun set(id: Long): LoggedSetEntity?

    @Query("SELECT * FROM logged_set WHERE sessionId = :sessionId")
    suspend fun setsOf(sessionId: Long): List<LoggedSetEntity>

    /** Closes the gap a deleted set leaves in its exercise's numbering. */
    @Query("UPDATE logged_set SET setIndex = setIndex - 1 WHERE sessionId = :sessionId AND position = :position AND setIndex > :setIndex")
    suspend fun closeGap(sessionId: Long, position: Int, setIndex: Int)

    /** Makes room for a set put back at [setIndex]. */
    @Query("UPDATE logged_set SET setIndex = setIndex + 1 WHERE sessionId = :sessionId AND position = :position AND setIndex >= :setIndex")
    suspend fun openGap(sessionId: Long, position: Int, setIndex: Int)

    @Query("DELETE FROM workout_session WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM logged_set WHERE id = :id")
    suspend fun deleteSet(id: Long)

    @Query("DELETE FROM workout_session")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM logged_set")
    suspend fun setCount(): Int
}

@Dao
interface CameraResultDao {
    @Insert
    suspend fun insert(result: CameraResultEntity): Long

    @Insert
    suspend fun insertAll(results: List<CameraResultEntity>)

    @Query("SELECT * FROM camera_result WHERE setId = :setId")
    suspend fun forSet(setId: Long): List<CameraResultEntity>

    /** Every linked motion replay id. */
    @Query("SELECT recordingId FROM camera_result WHERE recordingId IS NOT NULL")
    suspend fun recordingIds(): List<String>

    /** The motion replays of a session's sets, by set id. */
    @Query(
        "SELECT c.setId AS setId, c.recordingId AS recordingId FROM camera_result c JOIN logged_set l ON l.id = c.setId " +
            "WHERE l.sessionId = :sessionId AND c.recordingId IS NOT NULL",
    )
    suspend fun recordingsForSession(sessionId: Long): List<SetRecording>

    /** The motion replays of a set. */
    @Query("SELECT recordingId FROM camera_result WHERE setId = :setId AND recordingId IS NOT NULL")
    suspend fun recordingIdsForSet(setId: Long): List<String>

    /** Forgets replays whose files were deleted (the oldest pruned, or Delete motion replays). */
    @Query("UPDATE camera_result SET recordingId = NULL WHERE recordingId IN (:ids)")
    suspend fun clearRecordingIds(ids: List<String>)

    @Query("UPDATE camera_result SET recordingId = NULL WHERE recordingId IS NOT NULL")
    suspend fun clearAllRecordingIds()

    /** Every camera result with its set's place, for export. */
    @Query(
        "SELECT s.uid AS sessionUid, l.position AS position, l.setIndex AS setIndex, c.exerciseId AS exerciseId, " +
            "c.reps AS reps, c.flaggedReps AS flaggedReps, c.topCue AS topCue, c.angleTraceJson AS angleTraceJson " +
            "FROM camera_result c JOIN logged_set l ON l.id = c.setId JOIN workout_session s ON s.id = l.sessionId " +
            "ORDER BY s.startedAt, l.position, l.setIndex, c.id",
    )
    suspend fun allForExport(): List<CameraResultRow>

    /** Every camera result with its session's start, for Progress → Camera form (newest sessions last). */
    @Query(
        "SELECT s.uid AS sessionUid, s.startedAt AS startedAt, c.exerciseId AS exerciseId, c.reps AS reps, c.flaggedReps AS flaggedReps " +
            "FROM camera_result c JOIN logged_set l ON l.id = c.setId JOIN workout_session s ON s.id = l.sessionId " +
            "ORDER BY s.startedAt, c.id",
    )
    fun formRows(): kotlinx.coroutines.flow.Flow<List<CameraFormEntityRow>>
}

/** A set's motion replay id ([CameraResultDao.recordingsForSession]). */
data class SetRecording(val setId: Long, val recordingId: String)

/** A camera result with its session's start, as [CameraResultDao.formRows] reads it. */
data class CameraFormEntityRow(
    val sessionUid: String,
    val startedAt: Long,
    val exerciseId: String,
    val reps: Int,
    val flaggedReps: Int,
)

/** A camera result with where its set is, as [CameraResultDao.allForExport] reads it. */
data class CameraResultRow(
    val sessionUid: String,
    val position: Int,
    val setIndex: Int,
    val exerciseId: String,
    val reps: Int,
    val flaggedReps: Int,
    val topCue: String?,
    val angleTraceJson: String,
)

@Dao
interface PlanDao {
    @Query("SELECT * FROM custom_plan ORDER BY createdAt")
    fun all(): Flow<List<CustomPlanEntity>>

    @Query("SELECT * FROM custom_plan ORDER BY createdAt")
    suspend fun allNow(): List<CustomPlanEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: CustomPlanEntity): Long

    @Query("SELECT id FROM custom_plan")
    suspend fun ids(): List<Long>

    @Query("DELETE FROM custom_plan WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM custom_plan")
    suspend fun deleteAll()
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM session_draft WHERE id = 1")
    fun watch(): Flow<SessionDraftEntity?>

    @Query("SELECT * FROM session_draft WHERE id = 1")
    suspend fun get(): SessionDraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(draft: SessionDraftEntity)

    @Query("DELETE FROM session_draft")
    suspend fun clear()
}
