@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.klabs.kinetry.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.R

/*
 * Type scale from docs/design.md B3. Each style gets its own instance of a variable font with the
 * exact axis values (weight, width, optical size), so the condensed numerals and the 650-weight
 * headline come straight from the bundled files. minSdk is 28, so variations always apply.
 */

private fun bricolage(weight: Int, width: Float, opsz: Float) = FontFamily(
    Font(
        R.font.bricolage_grotesque,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.width(width),
            FontVariation.Setting("opsz", opsz),
        ),
    ),
)

private fun instrument(weight: Int, width: Float = 100f) = FontFamily(
    Font(
        R.font.instrument_sans,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
    ),
)

private fun mono(weight: Int) = FontFamily(
    Font(
        R.font.jetbrains_mono,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    ),
)

/** Trims the extra leading above the first line and below the last, so numerals sit tight. */
private val tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

@Immutable
data class KtType(
    /** Camera and player rep count. Auto-size down to 64sp. */
    val numeralXL: TextStyle,
    /** Rest and hold timers. */
    val numeralL: TextStyle,
    /** Stat tiles, durations, weight × reps. */
    val numeralM: TextStyle,
    /** First run, plan titles. */
    val displayS: TextStyle,
    /** Screen titles. */
    val headline: TextStyle,
    /** Card titles, exercise names on detail. */
    val title: TextStyle,
    /** List item names, dense buttons. */
    val titleS: TextStyle,
    val body: TextStyle,
    /** Secondary text; never smaller for sentences. */
    val bodyS: TextStyle,
    /** Buttons, chips, tabs. Sentence case. */
    val label: TextStyle,
    /** The single live camera cue. */
    val cue: TextStyle,
    /** Measurements and section headers: `KNEE 92°`. Shown upper-case by AnnotationText. */
    val annotation: TextStyle,
)

val KtTypography = KtType(
    numeralXL = TextStyle(
        fontFamily = bricolage(720, 75f, 96f), fontWeight = FontWeight(720),
        fontSize = 120.sp, lineHeight = 112.sp, fontFeatureSettings = "tnum", lineHeightStyle = tight,
    ),
    numeralL = TextStyle(
        fontFamily = bricolage(680, 80f, 96f), fontWeight = FontWeight(680),
        fontSize = 72.sp, lineHeight = 72.sp, fontFeatureSettings = "tnum", lineHeightStyle = tight,
    ),
    numeralM = TextStyle(
        fontFamily = bricolage(650, 85f, 48f), fontWeight = FontWeight(650),
        fontSize = 40.sp, lineHeight = 44.sp, fontFeatureSettings = "tnum", lineHeightStyle = tight,
    ),
    displayS = TextStyle(
        fontFamily = bricolage(700, 100f, 48f), fontWeight = FontWeight(700),
        fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.01).em,
    ),
    headline = TextStyle(
        fontFamily = bricolage(650, 100f, 28f), fontWeight = FontWeight(650),
        fontSize = 28.sp, lineHeight = 34.sp,
        // Long names wrap at a hyphen or syllable, never mid-word ("Downward-f / acing", B9.3).
        lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto,
    ),
    title = TextStyle(
        fontFamily = bricolage(600, 100f, 20f), fontWeight = FontWeight(600),
        fontSize = 20.sp, lineHeight = 26.sp,
        // Long names wrap at a hyphen or syllable, never mid-word ("Downward-f / acing", B9.3).
        lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto,
    ),
    titleS = TextStyle(
        fontFamily = instrument(600), fontWeight = FontWeight(600),
        fontSize = 16.sp, lineHeight = 22.sp,
        // Long names wrap at a hyphen or syllable, never mid-word ("Downward-f / acing", B9.3).
        lineBreak = LineBreak.Heading, hyphens = Hyphens.Auto,
    ),
    body = TextStyle(
        fontFamily = instrument(400), fontWeight = FontWeight(400),
        fontSize = 16.sp, lineHeight = 24.sp,
    ),
    bodyS = TextStyle(
        fontFamily = instrument(400), fontWeight = FontWeight(400),
        fontSize = 14.sp, lineHeight = 20.sp,
    ),
    label = TextStyle(
        fontFamily = instrument(600), fontWeight = FontWeight(600),
        fontSize = 15.sp, lineHeight = 20.sp,
    ),
    cue = TextStyle(
        fontFamily = instrument(650), fontWeight = FontWeight(650),
        fontSize = 24.sp, lineHeight = 30.sp,
    ),
    annotation = TextStyle(
        fontFamily = mono(500), fontWeight = FontWeight(500),
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.06.em, fontFeatureSettings = "tnum",
    ),
)
