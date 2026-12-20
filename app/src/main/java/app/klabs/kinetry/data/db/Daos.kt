package app.klabs.kinetry.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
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

    @Insert
    suspend fun insert(session: WorkoutSessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSets(sets: List<LoggedSetEntity>)

    @Update
    suspend fun update(session: WorkoutSessionEntity)

    @Update
    suspend fun updateSet(set: LoggedSetEntity)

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

    @Query("SELECT * FROM camera_result WHERE setId = :setId")
    suspend fun forSet(setId: Long): List<CameraResultEntity>
}

@Dao
interface PlanDao {
    @Query("SELECT * FROM custom_plan ORDER BY createdAt")
    fun all(): Flow<List<CustomPlanEntity>>

    @Query("SELECT * FROM custom_plan ORDER BY createdAt")
    suspend fun allNow(): List<CustomPlanEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: CustomPlanEntity): Long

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
