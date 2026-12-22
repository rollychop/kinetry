package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.testing.TestContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reads the real shipped content (system property `kinetry.content`). */
class ContentRepositoryTest {
    private val repo = TestContent.repo

    @Test
    fun loadsAllShippedContent() {
        assertEquals(202, repo.exercises.size)
        val byDiscipline = repo.exercises.groupingBy { it.discipline }.eachCount()
        assertEquals(mapOf(Discipline.STRENGTH to 77, Discipline.CARDIO to 24, Discipline.YOGA to 63, Discipline.MOBILITY to 38), byDiscipline)
        assertEquals(22, repo.programs.size)
        assertEquals(repo.exercises.size, repo.exercises.map { it.id }.toSet().size)
        assertTrue(ContentRepository.validate(repo.exercises, repo.programs).isEmpty())
    }

    @Test
    fun everyProgramReferenceResolves() {
        for (p in repo.programs) {
            assertTrue(p.disciplines.isNotEmpty(), p.id)
            for (d in p.days) for (item in d.items) assertNotNull(repo.exercise(item.exerciseId), "${p.id} -> ${item.exerciseId}")
            assertTrue(repo.exercisesIn(p).isNotEmpty())
        }
    }

    @Test
    fun fieldsAreComplete() {
        for (e in repo.exercises) {
            assertTrue(e.name.isNotBlank() && e.steps.isNotEmpty() && e.cues.isNotEmpty() && e.safety.isNotBlank(), e.id)
            assertTrue(e.primaryMuscles.isNotEmpty() && e.equipment.isNotEmpty(), e.id)
            if (e.measure == Measure.TIME) assertTrue((e.defaultHoldSec ?: 0) > 0, e.id) else assertNull(e.defaultHoldSec, e.id)
            assertTrue(e.regions.isNotEmpty())
            e.alternativeId?.let { assertNotNull(repo.exercise(it), "${e.id} alternative") }
        }
        // Yoga entries keep their Sanskrit name and breath line; strength ones have none.
        assertEquals("Vrksasana", repo.exercise("tree_pose")!!.sanskrit)
        assertNotNull(repo.exercise("tree_pose")!!.breath)
        assertNull(repo.exercise("squat")!!.sanskrit)
        assertNull(repo.exercise("squat")!!.breath)
    }

    @Test
    fun sourceDifferencesAreUnified() {
        val bodyweight = repo.program("beginner_bodyweight_3day")!!
        val plank = bodyweight.days[0].items.first { it.exerciseId == "plank" }
        assertNull(plank.reps)
        assertEquals(20, plank.holdSec)
        assertEquals(40, plank.holdSecMax)
        val lunge = bodyweight.days[0].items.first { it.exerciseId == "reverse_lunge" }
        assertEquals("8-10", lunge.reps)
        assertTrue(lunge.perSide)
        assertEquals(RepRange(8, 10), lunge.repRange)
        val flow = repo.program("morning_flow_10")!!.days[0].items[0]
        assertEquals(30, flow.holdSec)
        assertNull(flow.reps)
        // The two research files both had a side_plank and a band_pull_apart.
        assertEquals(Discipline.STRENGTH, repo.exercise("side_plank")!!.discipline)
        assertEquals(Discipline.YOGA, repo.exercise("side_plank_pose")!!.discipline)
        assertEquals(Discipline.MOBILITY, repo.exercise("band_pull_apart_flow")!!.discipline)
        assertTrue(repo.program("desk_mobility")!!.days.flatMap { it.items }.any { it.exerciseId == "band_pull_apart_flow" })
        // Strength moves done per side are flagged.
        assertTrue(repo.exercise("split_squat")!!.sides)
        assertFalse(repo.exercise("squat")!!.sides)
        // Phased plan days carry week ranges.
        val c25 = repo.program("couch_to_active")!!
        assertEquals(listOf(1 to 3, 4 to 6, 7 to 9), c25.days.map { it.fromWeek to it.toWeek })
    }

    @Test
    fun cameraTargetsCopiedFromResearch() {
        val cam = repo.cameraExercises()
        // 22 from the first passes, 12 rep moves and 3 yoga holds from the new-coaches pass.
        assertEquals(37, cam.size)
        val tree = repo.exercise("tree_pose")!!.camera!!
        assertEquals(CameraKind.HOLD, tree.kind)
        assertEquals(CameraView.FRONT, tree.view)
        assertEquals(listOf("left_knee", "right_knee", "right_hip", "torso_lean"), tree.targets.map { it.joint })
        assertEquals(60.0, tree.targets[1].target)
        assertEquals(35.0, tree.targets[1].tolerance)
        val yoga = listOf("mountain_pose", "tree_pose", "warrior_2", "chair_pose", "downward_dog", "cobra_pose", "triangle_pose", "goddess_pose")
        yoga.forEach { assertTrue(repo.exercise(it)!!.camera!!.targets.isNotEmpty(), it) }
        assertEquals("knee", repo.exercise("knee_push_up")!!.camera!!.variant)
        assertEquals(CameraView.FRONT, repo.exercise("jumping_jack")!!.camera!!.view)
        assertEquals("jump", repo.exercise("jump_lunge")!!.camera!!.variant)
        assertEquals("leg_raise", repo.exercise("lying_leg_raise")!!.camera!!.id)
        assertEquals(CameraView.FRONT, repo.exercise("side_lying_leg_raise")!!.camera!!.view)
        for (id in listOf("thunderbolt_pose", "reverse_tabletop", "raised_leg_pose")) {
            val spec = repo.exercise(id)!!.camera!!
            assertEquals(CameraKind.HOLD to CameraView.SIDE, spec.kind to spec.view, id)
            assertTrue(spec.targets.size >= 3, id)
        }
    }

