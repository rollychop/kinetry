package app.klabs.kinetry.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.klabs.kinetry.BuildConfig
import app.klabs.kinetry.R
import app.klabs.kinetry.core.content.ContentRepository
import app.klabs.kinetry.core.training.TrainingDays
import app.klabs.kinetry.data.AppSettings
import app.klabs.kinetry.ui.kit.BottomItem
import app.klabs.kinetry.ui.kit.KtBottomBar
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.screens.CameraSetupScreen
import app.klabs.kinetry.ui.screens.LicenceReaderScreen
import app.klabs.kinetry.ui.screens.ExerciseDetailScreen
import app.klabs.kinetry.ui.screens.LibraryScreen
import app.klabs.kinetry.ui.screens.LicencesScreen
import app.klabs.kinetry.ui.screens.MoreAppsScreen
import app.klabs.kinetry.ui.screens.PlanDetailScreen
import app.klabs.kinetry.ui.screens.PlansScreen
import app.klabs.kinetry.ui.screens.ProgressScreen
import app.klabs.kinetry.ui.screens.SessionScreen
import app.klabs.kinetry.ui.screens.SettingsScreen
import app.klabs.kinetry.ui.screens.TodayScreen
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtMotion
import java.time.LocalDate

/** Routes. */
object Routes {
    const val TODAY = "today"
    const val LIBRARY = "library"
    const val PROGRESS = "progress"
    const val PLANS = "plans"
    const val EXERCISE = "exercise/{id}"
    const val PLAN = "plan/{id}"
    const val SESSION = "session/{plan}/{day}"
    const val SETTINGS = "settings"
    const val LICENCES = "licences"
    const val MORE_APPS = "more_apps"
    const val LICENCE_TEXT = "licence/{index}"
    const val CAMERA_SETUP = "camera_setup"

    val TOP = listOf(TODAY, LIBRARY, PROGRESS, PLANS)

    fun exercise(id: String) = "exercise/$id"
    fun plan(id: String) = "plan/$id"
    fun session(plan: String, day: Int) = "session/$plan/$day"
    fun licence(index: Int) = "licence/$index"
}

