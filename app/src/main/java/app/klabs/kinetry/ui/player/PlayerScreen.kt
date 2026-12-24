@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.ui.hasCoach
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.core.content.Exercise
import app.klabs.kinetry.core.log.DraftSet
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.core.log.PlayerEntry
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.log.WorkKind
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.glyphDescription
import app.klabs.kinetry.ui.glyph.rememberGlyph
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.DragHandle
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.ui.kit.ReorderList
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.LocalStickyBar
import app.klabs.kinetry.ui.kit.StickyBarGap
import app.klabs.kinetry.ui.kit.stickyBarPadding
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.WeightRuler
import app.klabs.kinetry.ui.kit.drawPatternRect
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.unitLabel
import app.klabs.kinetry.ui.weightNumber
import app.klabs.kinetry.ui.weightText

/** Everything the player needs that isn't its own state. */
class PlayerEnv(
    val content: ContentRepository,
    val settings: AppSettings,
    /** The player's live clock, read every frame by the breath guide; null in previews and screenshots. */
    val liveClock: (() -> Long)? = null,
    /** The previous session's sets of a move, for PREV. */
    val previous: (String) -> List<LogSet> = { emptyList() },
)

private fun PlayerEnv.exercise(e: PlayerEntry): Exercise? = content.exercise(e.exerciseId)

private fun PlayerEnv.discipline(e: PlayerEntry): Discipline = exercise(e)?.discipline ?: Discipline.STRENGTH

/**
 * The workout player (B8): the set ruler across the top, the move and its inputs, the set table, and
 * the 64dp Log set in the thumb zone; after a set the bottom becomes the rest card. Holds show a big
 * figure with the breathing guide; intervals a block bar. Finish opens the summary sheet.
 */
@Composable
fun PlayerScreen(
    state: PlayerState,
    /** The player's clock; read only by the timer, the arc and the elapsed time, so the rest doesn't redraw as it ticks. */
    now: () -> Long,
    env: PlayerEnv,
    actions: PlayerActions,
    summary: SessionSummary?,
    onSave: (Int?) -> Unit,
    onDiscard: () -> Unit,
    onCamera: () -> Unit,
    toast: ToastState = rememberToast(),
    askNotifications: Boolean = false,
    onNotifications: (allow: Boolean) -> Unit = {},
    queueOpen: Boolean = false,
    editSetId: Long? = null,
    scroll: ScrollState = rememberScrollState(),
    saving: Boolean = false,
    saveFailed: Boolean = false,
    /** The hands-free screen is up (guided mode G-A), in [handsFreeMode] (null: ask Floor or Pocket first). */
    handsFree: Boolean = false,
    handsFreeMode: String? = null,
    onHandsFree: (Boolean) -> Unit = {},
    onHandsFreeMode: (String) -> Unit = {},
    /** The one-time "Try hands-free?" chip (owner decision D1): shown before the first set when true. */
    guideChip: Boolean = false,
    onGuideChip: (accept: Boolean) -> Unit = {},
) {
    app.klabs.kinetry.ui.session.HoldsSession(app.klabs.kinetry.ui.session.ActiveSessionGuard.Holder.PLAYER)
    val c = Kt.colors
    val margin = screenMargin()
    val entry = state.current
    var queue by rememberSaveable { mutableStateOf(queueOpen) }
    var editing by rememberSaveable { mutableStateOf(editSetId) }
    // The summary can be put aside (Back) when every set is done; Finish brings it back.
    var summaryHidden by rememberSaveable { mutableStateOf(false) }
    val finished = state.phase is Phase.Done
    LaunchedEffect(finished) { if (!finished) summaryHidden = false }
    val deletedLabel = stringResource(R.string.common_undo)

    // B8: keep the screen on while the player is open (counted, so the camera coach can hand back).
    app.klabs.kinetry.ui.kit.KeepScreenOn()

    // Sounds and haptics (B7, M-S) come from the cue scheduler in PlayerRoute: one owner, on one timeline.

    Box(Modifier.fillMaxSize()) {
        KtScreen(
            topBar = {
                PlayerTopBar(state, now, env, onClose = { actions.finish() }, onQueue = { queue = true })
            },
            stickyBar = {
                Column(Modifier.fillMaxWidth().background(c.bg)) {
                    if (askNotifications && state.phase is Phase.Resting) NotificationAsk(onNotifications)
                    // Design rule 11 (what is heard is shown): a line said while no hold is on screen (the release
                    // and next move before a strength or interval move) shows here; a hold shows it under its timer.
                    if (entry?.kind != WorkKind.HOLD || finished) CaptionStrip(now)
                    if (!finished) GuideStrip(state, now, actions, onHandsFree = { onHandsFree(true) })
                    Hairline()
                    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = margin, vertical = 10.dp)) {
                        BottomPanel(state, now, env, actions, onSummary = { summaryHidden = false; actions.finish() })
                    }
                }
            },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(horizontal = margin)
                    .stickyBarPadding(),
                // A hold's figure, timer, breath and next pose fit above the bar at 1.0x (tighter rhythm there).
                verticalArrangement = Arrangement.spacedBy(if (entry?.kind == WorkKind.HOLD && !largeText()) 12.dp else 16.dp),
            ) {
                // Only where hands-free changes something: a workout with holds or blocks (UI critique U8).
                if (guideChip && state.guide == null && state.sets.isEmpty() && !finished && state.entries.any { it.kind != WorkKind.STRENGTH }) {
                    GuideChip(onGuideChip)
                }
                if (entry != null) {
                    ExerciseHeader(state, entry, env, onCamera)
                    when (entry.kind) {
                        WorkKind.STRENGTH -> StrengthBody(state, entry, env, actions, onEdit = { editing = it })
                        WorkKind.HOLD -> HoldBody(state, entry, now, env)
                        WorkKind.INTERVAL -> IntervalBody(state, entry, now, env)
                    }
                }
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp))
    }

    if (queue) QueueSheet(state, env, actions, onDismiss = { queue = false })
    if (finished && summary != null && !summaryHidden) {
        FinishSheet(
            state, summary, env,
            now = now,
            onSave = onSave,
            onBack = { summaryHidden = true; actions.resume() },
            onDiscard = onDiscard,
            saving = saving,
            saveFailed = saveFailed,
            onEdit = { editing = it },
        )
    }
    // After the finish sheet, so a set opened from its hands-free review shows over it.
    val editSet = editing?.let { id -> state.sets.firstOrNull { it.id == id } }
    if (editSet != null) {
        val setNo = editSet.setIndex + 1
        val deletedText = stringResource(R.string.toast_set_deleted, setNo)
        val entryOf = state.entries.firstOrNull { it.key == editSet.entryKey }
        SetEditSheet(
            title = stringResource(R.string.player_edit_set, setNo),
            annotation = entryOf?.let { env.exercise(it)?.name }.orEmpty(),
            weightKg = editSet.weightKg, reps = editSet.reps ?: if (entryOf?.kind == WorkKind.STRENGTH) 0 else null,
            seconds = editSet.holdSec ?: editSet.durationSec,
            settings = env.settings,
            onSave = { w, r, sec ->
                val timed = editSet.durationSec != null
                actions.editSet(editSet.id, w, r, if (timed) null else sec, if (timed) sec else null)
                editing = null
            },
            onDelete = {
                editing = null
                val gone = actions.deleteSet(editSet.id)
                if (gone != null) toast.show(deletedText, deletedLabel) { actions.restoreSet(gone) }
            },
            onDismiss = { editing = null },
        )
    }
    if (handsFree && !finished) {
        HandsFreeScreen(
            state, now, handsFreeMode, actions,
            onPickMode = onHandsFreeMode, onExit = { onHandsFree(false) },
            caption = LocalVoiceUi.current.caption?.takeIf { now() < it.untilMs }?.text,
            nameOf = { id -> env.content.exercise(id)?.name.orEmpty() },
            earphones = env.settings.earphoneButtons,
        )
    }
}

