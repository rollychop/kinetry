package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.training.PlanDay
import app.klabs.kinetry.core.training.PlanSchedule
import app.klabs.kinetry.core.training.TrainingDays
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Content findings of the :core review: phasing, per-side items, names, wording and validation. */
class ContentFixesTest {
    private val repo = TestContent.repo

    @Test
    fun oneSidedExercisesArePlannedPerSide() {
        for (p in repo.programs) for (d in p.days) for (it in d.items) {
            assertEquals(repo.exercise(it.exerciseId)!!.sides, it.perSide, "${p.id}: ${it.exerciseId}")
        }
        assertTrue(repo.programs.flatMap { p -> p.days.flatMap { it.items } }.count { it.perSide } > 40)
    }

    /** The day letters a plan's progression text gives for a week range, e.g. "Weeks 1-2 day A only". */
    private val phaseWords = Regex("[Ww]eeks? (\\d+)-(\\d+),? (?:day ([A-Z])( only)?|alternate ([A-Z]) and ([A-Z])|move to day ([A-Z]))")

    @Test
    fun planTextAndDayWeekRangesAgree() {
        var checked = 0
        for (p in repo.programs) for (m in phaseWords.findAll(p.progression)) {
            val from = m.groupValues[1].toInt()
            val to = m.groupValues[2].toInt()
            val letters = listOf(3, 5, 6, 7).map { m.groupValues[it] }.filter { it.isNotEmpty() }.toSet()
            for (w in from..to) {
                val active = p.days.filter { it.activeInWeek(w) }.map { it.name.substringAfter("Day ").take(1) }.toSet()
                assertEquals(letters, active, "${p.id} week $w: '${m.value}'")
            }
            checked++
        }
        assertTrue(checked >= 4, "phase phrases checked: $checked")
    }

    @Test
    fun phasedYogaPlansScheduleTheRightDay() {
        val start = LocalDate.of(2027, 1, 4)
        val days = TrainingDays.defaultFor(3)
        val hips = PlanSchedule(repo.program("hips_lower_back")!!, start, days)
        val week = { s: PlanSchedule, w: Int -> (0..6).mapNotNull { s.dayOn(start.plusDays((w - 1) * 7L + it)) as? PlanDay.Session }.map { it.dayIndex }.toSet() }
        assertEquals(setOf(0), week(hips, 1))
        assertEquals(setOf(0), week(hips, 2))
        assertEquals(setOf(0, 1), week(hips, 3))
        val balance = PlanSchedule(repo.program("balance_builder")!!, start, days)
        assertEquals(setOf(0), week(balance, 1))
        assertEquals(setOf(1), week(balance, 4))
    }

    @Test
    fun renamedExercisesHaveTheirOwnNames() {
        assertEquals("Side plank (yoga)", repo.exercise("side_plank_pose")!!.name)
        assertEquals("Band pull-apart flow", repo.exercise("band_pull_apart_flow")!!.name)
        assertEquals("Side plank", repo.exercise("side_plank")!!.name)
    }

    @Test
    fun burpeeFeetGoForwardToTheHands() {
        for (id in listOf("burpee", "step_back_burpee")) {
            val steps = repo.exercise(id)!!.steps
            assertTrue(steps.any { "forward" in it && "hands" in it }, "$id: $steps")
            assertFalse(steps.any { "back to your hands" in it || "back in toward" in it }, "$id: $steps")
        }
    }

    // --- Validator --------------------------------------------------------------------------------

    private val ex = """{"schema":1,"exercises":[{"id":"a","name":"Squat A","discipline":"strength","equipment":["none"],
        "primaryMuscles":["quads"],"level":"beginner","measure":"reps","steps":["Stand."],"cues":["Up"],"safety":"Care.",
        "glyph":{"archetype":"squat"},"camera":{"id":"squat","kind":"reps","view":"side"}},
        {"id":"b","name":"Hold B","discipline":"yoga","equipment":["mat"],"primaryMuscles":["core"],"level":"beginner",
        "measure":"time","defaultHoldSec":30,"sides":true,"steps":["Hold."],"cues":["Breathe"],"safety":"Care.","glyph":{"archetype":"tree"},
        "camera":{"id":"b","kind":"hold","view":"front","targets":[{"joint":"right_knee","target":90,"tolerance":15,"cueIfLow":"Lift your right knee","cueIfHigh":"Lower it"}]}}]}"""
    private val pr = """{"schema":1,"programs":[{"id":"p","name":"Plan","disciplines":["strength"],"level":"beginner",
        "goal":"general","daysPerWeek":2,"weeks":4,"summary":"S","progression":"P",
        "days":[{"name":"Day A","items":[{"exerciseId":"a","sets":3,"reps":"8-12","restSec":60}]},
                {"name":"Day B","items":[{"exerciseId":"b","sets":1,"holdSec":30,"perSide":true,"restSec":0}]}]}]}"""

