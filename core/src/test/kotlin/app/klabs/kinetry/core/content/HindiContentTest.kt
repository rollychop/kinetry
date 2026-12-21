package app.klabs.kinetry.core.content

import app.klabs.kinetry.core.coach.PoseHoldCoach
import app.klabs.kinetry.core.testing.TestContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The shipped Hindi text (`assets/content/hi/`) loads cleanly over English and covers everything. */
class HindiContentTest {
    private val dir = File(TestContent.dir, "hi")
    private val exText = File(dir, "exercises.json").readText()
    private val prText = File(dir, "programs.json").readText()
    private val english = TestContent.repo
    private val warnings = mutableListOf<String>()
    private val hindi = ContentRepository.load(TestContent.source, ContentOverride(exText, prText), onWarning = { warnings += it })

    private val devanagari = Regex("[\\u0900-\\u097F]")
    private fun hindiText(s: String?, what: String) {
        assertTrue(s != null && s.isNotBlank() && devanagari.containsMatchIn(s), "$what is not Hindi: $s")
    }

    @Test
    fun loadsWithNoWarnings() {
        assertEquals(emptyList(), warnings)
        assertEquals(emptyList(), hindi.warnings)
    }

    @Test
    fun everyExerciseIsTranslatedFieldForField() {
        val entries = ContentRepository.json.parseToJsonElement(exText).jsonObject.getValue("exercises").jsonArray
        assertEquals(english.exercises.map { it.id }, entries.map { it.jsonObject.getValue("id").jsonPrimitive.content }, "same ids, same order")
        for (en in english.exercises) {
            val hi = hindi.exercise(en.id)!!
            hindiText(hi.name, "${en.id} name")
            assertTrue(hi.name != en.name, "${en.id} name untranslated")
            for ((field, e, h) in listOf(
                Triple("steps", en.steps, hi.steps), Triple("cues", en.cues, hi.cues),
                Triple("mistakes", en.mistakes, hi.mistakes), Triple("modifications", en.modifications, hi.modifications),
            )) {
                assertEquals(e.size, h.size, "${en.id} $field count")
                h.forEachIndexed { i, s -> hindiText(s, "${en.id} $field[$i]") }
            }
            hindiText(hi.safety, "${en.id} safety")
            if (en.breath != null) hindiText(hi.breath, "${en.id} breath") else assertEquals(null, hi.breath)
            // Only text changes: everything else is the English data.
            assertEquals(en.sanskrit, hi.sanskrit, "${en.id} sanskrit stays romanised (searchable)")
            assertEquals(en.copy(name = hi.name, steps = hi.steps, cues = hi.cues, mistakes = hi.mistakes,
                modifications = hi.modifications, safety = hi.safety, breath = hi.breath), hi)
        }
    }

    @Test
    fun everyPlanIsTranslated() {
        val entries = ContentRepository.json.parseToJsonElement(prText).jsonObject.getValue("programs").jsonArray
        assertEquals(english.programs.map { it.id }, entries.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        for (entry in entries) {
            val o = entry as JsonObject
            val id = (o.getValue("id") as JsonPrimitive).content
            val en = english.program(id)!!
            assertEquals(en.days.size, (o.getValue("dayNames") as JsonArray).size, "$id dayNames count")
            val hi = hindi.program(id)!!
            hindiText(hi.name, "$id name")
            hindiText(hi.summary, "$id summary")
            hindiText(hi.progression, "$id progression")
            hi.days.forEach { hindiText(it.name, "$id day") }
            assertEquals(en.days.map { it.copy(name = "") }, hi.days.map { it.copy(name = "") }, "$id only day names change")
            assertEquals(en.copy(name = hi.name, summary = hi.summary, progression = hi.progression, days = hi.days), hi)
        }
    }

    @Test
    fun searchWorksInHindiAndByEnglishId() {
        assertEquals("सकवट", SearchIndex.normalize("स्क्वाट"), "one token per Hindi word")
        assertEquals("vrksasana", SearchIndex.normalize("Vṛkṣāsana"))
        assertTrue("squat" in hindi.search("स्क्वाट").map { it.id })
        assertEquals("squat", hindi.search("बॉडीवेट स्क्वाट").first().id)
        assertEquals("tree_pose", hindi.search("वृक्षासन").first().id)
        assertTrue("tree_pose" in hindi.search("वृक्ष").map { it.id })
        assertTrue("push_up" in hindi.search("पुश").map { it.id })
        // English words still find exercises through their ids and the romanised Sanskrit.
        assertTrue("tree_pose" in hindi.search("tree").map { it.id })
        assertTrue("tree_pose" in hindi.search("vrksasana").map { it.id })
    }

    @Test
    fun cueFileCoversEveryYogaHoldCueOnBothSides() {
        val cues = ContentRepository.json.parseToJsonElement(File(dir, "cues.json").readText())
            .jsonObject.getValue("poseCues").jsonObject.mapValues { it.value.jsonPrimitive.content }
        val shown = english.cameraExercises().flatMap { e ->
            val c = e.camera!!
            // The full sentences (exercise page, summary) and the short live forms (camera screen, voice).
            c.targets.flatMap { listOfNotNull(it.cueIfLow, it.cueIfHigh, it.cueShortIfLow, it.cueShortIfHigh) }
                .flatMap { if (c.view == CameraView.FRONT) listOf(it, PoseHoldCoach.swapSides(it)) else listOf(it) }
        }.toSet()
        assertEquals(shown, cues.keys, "every text a yoga hold can show (mirrored too) has exactly one entry")
        cues.forEach { (en, hi) -> hindiText(hi, "cue '$en'") }
    }
}
