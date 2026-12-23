package app.klabs.kinetry.diet.data.user

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The user's diet data (`diet.db`, docs/diet-plan.md §6.1): profile, food log, water, weigh-ins, measurements,
 * custom foods, favourites, saved plates, target history and flag throttling. Kept apart from the training log
 * so its migrations and "Delete diet data" stay independent, and left out of Google cloud backup (§6.4).
 * The safety answer is never stored here (§3.2: `no_backup/diet/safety.json`).
 */
@Database(
    entities = [
        DietProfile::class, WeighIn::class, Measurement::class, FoodLogEntry::class, DayStatus::class,
        Water::class, Favourite::class, CustomFood::class, Plate::class, PlateItem::class,
        TargetSnapshot::class, FlagShown::class,
    ],
    version = DietDatabase.VERSION,
    exportSchema = true,
)
abstract class DietDatabase : RoomDatabase() {
    abstract fun diet(): DietDao

    companion object {
        const val NAME = "diet.db"

        /**
         * The schema version. Raising it needs a migration in [MIGRATIONS] from every older version and the new
         * schema file in schemas/ (DietDbMigrationTest fails otherwise). There is no destructive fallback: an
         * update (forced ones too, docs/release-checklist.md "In-app updates") must never lose the diary.
         */
        const val VERSION = 1

        /** Migrations between schema versions (none yet: version 1 is the first shipped). */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = arrayOf()

        fun build(context: Context): DietDatabase =
            Room.databaseBuilder(context.applicationContext, DietDatabase::class.java, NAME).addMigrations(*MIGRATIONS).build()

        fun inMemory(context: Context): DietDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, DietDatabase::class.java).allowMainThreadQueries().build()
    }
}

/** One row (id 1): the setup answers. Enums are stored by name. */
@Entity(tableName = "diet_profile")
data class DietProfile(
    @PrimaryKey val id: Int = 1,
    /** Null when it was skipped: no age, so the diary has no numbers (§3.1). */
    val birthYear: Int? = null,
    /** The answer to "Have you had your birthday this year?", asked only when the year alone gives 18. */
    val birthdayPassed: Boolean? = null,
    /** The year [birthdayPassed] was given in; an answer from an earlier year doesn't count (Safety.effectiveAge). */
    val birthdayAnsweredYear: Int? = null,
    /** M | F | X ("prefer not to say"). */
    val sexForEstimate: String = "X",
    val heightCm: Double? = null,
    /** SEDENTARY | LIGHT | MODERATE | VERY | EXTREME. */
    val activity: String = "LIGHT",
    /** LOSE | MAINTAIN | GAIN | TRACK. */
    val goal: String = "TRACK",
    val ratePctPerWeek: Double = 0.5,
    val gainPct: Double = 5.0,
    val goalWeightKg: Double? = null,
    /** VEG | EGG | NONVEG | ANY. */
    val dietPref: String = "ANY",
    /** ASIAN | WHO. */
    val bmiCutoffs: String = "ASIAN",
    /** Set whenever the goal or pace changes (adaptive TDEE ignores the first week of a deficit, D3). */
    val goalStartedEpochDay: Long = 0,
    val customKcal: Int? = null,
    val disclaimerSeenAt: Long = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** One weigh-in per day; the last entry of a day wins. */
@Entity(tableName = "weigh_in")
data class WeighIn(@PrimaryKey val epochDay: Long, val kg: Double, val createdAt: Long)

@Entity(tableName = "measurement", indices = [Index("epochDay")])
data class Measurement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val waistCm: Double? = null,
    val neckCm: Double? = null,
    val hipCm: Double? = null,
    val deviceBfPct: Double? = null,
    val deviceLabel: String? = null,
    val createdAt: Long,
)

/**
 * A logged food. Totals and the per-100 g values are a COPY made at log time, so pack updates and pack removal
 * never change history, and an edit recomputes from the copy (§6.1).
 */
@Entity(
    tableName = "food_log",
    indices = [Index(value = ["epochDay", "slot"]), Index(value = ["uid"], unique = true), Index(value = ["foodRef", "loggedAt"])],
)
data class FoodLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String,
    val epochDay: Long,
    /** A [app.klabs.kinetry.core.diet.MealSlot] name. */
    val slot: String,
    val loggedAt: Long,
    /** "base:kin:dal-tadka", "base:usda:171705", "custom:12"; null for Quick add. */
    val foodRef: String? = null,
    val packVersion: Int? = null,
    /** SEARCH | RECENT | FAVOURITE | CUSTOM | QUICK | BARCODE | PHOTO | REPEAT | PLATE. */
    val method: String,
    val name: String,
    val nameHi: String? = null,
    val unit: String? = null,
    val unitCount: Double? = null,
    /** S | M | L. */
    val sizeTag: String? = null,
    val grams: Double? = null,
    /** LIGHT | MEDIUM | RICH. */
    val oilLevel: String? = null,
    val kcal100: Double? = null,
    val protein100: Double? = null,
    val carbs100: Double? = null,
    val fat100: Double? = null,
    val fibre100: Double? = null,
    val oilGPer100g: Double? = null,
    val gramsPerUnit: Double? = null,
    val kcal: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fibreG: Double,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
    val kcalLow: Double? = null,
    val kcalHigh: Double? = null,
    /** A [app.klabs.kinetry.core.diet.FoodGroup] name. */
    val foodGroup: String? = null,
    @ColumnInfo(defaultValue = "1") val isEstimate: Boolean = true,
    val barcode: String? = null,
    /** Per-100 g low/high kcal copied with the food, so a range survives an edit after the pack is gone. */
    val kcalLow100: Double? = null,
    val kcalHigh100: Double? = null,
)

