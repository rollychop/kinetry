@file:OptIn(ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.klabs.kinetry.ui.kit.ToastSlip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.pluralStringResource
import app.klabs.kinetry.R
import app.klabs.kinetry.core.log.Phase
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.core.log.SessionSummary
import app.klabs.kinetry.core.training.PersonalRecord
import app.klabs.kinetry.core.training.PrType
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.ui.grouped
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.fadeBottomEdge
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.rememberHaptics
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.unitLabel
import app.klabs.kinetry.ui.weightText
import app.klabs.kinetry.core.training.Units
import kotlinx.coroutines.delay

/** The 1–5 "How did it feel?" labels. */
val FeelLabels = listOf(R.string.feel_1, R.string.feel_2, R.string.feel_3, R.string.feel_4, R.string.feel_5)

/**
 * The finish summary (B8): time, sets and volume, each record circled with the PR stamp, an optional
 * "How did it feel?" and Save. Discard asks once. With nothing logged it offers to leave instead.
 */
@Composable
fun FinishSheet(
    state: PlayerState,
    summary: SessionSummary,
    env: PlayerEnv,
    onSave: (Int?) -> Unit,
    onBack: () -> Unit,
    onDiscard: () -> Unit,
    initialFeel: Int? = null,
    /** Save is running: its button reads "Saving…" and nothing on the sheet takes a tap. */
    saving: Boolean = false,
    /** The last Save failed: an ink slip above Save says so, with Try again. */
    saveFailed: Boolean = false,
    /** The player's clock, for the closing line's caption (design rule 11). */
    now: () -> Long = { 0L },
    /** Opens a set to change it (the hands-free review group). */
    onEdit: (Long) -> Unit = {},
) {
    val c = Kt.colors
    var feel by rememberSaveable { mutableStateOf(initialFeel) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberHaptics(env.settings.haptics)
    val cueEvents = app.klabs.kinetry.audio.LocalCueEvents.current
    val empty = state.sets.isEmpty()
    KtSheet(onDismiss = { if (!saving) onBack() }) {
        // The list fades out above the buttons while there is more below, instead of a hard cut.
        val listScroll = rememberScrollState()
        Column(Modifier.weight(1f, fill = false).fadeBottomEdge(listScroll).verticalScroll(listScroll)) {
            SheetTitle(
                if (state.allDone) stringResource(R.string.finish_title_done) else stringResource(R.string.finish_title_early),
                annotation = state.source.title.takeIf { it.isNotBlank() },
            )
            // The closing line ("And release. Well done…") as it is said, and a moment after.
            LocalVoiceUi.current.caption?.takeIf { now() < it.untilMs }?.let { SpokenLine(it.text, Modifier.padding(bottom = 12.dp), androidx.compose.ui.text.style.TextAlign.Start) }
            if (empty) {
                Text(stringResource(R.string.finish_nothing), style = Kt.type.body, color = c.ink)
            } else {
                // An early finish says plainly what is left, without judging it.
                val untouched = state.entries.count { !it.skipped && state.doneCount(it.key) == 0 }
                if (!state.allDone && untouched > 0) {
                    Text(
                        pluralStringResource(R.plurals.finish_not_started, untouched, untouched),
                        style = Kt.type.body, color = c.inkMuted, modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                // Sets the guide logged as planned, nobody counted: listed before Save, one tap to change each (R4).
                GuidedReview(state, env, onEdit, enabled = !saving)
                Stats(summary, env.settings.unit)
                if (summary.prs.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    SectionHeader(stringResource(R.string.finish_prs))
                    Spacer(Modifier.height(8.dp))
                    var stamped by remember { mutableStateOf(false) }
                    LaunchedEffect(stamped) {
                        if (stamped) { cueEvents.pr(); haptics.confirm(); delay(120); haptics.confirm() }
                    }
                    summary.prs.forEachIndexed { i, pr -> PrRow(pr, env, onDrawn = { if (i == 0) stamped = true }) }
                }
                Spacer(Modifier.height(20.dp))
                SectionHeader(stringResource(R.string.finish_feel), trailing = stringResource(R.string.finish_optional))
                Spacer(Modifier.height(8.dp))
                FeelScale(feel) { feel = if (feel == it) null else it }
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            confirm -> DiscardConfirm(onDiscard = onDiscard, onKeep = { confirm = false })
            empty -> {
                KtButton(stringResource(R.string.finish_back), onBack, Modifier.fillMaxWidth(), tall = true)
                Spacer(Modifier.height(4.dp))
                KtButton(stringResource(R.string.finish_leave), onDiscard, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
            }
            else -> {
                if (saveFailed && !saving) {
                    ToastSlip(
                        stringResource(R.string.player_save_failed), stringResource(R.string.common_try_again),
                        Modifier.padding(bottom = 8.dp), icon = Icons.Filled.Info, onAction = { onSave(feel) },
                    )
                }
                val busy = stringResource(R.string.finish_saving)
                KtButton(
                    if (saving) busy else stringResource(R.string.finish_save), { onSave(feel) },
                    Modifier.fillMaxWidth().semantics { if (saving) stateDescription = busy }, tall = true, enabled = !saving,
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.allDone || state.phase !is Phase.Done) {
                        KtButton(stringResource(R.string.finish_back), onBack, Modifier.weight(1f), style = KtButtonStyle.Ghost, enabled = !saving)
                    }
                    KtButton(stringResource(R.string.finish_discard), { confirm = true }, Modifier.weight(1f), style = KtButtonStyle.Ghost, enabled = !saving)
                }
            }
        }
    }
}

@Composable
private fun Stats(s: SessionSummary, unit: WeightUnit) {
    val c = Kt.colors
    val cells = buildList {
        add(stringResource(R.string.finish_time) to elapsedClock(s.durationSec * 1000L))
        add(stringResource(R.string.finish_sets) to s.sets.toString())
        if (s.volumeKg > 0) add(stringResource(R.string.finish_volume, unitLabel(unit)) to grouped(Units.fromKg(s.volumeKg, unit)))
        else add(stringResource(R.string.finish_moves) to s.exercises.toString())
    }
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.forEach { (label, value) ->
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(KtShape.control).padding(vertical = 4.dp).semantics(mergeDescendants = true) { },
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.Bottom),
            ) {
                AnnotationText(label)
                Text(value, style = Kt.type.numeralM, color = c.ink, maxLines = 1)
            }
        }
    }
}

/** A record's kind in words: "Best estimate", "Most reps at 60 kg". */
@Composable
fun prKind(pr: PersonalRecord, unit: WeightUnit): String = when (pr.type) {
    PrType.BEST_E1RM -> stringResource(R.string.pr_e1rm)
    PrType.HEAVIEST_WEIGHT -> stringResource(R.string.pr_heaviest)
    PrType.MOST_REPS_AT_WEIGHT -> stringResource(R.string.pr_reps_at, weightText(pr.weightKg ?: 0.0, unit))
    PrType.MOST_REPS -> stringResource(R.string.pr_reps)
    PrType.LONGEST_HOLD -> stringResource(R.string.pr_hold)
}

/** A record's value: `102.5 kg`, `12`, `0:45`. */
@Composable
fun prValue(pr: PersonalRecord, unit: WeightUnit, v: Double = pr.value): String = when (pr.type) {
    PrType.BEST_E1RM -> app.klabs.kinetry.ui.estimateText(v, unit)
    PrType.HEAVIEST_WEIGHT -> weightText(v, unit)
    PrType.MOST_REPS_AT_WEIGHT, PrType.MOST_REPS -> v.toInt().toString()
    PrType.LONGEST_HOLD -> clock(v.toLong() * 1000)
}

@Composable
private fun PrRow(pr: PersonalRecord, env: PlayerEnv, onDrawn: () -> Unit) {
    val c = Kt.colors
    val unit = env.settings.unit
    val name = env.content.exercise(pr.exerciseId)?.name ?: pr.exerciseId
    val value = prValue(pr, unit)
    val kind = prKind(pr, unit)
    val was = stringResource(R.string.pr_was, prValue(pr, unit, pr.previous))
    val spoken = stringResource(R.string.a11y_pr, name, kind, value, was)
    var stamped by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = Kt.type.titleS, color = c.ink)
            AnnotationText(kind + " · " + was)
        }
        // Inset so the hand-drawn ring never runs to the sheet's edge.
        Column(Modifier.padding(end = 8.dp), horizontalAlignment = Alignment.End) {
            PrStamp(value, Kt.type.title, onDrawn = { stamped = true; onDrawn() })
            AnimatedVisibility(stamped, enter = fadeIn(tween(if (Kt.reduceMotion) 0 else 200))) {
                AnnotationText(stringResource(R.string.pr_stamp), color = c.accentInk, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * 1–5 with words under each number; one may be chosen, or none. At large text the five stay in one
 * row as numerals only, and the words go under the row: the chosen one's, or the two ends' (UI recheck
 * minor 12: a full-width stack put tile 1 half under the sheet's fade).
 */
@Composable
fun FeelScale(selected: Int?, onPick: (Int) -> Unit) {
    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
    val item: @Composable (Int, Modifier) -> Unit = { n, m -> FeelItem(n, selected == n, m, showLabel = !big) { onPick(n) } }
    if (big) {
        val c = Kt.colors
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (n in 1..5) item(n, Modifier.weight(1f))
            }
            val words = Kt.type.bodyS
            if (selected != null) {
                Text("$selected · " + stringResource(FeelLabels[selected - 1]), style = words, color = c.ink, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("1 · " + stringResource(FeelLabels[0]), style = words, color = c.inkMuted, modifier = Modifier.weight(1f))
                    Text("5 · " + stringResource(FeelLabels[4]), style = words, color = c.inkMuted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                }
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in 1..5) item(n, Modifier.weight(1f))
        }
    }
}

@Composable
private fun FeelItem(n: Int, on: Boolean, modifier: Modifier, showLabel: Boolean = true, onClick: () -> Unit) {
    val c = Kt.colors
    val label = stringResource(FeelLabels[n - 1])
    Column(
        modifier
            .heightIn(min = if (showLabel) 72.dp else 56.dp)
            .then(if (showLabel) Modifier else Modifier.semantics { contentDescription = "$n, $label" })
            .focusRing(KtShape.control)
            .clip(KtShape.control)
            .then(if (on) Modifier.border(2.dp, c.ink, KtShape.control) else Modifier.border(1.dp, c.outline, KtShape.control))
            .selectable(on, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (showLabel) Arrangement.spacedBy(2.dp, Alignment.Top) else Arrangement.Center,
    ) {
        Text("$n", style = Kt.type.title, color = c.ink, textAlign = TextAlign.Center)
        // Proportional 13sp words (not mono): they wrap evenly and Devanagari keeps normal word gaps.
        if (showLabel) Text(
            label, style = Kt.type.bodyS.copy(fontSize = 13.sp, lineHeight = 16.sp),
            color = if (on) c.ink else c.inkMuted, textAlign = TextAlign.Center, maxLines = 2,
        )
    }
}

@Composable
private fun DiscardConfirm(onDiscard: () -> Unit, onKeep: () -> Unit) {
    val c = Kt.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Info, null, tint = c.error, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.finish_discard_title), style = Kt.type.titleS, color = c.ink)
        }
        Text(stringResource(R.string.finish_discard_body), style = Kt.type.bodyS, color = c.inkMuted)
        DangerButton(stringResource(R.string.finish_discard_confirm), onDiscard)
        KtButton(stringResource(R.string.finish_keep), onKeep, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
    }
}

/** A destructive action: error outline, Info icon and words (never the accent, B2). */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Kt.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRing(KtShape.pill)
            .clip(KtShape.pill)
            .border(1.5.dp, c.error, KtShape.pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Delete, null, tint = c.error, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, Modifier.weight(1f, fill = false), style = Kt.type.label, color = c.error, textAlign = TextAlign.Center)
    }
}

