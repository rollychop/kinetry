package app.klabs.kinetry.ui.replay

import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.ui.camera.ReplayRow
import app.klabs.kinetry.ui.camera.clock
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/** A file size as Android writes it (`64 kB`, `1.2 MB`). */
@Composable
fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

/**
 * The camera summary's replay row: `MOTION REPLAY · 0:58 · 64 KB`, then a ghost **Watch replay** button with
 * a play triangle (56dp tall).
 */
@Composable
fun ReplaySummaryRow(r: ReplayRow, onWatch: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val partial = if (r.truncated) ANNOTATION_SEP + stringResource(R.string.replay_partial) else ""
        AnnotationText(stringResource(R.string.replay_row, clock(r.seconds), fileSize(r.bytes)) + partial)
        KtButton(
            stringResource(R.string.replay_watch), onWatch, Modifier.fillMaxWidth().heightIn(min = 56.dp),
            style = KtButtonStyle.Outlined, icon = KtIcons.Play,
        )
    }
}

/**
 * The one-time line on the camera summary while motion replays are off (S8): what they are, a link that opens
 * the explainer, and a dismiss button. Never shown in the live coach.
 */
@Composable
fun ReplayHint(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    val c = Kt.colors
    Row(
        Modifier.fillMaxWidth().clip(KtShape.control).background(c.surface).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.replay_hint), style = Kt.type.bodyS, color = c.ink)
            KtButton(stringResource(R.string.replay_hint_action), onTurnOn, style = KtButtonStyle.Ghost)
        }
        KtIconButton(Icons.Filled.Close, stringResource(R.string.replay_hint_dismiss), onDismiss)
    }
}

/**
 * Shown the first time motion replays are turned on (Settings, or the summary's line): what is kept (points
 * and angles, never a picture), how much, that replays stay on the phone and how to delete them.
 */
@Composable
fun ReplayExplainerSheet(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    KtSheet(onDismiss) {
        ReplayExplainerContent(onTurnOn, onDismiss)
    }
}

@Composable
fun ReplayExplainerContent(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    val c = Kt.colors
    Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.CenterStart) {
        SkeletonBadge()
    }
    SheetTitle(stringResource(R.string.replay_explainer_title))
    Text(stringResource(R.string.replay_explainer_body), style = Kt.type.body, color = c.ink)
    Spacer(Modifier.height(20.dp))
    KtButton(stringResource(R.string.replay_turn_on), onTurnOn, Modifier.fillMaxWidth(), tall = true)
    Spacer(Modifier.height(8.dp))
    KtButton(stringResource(R.string.replay_not_now), onDismiss, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
}

/** A small stick figure on a ruled plate: "points and lines, not a picture". Decorative. */
@Composable
private fun SkeletonBadge() {
    val c = Kt.colors
    Canvas(Modifier.size(56.dp).clip(KtShape.control).background(c.surfaceSunk).clearAndSetSemantics { }) {
        val g = 8.dp.toPx()
        var x = g
        while (x < size.width) { drawLine(c.hairline, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 1f); x += g }
        var y = g
        while (y < size.height) { drawLine(c.hairline, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 1f); y += g }
        fun p(px: Float, py: Float) = androidx.compose.ui.geometry.Offset(size.width * px, size.height * py)
        val w = 2.5.dp.toPx()
        val ink = c.ink
        listOf(p(.5f, .3f) to p(.5f, .58f), p(.5f, .38f) to p(.3f, .5f), p(.5f, .38f) to p(.7f, .48f), p(.5f, .58f) to p(.36f, .84f), p(.5f, .58f) to p(.66f, .84f))
            .forEach { (a, b) -> drawLine(ink, a, b, w, androidx.compose.ui.graphics.StrokeCap.Round) }
        drawCircle(ink, 5.dp.toPx(), p(.5f, .2f), style = Stroke(w))
        listOf(p(.5f, .38f), p(.5f, .58f), p(.3f, .5f), p(.7f, .48f)).forEach { drawCircle(ink, 2.5.dp.toPx(), it) }
    }
}

/** A settings switch row helper: turning motion replays on shows the explainer once first. */
fun replaysToggle(explained: Boolean, on: Boolean, showExplainer: () -> Unit, set: (Boolean) -> Unit) {
    if (on && !explained) showExplainer() else set(on)
}

/** Keeps the TalkBack name of a decorative row's parts merged. */
internal fun Modifier.merged(): Modifier = semantics(mergeDescendants = true) { }