/**
 * The hands-free guide's line above the bar (G-A): what it waits for or when the next hold starts, Wait or
 * Resume, and the way into the hands-free screen. Nothing in a Manual workout.
 */
@Composable
private fun GuideStrip(state: PlayerState, now: () -> Long, actions: PlayerActions, onHandsFree: () -> Unit) {
    val g = state.guide ?: return
    val e = state.current ?: return
    val c = Kt.colors
    val at = state.readyAt
    val leadIn = state.phase == Phase.Ready && at != null && e.kind != WorkKind.STRENGTH
    val text = when {
        g.held -> stringResource(R.string.guide_held)
        // The lead-in's countdown is the hero's line above the timer (UI critique U1): not repeated here.
        leadIn -> null
        state.phase == Phase.Ready && e.kind == WorkKind.STRENGTH -> stringResource(R.string.guide_rep_hint)
        state.phase == Phase.Ready -> stringResource(R.string.guide_ask_hint)
        else -> null
    }
    val a11y = stringResource(R.string.guide_hands_free_a11y)
    val buttons: @Composable () -> Unit = {
        when {
            // One start path (UI critique U2): the primary is the only "start now"; these only switch the auto-start.
            g.held -> KtButton(stringResource(R.string.guide_auto_start), { actions.resumeGuide() }, style = KtButtonStyle.Outlined)
            leadIn -> KtButton(stringResource(R.string.guide_wait), { actions.holdGuide() }, style = KtButtonStyle.Ghost)
        }
        KtButton(
            stringResource(R.string.guide_hands_free), onHandsFree,
            Modifier.semantics { contentDescription = a11y }, style = KtButtonStyle.Outlined,
        )
    }
    val pad = Modifier.fillMaxWidth().padding(horizontal = screenMargin(), vertical = 6.dp)
    if (largeText()) {
        Column(pad, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (text != null) Text(text, style = Kt.type.bodyS, color = c.inkMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
    } else {
        Row(pad, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text.orEmpty(), Modifier.weight(1f), style = Kt.type.bodyS, color = c.inkMuted)
            buttons()
        }
    }
}

/** "Try hands-free?" once, before the first set of a Manual workout (owner decision D1). */
@Composable
private fun GuideChip(onAnswer: (Boolean) -> Unit) {
    val c = Kt.colors
    Column(
        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.guide_chip_title), style = Kt.type.titleS, color = c.ink)
        Text(stringResource(R.string.guide_chip_body), style = Kt.type.bodyS, color = c.inkMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KtButton(stringResource(R.string.guide_chip_yes), { onAnswer(true) }, style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.guide_chip_no), { onAnswer(false) }, style = KtButtonStyle.Ghost)
        }
    }
}

@Composable
private fun PlayerTopBar(state: PlayerState, now: () -> Long, env: PlayerEnv, onClose: () -> Unit, onQueue: () -> Unit) {
    val done = state.sets.size
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            KtIconButton(Icons.Filled.Close, stringResource(R.string.player_close), onClose)
            Spacer(Modifier.weight(1f))
            ElapsedClock(state.startedAt, now)
            Spacer(Modifier.weight(1f))
            KtIconButton(Icons.AutoMirrored.Filled.List, stringResource(R.string.player_queue), onQueue)
        }
        SessionTicks(
            state, { env.discipline(it) },
            stringResource(R.string.a11y_session_ticks, done, state.totalSets),
            Modifier.padding(horizontal = screenMargin()),
        )
        Spacer(Modifier.height(12.dp))
    }
}

/** The session's elapsed time; the only part of the top bar that reads the clock. */
@Composable
private fun ElapsedClock(startedAt: Long, now: () -> Long) {
    val elapsed = elapsedClock(now() - startedAt)
    val elapsedA11y = stringResource(R.string.player_elapsed, elapsed)
    // A stopwatch vector says the clock counts up (elapsed), not down.
    Row(
        Modifier.clearAndSetSemantics { contentDescription = elapsedA11y },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(KtIcons.Timer, null, tint = Kt.colors.inkMuted, modifier = Modifier.size(16.dp))
        AnnotationText(elapsed, color = Kt.colors.ink)
    }
}

