package app.klabs.kinetry.ui.player

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.log.PlayerState
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.SheetTitle

/**
 * Asked when a workout is started while another, with logged sets, waits to be resumed: resume that
 * one, or discard it and go on. Dismissing it (Back) resumes, so nothing is lost by accident.
 */
@Composable
fun UnfinishedPrompt(other: PlayerState, onResume: () -> Unit, onDiscard: () -> Unit) {
    KtSheet(onResume) {
        SheetTitle(stringResource(R.string.unfinished_title), stringResource(R.string.unfinished_body, other.source.title))
        KtButton(stringResource(R.string.unfinished_resume), onResume, Modifier.fillMaxWidth(), tall = true)
        Spacer(Modifier.height(8.dp))
        DangerButton(stringResource(R.string.unfinished_discard), onDiscard)
    }
}