/** Opens a Play Store page: the store app if there is one, else the web page. Needs no network permission. */
fun openStore(context: Context, packageId: String) {
    fun go(uri: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
    go("market://details?id=$packageId") || go("https://play.google.com/store/apps/details?id=$packageId")
}

private fun readAsset(context: Context, path: String): String =
    runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")

/** The app after first run: bottom bar and the navigation graph. */
@Composable
fun KinetryApp(
    repo: ContentRepository,
    settings: AppSettings,
    library: LibraryQuery,
    onLibrary: (LibraryQuery) -> Unit,
    onSettings: ((AppSettings) -> AppSettings) -> Unit,
    nav: NavHostController = rememberNavController(),
) {
    val context = LocalContext.current
    val today = remember { LocalDate.now() }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Routes.TODAY
    val reduce = Kt.reduceMotion
    val inMs = if (reduce) 120 else KtMotion.NAV_FADE_MS
    val outMs = if (reduce) 120 else 90

    fun goTop(r: String) {
        nav.navigate(r) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val items = listOf(
        BottomItem(Routes.TODAY, stringResource(R.string.nav_today), KtIcons.Today),
        BottomItem(Routes.LIBRARY, stringResource(R.string.nav_library), KtIcons.Library),
        BottomItem(Routes.PROGRESS, stringResource(R.string.nav_progress), KtIcons.Progress),
        BottomItem(Routes.PLANS, stringResource(R.string.nav_plans), KtIcons.Plans),
    )
    Column(Modifier.fillMaxSize().background(Kt.colors.bg)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            NavHost(
                nav,
                startDestination = Routes.TODAY,
                enterTransition = { fadeIn(tween(inMs, easing = KtMotion.emphasizedDecelerate)) },
                exitTransition = { fadeOut(tween(outMs)) },
                popEnterTransition = { fadeIn(tween(inMs, easing = KtMotion.emphasizedDecelerate)) },
                popExitTransition = { fadeOut(tween(outMs)) },
            ) {
                composable(Routes.TODAY) {
                    val state = remember(repo, settings, today) { TodayModel.state(repo, settings, today) }
                    val week = remember(repo, settings, today) { TodayModel.week(repo, settings, today) }
                    val next = remember(repo, settings.nextSession) { settings.nextSession.mapNotNull(repo::exercise) }
                    TodayScreen(
                        state, week, today,
                        onStartSession = { nav.navigate(Routes.session(it.program.id, it.dayIndex)) },
                        onQuickStart = { d -> onLibrary(LibraryQuery().withDiscipline(d)); goTop(Routes.LIBRARY) },
                        onFormCheck = { nav.navigate(Routes.CAMERA_SETUP) },
                        onOpenPlan = { nav.navigate(Routes.plan(it)) },
                        onSettings = { nav.navigate(Routes.SETTINGS) },
                        nextSession = next,
                        onOpenExercise = { nav.navigate(Routes.exercise(it.id)) },
                        onClearNext = { onSettings { it.copy(nextSession = emptyList()) } },
                        onPickPlan = { goTop(Routes.PLANS) },
                    )
                }
                composable(Routes.LIBRARY) {
                    LibraryScreen(repo, library, onLibrary, onOpen = { nav.navigate(Routes.exercise(it.id)) })
                }
                composable(Routes.PROGRESS) {
                    ProgressScreen(onStartSession = {
                        val s = TodayModel.state(repo, settings, today).session
                        nav.navigate(Routes.session(s.program.id, s.dayIndex))
                    })
                }
                composable(Routes.PLANS) {
                    PlansScreen(repo, settings.activePlan, today, onOpen = { nav.navigate(Routes.plan(it.id)) })
                }
                composable(Routes.EXERCISE, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
                    val ex = repo.exercise(e.arguments?.getString("id").orEmpty())
                    if (ex != null) {
                        ExerciseDetailScreen(
                            ex, ex.alternativeId?.let(repo::exercise),
                            onBack = { nav.popBackStack() },
                            inNextSession = ex.id in settings.nextSession,
                            onToggleNext = {
                                onSettings { s ->
                                    s.copy(nextSession = if (ex.id in s.nextSession) s.nextSession - ex.id else s.nextSession + ex.id)
                                }
                            },
                            onOpenExercise = { nav.navigate(Routes.exercise(it.id)) },
                        )
                    }
                }
                composable(Routes.PLAN, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
                    val p = repo.program(e.arguments?.getString("id").orEmpty())
                    if (p != null) {
                        val defaultMask = if (settings.preferredDaysMask in 1..0x7F) settings.preferredDaysMask else TrainingDays.defaultFor(p.daysPerWeek).mask
                        PlanDetailScreen(
                            repo, p, settings.activePlan, today, defaultMask,
                            onBack = { nav.popBackStack() },
                            onStart = { plan -> onSettings { it.copy(activePlan = plan) } },
                            onStop = { onSettings { it.copy(activePlan = null) } },
                            onOpenSession = { day -> nav.navigate(Routes.session(p.id, day)) },
                        )
                    }
                }
                composable(
                    Routes.SESSION,
                    arguments = listOf(navArgument("plan") { type = NavType.StringType }, navArgument("day") { type = NavType.IntType }),
                ) { e ->
                    val p = repo.program(e.arguments?.getString("plan").orEmpty())
                    if (p != null) {
                        val info = remember(p.id) { SessionInfo.of(repo, p, e.arguments?.getInt("day") ?: 0) }
                        SessionScreen(info, onBack = { nav.popBackStack() }, onOpenExercise = { nav.navigate(Routes.exercise(it.id)) })
                    }
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        settings, BuildConfig.VERSION_NAME, onSettings,
                        onBack = { nav.popBackStack() },
                        onLicences = { nav.navigate(Routes.LICENCES) },
                        onMoreApps = { nav.navigate(Routes.MORE_APPS) },
                    )
                }
                composable(Routes.LICENCES) {
                    LicencesScreen(onBack = { nav.popBackStack() }, onReadFont = { nav.navigate(Routes.licence(it)) })
                }
                composable(Routes.LICENCE_TEXT, arguments = listOf(navArgument("index") { type = NavType.IntType })) { e ->
                    val font = Licences.fonts.getOrNull(e.arguments?.getInt("index") ?: -1)
                    if (font != null) {
                        val text = remember(font) { font.asset?.let { readAsset(context, it) }.orEmpty() }
                        LicenceReaderScreen(font.name, text, onBack = { nav.popBackStack() })
                    }
                }
                composable(Routes.CAMERA_SETUP) {
                    CameraSetupScreen(repo.exercise("squat"), onBack = { nav.popBackStack() })
                }
                composable(Routes.MORE_APPS) {
                    MoreAppsScreen(onBack = { nav.popBackStack() }, onOpen = { openStore(context, it) })
                }
            }
        }
        if (route in Routes.TOP) {
            KtBottomBar(items, route) { goTop(it) }
        }
    }
}
