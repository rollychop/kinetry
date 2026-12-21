package app.klabs.kinetry.camera

import android.content.Context
import app.klabs.kinetry.R
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.CuePriority
import app.klabs.kinetry.core.coach.FramingStatus
import app.klabs.kinetry.core.coach.PoseHoldCoach
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.ui.CueText
import app.klabs.kinetry.ui.TestData
import app.klabs.kinetry.ui.camera.spokenWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * M3 tester: the coach in Hindi. Every fixed cue, framing line, yoga cue (both sides, mirrored text
 * included) and every camera-screen string resolves to Hindi, so nothing English leaks onto the screen
 * or into the voice where a Hindi text exists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi")
class CueTextHindiTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val hindi by lazy { CueText.load(context, Locale("hi")) }
    private val devanagari = Regex("[\u0900-\u097F]")

    private fun assertHindi(what: String, english: String, shown: String) {
        assertTrue("$what is empty", shown.isNotBlank())
        assertTrue("$what shows English: '$shown'", devanagari.containsMatchIn(shown))
        assertTrue("$what is the English text", shown != english)
    }

    @Test fun everyFixedCueIsHindi() {
        for (k in CueKey.entries) assertHindi(k.key, k.text, hindi.of(k.cue))
    }

    @Test fun everyFramingLineIsHindi() {
        for (s in FramingStatus.entries) {
            assertHindi(s.key, s.text, hindi.of(s))
            // The framing cue as the session shows it reads the same.
            assertEquals(hindi.of(s), hindi.of(s.cue))
        }
    }

    @Test fun everyYogaCueOnBothSidesIsHindi() {
        val missing = mutableListOf<String>()
        var count = 0
        for (e in TestData.repo.cameraExercises()) {
            val spec = e.camera!!
            for (t in spec.targets) for (text in listOfNotNull(t.cueIfLow, t.cueIfHigh)) {
                val variants = if (spec.view == CameraView.FRONT) setOf(text, PoseHoldCoach.swapSides(text)) else setOf(text)
                for (v in variants) {
                    count++
                    val shown = hindi.of(Cue("pose.${e.id}.${t.joint}.low", v, CuePriority.ALIGNMENT))
                    if (!devanagari.containsMatchIn(shown)) missing += "${e.id}: $v"
                }
            }
        }
        assertTrue("no yoga cues found", count > 20)
        assertTrue("yoga cues without Hindi:\n${missing.joinToString("\n")}", missing.isEmpty())
    }

    @Test fun everyYogaCueIsShownShortInHindiOnBothSides() {
        // The live screen and the voice use the 2–4-word form; each has Hindi, mirrored sides included.
        val missing = mutableListOf<String>()
        for (e in TestData.repo.cameraExercises()) {
            val spec = e.camera!!
            if (spec.targets.isEmpty()) continue
            for (c in app.klabs.kinetry.core.coach.PoseHoldCoach(e.id, spec.view, spec.targets).allCues()) {
                val shown = hindi.of(c)
                if (!devanagari.containsMatchIn(shown) || shown.length > 30) missing += "${e.id}: ${c.live} → $shown"
            }
        }
        assertTrue("short yoga cues without their own Hindi:\n${missing.joinToString("\n")}", missing.isEmpty())
    }

    @Test fun cameraChecksReadInHindi() {
        // The permission explainer and the exercise page list what the coach checks: no English leaks.
        val ids = listOf("squat", "push_up", "lunge", "tree_pose", "warrior_2", "plank")
        for (id in ids) {
            val e = TestData.repo.exercise(id) ?: continue
            for (c in app.klabs.kinetry.ui.screens.cameraChecks(e)) {
                val w = hindi.long(c)
                assertTrue("$id: '$w'", devanagari.containsMatchIn(w))
            }
        }
    }

    @Test fun mirroredYogaCuesSaySidesTheOtherWayRoundInHindiToo() {
        // "Bend your left elbow…" and its mirror must not read the same in Hindi.
        for (e in TestData.repo.cameraExercises()) {
            val spec = e.camera!!
            if (spec.view != CameraView.FRONT) continue
            for (t in spec.targets) for (text in listOfNotNull(t.cueIfLow, t.cueIfHigh)) {
                val mirrored = PoseHoldCoach.swapSides(text)
                if (mirrored == text) continue
                val a = hindi.of(Cue("k", text, CuePriority.ALIGNMENT))
                val b = hindi.of(Cue("k", mirrored, CuePriority.ALIGNMENT))
                assertTrue("${e.id}: '$text' and '$mirrored' both read '$a'", a != b)
            }
        }
    }

    @Test fun spokenWordsAreTheHindiOnScreenWordsWhenAHindiVoiceExists() {
        val switch = context.getString(R.string.coach_switch_sides)
        assertTrue(devanagari.containsMatchIn(switch))
        for (k in CueKey.entries) assertEquals(hindi.of(k.cue), spokenWords(k.cue, hindi, english = false, switchSides = switch))
        assertEquals(switch, spokenWords(CoachPipeline.SWITCH_SIDES, hindi, english = false, switchSides = switch))
        // No Hindi voice: whole English sentences, never a mix.
        for (k in CueKey.entries) assertEquals(k.short, spokenWords(k.cue, hindi, english = true, switchSides = switch))
        assertEquals("Switch sides", spokenWords(CoachPipeline.SWITCH_SIDES, hindi, english = true, switchSides = switch))
    }

    @Test fun everyCameraScreenStringHasAHindiText() {
        // Format-only strings ("/ %d", the performance line) are the same in every language.
        val formatOnly = setOf("coach_of_target", "coach_perf")
        val english = RuntimeEnvironment.getApplication().createConfigurationContext(
            android.content.res.Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val names = R.string::class.java.fields.map { it.name }
            .filter { n -> listOf("coach_", "camera_", "cue_", "framing_").any { n.startsWith(it) } && n !in formatOnly }
        assertTrue("found ${names.size} camera strings", names.size > 40)
        val leaks = names.filter { n ->
            val id = R.string::class.java.getField(n).getInt(null)
            val hi = context.getString(id)
            hi == english.getString(id) || !devanagari.containsMatchIn(hi)
        }
        assertTrue("camera strings not in Hindi: $leaks", leaks.isEmpty())
    }

    @Test fun anotherLanguageWithoutACueFileKeepsYogaCuesInEnglish() {
        // A language with string resources but no cues.json (none yet besides Hindi) must not crash or blank.
        val t = CueText.load(context, Locale("ta"))
        val cue = Cue("pose.tree_pose.left_knee.low", "Straighten your standing leg.", CuePriority.ALIGNMENT)
        assertEquals("Straighten your standing leg.", t.of(cue))
        assertTrue(CueText.parsePoseCues("{broken").isEmpty())
        assertTrue(CueText.parsePoseCues("""{"schema":1}""").isEmpty())
    }
}