    @Test
    fun lookups() {
        assertEquals("Bodyweight squat", repo.exercise("squat")!!.name)
        assertNull(repo.exercise("nope"))
        assertNull(repo.program("nope"))
        assertTrue(repo.programsFor(Discipline.YOGA).all { Discipline.YOGA in it.disciplines })
        assertTrue(repo.programsFor(Discipline.YOGA).isNotEmpty())
    }
}

class SearchAndFilterTest {
    private val repo = TestContent.repo
    private fun ids(q: String, f: ContentFilter = ContentFilter()) = repo.search(q, f).map { it.id }

    @Test
    fun blankQueryReturnsFilteredLibrary() {
        assertEquals(202, ids("").size)
        assertEquals(202, ids("   ").size)
        assertEquals(63, ids("", ContentFilter(disciplines = setOf(Discipline.YOGA))).size)
    }

    @Test
    fun caseAndDiacriticInsensitive() {
        assertEquals("tree_pose", ids("vṛkṣāsana").first())
        assertEquals("mountain_pose", ids("TADASANA").first())
        assertEquals("tree_pose", ids("Tree").first())
        assertTrue("warrior_2" in ids("virabhadrasana"))
    }

    @Test
    fun nameMatchesRankFirstAndPrefixesWork() {
        val squat = ids("squat")
        assertTrue(squat.containsAll(listOf("squat", "back_squat", "goblet_squat", "split_squat")))
        assertTrue(repo.exercise(squat.first())!!.name.lowercase().contains("squat"))
        val war = ids("warr")
        assertTrue(war.containsAll(listOf("warrior_1", "warrior_2", "warrior_3", "reverse_warrior")))
        assertTrue("push_up" in ids("pushup"))
        assertTrue("pull_up" in ids("pull-up"))
        assertEquals("push_up", ids("push-up").first())
    }

    @Test
    fun searchesMusclesRegionsAndEquipment() {
        val ham = repo.search("hamstrings")
        assertTrue(ham.isNotEmpty())
        assertTrue(ham.all { e -> (e.primaryMuscles + e.secondaryMuscles).any { it == Muscle.HAMSTRINGS } || e.name.lowercase().contains("hamstring") })
        assertTrue("goblet_squat" in ids("kettlebell"))
        assertTrue("pull_up" in ids("pullup bar"))
        assertTrue("dumbbell_curl" in ids("arms"))
        assertTrue(ids("zzzzqx").isEmpty())
        // Every word must match.
        assertTrue(ids("squat kettlebell").all { repo.exercise(it)!!.equipment.contains(Equipment.KETTLEBELL) })
    }

    @Test
    fun filterFacets() {
        val strengthDb = repo.filter(ContentFilter(disciplines = setOf(Discipline.STRENGTH), equipment = setOf(Equipment.DUMBBELL)))
        assertTrue(strengthDb.isNotEmpty())
        assertTrue(strengthDb.all { it.discipline == Discipline.STRENGTH && Equipment.DUMBBELL in it.equipment })
        val avail = repo.filter(ContentFilter(equipment = setOf(Equipment.MAT), equipmentMatch = EquipmentMatch.AVAILABLE))
        assertTrue(avail.all { e -> e.equipment.all { it == Equipment.NONE || it == Equipment.MAT } })
        assertTrue(avail.any { it.equipment == listOf(Equipment.NONE) })
        val hips = repo.filter(ContentFilter(regions = setOf(BodyRegion.HIPS)))
        assertTrue(hips.all { e -> e.primaryMuscles.any { it.region == BodyRegion.HIPS } })
        val inter = repo.filter(ContentFilter(levels = setOf(Level.INTERMEDIATE)))
        assertTrue(inter.isNotEmpty() && inter.all { it.level == Level.INTERMEDIATE })
        assertEquals(37, repo.filter(ContentFilter(cameraOnly = true)).size)
        val cameraYoga = repo.search("pose", ContentFilter(disciplines = setOf(Discipline.YOGA), cameraOnly = true))
        assertTrue(cameraYoga.all { it.hasCamera && it.discipline == Discipline.YOGA })
    }

    @Test
    fun filterSummary() {
        assertTrue(ContentFilter().isEmpty)
        val f = ContentFilter(disciplines = setOf(Discipline.YOGA), levels = setOf(Level.BEGINNER), cameraOnly = true)
        assertFalse(f.isEmpty)
        assertEquals(3, f.activeCount)
        assertEquals(1, ContentFilter(equipment = setOf(Equipment.BAND)).activeCount)
    }

