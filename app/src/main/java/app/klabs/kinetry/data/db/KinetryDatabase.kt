package app.klabs.kinetry.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** The training log. Schema files for each version are exported to app/schemas and kept in git. */
@Database(
    entities = [
        WorkoutSessionEntity::class,
        LoggedSetEntity::class,
        CameraResultEntity::class,
        CustomPlanEntity::class,
        SessionDraftEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class KinetryDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun cameraResults(): CameraResultDao
    abstract fun plans(): PlanDao
    abstract fun drafts(): DraftDao

    companion object {
        const val NAME = "kinetry.db"

        fun build(context: Context): KinetryDatabase =
            Room.databaseBuilder(context.applicationContext, KinetryDatabase::class.java, NAME).build()

        /** For tests: nothing touches disk. */
        fun inMemory(context: Context): KinetryDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, KinetryDatabase::class.java).allowMainThreadQueries().build()
    }
}
