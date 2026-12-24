package app.klabs.kinetry.diet.d4b

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import app.klabs.kinetry.core.diet.VisionScoring
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.d2.DietSamples
import app.klabs.kinetry.diet.d2.Themed
import app.klabs.kinetry.diet.d2.allText
import app.klabs.kinetry.diet.ui.PhotoActions
import app.klabs.kinetry.diet.ui.PhotoScreen
import app.klabs.kinetry.diet.ui.PhotoSettingsActions
import app.klabs.kinetry.diet.ui.PhotoSettingsScreen
import app.klabs.kinetry.diet.ui.SearchActions
import app.klabs.kinetry.diet.ui.SearchScreen
import app.klabs.kinetry.diet.vision.PhotoModelUi
import app.klabs.kinetry.diet.vision.PhotoShot
import app.klabs.kinetry.diet.vision.PhotoSuggestion
import org.junit.Rule
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D4b tester: the photo screens' TalkBack nodes, numbers and switch-off state, in English and Hindi. */
abstract class TesterPhotoScreensBase {
    @get:Rule val rule = createComposeRule()
    protected val ctx = RuntimeEnvironment.getApplication()
    protected fun s(id: Int) = ctx.getString(id)

    protected val suggestions = listOf(
        PhotoSuggestion(DietSamples.dal, VisionScoring.Match.CLOSE),
        PhotoSuggestion(DietSamples.roti, VisionScoring.Match.POSSIBLE),
        PhotoSuggestion(DietSamples.rice, VisionScoring.Match.UNSURE),
    )

    @Test fun thePhotoScreenShowsNoNumbersOrCalories() {
        rule.setContent { Themed { PhotoScreen(PhotoShot(PhotoShot.Phase.RESULT, suggestions), object : PhotoActions {}, preview = {}) } }
        rule.waitForIdle()
        val bad = rule.allText().filter { Regex("""\d|%|kcal|कैलोरी""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        assertTrue(bad.isEmpty(), "numbers on the photo screen (they belong on the serving sheet): $bad")
    }

    @Test fun switchedOffShowsNoModelCardOrDownload() {
        rule.setContent {
            Themed {
                PhotoSettingsScreen(
                    on = false, wifiOnly = true,
                    model = PhotoModelUi(available = true, downloadBytes = 19_575_290),
                    foodDataInstalled = true, actions = object : PhotoSettingsActions {},
                )
            }
        }
        rule.waitForIdle()
        val texts = rule.allText()
        assertFalse(texts.any { it == s(R.string.photo_model_title) }, "$texts")
        assertFalse(texts.any { it == s(R.string.photo_model_body) }, "$texts")
        assertFalse(texts.any { it == s(R.string.photo_model_delete) }, "$texts")
        assertTrue(texts.any { it == s(R.string.photo_switch_sub) }, "the Beta line is there while off")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class TesterPhotoScreensTest : TesterPhotoScreensBase() {
    @Test fun eachSuggestionIsOneTappableNodeWithItsStrength() {
        rule.setContent { Themed { PhotoScreen(PhotoShot(PhotoShot.Phase.RESULT, suggestions), object : PhotoActions {}, preview = {}) } }
        rule.waitForIdle()
        for ((food, word) in listOf("Dal tadka" to R.string.photo_match_close, "Roti (chapati)" to R.string.photo_match_possible, "Rice, white, cooked" to R.string.photo_match_unsure)) {
            rule.onNode(hasClickAction() and hasText(food) and hasText(s(word))).assertExists()
        }
    }

    @Test fun takePhotoIsDisabledWhileLookingAndEnabledWhenReady() {
        val shot = mutableStateOf(PhotoShot(PhotoShot.Phase.LOOKING))
        rule.setContent { Themed { PhotoScreen(shot.value, object : PhotoActions {}, preview = {}) } }
        rule.onNode(hasClickAction() and hasText(s(R.string.photo_take))).assertIsNotEnabled()
        shot.value = PhotoShot(PhotoShot.Phase.READY)
        rule.waitForIdle()
        rule.onNode(hasClickAction() and hasText(s(R.string.photo_take))).assertIsEnabled()
    }

    @Ignore("BUG: "Not here? Search" shown with no suggestions (ready, looking, failed, camera failed); UI M2")
    @Test fun notHereSearchOnlyBelowSuggestions() {
        // reviews/d4b-ui-critique.md M2: "Not here?" reads as "the dish isn't in this list"; with no list it's wrong.
        val shot = mutableStateOf(PhotoShot(PhotoShot.Phase.READY))
        val failed = mutableStateOf(false)
        rule.setContent { Themed { PhotoScreen(shot.value, object : PhotoActions {}, preview = {}, cameraFailed = failed.value) } }
        val notHere = s(R.string.photo_search)
        fun shown() = rule.allText().any { it == notHere }
        for (phase in listOf(PhotoShot.Phase.READY, PhotoShot.Phase.LOOKING, PhotoShot.Phase.FAILED, PhotoShot.Phase.NO_MODEL)) {
            shot.value = PhotoShot(phase)
            rule.waitForIdle()
            assertFalse(shown(), "\"$notHere\" in $phase")
        }
        shot.value = PhotoShot(PhotoShot.Phase.READY); failed.value = true
        rule.waitForIdle()
        assertFalse(shown(), "\"$notHere\" with the camera failed")
        shot.value = PhotoShot(PhotoShot.Phase.RESULT, suggestions); failed.value = false
        rule.waitForIdle()
        assertTrue(shown(), "it stays under the suggestions")
    }

    @Test fun searchShowsTheLabelledCameraOnlyWhenPhotoIsOn() {
        val on = mutableStateOf(false)
        rule.setContent { Themed { SearchScreen(DietSamples.search, true, 400_000, true, object : SearchActions {}, photo = on.value) } }
        rule.waitForIdle()
        val label = s(R.string.photo_entry)
        assertTrue(rule.onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().isEmpty(), "no camera while the switch is off")
        on.value = true
        rule.waitForIdle()
        rule.onNode(hasContentDescription(label) and hasClickAction()).assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "hi-w360dp-h800dp-xxhdpi")
class TesterPhotoScreensHindiTest : TesterPhotoScreensBase()
