package app.klabs.kinetry.ui

import android.content.Context
import org.robolectric.RuntimeEnvironment
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** Cue words: string resources for the fixed cues and framing, cues.json for yoga holds, English as the fallback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CueTextTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val devanagari = Regex("[\\u0900-\\u097F]")

    @Test
    fun englishResourcesMatchTheCoreTexts() {
        val text = CueText.load(context, Locale.ENGLISH)
        // The live (short) words: the resources hold the 2–4-word forms the camera screen shows.
        CueKey.entries.forEach { assertEquals(it.name, it.short, text.of(it.cue)) }
        FramingStatus.entries.forEach { assertEquals(it.name, it.text, text.of(it)) }
        CueKey.entries.forEach { assertEquals(it.short, CueText.English.of(it.cue)) }
        // "Step back" names the part out of view.
        assertEquals("Step back: feet not visible", text.of(FramingStatus.STEP_BACK, app.klabs.kinetry.camera.FramingMeter.FEET))
        assertEquals(CueText.English.of(FramingStatus.STEP_BACK, app.klabs.kinetry.camera.FramingMeter.HEAD), text.of(FramingStatus.STEP_BACK, app.klabs.kinetry.camera.FramingMeter.HEAD))
        assertEquals("Step back", text.of(FramingStatus.STEP_BACK, null))
    }

    @Test
    @Config(qualifiers = "hi")
    fun hindiCoversEveryFixedCueAndYogaHold() {
        val text = CueText.load(context, Locale("hi"))
        CueKey.entries.forEach { assertTrue(it.name, devanagari.containsMatchIn(text.of(it.cue))) }
        FramingStatus.entries.forEach { assertTrue(it.name, devanagari.containsMatchIn(text.of(it))) }
        val pose = Cue("pose.warrior_2.left_shoulder.low", "Raise your left arm to shoulder height.", CuePriority.ALIGNMENT, "Left arm higher")
        assertTrue(devanagari.containsMatchIn(text.of(pose)))
        // Live: the short form; the exercise page and the summary: the full sentence.
        assertTrue(text.of(pose) != text.long(pose))
        assertTrue(devanagari.containsMatchIn(text.long(pose)))
        // A text the file doesn't have stays English rather than going blank.
        val unknown = Cue("pose.x.y.low", "Something new.", CuePriority.ALIGNMENT)
        assertEquals("Something new.", text.of(unknown))
    }

    @Test
    fun badOrMissingCueFilesGiveNoTranslations() {
        assertEquals(emptyMap<String, String>(), CueText.parsePoseCues(null))
        assertEquals(emptyMap<String, String>(), CueText.parsePoseCues("{not json"))
        assertEquals(mapOf("a" to "b"), CueText.parsePoseCues("""{"schema":1,"poseCues":{"a":"b"}}"""))
    }
}
