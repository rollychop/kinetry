package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.ui.theme.Kt

/**
 * A short list whose items can be dragged by their handle, swapping with a neighbour once the dragged
 * item passes half of it. TalkBack gets "Move up" and "Move down" custom actions instead.
 * [content] gets the item's index, the item, the modifier for its drag handle, and [actions]: a
 * semantics modifier carrying Move up / Move down, which MUST go on the item's own focusable node
 * (its clickable row), because TalkBack only offers actions on the node it focuses.
 */
@Composable
fun <T> ReorderList(
    items: List<T>,
    keyOf: (T) -> Any,
    onMove: (from: Int, to: Int) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 8.dp,
    content: @Composable (index: Int, item: T, handle: Modifier, actions: Modifier) -> Unit,
) {
    val list by rememberUpdatedState(items)
    val move by rememberUpdatedState(onMove)
    val heights = remember { mutableStateMapOf<Any, Int>() }
    var dragging by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { spacing.toPx() }
    val up = stringResource(R.string.a11y_move_up)
    val down = stringResource(R.string.a11y_move_down)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        items.forEachIndexed { index, item ->
            val k = keyOf(item)
            key(k) {
                val handle = Modifier.pointerInput(k) {
                    detectDragGestures(
                        onDragStart = { dragging = k; offset = 0f },
                        onDragEnd = { dragging = null; offset = 0f },
                        onDragCancel = { dragging = null; offset = 0f },
                    ) { change, amount ->
                        change.consume()
                        offset += amount.y
                        val i = list.indexOfFirst { keyOf(it) == k }
                        if (i < 0) return@detectDragGestures
                        if (offset > 0 && i < list.lastIndex) {
                            val h = (heights[keyOf(list[i + 1])] ?: 0) + gapPx
                            if (offset > h / 2) { move(i, i + 1); offset -= h }
                        } else if (offset < 0 && i > 0) {
                            val h = (heights[keyOf(list[i - 1])] ?: 0) + gapPx
                            if (-offset > h / 2) { move(i, i - 1); offset += h }
                        }
                    }
                }
                val actions = buildList {
                    if (index > 0) add(CustomAccessibilityAction(up) { move(index, index - 1); true })
                    if (index < items.lastIndex) add(CustomAccessibilityAction(down) { move(index, index + 1); true })
                }
                val lifted = dragging == k
                Box(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (lifted) offset else 0f
                            shadowElevation = 0f
                            alpha = if (lifted) 0.96f else 1f
                        }
                        .onSizeChanged { heights[k] = it.height },
                ) {
                    content(index, item, handle, Modifier.semantics { customActions = actions })
                }
            }
        }
    }
}

/** The drag handle drawn as two rules; decorative for TalkBack (the item carries the actions). */
@Composable
fun DragHandle(handle: Modifier, modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp).then(handle), contentAlignment = Alignment.Center) {
        Icon(KtIcons.Grip, null, tint = Kt.colors.inkMuted, modifier = Modifier.size(24.dp))
    }
}
