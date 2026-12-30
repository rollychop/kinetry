package app.klabs.kinetry.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/**
 * A chip: 40dp pill-ish (12dp corners) inside a 48dp touch area. Selected chips invert to ink, and
 * multi-select chips also show a tick, so selection never relies on colour.
 */
@Composable
fun KtChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    /** Shows a tick when selected (multi-select facets). */
    showCheck: Boolean = false,
    discipline: Discipline? = null,
    leadingIcon: ImageVector? = null,
    /** A trailing close mark: the chip removes something. */
    removable: Boolean = false,
    description: String? = null,
    role: Role = Role.Checkbox,
) {
    val c = Kt.colors
    // A selected discipline chip keeps its discipline: container fill, marker in the line colour, a tick.
    val dc = discipline?.let { c.of(it) }
    val selBg = dc?.container ?: c.ink
    val bg by animateColorAsState(if (selected) selBg else c.surface, Kt.calmSpec(), label = "chip")
    val fg = if (selected) dc?.onContainer ?: c.bg else c.ink
    val tick = selected && (showCheck || discipline != null)
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp)
            .focusRing(KtShape.control)
            .clip(KtShape.control)
            .background(bg)
            .then(
                when {
                    selected && dc != null -> Modifier.border(1.5.dp, dc.line, KtShape.control)
                    selected -> Modifier
                    else -> Modifier.border(1.dp, c.outline, KtShape.control)
                },
            )
            .then(
                if (removable) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier.selectable(selected, role = role, onClick = onClick),
            )
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(start = if (discipline != null || leadingIcon != null || tick) 10.dp else 14.dp, end = if (removable) 8.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (tick) {
            Icon(Icons.Filled.Check, null, tint = fg, modifier = Modifier.size(18.dp))
        }
        if (discipline != null) {
            DisciplineMarker(discipline, color = c.of(discipline).line)
        }
        if (leadingIcon != null) Icon(leadingIcon, null, tint = fg, modifier = Modifier.size(18.dp))
        Text(text, style = Kt.type.label, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (removable) Icon(Icons.Filled.Close, null, tint = fg, modifier = Modifier.size(18.dp))
    }
}

/** Lets chips in a [ChipRow] report where they sit, so the selected one can be scrolled into view. */
interface ChipRowScope {
    /** Put on each chip; [key] matches [ChipRow]'s `selected`. */
    fun Modifier.chipKey(key: Any): Modifier
}

/**
 * A horizontally scrolling row of chips with the screen margin at the start (and [endPadding] at the
 * end). When [selected] names a chip (by [ChipRowScope.chipKey]), it is scrolled fully into view on
 * entry and whenever the selection changes (M1 C, B9.4): a chosen filter is never hidden under the
 * fade. With [fade], 24dp fades show that the row continues past either edge.
 */
@Composable
fun ChipRow(
    modifier: Modifier = Modifier,
    endPadding: androidx.compose.ui.unit.Dp? = null,
    selected: Any? = null,
    startPadding: androidx.compose.ui.unit.Dp? = null,
    fade: Boolean = false,
    /** What the fades blend into: the page (bg) or a card (surface). */
    fadeColor: androidx.compose.ui.graphics.Color = Kt.colors.bg,
    content: @Composable ChipRowScope.() -> Unit,
) {
    val margin = screenMargin()
    val scroll = rememberScrollState()
    val bounds = remember { androidx.compose.runtime.mutableStateMapOf<Any, Pair<Float, Float>>() }
    var viewport by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = remember {
        object : ChipRowScope {
            override fun Modifier.chipKey(key: Any): Modifier = this.onGloballyPositioned { co ->
                val x = co.positionInRoot().x
                bounds[key] = x to x + co.size.width
            }
        }
    }
    val target = selected?.let { bounds[it] }
    LaunchedEffect(selected, target != null, viewport != null) {
        val b = selected?.let { bounds[it] } ?: return@LaunchedEffect
        val (vl, vr) = viewport ?: return@LaunchedEffect
        val edge = with(density) { ((startPadding ?: margin) + 8.dp).toPx() }
        val fadeW = with(density) { (if (fade) 32.dp else 8.dp).toPx() }
        val delta = when {
            b.first < vl + edge -> b.first - (vl + edge)
            b.second > vr - fadeW -> b.second - (vr - fadeW)
            else -> 0f
        }
        if (delta != 0f) scroll.animateScrollBy(delta)
    }
    val bg = fadeColor
    Box(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { co -> val x = co.positionInRoot().x; viewport = x to x + co.size.width },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(scroll)
                .padding(start = startPadding ?: margin, end = endPadding ?: margin),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { scope.content() }
        if (fade) {
            // 32dp fades the full height of the row (chips grow at large text), so a chip passing an edge
            // fades out instead of being cut (UI re-check minor 10).
            val atStart = scroll.value > 0
            val atEnd = scroll.value < scroll.maxValue
            Box(
                Modifier.matchParentSize().drawBehind {
                    val w = 32.dp.toPx().coerceAtMost(size.width / 2)
                    val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                    val clear = androidx.compose.ui.graphics.Color.Transparent
                    // "Start" and "end" follow the layout direction; scroll.value counts from the start.
                    fun edge(left: Boolean) {
                        val x0 = if (left) 0f else size.width - w
                        val colors = if (left) listOf(bg, clear) else listOf(clear, bg)
                        drawRect(
                            androidx.compose.ui.graphics.Brush.horizontalGradient(colors, startX = x0, endX = x0 + w),
                            topLeft = androidx.compose.ui.geometry.Offset(x0, 0f),
                            size = androidx.compose.ui.geometry.Size(w, size.height),
                        )
                    }
                    if (atStart) edge(left = !rtl)
                    if (atEnd) edge(left = rtl)
                },
            )
        }
    }
}

