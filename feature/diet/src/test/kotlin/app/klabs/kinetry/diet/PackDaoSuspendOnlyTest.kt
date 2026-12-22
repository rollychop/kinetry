package app.klabs.kinetry.diet

import app.klabs.kinetry.diet.data.pack.BarcodeDao
import app.klabs.kinetry.diet.data.pack.FoodPackDao
import kotlin.coroutines.Continuation
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Pack DAOs expose only suspend functions (docs/diet-plan.md §6.2): a Flow, LiveData or PagingSource would make
 * Room create TEMP triggers, which the read-only pack connection (`PRAGMA query_only`) rejects.
 */
class PackDaoSuspendOnlyTest {
    @Test
    fun everyPackDaoMethodSuspends() {
        for (dao in listOf(FoodPackDao::class.java, BarcodeDao::class.java)) {
            val methods = dao.declaredMethods.filter { !it.isSynthetic }
            assertTrue(methods.isNotEmpty())
            for (m in methods) {
                assertTrue(
                    m.parameterTypes.lastOrNull() == Continuation::class.java,
                    "${dao.simpleName}.${m.name} must be a suspend function",
                )
            }
        }
    }
}
