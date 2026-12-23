package app.klabs.kinetry.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.update.Blocker
import app.klabs.kinetry.core.update.ForcedMode
import app.klabs.kinetry.core.update.UpdateDecision
import app.klabs.kinetry.ui.glyph.GlyphMotion
import app.klabs.kinetry.ui.glyph.PoseGlyph
import app.klabs.kinetry.ui.glyph.Vignettes
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.PlumbCard
import app.klabs.kinetry.ui.kit.RowDivider
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.largeText
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import kotlinx.coroutines.delay
import kotlin.math.ceil

/** True when [ui] puts a card or the restart row on Home. */
fun homeCardShown(ui: UpdateUi): Boolean = when (ui.decision) {
    is UpdateDecision.SoftCard, is UpdateDecision.Countdown, UpdateDecision.Downloading, UpdateDecision.Failed, UpdateDecision.Restart -> true
    else -> false
}

/** True when [ui] needs the full-screen update. */
fun forcedShown(ui: UpdateUi): Boolean = ui.decision is UpdateDecision.Forced || ui.decision is UpdateDecision.ForcedUnavailable

/** The update's size in whole MB (at least 1), or null when Play hasn't said. */
private fun sizeMb(ui: UpdateUi): Int? = ui.totalBytes.takeIf { it > 0 }?.let { ceil(it / 1_048_576.0).toInt().coerceAtLeast(1) }

/**
 * `0.1.12 → 0.1.13 · 12 MB`: the mono line over every update card and on the forced screen, the same form as the
 * GitHub row. No "v". The new version comes from the version code (release-N is code 1000 + N, named
 * `<versionBase>.N`), with this build's versionBase.
 */
@Composable
private fun versionLine(state: UpdateState): String {
    val installed = state.versionName.substringBefore('-')
    val next = state.ui.availableVersionCode?.let { AppUpdates.releaseOf(it) }?.let { AppUpdates.nextVersionName(installed, it) }
    val tokens = mutableListOf("$installed → " + (next ?: stringResource(R.string.update_new)))
    sizeMb(state.ui)?.let { tokens += stringResource(R.string.update_size_mb, it) }
    return tokens.joinToString(ANNOTATION_SEP)
}

/** The step-up figure on the card (still: a calm card, and nothing moves with reduced motion). */
@Composable
private fun CardGlyph() {
    val step = remember { Archetypes.byId("step_up")?.animation() ?: Vignettes.squat }
    PoseGlyph(step, Modifier.size(56.dp), motion = GlyphMotion.Still(-1), stroke = 2.5.dp, padding = 8.dp)
}

/**
 * The update card on Home, under the day's session: soft offer, countdown, download progress, failed, or the
 * restart row. A quiet card: hairline rail, ink text and outlined buttons, so Start session stays the only accent
 * fill on Home (design.md: the accent once per region, never a warning colour). At large text it is one row.
 */
@Composable
fun UpdateHomeCard(state: UpdateState, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val a = state.actions
    val big = largeText()
    when (val d = state.ui.decision) {
        is UpdateDecision.SoftCard -> if (big) {
            CompactRow(stringResource(R.string.update_card_title), sizeMb(state.ui)?.let { stringResource(R.string.update_size_mb, it) }, stringResource(R.string.update_btn), { a.update(false) }, modifier)
        } else QuietCard(modifier) {
            CardHead(state, stringResource(R.string.update_card_title), stringResource(if (state.metered) R.string.update_card_metered else R.string.update_card_body))
            Buttons {
                KtButton(stringResource(if (state.metered) R.string.update_btn_anyway else R.string.update_btn), { a.update(false) }, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.update_later), a::later, style = KtButtonStyle.Ghost)
            }
        }
        is UpdateDecision.Countdown -> QuietCard(modifier) {
            AnnotationText(versionLine(state))
            Spacer(Modifier.height(8.dp))
            // A clock and words carry it: ink, never the accent (it would read as a red warning).
            Row(verticalAlignment = Alignment.Top) {
                Icon(KtIcons.Timer, contentDescription = null, tint = c.inkMuted, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(R.plurals.update_countdown, d.daysLeft, d.daysLeft),
                    style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.update_countdown_body), style = Kt.type.bodyS, color = c.inkMuted)
            Buttons {
                KtButton(stringResource(R.string.update_btn), { a.update(false) }, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.update_not_today), a::dismissForToday, style = KtButtonStyle.Ghost)
            }
        }
        UpdateDecision.Downloading -> QuietCard(modifier) {
            val p = state.ui.progress
            val title = if (p != null) stringResource(R.string.update_downloading, (p * 100).toInt()) else stringResource(R.string.update_downloading_plain)
            CardHead(state, title, stringResource(R.string.update_downloading_note), glyph = false)
            Spacer(Modifier.height(12.dp))
            // The % is in the title (TalkBack reads it there): the bar is drawn only.
            TickProgress(p, readAloud = false)
        }
        UpdateDecision.Failed -> QuietCard(modifier) {
            CardHead(state, stringResource(R.string.update_failed), hintText(state.ui.hint), glyph = false)
            Buttons {
                KtButton(stringResource(R.string.update_try_again), { a.update(false) }, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.update_not_today), a::dismissForToday, style = KtButtonStyle.Ghost)
            }
        }
        // A persistent row, never a timed snackbar alone: it stays until the restart (TalkBack users included).
        UpdateDecision.Restart -> CompactRow(
            stringResource(R.string.update_restart_row),
            stringResource(if (state.restBlocked) R.string.update_rest_blocked else R.string.update_restart_row_note),
            stringResource(R.string.update_restart), a::restart, modifier,
        )
        else -> Unit
    }
}

