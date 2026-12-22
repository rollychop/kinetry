package app.klabs.kinetry.core.log

import app.klabs.kinetry.core.training.InsightKind
import app.klabs.kinetry.core.training.Insights
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** rc2 tester: Progress → Camera form aggregation edges (empty data, holds, range ends, time zones, rounding). */
class CameraFormRc2Test {
    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16) // a Wednesday
    private fun at(d: LocalDate, h: Int = 7, m: Int = 0, zone: ZoneId = utc) = LocalDateTime.of(d, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private fun row(uid: String, t: Long, id: String, good: Int, bad: Int) = CameraFormRow(uid, t, id, good, bad)

    @Test fun noCameraDataGivesNoSeries() {
        assertEquals(emptyList(), CameraForm.series(emptyList(), today, 4, utc))
    }

    @Test fun holdsOnlyGiveNoSeries() {
        val rows = listOf(row("a", at(today), "plank", 0, 0), row("b", at(today.minusDays(1)), "tree_pose", 0, 0))
        assertEquals(emptyList(), CameraForm.series(rows, today, 4, utc))
    }

    @Test fun aSetWithOnlyFlaggedRepsStillCountsAsAnAttempt() {
        val s = CameraForm.series(listOf(row("a", at(today), "squat", 0, 4)), today, 1, utc).single()
        assertEquals(0, s.points.single().percent)
        assertEquals(4, s.points.single().attempts)
    }

    @Test fun theRangeStartsOnTheMondayAndEndsToday() {
        // 4 weeks back from Wed 16 Dec: from Mon 23 Nov.
        val monday = LocalDate.of(2026, 11, 23)
        val rows = listOf(
            row("in-first", at(monday, 0, 0), "squat", 1, 0),
            row("out-before", at(monday.minusDays(1), 23, 59), "squat", 1, 0),
            row("in-today", at(today, 23, 59), "squat", 1, 0),
            row("out-tomorrow", at(today.plusDays(1), 0, 0), "squat", 1, 0),
        )
        val pts = CameraForm.series(rows, today, 4, utc).single().points
        assertEquals(listOf(monday, today), pts.map { it.date })
        // One week: only this week (from Mon 14 Dec).
        assertEquals(listOf(today), CameraForm.series(rows, today, 1, utc).single().points.map { it.date })
    }

    @Test fun dayEdgesFollowTheUsersTimeZone() {
        val ist = ZoneId.of("Asia/Kolkata")
        // 20:00 UTC on Sun 13 Dec is 01:30 Mon 14 Dec in India: inside a one-week range there, not in UTC.
        val t = at(LocalDate.of(2026, 12, 13), 20, 0)
        val rows = listOf(row("a", t, "squat", 5, 5))
        assertEquals(listOf(LocalDate.of(2026, 12, 14)), CameraForm.series(rows, today, 1, ist).single().points.map { it.date })
        assertEquals(emptyList(), CameraForm.series(rows, today, 1, utc))
    }

    @Test fun twoSessionsOnOneDayAreTwoPointsOldestFirst() {
        val rows = listOf(
            row("late", at(today, 19), "squat", 10, 0),
            row("early", at(today, 7), "squat", 5, 5),
        )
        val pts = CameraForm.series(rows, today, 1, utc).single().points
        assertEquals(listOf(50, 100), pts.map { it.percent })
    }

    @Test fun eachMoveHasItsOwnSeriesAndASessionCanHoldSeveral() {
        val rows = listOf(
            row("a", at(today.minusDays(2)), "squat", 8, 2),
            row("a", at(today.minusDays(2), 7, 10), "push_up", 3, 1),
            row("b", at(today.minusDays(1)), "squat", 9, 1),
        )
        val s = CameraForm.series(rows, today, 1, utc)
        assertEquals(listOf("squat", "push_up"), s.map { it.exerciseId })
        assertEquals(listOf(80, 90), s[0].points.map { it.percent })
        assertEquals(listOf(75), s[1].points.map { it.percent })
    }

    @Test fun percentRoundsToTheNearestWhole() {
        assertEquals(67, CameraFormPoint(today, 2, 3).percent)
        assertEquals(33, CameraFormPoint(today, 1, 3).percent)
        assertEquals(0, CameraFormPoint(today, 0, 0).percent)
    }

    @Test fun twoSessionsCompareOneWithOneAndTheRiseThresholdIsInclusive() {
        fun s(vararg goods: Int) = CameraFormSeries("squat", goods.mapIndexed { i, g -> CameraFormPoint(today.minusDays(10L - i), g, 100) })
        assertEquals(InsightKind.FORM_UP, CameraForm.insight("Squat", s(70, 75)).kind)
        assertEquals(InsightKind.FORM_STEADY, CameraForm.insight("Squat", s(70, 74)).kind)
        // Seven sessions: the first three against the last three.
        val up = CameraForm.insight("Squat", s(50, 50, 50, 99, 60, 60, 60))
        assertEquals(InsightKind.FORM_UP, up.kind)
        assertEquals("Squat: 60% of reps counted lately, up from 50%", up.text)
    }

    @Test fun anEmptySeriesSaysZeroWithoutCrashing() {
        val i = CameraForm.insight("Squat", CameraFormSeries("squat", emptyList()))
        assertEquals(InsightKind.FORM_FIRST, i.kind)
        assertTrue("0%" in i.text)
    }

    @Test fun aShorterSessionIsToldAsACountNotADrop() {
        val first = Insights.session("cardio", 20, emptyList())
        assertEquals(InsightKind.SESSION_COUNT, first.kind)
        assertEquals("Your first cardio session", first.text)
        val fifth = Insights.session("cardio", 10, listOf(20, 30, 25, 26))
        assertEquals(InsightKind.SESSION_COUNT, fifth.kind)
        assertEquals("5 cardio sessions logged so far", fifth.text)
        assertTrue("shorter" !in fifth.text && "less" !in fifth.text)
    }
}
