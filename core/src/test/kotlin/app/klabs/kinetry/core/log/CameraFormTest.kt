package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.training.InsightKind
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Progress → Camera form: % of reps counted per session, per move, with one plain sentence. */
class CameraFormTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16)
    private fun at(d: LocalDate, h: Int = 7) = d.atTime(h, 0).toInstant(zone).toEpochMilli()
    private fun row(uid: String, d: LocalDate, id: String, good: Int, bad: Int) = CameraFormRow(uid, at(d), id, good, bad)

    @Test fun oneSessionsSetsAddUpAndHoldsAreLeftOut() {
        val d = today.minusDays(2)
        val rows = listOf(
            row("a", d, "squat", 6, 2), row("a", d, "squat", 8, 0),
            row("a", d, "tree_pose", 0, 0),
        )
        val s = CameraForm.series(rows, today, 4, zone)
        assertEquals(listOf("squat"), s.map { it.exerciseId })
        val p = s.single().points.single()
        assertEquals(14, p.good); assertEquals(16, p.attempts); assertEquals(88, p.percent)
    }

    @Test fun onlyTheRangeCountsAndTheMovePractisedLastLeads() {
        val rows = listOf(
            row("old", today.minusWeeks(8), "squat", 1, 9),
            row("b", today.minusDays(9), "squat", 5, 5),
            row("c", today.minusDays(1), "push_up", 8, 2),
            row("d", today.plusDays(1), "squat", 9, 1),
        )
        val s = CameraForm.series(rows, today, 4, zone)
        assertEquals(listOf("push_up", "squat"), s.map { it.exerciseId })
        assertEquals(listOf(50), s[1].points.map { it.percent })
    }

    @Test fun theSentenceTellsTheFirstTheRiseOrTheSteadyShareNeverADrop() {
        val first = CameraFormSeries("squat", listOf(CameraFormPoint(today, 8, 10)))
        assertEquals("Squat: 80% of reps counted in your first camera session", CameraForm.insight("Squat", first).text)
        val rising = CameraFormSeries("squat", listOf(6, 6, 7, 8, 9, 9).mapIndexed { i, g -> CameraFormPoint(today.minusWeeks(6L - i), g, 10) })
        val up = CameraForm.insight("Squat", rising)
        assertEquals(InsightKind.FORM_UP, up.kind)
        assertEquals("Squat: 87% of reps counted lately, up from 63%", up.text)
        val falling = CameraFormSeries("squat", listOf(9, 9, 8, 7, 6, 6).mapIndexed { i, g -> CameraFormPoint(today.minusWeeks(6L - i), g, 10) })
        val steady = CameraForm.insight("Squat", falling)
        assertEquals(InsightKind.FORM_STEADY, steady.kind)
        assertEquals("Squat: 75% of reps counted across 6 camera sessions", steady.text)
        assertTrue("down" !in steady.text && "drop" !in steady.text)
    }
}
