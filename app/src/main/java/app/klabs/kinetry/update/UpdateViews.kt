package app.klabs.kinetry.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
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
import kotlin.math.ceil

/** True when [ui] puts a card or the restart row on Home. */
fun homeCardShown(ui: UpdateUi): Boolean = when (ui.decision) {
    is UpdateDecision.SoftCard, is UpdateDecision.Countdown, UpdateDecision.Downloading, UpdateDecision.Failed, UpdateDecision.Restart -> true
    else -> false
}

/** True when [ui] needs the full-screen update. */
fun forcedShown(ui: UpdateUi): Boolean = ui.decision is UpdateDecision.Forced || ui.decision is UpdateDecision.ForcedUnavailable

/** `V0.1.0 → NEW · 12 MB`: the mono line over every update card. */
@Composable
private fun versionLine(state: UpdateState): String {
    val tokens = mutableListOf("v${state.versionName.substringBefore('-')} → ${stringResource(R.string.update_new)}")
    if (state.ui.totalBytes > 0) tokens += stringResource(R.string.update_size_mb, ceil(state.ui.totalBytes / 1_048_576.0).toInt().coerceAtLeast(1))
    return tokens.joinToString(ANNOTATION_SEP)
}

/** The step-up figure on the card (still: a calm card, and nothing moves with reduced motion). */
@Composable
private fun CardGlyph() {
    val step = remember { Archetypes.byId("step_up")?.animation() ?: Vignettes.squat }
    PoseGlyph(step, Modifier.size(64.dp), motion = GlyphMotion.Still(-1), stroke = 2.5.dp, padding = 8.dp)
}

/** The update card on Home: soft offer, countdown, download progress, failed, or the restart row. */
@Composable
fun UpdateHomeCard(state: UpdateState, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val a = state.actions
    when (val d = state.ui.decision) {
        is UpdateDecision.SoftCard -> PlumbCard(c.accent, modifier) {
            CardHead(state, stringResource(R.string.update_card_title), stringResource(if (state.metered) R.string.update_card_metered else R.string.update_card_body))
            Buttons {
                KtButton(stringResource(if (state.metered) R.string.update_btn_anyway else R.string.update_btn), { a.update(false) })
                KtButton(stringResource(R.string.update_later), a::later, style = KtButtonStyle.Ghost)
            }
        }
        is UpdateDecision.Countdown -> PlumbCard(c.accent, modifier) {
            AnnotationText(versionLine(state))
            Spacer(Modifier.height(8.dp))
            // Accent, a clock and words: never colour alone, never red.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(KtIcons.Timer, contentDescription = null, tint = c.accentInk, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(R.plurals.update_countdown, d.daysLeft, d.daysLeft),
                    style = Kt.type.titleS, color = c.accentInk, modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.update_countdown_body), style = Kt.type.bodyS, color = c.inkMuted)
            Buttons {
                KtButton(stringResource(R.string.update_btn), { a.update(false) })
                KtButton(stringResource(R.string.update_not_today), a::dismissForToday, style = KtButtonStyle.Ghost)
            }
        }
        UpdateDecision.Downloading -> PlumbCard(c.accent, modifier) {
            val p = state.ui.progress
            val title = if (p != null) stringResource(R.string.update_downloading, (p * 100).toInt()) else stringResource(R.string.update_downloading_plain)
            CardHead(state, title, stringResource(R.string.update_downloading_note), glyph = false)
            Spacer(Modifier.height(12.dp))
            TickProgress(p)
        }
        UpdateDecision.Failed -> PlumbCard(c.accent, modifier) {
            CardHead(state, stringResource(R.string.update_failed), null, glyph = false)
            Buttons {
                KtButton(stringResource(R.string.update_try_again), { a.update(false) })
                KtButton(stringResource(R.string.update_not_today), a::dismissForToday, style = KtButtonStyle.Ghost)
            }
        }
        // A persistent row, never a timed snackbar alone: it stays until the restart (TalkBack users included).
        UpdateDecision.Restart -> PlumbCard(c.accent, modifier) {
            CardHead(state, stringResource(R.string.update_downloaded), stringResource(R.string.update_downloaded_note), glyph = false)
            Buttons { KtButton(stringResource(R.string.update_restart), a::restart) }
        }
        else -> Unit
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/**
 * The download's progress as a ruled tick bar: a tick every 2.5 %, taller ticks at each quarter, done ticks in the
 * accent. TalkBack reads it as a progress bar and hears it only at 25, 50, 75 and 100 % (a polite live region).
 */
@Composable
fun TickProgress(progress: Float?, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val p = progress ?: 0f
    val quarter = ((p * 100).toInt() / 25) * 25
    val announce = stringResource(R.string.update_a11y_progress, quarter)
    Box(modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(20.dp).semantics {
                progressBarRangeInfo = if (progress == null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(p, 0f..1f)
            },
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
        if (progress != null) Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announce })
    }
}

/**
 * The full-screen update. It can't be skipped while the update can be installed now: Back sends Kinetry to the
 * background and the screen is back on every resume. Only when the update truly can't happen (offline, Play
 * unreachable, low storage or battery, Play says not now) does it offer "Continue for now".
 */
