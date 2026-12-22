@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.klabs.kinetry.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.content.Program
import app.klabs.kinetry.core.log.LogSession
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.grouped
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Hairline
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.SectionHeader
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.focusRing
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.player.DangerButton
import app.klabs.kinetry.ui.player.FeelLabels
import app.klabs.kinetry.ui.player.SetEditSheet
import app.klabs.kinetry.ui.player.clock
import app.klabs.kinetry.ui.player.elapsedClock
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.unitLabel
import app.klabs.kinetry.ui.weightNumber
import app.klabs.kinetry.ui.weightText
import java.time.ZoneId

/** Changes to a saved session. */
interface SessionEdits {
    fun updateSet(set: LogSet)
    fun deleteSet(set: LogSet)
    fun restoreSet(set: LogSet)
    fun deleteSession()

    object None : SessionEdits {
        override fun updateSet(set: LogSet) = Unit
        override fun deleteSet(set: LogSet) = Unit
        override fun restoreSet(set: LogSet) = Unit
        override fun deleteSession() = Unit
    }
}

/** Three numbers in a row, each with its mono caption, read as one item each. */
@Composable
fun StatCells(cells: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val c = Kt.colors
    // Numerals share one baseline row even when a caption wraps at large text ("VOLUME (KG)").
    Row(modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.forEach { (label, value) ->
            Column(
                Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) { },
                verticalArrangement = Arrangement.spacedBy(2.dp, androidx.compose.ui.Alignment.Bottom),
            ) {
                AnnotationText(label)
                Text(value, style = Kt.type.numeralM, color = c.ink, maxLines = 1)
            }
        }
    }
}

/**
 * One saved session: when, how long, every set by move. A set opens the editor (Delete has Undo);
 * deleting the whole session asks first.
 */
