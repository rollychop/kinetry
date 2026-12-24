package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.ui.theme.Kt

/**
 * The height of the sticky bar laid over the bottom of the enclosing [KtScreen]'s content (its
 * navigation-bar inset included), or 0 when there is none. Read it through [stickyBarBottom].
 */
val LocalStickyBar = compositionLocalOf { 0.dp }

/** The gap kept between a screen's last item and its sticky bar. */
val StickyBarGap: Dp = 16.dp

/**
 * The one bottom padding for scrolling content on a screen with a sticky bar: the bar's height
 * (navigation bar included) plus 16dp, so the last item can always scroll clear of the bar.
 * Without a bar it is a plain 24dp end margin.
 */
@Composable
fun stickyBarBottom(): Dp {
    val bar = LocalStickyBar.current
    return if (bar > 0.dp) bar + StickyBarGap else 24.dp
}

/** [stickyBarBottom] as a modifier, for a `Column` with `verticalScroll`. Put it after the scroll. */
fun Modifier.stickyBarPadding(): Modifier = composed { padding(bottom = stickyBarBottom()) }

/** [stickyBarBottom] as `contentPadding` for a `LazyColumn`, with optional [top]. */
@Composable
fun stickyBarContentPadding(top: Dp = 0.dp): PaddingValues = PaddingValues(top = top, bottom = stickyBarBottom())

/** Test tag of every sticky bar, so screenshot tests can check nothing ends under it. */
const val STICKY_BAR_TAG = "kt-sticky-bar"

/** How tall the fade above a sticky bar is: content scrolling under the bar softens into it. */
private val BarFade = 20.dp

/**
 * Lays [bar] over the bottom of [content]: the content fills the whole height (so it can scroll under
 * the bar) and gets the bar's height through [LocalStickyBar]. A short fade above the bar means
 * anything passing under it fades out instead of being hard-cut. The bar takes all touches over it.
 */
@Composable
internal fun StickyBarLayout(bar: @Composable () -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val bg = Kt.colors.bg
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minHeight = 0)
        val barPlaceables = subcompose("bar") {
            Column(Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth().height(BarFade).background(Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg))))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .testTag(STICKY_BAR_TAG)
                        .background(bg)
                        // Taps on the bar's empty parts never reach the content scrolling beneath it.
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                ) { bar() }
            }
        }.map { it.measure(loose) }
        val barHeight = barPlaceables.maxOfOrNull { it.height } ?: 0
        val solid = (barHeight - BarFade.roundToPx()).coerceAtLeast(0)
        val contentPlaceables = subcompose("content") {
            // The content's own height is the viewport a focused field is kept in (Ime.kt), above the keyboard.
            val viewport = if (constraints.hasBoundedHeight) constraints.maxHeight.toDp() else 0.dp
            CompositionLocalProvider(LocalStickyBar provides solid.toDp(), LocalImeViewport provides viewport) {
                Box(Modifier.fillMaxSize(), content = content)
            }
        }.map { it.measure(constraints) }
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        layout(width, height) {
            contentPlaceables.forEach { it.place(0, 0) }
            barPlaceables.forEach { it.place(0, height - barHeight) }
        }
    }
}

/**
 * Fades the bottom [length] of a scrolling area while there is more below, so a sheet's list ends in
 * a fade rather than a hard cut above its buttons. Put it before `verticalScroll(state)`.
 */
fun Modifier.fadeBottomEdge(state: ScrollState, length: Dp = 24.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        if (state.canScrollForward) {
            val h = length.toPx().coerceAtMost(size.height)
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - h, endY = size.height),
                topLeft = Offset(0f, size.height - h),
                size = Size(size.width, h),
                blendMode = BlendMode.DstIn,
            )
        }
    }
