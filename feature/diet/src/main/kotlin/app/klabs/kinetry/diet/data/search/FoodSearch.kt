package app.klabs.kinetry.diet.data.search

import app.klabs.kinetry.core.text.HindiFold
import app.klabs.kinetry.diet.data.pack.FoodHit
import app.klabs.kinetry.diet.data.pack.PackManager

/**
 * Food search over the base pack (docs/diet-plan.md §6.2): the typed text is folded with [HindiFold], each
 * word becomes a prefix term, FTS4 matches any of the indexed names and aliases, and results come in
 * popularity order. English and Hindi work the same way ("dal", "दाल", "तड़का" typed either way).
 * Returns nothing while no pack is installed (search then offers Quick add, D2).
 */
class FoodSearch(private val packs: PackManager) {
    suspend fun search(typed: String, limit: Int = 50): List<FoodHit> {
        val match = HindiFold.ftsQuery(typed) ?: return emptyList()
        val dao = packs.foodDb()?.foods() ?: return emptyList()
        val foods = dao.search(match, limit)
        if (foods.isEmpty()) return emptyList()
        val portions = dao.portions(foods.map { it.id }).groupBy { it.foodId }
        return foods.map { FoodHit(it, portions[it.id].orEmpty()) }
    }
}