    private fun rejects(exJson: String = ex, prJson: String = pr, why: String) {
        val e = assertFailsWith<ContentException>(why) { ContentRepository.load(ContentSource(exJson, prJson)) }
        assertTrue(e.message!!.isNotBlank())
    }

    @Test
    fun validatorRejectsWhatTheCoachOrPlayerCantUse() {
        ContentRepository.load(ContentSource(ex, pr))
        rejects(ex.replace("\"tolerance\":15", "\"tolerance\":0"), why = "zero tolerance")
        rejects(ex.replace("\"target\":90", "\"target\":190"), why = "target past 180")
        rejects(ex.replace("\"kind\":\"reps\",\"view\":\"side\"", "\"kind\":\"hold\",\"view\":\"side\""), why = "squat coach as a hold")
        rejects(ex.replace("\"kind\":\"reps\",\"view\":\"side\"", "\"kind\":\"reps\",\"view\":\"front\""), why = "squat coach from the front")
        rejects(ex.replace("\"view\":\"side\"}", "\"view\":\"side\",\"variant\":\"sumo\"}"), why = "unknown variant")
        rejects(prJson = pr.replace("\"perSide\":true,", ""), why = "one-sided item not per side")
        rejects(prJson = pr.replace("\"restSec\":60", "\"restSec\":-5"), why = "negative rest")
        rejects(prJson = pr.replace("\"holdSec\":30,", "\"holdSec\":30,\"holdSecMax\":20,"), why = "hold range backwards")
        rejects(prJson = pr.replace("{\"name\":\"Day A\",", "{\"name\":\"Day A\",\"fromWeek\":3,\"toWeek\":2,"), why = "week range backwards")
        rejects(prJson = pr.replace("{\"name\":\"Day A\",", "{\"name\":\"Day A\",\"fromWeek\":1,\"toWeek\":1,")
            .replace("{\"name\":\"Day B\",", "{\"name\":\"Day B\",\"fromWeek\":1,\"toWeek\":2,"), why = "weeks 3-4 have no day")
        rejects(ex.replace("\"name\":\"Hold B\"", "\"name\":\"squat a\""), why = "duplicate name")
        rejects(ex.replace("\"steps\":[\"Hold.\"]", "\"steps\":[]"), why = "no steps")
    }

    @Test
    fun aBadTranslationIsSkippedNotFatal() {
        val warnings = mutableListOf<String>()
        val r = ContentRepository.load(
            ContentSource(ex, pr),
            ContentOverride(
                exercisesJson = """{"exercises":[{"id":"a","name":"स्क्वाट","steps":"not a list"},{"id":"b","cues":[]},{"name":"no id"}]}""",
                programsJson = """{"programs":[{"id":"p","name":"योजना","dayNames":"Day"}]}""",
            ),
            onWarning = { warnings += it },
        )
        assertEquals("स्क्वाट", r.exercise("a")!!.name, "the good field of a bad object is kept")
        assertEquals(listOf("Stand."), r.exercise("a")!!.steps)
        assertEquals(listOf("Breathe"), r.exercise("b")!!.cues)
        assertEquals("योजना", r.program("p")!!.name)
        assertEquals(listOf("Day A", "Day B"), r.program("p")!!.days.map { it.name })
        assertTrue(warnings.size >= 4, "$warnings")
        assertEquals(warnings, r.warnings)
        // Unparsable override files keep English entirely.
        val broken = ContentRepository.load(ContentSource(ex, pr), ContentOverride("{oops", "[1,2]"))
        assertEquals("Squat A", broken.exercise("a")!!.name)
        assertEquals(2, broken.warnings.size)
    }
}
