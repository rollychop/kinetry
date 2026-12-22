package app.klabs.kinetry.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Kinetry's design tokens (docs/design.md B2–B4, B7). Screens read `Kt.colors`, `Kt.type`, `Kt.shape`,
 * `Kt.space` and `Kt.motion`; Material sits underneath only for ripples, sheets and text selection,
 * fed the same colours and fonts. Dynamic colour is never used.
 */

/** Spacing scale on a 4dp grid. */
object KtSpace {
    val s4 = 4.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s20 = 20.dp
    val s24 = 24.dp
    val s32 = 32.dp
    val s48 = 48.dp
    val s64 = 64.dp

    /** Side margin on compact widths (24dp on medium, see [screenMargin]). */
    val margin = 20.dp
    val cardGap = 12.dp
    val sectionGap = 32.dp

    /** Content never gets wider than this. */
    val maxContent = 640.dp

    /** Screen side margin for a window [width]. */
    fun screenMargin(width: Dp): Dp = if (width >= 600.dp) 24.dp else 20.dp
}

/** Corner scale. */
object KtShape {
    /** Glyph tiles' plates and ticks. */
    val plate = RoundedCornerShape(4.dp)

    /** Chips and inputs. */
    val control = RoundedCornerShape(12.dp)

    /** Cards. */
    val card = RoundedCornerShape(20.dp)

    /** Bottom sheets' top corners. */
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    /** Primary pill buttons and steppers. */
    val pill = CircleShape
}

/** Motion tokens (B7). Use [Kt.motion] helpers so reduced motion is honoured in one place. */
object KtMotion {
    val emphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val standard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

    fun <T> spatialBouncy(): SpringSpec<T> = spring(dampingRatio = 0.55f, stiffness = 600f)
    fun <T> spatialCalm(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 380f)

    /** Data never overshoots. */
    fun <T> dataSpring(): SpringSpec<T> = spring(dampingRatio = 1.0f, stiffness = 200f)

    /** What every spring becomes with reduced motion on: a 120ms standard fade. */
    fun <T> reduced(): FiniteAnimationSpec<T> = tween(durationMillis = 120, easing = standard)

    /** Pose glyph loop: one keyframe-to-keyframe leg, sine eased by core. */
    const val GLYPH_LEG_MS = 2400

    /** Bottom navigation fade-through. */
    const val NAV_FADE_MS = 210
}

/** True when motion should be reduced: the system's animator scale is 0, or the in-app setting says so. */
val LocalReduceMotion = staticCompositionLocalOf { false }

private val LocalExtendedColors = staticCompositionLocalOf { PaperColors }

/** Kinetry's theme tokens. */
object Kt {
    val colors: ExtendedColors
        @Composable @ReadOnlyComposable get() = LocalExtendedColors.current
    val type: KtType get() = KtTypography
    val shape: KtShape get() = KtShape
    val space: KtSpace get() = KtSpace
    val reduceMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReduceMotion.current

    /** [KtMotion.dataSpring], or a short fade with reduced motion. */
    @Composable @ReadOnlyComposable
    fun <T> dataSpec(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) KtMotion.reduced() else KtMotion.dataSpring()

    /** [KtMotion.spatialCalm], or a short fade with reduced motion. */
    @Composable @ReadOnlyComposable
    fun <T> calmSpec(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) KtMotion.reduced() else KtMotion.spatialCalm()
}

/** In-app reduce-motion choice. */
enum class ReduceMotionChoice { SYSTEM, ON, OFF }

/**
 * True when the system turned animations off (Developer options or Remove animations). Watches the
 * setting, so turning it off or on while the app is open takes effect at once.
 */
@Composable
fun systemReducesMotion(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver
    fun read() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var off by remember(context) { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                off = read()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return off
}

private fun materialScheme(c: ExtendedColors): ColorScheme {
    val base = if (c.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.accent, onPrimary = c.onAccent,
        primaryContainer = c.surfaceSunk, onPrimaryContainer = c.ink,
        secondary = c.inkMuted, onSecondary = c.surface,
        secondaryContainer = c.surfaceSunk, onSecondaryContainer = c.ink,
        tertiary = c.accentInk, onTertiary = c.onAccent,
        tertiaryContainer = c.surfaceSunk, onTertiaryContainer = c.ink,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surfaceSunk, onSurfaceVariant = c.inkMuted,
        surfaceTint = c.surface,
        inverseSurface = c.ink, inverseOnSurface = c.bg, inversePrimary = c.accentInk,
        error = c.error, onError = c.onError,
        errorContainer = c.surfaceSunk, onErrorContainer = c.error,
        outline = c.outline, outlineVariant = c.hairline,
        scrim = androidx.compose.ui.graphics.Color.Black,
        surfaceBright = c.surface, surfaceDim = c.bg,
        surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface,
        surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
        surfaceContainerHighest = c.surfaceSunk,
    )
}

private val materialTypography: Typography = with(KtTypography) {
    Typography(
        displayLarge = numeralL, displayMedium = numeralM, displaySmall = displayS,
        headlineLarge = headline, headlineMedium = headline, headlineSmall = title,
        titleLarge = title, titleMedium = titleS, titleSmall = label,
        bodyLarge = body, bodyMedium = bodyS, bodySmall = bodyS,
        labelLarge = label, labelMedium = annotation, labelSmall = annotation,
    )
}

/**
 * Kinetry's theme. [darkTheme] comes from the Appearance setting; [reduceMotion] from the
 * Reduce motion setting, which follows the system unless set.
 */
@Composable
fun KinetryTheme(
    darkTheme: Boolean,
    reduceMotion: ReduceMotionChoice = ReduceMotionChoice.SYSTEM,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) GraphiteColors else PaperColors
    val system = systemReducesMotion()
    val reduce = when (reduceMotion) {
        ReduceMotionChoice.SYSTEM -> system
        ReduceMotionChoice.ON -> true
        ReduceMotionChoice.OFF -> false
    }
    val selection = TextSelectionColors(handleColor = colors.accent, backgroundColor = colors.accent.copy(alpha = 0.3f))
    CompositionLocalProvider(
        LocalExtendedColors provides colors,
        LocalReduceMotion provides reduce,
    ) {
        MaterialTheme(colorScheme = materialScheme(colors), typography = materialTypography) {
            CompositionLocalProvider(LocalTextSelectionColors provides selection, content = content)
        }
    }
}
