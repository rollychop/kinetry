package app.klabs.kinetry.diet.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.klabs.kinetry.diet.data.user.DietDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * diet.db opens from every shipped schema version with today's code (docs/release-checklist.md "In-app updates":
 * a forced update must never lose the diary). A database made from each version's exported schema (schemas/,
 * carried in debug assets) is filled, then opened through Room with [DietDatabase.MIGRATIONS]; the oldest version
 * also steps to the newest in one go and is validated against the current schema. Raising
 * [DietDatabase.VERSION] without its schema file and a migration fails here.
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
            assertTrue("schema $v.json is missing from feature/diet/schemas", ok)
        }
    }

    @Test fun everyVersionHasAMigrationToTheNext() {
        val steps = DietDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }.toSet()
        for (v in 1 until DietDatabase.VERSION) assertTrue("no migration $v → ${v + 1}", (v to v + 1) in steps)
    }

    @Test fun eachOldVersionOpensWithTheMigrations() {
        for (v in 1..DietDatabase.VERSION) {
            val file = "v$v-$name"
            helper.createDatabase(file, v).apply {
                execSQL("INSERT INTO water (epochDay, ml) VALUES (20000, 750)")
                execSQL("INSERT INTO weigh_in (epochDay, kg, createdAt) VALUES (20000, 71.5, 1000)")
                close()
            }
            val db = Room.databaseBuilder(RuntimeEnvironment.getApplication(), DietDatabase::class.java, file)
                .addMigrations(*DietDatabase.MIGRATIONS)
                .allowMainThreadQueries()
                .build()
            helper.closeWhenFinished(db)
            db.openHelper.readableDatabase.query("SELECT ml FROM water WHERE epochDay = 20000").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(750, c.getInt(0))
            }
            db.openHelper.readableDatabase.query("SELECT kg FROM weigh_in").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(71.5, c.getDouble(0), 0.001)
            }
        }
    }

    /** The oldest schema in the field straight to the newest, validated column by column. */
    @Test fun oldestStepsToNewestInOneGo() {
        val file = "oldest-$name"
        helper.createDatabase(file, 1).apply {
            execSQL("INSERT INTO water (epochDay, ml) VALUES (1, 250)")
            close()
        }
        helper.runMigrationsAndValidate(file, DietDatabase.VERSION, true, *DietDatabase.MIGRATIONS).close()
    }

    /** No database may fall back to deleting itself when a migration is missing. */
    @Test fun noDestructiveFallbackAnywhere() {
        val root = File(System.getProperty("kinetry.root") ?: error("kinetry.root not set"))
        val hits = listOf("app/src/main", "feature/diet/src/main", "core").map { File(root, it) }.filter { it.exists() }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" && "/build/" !in it.path }.toList() }
            .filter { f -> f.readLines().any { l -> "fallbackToDestructiveMigration" in l && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") } }
        assertTrue("destructive fallback in ${hits.map { it.relativeTo(root) }}", hits.isEmpty())
    }
}
