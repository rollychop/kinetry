@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.theme.KtSpace
import java.util.Locale

/*
 * Kinetry's component kit. Screens are built from these, not from Material components (no Scaffold,
 * TopAppBar, Card, Button, FilterChip…): Material only provides ripples, icons and the sheet underneath.
 */

/** The visible focus indicator (B9.10): a 2dp ink outline 2dp outside the element. Put it before clip/clickable. */
fun Modifier.focusRing(shape: Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val ink = Kt.colors.ink
    this
        .onFocusChanged { focused = it.isFocused }
        .drawWithContent {
            drawContent()
            if (focused) {
                val o = 3.dp.toPx()
                val outline = shape.createOutline(Size(size.width + 2 * o, size.height + 2 * o), layoutDirection, this)
                translate(-o, -o) { drawOutline(outline, ink, style = Stroke(2.dp.toPx())) }
            }
        }
}

/** Screen side margin for this window: 20dp compact, 24dp medium. */
@Composable
fun screenMargin(): Dp = KtSpace.screenMargin(LocalConfiguration.current.screenWidthDp.dp)

/** True when text is large enough that grids should become lists (B9.3). */
@Composable
fun largeText(): Boolean = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f

/** Scripts that must not be letter-spaced (Devanagari and other Indic, Arabic, Thai, CJK, Hangul). */
private val untracked = Regex("[\\u0590-\\u0DFF\\u0E00-\\u0FFF\\u3040-\\u9FFF\\uAC00-\\uD7AF]")

/** The separator between annotation tokens; lines may break only here. */
const val ANNOTATION_SEP = " · "

/**
 * Glues a number to a short unit after it (`60\u00A0S`, `26\u00A0MIN`) and keeps `1 OF 4` whole, so a
 * token wider than its row (big text) wraps between words (`EXERCISE / 1 OF 4`), never inside a count.
 * A token that fits a row moves to a fresh line whole.
 */
fun glueToken(token: String): String =
    token.replace(Regex("(\\d) (?=\\S{1,3}(\\s|$))"), "$1\u00A0").replace(Regex("(\\d\u00A0\\S+) (\\d)"), "$1\u00A0$2")

/** The annotation style for [text]: no letter-spacing for scripts that tracking pulls apart. */
fun annotationStyleFor(text: String, style: TextStyle): TextStyle =
    (if (untracked.containsMatchIn(text)) style.copy(letterSpacing = 0.sp) else style).forScript(text)

/**
 * Monospaced annotation (`KNEE 92°`), upper-cased in the current locale. Text made of tokens joined
 * by [ANNOTATION_SEP] wraps only between tokens, so `REST 60 S` never splits into `REST / 60 S`.
 */
@Composable
fun AnnotationText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Kt.colors.inkMuted,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign? = null,
    style: TextStyle = Kt.type.annotation,
) {
    val locale = androidx.compose.ui.text.intl.Locale.current
    val upper = text.uppercase(Locale.forLanguageTag(locale.toLanguageTag()))
    // Devanagari (and other untracked scripts) set the whole run in the text face, spaces included:
    // the mono space is far wider than a Devanagari word gap (M1 minor 8). Digits stay tabular.
    val st = annotationStyleFor(upper, style).let {
        if (untracked.containsMatchIn(upper)) it.copy(fontFamily = Kt.type.label.fontFamily, fontFeatureSettings = "tnum") else it
    }
    val tokens = upper.split(ANNOTATION_SEP).filter { it.isNotEmpty() }
    if (tokens.size <= 1) {
        // A lone annotation (a header, a label) may wrap between words; only numbers stay with their units.
        Text(
            upper.replace(Regex("(\\d) "), "$1\u00A0"),
            modifier = modifier,
            style = st,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
        )
        return
    }
    MetaLine(
        tokens.size,
        // Read as one line, with ordinary spaces, whatever the visual tokens are.
        modifier.clearAndSetSemantics { this.text = androidx.compose.ui.text.AnnotatedString(upper) },
        centred = textAlign == TextAlign.Center,
        token = { i -> Text(glueToken(tokens[i]), style = st, color = color) },
        separator = { Text("\u00A0·\u00A0", style = st, color = color) },
    )
}

/**
 * The shared meta line (D2 UI R3): [count] tokens laid out in lines like a flow row, with a [separator] drawn
 * only between two tokens on the same line, never at a line's end or start. A token wider than the row wraps
 * inside itself rather than being clipped. Lines start at the start edge, or are centred when [centred].
 */