@Composable
private fun ExerciseHeader(state: PlayerState, e: PlayerEntry, env: PlayerEnv, onCamera: () -> Unit) {
    val c = Kt.colors
    val ex = env.exercise(e) ?: return
    val position = state.entries.indexOfFirst { it.key == e.key } + 1
    val setNo = (state.setIndex + 1).coerceAtMost(maxOf(e.sets, state.setIndex + 1))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (e.kind == WorkKind.STRENGTH) {
            PoseGlyph(rememberGlyph(ex), Modifier.size(56.dp), discipline = ex.discipline, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 6.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val parts = buildList {
                add(stringResource(R.string.player_exercise_of, position, state.entries.size))
                // Intervals count rounds below; a single hold has no "set 1 of 1".
                if (e.kind == WorkKind.STRENGTH || (e.kind == WorkKind.HOLD && e.sets > 1)) {
                    add(stringResource(R.string.player_set_of, setNo, maxOf(e.sets, setNo)))
                }
                if (e.perSide) add(stringResource(R.string.detail_each_side))
            }
            AnnotationText(parts.joinToString(ANNOTATION_SEP))
            Text(ex.name, style = Kt.type.title, color = c.ink, modifier = Modifier.semantics { heading() })
        }
        // Only moves the camera coach supports get the way in.
        if (hasCoach(ex)) KtIconButton(KtIcons.Camera, stringResource(R.string.player_camera), onCamera)
    }
}

// ---------------------------------------------------------------- strength

@Composable
private fun StrengthBody(state: PlayerState, e: PlayerEntry, env: PlayerEnv, actions: PlayerActions, onEdit: (Long) -> Unit) {
    val c = Kt.colors
    val unit = env.settings.unit
    val input = state.input(e)
    val reps = input.reps ?: e.repsMin ?: 8
    val resting = state.phase is Phase.Resting
    // The current set as one number line: "60 kg × 8", or "8 reps" with no load.
    val repsSpoken = pluralStringResource(R.plurals.player_reps_count, reps, reps)
    val line = if (e.weighted && input.weightKg != null) {
        stringResource(R.string.player_weight_reps, weightNumber(input.weightKg!!, unit), unitLabel(unit), reps)
    } else repsSpoken
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        RepNumeral(line, state.sets.size, small = resting)
        FlashRule(state.sets.size, Modifier.fillMaxWidth().padding(top = 6.dp))
        e.repRange?.let { r ->
            AnnotationText(stringResource(R.string.player_target, r.toString()), Modifier.padding(top = 6.dp))
        }
    }
    if (!resting) {
        if (e.weighted) {
            val shown = input.weightKg?.let { Units.fromKg(it, unit) } ?: 0.0
            val name = stringResource(R.string.player_weight)
            WeightRuler(
                value = shown,
                increment = env.settings.plateIncrement,
                onChange = { v -> actions.setWeight(Units.toKg(v, unit)) },
                readout = weightText(input.weightKg ?: 0.0, unit),
                description = name,
                stepLabel = name.lowercase(),
            )
        } else {
            AnnotationText(stringResource(R.string.player_bodyweight), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        PillStepper(
            value = reps, onChange = actions::setReps, range = 0..200,
            spoken = repsSpoken, name = stringResource(R.string.player_reps).lowercase(),
            caption = stringResource(R.string.player_reps),
        )
    }
    SetTable(state, e, env, onEdit)
    KtButton(
        stringResource(R.string.player_add_set), { actions.addSet() },
        style = KtButtonStyle.Ghost, icon = Icons.Filled.Add,
    )
}

/** The big weight × reps line: the old value slides up and out, the new one slides in (B7 rep bump). */
@Composable
private fun RepNumeral(text: String, bumpKey: Int, small: Boolean = false) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    val scale = remember { Animatable(1f) }
    LaunchedEffect(bumpKey) {
        if (bumpKey == 0 || reduce) return@LaunchedEffect
        scale.animateTo(1.12f, tween(90))
        scale.animateTo(1f, KtMotion.spatialBouncy())
    }
    AnimatedContent(
        text,
        transitionSpec = {
            if (reduce) fadeIn(tween(120)) togetherWith fadeOut(tween(120))
            else (slideInVertically(tween(220, easing = KtMotion.emphasizedDecelerate)) { it / 2 } + fadeIn(tween(220))) togetherWith
                (slideOutVertically(tween(160, easing = KtMotion.emphasizedAccelerate)) { -it / 2 } + fadeOut(tween(160)))
        },
        label = "set-line",
    ) { t ->
        Text(
            t, style = if (small) Kt.type.title else Kt.type.numeralM, color = c.ink, textAlign = TextAlign.Center, maxLines = 2,
            modifier = Modifier.scale(scale.value),
        )
    }
}

/** SET · PREV · KG · REPS · ✓ (B8). Done rows fill with the discipline container and a check. */
@Composable
private fun SetTable(state: PlayerState, e: PlayerEntry, env: PlayerEnv, onEdit: (Long) -> Unit) {
    val c = Kt.colors
    val unit = env.settings.unit
    val prev = env.previous(e.exerciseId)
    val logged = state.setsOf(e.key)
    val rows = maxOf(e.sets, logged.size)
    val discipline = env.discipline(e)
    val input = state.input(e)
    val pendingKg = if (e.weighted) input.weightKg?.let { weightNumber(it, unit) } else null
    val pendingReps = (input.reps ?: e.repsMin)?.toString()
    val setCol = if (largeText()) 60.dp else 44.dp
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically) {
            AnnotationText(stringResource(R.string.player_col_set), Modifier.width(setCol))
            AnnotationText(stringResource(R.string.player_col_prev), Modifier.weight(1.3f))
            // KG and REPS are centred over their values, so the two headers never read as one ("KG REPS").
            if (e.weighted) AnnotationText(unitLabel(unit), Modifier.weight(1f), textAlign = TextAlign.Center)
            AnnotationText(stringResource(R.string.player_col_reps), Modifier.weight(1f), textAlign = TextAlign.Center)
            Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { AnnotationText("✓") }
        }
        Column(Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface)) {
            for (i in 0 until rows) {
                val set = logged.getOrNull(i)
                val p = prev.getOrNull(i)
                val prevText = p?.let { if (it.weightKg != null) "${weightNumber(it.weightKg!!, unit)}×${it.reps ?: 0}" else "${it.reps ?: "–"}" } ?: "–"
                val isNext = set == null && i == logged.size && state.current?.key == e.key && state.phase !is Phase.Done
                if (i > 0) Hairline()
                SetRow(
                    i, set, prevText, isNext, e.weighted, unit, discipline,
                    pendingKg = if (isNext) pendingKg else null, pendingReps = if (isNext) pendingReps else null,
                    loggedCount = state.sets.size,
                    onClick = set?.let { s -> { onEdit(s.id) } },
                )
            }
        }
    }
}

