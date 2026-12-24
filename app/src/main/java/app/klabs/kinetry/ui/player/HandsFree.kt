package app.klabs.kinetry.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.data.HANDS_FREE_FLOOR
import app.klabs.kinetry.data.HANDS_FREE_POCKET
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.delay

/** Text on the hands-free screen: dim grey on black, readable at arm's length, never bright. */
private val HfInk = Color(0xFF8A8A8A)
private val HfInkBright = Color(0xFFBDBDBD)

/** The test tags of the hands-free screen (Robolectric tests). */
object HandsFreeTags {
    const val SCREEN = "hands_free_screen"
    const val EXIT = "hands_free_exit"
    const val UNLOCK = "hands_free_unlock"
}

/**
 * The hands-free screen (guided-mode critique R6, R16): a black screen over the player at the lowest
 * brightness, kept on, for a workout the user doesn't watch. Two modes, picked on first use and remembered:
 * - Floor: a double tap anywhere is Done (the main "done" signal: it needs no earphones), a 1 s hold pauses
 *   or resumes; Exit sits at the top.
 * - Pocket: every touch is ignored; a two-finger swipe up across most of the screen unlocks.
 * Static text moves a few dp each minute (OLED burn-in). With TalkBack, the screen is one node with Done and
 * Pause as actions (Floor) or one Unlock node (Pocket). Brightness is a window attribute: it is the phone's
 * own again when the screen closes, also after process death. Never shown over the camera coach.
 */
@Composable
fun HandsFreeScreen(
    state: PlayerState,
    now: () -> Long,
    mode: String?,
    actions: PlayerActions,
    onPickMode: (String) -> Unit,
    onExit: () -> Unit,
    /** The spoken line now (design rule 11: what is heard is shown). */
    caption: String? = null,
    /** Tests and screenshots: no brightness change, no shifting. */
    still: Boolean = false,
    /** A move's name as shown. */
    nameOf: (String) -> String = { "" },
    /** Settings → Earphone buttons is on: in a pocket a rep set can be logged from the earphones. */
    earphones: Boolean = false,
) {
    if (mode == null) {
        BackHandler { onExit() }
        ModePicker(onPickMode, onExit, earphones)
        return
    }
    val pocket = mode == HANDS_FREE_POCKET
    // Back never ends the workout from here (code review F3): on the floor it closes this screen; in a pocket
    // it is swallowed (an edge swipe from fabric, a key press), like every other touch.
    BackHandler { if (!pocket) onExit() }
    if (!still) LowBrightness()
    var t by remember { mutableLongStateOf(now()) }
    LaunchedEffect(Unit) {
        while (true) {
            t = now()
            delay(250)
        }
    }
    // A few dp every 60 s, in a small loop, so no pixel lights the same text for long.
    var shift by remember { mutableIntStateOf(0) }
    if (!still) LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            shift = (shift + 1) % SHIFTS.size
        }
    }
    val openedAt = remember { now() }
    val done by rememberUpdatedState(actions::done)
    val toggle by rememberUpdatedState(actions::toggleGuide)
    val exit by rememberUpdatedState(onExit)
    val doneLabel = stringResource(R.string.hf_a11y_done)
    val pauseLabel = stringResource(R.string.hf_a11y_pause)
    val unlockLabel = stringResource(R.string.hf_unlock)
    val status = status(state, t, pocket, nameOf, earphones)
    val gestures = if (pocket) {
        Modifier
            .pointerInput(Unit) {
                // Pocket: all touches are swallowed; two fingers swiped up over half the screen unlock.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    val start = HashMap<PointerId, Float>()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val down = ev.changes.filter { it.pressed }
                        ev.changes.forEach { it.consume() }
                        if (down.isEmpty()) break
                        down.forEach { start.getOrPut(it.id) { it.position.y } }
                        if (down.size >= 2 && down.all { (start[it.id] ?: it.position.y) - it.position.y > size.height * 0.5f }) {
                            exit()
                            break
                        }
                    }
                }
            }
            .semantics {
                contentDescription = unlockLabel
                onClick(unlockLabel) { exit(); true }
                customActions = listOf(CustomAccessibilityAction(unlockLabel) { exit(); true })
            }
    } else {
        Modifier
            .pointerInput(Unit) { floorGestures(onDone = { done() }, onToggle = { toggle() }) }
            .semantics {
                contentDescription = status.joinToString(". ")
                // TalkBack's double tap is Done, as a sighted double tap is (code review F12, UI critique U9).
                onClick(doneLabel) { done(); true }
                customActions = listOf(
                    CustomAccessibilityAction(doneLabel) { done(); true },
                    CustomAccessibilityAction(pauseLabel) { toggle(); true },
                )
            }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag(if (pocket) HandsFreeTags.UNLOCK else HandsFreeTags.SCREEN)
            .then(gestures),
    ) {
        val off = SHIFTS[if (still) 0 else shift]
        Column(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = screenMargin())
                .offset(x = off.first.dp, y = off.second.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((i, line) in status.withIndex()) {
                Text(
                    line, textAlign = TextAlign.Center,
                    style = if (i == 1) Kt.type.numeralM else Kt.type.titleS,
                    color = if (i == 1) HfInkBright else HfInk,
                )
            }
            if (caption != null) {
                Spacer(Modifier.height(8.dp))
                Text(caption, textAlign = TextAlign.Center, style = Kt.type.body, color = HfInkBright)
            }
        }
        if (!pocket) {
            Text(
                stringResource(R.string.hf_exit),
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = off.first.dp, y = off.second.dp)
                    .statusBarsPadding()
                    .padding(8.dp)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { onExit() }
                    .testTag(HandsFreeTags.EXIT)
                    .padding(horizontal = 16.dp)
                    .wrapContentHeight(Alignment.CenterVertically),
                style = Kt.type.label, color = HfInk,
            )
        }
        // The how-to line: always in a pocket (how to unlock); on the floor for the first 10 s, then only on a
        // rep set, so it doesn't repeat or contradict the line above it (UI critique U11). It moves too (U10).
        val e = state.current
        val hint = pocket || still || t - openedAt < HINT_MS || (state.phase == Phase.Ready && e?.kind == WorkKind.STRENGTH)
        if (hint) Text(
            stringResource(if (pocket) R.string.hf_locked else R.string.hf_floor_sub),
            Modifier.align(Alignment.BottomCenter).offset(x = off.first.dp, y = off.second.dp).navigationBarsPadding().padding(24.dp),
            textAlign = TextAlign.Center, style = Kt.type.bodyS, color = HfInk,
        )
    }
}