@Composable
fun MetaLine(
    count: Int,
    modifier: Modifier = Modifier,
    centred: Boolean = false,
    token: @Composable (Int) -> Unit,
    separator: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(
        content = {
            for (i in 0 until count) token(i)
            for (i in 1 until count) separator()
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val toks = measurables.take(count).map { it.measure(loose) }
        val seps = measurables.drop(count).map { it.measure(loose) }
        // Each line: the indices of its tokens. A token joins the line if it and the separator before it fit.
        val lines = mutableListOf<MutableList<Int>>()
        var x = 0
        for (i in 0 until count) {
            val w = toks[i].width
            val sep = if (i > 0) seps[i - 1].width else 0
            if (lines.isEmpty() || x + sep + w > maxW) {
                lines += mutableListOf(i)
                x = w
            } else {
                lines.last() += i
                x += sep + w
            }
        }
        fun lineWidth(l: List<Int>) = l.sumOf { toks[it].width } + l.drop(1).sumOf { seps[it - 1].width }
        fun lineHeight(l: List<Int>) = maxOf(l.maxOf { toks[it].height }, l.drop(1).maxOfOrNull { seps[it - 1].height } ?: 0)
        val widest = lines.maxOfOrNull { lineWidth(it) } ?: 0
        val width = widest.coerceIn(constraints.minWidth, maxOf(constraints.minWidth, minOf(maxW, widest)))
        val height = lines.sumOf { lineHeight(it) }.coerceAtLeast(constraints.minHeight)
        layout(width, height) {
            var y = 0
            for (l in lines) {
                var px = if (centred) (width - lineWidth(l)) / 2 else 0
                l.forEachIndexed { k, i ->
                    if (k > 0) {
                        seps[i - 1].placeRelative(px, y)
                        px += seps[i - 1].width
                    }
                    toks[i].placeRelative(px, y)
                    px += toks[i].width
                }
                y += lineHeight(l)
            }
        }
    }
}

/** A heading for screens: `headline` style, marked as a heading for TalkBack. */
@Composable
fun Headline(text: String, modifier: Modifier = Modifier, style: TextStyle = Kt.type.headline) {
    Text(text, style = style, color = Kt.colors.ink, modifier = modifier.semantics { heading() })
}

/**
 * A screen: paper background, status-bar and side insets, content at most 640dp wide and centred.
 * [navBarInset] adds the system navigation bar's height at the bottom when there is no [bottomBar]
 * (screens under the app's own bottom bar pass false, since the bar handles it).
 *
 * The screen ends on the keyboard while it is up ([imePadding], consumed for everything inside).
 *
 * [stickyBar] is a bar laid over the bottom of the content (it handles the navigation bar itself):
 * the content scrolls under it and fades into it, and must end with [stickyBarPadding] so its last
 * item can always scroll clear of the bar. [bottomBar] is the older form, stacked below the content.
 */
@Composable
fun KtScreen(
    modifier: Modifier = Modifier,
    topBar: (@Composable () -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    navBarInset: Boolean = true,
    stickyBar: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .fillMaxSize()
            .background(Kt.colors.bg)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            // The keyboard: the whole screen ends on it, and consumes it, so the navigation-bar padding of a
            // sticky bar or bottom bar drops to 0 and the bar sits on the keyboard (see Ime.kt).
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = KtSpace.maxContent).fillMaxSize()) {
            topBar?.invoke()
            if (stickyBar != null) {
                StickyBarLayout(stickyBar, Modifier.weight(1f).fillMaxWidth(), content)
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), content = content)
                if (bottomBar != null) bottomBar() else if (navBarInset) Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

/** A compact top bar: optional back arrow, optional annotation, trailing actions. */
@Composable
fun KtTopBar(
    onBack: (() -> Unit)? = null,
    annotation: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val margin = screenMargin()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = if (onBack != null) 8.dp else margin, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) KtIconButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.common_back), onBack)
        if (annotation != null) {
            AnnotationText(annotation, Modifier.weight(1f).padding(start = if (onBack != null) 4.dp else 0.dp), maxLines = 3)
        } else {
            Spacer(Modifier.weight(1f))
        }
        actions()
    }
}

