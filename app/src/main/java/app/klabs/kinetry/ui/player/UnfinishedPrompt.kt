package app.klabs.kinetry.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.ui.kit.ANNOTATION_SEP
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.theme.Kt

/**
 * Asked when a workout is started while another, with logged sets, waits to be resumed. A kit sheet:
 * the waiting workout's set count as its annotation, Resume as the one accent action, and a Ghost
 * Discard that asks once (Info icon, words, the error-outlined button) before anything goes.
 * Dismissing it (Back) resumes, so nothing is lost by accident.
 */
@Composable
fun UnfinishedPrompt(other: PlayerState, onResume: () -> Unit, onDiscard: () -> Unit, initialConfirm: Boolean = false) {
    val c = Kt.colors
    var confirm by rememberSaveable { mutableStateOf(initialConfirm) }
    KtSheet(onResume) {
        val sets = pluralStringResource(R.plurals.set_count, other.sets.size, other.sets.size)
        SheetTitle(
            stringResource(R.string.unfinished_title),
            stringResource(R.string.unfinished_body, other.source.title),
            annotation = stringResource(R.string.today_unfinished) + ANNOTATION_SEP + sets,
        )
        if (confirm) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Info, null, tint = c.error, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.unfinished_discard_title), style = Kt.type.titleS, color = c.ink)
                }
                Text(stringResource(R.string.unfinished_discard_body), style = Kt.type.bodyS, color = c.inkMuted)
                DangerButton(stringResource(R.string.unfinished_discard_confirm), onDiscard)
                KtButton(stringResource(R.string.finish_keep), { confirm = false }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
            }
        } else {
            KtButton(stringResource(R.string.unfinished_resume), onResume, Modifier.fillMaxWidth(), icon = KtIcons.Play, tall = true)
            Spacer(Modifier.height(4.dp))
            KtButton(stringResource(R.string.unfinished_discard), { confirm = true }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, tall = true)
        }
    }
}