@Composable
private fun SetRow(
    index: Int, set: DraftSet?, prev: String, isNext: Boolean, weighted: Boolean, unit: WeightUnit,
    discipline: Discipline,
    pendingKg: String? = null,
    pendingReps: String? = null,
    loggedCount: Int = 0,
    onClick: (() -> Unit)?,
) {
    val c = Kt.colors
    val dc = c.of(discipline)
    // The next set's row is kept 16dp clear of the sticky Log set bar, which the content scrolls under:
    // when the screen opens on it (large text pushes it down) and whenever the cursor moves to it.
    val requester = remember { BringIntoViewRequester() }
    var rowHeight by remember { mutableIntStateOf(0) }
    val clearance = with(LocalDensity.current) { (LocalStickyBar.current + StickyBarGap).toPx() }
    LaunchedEffect(isNext, loggedCount, rowHeight > 0, clearance) {
        if (isNext && rowHeight > 0) {
            requester.bringIntoView(Rect(0f, 0f, 1f, rowHeight + clearance))
        }
    }
    val reduce = Kt.reduceMotion
    val done = set != null
    // B7 set logged: the fill sweeps in from the leading edge.
    val sweep = remember { Animatable(if (done) 1f else 0f) }
    LaunchedEffect(done) {
        if (done && sweep.value < 1f) { if (reduce) sweep.snapTo(1f) else sweep.animateTo(1f, tween(280, easing = KtMotion.emphasizedDecelerate)) }
        if (!done) sweep.snapTo(0f)
    }
    val corner = remember { Animatable(if (done) 12f else 4f) }
    LaunchedEffect(done) { if (reduce) corner.snapTo(if (done) 12f else 4f) else corner.animateTo(if (done) 12f else 4f, KtMotion.spatialCalm()) }
    val kg = set?.weightKg?.let { weightNumber(it, unit) } ?: pendingKg ?: "–"
    val reps = set?.reps?.toString() ?: pendingReps ?: "–"
    val pending = !done && isNext
    val setCol = if (largeText()) 60.dp else 44.dp
    val spoken = when {
        set != null && weighted && set.weightKg != null -> stringResource(R.string.a11y_set_done_weight, index + 1, weightText(set.weightKg!!, unit), set.reps ?: 0)
        set != null -> stringResource(R.string.a11y_set_done, index + 1, set.reps ?: 0)
        isNext -> stringResource(R.string.a11y_set_next, index + 1, prev)
        else -> stringResource(R.string.a11y_set_todo, index + 1, prev)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(requester)
            .onSizeChanged { rowHeight = it.height }
            .heightIn(min = 56.dp)
            .drawBehind {
                if (sweep.value > 0f) {
                    val w = size.width * sweep.value
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
                    drawRect(dc.container, Offset(x, 0f), Size(w, size.height))
                }
                if (isNext) {
                    // The plumb line marks the set to do next.
                    val sw = 3.dp.toPx()
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - 6.dp.toPx() else 6.dp.toPx()
                    drawLine(c.ink, Offset(x, 10.dp.toPx()), Offset(x, size.height - 10.dp.toPx()), strokeWidth = sw, cap = StrokeCap.Round)
                }
            }
            .then(if (onClick != null) Modifier.clickable(onClickLabel = stringResource(R.string.player_edit_set_action), role = Role.Button, onClick = onClick) else Modifier)
            .clearAndSetSemantics { contentDescription = spoken }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (done) dc.onContainer else c.ink
        Text("${index + 1}", style = Kt.type.titleS, color = ink, modifier = Modifier.width(setCol))
        Text(prev, style = Kt.type.bodyS, color = if (done) dc.onContainer else c.inkMuted, modifier = Modifier.weight(1.3f), maxLines = 1)
        // The set to log next shows the values it will log, muted until it is done.
        val valueInk = if (pending) c.inkMuted else ink
        if (weighted) Text(kg, style = Kt.type.titleS, color = valueInk, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        Text(reps, style = Kt.type.titleS, color = valueInk, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(corner.value.dp))
                    .then(if (done) Modifier.background(dc.line) else Modifier.border(1.5.dp, if (isNext) c.ink else c.outline, RoundedCornerShape(corner.value.dp))),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Filled.Check, null, tint = dc.container, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ---------------------------------------------------------------- hold

@Composable
private fun HoldBody(state: PlayerState, e: PlayerEntry, now: () -> Long, env: PlayerEnv) {
    val c = Kt.colors
    val ex = env.exercise(e) ?: return
    val anim = rememberGlyph(ex)
    val timing = state.phase as? Phase.Timing
    val target = if (timing != null) Player.timerTarget(state) else (e.holdSec ?: 30) * 1000L
    val side = timing?.side ?: if (state.firstSideSec != null) 1 else 0
    val running = timing?.startedAt != null
    val voice = LocalVoiceUi.current
    Box(Modifier.fillMaxWidth().aspectRatio(if (largeText()) 16f / 10f else 2f)) {
        PoseGlyph(
            anim, Modifier.fillMaxSize(), discipline = ex.discipline,
            motion = GlyphMotion.Still(-1), stroke = 5.dp, showAngle = true, padding = 16.dp,
            contentDescription = glyphDescription(ex, anim),
        )
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val label = buildList {
            add(stringResource(R.string.player_hold))
            if (e.sides == 2) add(stringResource(R.string.player_side_of, side + 1, 2))
        }.joinToString(ANNOTATION_SEP)
        LeadInLine(state, now)
        AnnotationText(label, color = c.ink)
        // During the side switch the rest card counts down; the figure keeps the next side's full time.
        if (state.phase is Phase.Resting) TimerNumeral(target, null, running) else HoldNumeral(state, target, now, running)
        // The line under the timer: what the voice is saying while it says it (R16), else the hold's length.
        HoldCaption(stringResource(R.string.player_of_time, clock(target)), voice.caption, now)
        // With TalkBack on and our voice not speaking, TalkBack hears halfway and 10 s left (R19, UI critique #26).
        if (running && voice.liveTimer && state.phase is Phase.Timing) HoldMilestone(state, target, now)
    }
    // The voice can't speak the app's language here (R20): shown before the hold starts, under the hold's
    // own figures (so its time stays in view at big text), until the user puts it away for this session.
    if (voice.notice != null && state.phase is Phase.Ready) VoiceNotice(voice.notice, voice.onDismissNotice)
    // The breath dot runs on the hold's own timer (R14): it stops when the timer pauses, in step with the
    // breath tones and words (which start after the opening line when the voice is on).
    BreathBlock(
        env.liveClock?.let { clock -> { Player.timerElapsed(state, clock()) } }, spoken = voice.spoken,
        pace = app.klabs.kinetry.core.cue.BreathPace.decode(env.settings.breathPace),
    )
    val next = state.entries.drop(state.cursor + 1).firstOrNull { state.isOpen(it) }
    if (next != null) {
        val nx = env.exercise(next)
        if (nx != null) NextPose(nx, stringResource(R.string.player_next_pose))
    }
}

/**
 * A hands-free lead-in's countdown (UI critique U1, design rule 9): large, in the accent ink, above the timer.
 * TalkBack hears it once, as the lead-in starts (a polite live region), not every second.
 */
@Composable
private fun LeadInLine(state: PlayerState, now: () -> Long) {
    val at = state.readyAt ?: return
    if (state.phase != Phase.Ready || state.current?.kind == WorkKind.STRENGTH) return
    val secs = ((at - now() + 999) / 1000).coerceAtLeast(0).toInt()
    val once = stringResource(R.string.guide_starts_in_a11y, remember(at) { ((at - now() + 999) / 1000).coerceAtLeast(0).toInt() })
    Text(
        stringResource(R.string.guide_starts_in_big, secs), Modifier.fillMaxWidth().clearAndSetSemantics { },
        style = Kt.type.title, color = Kt.colors.accentInk, textAlign = TextAlign.Center,
    )
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = once })
}

/**
 * The hold's annotation line: the spoken line in the accent ink while it is said and a moment after
 * (design rule 11: what is heard is what is shown), else [idle]. Reads the clock in its own scope. Not
 * announced: the voice has said it, and TalkBack would say it twice.
 */
@Composable
private fun HoldCaption(idle: String, caption: app.klabs.kinetry.audio.Caption?, now: () -> Long) {
    val showing = caption?.takeIf { now() < it.untilMs }?.text
    if (showing != null) SpokenLine(showing) else AnnotationText(idle)
}

/**
 * A spoken line, word for word: sentence case in the accent ink (a sentence, not a label), wrapped in
 * full at any text size (UI critique #2, #3). Not announced: the voice has said it.
 */
@Composable
internal fun SpokenLine(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) {
    Text(
        text, modifier.fillMaxWidth().clearAndSetSemantics { },
        style = Kt.type.bodyS, color = Kt.colors.accentInk, textAlign = align,
    )
}

/** The line being said while no hold is on screen (a strength or interval move, the rest before it, Done). */
@Composable
private fun CaptionStrip(now: () -> Long) {
    val caption = LocalVoiceUi.current.caption
    val showing = caption?.takeIf { now() < it.untilMs }?.text ?: return
    Column(Modifier.fillMaxWidth()) {
        Hairline()
        SpokenLine(showing, Modifier.padding(horizontal = screenMargin(), vertical = 8.dp))
    }
}

/** A polite live region that says "Halfway" and "10 seconds left" once each, as the voice would have. */
@Composable
private fun HoldMilestone(state: PlayerState, target: Long, now: () -> Long) {
    val elapsed = Player.timerElapsed(state, now())
    val left = target - elapsed
    val text = when {
        target >= app.klabs.kinetry.core.cue.PlayerCuePlan.TEN_LEFT_MIN_MS && left <= 10_000 -> stringResource(R.string.voice_yoga_ten_left)
        target >= app.klabs.kinetry.core.cue.PlayerCuePlan.HALFWAY_MIN_MS && elapsed >= target / 2 -> stringResource(R.string.voice_yoga_halfway)
        else -> null
    }
    Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; if (text != null) contentDescription = text })
}