/** What the hands-free screen says now: the move, the figure that matters, and what to do. */
@Composable
private fun status(state: PlayerState, now: Long, pocket: Boolean, nameOf: (String) -> String, earphones: Boolean): List<String> {
    val e = state.current ?: return listOf(stringResource(R.string.player_finish))
    val name = nameOf(e.exerciseId).takeIf { it.isNotBlank() }
    val held = state.guide?.held == true
    // What a double tap or a hold does now: Done only where it does something (a rep set, a hold waiting to start).
    val third = when {
        held -> stringResource(if (pocket) R.string.hf_paused_pocket else R.string.hf_paused)
        // In a pocket with no earphone buttons a rep set can't be logged hands-free: say how (UI critique U3).
        pocket && !earphones && state.phase == Phase.Ready && e.kind == WorkKind.STRENGTH -> stringResource(R.string.hf_pocket_reps)
        pocket -> null
        state.phase == Phase.Ready && e.kind == WorkKind.STRENGTH -> stringResource(R.string.hf_double_tap)
        state.phase == Phase.Ready && state.readyAt == null -> stringResource(R.string.hf_double_tap_start)
        else -> stringResource(R.string.hf_hold_pause)
    }
    val figure = when (val p = state.phase) {
        is Phase.Timing -> clock((Player.timerTarget(state) - Player.timerElapsed(state, now)).coerceAtLeast(0))
        is Phase.Resting -> stringResource(R.string.hf_rest, clock(Player.restRemaining(state, now)))
        Phase.Ready -> {
            val at = state.readyAt
            when {
                at != null && e.kind != WorkKind.STRENGTH -> stringResource(R.string.guide_starts_in, ((at - now + 999) / 1000).coerceAtLeast(0).toInt())
                e.kind == WorkKind.STRENGTH -> stringResource(R.string.hf_set_of, state.doneCount(e.key) + 1, e.sets)
                else -> stringResource(R.string.guide_ask_hint)
            }
        }
        Phase.Done -> stringResource(R.string.player_finish)
    }
    return listOfNotNull(name, figure, third)
}

