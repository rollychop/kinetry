@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/*
 * The keyboard (IME). The app is edge-to-edge with adjustResize, so the window never shrinks: each surface pads
 * itself by WindowInsets.ime. KtScreen and KtSheet do it once, and consume it, so nothing inside pads twice and the
 * navigation-bar padding under a sticky bar drops to 0 while the keyboard is up (the bar then sits on the keyboard).
 * Screens under the app's bottom bar get the bar's height consumed first ([KtBarFrame]), so they pad only by the
 * part of the keyboard that rises above the bar.
 */

/** How long the keyboard's height must hold still before a focused field is scrolled into view again. */
internal const val IME_SETTLE_MS = 80L

/**
 * Keeps a text field (or the column holding its label, field and notes) in view while it has focus: when it
 * gains focus, and again each time the keyboard's height settles. The area kept clear below it covers the
 * screen's sticky bar ([LocalStickyBar]) plus [StickyBarGap], so a field is never left under the Save button, plus
 * [extraBelow] for a button that follows the field inline (its Save). Put it on the outermost node of the field.
 */
fun Modifier.keepInViewWhenFocused(extraBelow: Dp = 0.dp): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val below = with(density) { (LocalStickyBar.current + StickyBarGap + extraBelow).toPx() }
    val ime = WindowInsets.ime
    LaunchedEffect(focused, below) {
        if (!focused) return@LaunchedEffect
        snapshotFlow { ime.getBottom(density) }.collectLatest {
            // Each step of the keyboard's slide restarts the wait: scroll once, where it ends.
            delay(IME_SETTLE_MS)
            if (size != IntSize.Zero) requester.bringIntoView(Rect(0f, 0f, size.width.toFloat(), size.height + below))
        }
    }
    this
        .bringIntoViewRequester(requester)
        .onSizeChanged { size = it }
        .onFocusChanged { focused = it.hasFocus }
}

/**
 * The keyboard's Next: on to the next field, or, on the last one, the keyboard closes (instead of a Next that
 * does nothing).
 */
fun FocusManager.nextOrClose() {
    if (!moveFocus(FocusDirection.Next)) clearFocus()
}

/**
 * The app's frame: [content] above an optional [bar] (the bottom navigation). The bar's height is consumed as an
 * inset for the content, so a screen's keyboard padding counts only the part of the keyboard above the bar (the
 * keyboard covers the bar; it is never padded twice).
 */
@Composable
fun KtBarFrame(
    bar: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    var barPx by remember { mutableIntStateOf(0) }
    val barDp = with(LocalDensity.current) { (if (bar != null) barPx else 0).toDp() }
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(PaddingValues(bottom = barDp)), content = content)
        if (bar != null) Box(Modifier.fillMaxWidth().onSizeChanged { barPx = it.height }) { bar() }
    }
}
