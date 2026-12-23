package app.klabs.kinetry.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.semantics.disabled
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.designsystem.R
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.forScript
import app.klabs.kinetry.ui.theme.KtMotion
import app.klabs.kinetry.ui.theme.KtShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A round stepper button (B8, B9.1). A tap steps once, on release, so a thumb that starts a scroll on
 * it changes nothing. Held still for 400 ms it repeats every 90 ms (45 ms after ten steps) until the
 * finger lifts, moves past touch slop, or the button turns disabled. The repeat runs inside the gesture
 * scope and is cancelled in `finally`, so it can never outlive the press. TalkBack sees a plain button.
 */
@Composable
fun RepeatButton(
    icon: ImageVector,
    description: String,
    onStep: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    enabled: Boolean = true,
) {
    val c = Kt.colors
    val step by rememberUpdatedState(onStep)
    val isEnabled by rememberUpdatedState(enabled)
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .focusRing(CircleShape)
            .clip(CircleShape)
            .background(if (pressed && enabled) c.surfaceSunk else c.surface)
            .border(1.5.dp, if (enabled) c.outline else c.hairline, CircleShape)
            .focusable(enabled)
            .onKeyEvent { e ->
                val press = e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.DirectionCenter || e.key == Key.Spacebar)
                if (press && isEnabled) step()
                press
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                if (!enabled) disabled()
                onClick { if (isEnabled) step(); isEnabled }
            }
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!isEnabled) return@awaitEachGesture
                        pressed = true
                        var repeating = false
                        val job = launch {
                            delay(400)
                            repeating = true
                            var n = 0
                            while (isActive && isEnabled) {
                                step()
                                n++
                                delay(if (n > 10) 45 else 90)
                            }
                        }
                        try {
                            var tap = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.changedToUp()) {
                                    tap = !repeating && !ch.isConsumed
                                    ch.consume()
                                    break
                                }
                                if (ch.isConsumed) break
                                if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            }
                            if (tap && isEnabled) step()
                        } finally {
                            job.cancel()
                            pressed = false
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) c.ink else c.outline, modifier = Modifier.size(24.dp))
    }
}

/**
 * The pill stepper (B8): 56dp − and + that repeat when held, the value between them. Each change is
 * announced politely to TalkBack ("8 reps"), which is what makes held repeats audible.
 */
@Composable
fun PillStepper(
    value: Int,
    onChange: (Int) -> Unit,
    range: IntRange,
    spoken: String,
    name: String,
    modifier: Modifier = Modifier,
    step: Int = 1,
    shown: String = value.toString(),
    caption: String? = null,
) {
    val c = Kt.colors
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(KtShape.pill)
            .background(c.surfaceSunk)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RepeatButton(
            KtIcons.Minus, stringResource(R.string.player_less, name),
            { change((current - step).coerceIn(range.first, range.last)) },
            enabled = value > range.first,
        )
        Column(
            Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    stateDescription = spoken
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (caption != null) AnnotationText(caption)
            Text(shown, style = Kt.type.numeralM, color = c.ink, textAlign = TextAlign.Center, maxLines = 1)
        }
        RepeatButton(
            KtIcons.Plus, stringResource(R.string.player_more, name),
            { change((current + step).coerceIn(range.first, range.last)) },
            enabled = value < range.last,
        )
    }
}

/** Nice values (in the user's unit) for labelled ticks, smallest first. */
private val niceMajors = listOf(5.0, 10.0, 20.0, 25.0, 50.0, 100.0)

/**
 * A weight ruler that scrolls under a fixed centre mark (B4): minor ticks every [increment], major
 * labelled ticks on round numbers, the chosen value a 3×28dp ink tick in the middle (as TickRuler; B2). Drag to move by
 * whole increments; − and + step once. Values are in the user's unit.
 */
