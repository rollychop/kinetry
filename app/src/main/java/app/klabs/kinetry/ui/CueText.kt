package app.klabs.kinetry.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.klabs.kinetry.R
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.FramingStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * The words for a camera coach cue in the UI's language, shown and spoken.
 *
 * - The fixed rep and hold cues ([CueKey]) and framing lines ([FramingStatus]) are string resources
 *   (`values/strings_cues.xml` and its translations, key with dots as underscores: `cue.go_lower` → `cue_go_lower`).
 * - A yoga hold's cue is data (`pose.<id>.<joint>.low`): its text is looked up, mirrored sides included,
 *   in `content/<lang>/cues.json` (`poseCues`, keyed by the English text), else stays English.
 *
 * [of] gives the live words (the 2–4-word form, B8) for the camera screen and the voice; [long] gives
 * the full sentence for the exercise page, the permission explainer and the summary.
 */
class CueText internal constructor(
    private val string: (Int) -> String,
    private val poseCues: Map<String, String>,
) {
    /** The live words to show (and speak) for [cue]. */
    fun of(cue: Cue): String {
        CueKey.fromKey(cue.key)?.let { return string(stringRes(it)) }
        framingByKey[cue.key]?.let { return string(stringRes(it)) }
        return poseCues[cue.live] ?: poseCues[cue.text] ?: cue.live
    }

    /** The full sentence for [cue] (a yoga cue's long form; the fixed cues have one form). */
    fun long(cue: Cue): String {
        CueKey.fromKey(cue.key)?.let { return string(stringRes(it)) }
        framingByKey[cue.key]?.let { return string(stringRes(it)) }
        return poseCues[cue.text] ?: cue.text
    }

    fun of(status: FramingStatus): String = string(stringRes(status))

    /**
     * The framing line, naming the body part that is out of view for "Step back" ([missing] is one of
     * [app.klabs.kinetry.camera.FramingMeter]'s part bits, or null).
     */
    fun of(status: FramingStatus, missing: Int?): String {
        if (status != FramingStatus.STEP_BACK || missing == null) return of(status)
        return string(stepBackRes(missing) ?: return of(status))
    }

    companion object {
        private val framingByKey = FramingStatus.entries.associateBy { it.key }

        /** English everywhere: the core's own texts (tests, previews). */
        val English = CueText({ id -> englishById[id].orEmpty() }, emptyMap())

        private val englishById: Map<Int, String> by lazy {
            CueKey.entries.associate { stringRes(it) to it.short } + FramingStatus.entries.associate { stringRes(it) to it.text } +
                PARTS.toList().mapNotNull { p -> stepBackRes(p)?.let { it to "Step back: ${partName(p)} not visible" } }
        }

        /** Loads the cue words for [locale]'s language; read off the main thread (it parses a JSON asset). */
        fun load(context: Context, locale: Locale): CueText {
            val app = context.applicationContext
            val res = context.resources
            val json = runCatching {
                app.assets.open("content/${locale.language}/cues.json").bufferedReader().use { it.readText() }
            }.getOrNull()
            return CueText({ res.getString(it) }, parsePoseCues(json))
        }

        /** The `poseCues` map of a cues.json, or empty when there is none or it can't be read. */
        fun parsePoseCues(json: String?): Map<String, String> {
            if (json == null) return emptyMap()
            return runCatching {
                Json.parseToJsonElement(json).jsonObject["poseCues"]?.jsonObject
                    ?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
            }.getOrDefault(emptyMap())
        }

        @StringRes
        fun stringRes(key: CueKey): Int = when (key) {
            CueKey.LOOKS_GOOD -> R.string.cue_looks_good
            CueKey.KEEP_IN_VIEW -> R.string.cue_keep_in_view
            CueKey.GET_READY -> R.string.cue_get_ready
            CueKey.HIPS_SAG -> R.string.cue_hips_sag
            CueKey.DONT_ARCH -> R.string.cue_dont_arch
            CueKey.GO_LOWER -> R.string.cue_go_lower
            CueKey.STAND_TALL -> R.string.cue_stand_tall
            CueKey.CHEST_LOWER -> R.string.cue_chest_lower
            CueKey.STRAIGHTEN_ARMS -> R.string.cue_straighten_arms
            CueKey.BACK_KNEE_LOWER -> R.string.cue_back_knee_lower
            CueKey.HIPS_HIGHER -> R.string.cue_hips_higher
            CueKey.HANDS_OVERHEAD -> R.string.cue_hands_overhead
            CueKey.FEET_WIDER -> R.string.cue_feet_wider
            CueKey.SLOW_DOWN -> R.string.cue_slow_down
            CueKey.CHEST_UP -> R.string.cue_chest_up
            CueKey.HEELS_DOWN -> R.string.cue_heels_down
            CueKey.HIPS_HIGH -> R.string.cue_hips_high
            CueKey.STACK_SHOULDERS -> R.string.cue_stack_shoulders
            CueKey.FOREARMS_DOWN -> R.string.cue_forearms_down
            CueKey.STAY_TALL -> R.string.cue_stay_tall
            CueKey.LONGER_STEP -> R.string.cue_longer_step
            CueKey.FEET_FURTHER -> R.string.cue_feet_further
            CueKey.HEELS_CLOSER -> R.string.cue_heels_closer
            CueKey.HINGE_LOWER -> R.string.cue_hinge_lower
            CueKey.CURL_HIGHER -> R.string.cue_curl_higher
            CueKey.KNEES_TO_CHEST -> R.string.cue_knees_to_chest
            CueKey.LEGS_HIGHER -> R.string.cue_legs_higher
            CueKey.LEG_HIGHER -> R.string.cue_leg_higher
            CueKey.REACH_SHINS -> R.string.cue_reach_shins
            CueKey.KICK_HIGHER -> R.string.cue_kick_higher
            CueKey.RAISE_HIGHER -> R.string.cue_raise_higher
            CueKey.LOWER_FULLY -> R.string.cue_lower_fully
            CueKey.HINGE_HIPS -> R.string.cue_hinge_hips
            CueKey.BACK_LEG_LONG -> R.string.cue_back_leg_long
            CueKey.SHOULDERS_ONLY -> R.string.cue_shoulders_only
            CueKey.LEGS_STRAIGHT -> R.string.cue_legs_straight
            CueKey.STOP_AT_SHOULDER -> R.string.cue_stop_at_shoulder
            CueKey.NO_LEAN_BACK -> R.string.cue_no_lean_back
            CueKey.KNEES_OUT -> R.string.cue_knees_out
            CueKey.OTHER_LEG_STRAIGHT -> R.string.cue_other_leg_straight
        }

        private val PARTS = app.klabs.kinetry.camera.FramingMeter.PARTS

        private fun partName(p: Int): String = when (p) {
            app.klabs.kinetry.camera.FramingMeter.HEAD -> "head"
            app.klabs.kinetry.camera.FramingMeter.SHOULDERS -> "shoulders"
            app.klabs.kinetry.camera.FramingMeter.HIPS -> "hips"
            app.klabs.kinetry.camera.FramingMeter.KNEES -> "knees"
            else -> "feet"
        }

        /** "Step back: feet not visible" and the like, for a framing meter part bit. */
        @StringRes
        fun stepBackRes(part: Int): Int? = when (part) {
            app.klabs.kinetry.camera.FramingMeter.HEAD -> R.string.framing_step_back_head
            app.klabs.kinetry.camera.FramingMeter.SHOULDERS -> R.string.framing_step_back_shoulders
            app.klabs.kinetry.camera.FramingMeter.HIPS -> R.string.framing_step_back_hips
            app.klabs.kinetry.camera.FramingMeter.KNEES -> R.string.framing_step_back_knees
            app.klabs.kinetry.camera.FramingMeter.FEET -> R.string.framing_step_back_feet
            else -> null
        }

        @StringRes
        fun stringRes(status: FramingStatus): Int = when (status) {
            FramingStatus.OK -> R.string.framing_ok
            FramingStatus.NO_PERSON -> R.string.framing_no_person
            FramingStatus.STEP_BACK -> R.string.framing_step_back
            FramingStatus.MORE_LIGHT -> R.string.framing_more_light
            FramingStatus.TURN_SIDE -> R.string.framing_turn_side
            FramingStatus.FACE_CAMERA -> R.string.framing_face_camera
        }
    }
}

/** [CueText] for the composition's language: English text until the language's cue file is read. */
@Composable
fun rememberCueText(): CueText {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var text by remember(locale) { mutableStateOf(CueText({ context.resources.getString(it) }, emptyMap())) }
    LaunchedEffect(locale) { text = withContext(Dispatchers.IO) { CueText.load(context, locale) } }
    return text
}