/** The failed card's reason, when Play said why. */
@Composable
private fun hintText(hint: Blocker?): String? = when (hint) {
    Blocker.LOW_STORAGE -> stringResource(R.string.update_failed_storage)
    Blocker.LOW_BATTERY -> stringResource(R.string.update_failed_battery)
    Blocker.OFFLINE, Blocker.PLAY_UNREACHABLE -> stringResource(R.string.update_failed_network)
    else -> null
}

@Composable
private fun QuietCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) = PlumbCard(Kt.colors.hairline, modifier, content = content)

/** One plumb row: title, a muted line and one outlined button (the restart row; the soft card at large text). */
@Composable
private fun CompactRow(title: String, note: String?, button: String, onClick: () -> Unit, modifier: Modifier) {
    QuietCard(modifier) {
        if (largeText()) {
            Text(title, style = Kt.type.titleS, color = Kt.colors.ink, modifier = Modifier.semantics { heading() })
            if (note != null) Text(note, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
            Spacer(Modifier.height(8.dp))
            KtButton(button, onClick, Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = Kt.type.titleS, color = Kt.colors.ink, modifier = Modifier.semantics { heading() })
                    if (note != null) Text(note, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
                }
                Spacer(Modifier.width(12.dp))
                KtButton(button, onClick, style = KtButtonStyle.Outlined)
            }
        }
    }
}

@Composable
private fun CardHead(state: UpdateState, title: String, body: String?, glyph: Boolean = true) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AnnotationText(versionLine(state))
            Text(title, style = Kt.type.titleS, color = Kt.colors.ink, modifier = Modifier.semantics { heading() })
            if (body != null) Text(body, style = Kt.type.bodyS, color = Kt.colors.inkMuted)
        }
        if (glyph && !largeText()) {
            Spacer(Modifier.width(12.dp))
            CardGlyph()
        }
    }
}

/** The card's buttons: side by side, or stacked full width at large text (nothing wraps on its own). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Spacer(Modifier.height(12.dp))
    if (largeText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { StackedButtons(content) }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** Lays [content]'s buttons one under the other, each the full width. */
@Composable
private fun StackedButtons(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { measurables, constraints ->
        val w = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = w, maxWidth = w)) }
        val gap = 8.dp.roundToPx()
        val h = placeables.sumOf { it.height } + gap * (placeables.size - 1).coerceAtLeast(0)
        layout(w, h) {
            var y = 0
            placeables.forEach { p -> p.placeRelative(0, y); y += p.height + gap }
        }
    }
}

/**
 * The download's progress as a ruled tick bar: a tick every 2.5 %, taller ticks at each quarter, done ticks in the
 * accent. TalkBack reads it as a progress bar and hears it only at 25, 50, 75 and 100 % (a polite live region).
 */
@Composable
fun TickProgress(progress: Float?, modifier: Modifier = Modifier, readAloud: Boolean = true) {
    val c = Kt.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val p = progress ?: 0f
    val quarter = ((p * 100).toInt() / 25) * 25
    val announce = stringResource(R.string.update_a11y_progress, quarter)
    Box(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(20.dp).then(
                if (readAloud) {
                    Modifier.semantics { progressBarRangeInfo = if (progress == null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(p, 0f..1f) }
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            ),
        ) {
            val n = 40
            val gap = size.width / n
            for (i in 0..n) {
                val major = i % 10 == 0
                val done = progress != null && i <= (p * n)
                val x0 = (i * gap).coerceIn(1.dp.toPx(), size.width - 1.dp.toPx())
                val x = if (rtl) size.width - x0 else x0
                val h = if (major) size.height else size.height * 0.5f
                drawLine(
                    if (done) c.accent else c.outline, Offset(x, size.height), Offset(x, size.height - h),
                    strokeWidth = if (major) 2.dp.toPx() else 1.5.dp.toPx(), cap = StrokeCap.Round,
                )
            }
        }
        // Changes text only at each quarter, so TalkBack isn't flooded.
        if (readAloud && progress != null) Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce })
    }
}