/** The voice fell back: English words for this language, or none at all; a way to the phone's voices. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceNotice(mode: app.klabs.kinetry.core.cue.VoiceMode, onDismiss: (() -> Unit)?) {
    val c = Kt.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val english = mode == app.klabs.kinetry.core.cue.VoiceMode.ENGLISH
    // Compact: the words take the full width; the way to the phone's voices and OK (hides it for this
    // session; Settings → Sound & voice → More keeps the status) sit under them as links.
    Row(
        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // A voice that speaks English still speaks; no voice at all shows the voice crossed out.
        Icon(if (english) KtIcons.Voice else KtIcons.VoiceOff, null, Modifier.padding(top = 2.dp).size(18.dp), tint = c.inkMuted)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(if (english) R.string.coach_voice_english else R.string.player_voice_none),
                style = Kt.type.bodyS, color = c.ink,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                NoticeLink(stringResource(R.string.player_voice_settings) + "\u00A0\u2192") { app.klabs.kinetry.ui.screens.openTtsSettings(context) }
                if (onDismiss != null) NoticeLink(stringResource(R.string.player_voice_notice_ok), onDismiss)
            }
        }
    }
}

@Composable
private fun NoticeLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier
            .clip(KtShape.control)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically),
        style = Kt.type.label, color = Kt.colors.ink,
    )
}

/** The hold's time left; its own scope, so only the figure redraws as the clock ticks. */
@Composable
private fun HoldNumeral(state: PlayerState, target: Long, now: () -> Long, running: Boolean) {
    val left = (target - Player.timerElapsed(state, now())).coerceAtLeast(0)
    TimerNumeral(left, null, running)
}