    @Test
    fun muscleRegions() {
        Muscle.entries.forEach { assertNotNull(it.region) }
        assertEquals(BodyRegion.LEGS, Muscle.QUADS.region)
        assertEquals(BodyRegion.HIPS, Muscle.GLUTES.region)
        assertEquals(listOf(BodyRegion.LEGS, BodyRegion.HIPS), repo.exercise("squat")!!.regions)
    }
}

class ContentLoadingTest {
    private val ex = """{"schema":1,"exercises":[{"id":"a","name":"Squat A","discipline":"strength","equipment":["none"],
        "primaryMuscles":["quads"],"level":"beginner","measure":"reps","steps":["Stand."],"cues":["Up"],"safety":"Care.",
        "glyph":{"archetype":"squat"}},
        {"id":"b","name":"Hold B","discipline":"yoga","equipment":["mat"],"primaryMuscles":["core"],"level":"beginner",
        "measure":"time","defaultHoldSec":30,"steps":["Hold."],"cues":["Breathe"],"safety":"Care.","glyph":{"archetype":"plank"}}]}"""
    private val pr = """{"schema":1,"programs":[{"id":"p","name":"Plan","disciplines":["strength"],"level":"beginner",
        "goal":"general","daysPerWeek":2,"weeks":4,"summary":"S","progression":"P",
        "days":[{"name":"Day A","items":[{"exerciseId":"a","sets":3,"reps":"8-12","restSec":60}]},
                {"name":"Day B","items":[{"exerciseId":"b","sets":1,"holdSec":30,"restSec":0}]}]}]}"""

    @Test
    fun loadsMinimalContent() {
        val r = ContentRepository.load(ContentSource(ex, pr))
        assertEquals(2, r.exercises.size)
        assertEquals(RepRange(8, 12), r.program("p")!!.days[0].items[0].repRange)
    }

    @Test
    fun overrideReplacesTextFieldsOnly() {
        val over = ContentOverride(
            exercisesJson = """{"exercises":[{"id":"a","name":"स्क्वाट","steps":["खड़े हों।"],"level":"advanced"},{"id":"zzz","name":"x"}]}""",
            programsJson = """{"programs":[{"id":"p","name":"योजना","dayNames":["दिन A"],"weeks":99}]}""",
        )
        val r = ContentRepository.load(ContentSource(ex, pr), over)
        val a = r.exercise("a")!!
        assertEquals("स्क्वाट", a.name)
        assertEquals(listOf("खड़े हों।"), a.steps)
        assertEquals(Level.BEGINNER, a.level, "non-text fields are not overridden")
        assertEquals(listOf("Up"), a.cues, "missing fields fall back")
        assertEquals("Hold B", r.exercise("b")!!.name)
        val p = r.program("p")!!
        assertEquals("योजना", p.name)
        assertEquals(listOf("दिन A", "Day B"), p.days.map { it.name })
        assertEquals(4, p.weeks)
        // Search works on the translated name.
        assertEquals(listOf("a"), r.search("स्क्वाट").map { it.id })
        // Overriding with only one file works.
        assertEquals("Plan", ContentRepository.load(ContentSource(ex, pr), ContentOverride(exercisesJson = """{"exercises":[]}""")).program("p")!!.name)
    }

    @Test
    fun rejectsBrokenContent() {
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource("{not json", pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource("""{"schema":1}""", pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex.replace("\"schema\":1", "\"schema\":2"), pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex.replace("\"id\":\"b\"", "\"id\":\"a\""), pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex, pr.replace("\"exerciseId\":\"b\"", "\"exerciseId\":\"missing\""))) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex.replace("\"archetype\":\"plank\"", "\"archetype\":\"nope\""), pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex.replace("\"quads\"", "\"elbows\""), pr)) }
        assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex, pr.replace("\"reps\":\"8-12\"", "\"reps\":\"lots\""))) }
        val e = assertFailsWith<ContentException> { ContentRepository.load(ContentSource(ex.replace("\"defaultHoldSec\":30,", ""), pr)) }
        assertTrue(e.message!!.contains("default hold"))
    }

    @Test
    fun repRangeParsing() {
        assertEquals(RepRange(8, 8), RepRange.parse("8"))
        assertEquals(RepRange(8, 12), RepRange.parse(" 8-12 "))
        assertNull(RepRange.parse("12-8"))
        assertNull(RepRange.parse("0"))
        assertNull(RepRange.parse("8-10-12"))
        assertNull(RepRange.parse("30s"))
        assertEquals("8-12", RepRange(8, 12).toString())
        assertEquals("5", RepRange(5, 5).toString())
        assertFailsWith<IllegalArgumentException> { RepRange(0, 3) }
    }

    @Test
    fun dayWeekRanges() {
        val d = ProgramDay("Phase 2", 4, 6, emptyList())
        assertFalse(d.activeInWeek(3))
        assertTrue(d.activeInWeek(4) && d.activeInWeek(6))
        assertFalse(d.activeInWeek(7))
        assertTrue(ProgramDay("Any", items = emptyList()).activeInWeek(100))
    }
}
