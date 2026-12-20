package app.klabs.kinetry.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.R
import app.klabs.kinetry.core.training.Units
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.PillStepper
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.WeightRuler
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.weightText

/**
 * Changes one logged set: weight on the ruler and reps on the stepper, or the time for a hold or
 * interval. Delete sits under Save; the caller offers Undo.
 * @param reps null for a timed set (then [seconds] is edited).
 */
@Composable
fun SetEditSheet(
    title: String,
    annotation: String,
    weightKg: Double?,
    reps: Int?,
    seconds: Int?,
    settings: AppSettings,
    onSave: (weightKg: Double?, reps: Int?, seconds: Int?) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Kt.colors
    val unit = settings.unit
    var weight by remember { mutableStateOf(weightKg) }
    var r by remember { mutableIntStateOf(reps ?: 0) }
    var sec by remember { mutableIntStateOf(seconds ?: 0) }
    KtSheet(onDismiss) {
        SheetTitle(title, annotation = annotation.takeIf { it.isNotBlank() })
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val w = weight
            if (w != null) {
                val label = stringResource(R.string.player_weight)
                Text(weightText(w, unit), style = Kt.type.numeralM, color = c.ink, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                WeightRuler(
                    value = Units.fromKg(w, unit), increment = settings.plateIncrement,
                    onChange = { weight = Units.toKg(it, unit) }, readout = weightText(w, unit), description = label, stepLabel = label.lowercase(),
                )
            }
            if (reps != null) {
                PillStepper(
                    r, { r = it }, 0..200, pluralStringResource(R.plurals.player_reps_count, r, r),
                    stringResource(R.string.player_reps).lowercase(), caption = stringResource(R.string.player_reps),
                )
            } else {
                PillStepper(
                    sec, { sec = it }, 0..3600, stringResource(R.string.player_time_left, clock(sec * 1000L)),
                    stringResource(R.string.player_seconds_name), step = 5, shown = clock(sec * 1000L), caption = stringResource(R.string.player_time),
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        KtButton(
            stringResource(R.string.common_save),
            { if (reps != null) onSave(weight, r, null) else onSave(null, null, sec) },
            Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined, tall = true,
        )
        Spacer(Modifier.height(4.dp))
        KtButton(stringResource(R.string.player_delete_set), onDelete, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost, icon = Icons.Filled.Delete, tall = true)
    }
}
