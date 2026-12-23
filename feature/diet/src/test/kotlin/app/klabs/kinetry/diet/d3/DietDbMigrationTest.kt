package app.klabs.kinetry.diet.d3

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.klabs.kinetry.diet.data.user.DietDatabase
import app.klabs.kinetry.diet.data.user.WeighIn
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * diet.db migrations (docs/diet-plan.md §6.1, D3): a database made from each exported schema (feature/diet/schemas,
 * carried in debug assets) is filled, then opened through Room with [DietDatabase.MIGRATIONS]. Raising
 * [DietDatabase.VERSION] without a migration and its schema file fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DietDbMigrationTest {
    private val name = "diet-migration-test.db"

    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), DietDatabase::class.java)

    @Test fun everyVersionHasItsSchemaFile() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        for (v in 1..DietDatabase.VERSION) {
            val ok = runCatching { assets.open("${DietDatabase::class.java.canonicalName}/$v.json").close() }.isSuccess
            assertTrue(ok, "schema $v.json is missing from feature/diet/schemas")
        }
    }

    private fun fillV1(file: String) = helper.createDatabase(file, 1).apply {
        execSQL(
            "INSERT INTO diet_profile (id, birthYear, birthdayPassed, birthdayAnsweredYear, sexForEstimate, heightCm, activity, goal, ratePctPerWeek, gainPct, " +
                "goalWeightKg, dietPref, bmiCutoffs, goalStartedEpochDay, customKcal, disclaimerSeenAt, createdAt, updatedAt) " +
                "VALUES (1, 1990, NULL, NULL, 'M', 175.0, 'MODERATE', 'LOSE', 0.5, 5.0, NULL, 'VEG', 'ASIAN', 20000, NULL, 1, 1, 1)",
        )
        execSQL("INSERT INTO weigh_in (epochDay, kg, createdAt) VALUES (20000, 71.5, 1000)")
        execSQL("INSERT INTO weigh_in (epochDay, kg, createdAt) VALUES (20004, 71.1, 2000)")
        execSQL("INSERT INTO measurement (id, epochDay, waistCm, neckCm, hipCm, deviceBfPct, deviceLabel, createdAt) VALUES (1, 20001, 84.0, 37.0, NULL, NULL, NULL, 1500)")
        execSQL(
            "INSERT INTO food_log (id, uid, epochDay, slot, loggedAt, method, name, kcal, proteinG, carbsG, fatG, fibreG, isEstimate) " +
                "VALUES (1, 'u1', 20004, 'LUNCH', 3000, 'QUICK', 'Thali', 650.0, 20.0, 90.0, 22.0, 8.0, 1)",
        )
        execSQL("INSERT INTO flag_shown (kind, lastShownAt, dismissedAt) VALUES ('FAST_LOSS', 10, NULL)")
        close()
    }

    /** 1 → 2: weigh-ins keep their values and read as MANUAL; the profile reads bfForBmr off; target_edit exists. */
    @Test fun version1MigratesTo2KeepingEverything() {
        val file = "v1-to-2-$name"
        fillV1(file)
        val db = helper.runMigrationsAndValidate(file, 2, true, DietDatabase.MIGRATION_1_2)
        db.query("SELECT epochDay, kg, source FROM weigh_in ORDER BY epochDay").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(20000L, c.getLong(0))
            assertEquals(71.5, c.getDouble(1))
            assertEquals("MANUAL", c.getString(2))
            assertTrue(c.moveToNext())
            assertEquals("MANUAL", c.getString(2))
        }
        db.query("SELECT bfForBmr, goal FROM diet_profile").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertEquals("LOSE", c.getString(1))
        }
        db.execSQL("INSERT INTO target_edit (at, typedKcal, floorKcal) VALUES (5, 900, 1500)")
        db.close()
        // And Room opens it with today's classes.
        val room = Room.databaseBuilder(RuntimeEnvironment.getApplication(), DietDatabase::class.java, file)
            .addMigrations(*DietDatabase.MIGRATIONS).allowMainThreadQueries().build()
        helper.closeWhenFinished(room)
        val dao = room.diet()
        runBlocking {
            assertEquals(listOf(WeighIn(20000, 71.5, 1000, "MANUAL"), WeighIn(20004, 71.1, 2000, "MANUAL")), dao.weighInsNow())
            assertFalse(dao.profileNow()!!.bfForBmr)
            assertEquals(1, dao.belowFloorEditsSince(0))
            assertEquals(84.0, dao.measurementsNow().single().waistCm)
            assertEquals(650.0, dao.allEntries().single().kcal)
            assertEquals(10L, dao.flag("FAST_LOSS")!!.lastShownAt)
        }
    }

    @Test fun eachOldVersionOpensWithTheMigrations() {
        for (v in 1..DietDatabase.VERSION) {
            val file = "v$v-$name"
            if (v == 1) fillV1(file) else helper.createDatabase(file, v).close()
            val db = Room.databaseBuilder(RuntimeEnvironment.getApplication(), DietDatabase::class.java, file)
                .addMigrations(*DietDatabase.MIGRATIONS).allowMainThreadQueries().build()
            helper.closeWhenFinished(db)
            runBlocking { db.diet().weighInsNow() }
        }
    }
}