/** "Logged hands-free: check before saving": every [SetSource.GUIDED] set, each a tap to edit. */
@Composable
private fun GuidedReview(state: PlayerState, env: PlayerEnv, onEdit: (Long) -> Unit, enabled: Boolean) {
    // In the workout's order (an Undo puts a set back at the end of the list: tester note).
    val order = state.entries.withIndex().associate { (i, e) -> e.key to i }
    val guided = state.sets.filter { it.source == app.klabs.kinetry.core.log.SetSource.GUIDED }
        .sortedWith(compareBy({ order[it.entryKey] ?: Int.MAX_VALUE }, { it.setIndex }))
    if (guided.isEmpty()) return
    val c = Kt.colors
    Column(
        Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(KtShape.control).background(c.surface).padding(vertical = 8.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.finish_guided_title), style = Kt.type.titleS, color = c.ink)
            Text(stringResource(R.string.finish_guided_sub), style = Kt.type.bodyS, color = c.inkMuted)
        }
        for (set in guided) {
            val name = env.content.exercise(set.exerciseId)?.name.orEmpty()
            // The player's order, "20 kg × 5" (UI critique U7); bodyweight "1 rep", "10 reps" (U6).
            val reps = set.reps
            val kg = set.weightKg?.let { weightText(it, env.settings.unit) }
            val value = when {
                kg != null && reps != null -> "$kg × $reps"
                reps != null -> androidx.compose.ui.res.pluralStringResource(R.plurals.finish_guided_reps, reps, reps)
                else -> kg.orEmpty()
            }
            app.klabs.kinetry.ui.kit.KtRow(
                stringResource(R.string.finish_guided_row, name, set.setIndex + 1),
                subtitle = value, chevron = true, enabled = enabled, horizontalPadding = 12.dp,
                onClick = { onEdit(set.id) },
            )
        }
    }
}
