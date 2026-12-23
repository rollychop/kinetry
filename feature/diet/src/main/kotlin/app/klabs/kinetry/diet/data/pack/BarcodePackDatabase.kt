package app.klabs.kinetry.diet.data.pack

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/**
 * The India barcode pack (`food-barcode-in-vN-sS.db`): products from the Open Food Facts export under the
 * ODbL, in its own file so the licence stays with it (docs/diet-plan.md §6.2, §8.2). Never merged with the
 * base pack and never encrypted. Read-only, suspend-only like [FoodPackDatabase]. Read by the barcode scan (D4).
 */
@Database(entities = [Product::class, PackInfo::class], version = 1, exportSchema = true)
abstract class BarcodePackDatabase : RoomDatabase() {
    abstract fun products(): BarcodeDao
}

@Entity(tableName = "product")
data class Product(
    /** The GTIN as printed (EAN-13, EAN-8, UPC-A). */
    @PrimaryKey val code: String,
    val name: String,
    val brand: String?,
    val quantityLabel: String?,
    val kcal: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fibreG: Double?,
    val sugarG: Double?,
    val sodiumMg: Double?,
    val servingG: Double?,
    val dietTag: String,
    val quality: Int,
)

@Dao
interface BarcodeDao {
    @Query("SELECT * FROM product WHERE code = :code")
    suspend fun product(code: String): Product?

    /** The first product filed under any of [codes] (the spellings of one number, [app.klabs.kinetry.core.diet.Gtin.candidates]). */
    @Query("SELECT * FROM product WHERE code IN (:codes) ORDER BY quality DESC, length(code) DESC LIMIT 1")
    suspend fun productAny(codes: List<String>): Product?

    @Query("SELECT COUNT(*) FROM product")
    suspend fun count(): Int

    @Query("SELECT value FROM pack_info WHERE `key` = :key")
    suspend fun info(key: String): String?
}