/** A 48dp icon button with no fill (56dp for primary controls). */
@Composable
fun KtIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Kt.colors.ink,
    size: Dp = 48.dp,
    background: Color = Color.Transparent,
) {
    Box(
        modifier
            .size(size)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/**
 * Primary is the accent fill. Ink is a filled pill in `ink` with `bg` text (15.4:1 light, 16.0:1 dark,
 * the B2 ink/bg pair): a primary that must not compete with an accent nearby, such as Pause on a timer.
 */
enum class KtButtonStyle { Primary, Ink, Outlined, Ghost }

/**
 * A pill button. Primary is the accent fill (one per screen region), Outlined has an `outline`
 * border, Ghost is text only. [tall] makes it 56dp, for primary actions.
 */
@Composable
fun KtButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: KtButtonStyle = KtButtonStyle.Primary,
    icon: ImageVector? = null,
    tall: Boolean = false,
    enabled: Boolean = true,
) {
    val c = Kt.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val (bg, fg) = when (style) {
        KtButtonStyle.Primary -> c.accent to c.onAccent
        KtButtonStyle.Ink -> c.ink to c.bg
        KtButtonStyle.Outlined -> Color.Transparent to c.ink
        KtButtonStyle.Ghost -> Color.Transparent to c.ink
    }
    val pressedBg = when (style) {
        KtButtonStyle.Primary -> c.accent.copy(alpha = 0.86f)
        KtButtonStyle.Ink -> c.ink.copy(alpha = 0.86f)
        else -> c.surfaceSunk
    }
    val fill by animateColorAsState(if (pressed) pressedBg else bg, Kt.calmSpec(), label = "button")
    val disabled = !enabled
    Row(
        modifier
            .heightIn(min = if (tall) 56.dp else 48.dp)
            .focusRing(KtShape.pill)
            .clip(KtShape.pill)
            .background(if (disabled && (style == KtButtonStyle.Primary || style == KtButtonStyle.Ink)) c.surfaceSunk else fill)
            .then(
                if (style == KtButtonStyle.Outlined) {
                    Modifier.border(1.5.dp, if (disabled) c.hairline else c.outline, KtShape.pill)
                } else if (disabled && style != KtButtonStyle.Ghost) {
                    // A disabled filled button keeps a visible container in both themes.
                    Modifier.border(1.dp, c.hairline, KtShape.pill)
                } else Modifier,
            )
            .clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (style == KtButtonStyle.Ghost) 12.dp else 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (disabled) c.inkMuted else fg
        // At large text a label may wrap to two lines, which would leave the icon floating at the start
        // of the block (UI re-check minor 15): the words carry the meaning, so the icon goes.
        if (icon != null && !largeText()) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Kt.type.label, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/**
 * The signature plumb card: 20dp corners, tone-only elevation, and a 3dp vertical rule in [rule]
 * colour inset 12dp from the leading edge and 16dp from the top and bottom, so the corners never clip it.
 */
@Composable
fun PlumbCard(
    rule: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    background: Color = Kt.colors.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.focusRing(KtShape.card) else Modifier)
            .clip(KtShape.card)
            .background(background)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick) else Modifier)
            .drawBehind {
                val w = 3.dp.toPx()
                val inset = 12.dp.toPx() + w / 2
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - inset else inset
                val inV = 16.dp.toPx()
                drawLine(rule, Offset(x, inV), Offset(x, size.height - inV), strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            .padding(start = 31.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        content = content,
    )
}

/** A plain surface card (no rule), 20dp corners. */
@Composable
fun KtCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    background: Color = Kt.colors.surface,
    padding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.focusRing(KtShape.card) else Modifier)
            .clip(KtShape.card)
            .background(background)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(padding),
        content = content,
    )
}

/** A 1dp hairline. */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = Kt.colors.hairline) {
    Spacer(modifier.fillMaxWidth().height(1.dp).background(color))
}

/**
 * Section header: annotation text, then a hairline running to the edge, then an optional count.
 * The words get most of the row and the hairline takes what is left, level with the last line. A
 * word is never split: when the longest word doesn't fit beside the hairline (big text), the
 * hairline gives up its room, and a hairline shorter than 48dp is left out.
 */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    Layout(
        content = {
            AnnotationText(text, maxLines = 3, modifier = Modifier.padding(bottom = 8.dp))
            Hairline(Modifier.padding(bottom = 15.dp))
            if (trailing != null) AnnotationText(trailing, Modifier.padding(bottom = 8.dp))
        },
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .semantics(mergeDescendants = true) { heading() },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        val trail = measurables.getOrNull(2)?.measure(Constraints(maxWidth = width / 2))
        val trailRoom = trail?.let { it.width + gap } ?: 0
        val free = (width - trailRoom - gap).coerceAtLeast(0)
        val label = measurables[0]
        val longestWord = label.minIntrinsicWidth(Constraints.Infinity)
        val labelMax = maxOf(free * 4 / 5, minOf(longestWord, width - trailRoom)).coerceAtLeast(0)
        val labelP = label.measure(Constraints(maxWidth = labelMax))
        // A stub of hairline between words reads as a dash (big text): under 48dp it is left out.
        val hairWidth = (width - trailRoom - labelP.width - gap).let { if (it < 48.dp.roundToPx()) 0 else it }
        val hair = measurables[1].measure(Constraints.fixedWidth(hairWidth))
        val height = maxOf(labelP.height, hair.height, trail?.height ?: 0, constraints.minHeight)
        layout(width, height) {
            labelP.placeRelative(0, height - labelP.height)
            if (hairWidth > 0) hair.placeRelative(labelP.width + gap, height - hair.height)
            trail?.placeRelative(width - trail.width, height - trail.height)
        }
    }
}

/** A small label + value pair used in fact rows: mono caption over a body value. */
@Composable
fun Fact(caption: String, modifier: Modifier = Modifier, value: @Composable () -> Unit) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnnotationText(caption)
        value()
    }
}

/**
 * Lets a full-width row (a scrolling chip row) run past the screen margin [by] on both sides, so its
 * content scrolls to the screen edge; give the row the same padding inside its scroll.
 */
fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val wide = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    val w = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
    layout(w, placeable.height) { placeable.placeRelative(-extra / 2, 0) }
}