@Composable
fun WeightRuler(
    value: Double,
    increment: Double,
    onChange: (Double) -> Unit,
    readout: String,
    description: String,
    modifier: Modifier = Modifier,
    max: Double = 500.0,
    stepLabel: String,
    /** A labelled tick every this many units (the body weight ruler: every 1 kg); null picks a round one. */
    majorEvery: Double? = null,
) {
    val c = Kt.colors
    val inc = if (increment > 0) increment else 2.5
    val maxIndex = floor(max / inc).toInt()
    val index = (value / inc).roundToInt().coerceIn(0, maxIndex)
    val currentIndex by rememberUpdatedState(index)
    val change by rememberUpdatedState(onChange)
    var drag by remember { mutableFloatStateOf(0f) }
    val spacing = 12.dp
    val major = majorEvery?.let { (it / inc).roundToInt().coerceAtLeast(1) } ?: niceMajors.firstOrNull { m -> abs(m / inc - (m / inc).roundToInt()) < 1e-6 && (m / inc).roundToInt() >= 4 }
        ?.let { (it / inc).roundToInt() } ?: 4
    val measurer = rememberTextMeasurer()
    val labelStyle = Kt.type.annotation.copy(color = c.inkMuted)
    fun set(i: Int) = change(i.coerceIn(0, maxIndex) * inc)
    val rtlNow = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    val rtl by rememberUpdatedState(rtlNow)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RepeatButton(KtIcons.Minus, stringResource(R.string.player_less, stepLabel), { set(currentIndex - 1) }, enabled = index > 0)
        Canvas(
            Modifier
                .weight(1f)
                .height(64.dp)
                .padding(horizontal = 6.dp)
                .semantics {
                    contentDescription = description
                    stateDescription = readout
                    liveRegion = LiveRegionMode.Polite
                    progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..maxIndex.toFloat())
                    setProgress { t -> set(t.roundToInt()); true }
                }
                .pointerInput(inc, maxIndex) {
                    val px = spacing.toPx()
                    detectHorizontalDragGestures(
                        onDragEnd = { drag = 0f },
                        onDragCancel = { drag = 0f },
                    ) { ch, dx ->
                        ch.consume()
                        drag += if (rtl) dx else -dx
                        val steps = (drag / px).toInt()
                        if (steps != 0) {
                            drag -= steps * px
                            set(currentIndex + steps)
                        }
                    }
                },
        ) {
            val px = spacing.toPx()
            val mid = size.width / 2
            val base = 34.dp.toPx()
            val rtl = layoutDirection == LayoutDirection.Rtl
            val dir = if (rtl) -1f else 1f
            drawLine(c.hairline, Offset(0f, base), Offset(size.width, base), strokeWidth = 1.dp.toPx())
            val visible = (size.width / 2 / px).toInt() + 2
            for (k in -visible..visible) {
                val i = index + k
                if (i < 0 || i > maxIndex || k == 0) continue
                val x = mid + dir * (k * px - drag)
                if (x < 0 || x > size.width) continue
                // Fade the ends so the ruler reads as continuing.
                val fade = (1f - abs(x - mid) / (size.width / 2)).coerceIn(0.15f, 1f)
                if (i % major == 0) {
                    drawLine(c.inkMuted.copy(alpha = fade), Offset(x, base), Offset(x, base - 16.dp.toPx()), strokeWidth = 1.5.dp.toPx())
                    val v = i * inc
                    val t = if (abs(v - v.roundToInt()) < 1e-6) v.roundToInt().toString() else v.toString()
                    val layout = measurer.measure(t, labelStyle.forScript(t).copy(color = c.inkMuted.copy(alpha = fade)))
                    drawText(layout, topLeft = Offset(x - layout.size.width / 2f, base + 6.dp.toPx()))
                } else {
                    drawLine(c.outline.copy(alpha = 0.6f * fade), Offset(x, base), Offset(x, base - 8.dp.toPx()), strokeWidth = 1.dp.toPx())
                }
            }
            // The chosen tick is ink, not accent: on the player the accent belongs to Log set (B2).
            drawLine(c.ink, Offset(mid, base + 4.dp.toPx()), Offset(mid, base - 28.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Butt)
        }
        RepeatButton(KtIcons.Plus, stringResource(R.string.player_more, stepLabel), { set(currentIndex + 1) }, enabled = index < maxIndex)
    }
}

/** A message with an optional action, shown at the bottom for a few seconds (undo after a delete). */
@Stable
class ToastState {
    var message by mutableStateOf<String?>(null)
        private set
    var action by mutableStateOf<String?>(null)
        private set
    private var onAction: (() -> Unit)? = null
    var serial by mutableStateOf(0)
        private set

    fun show(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        this.message = message
        this.action = action
        this.onAction = onAction
        serial++
    }

    fun act() {
        onAction?.invoke()
        dismiss()
    }

    fun dismiss() {
        message = null
        action = null
        onAction = null
    }
}

@Composable
fun rememberToast(): ToastState = remember { ToastState() }

/**
 * The toast: an ink slip with paper text and a text action, announced politely, gone after 5 s
 * (8 s with an action, long enough to reach Undo with TalkBack).
 */
@Composable
fun KtToastHost(state: ToastState, modifier: Modifier = Modifier) {
    val reduce = Kt.reduceMotion
    LaunchedEffect(state.serial) {
        if (state.message != null) {
            delay(if (state.action != null) 8_000 else 5_000)
            state.dismiss()
        }
    }
    AnimatedVisibility(
        state.message != null,
        modifier,
        enter = if (reduce) fadeIn(tween(120)) else slideInVertically(tween(220, easing = KtMotion.emphasizedDecelerate)) { it / 2 } + fadeIn(),
        exit = if (reduce) fadeOut(tween(120)) else slideOutVertically(tween(160, easing = KtMotion.emphasizedAccelerate)) { it / 2 } + fadeOut(),
    ) {
        ToastSlip(state.message.orEmpty(), state.action, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), onAction = { state.act() })
    }
}

/**
 * The toast's ink slip on its own: paper text, an optional leading icon (an error carries the Info icon
 * with its words, B2) and a text action. For a message that has to stay in view inside a sheet.
 */
@Composable
fun ToastSlip(
    text: String,
    action: String? = null,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onAction: () -> Unit = {},
) {
    val c = Kt.colors
    val stacked = largeText() && action != null
    val words: @Composable (Modifier) -> Unit = { m ->
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                androidx.compose.material3.Icon(icon, null, tint = c.bg, modifier = Modifier.padding(end = 12.dp).size(20.dp))
            }
            Text(
                text, style = Kt.type.bodyS, color = c.bg,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    val act: @Composable (Modifier) -> Unit = { m ->
        if (action != null) {
            Box(
                m
                    .heightIn(min = 48.dp)
                    .clip(KtShape.control)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(action, style = Kt.type.label, color = c.bg)
            }
        }
    }
    val slip = modifier
        .widthIn(max = 560.dp)
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .clip(KtShape.control)
        .background(c.ink)
        .padding(start = 16.dp, end = 4.dp)
    if (stacked) {
        // At large text the action gets its own line under the words, so the slip stays short (minor 21).
        Column(slip) {
            words(Modifier.fillMaxWidth().padding(end = 12.dp))
            act(Modifier.align(Alignment.End))
        }
    } else {
        Row(slip, verticalAlignment = Alignment.CenterVertically) {
            words(Modifier.weight(1f))
            act(Modifier)
        }
    }
}
