package app.klabs.kinetry.diet.data.pack

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/**
 * The base food pack (`food-base-vN-sS.db`), built by tools/diet-data from this class's exported schema
 * (feature/diet/schemas/) and opened read-only in place (docs/diet-plan.md §6.2). Values are per 100 g
 * (per 100 ml when [Food.isLiquid]).
 *
 * The DAO is suspend-only: a Flow would make Room create TEMP triggers, which `PRAGMA query_only` rejects
 * (PackDaoSuspendOnlyTest).
 */
@Database(entities = [Food::class, Portion::class, FoodFts::class, PackInfo::class], version = 1, exportSchema = true)
abstract class FoodPackDatabase : RoomDatabase() {
    abstract fun foods(): FoodPackDao
}

@Entity(tableName = "food")
data class Food(
    /** "kin:dal-tadka", "usda:171705", "cofid:11-845". */
    @PrimaryKey val id: String,
    val source: String,
    val sourceId: String,
    val nameEn: String,
    val nameHi: String?,
    /** [nameHi] folded by HindiFold, for search. */
    val nameHiFold: String?,
    val nameHiLatn: String?,
    /** Space-separated search words (source name, Hinglish spellings, Devanagari variants, folded). */
    val aliases: String,
    /** CEREAL | PULSE_PROTEIN | VEG_FRUIT | DAIRY | FAT_SUGAR | DRINK | MIXED | OTHER. */
    val foodGroup: String,
    /** VEG | EGG | NONVEG | UNKNOWN. Set only for Kinetry dishes and curated staples. */
    val dietTag: String,
    val isDish: Int,
    val isLiquid: Int,
    val densityGPerMl: Double?,
    val kcal: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fibreG: Double,
    val sugarG: Double?,
    val sodiumMg: Double?,
    val satFatG: Double?,
    val kcalLow: Double?,
    val kcalHigh: Double?,
    val oilGPer100g: Double?,
    /** Source quality: Kinetry dish 5 > Foundation 4 > SR Legacy 3 > CoFID 2 > FNDDS 1. */
    val quality: Int,
    val popularity: Int,
    val defaultPortionId: Int?,
)

@Entity(tableName = "portion", indices = [Index("foodId")])
data class Portion(
    @PrimaryKey val id: Int,
    val foodId: String,
    /** katori, roti, cup, glass, plate, bowl, piece, tbsp, tsp, slice, serving, g, ml. */
    val unit: String,
    val sizeTag: String?,
    val labelEn: String,
    val labelHi: String,
    val grams: Double,
)

/** Full-text index over [Food] (FTS4, `simple` tokenizer: Devanagari words stay whole). */
@Fts4(contentEntity = Food::class)
@Entity(tableName = "food_fts")
data class FoodFts(
    val nameEn: String,
    val nameHiFold: String?,
    val nameHiLatn: String?,
    val aliases: String,
)

@Entity(tableName = "pack_info")
data class PackInfo(
    @PrimaryKey val key: String,
    val value: String,
)

/** A food with its portions, as search shows it. */
data class FoodHit(val food: Food, val portions: List<Portion>)

@Dao
interface FoodPackDao {
    /**
     * Food search (docs/diet-plan.md §6.2); the arguments are the parts of a `HindiFold.Query`. Every row that
     * matches [match] (the Hinglish keys) gets a match tier:
     * 0. the name is exactly the typed text or its plural (the part before "(", "," or " /", or after " / "):
     *    "sugar" → "Sugars, granulated";
     * 1. every typed word is a whole word of the row, as typed;
     * 2. the name starts with the first typed word;
     * 3. every key is a whole word of the row ("dhal" → dal tadka);
     * 4. other prefix matches;
     * 5. the first typed word is only in the name's qualifier, such as "Black coffee (no sugar)" for "sugar".
     * Order: Kinetry's own dishes and staples in tiers 0–1 first; then every other row by tier, so a source food
     * (USDA/CoFID) that matches better comes before a Kinetry row that matches worse ("sugar" puts "Sugars,
     * granulated" above chai); then popularity, source quality and shorter name.
     * tools/diet-data/tests/test_d1_tester.py runs this exact SQL on built packs (SEARCH_SQL): keep them equal.
     */
    @Query(
        """SELECT food.* FROM food JOIN (
             SELECT f.rowid AS hit, CASE
               WHEN f.nameEn LIKE :text OR f.nameEn LIKE :text || ' (%' OR f.nameEn LIKE :text || ',%'
                 OR f.nameEn LIKE :text || ' /%' OR f.nameEn LIKE '% / ' || :text
                 OR f.nameEn LIKE :text || 's' OR f.nameEn LIKE :text || 's,%' OR f.nameEn LIKE :text || 's (%'
                 OR f.nameHiFold = :text OR f.nameHiFold LIKE :text || ' (%' OR f.nameHiLatn LIKE :text THEN 0
               WHEN instr(f.nameEn, '(') > 0 AND substr(f.nameEn, instr(f.nameEn, '(')) LIKE '%' || :first || '%'
                 AND ' ' || replace(replace(replace(substr(f.nameEn, 1, instr(f.nameEn, '(') - 1), ',', ' '), '/', ' '), '-', ' ') NOT LIKE '% ' || :first || '%'
                 AND ' ' || replace(f.aliases, lower(f.nameEn), ' ') NOT LIKE '% ' || :first || '%'
                 AND ' ' || coalesce(f.nameHiFold, '') || ' ' || coalesce(f.nameHiLatn, '') NOT LIKE '% ' || :first || '%' THEN 5
               WHEN f.rowid IN (SELECT rowid FROM food_fts WHERE food_fts MATCH :whole) THEN 1
               WHEN f.nameEn LIKE :first || '%' OR f.nameHiFold LIKE :first || '%' OR f.nameHiLatn LIKE :first || '%' THEN 2
               WHEN f.rowid IN (SELECT rowid FROM food_fts WHERE food_fts MATCH :keys) THEN 3
               ELSE 4
             END AS tier
             FROM food AS f JOIN food_fts ON f.rowid = food_fts.rowid
             WHERE food_fts MATCH :match
           ) AS t ON food.rowid = t.hit
           ORDER BY CASE WHEN t.tier <= 1 THEN food.source = 'kinetry' ELSE 0 END DESC, t.tier,
             food.popularity DESC, food.quality DESC, length(food.nameEn)
           LIMIT :limit"""
    )
    suspend fun search(match: String, whole: String, keys: String, text: String, first: String, limit: Int): List<Food>

    @Query("SELECT * FROM food WHERE id = :id")
    suspend fun food(id: String): Food?

    @Query("SELECT * FROM food WHERE id IN (:ids)")
    suspend fun foods(ids: List<String>): List<Food>

    @Query("SELECT * FROM portion WHERE foodId IN (:ids) ORDER BY foodId, id")
    suspend fun portions(ids: List<String>): List<Portion>

    @Query("SELECT COUNT(*) FROM food")
    suspend fun count(): Int

    @Query("SELECT value FROM pack_info WHERE `key` = :key")
    suspend fun info(key: String): String?
}
