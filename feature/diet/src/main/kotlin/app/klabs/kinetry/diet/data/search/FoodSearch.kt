package app.klabs.kinetry.diet.data.search

import app.klabs.kinetry.core.text.HindiFold
import app.klabs.kinetry.diet.data.pack.FoodHit
import app.klabs.kinetry.diet.data.pack.PackManager

/**
 * Food search over the base pack (docs/diet-plan.md §6.2): the typed text is folded with [HindiFold], each
 * word becomes a prefix term on its Hinglish key (daal/dhal → dal), FTS4 matches any of the indexed names and
 * aliases, and results come in match-quality order, then popularity ([FoodPackDao.search]). English and Hindi
 * work the same way ("dal", "दाल", "तड़का" typed either way). The query runs under [PackManager.withFoodDb], so
 * a pack swap or Remove waits for it instead of closing the database under it. A pack that is damaged on disk
 * gives no results rather than a crash. Returns nothing while no pack is installed (Quick add, D2).
 */
class FoodSearch(private val packs: PackManager) {
    suspend fun search(typed: String, limit: Int = 50): List<FoodHit> {
        val q = HindiFold.query(typed) ?: return emptyList()
        return try {
            packs.withFoodDb { db ->
                val dao = db.foods()
                val foods = dao.search(q.match, q.whole, q.keys, q.text, q.first, limit)
                if (foods.isEmpty()) return@withFoodDb emptyList()
                val portions = dao.portions(foods.map { it.id }).groupBy { it.foodId }
                foods.map { FoodHit(it, portions[it.id].orEmpty()) }
            }.orEmpty()
        } catch (e: android.database.SQLException) {
            emptyList()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // a CancellationException is an IllegalStateException: keep cancelling
        } catch (e: IllegalStateException) {
            // "attempt to re-open an already-closed object": a database closed while this query ran. PackManager
            // no longer closes under a reader, so this is a last guard; the next keystroke searches again.
            emptyList()
        }
    }
}
