package app.klabs.kinetry.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.core.content.Discipline
import app.klabs.kinetry.designsystem.R

/* Discipline names. Here, not in :app's Labels.kt, because the kit's discipline marker shows them. */

@StringRes
fun disciplineRes(d: Discipline): Int = when (d) {
    Discipline.STRENGTH -> R.string.discipline_strength
    Discipline.YOGA -> R.string.discipline_yoga
    Discipline.MOBILITY -> R.string.discipline_mobility
    Discipline.CARDIO -> R.string.discipline_cardio
}

@Composable
fun disciplineLabel(d: Discipline): String = stringResource(disciplineRes(d))