/** Seconds without download progress before the forced screen lets the user continue (the phone went offline). */
const val STALL_MS = 30_000L

/**
 * The full-screen update. It can't be skipped while the update can be installed now: Back sends Kinetry to the
 * background and the screen is back on every resume. Only when the update truly can't happen (offline, Play
 * unreachable, low storage or battery, Play says not now, Play's screen closed twice, a download that stopped
 * moving) does it offer "Continue for now". "Back up my data" is always there. The actions sit at the bottom, in
 * the thumb zone; the screen says what happens next (Play's screen, the size, the restart).
 */
@Composable
fun ForcedUpdateScreen(state: UpdateState) {
    val c = Kt.colors
    val a = state.actions
    val margin = screenMargin()
    val decision = state.ui.decision
    val unavailable = decision as? UpdateDecision.ForcedUnavailable
    val title = stringResource(
        when {
            unavailable == null -> R.string.forced_title
            unavailable.reason == Blocker.OFFLINE -> R.string.forced_title_offline
            else -> R.string.forced_title_waiting
        },
    )
    val focus = remember { FocusRequester() }
    LaunchedEffect(decision) { runCatching { focus.requestFocus() } }
    val mode = (decision as? UpdateDecision.Forced)?.mode
    val body = when (decision) {
        is UpdateDecision.Forced -> when (decision.mode) {
            ForcedMode.RESTART -> stringResource(R.string.update_downloaded)
            ForcedMode.OPEN_PLAY -> stringResource(R.string.forced_open_play_body)
            else -> stringResource(R.string.forced_body)
        }
        is UpdateDecision.ForcedUnavailable -> stringResource(
            when (decision.reason) {
                Blocker.OFFLINE -> R.string.forced_offline
                Blocker.PLAY_UNREACHABLE -> R.string.forced_unreachable
                Blocker.LOW_STORAGE -> R.string.forced_low_storage
                Blocker.LOW_BATTERY -> R.string.forced_low_battery
                Blocker.NOT_NOW, Blocker.NEEDS_STORE -> R.string.forced_not_now
            },
        )
        else -> ""
    }
    val next = when (mode) {
        ForcedMode.READY -> sizeMb(state.ui)?.let { stringResource(R.string.forced_next_size, it) } ?: stringResource(R.string.forced_next)
        ForcedMode.RESTART -> stringResource(if (state.restBlocked) R.string.update_rest_blocked else R.string.forced_next_restart)
        else -> null
    }
    // A download that hasn't moved for STALL_MS (offline mid-download): say so and let the user go.
    val p = state.ui.progress
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(p, mode) {
        stalled = false
        if (mode == ForcedMode.DOWNLOADING) {
            delay(STALL_MS)
            stalled = true
        }
    }
    KtScreen(
        Modifier.semantics { paneTitle = title },
        topBar = { KtTopBar(annotation = stringResource(if (unavailable == null) R.string.forced_annotation else R.string.forced_annotation_waiting)) },
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ForcedGlyphs()
                AnnotationText(versionLine(state))
                Text(
                    title, style = Kt.type.headline, color = c.ink,
                    modifier = Modifier.focusRequester(focus).focusable().semantics { heading() },
                )
                Text(body, style = Kt.type.body, color = c.ink)
                if (next != null) Text(next, style = Kt.type.body, color = c.ink)
                // Update now opened no Play screen: say so (read out once), and that it counts toward "Continue".
                if (mode == ForcedMode.READY && state.ui.playNotOpened) {
                    Text(
                        stringResource(R.string.forced_play_not_opened), style = Kt.type.body, color = c.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Text(stringResource(R.string.forced_safe), style = Kt.type.bodyS, color = c.inkMuted)
                if (mode == ForcedMode.DOWNLOADING || (unavailable != null && state.ui.progress != null)) {
                    Text(
                        if (p != null) stringResource(R.string.update_downloading, (p * 100).toInt()) else stringResource(R.string.update_downloading_plain),
                        style = Kt.type.label, color = c.ink,
                    )
                    TickProgress(p, readAloud = false)
                    if (stalled) Text(stringResource(R.string.forced_stalled), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            // The actions, pinned to the bottom (thumb zone); KtScreen keeps them above the navigation bar.
            Column(
                Modifier.fillMaxWidth().padding(horizontal = margin).padding(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val wide = Modifier.fillMaxWidth()
                val continueBtn: @Composable (Boolean) -> Unit = { primary ->
                    KtButton(
                        stringResource(R.string.forced_continue), a::continueForNow, wide,
                        style = if (primary) KtButtonStyle.Primary else KtButtonStyle.Outlined, tall = primary,
                    )
                }
                when (decision) {
                    is UpdateDecision.Forced -> when (decision.mode) {
                        ForcedMode.READY -> KtButton(stringResource(R.string.forced_update_now), { a.update(true) }, wide, tall = true)
                        ForcedMode.RESTART -> KtButton(stringResource(R.string.update_restart), a::restart, wide, tall = true)
                        ForcedMode.OPEN_PLAY -> KtButton(stringResource(R.string.forced_open_play), a::openPlay, wide, tall = true, icon = KtIcons.OpenOut)
                        ForcedMode.DOWNLOADING -> if (stalled) continueBtn(true)
                    }
                    is UpdateDecision.ForcedUnavailable -> when (decision.reason) {
                        Blocker.PLAY_UNREACHABLE -> {
                            KtButton(stringResource(R.string.forced_open_play), a::openPlay, wide, tall = true, icon = KtIcons.OpenOut)
                            continueBtn(false)
                        }
                        // Tapping Try again can't help until the phone is charged: let the user go, re-check later.
                        Blocker.LOW_BATTERY -> continueBtn(true)
                        Blocker.LOW_STORAGE -> {
                            KtButton(stringResource(R.string.forced_storage_settings), a::openStorage, wide, tall = true, icon = KtIcons.OpenOut)
                            KtButton(stringResource(R.string.update_try_again), a::checkNow, wide, style = KtButtonStyle.Outlined)
                            continueBtn(false)
                        }
                        else -> {
                            KtButton(stringResource(R.string.update_try_again), a::checkNow, wide, tall = true)
                            continueBtn(false)
                        }
                    }
                    else -> Unit
                }
                KtButton(stringResource(R.string.forced_backup), a::backup, wide, style = KtButtonStyle.Ghost)
            }
        }
    }
}

/**
 * The forced screen laid over the app: it takes every touch (nothing under it can be reached), and Back or
 * predictive Back sends Kinetry to the background (UpdateActions.leave) rather than past it. No focus trap.
 */
@Composable
fun ForcedUpdateOverlay(state: UpdateState) {
    BackHandler { state.actions.leave() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        ForcedUpdateScreen(state)
    }
}

/** Savasana to standing on the ruled grid: rested, then up and going. Still figures, so nothing loops. */
@Composable
private fun ForcedGlyphs() {
    val stand = remember { Archetypes.byId("stand")?.animation() ?: Vignettes.restDay }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clearAndSetSemantics { },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PoseGlyph(Vignettes.rest, Modifier.weight(1f).heightIn(max = 120.dp).height(120.dp), motion = GlyphMotion.Still(0))
        AnnotationText("→", color = Kt.colors.accentInk)
        PoseGlyph(stand, Modifier.weight(1f).heightIn(max = 120.dp).height(120.dp), motion = GlyphMotion.Still(0))
    }
}

/** After an update: one dismissible sheet of local text (no medical claims). */
@Composable
fun WhatsNewSheet(onDismiss: () -> Unit) {
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.whats_new_title), stringResource(R.string.whats_new_body))
        // Numbered 01, 02 in mono, like the exercise "How" list.
        listOf(R.string.whats_new_item_1, R.string.whats_new_item_2).forEachIndexed { i, item ->
            Row(Modifier.padding(vertical = 6.dp)) {
                AnnotationText("%02d".format(i + 1), Modifier.width(32.dp).padding(top = 3.dp))
                Text(stringResource(item), style = Kt.type.body, color = Kt.colors.ink)
            }
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.whats_new_done), onDismiss, Modifier.fillMaxWidth())
    }
}