/** The pinned 56dp search field: sunk well, outline edge, search icon, clear button. */
@Composable
fun KtSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val c = Kt.colors
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = Kt.type.body.copy(color = c.ink),
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        // Results update as you type: the Search key closes the keyboard (and drops the cursor) so the whole list shows.
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus() }),
        modifier = modifier.fillMaxWidth().focusRing(KtShape.control),
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(KtShape.control)
                    .background(c.surfaceSunk)
                    .border(1.dp, c.outline, KtShape.control)
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Search, null, tint = c.inkMuted, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    // At large text the long hint would be cut ("Search moves, muscle…"): say just "Search".
                    val hint = if (largeText()) stringResource(R.string.search_short) else placeholder
                    if (value.isEmpty()) Text(hint, style = Kt.type.body, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (value.isNotEmpty()) {
                    KtIconButton(Icons.Filled.Close, stringResource(R.string.library_search_clear), { onValueChange("") })
                } else {
                    Spacer(Modifier.width(10.dp))
                }
            }
        },
    )
}

/** The alpha of a disabled control or row, all of it (title, subtitle, value and control). */
const val DISABLED_ALPHA = 0.38f

/**
 * A segmented control: one choice of a few, the chosen segment inverted to ink. 48dp. At large text all
 * labels step down together (one size for the whole control), never one label smaller than the others.
 */
@Composable
fun <T> KtSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** RadioButton for settings; Tab when the control switches content (detail tabs). */
    role: Role = Role.RadioButton,
    enabled: Boolean = true,
    /** Segments shown greyed and not selectable (for example 3D when it can't start on this phone). */
    disabledOptions: Set<T> = emptySet(),
) {
    val c = Kt.colors
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val n = options.size.coerceAtLeast(1)
        // Each segment's text width: the row less its 3dp padding and gaps, less each segment's 6dp sides.
        val segment = with(density) { ((maxWidth - 6.dp - 3.dp * (n - 1)) / n - 12.dp).roundToPx() }
        val base = Kt.type.label
        val shared = androidx.compose.runtime.remember(options.map { it.second }, base, segment) {
            fitAll(options.map { it.second }, base, segment) { word, st -> measurer.measure(word, st, softWrap = false, maxLines = 1).size.width }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .clip(KtShape.control)
                .border(1.dp, c.outline, KtShape.control)
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEach { (value, label) ->
                val on = value == selected
                val off = value in disabledOptions
                val bg by animateColorAsState(if (on) c.ink else Color.Transparent, Kt.calmSpec(), label = "segment")
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .alpha(if (off && enabled) DISABLED_ALPHA else 1f)
                        .focusRing(RoundedCornerShape(9.dp))
                        .clip(RoundedCornerShape(9.dp))
                        .background(bg)
                        .selectable(on, enabled = enabled && !off, role = role) { onSelect(value) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    FitLabel(label, shared, if (on) c.bg else c.inkMuted)
                }
            }
        }
    }
}

