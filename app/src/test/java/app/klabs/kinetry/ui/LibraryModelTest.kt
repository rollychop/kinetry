package app.klabs.kinetry.ui

import app.klabs.kinetry.core.content.BodyRegion
import app.klabs.kinetry.core.content.ContentFilter
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Equipment
import app.klabs.kinetry.core.training.PlanDay
import app.klabs.kinetry.core.training.PlanSchedule
import app.klabs.kinetry.core.training.TrainingDays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryModelTest {
    private val repo = TestData.repo

    @Test fun everyExerciseLandsInOneSectionInOrder() {
        val groups = LibraryModel.groups(repo, LibraryQuery())
        assertEquals(repo.exercises.size, groups.sumOf { it.exercises.size })
        val order = groups.map { it.section!!.ordinal }
        assertEquals(order.sorted(), order)
        assertEquals(order.distinct(), order)
    }

    @Test fun disciplineChipFiltersAndToggles() {
        val q = LibraryQuery().withDiscipline(Discipline.YOGA)
        assertEquals(Discipline.YOGA, q.discipline)
        val results = LibraryModel.results(repo, q)
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { it.discipline == Discipline.YOGA })
        assertNull(q.withDiscipline(null).discipline)
        // The discipline chip is not a sheet facet.
        assertEquals(0, q.sheetFilterCount)
    }

    @Test fun sheetFacetsCountAndCombine() {
        val f = ContentFilter(equipment = setOf(Equipment.DUMBBELL), regions = setOf(BodyRegion.LEGS), cameraOnly = true)
        val q = LibraryQuery(filter = f)
        assertEquals(3, q.sheetFilterCount)
        LibraryModel.results(repo, q).forEach {
            assertTrue(Equipment.DUMBBELL in it.equipment)
            assertTrue(it.hasCamera)
            assertTrue(it.regions.contains(BodyRegion.LEGS))
        }
    }

    @Test fun searchTextGivesOneRankedGroup() {
        val groups = LibraryModel.groups(repo, LibraryQuery(text = "squat"))
        assertEquals(1, groups.size)
        assertNull(groups[0].section)
        assertTrue(groups[0].exercises.first().name.contains("squat", ignoreCase = true))
    }

    @Test fun noResultsIsEmpty() {
        val q = LibraryQuery(text = "kettlebell flow", filter = ContentFilter(equipment = setOf(Equipment.BAND)))
        assertTrue(LibraryModel.groups(repo, q).isEmpty())
        assertEquals(LibraryQuery(), q.cleared())
    }

    @Test fun estimatesAreRoundAndSensible() {
        repo.programs.forEach { p ->
            p.days.indices.forEach { d ->
                val m = SessionInfo.of(repo, p, d).minutes
                assertTrue("${p.id} day $d: $m", m in 5..120)
                assertEquals(0, m % 5)
            }
        }
    }

    @Test fun genericDayNamesBecomeRegions() {
        val p = repo.program("beginner_bodyweight_3day")!!
        val title = SessionMath.headline(SessionInfo.of(repo, p, 0), { it.name.lowercase() }, "full body")
        assertTrue(title, title != "Day A")
        val yoga = repo.program("beginner_yoga_4wk")!!
        assertEquals("Standing foundations", SessionMath.headline(SessionInfo.of(repo, yoga, 0), { it.name }, "x"))
        val hips = repo.program("hips_lower_back")!!
        assertEquals("Gentle release", SessionMath.headline(SessionInfo.of(repo, hips, 0), { it.name }, "x"))
    }

    @Test fun weekSlotsFollowTheSchedule() {
        repo.programs.forEach { p ->
            val s = PlanSchedule(p, TestData.plan.start, TrainingDays.defaultFor(p.daysPerWeek))
            var date = s.start
            val seen = mutableMapOf<Int, Int>()
            while (!date.isAfter(s.end)) {
                val d = s.dayOn(date)
                if (d is PlanDay.Session) {
                    val slot = seen.getOrDefault(d.week, 0)
                    assertEquals("${p.id} week ${d.week} slot $slot", d.dayIndex, SessionMath.dayForSlot(p, d.week, slot))
                    seen[d.week] = slot + 1
                }
                date = date.plusDays(1)
            }
        }
    }

    @Test fun todayStates() {
        val session = TodayModel.state(repo, TestData.planned, TestData.wednesday)
        assertTrue(session is TodayState.PlanSession)
        assertEquals(3, (session as TodayState.PlanSession).week)
        val rest = TodayModel.state(repo, TestData.planned, TestData.thursday)
        assertTrue(rest is TodayState.PlanRest)
        assertEquals(TestData.thursday.plusDays(1), (rest as TodayState.PlanRest).nextDate)
        val none = TodayModel.state(repo, TestData.fresh, TestData.wednesday)
        assertTrue(none is TodayState.Suggested)
        val week = TodayModel.week(repo, TestData.planned, TestData.wednesday)
        assertEquals(7, week.size)
        assertEquals(3, week.count { it.planned != null })
        assertEquals(1, week.count { it.isToday })
    }
}