/** The Settings → About update row's title, subtitle and tap for a Play install. */
@Composable
private fun playRow(state: UpdateState): Triple<String, String, (() -> Unit)?> {
    val a = state.actions
    val row: Pair<String, (() -> Unit)?> = when (state.ui.settingsRow) {
        SettingsRow.AVAILABLE -> stringResource(R.string.settings_update_available_sub) to { a.update(false) }
        SettingsRow.DOWNLOADING -> stringResource(R.string.settings_update_downloading) to null
        SettingsRow.RESTART -> stringResource(if (state.restBlocked) R.string.update_rest_blocked else R.string.settings_update_restart) to a::restart
        SettingsRow.UP_TO_DATE -> stringResource(R.string.settings_update_latest) to a::checkNow
        SettingsRow.COULD_NOT_CHECK -> stringResource(R.string.settings_update_couldnt) to a::checkNow
        SettingsRow.NONE -> stringResource(R.string.settings_update_check) to a::checkNow
    }
    val (sub, onClick) = row
    val waiting = state.ui.settingsRow == SettingsRow.AVAILABLE || state.ui.settingsRow == SettingsRow.RESTART
    return Triple(stringResource(if (waiting) R.string.settings_update_available else R.string.settings_updates), sub, onClick)
}

/** True when Settings opens with the update row at its top: the Home dot is up and this is a Play install. */
fun settingsTopRowShown(state: UpdateState?): Boolean =
    state != null && state.ui.distribution == Distribution.PLAY && state.ui.dot &&
        state.ui.settingsRow in setOf(SettingsRow.AVAILABLE, SettingsRow.DOWNLOADING, SettingsRow.RESTART)

