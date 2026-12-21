package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.training.InsightKind
import app.klabs.kinetry.core.training.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Today's use of the log: done markers on the week strip and the last-session sentence. */
class LogModelTest {
    private val repo = TestData.repo
    private val zone = ZoneOffset.UTC
    private val history = TestData.history
    private val today = TestData.wednesday

    @Test fun weekStripShowsWhatWasDone() {
        val done = LogModel.doneByDay(history, zone) { repo.exercise(it)?.discipline }
        val week = LogModel.withDone(TodayModel.week(repo, TestData.planned, today), done)
        val monday = week.first()
        assertEquals(listOf(Discipline.STRENGTH), monday.done)
        val tuesday = week[1]
        assertEquals(listOf(Discipline.CARDIO), tuesday.done)
        assertTrue(week.drop(2).all { it.done.isEmpty() })
    }

    @Test fun lastSessionSentence() {
        val names = { d: Discipline -> d.name.lowercase() }
        val run = history.first()
        assertEquals("run-2026-12-15", run.uid)
        val minutes = LogModel.lastInsight(run, history, repo, today, WeightUnit.KG, zone, names)!!
        // About the session itself, not the week.
        assertTrue(minutes.kind in setOf(InsightKind.SESSION_MINUTES, InsightKind.SESSION_LONGER, InsightKind.SESSION_LONGEST))
        assertEquals("cardio", minutes.args[1])
        val lift = history.first { it.uid.startsWith("lift-") }
        val e1rm = LogModel.lastInsight(lift, history, repo, today, WeightUnit.KG, zone, names)!!
        assertEquals(InsightKind.E1RM_UP, e1rm.kind)
        assertEquals("Barbell back squat", e1rm.args[0])
    }
}
