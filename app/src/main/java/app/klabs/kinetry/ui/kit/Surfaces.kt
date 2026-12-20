@file:OptIn(ExperimentalMaterial3Api::class)

package app.klabs.kinetry.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.core.glyph.GlyphAnimation
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.theme.KtSpace

/**
 * A bottom sheet in Kinetry's style: surface (raised in dark), 28dp top corners, hairline handle.
 * Sheets are the only place a shadow is allowed.
 */
@Composable
fun KtSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = KtShape.sheet,
        containerColor = if (c.isDark) c.surfaceSunk else c.surface,
        contentColor = c.ink,
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(c.outline),
            )
        },
        sheetMaxWidth = KtSpace.maxContent,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
        BoxWithConstraints {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = (maxHeight - top).coerceAtLeast(0.dp))
                    .navigationBarsPadding()
                    .padding(start = margin, end = margin, bottom = 16.dp),
                content = content,
            )
        }
    }
}

/** A sheet title (`title`) with an optional line under it. */
@Composable
fun SheetTitle(title: String, subtitle: String? = null, annotation: String? = null) {
    Column(Modifier.padding(top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (annotation != null) AnnotationText(annotation)
        Text(title, style = Kt.type.title, color = Kt.colors.ink, modifier = Modifier.semantics { heading() })
        if (subtitle != null) Text(subtitle, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
    }
}

/**
 * An empty state (B8): a glyph vignette on a ruled plate, one sentence, at most one action.
 * Empty states never use the accent except on that one button.
 */
@Composable
fun EmptyState(
    vignette: GlyphAnimation,
    sentence: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
    frame: Int = 0,
    /** Outlined where another accent action is already on screen (B10: one accent per region). */
    actionStyle: KtButtonStyle = KtButtonStyle.Primary,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        PoseGlyph(
            vignette,
            Modifier.size(width = 208.dp, height = 144.dp),
            motion = GlyphMotion.Still(frame),
            stroke = 3.5.dp,
        )
        Text(
            sentence,
            style = Kt.type.body,
            color = Kt.colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        if (action != null) KtButton(action, onAction, style = actionStyle)
    }
}

/** One bottom navigation destination. */
data class BottomItem<T>(val key: T, val label: String, val icon: ImageVector)

/**
 * The bottom bar: four always-labelled destinations on a surface whose top edge is a ruler. The
 * active item gets a plumb line hanging from the ruler, ink icon and heavier label.
 */
@Composable
fun <T> KtBottomBar(items: List<BottomItem<T>>, selected: T, onSelect: (T) -> Unit) {
    val c = Kt.colors
    Box(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .drawBehind {
                val w = 1.dp.toPx()
                drawLine(c.hairline, Offset(0f, w / 2), Offset(size.width, w / 2), strokeWidth = w)
                val step = 8.dp.toPx()
                var x = step
                var i = 1
                while (x < size.width) {
                    val h = if (i % 4 == 0) 5.dp.toPx() else 3.dp.toPx()
                    drawLine(c.hairline, Offset(x, 0f), Offset(x, h), strokeWidth = w)
                    x += step
                    i++
                }
            }
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(Modifier.widthIn(max = KtSpace.maxContent).fillMaxWidth().selectableGroup()) {
            items.forEach { item ->
                val on = item.key == selected
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 64.dp)
                        .focusRing(KtShape.plate)
                        .selectable(on, role = Role.Tab) { onSelect(item.key) }
                        .drawBehind {
                            if (on) {
                                val x = if (layoutDirection == LayoutDirection.Rtl) size.width / 2 else size.width / 2
                                drawLine(c.ink, Offset(x, 0f), Offset(x, 10.dp.toPx()), strokeWidth = 2.dp.toPx())
                                drawCircle(c.ink, 2.5.dp.toPx(), Offset(x, 10.dp.toPx()))
                            }
                        }
                        .padding(top = 16.dp, bottom = 8.dp, start = 2.dp, end = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(item.icon, null, tint = if (on) c.ink else c.inkMuted, modifier = Modifier.size(24.dp))
                    // The label token (B3). Four labels share 360dp, so its text scale stops at 1.3×,
                    // as platform nav bars do, rather than breaking a word across lines.
                    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                    val cap = if (fontScale > 1.3f) 1.3f / fontScale else 1f
                    Text(
                        item.label,
                        style = Kt.type.label.copy(
                            fontSize = Kt.type.label.fontSize * cap,
                            lineHeight = Kt.type.label.lineHeight * cap,
                            fontWeight = if (on) Kt.type.label.fontWeight else androidx.compose.ui.text.font.FontWeight(500),
                            textAlign = TextAlign.Center,
                        ),
                        color = if (on) c.ink else c.inkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