/** The breathing guide with its mono rhythm and the word for now (not announced: it would never stop). */
@Composable
private fun BreathBlock(
    timerMs: (() -> Long)? = null, spoken: Boolean = false,
    pace: app.klabs.kinetry.core.cue.BreathPace = app.klabs.kinetry.core.cue.BreathPace.DEFAULT,
) {
    val c = Kt.colors
    Column(
        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // The pace in use (one source with the dot and the breath sound: R12), "4 · 6" as whole or half seconds.
        val secs = pace.label().split(" · ")
        AnnotationText(stringResource(R.string.player_breath, secs.getOrElse(0) { "4" }, secs.getOrElse(1) { "6" }))
        BreathGuide(Modifier.clearAndSetSemantics { }, timerMs = timerMs, spoken = spoken, pace = pace)
    }
}

/** A countdown in numeralL, mm:ss with tabular digits; the last 3 s bump (B7). */
@Composable
private fun TimerNumeral(ms: Long, caption: String?, running: Boolean) {
    val c = Kt.colors
    val reduce = Kt.reduceMotion
    val sec = ((ms + 999) / 1000).toInt()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(sec) {
        if (!running || reduce || sec !in 1..3) return@LaunchedEffect
        scale.snapTo(1.12f)
        scale.animateTo(1f, KtMotion.spatialBouncy())
    }
    val spoken = stringResource(R.string.player_time_left, clock(ms))
    if (caption != null) AnnotationText(caption, color = c.accentInk)
    Text(
        clock(ms), style = Kt.type.numeralL, color = c.ink, textAlign = TextAlign.Center,
        modifier = Modifier.scale(scale.value).clearAndSetSemantics { contentDescription = spoken },
    )
}

@Composable
private fun NextPose(next: Exercise, caption: String, atStart: Boolean = false) {
    val c = Kt.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (atStart) Arrangement.Start else Arrangement.End) {
        Row(
            Modifier.clip(KtShape.control).background(c.surface).padding(8.dp).semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(horizontalAlignment = Alignment.End) {
                AnnotationText(caption)
                Text(next.name, style = Kt.type.titleS, color = c.ink, maxLines = 2)
            }
            PoseGlyph(rememberGlyph(next), Modifier.size(64.dp), discipline = next.discipline, motion = GlyphMotion.Still(1), stroke = 2.5.dp, padding = 6.dp)
        }
    }
}

// ---------------------------------------------------------------- interval

@Composable
private fun IntervalBody(state: PlayerState, e: PlayerEntry, now: () -> Long, env: PlayerEnv) {
    val c = Kt.colors
    val ex = env.exercise(e) ?: return
    val done = state.doneCount(e.key)
    val resting = state.phase is Phase.Resting
    PoseGlyph(
        rememberGlyph(ex), Modifier.fillMaxWidth().height(200.dp), discipline = ex.discipline,
        motion = GlyphMotion.Still(1), stroke = 4.dp, padding = 18.dp, contentDescription = glyphDescription(ex, rememberGlyph(ex)),
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val round = (done + 1).coerceAtMost(e.sets)
        val label = if (resting) stringResource(R.string.player_rest) + ANNOTATION_SEP + stringResource(R.string.player_round_next, round, e.sets)
        else stringResource(R.string.player_work) + ANNOTATION_SEP + stringResource(R.string.player_round_of, round, e.sets)
        LeadInLine(state, now)
        AnnotationText(label, color = c.ink)
        IntervalNumeral(state, e, now)
    }
    IntervalBar(state, e, done, ex.discipline, now)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LegendSwatch(ex.discipline, stringResource(R.string.player_work), LegendKind.Work)
        LegendSwatch(ex.discipline, stringResource(R.string.player_rest), LegendKind.Rest)
        LegendSwatch(ex.discipline, stringResource(R.string.player_legend_done), LegendKind.Done)
    }
    val next = state.entries.drop(state.cursor + 1).firstOrNull { state.isOpen(it) }?.let { env.exercise(it) }
    if (next != null) NextPose(next, stringResource(R.string.player_up_next), atStart = true)
}

/** Where the block or the rest between blocks stands, 0..1, and the time left in it. */
private fun intervalClock(state: PlayerState, e: PlayerEntry, now: Long): Pair<Float, Long> {
    val rest = state.phase as? Phase.Resting
    if (rest != null) {
        val left = Player.restRemaining(state, now)
        return (1f - left.toFloat() / (rest.endsAt - rest.startedAt).coerceAtLeast(1)) to left
    }
    val target = if (state.phase is Phase.Timing) Player.timerTarget(state) else (e.holdSec ?: 30) * 1000L
    val elapsed = Player.timerElapsed(state, now)
    return (elapsed.toFloat() / target).coerceIn(0f, 1f) to (target - elapsed).coerceAtLeast(0)
}

@Composable
private fun IntervalNumeral(state: PlayerState, e: PlayerEntry, now: () -> Long) {
    val running = when (val p = state.phase) {
        is Phase.Resting -> p.pausedLeftMs == null
        is Phase.Timing -> p.startedAt != null
        else -> false
    }
    TimerNumeral(intervalClock(state, e, now()).second, null, running)
}

@Composable
private fun IntervalBar(state: PlayerState, e: PlayerEntry, done: Int, d: Discipline, now: () -> Long) {
    BlockBar(
        e, done, intervalClock(state, e, now()).first, state.phase is Phase.Resting, d,
        stringResource(R.string.a11y_blocks, done, e.sets),
    )
}

private enum class LegendKind { Work, Rest, Done }