@Composable
private fun ModePicker(onPick: (String) -> Unit, onCancel: () -> Unit, earphones: Boolean) {
    val c = Kt.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = screenMargin(), vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetTitle(stringResource(R.string.hf_pick_title), stringResource(R.string.hf_pick_sub))
        PickOption(stringResource(R.string.hands_free_floor), stringResource(R.string.hf_floor_sub)) { onPick(HANDS_FREE_FLOOR) }
        val pocketSub = stringResource(R.string.hf_pocket_sub) + if (earphones) "" else " " + stringResource(R.string.hf_pocket_reps)
        PickOption(stringResource(R.string.hands_free_pocket), pocketSub) { onPick(HANDS_FREE_POCKET) }
        KtButton(stringResource(R.string.guide_chip_no), onCancel, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    }
}

@Composable
private fun PickOption(title: String, body: String, onClick: () -> Unit) {
    val c = Kt.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(app.klabs.kinetry.ui.theme.KtShape.control)
            .background(c.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = Kt.type.titleS, color = c.ink)
        Text(body, style = Kt.type.bodyS, color = c.inkMuted)
    }
}

/** The window at its lowest brightness while shown; the phone's own level again after (a window attribute only). */
@Composable
private fun LowBrightness() {
    val activity = LocalContext.current.activity() ?: return
    DisposableEffect(activity) {
        val w = activity.window
        val before = w.attributes.screenBrightness
        w.attributes = w.attributes.apply { screenBrightness = 0.01f }
        onDispose {
            w.attributes = w.attributes.apply {
                screenBrightness = if (before >= 0f) before else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * The floor's one gesture detector (code review F11, UI critique U13): a double tap is Done; a touch held
 * 1 s without moving past the touch slop pauses or resumes. A sliding palm is neither, and taps right after a
 * long press are ignored for the double-tap timeout, so resuming and then tapping never logs a set.
 */
internal suspend fun androidx.compose.ui.input.pointer.PointerInputScope.floorGestures(onDone: () -> Unit, onToggle: () -> Unit) {
    val slop = viewConfiguration.touchSlop
    val doubleTapMs = viewConfiguration.doubleTapTimeoutMillis
    var lastTapUp = -1L
    var quietUntil = -1L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var moved = false
        var lastTime = down.uptimeMillis
        var lost = false
        val up: androidx.compose.ui.input.pointer.PointerInputChange? = withTimeoutOrNull(LONG_PRESS_MS) {
            var result: androidx.compose.ui.input.pointer.PointerInputChange? = null
            while (result == null && !lost) {
                val ev = awaitPointerEvent()
                if (ev.changes.count { it.pressed } > 1) moved = true
                val ch = ev.changes.firstOrNull { it.id == down.id }
                if (ch == null) {
                    lost = true
                } else {
                    lastTime = ch.uptimeMillis
                    if ((ch.position - down.position).getDistance() > slop) moved = true
                    if (!ch.pressed) result = ch
                }
            }
            result
        }
        if (lost) {
            lastTapUp = -1L
            return@awaitEachGesture
        }
        if (up == null) {
            // Held past 1 s: a pause only when it stayed still.
            if (!moved) {
                onToggle()
                lastTapUp = -1L
            }
            while (currentEvent.changes.any { it.pressed }) {
                val ev = awaitPointerEvent()
                lastTime = ev.changes.maxOf { it.uptimeMillis }
            }
            if (!moved) quietUntil = lastTime + doubleTapMs
            return@awaitEachGesture
        }
        if (moved || up.uptimeMillis < quietUntil) {
            lastTapUp = -1L
            return@awaitEachGesture
        }
        if (lastTapUp >= 0 && down.uptimeMillis - lastTapUp <= doubleTapMs) {
            onDone()
            lastTapUp = -1L
        } else {
            lastTapUp = up.uptimeMillis
        }
    }
}

private const val LONG_PRESS_MS = 1_000L
private const val HINT_MS = 10_000L
private val SHIFTS = listOf(0 to 0, 4 to 3, -3 to 5, 5 to -4, -4 to -3, 2 to 6)