/** "Is today's log complete?" (adaptive TDEE counts complete days only) and the Occasion day switch. */
@Entity(tableName = "day_status")
data class DayStatus(@PrimaryKey val epochDay: Long, val complete: Boolean? = null, val occasion: Boolean = false)

@Entity(tableName = "water")
data class Water(@PrimaryKey val epochDay: Long, val ml: Int)

@Entity(tableName = "favourite")
data class Favourite(@PrimaryKey val foodRef: String, val name: String, val addedAt: Long)

/** A food the user typed in, per 100 g or per serving (many Indian packs print per-pack values only). */
@Entity(tableName = "custom_food", indices = [Index(value = ["barcode"], unique = true)])
data class CustomFood(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val nameHi: String? = null,
    /** PER_100G | PER_SERVING. */
    val basis: String,
    val kcal: Double,
    val proteinG: Double = 0.0,
    val carbsG: Double = 0.0,
    val fatG: Double = 0.0,
    val fibreG: Double = 0.0,
    val servingLabel: String,
    /** Null allowed only for PER_SERVING: such a food is logged in servings only. */
    val servingG: Double? = null,
    val barcode: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

/** A saved plate ("Usual lunch: 2 roti + dal + sabzi + curd"). */
@Entity(tableName = "plate")
data class Plate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "plate_item",
    indices = [Index("plateId")],
    foreignKeys = [ForeignKey(entity = Plate::class, parentColumns = ["id"], childColumns = ["plateId"], onDelete = ForeignKey.CASCADE)],
)
data class PlateItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val plateId: Long,
    val position: Int,
    val foodRef: String? = null,
    val name: String,
    val nameHi: String? = null,
    val unit: String? = null,
    val unitCount: Double? = null,
    val sizeTag: String? = null,
    val grams: Double? = null,
    val oilLevel: String? = null,
    val kcal100: Double? = null,
    val protein100: Double? = null,
    val carbs100: Double? = null,
    val fat100: Double? = null,
    val fibre100: Double? = null,
    val oilGPer100g: Double? = null,
    val gramsPerUnit: Double? = null,
    val kcal: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fibreG: Double,
    val foodGroup: String? = null,
    val kcalLow100: Double? = null,
    val kcalHigh100: Double? = null,
)

data class PlateWithItems(
    @Embedded val plate: Plate,
    @Relation(parentColumn = "id", entityColumn = "plateId") val items: List<PlateItem>,
) {
    val sorted: List<PlateItem> get() = items.sortedBy { it.position }
}

/** Explains every target change (adaptive TDEE writes these in D3). */
@Entity(tableName = "target_snapshot")
data class TargetSnapshot(
    @PrimaryKey val weekStartEpochDay: Long,
    val tdeePrior: Double,
    val tdeeObs: Double? = null,
    val confidence: Double,
    val tdeeUsed: Double,
    val kcalTarget: Int,
    val proteinG: Int,
    val fibreG: Int,
    val waterMl: Int,
    val floorApplied: Boolean,
    val reason: String,
)

/** When each gentle flag kind was last shown (at most once per 14 days, §3.4). */
@Entity(tableName = "flag_shown")
data class FlagShown(@PrimaryKey val kind: String, val lastShownAt: Long, val dismissedAt: Long? = null)

@Dao
abstract class DietDao {
    // Profile
    @Query("SELECT * FROM diet_profile WHERE id = 1")
    abstract fun profile(): Flow<DietProfile?>

    @Query("SELECT * FROM diet_profile WHERE id = 1")
    abstract suspend fun profileNow(): DietProfile?

    @Upsert
    abstract suspend fun saveProfile(p: DietProfile)

    // Food log
    @Query("SELECT * FROM food_log WHERE epochDay = :day ORDER BY loggedAt, id")
    abstract fun entries(day: Long): Flow<List<FoodLogEntry>>

    @Query("SELECT * FROM food_log WHERE epochDay = :day ORDER BY loggedAt, id")
    abstract suspend fun entriesNow(day: Long): List<FoodLogEntry>

    @Query("SELECT * FROM food_log WHERE epochDay = :day AND slot = :slot ORDER BY loggedAt, id")
    abstract suspend fun slotEntries(day: Long, slot: String): List<FoodLogEntry>

    @Query("SELECT * FROM food_log WHERE id = :id")
    abstract suspend fun entry(id: Long): FoodLogEntry?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(e: FoodLogEntry): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertAll(e: List<FoodLogEntry>): List<Long>

