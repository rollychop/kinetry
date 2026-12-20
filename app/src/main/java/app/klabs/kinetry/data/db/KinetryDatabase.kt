package app.klabs.kinetry.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration

/** The training log. Schema files for each version are exported to app/schemas and kept in git. */
@Database(
    entities = [
        WorkoutSessionEntity::class,
        LoggedSetEntity::class,
        CameraResultEntity::class,
        CustomPlanEntity::class,
        SessionDraftEntity::class,
    ],
    version = KinetryDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class KinetryDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun cameraResults(): CameraResultDao
    abstract fun plans(): PlanDao
    abstract fun drafts(): DraftDao

    companion object {
        const val NAME = "kinetry.db"

        /**
         * The schema version. Raising it needs a [Migration] in [MIGRATIONS] from every older version
         * and its schema file in app/schemas; DbMigrationTest opens each old version with them.
         */
        const val VERSION = 1

        /** Migrations between schema versions (none yet). There is no destructive fallback. */
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun build(context: Context): KinetryDatabase =
            Room.databaseBuilder(context.applicationContext, KinetryDatabase::class.java, NAME).addMigrations(*MIGRATIONS).build()

        /** For tests: nothing touches disk. */
        fun inMemory(context: Context): KinetryDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, KinetryDatabase::class.java).allowMainThreadQueries().build()
    }
}
