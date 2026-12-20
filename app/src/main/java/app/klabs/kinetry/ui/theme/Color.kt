package app.klabs.kinetry.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.klabs.kinetry.core.content.Discipline

/*
 * Colour tokens from docs/design.md B2. Contrast ratios are listed there; any new token needs one.
 */

/** A discipline's line/text colour and its container pair. */
@Immutable
data class DisciplineColors(
    /** Text, lines, markers and working glyph segments. */
    val line: Color,
    val container: Color,
    val onContainer: Color,
)

/**
 * Every colour a screen reads. Material's colour scheme is fed from the same values, but screens
 * use these through [Kt.colors]: discipline colours, `accentInk`, `surfaceSunk` and `hairline`
 * exist only here.
 */
@Immutable
data class ExtendedColors(
    val bg: Color,
    val surface: Color,
    /** Glyph tiles, search field and input wells. In dark mode this is the "raised" surface. */
    val surfaceSunk: Color,
    val ink: Color,
    val inkMuted: Color,
    /** Control boundaries (≥3:1). */
    val outline: Color,
    /** Decorative construction lines and dividers only. */
    val hairline: Color,
    /** Plumb Vermilion: scarce, one per screen region. */
    val accent: Color,
    val onAccent: Color,
    /** Accent-coloured small text and links. */
    val accentInk: Color,
    val error: Color,
    val onError: Color,
    val strength: DisciplineColors,
    val yoga: DisciplineColors,
    val mobility: DisciplineColors,
    val cardio: DisciplineColors,
    val isDark: Boolean,
) {
    fun of(d: Discipline): DisciplineColors = when (d) {
        Discipline.STRENGTH -> strength
        Discipline.YOGA -> yoga
        Discipline.MOBILITY -> mobility
        Discipline.CARDIO -> cardio
    }
}

/** Light theme, "Paper". */
val PaperColors = ExtendedColors(
    bg = Color(0xFFF4F1EA),
    surface = Color(0xFFFBFAF6),
    surfaceSunk = Color(0xFFE9E4D8),
    ink = Color(0xFF1B1A17),
    inkMuted = Color(0xFF57524A),
    outline = Color(0xFF857D6E),
    hairline = Color(0xFFD6CFC0),
    accent = Color(0xFFC9390E),
    onAccent = Color(0xFFFFFFFF),
    accentInk = Color(0xFFB23310),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    strength = DisciplineColors(Color(0xFF2C4FC7), Color(0xFFDCE3FA), Color(0xFF14266B)),
    yoga = DisciplineColors(Color(0xFF1D7356), Color(0xFFD5EDE3), Color(0xFF0C3A2B)),
    mobility = DisciplineColors(Color(0xFF8F5300), Color(0xFFF5E3C7), Color(0xFF4A2B00)),
    cardio = DisciplineColors(Color(0xFFAD1F63), Color(0xFFF7DBE7), Color(0xFF5A0F33)),
    isDark = false,
)

/** Dark theme, "Graphite". */
val GraphiteColors = ExtendedColors(
    bg = Color(0xFF121211),
    surface = Color(0xFF1B1B19),
    surfaceSunk = Color(0xFF262623),
    ink = Color(0xFFF1EDE4),
    inkMuted = Color(0xFFADA799),
    outline = Color(0xFF7C776C),
    hairline = Color(0xFF34332F),
    accent = Color(0xFFFF6A3D),
    onAccent = Color(0xFF1A0A04),
    accentInk = Color(0xFFFF7A52),
    error = Color(0xFFFFB4AB),
    // 0x690005 on #FFB4AB: 8.6:1.
    onError = Color(0xFF690005),
    strength = DisciplineColors(Color(0xFF93ABFF), Color(0xFF1E2A55), Color(0xFFDCE3FA)),
    yoga = DisciplineColors(Color(0xFF62CCA4), Color(0xFF123A2D), Color(0xFFD5EDE3)),
    mobility = DisciplineColors(Color(0xFFF0B04A), Color(0xFF3D2C10), Color(0xFFF5E3C7)),
    cardio = DisciplineColors(Color(0xFFF57DB6), Color(0xFF47182F), Color(0xFFF7DBE7)),
    isDark = true,
)