    /** Undo puts the same row back; a second tap on Undo finds it there and does nothing. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIgnore(e: FoodLogEntry): Long

    @Update
    abstract suspend fun update(e: FoodLogEntry)

    @Query("DELETE FROM food_log WHERE id = :id")
    abstract suspend fun delete(id: Long)

    /**
     * Recent: the latest entry of each of the last 20 distinct foods. Quick adds (no foodRef) are left out, or
     * they would all collapse into one row (R12).
     */
    @Query(
        """SELECT f.* FROM food_log f
           JOIN (SELECT foodRef AS ref, MAX(loggedAt) AS lastAt FROM food_log WHERE foodRef IS NOT NULL GROUP BY foodRef) r
             ON f.foodRef = r.ref AND f.loggedAt = r.lastAt
           GROUP BY f.foodRef ORDER BY f.loggedAt DESC LIMIT 20"""
    )
    abstract fun recent(): Flow<List<FoodLogEntry>>

    /** The latest entry of [ref], to rebuild a food that is no longer in any pack. */
    @Query("SELECT * FROM food_log WHERE foodRef = :ref ORDER BY loggedAt DESC LIMIT 1")
    abstract suspend fun latestOf(ref: String): FoodLogEntry?

    @Query("SELECT DISTINCT foodRef FROM food_log WHERE foodRef IN (:refs)")
    abstract suspend fun loggedRefs(refs: List<String>): List<String>

    @Query("SELECT kcal FROM food_log WHERE epochDay BETWEEN :from AND :to")
    abstract suspend fun kcalBetween(from: Long, to: Long): List<Double>

    // Water and day status
    @Query("SELECT * FROM water WHERE epochDay = :day")
    abstract fun water(day: Long): Flow<Water?>

    @Upsert
    abstract suspend fun saveWater(w: Water)

    @Query("SELECT * FROM day_status WHERE epochDay = :day")
    abstract fun dayStatus(day: Long): Flow<DayStatus?>

    @Query("SELECT * FROM day_status WHERE epochDay = :day")
    abstract suspend fun dayStatusNow(day: Long): DayStatus?

    @Upsert
    abstract suspend fun saveDayStatus(s: DayStatus)

    // Favourites
    @Query("SELECT * FROM favourite ORDER BY addedAt DESC")
    abstract fun favourites(): Flow<List<Favourite>>

    @Upsert
    abstract suspend fun saveFavourite(f: Favourite)

    @Query("DELETE FROM favourite WHERE foodRef = :ref")
    abstract suspend fun deleteFavourite(ref: String)

    // Custom foods
    @Query("SELECT * FROM custom_food ORDER BY updatedAt DESC")
    abstract fun customFoods(): Flow<List<CustomFood>>

    @Query("SELECT * FROM custom_food WHERE id = :id")
    abstract suspend fun customFood(id: Long): CustomFood?

    @Query("SELECT * FROM custom_food WHERE name LIKE :like OR nameHi LIKE :like ORDER BY updatedAt DESC LIMIT 20")
    abstract suspend fun searchCustom(like: String): List<CustomFood>

    @Upsert
    abstract suspend fun saveCustom(f: CustomFood): Long

    @Query("DELETE FROM custom_food WHERE id = :id")
    abstract suspend fun deleteCustom(id: Long)

    // Plates
    @Transaction
    @Query("SELECT * FROM plate ORDER BY updatedAt DESC")
    abstract fun plates(): Flow<List<PlateWithItems>>

    @Transaction
    @Query("SELECT * FROM plate WHERE id = :id")
    abstract suspend fun plate(id: Long): PlateWithItems?

    @Transaction
    @Query("SELECT * FROM plate WHERE name LIKE :like ORDER BY updatedAt DESC LIMIT 10")
    abstract suspend fun searchPlates(like: String): List<PlateWithItems>

    @Insert
    abstract suspend fun insertPlate(p: Plate): Long

    @Update
    abstract suspend fun updatePlate(p: Plate)

    @Insert
    abstract suspend fun insertPlateItems(items: List<PlateItem>)

    @Query("DELETE FROM plate WHERE id = :id")
    abstract suspend fun deletePlate(id: Long)

    @Transaction
    open suspend fun savePlate(name: String, items: List<PlateItem>, now: Long): Long {
        val id = insertPlate(Plate(name = name, createdAt = now, updatedAt = now))
        insertPlateItems(items.mapIndexed { i, it -> it.copy(id = 0, plateId = id, position = i) })
        return id
    }

    // Weigh-ins (D2 keeps the setup weight; the trend comes in D3)
    @Query("SELECT * FROM weigh_in ORDER BY epochDay DESC LIMIT 1")
    abstract fun latestWeighIn(): Flow<WeighIn?>

    @Upsert
    abstract suspend fun saveWeighIn(w: WeighIn)

    // Flags
    @Query("SELECT * FROM flag_shown WHERE kind = :kind")
    abstract suspend fun flag(kind: String): FlagShown?

    @Upsert
    abstract suspend fun saveFlag(f: FlagShown)
}
