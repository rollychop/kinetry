package app.klabs.kinetry.core.diet

import kotlin.test.Test
import kotlin.test.assertEquals

/** BN §6 test vectors for the energy formulas. */
class EnergyTest {
    @Test fun mifflinMale() = assertEquals(1648.75, Energy.bmrMifflin(EstimateSex.M, 70.0, 175.0, 30), 1e-9)

    @Test fun mifflinFemale() = assertEquals(1269.0, Energy.bmrMifflin(EstimateSex.F, 58.0, 160.0, 30), 1e-9)

    @Test fun mifflinNotSaidAveragesTheConstants() {
        val m = Energy.bmrMifflin(EstimateSex.M, 64.0, 168.0, 40)
        val f = Energy.bmrMifflin(EstimateSex.F, 64.0, 168.0, 40)
        assertEquals((m + f) / 2, Energy.bmrMifflin(EstimateSex.X, 64.0, 168.0, 40), 1e-9)
    }

    @Test fun katch() = assertEquals(1579.6, Energy.bmrKatch(56.0), 1e-9)

    @Test fun tdeeUsesThePal() {
        assertEquals(1648.75 * 1.55, Energy.tdee(1648.75, Activity.MODERATE), 1e-9)
        assertEquals(listOf(1.2, 1.375, 1.55, 1.725, 1.9), Activity.entries.map { it.pal })
    }
}
