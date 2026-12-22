package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.testing.TestContent
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** rc2 tester: the 51 exercises and 6 plans added in rc2 (missing-workouts list). */
class Rc2NewContentTest {
    private val repo = TestContent.repo
    private val hiDir = File(TestContent.dir, "hi")
    private val hindi = ContentRepository.load(
        TestContent.source,
        ContentOverride(File(hiDir, "exercises.json").readText(), File(hiDir, "programs.json").readText()),
    )
    private val newIds = listOf("alternate_nostril_breathing", "band_chest_fly", "band_pass_through", "bear_crawl", "belly_breathing", "bhramari_breathing", "cossack_squat", "couch_stretch", "crow_pose", "crunch", "decline_push_up", "donkey_kick", "face_pull", "flutter_kicks", "front_raise", "hip_cars", "inchworm", "jump_lunge", "kapalabhati", "lateral_lunge", "leg_extension", "leg_press", "lizard_pose", "lying_leg_curl", "lying_leg_raise", "pallof_press", "plank_shoulder_tap", "raised_leg_pose", "renegade_row", "reverse_crunch", "reverse_tabletop", "roll_down", "rowing_machine", "russian_twist", "seated_band_row", "shoulder_cars", "side_lying_leg_raise", "single_leg_rdl", "skull_crusher", "sprint_intervals", "standing_backbend", "stationary_bike", "step_touch", "sumo_squat", "sun_salutation_a", "sun_salutation_b", "thunderbolt_pose", "triceps_pushdown", "v_up", "wheel_pose", "wrist_rocks")
    private val newPlans = listOf("glutes_legs", "upper_body_dumbbell", "core_builder", "cardio_mix", "yoga_flow_20", "breath_and_calm")
    private val devanagari = Regex("[\\u0900-\\u097F]")

    @Test fun everyNewExerciseLoads() {
        assertEquals(51, newIds.size)
        val missing = newIds.filter { repo.exercise(it) == null }
        assertEquals(emptyList(), missing)
    }

    @Test fun everyNewExerciseHasEnglishAndHindiText() {
        val bad = mutableListOf<String>()
        for (id in newIds) {
            val en = repo.exercise(id)!!
            val hi = hindi.exercise(id)!!
            if (en.name.isBlank() || en.steps.isEmpty() || en.cues.isEmpty() || en.safety.isBlank()) bad += "$id: English incomplete"
            if (!devanagari.containsMatchIn(hi.name) || hi.name == en.name) bad += "$id: Hindi name '${hi.name}'"
            if (hi.steps.size != en.steps.size || hi.steps.any { !devanagari.containsMatchIn(it) }) bad += "$id: Hindi steps"
            if (hi.cues.size != en.cues.size || hi.cues.any { !devanagari.containsMatchIn(it) }) bad += "$id: Hindi cues"
            if (!devanagari.containsMatchIn(hi.safety)) bad += "$id: Hindi safety"
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test fun everyNewExerciseHasADrawableGlyph() {
        val bad = mutableListOf<String>()
        for (id in newIds) {
            val e = repo.exercise(id)!!
            val anim = Archetypes.forRef(e.glyph)
            if (anim == null) { bad += "$id: no archetype ${e.glyph.archetype}"; continue }
            if (anim.poses.size !in 2..4) bad += "$id: ${anim.poses.size} keyframes"
            for (i in 0 until 12) {
                val f = anim.figureAt(i / 12.0)
                if (GlyphPoint.entries.any { p -> f[p].x.isNaN() || f[p].y.isNaN() || f[p].x.isInfinite() || f[p].y.isInfinite() }) {
                    bad += "$id: non-finite point at phase $i"; break
                }
            }
            val b = anim.bounds
            if (!(b.width > 0 && b.height > 0)) bad += "$id: empty bounds"
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test fun newExercisesUseTheirOwnArchetypeWhenOneWasAdded() {
        // A new exercise's glyph should exist in the archetype list (loader checks this) and its
        // overrides must address real keyframes.
        for (id in newIds) {
            val e = repo.exercise(id)!!
            val a = assertNotNull(Archetypes.byId(e.glyph.archetype), id)
            for (o in e.glyph.overrides) o.frames?.forEach { assertTrue(it in a.keyframes.indices, "$id override frame $it") }
        }
    }

    @Test fun newPlansReferenceRealExercisesThatFitTheirMeasure() {
        val bad = mutableListOf<String>()
        for (pid in newPlans) {
            val p = assertNotNull(repo.program(pid), pid)
            val hp = hindi.program(pid)!!
            if (!devanagari.containsMatchIn(hp.name)) bad += "$pid: Hindi name"
            for (d in p.days) for (item in d.items) {
                val e = repo.exercise(item.exerciseId)
                if (e == null) { bad += "$pid/${d.name}: unknown ${item.exerciseId}"; continue }
                if (item.perSide && !e.sides) bad += "$pid/${d.name}: ${e.id} perSide but not two-sided"
                if (item.sets < 1) bad += "$pid/${d.name}: ${e.id} ${item.sets} sets"
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test fun noDuplicateNamesInEitherLanguage() {
        fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]"), "")
        val en = repo.exercises.groupBy { norm(it.name) }.filterValues { it.size > 1 }.mapValues { (_, v) -> v.map { it.id } }
        assertEquals(emptyMap(), en, "English names")
        val hi = hindi.exercises.groupBy { norm(it.name) }.filterValues { it.size > 1 }.mapValues { (_, v) -> v.map { it.id } }
        assertEquals(emptyMap(), hi, "Hindi names")
        val plans = hindi.programs.groupBy { norm(it.name) }.filterValues { it.size > 1 }.keys
        assertEquals(emptySet(), plans, "Hindi plan names")
        assertEquals(repo.exercises.size, repo.exercises.map { it.id }.toSet().size, "ids")
    }
}