@Composable
fun ForcedUpdateScreen(state: UpdateState) {
    val c = Kt.colors
    val a = state.actions
    val margin = screenMargin()
    val decision = state.ui.decision
    val title = stringResource(R.string.forced_title)
    val focus = remember { FocusRequester() }
    LaunchedEffect(decision) { runCatching { focus.requestFocus() } }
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
    KtScreen(
        Modifier.semantics { paneTitle = title },
        topBar = { KtTopBar(annotation = stringResource(R.string.forced_annotation)) },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ForcedGlyphs()
            Text(
                title, style = Kt.type.headline, color = c.ink,
                modifier = Modifier.focusRequester(focus).focusable().semantics { heading() },
            )
            Text(body, style = Kt.type.body, color = c.ink)
            Text(stringResource(R.string.forced_safe), style = Kt.type.bodyS, color = c.inkMuted)
            if (decision == UpdateDecision.Forced(ForcedMode.DOWNLOADING)) {
                val p = state.ui.progress
                Text(
                    if (p != null) stringResource(R.string.update_downloading, (p * 100).toInt()) else stringResource(R.string.update_downloading_plain),
                    style = Kt.type.label, color = c.ink,
                )
                TickProgress(p)
            }
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val wide = Modifier.fillMaxWidth()
                when (decision) {
                    is UpdateDecision.Forced -> when (decision.mode) {
                        ForcedMode.READY -> KtButton(stringResource(R.string.forced_update_now), { a.update(true) }, wide, tall = true)
                        ForcedMode.RESTART -> KtButton(stringResource(R.string.update_restart), a::restart, wide, tall = true)
                        ForcedMode.OPEN_PLAY -> KtButton(stringResource(R.string.forced_open_play), a::openPlay, wide, tall = true, icon = KtIcons.OpenOut)
                        ForcedMode.DOWNLOADING -> Unit
                    }
                    is UpdateDecision.ForcedUnavailable -> {
                        if (decision.reason == Blocker.PLAY_UNREACHABLE) {
                            KtButton(stringResource(R.string.forced_open_play), a::openPlay, wide, tall = true, icon = KtIcons.OpenOut)
                        } else {
                            KtButton(stringResource(R.string.update_try_again), a::checkNow, wide, tall = true)
                        }
                        KtButton(stringResource(R.string.forced_continue), a::continueForNow, wide, style = KtButtonStyle.Outlined)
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
        for (item in listOf(R.string.whats_new_item_1, R.string.whats_new_item_2)) {
            Row(Modifier.padding(vertical = 6.dp)) {
                Text("·", style = Kt.type.body, color = Kt.colors.accentInk, modifier = Modifier.width(16.dp))
                Text(stringResource(item), style = Kt.type.body, color = Kt.colors.ink)
            }
        }
        Spacer(Modifier.height(12.dp))
        KtButton(stringResource(R.string.whats_new_done), onDismiss, Modifier.fillMaxWidth())
    }
}

/**
 * Settings → About's update rows, each preceded by a divider: Play installs get the update status and the Play
 * privacy line; GitHub builds get the manual GitHub check (and, when old, the build-age row); debug builds none.
 */
@Composable
fun UpdateAboutRows(state: UpdateState) {
    val a = state.actions
    val margin = screenMargin()
    when (state.ui.distribution) {
        Distribution.PLAY -> {
            RowDivider()
            val row: Pair<String, (() -> Unit)?> = when (state.ui.settingsRow) {
                SettingsRow.AVAILABLE -> stringResource(R.string.settings_update_available_sub) to { a.update(false) }
                SettingsRow.DOWNLOADING -> stringResource(R.string.settings_update_downloading) to null
                SettingsRow.RESTART -> stringResource(R.string.settings_update_restart) to a::restart
                SettingsRow.UP_TO_DATE -> stringResource(R.string.settings_update_latest) to a::checkNow
                SettingsRow.COULD_NOT_CHECK -> stringResource(R.string.settings_update_couldnt) to a::checkNow
                SettingsRow.NONE -> stringResource(R.string.settings_update_check) to a::checkNow
            }
            val (sub, onClick) = row
            val title = stringResource(if (state.ui.settingsRow == SettingsRow.AVAILABLE) R.string.settings_update_available else R.string.settings_updates)
            KtRow(title, subtitle = sub, onClick = onClick, chevron = onClick != null)
            if (state.ui.settingsRow == SettingsRow.DOWNLOADING) TickProgress(state.ui.progress, Modifier.padding(horizontal = margin).padding(bottom = 12.dp))
            RowDivider()
            Text(
                stringResource(R.string.settings_update_play_note), style = Kt.type.bodyS, color = Kt.colors.inkMuted,
                modifier = Modifier.padding(horizontal = margin, vertical = 14.dp),
            )
        }
        Distribution.GITHUB -> {
            if (state.buildAgeDays >= AppUpdates.BUILD_AGE_DAYS && state.github == GitHubState.Idle) {
                RowDivider()
                KtRow(stringResource(R.string.github_build_age, AppUpdates.BUILD_AGE_DAYS), onClick = a::checkGitHub, chevron = true)
            }
            RowDivider()
            val g = state.github
            val sub = when (g) {
                GitHubState.Idle -> stringResource(R.string.github_check_note)
                GitHubState.Checking -> stringResource(R.string.github_checking)
                GitHubState.UpToDate -> stringResource(R.string.github_up_to_date)
                GitHubState.CouldNotCheck -> stringResource(R.string.github_couldnt)
                is GitHubState.Found -> stringResource(R.string.github_found, g.versionName)
            }
            KtRow(stringResource(R.string.github_check), subtitle = sub, onClick = if (g == GitHubState.Checking) null else a::checkGitHub)
            if (g is GitHubState.Found) {
                if (g.needsReinstall) {
                    RowDivider()
                    KtRow(stringResource(R.string.github_reinstall), subtitle = stringResource(R.string.github_export), onClick = a::backup, chevron = true)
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