@Composable
private fun LegendSwatch(d: Discipline, label: String, kind: LegendKind) {
    val c = Kt.colors
    val dc = c.of(d)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(width = 20.dp, height = 14.dp)) {
            when (kind) {
                LegendKind.Work -> drawPatternRect(d, dc.container, dc.line, Offset.Zero, size)
                LegendKind.Rest -> drawRect(
                    c.outline,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        1.dp.toPx(),
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    ),
                )
                LegendKind.Done -> {
                    drawPatternRect(d, dc.container, dc.line, Offset.Zero, size)
                    val p = androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width * 0.28f, size.height * 0.52f)
                        lineTo(size.width * 0.45f, size.height * 0.75f)
                        lineTo(size.width * 0.74f, size.height * 0.28f)
                    }
                    drawPath(p, c.ink, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
        AnnotationText(label)
    }
}

// ---------------------------------------------------------------- bottom panel and rest

@Composable
private fun BottomPanel(state: PlayerState, now: () -> Long, env: PlayerEnv, actions: PlayerActions, onSummary: () -> Unit) {
    val e = state.current
    val phase = state.phase
    when {
        phase is Phase.Resting && !(e?.kind == WorkKind.INTERVAL && phase.autoStart) -> RestCard(state, now, env, actions)
        phase is Phase.Resting -> RestControls(actions, paused = phase.pausedLeftMs != null)
        e == null || phase is Phase.Done -> KtButton(stringResource(R.string.player_finish), onSummary, Modifier.fillMaxWidth().heightIn(min = 64.dp), tall = true)
        e.kind == WorkKind.STRENGTH -> KtButton(
            stringResource(R.string.player_log_set), { actions.logSet() },
            Modifier.fillMaxWidth().heightIn(min = 64.dp), tall = true,
        )
        phase is Phase.Timing -> TimerActions(e, running = phase.startedAt != null, actions)
        else -> {
            // During a hands-free lead-in the primary starts it now (UI critique U1, U2): the countdown is above the timer.
            val label = when {
                state.readyAt != null -> stringResource(R.string.player_start_now)
                e.kind == WorkKind.HOLD -> stringResource(R.string.player_start_hold, clock((e.holdSec ?: Player.DEFAULT_HOLD_SEC) * 1000L))
                else -> stringResource(R.string.player_start_round)
            }
            if (largeText()) {
                // Big text: Start takes the full width (its label never breaks inside "Start · 0:30") and
                // Skip sits under it as a text button (UI critique #6).
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    KtButton(label, { actions.startTimer() }, Modifier.fillMaxWidth().heightIn(min = 64.dp), icon = KtIcons.Play, tall = true)
                    KtButton(stringResource(R.string.player_skip_move), { actions.skipExercise() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    KtButton(stringResource(R.string.player_skip_move), { actions.skipExercise() }, style = KtButtonStyle.Ghost)
                    KtButton(label, { actions.startTimer() }, Modifier.weight(1f).heightIn(min = 64.dp), icon = KtIcons.Play, tall = true)
                }
            }
        }
    }
}

/**
 * A running or paused hold or block (B9.1, B9.9): one filled 64dp primary in the thumb zone (Pause in
 * ink while the timer runs, so the timer stays the focus; Resume in the accent when paused), and above
 * it a Ghost "End hold" / "End round" and +15 s.
 */
@Composable
private fun TimerActions(e: PlayerEntry, running: Boolean, actions: PlayerActions) {
    val more = stringResource(R.string.player_extend_a11y)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val end = if (e.kind == WorkKind.HOLD) stringResource(R.string.player_end_hold) else stringResource(R.string.player_end_round)
            KtButton(end, { actions.logSet() }, Modifier.weight(1f), style = KtButtonStyle.Ghost, icon = if (largeText()) null else Icons.Filled.Check)
            KtButton(
                stringResource(R.string.player_rest_more), { actions.extendTimer(15) },
                Modifier.weight(1f).semantics { contentDescription = more }, style = KtButtonStyle.Outlined,
            )
        }
        if (running) {
            KtButton(stringResource(R.string.player_pause), { actions.pauseTimer() }, Modifier.fillMaxWidth().heightIn(min = 64.dp), style = KtButtonStyle.Ink, icon = KtIcons.Pause, tall = true)
        } else {
            KtButton(stringResource(R.string.player_resume), { actions.startTimer() }, Modifier.fillMaxWidth().heightIn(min = 64.dp), icon = KtIcons.Play, tall = true)
        }
    }
}

/**
 * Pause or resume, −15 s, +15 s and Skip (B8 rest state, B9.9). Pause is a 56dp circle at the start so
 * the three time controls keep equal widths; at large text they wrap to two rows.
 */
@Composable
private fun RestControls(actions: PlayerActions, paused: Boolean) {
    val c = Kt.colors
    val less = stringResource(R.string.player_rest_less_a11y)
    val more = stringResource(R.string.player_rest_more_a11y)
    val pauseLabel = if (paused) stringResource(R.string.player_rest_resume) else stringResource(R.string.player_rest_pause)
    val pause: @Composable () -> Unit = {
        KtIconButton(
            if (paused) KtIcons.Play else KtIcons.Pause, pauseLabel,
            { if (paused) actions.resumeRest() else actions.pauseRest() },
            Modifier.border(1.5.dp, if (paused) c.ink else c.outline, CircleShape),
            size = 56.dp,
            background = if (paused) c.surfaceSunk else androidx.compose.ui.graphics.Color.Transparent,
        )
    }
    val tall = Modifier.heightIn(min = 56.dp)
    if (largeText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KtButton(stringResource(R.string.player_rest_less), { actions.adjustRest(-15) }, tall.weight(1f).semantics { contentDescription = less }, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.player_rest_more), { actions.adjustRest(15) }, tall.weight(1f).semantics { contentDescription = more }, style = KtButtonStyle.Outlined)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                pause()
                KtButton(stringResource(R.string.player_rest_skip), { actions.skipRest() }, tall.weight(1f), style = KtButtonStyle.Outlined)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            pause()
            KtButton(stringResource(R.string.player_rest_less), { actions.adjustRest(-15) }, tall.weight(1f).semantics { contentDescription = less }, style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.player_rest_more), { actions.adjustRest(15) }, tall.weight(1f).semantics { contentDescription = more }, style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.player_rest_skip), { actions.skipRest() }, tall.weight(1f), style = KtButtonStyle.Outlined)
        }
    }
}

