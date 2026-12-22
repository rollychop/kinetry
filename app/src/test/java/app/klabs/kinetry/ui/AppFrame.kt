package app.klabs.kinetry.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.klabs.kinetry.R
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.ui.kit.BottomItem
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.KtIcons

/** The app's five bottom-bar destinations, as KinetryApp shows them with the Food tab on. */
@Composable
fun appBarItems(food: Boolean = true): List<BottomItem<String>> = listOfNotNull(
    BottomItem(Routes.TODAY, stringResource(R.string.nav_today), KtIcons.Today),
    if (food) BottomItem(DietRoutes.FOOD, stringResource(R.string.nav_food), KtIcons.Food) else null,
    BottomItem(Routes.LIBRARY, stringResource(R.string.nav_library), KtIcons.Library),
    BottomItem(Routes.PROGRESS, stringResource(R.string.nav_progress), KtIcons.Progress),
    BottomItem(Routes.PLANS, stringResource(R.string.nav_plans), KtIcons.Plans),
)

/** A screen above the bottom bar, for screenshots. */
@Composable
fun AppFrame(route: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        KtBottomBar(appBarItems(), route) {}
    }
}