/** One style for every label: [style] stepped down (to 70% at most) until each label's longest word fits [maxPx]. */
internal fun fitAll(labels: List<String>, style: TextStyle, maxPx: Int, width: (String, TextStyle) -> Int): TextStyle {
    val words = labels.map { l -> l.split(' ', '\u00A0').maxByOrNull { it.length } ?: l }
    var st = style
    var k = 1f
    while (k > 0.7f && words.any { width(it, st) > maxPx }) {
        k -= 0.05f
        st = style.copy(fontSize = style.fontSize * k, lineHeight = style.lineHeight * k)
    }
    return st
}

/**
 * A short label that stays whole: words never break inside. If its longest word is wider than the
 * space at large text, the type steps down (to 70% at most) until it fits; then words wrap normally.
 */
@Composable
fun FitLabel(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val max = constraints.maxWidth
        val fitted = androidx.compose.runtime.remember(text, style, max) {
            val longest = text.split(' ', '\u00A0').maxByOrNull { it.length } ?: text
            var st = style
            var k = 1f
            while (k > 0.7f && measurer.measure(longest, st, softWrap = false, maxLines = 1).size.width > max) {
                k -= 0.05f
                st = style.copy(fontSize = style.fontSize * k, lineHeight = style.lineHeight * k)
            }
            st
        }
        Text(text, style = fitted, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/**
 * Tabs as a drafting rule: labels on a hairline baseline; the chosen one is ink, heavier, and
 * marked by a 3dp ink bar on the baseline.
 *
 * Every label is set at one shared size, measured in the heavier (selected) weight, so a label never changes size
 * when it is chosen and no two labels differ. If every label fits on one line the size only steps down as far as
 * needed for that (to 0.75×); otherwise labels may wrap, between words only, and the size steps down until the
 * longest word fits (to 0.6×). Labels sit on a common top line, so a two-line label doesn't push its first line
 * below the others.
 */
@Composable
fun <T> KtTabs(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Kt.colors
    val selectedStyle = Kt.type.label
    val plainStyle = Kt.type.label.copy(fontWeight = Kt.type.body.fontWeight)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val n = options.size.coerceAtLeast(1)
        // Each tab's text room: its share of the row less 6dp padding on each side, with a small margin.
        val room = ((constraints.maxWidth / n) - with(density) { 12.dp.toPx() }) * 0.92f
        val labels = options.map { it.second }
        val fit = androidx.compose.runtime.remember(labels, room, selectedStyle) {
            fun width(t: String) = measurer.measure(t, selectedStyle, softWrap = false, maxLines = 1).size.width.toFloat()
            val whole = labels.maxOf { width(it) }
            if (whole <= room) {
                1f to 1
            } else if (room / whole >= 0.75f) {
                (room / whole) to 1
            } else {
                val word = labels.maxOf { l -> l.split(' ', '\u00A0').maxOf { width(it) } }
                (if (word > room && word > 0f) (room / word).coerceAtLeast(0.6f) else 1f) to 2
            }
        }
        val (factor, lines) = fit
        fun scaled(base: TextStyle): TextStyle = if (factor < 1f && base.fontSize.isSp) base.copy(
            fontSize = base.fontSize * factor,
            lineHeight = if (base.lineHeight.isSp) base.lineHeight * factor else base.lineHeight,
        ) else base
        Row(
            Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .selectableGroup()
                .drawBehind {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(c.hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                },
        ) {
            options.forEach { (value, label) ->
                val on = value == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 48.dp)
                        .focusRing(KtShape.plate)
                        .selectable(on, role = Role.Tab) { onSelect(value) }
                        .drawBehind {
                            if (on) {
                                val h = 3.dp.toPx()
                                drawLine(c.ink, Offset(0f, size.height - h / 2), Offset(size.width, size.height - h / 2), strokeWidth = h)
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 12.dp),
                    contentAlignment = if (lines == 1) Alignment.Center else Alignment.TopCenter,
                ) {
                    Text(
                        label,
                        style = scaled(if (on) selectedStyle else plainStyle).copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                        color = if (on) c.ink else c.inkMuted,
                        maxLines = lines,
                        softWrap = lines > 1,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Visual switch: thumb position and a tick show the state, not just colour. Toggle it from the row. */
@Composable
fun KtSwitch(checked: Boolean, enabled: Boolean = true) {
    val c = Kt.colors
    val offset by animateDpAsState(if (checked) 20.dp else 0.dp, Kt.calmSpec(), label = "switch")
    val track = when {
        !enabled -> c.hairline
        checked -> c.ink
        else -> Color.Transparent
    }
    Box(
        Modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(CircleShape)
            .background(track)
            .then(if (!checked) Modifier.border(1.5.dp, if (enabled) c.outline else c.hairline, CircleShape) else Modifier)
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset(x = offset)
                .size(24.dp)
                .clip(CircleShape)
                .background(if (checked) c.bg else if (enabled) c.outline else c.hairline),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(Icons.Filled.Check, null, tint = c.ink, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * A 56dp list row: title, optional subtitle, optional leading and trailing content. With [onClick]
 * it is a button; with [checked] it is a switch row toggled anywhere on the row.
 */
@Composable
fun KtRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    enabled: Boolean = true,
    value: String? = null,
    chevron: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** Side padding; the screen margin by default, 0 inside a sheet that already has it. */
    horizontalPadding: androidx.compose.ui.unit.Dp? = null,
) {
    val c = Kt.colors
    val margin = horizontalPadding ?: screenMargin()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                when {
                    checked != null && onCheckedChange != null ->
                        Modifier.focusRing(KtShape.plate).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                    onClick != null -> Modifier.focusRing(KtShape.plate).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                    else -> Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .padding(horizontal = margin, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Disabled: the whole row (title, subtitle, value and control) at one alpha, never half of it.
        val dim = if (enabled) Modifier else Modifier.alpha(DISABLED_ALPHA)
        leading?.invoke()
        Column(Modifier.weight(1f).then(dim), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Kt.type.titleS, color = c.ink)
            if (subtitle != null) Text(subtitle, style = Kt.type.bodyS, color = c.inkMuted)
        }
        if (value != null) Text(value, dim, style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.End, maxLines = 2)
        trailing?.invoke()
        if (checked != null) KtSwitch(checked, enabled)
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, dim, tint = c.inkMuted)
    }
}

/** A block of rows on a surface, 20dp corners, hairlines between them. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(KtShape.card)
            .background(Kt.colors.surface),
    ) { content() }
}

/** The hairline between rows of a [RowGroup], inset to the text. */
@Composable
fun RowDivider() {
    Hairline(Modifier.padding(start = screenMargin()))
}

/** A day-of-week toggle: 48dp circle, ink-filled with a tick when on. */
@Composable
fun DayToggle(letter: String, fullName: String, on: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val onLabel = stringResource(R.string.common_on)
    val offLabel = stringResource(R.string.common_off)
    Column(
        modifier
            .focusRing(CircleShape)
            .toggleable(on, role = Role.Checkbox, onValueChange = onToggle)
            .semantics(mergeDescendants = true) {
                contentDescription = fullName
                stateDescription = if (on) onLabel else offLabel
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (on) c.ink else Color.Transparent)
                .then(if (on) Modifier else Modifier.border(1.5.dp, c.outline, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            Text(letter, style = Kt.type.label, color = if (on) c.bg else c.ink, textAlign = TextAlign.Center, maxLines = 1)
        }
        Box(Modifier.height(10.dp).padding(top = 4.dp), contentAlignment = Alignment.Center) {
            if (on) Box(Modifier.size(width = 2.dp, height = 6.dp).background(c.ink))
        }
    }
}

/** A tiny ruler of ticks, one per step, the current ones heavier. Used for first-run steps. */
@Composable
fun StepTicks(current: Int, total: Int, modifier: Modifier = Modifier) {
    val c = Kt.colors
    androidx.compose.foundation.Canvas(modifier.size(width = (total * 16).dp, height = 16.dp)) {
        val rtl = layoutDirection == LayoutDirection.Rtl
        for (i in 0 until total) {
            val x0 = i * 16.dp.toPx() + 4.dp.toPx()
            val x = if (rtl) size.width - x0 else x0
            val done = i <= current
            val h = if (i == current) size.height else size.height * 0.55f
            drawLine(
                if (done) c.ink else c.outline,
                Offset(x, size.height),
                Offset(x, size.height - h),
                strokeWidth = if (i == current) 3.dp.toPx() else 1.5.dp.toPx(),
                cap = StrokeCap.Butt,
            )
        }
    }
}