/**
 * The update row at the top of Settings while an update waits: where the dot on Home's gear leads. The same row
 * stays in About.
 */
@Composable
fun UpdateSettingsTopRow(state: UpdateState) {
    val (title, sub, onClick) = playRow(state)
    KtRow(title, subtitle = sub, onClick = onClick, chevron = onClick != null)
    if (state.ui.settingsRow == SettingsRow.DOWNLOADING) TickProgress(state.ui.progress, Modifier.padding(horizontal = screenMargin()).padding(bottom = 12.dp))
}

/**
 * Settings → About's update rows, each preceded by a divider: Play installs get the update status and a "How
 * updates work" row (the Play privacy note, in a sheet); GitHub builds get the manual GitHub check (its subtitle
 * says when the build is 30+ days old); debug builds none.
 */
@Composable
fun UpdateAboutRows(state: UpdateState) {
    val a = state.actions
    val margin = screenMargin()
    when (state.ui.distribution) {
        Distribution.PLAY -> {
            RowDivider()
            val (title, sub, onClick) = playRow(state)
            KtRow(title, subtitle = sub, onClick = onClick, chevron = onClick != null)
            if (state.ui.settingsRow == SettingsRow.DOWNLOADING) TickProgress(state.ui.progress, Modifier.padding(horizontal = margin).padding(bottom = 12.dp))
            RowDivider()
            var how by rememberSaveable { mutableStateOf(false) }
            KtRow(stringResource(R.string.settings_update_how), onClick = { how = true }, chevron = true)
            if (how) {
                KtSheet({ how = false }) {
                    SheetTitle(stringResource(R.string.settings_update_how))
                    Text(stringResource(R.string.settings_update_play_note), style = Kt.type.body, color = Kt.colors.ink)
                    Spacer(Modifier.height(16.dp))
                    KtButton(stringResource(R.string.whats_new_done), { how = false }, Modifier.fillMaxWidth())
                }
            }
        }
        Distribution.GITHUB -> {
            RowDivider()
            val g = state.github
            val old = state.buildAgeDays >= AppUpdates.BUILD_AGE_DAYS
            val sub = when (g) {
                GitHubState.Idle -> if (old) stringResource(R.string.github_build_age, AppUpdates.BUILD_AGE_DAYS) else stringResource(R.string.github_check_note)
                GitHubState.Checking -> stringResource(R.string.github_checking)
                GitHubState.UpToDate -> stringResource(R.string.github_up_to_date)
                GitHubState.CouldNotCheck -> stringResource(R.string.github_couldnt)
                is GitHubState.Found -> stringResource(R.string.github_found, g.versionName)
            }
            KtRow(stringResource(R.string.github_check), subtitle = sub, onClick = if (g == GitHubState.Checking) null else a::checkGitHub)
            if (g is GitHubState.Found) {
                if (g.needsReinstall) {
                    // Installing it means uninstalling this copy, which deletes everything on this phone.
                    RowDivider()
                    KtRow(stringResource(R.string.github_reinstall), subtitle = stringResource(R.string.github_reinstall_body))
                    RowDivider()
                    KtRow(stringResource(R.string.github_export), onClick = a::backup, chevron = true)
                }
                RowDivider()
                KtRow(stringResource(R.string.github_open), onClick = { a.openRelease(g.releasePage) }, trailing = {
                    Icon(KtIcons.OpenOut, contentDescription = null, tint = Kt.colors.inkMuted, modifier = Modifier.size(20.dp))
                })
            }
        }
        Distribution.DEBUG -> Unit
    }
}
