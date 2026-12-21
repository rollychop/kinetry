package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.testing.TestContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * B8: a live cue is a 2–4-word imperative, shown at 44sp from 2 m and spoken while the rep is still
 * happening. Every cue the camera screen can show live (the fixed cues and every yoga target cue, both
 * sides) has a short form within the limit, in English and in Hindi. The full sentences stay for the
 * exercise page and the summary.
 */
class LiveCueLengthTest {
    private fun words(s: String) = s.trim().split(Regex("\\s+")).size
    private val punctuation = Regex("[.,;:!?]")

    private fun englishOk(s: String) = words(s) <= EN_WORDS && s.length <= EN_CHARS && !punctuation.containsMatchIn(s)

    /** Devanagari runs longer in words (postpositions) and code units (matras); still one line at 44sp. */
    private fun hindiOk(s: String) = words(s) <= HI_WORDS && s.length <= HI_CHARS && devanagari.containsMatchIn(s)
    private val devanagari = Regex("[\u0900-\u097F]")

    /** Every yoga cue as the coach shows it live, both orientations of a front-view pose. */
    private fun yogaCues(): List<Cue> = TestContent.repo.cameraExercises().filter { it.camera!!.targets.isNotEmpty() }.flatMap { e ->
        val spec = e.camera!!
        PoseHoldCoach(e.id, spec.view, spec.targets).allCues()
    }

    @Test fun everyFixedCueIsShort() {
        val long = CueKey.entries.filterNot { englishOk(it.short) }.map { "${it.key}: '${it.short}'" }
        assertTrue(long.isEmpty(), "fixed cues over $EN_WORDS words / $EN_CHARS chars:\n${long.joinToString("\n")}")
    }

    @Test fun everyYogaCueHasAShortLiveForm() {
        val cues = yogaCues()
        assertTrue(cues.size >= 84, "found ${cues.size} yoga cues")
        val bad = cues.filter { it.short == null || !englishOk(it.short!!) }.map { "${it.key}: '${it.text}' → '${it.short}'" }
        assertTrue(bad.isEmpty(), "yoga cues without a short form within $EN_WORDS words:\n${bad.joinToString("\n")}")
        // The live words are the short form; the long sentence is kept for the page and the summary.
        assertTrue(cues.all { it.live == it.short && it.text.endsWith(".") })
    }

    @Test fun mirroredShortFormsSwapSides() {
        for (e in TestContent.repo.cameraExercises()) {
            val spec = e.camera!!
            if (spec.view != CameraView.FRONT) continue
            for (t in spec.targets) for (s in listOfNotNull(t.cueShortIfLow, t.cueShortIfHigh)) {
                val m = PoseHoldCoach.swapSides(s)
                if (Regex("\\b(left|right)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)) assertTrue(m != s, "${e.id}: '$s' doesn't mirror")
            }
        }
    }

    @Test fun everyLiveCueIsShortInHindi() {
        val file = File(TestContent.dir, "hi/cues.json")
        val map = Json.parseToJsonElement(file.readText()).jsonObject["poseCues"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        val bad = mutableListOf<String>()
        for (c in yogaCues()) {
            val hi = map[c.live]
            if (hi == null || !hindiOk(hi)) bad += "'${c.live}' → '$hi'"
            if (map[c.text] == null) bad += "no Hindi for the full sentence '${c.text}'"
        }
        // The fixed cues are string resources: values-hi/strings_cues.xml next to the content assets.
        val res = File(TestContent.dir, "../../res/values-hi/strings_cues.xml")
        assertTrue(res.exists(), "no ${res.path}")
        val strings = Regex("<string name=\"(cue_[a-z_]+)\">([^<]*)</string>").findAll(res.readText()).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue(strings.size >= CueKey.entries.size, "found ${strings.size} Hindi cue strings")
        for ((name, text) in strings) if (!hindiOk(text)) bad += "$name: '$text'"
        assertTrue(bad.isEmpty(), "Hindi live cues over $HI_WORDS words / $HI_CHARS chars, or missing:\n${bad.distinct().joinToString("\n")}")
    }

    private companion object {
        const val EN_WORDS = 4
        const val EN_CHARS = 24
        const val HI_WORDS = 5
        const val HI_CHARS = 30
    }
}