@Composable
fun SessionDetailScreen(
    session: LogSession,
    content: ContentRepository,
    settings: AppSettings,
    programOf: (String) -> Program?,
    onBack: () -> Unit,
    edits: SessionEdits,
    zone: ZoneId = ZoneId.systemDefault(),
    toast: ToastState = rememberToast(),
    /** Motion replays of this session's camera sets, by set id (only those whose file is here). */
    replays: Map<Long, String> = emptyMap(),
    onReplay: (String) -> Unit = {},
) {
    val c = Kt.colors
    val margin = screenMargin()
    val unit = settings.unit
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val byMove = session.sets.groupBy { it.order }.toSortedMap().values.toList()
    val undo = stringResource(R.string.common_undo)
    Box(Modifier.fillMaxSize()) {
        KtScreen(topBar = { KtTopBar(onBack = onBack, annotation = sessionWhen(session, zone)) }) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = margin, end = margin, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    // The session's header is a plumb card in its main discipline's colour (minor 12); the
                    // big numbers sit under it at full width, so they never clip.
                    val ds = disciplinesOf(session, content)
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        PlumbCard(ds.firstOrNull()?.let { c.of(it).line } ?: c.ink) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Headline(sessionTitle(session, content, programOf))
                                if (ds.isNotEmpty()) {
                                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        ds.forEach { app.klabs.kinetry.ui.kit.DisciplineTag(it) }
                                    }
                                }
                                session.feel?.let { f ->
                                    AnnotationText(stringResource(R.string.session_felt, stringResource(FeelLabels[(f - 1).coerceIn(0, 4)])), color = c.ink)
                                }
                                // Says that the sets below can be changed or deleted (they open an edit sheet).
                                if (session.sets.isNotEmpty()) Text(stringResource(R.string.session_edit_hint), style = Kt.type.bodyS, color = c.inkMuted)
                            }
                        }
                        StatCells(
                            buildList {
                                add(stringResource(R.string.finish_time) to elapsedClock(session.durationSec * 1000L))
                                add(stringResource(R.string.finish_sets) to session.sets.size.toString())
                                if (session.volumeKg > 0) add(stringResource(R.string.finish_volume, unitLabel(unit)) to grouped(Units.fromKg(session.volumeKg, unit)))
                            },
                        )
                    }
                }
                if (session.sets.isEmpty()) {
                    // The last set was deleted: offer to delete the session too (Undo on the toast still brings the set back).
                    item(key = "empty") { EmptySessionOffer(onDelete = { edits.deleteSession() }) }
                }
                byMove.forEach { sets ->
                    val id = sets.first().exerciseId
                    val name = content.exercise(id)?.name ?: id
                    item(key = "h${sets.first().order}") { SectionHeader(name, Modifier.padding(top = 8.dp)) }
                    item(key = "t${sets.first().order}") { LoggedSetTable(sets, unit, name, replays, onReplay) { editing = it.id } }
                }
                if (session.sets.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(16.dp))
                        DangerButton(stringResource(R.string.session_delete), { confirmDelete = true })
                    }
                }
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
    val set = editing?.let { id -> session.sets.firstOrNull { it.id == id } }
    if (set != null) {
        val name = content.exercise(set.exerciseId)?.name.orEmpty()
        val deleted = stringResource(R.string.toast_set_deleted, set.setIndex + 1)
        SetEditSheet(
            title = stringResource(R.string.player_edit_set, set.setIndex + 1), annotation = name,
            weightKg = set.weightKg, reps = set.reps ?: if (set.holdSec == null && set.durationSec == null) 0 else null,
            seconds = set.holdSec ?: set.durationSec, settings = settings,
            onSave = { w, r, sec ->
                edits.updateSet(
                    when {
                        r != null -> set.copy(weightKg = w, reps = r)
                        set.durationSec != null -> set.copy(durationSec = sec)
                        else -> set.copy(holdSec = sec)
                    },
                )
                editing = null
            },
            onDelete = {
                editing = null
                edits.deleteSet(set)
                toast.show(deleted, undo) { edits.restoreSet(set) }
            },
            onDismiss = { editing = null },
        )
    }
    if (confirmDelete) {
        KtSheet({ confirmDelete = false }) {
            SheetTitle(stringResource(R.string.session_delete_title), stringResource(R.string.session_delete_body))
            DangerButton(stringResource(R.string.session_delete), { confirmDelete = false; edits.deleteSession() })
            Spacer(Modifier.height(8.dp))
            KtButton(stringResource(R.string.finish_keep), { confirmDelete = false }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
    }
}

/** A session with no sets left: one plain card that says so and offers Delete session (no second ask). */
@Composable
private fun EmptySessionOffer(onDelete: () -> Unit) {
    val c = Kt.colors
    Column(
        Modifier.fillMaxWidth().clip(KtShape.card).background(c.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Info, null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.session_empty_title), style = Kt.type.titleS, color = c.ink)
                Text(stringResource(R.string.session_empty_body), style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
        DangerButton(stringResource(R.string.session_delete), onDelete)
    }
}

@Composable
private fun LoggedSetTable(
    sets: List<LogSet>, unit: WeightUnit, name: String, replays: Map<Long, String>, onReplay: (String) -> Unit, onEdit: (LogSet) -> Unit,
) {
    val c = Kt.colors
    val weighted = sets.any { it.weightKg != null }
    val timed = sets.all { it.reps == null }
    // A camera set with a motion replay gets a trailing play button; the other rows keep its room, so columns line up.
    val anyReplay = sets.any { it.id in replays }
    Column(Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = if (anyReplay) 64.dp else 12.dp, top = 8.dp, bottom = 8.dp).clearAndSetSemantics { }) {
            AnnotationText(stringResource(R.string.player_col_set), Modifier.width(44.dp))
            if (weighted) AnnotationText(unitLabel(unit), Modifier.weight(1f), textAlign = TextAlign.End)
            AnnotationText(stringResource(if (timed) R.string.player_time else R.string.player_col_reps), Modifier.weight(1f), textAlign = TextAlign.End)
        }
        sets.sortedBy { it.setIndex }.forEach { s ->
            Hairline()
            val amount = when {
                s.reps == null -> clock(((s.holdSec ?: s.durationSec ?: 0) * 1000L))
                else -> s.reps.toString()
            }
            val spoken = when {
                s.weightKg != null -> stringResource(R.string.a11y_set_done_weight, s.setIndex + 1, weightText(s.weightKg!!, unit), s.reps ?: 0)
                s.reps != null -> stringResource(R.string.a11y_set_done, s.setIndex + 1, s.reps ?: 0)
                else -> stringResource(R.string.a11y_set_done_time, s.setIndex + 1, amount)
            }
            val replay = replays[s.id]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .focusRing(KtShape.plate)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_edit_set_action)) { onEdit(s) }
                        .clearAndSetSemantics { contentDescription = spoken }
                        .padding(start = 12.dp, end = if (anyReplay && replay == null) 64.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${s.setIndex + 1}", style = Kt.type.titleS, color = c.inkMuted, modifier = Modifier.width(44.dp))
                    if (weighted) Text(s.weightKg?.let { weightNumber(it, unit) } ?: "–", style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                    Text(amount, style = Kt.type.titleS, color = c.ink, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                }
                if (replay != null) {
                    app.klabs.kinetry.ui.kit.KtIconButton(
                        app.klabs.kinetry.ui.kit.KtIcons.Play,
                        stringResource(R.string.replay_watch_a11y, s.setIndex + 1, name),
                        { onReplay(replay) },
                        Modifier.padding(end = 4.dp),
                    )
                }
            }
        }
    }
}
