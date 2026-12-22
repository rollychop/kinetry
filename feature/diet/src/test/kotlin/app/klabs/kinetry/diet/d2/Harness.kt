package app.klabs.kinetry.diet.d2

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.dietGraph
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import org.robolectric.Shadows.shadowOf

/** The diet screens in their own NavHost, as the app registers them. */
@Composable
fun DietHarness(vm: DietViewModel, start: String = DietRoutes.FOOD, onNav: (NavHostController) -> Unit = {}) {
    val nav = rememberNavController()
    onNav(nav)
    KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) {
        NavHost(nav, startDestination = start) { dietGraph(nav, vm, onTabHidden = {}, onLicences = {}) }
    }
}

@Composable
fun Themed(content: @Composable () -> Unit) {
    KinetryTheme(darkTheme = false, reduceMotion = ReduceMotionChoice.ON) { content() }
}

/** Waits (real time, idling the main looper) until [cond] holds. */
fun awaitTrue(timeoutMs: Long = 5_000, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        if (cond()) return
        Thread.sleep(20)
    }
    error("condition not met in $timeoutMs ms")
}

/** Every text, content description and field text in the (unmerged) semantics tree. */
fun ComposeContentTestRule.allText(): List<String> {
    val out = mutableListOf<String>()
    fun walk(n: SemanticsNode) {
        n.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
        n.config.getOrNull(SemanticsProperties.EditableText)?.let { out += it.text }
        n.config.getOrNull(SemanticsProperties.StateDescription)?.let { out += it }
        n.children.forEach(::walk)
    }
    walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
    return out
}