/**
 * The rest card: a 240° angle arc depleting in real time, the countdown in numeralL, −15 s / +15 s /
 * Skip, and what comes next. TalkBack hears the rest once when it starts, at 10 s left and at the end.
 */
@Composable
private fun RestCard(state: PlayerState, now: () -> Long, env: PlayerEnv, actions: PlayerActions) {
    val c = Kt.colors
    val rest = state.phase as Phase.Resting
    val next = nextLine(state, env)
    val paused = rest.pausedLeftMs != null
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RestDial(state, rest, now)
        if (next != null) {
            // Readable at arm's length: 16sp ink, not a muted caption.
            Text(next, style = Kt.type.titleS, color = c.ink, textAlign = TextAlign.Center)
        }
        RestControls(actions, paused)
    }
}

/** The arc and the countdown: the only part of the rest card that reads the clock. */
@Composable
private fun RestDial(state: PlayerState, rest: Phase.Resting, now: () -> Long) {
    val c = Kt.colors
    val live = LocalVoiceUi.current.liveTimer
    val left = Player.restRemaining(state, now())
    val total = (rest.endsAt - rest.startedAt).coerceAtLeast(1)
    val sec = ((left + 999) / 1000).toInt()
    val big = largeText()
    val paused = rest.pausedLeftMs != null
    val announce = when {
        paused -> stringResource(R.string.player_rest_paused)
        rest.switchSide -> stringResource(R.string.player_switch_sides)
        sec <= 10 -> stringResource(R.string.player_rest_ten)
        else -> stringResource(R.string.player_rest_started, clock(total))
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // At large text the dial grows and its words sit lower, so the label stays inside the arc's
        // stroke and ticks instead of touching them (UI recheck minor 11).
        Box(Modifier.fillMaxWidth().height(if (big) 196.dp else 170.dp), contentAlignment = Alignment.Center) {
            RestArc(left.toFloat() / total, Modifier.fillMaxSize())
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = if (big) 28.dp else 8.dp)) {
                AnnotationText(
                    when {
                        paused -> stringResource(R.string.player_rest_paused)
                        rest.switchSide -> stringResource(R.string.player_switch_sides)
                        else -> stringResource(R.string.player_rest)
                    },
                    // With TalkBack and our voice both on, the voice is the announcer (R19): no live region.
                    if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce }
                    else Modifier.semantics { contentDescription = announce },
                    color = if (paused) c.ink else c.inkMuted,
                )
                TimerNumeral(left, null, !paused)
            }
        }
    }
}

/** "Next: Set 3 · 60 kg × 8" or "Next: Bench press · set 1". */
@Composable
private fun nextLine(state: PlayerState, env: PlayerEnv): String? {
    val e = state.current ?: return null
    val ex = env.exercise(e) ?: return null
    val n = state.setIndex + 1
    val first = n == 1 && state.sets.isNotEmpty()
    val amount = when (e.kind) {
        WorkKind.STRENGTH -> {
            val input = state.input(e)
            val reps = input.reps ?: e.repsMin ?: 8
            if (e.weighted && input.weightKg != null) stringResource(R.string.player_weight_reps, weightNumber(input.weightKg!!, env.settings.unit), unitLabel(env.settings.unit), reps)
            else pluralStringResource(R.plurals.player_reps_count, reps, reps)
        }
        else -> clock((e.holdSec ?: 30) * 1000L)
    }
    return if (first) stringResource(R.string.player_next_move, ex.name, amount)
    else stringResource(R.string.player_next_set, n, amount)
}

@Composable
private fun NotificationAsk(onAnswer: (Boolean) -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = margin, vertical = 8.dp)
            .clip(KtShape.control)
            .border(1.dp, c.outline, KtShape.control)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.player_notif_title), style = Kt.type.titleS, color = c.ink)
        Text(stringResource(R.string.player_notif_body), style = Kt.type.bodyS, color = c.inkMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KtButton(stringResource(R.string.player_notif_allow), { onAnswer(true) }, style = KtButtonStyle.Outlined)
            KtButton(stringResource(R.string.player_notif_later), { onAnswer(false) }, style = KtButtonStyle.Ghost)
        }
    }
}

// ---------------------------------------------------------------- sheets

/** The session's moves: jump to one, drag (or Move up / Move down) to reorder, skip the current one. */
@Composable
private fun QueueSheet(state: PlayerState, env: PlayerEnv, actions: PlayerActions, onDismiss: () -> Unit) {
    val c = Kt.colors
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.player_queue_title), stringResource(R.string.player_queue_sub))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            ReorderList(state.entries, { it.key }, onMove = { from, to -> actions.move(from, to) }) { index, e, handle, moveActions ->
                val ex = env.exercise(e)
                val current = index == state.cursor && state.phase !is Phase.Done
                val done = state.doneCount(e.key)
                val status = when {
                    current -> stringResource(R.string.player_queue_now)
                    e.skipped -> stringResource(R.string.player_queue_skipped)
                    else -> stringResource(R.string.player_queue_sets, done, e.sets)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .clip(KtShape.control)
                        .background(if (current) c.bg else c.surface)
                        .drawBehind {
                            if (current) {
                                val x = 6.dp.toPx()
                                drawLine(c.ink, Offset(x, 12.dp.toPx()), Offset(x, size.height - 12.dp.toPx()), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                            }
                        }
                        .focusRing(KtShape.control)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_queue_go)) { actions.jumpTo(index); onDismiss() }
                        .then(moveActions)
                        .padding(start = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (ex != null) PoseGlyph(rememberGlyph(ex), Modifier.size(44.dp), discipline = ex.discipline, motion = GlyphMotion.Still(1), stroke = 2.dp, padding = 4.dp)
                    Column(Modifier.weight(1f)) {
                        Text(ex?.name.orEmpty(), style = Kt.type.titleS, color = if (e.skipped) c.inkMuted else c.ink)
                        AnnotationText(status, color = if (current) c.ink else c.inkMuted)
                    }
                    DragHandle(handle)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (state.current != null && state.phase !is Phase.Done) {
            KtButton(stringResource(R.string.player_skip_move), { actions.skipExercise(); onDismiss() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
        }
    }
}
