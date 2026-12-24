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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.semantics.contentDescription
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
                    // The keyboard first (consumed), then the navigation bar's remainder: 0 while typing.
                    .imePadding()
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
 * How big the bottom bar's labels are drawn, as a factor on the label token's size (which already carries the
 * user's text scale), and whether a label may wrap at a space.
 */
data class BottomLabelFit(val factor: Float, val wrap: Boolean)

/**
 * Fits five or more labels to their slot by measurement (docs/diet-plan.md §4.3). [widthOf] measures a text at a
 * factor; [slotPx] is the room each label has. The factor steps down from 1 until the widest label fits on one
 * line, never below the system's default size ([fontScale] 1.0). If even that doesn't fit, labels may wrap at a
 * space, and a single word that is still too wide shrinks until it fits (floor 12sp). Never mid-word, never cut.
 */
fun fitBottomLabels(labels: List<String>, fontScale: Float, slotPx: Float, widthOf: (String, Float) -> Float): BottomLabelFit {
    val floor = (1f / fontScale).coerceAtMost(1f)
    var k = 1f
    while (k > floor + 1e-4f && labels.any { widthOf(it, k) > slotPx }) k = (k - 0.025f).coerceAtLeast(floor)
    if (labels.all { widthOf(it, k) <= slotPx }) return BottomLabelFit(k, wrap = false)
    // Wrap at spaces; shrink further only for a word that doesn't fit on its own line (down to 12sp of 15sp).
    val wordFloor = (0.8f / fontScale).coerceAtMost(floor)
    val words = labels.flatMap { it.split(' ', '\u00A0') }.filter { it.isNotEmpty() }
    while (k > wordFloor + 1e-4f && words.any { widthOf(it, k) > slotPx }) k = (k - 0.025f).coerceAtLeast(wordFloor)
    return BottomLabelFit(k, wrap = true)
}

/**
 * The bottom bar: always-labelled destinations on a surface whose top edge is a ruler. The active item gets a
 * plumb line hanging from the ruler, ink icon and heavier label. Four labels keep their 1.3× cap; five or more
 * are fitted to the slot by measurement ([fitBottomLabels]) and their icons grow at large text.
 */
@Composable
fun <T> KtBottomBar(items: List<BottomItem<T>>, selected: T, onSelect: (T) -> Unit) {
    val c = Kt.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fontScale = density.fontScale
    val five = items.size >= 5
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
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
        BoxWithConstraints(Modifier.widthIn(max = KtSpace.maxContent).fillMaxWidth()) {
            val base = Kt.type.label
            val fit = if (five) {
                val slotPx = with(density) { (maxWidth / items.size - 4.dp).toPx() }
                androidx.compose.runtime.remember(items.map { it.label }, fontScale, slotPx) {
                    // Measured at the selected weight (600), the wider of the two.
                    fitBottomLabels(items.map { it.label }, fontScale, slotPx) { text, k ->
                        measurer.measure(
                            text,
                            base.copy(fontSize = base.fontSize * k, lineHeight = base.lineHeight * k),
                            softWrap = false,
                            maxLines = 1,
                        ).size.width.toFloat()
                    }
                }
            } else {
                // The label token (B3). Four labels share 360dp, so their text scale stops at 1.3×, as platform nav
                // bars do, rather than breaking a word across lines.
                BottomLabelFit(if (fontScale > 1.3f) 1.3f / fontScale else 1f, wrap = true)
            }
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                items.forEach { item ->
                    val on = item.key == selected
                    Column(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .focusRing(KtShape.plate)
                            .selectable(on, role = Role.Tab) { onSelect(item.key) }
                            .semantics { contentDescription = item.label }
                            .drawBehind {
                                if (on) {
                                    val x = size.width / 2
                                    drawLine(c.ink, Offset(x, 0f), Offset(x, 10.dp.toPx()), strokeWidth = 2.dp.toPx())
                                    drawCircle(c.ink, 2.5.dp.toPx(), Offset(x, 10.dp.toPx()))
                                }
                            }
                            .padding(top = 16.dp, bottom = 8.dp, start = 2.dp, end = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        val icon = if (five && fontScale >= 1.3f) 28.dp else 24.dp
                        Icon(item.icon, null, tint = if (on) c.ink else c.inkMuted, modifier = Modifier.size(icon))
                        Text(
                            item.label,
                            style = base.copy(
                                fontSize = base.fontSize * fit.factor,
                                lineHeight = base.lineHeight * fit.factor,
                                fontWeight = if (on) base.fontWeight else androidx.compose.ui.text.font.FontWeight(500),
                                textAlign = TextAlign.Center,
                                hyphens = androidx.compose.ui.text.style.Hyphens.None,
                            ),
                            color = if (on) c.ink else c.inkMuted,
                            // The fit leaves room for the whole label on one line; two lines only when it must wrap at a space.
                            maxLines = if (fit.wrap) 2 else 1,
                            overflow = if (five) TextOverflow.Visible else TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
