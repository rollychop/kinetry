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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import app.klabs.kinetry.ui.camera.CameraCoachRoute
import app.klabs.kinetry.ui.camera.CameraSetCodec
import app.klabs.kinetry.ui.camera.CoachOrigin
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.log.CustomPlans
import app.klabs.kinetry.core.log.ExportFile
import app.klabs.kinetry.core.log.LogSet
import app.klabs.kinetry.core.log.Player
import app.klabs.kinetry.data.DateTicker
import app.klabs.kinetry.data.ImportMode
import app.klabs.kinetry.data.LogTransfer
import app.klabs.kinetry.data.Today
import app.klabs.kinetry.data.ImportOutcome
import app.klabs.kinetry.data.TrainingRepository
import app.klabs.kinetry.data.AppScope
import app.klabs.kinetry.data.ReplayStore
import app.klabs.kinetry.data.ReplayUsage
import app.klabs.kinetry.ui.replay.ReplayRoute
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import app.klabs.kinetry.ui.player.PlayerLaunch
import app.klabs.kinetry.ui.player.PlayerRoute
import app.klabs.kinetry.ui.screens.DataActions
import app.klabs.kinetry.ui.screens.PlanBuilderScreen
import app.klabs.kinetry.ui.screens.SessionDetailScreen
import app.klabs.kinetry.ui.screens.SessionEdits
import app.klabs.kinetry.ui.screens.disciplinesOf
import app.klabs.kinetry.ui.screens.sessionTitle
import kotlinx.coroutines.launch
import app.klabs.kinetry.core.training.WeightUnit
import app.klabs.kinetry.diet.DietRoutes
import app.klabs.kinetry.diet.FoodTodaySlot
import app.klabs.kinetry.diet.foodTabShown
import app.klabs.kinetry.diet.foodTodayCardShown
import app.klabs.kinetry.diet.deleteAllDietData
import app.klabs.kinetry.diet.dietGraph
import app.klabs.kinetry.diet.ui.DietViewModel
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.rememberToast
import androidx.lifecycle.viewmodel.compose.viewModel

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
    const val COACH = "coach/{id}/{from}?target={target}"
    const val PLAYER = "player/{kind}/{arg}/{day}"
    const val LOGGED = "logged/{id}"
    const val BUILDER = "builder/{id}"
    const val REPLAY = "replay/{id}"
    /** Settings → 3D view. */
    const val H3D_SETTINGS = "settings_3d"
    /** Debug builds only: Settings → Developer → Update simulator. */
    const val DEV_UPDATES = "dev_updates"

    /** Debug builds only: Settings → Developer → Sound lab (Real breath takes). */
    const val DEV_SOUND_LAB = "dev_sound_lab"

    val TOP = listOf(TODAY, DietRoutes.FOOD, LIBRARY, PROGRESS, PLANS)

    fun exercise(id: String) = "exercise/$id"
    fun plan(id: String) = "plan/$id"
    fun session(plan: String, day: Int) = "session/$plan/$day"
    fun licence(index: Int) = "licence/$index"
    fun logged(id: Long) = "logged/$id"
    fun builder(id: Long) = "builder/$id"
    fun replay(id: String) = "replay/$id"

    /** The camera coach for exercise [id]; [target] is the reps (or hold seconds) aimed for. */
    fun coach(id: String, from: CoachOrigin = CoachOrigin.STANDALONE, target: Int? = null) =
        "coach/$id/${from.name}" + (target?.takeIf { it > 0 }?.let { "?target=$it" } ?: "")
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

/** The exercise behind Today's "Check your squat with the camera" card. */
const val FORM_CHECK_EXERCISE = "squat"

/** True when the camera coach can coach [e] (camera-unsupported moves never show a way in). */
fun hasCoach(e: app.klabs.kinetry.core.content.Exercise): Boolean =
    e.camera?.let(app.klabs.kinetry.core.coach.Coaches::supports) == true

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
    /** The training log (tests pass one over an in-memory database). */
    training: TrainingRepository,
    nav: NavHostController = rememberNavController(),
    /** Changes the settings and returns once written: import and Delete all await it in AppScope (N9). */
    onSettingsNow: suspend ((AppSettings) -> AppSettings) -> Unit = { onSettings(it) },
    /** The motion replay files (the app's `no_backup/recordings`). */
    replays: ReplayStore? = null,
    /** The diet module's state (the Food tab, its Today card and Settings → Food and body). */
    diet: DietViewModel = viewModel(factory = DietViewModel.factory(LocalContext.current)),
) {
    val context = LocalContext.current
    val log = training
    // Once per process: replay files left by a set the app was killed in, or no longer referred to.
    LaunchedEffect(replays) { replays?.let { store -> sweepReplaysOnce(store, log) } }
    // Weigh-ins would also go to Health Connect when both settings are on (D3); built but off until the owner
    // approves (HealthConnectMapping.WEIGHT_WRITES), so no sink is set. The sink reads the latest settings.
    val settingsForSink by rememberUpdatedState(settings)
    if (app.klabs.kinetry.data.HealthConnectMapping.WEIGHT_WRITES) DisposableEffect(context) {
        val hc = app.klabs.kinetry.data.HealthConnectSync(context)
        app.klabs.kinetry.diet.DietContainer.weightSink = object : app.klabs.kinetry.diet.WeightSink {
            override suspend fun written(epochDay: Long, kg: Double) { runCatching { hc.writeWeightIfOn(epochDay, kg, settingsForSink) } }
            override suspend fun deleted(epochDay: Long) { runCatching { hc.deleteWeightIfOn(epochDay, settingsForSink) } }
        }
        onDispose { app.klabs.kinetry.diet.DietContainer.weightSink = null }
    }
    // Today and the time zone move on at midnight, on a date or time change and on travel.
    val day by remember(context) { DateTicker.today(context) }.collectAsStateWithLifecycle(Today.now())
    val today = day.date
    val zone = day.zone
    val scope = rememberCoroutineScope()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Routes.TODAY
    val reduce = Kt.reduceMotion
    val inMs = if (reduce) 120 else KtMotion.NAV_FADE_MS
    val outMs = if (reduce) 120 else 90

    val history by log.history.collectAsStateWithLifecycle(emptyList())
    val customs by log.customPlans.collectAsStateWithLifecycle(emptyList())
    val draftJson by log.draft.collectAsStateWithLifecycle(null)
    val disciplineOf = remember(repo) { { id: String -> repo.exercise(id)?.discipline } }
    val customPrograms = remember(customs) { customs.associate { it.programId to it.toProgram(disciplineOf) } }
    val programOf = remember(repo, customPrograms) { { id: String -> repo.program(id) ?: customPrograms[id] } }
    val doneInPlan = settings.activePlan?.let { a ->
        val from = a.start.atStartOfDay(zone).toInstant().toEpochMilli()
        history.count { it.planId == a.programId && it.startedAt >= from }
    } ?: 0

    fun goTop(r: String) {
        nav.navigate(r) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun play(l: PlayerLaunch) = nav.navigate(PlayerLaunch.route(l)) { launchSingleTop = true }
    fun playDay(info: SessionInfo) = play(PlayerLaunch.PlanDay(info.program.id, info.dayIndex))

    // The diet module follows the app's day and weight unit.
    // Only the two settings the root needs, so the root doesn't recompose on every diary change.
    // The diet setting is read after the app's, so until then the bar uses the app settings' copy of it (N1).
    val dietShowFood = foodTabShown(diet)
    val showFood = dietShowFood ?: settings.foodTabShown
    LaunchedEffect(dietShowFood) {
        if (dietShowFood != null && dietShowFood != settings.foodTabShown) onSettings { it.copy(foodTabShown = dietShowFood) }
    }
    val foodCardShown = foodTodayCardShown(diet)
    LaunchedEffect(today) { diet.setDay(today) }
    LaunchedEffect(settings.unit) { diet.setPounds(settings.unit == WeightUnit.LB) }
    // Back on Home with nothing in progress: a (throttled) update check (docs/release-checklist.md "In-app updates").
    val updates = app.klabs.kinetry.update.LocalUpdateState.current?.actions
    LaunchedEffect(route, updates) { if (route == Routes.TODAY) updates?.onHome() }
    val toast = rememberToast()
    val tabHidden = stringResource(R.string.food_tab_hidden)
    val items = listOfNotNull(
        BottomItem(Routes.TODAY, stringResource(R.string.nav_today), KtIcons.Today),
        if (showFood) BottomItem(DietRoutes.FOOD, stringResource(R.string.nav_food), KtIcons.Food) else null,
        BottomItem(Routes.LIBRARY, stringResource(R.string.nav_library), KtIcons.Library),
        BottomItem(Routes.PROGRESS, stringResource(R.string.nav_progress), KtIcons.Progress),
        BottomItem(Routes.PLANS, stringResource(R.string.nav_plans), KtIcons.Plans),
    )
    Box(Modifier.fillMaxSize()) {
    // The bar's height is consumed as an inset, so a tab's keyboard padding counts only the keyboard above it.
    val bar: (@Composable () -> Unit)? = if (route in Routes.TOP) ({ KtBottomBar(items, route) { goTop(it) } }) else null
    app.klabs.kinetry.ui.kit.KtBarFrame(bar, Modifier.background(Kt.colors.bg)) {
            NavHost(
                nav,
                startDestination = Routes.TODAY,
                enterTransition = { fadeIn(tween(inMs, easing = KtMotion.emphasizedDecelerate)) },
                exitTransition = { fadeOut(tween(outMs)) },
                popEnterTransition = { fadeIn(tween(inMs, easing = KtMotion.emphasizedDecelerate)) },
                popExitTransition = { fadeOut(tween(outMs)) },
            ) {
                composable(Routes.TODAY) {
                    val state = remember(repo, settings, today, programOf) { TodayModel.state(repo, settings, today, programOf) }
                    val small = history.size <= INLINE_HISTORY
                    val done = rememberOffMain(history, zone, inline = small) { LogModel.doneByDay(history, zone, disciplineOf) }
                    val week = remember(repo, settings, today, done, programOf) { LogModel.withDone(TodayModel.week(repo, settings, today, programOf), done) }
                    val next = remember(repo, settings.nextSession) { settings.nextSession.mapNotNull(repo::exercise) }
                    val names = DisciplineOrder.associateWith { disciplineLabel(it).lowercase() }
                    val last = history.firstOrNull()
                    // repo and names are keys too: after a language switch the insight is worked out again in the new language (N6).
                    val insight = rememberOffMain(last, history, settings.unit, today, zone, repo, names, inline = small) {
                        last?.let { LogModel.lastInsight(it, history, repo, today, settings.unit, zone) { d -> names.getValue(d) } }
                    }
                    // A draft whose session is already saved (its clear didn't land) isn't offered again (N2).
                    val draft = remember(draftJson, history) {
                        draftJson?.let(Player::fromJson)?.takeIf { d -> d.sets.isNotEmpty() && (d.uid.isEmpty() || history.none { it.uid == d.uid }) }
                    }
                    val info = state.session
                    val doneToday = history.firstOrNull { it.date(zone) == today && it.planId == info.program.id && it.planDay == info.dayIndex }
                    TodayScreen(
                        state, week, today,
                        onStartSession = ::playDay,
                        onQuickStart = { d -> onLibrary(LibraryQuery().withDiscipline(d)); goTop(Routes.LIBRARY) },
                        onFormCheck = { nav.navigate(Routes.coach(FORM_CHECK_EXERCISE)) },
                        onOpenPlan = { nav.navigate(Routes.plan(it)) },
                        onSettings = { nav.navigate(Routes.SETTINGS) },
                        nextSession = next,
                        onOpenExercise = { nav.navigate(Routes.exercise(it.id)) },
                        onClearNext = { onSettings { it.copy(nextSession = emptyList()) } },
                        onPickPlan = { goTop(Routes.PLANS) },
                        onOverview = { nav.navigate(Routes.session(it.program.id, it.dayIndex)) },
                        onStartNext = { play(PlayerLaunch.Next) },
                        log = TodayLog(
                            last = last, insight = insight, doneToday = doneToday, draft = draft, unit = settings.unit, zone = zone,
                            title = { s -> sessionTitle(s, repo, programOf) },
                            disciplines = { s -> disciplinesOf(s, repo) },
                            onOpenSession = { nav.navigate(Routes.logged(it)) },
                            onResume = { play(PlayerLaunch.Resume) },
                            onDiscardDraft = { scope.launch { log.clearDraft() } },
                        ),
                        foodCard = if (foodCardShown) ({
                            FoodTodaySlot(
                                diet,
                                onAdd = {
                                    val slot = diet.slotNow()
                                    diet.setSlot(slot)
                                    diet.setQuery("")
                                    nav.navigate(DietRoutes.search(slot)) { launchSingleTop = true }
                                },
                                onOpen = { goTop(DietRoutes.FOOD) },
                            )
                        }) else null,
                    )
                }
                dietGraph(
                    nav, diet,
                    onTabHidden = {
                        goTop(Routes.TODAY)
                        toast.show(tabHidden)
                    },
                    onLicences = { nav.navigate(Routes.LICENCES) },
                    onPlans = { goTop(Routes.PLANS) },
                    // No "Save weigh-ins to Health Connect" row: writing weight is off (HealthConnectMapping.WEIGHT_WRITES).
                    healthRow = null,
                )
                composable(Routes.LIBRARY) {
                    LibraryScreen(repo, library, onLibrary, onOpen = { nav.navigate(Routes.exercise(it.id)) })
                }
                composable(Routes.PROGRESS) {
                    val form by log.cameraForm.collectAsStateWithLifecycle(emptyList())
                    ProgressScreen(
                        history, repo, settings, today, programOf,
                        onStartSession = { playDay(TodayModel.state(repo, settings, today, programOf).session) },
                        onOpenSession = { nav.navigate(Routes.logged(it)) },
                        zone = zone,
                        cameraForm = form,
                    )
                }
                composable(Routes.PLANS) {
                    PlansScreen(
                        repo, settings.activePlan, today, onOpen = { nav.navigate(Routes.plan(it.id)) },
                        custom = customPrograms.values.toList(), onBuild = { nav.navigate(Routes.builder(0)) }, doneInPlan = doneInPlan,
                    )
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
                            history = history, unit = settings.unit, zone = zone,
                            onLogNow = { play(PlayerLaunch.Single(ex.id)) },
                            onCheckForm = if (hasCoach(ex)) { { nav.navigate(Routes.coach(ex.id)) } } else null,
                            video = if (settings.formVideos) {
                                app.klabs.kinetry.ui.video.FormVideoUi(
                                    id = settings.videos[ex.id],
                                    ask = settings.videoAsk,
                                    onSave = { v -> onSettings { s -> s.copy(videos = if (v == null) s.videos - ex.id else s.videos + (ex.id to v)) } },
                                    onDontAsk = { onSettings { it.copy(videoAsk = false) } },
                                )
                            } else null,
                        )
                    }
                }
                composable(Routes.PLAN, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
                    val p = programOf(e.arguments?.getString("id").orEmpty())
                    if (p != null) {
                        val defaultMask = if (settings.preferredDaysMask in 1..0x7F) settings.preferredDaysMask else TrainingDays.defaultFor(p.daysPerWeek).mask
                        val customId = CustomPlans.idOf(p.id)
                        PlanDetailScreen(
                            repo, p, settings.activePlan, today, defaultMask,
                            onBack = { nav.popBackStack() },
                            onStart = { plan -> onSettings { it.copy(activePlan = plan) } },
                            onStop = { onSettings { it.copy(activePlan = null) } },
                            onOpenSession = { day -> nav.navigate(Routes.session(p.id, day)) },
                            onEdit = customId?.let { id -> { nav.navigate(Routes.builder(id)) } },
                            onDelete = customId?.let { id ->
                                {
                                    nav.popBackStack()
                                    if (settings.activePlan?.programId == p.id) onSettings { it.copy(activePlan = null) }
                                    scope.launch { log.deleteCustomPlan(id) }
                                }
                            },
                            doneInPlan = if (settings.activePlan?.programId == p.id) doneInPlan else 0,
                        )
                    }
                }
                composable(
                    Routes.SESSION,
                    arguments = listOf(navArgument("plan") { type = NavType.StringType }, navArgument("day") { type = NavType.IntType }),
                ) { e ->
                    val p = programOf(e.arguments?.getString("plan").orEmpty())
                    if (p != null) {
                        val info = remember(p) { SessionInfo.of(repo, p, e.arguments?.getInt("day") ?: 0) }
                        val added = remember(repo, settings.nextSession) { settings.nextSession.mapNotNull(repo::exercise) }
                        SessionScreen(
                            info, onBack = { nav.popBackStack() }, onOpenExercise = { nav.navigate(Routes.exercise(it.id)) },
                            onStart = { playDay(info) },
                            added = added,
                            onRemoveAdded = { ex -> onSettings { s -> s.copy(nextSession = s.nextSession - ex.id) } },
                        )
                    }
                }
                composable(
                    Routes.PLAYER,
                    arguments = listOf(
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("arg") { type = NavType.StringType },
                        navArgument("day") { type = NavType.IntType },
                    ),
                ) { e ->
                    val launch = remember(e) {
                        PlayerLaunch.from(e.arguments?.getString("kind"), e.arguments?.getString("arg"), e.arguments?.getInt("day") ?: 0)
                    }
                    val cameraJson by e.savedStateHandle.getStateFlow<String?>(CameraSetCodec.KEY, null).collectAsStateWithLifecycle()
                    PlayerRoute(
                        launch, repo, settings, onSettings, log,
                        onClose = { nav.popBackStack() },
                        onCamera = { id, target -> nav.navigate(Routes.coach(id, CoachOrigin.PLAYER, target)) { launchSingleTop = true } },
                        cameraSet = cameraJson,
                        onCameraSetUsed = { e.savedStateHandle[CameraSetCodec.KEY] = null },
                    )
                }
                composable(Routes.LOGGED, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                    val id = e.arguments?.getLong("id") ?: 0L
                    val session by remember(id) { log.session(id) }.collectAsStateWithLifecycle(null)
                    val s = session
                    if (s != null) {
                        // The sets' replays whose files are here, read once per change of the session (S9).
                        val replayIds by produceState(emptyMap<Long, String>(), s.sets.map { it.id }, replays) {
                            value = replays?.let { store ->
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        val here = store.ids()
                                        log.recordingsForSession(s.id).filterValues { it in here }
                                    }
                                }.getOrNull()
                            }.orEmpty()
                        }
                        SessionDetailScreen(
                            s, repo, settings, programOf, onBack = { nav.popBackStack() },
                            replays = replayIds,
                            onReplay = { id -> nav.navigate(Routes.replay(id)) },
                            edits = object : SessionEdits {
                                override fun updateSet(set: LogSet) { scope.launch { log.updateSet(s.id, set) } }
                                override fun deleteSet(set: LogSet) { scope.launch { log.deleteSet(set.id) } }
                                override fun restoreSet(set: LogSet) { scope.launch { log.restoreSet(s.id, set) } }
                                override fun deleteSession() {
                                    nav.popBackStack()
                                    scope.launch { log.deleteSession(s.id) }
                                }
                            },
                            zone = zone,
                        )
                    }
                }
                composable(Routes.BUILDER, arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                    val id = e.arguments?.getLong("id") ?: 0L
                    val initial = customs.firstOrNull { it.id == id }
                    if (id == 0L || initial != null) {
                        PlanBuilderScreen(
                            initial, repo, settings.defaultRestSec,
                            onSave = { p ->
                                scope.launch { log.saveCustomPlan(p, System.currentTimeMillis()) }
                                nav.popBackStack()
                            },
                            onBack = { nav.popBackStack() },
                            onDelete = initial?.let { plan ->
                                {
                                    if (settings.activePlan?.programId == plan.programId) onSettings { it.copy(activePlan = null) }
                                    nav.popBackStack(Routes.PLANS, inclusive = false)
                                    scope.launch { log.deleteCustomPlan(plan.id) }
                                }
                            },
                        )
                    }
                }
                composable(Routes.SETTINGS) {
                    val settingsNow by rememberUpdatedState(settings)
                    val transfer = remember(log, repo) {
                        LogTransfer(
                            log, onSettingsNow, isBuiltIn = { repo.program(it) != null },
                            dietExport = { app.klabs.kinetry.diet.exportDietData(context) },
                            dietImport = { section, replace ->
                                app.klabs.kinetry.diet.importDietData(context, section, replace)?.let {
                                    app.klabs.kinetry.data.DietImported(true, it.entries, it.weighIns, it.measurements, it.skipped + if (it.profileSkipped) 1 else 0)
                                } ?: app.klabs.kinetry.data.DietImported(ok = false)
                            },
                        )
                    }
                    val data = remember(transfer, history.size) {
                        object : DataActions {
                            override suspend fun exportJson(out: java.io.OutputStream) =
                                transfer.writeJson(out, settingsNow.activePlan, System.currentTimeMillis())

                            override suspend fun exportCsv(out: java.io.OutputStream) =
                                transfer.writeCsv(out) { repo.exercise(it)?.name ?: it }

                            // The active plan follows the import (a custom one by its id here), and a
                            // custom one that Replace or Delete all removed is cleared.
                            override suspend fun import(file: ExportFile, mode: ImportMode): ImportOutcome = transfer.import(file, mode)

                            override suspend fun deleteAll() {
                                transfer.deleteAll()
                                // Delete all data includes the diet data (docs/diet-plan.md §2.10).
                                AppScope.async(Dispatchers.IO) { deleteAllDietData(context) }.await()
                            }

                            override val sessionCount: Int = history.size

                            override suspend fun replayUsage(): ReplayUsage? = replays?.let { store ->
                                withContext(Dispatchers.IO) {
                                    sweepReplaysNow(store, log)
                                    store.usage()
                                }
                            }

                            override suspend fun deleteReplays() {
                                AppScope.async(Dispatchers.IO) { log.deleteAllReplays() }.await()
                            }
                        }
                    }
                    val cueSampler = remember {
                        val cues = app.klabs.kinetry.data.AppContainer.get(context).cues
                        object : app.klabs.kinetry.ui.screens.CueSampler {
                            override fun hold() = cues.acquireSounds()
                            override fun release() = cues.releaseSounds()
                            override fun play(percent: Int) = cues.sample(percent / 100f)
                        }
                    }
                    SettingsScreen(
                        settings, BuildConfig.VERSION_NAME, onSettings,
                        onBack = { nav.popBackStack() },
                        onLicences = { nav.navigate(Routes.LICENCES) },
                        onMoreApps = { nav.navigate(Routes.MORE_APPS) },
                        data = data,
                        onDiet = { nav.navigate(DietRoutes.SETTINGS) },
                        on3d = { nav.navigate(Routes.H3D_SETTINGS) },
                        onUpdateSimulator = if (BuildConfig.DEBUG) ({ nav.navigate(Routes.DEV_UPDATES) }) else null,
                        onSoundLab = if (BuildConfig.DEBUG) ({ nav.navigate(Routes.DEV_SOUND_LAB) }) else null,
                        cueSampler = cueSampler,
                    )
                }
                composable(Routes.H3D_SETTINGS) {
                    app.klabs.kinetry.human3d.Human3dSettingsScreen(onBack = { nav.popBackStack() })
                }
                if (BuildConfig.DEBUG) {
                    composable(Routes.DEV_UPDATES) { app.klabs.kinetry.update.UpdateSimulatorScreen(onBack = { nav.popBackStack() }) }
                    composable(Routes.DEV_SOUND_LAB) {
                        app.klabs.kinetry.audio.SoundLabScreen(
                            onBack = { nav.popBackStack() },
                            pace0 = app.klabs.kinetry.core.cue.BreathPace.decode(settings.breathPace),
                        )
                    }
                }
                composable(Routes.LICENCES) {
                    LicencesScreen(onBack = { nav.popBackStack() }, onRead = { nav.navigate(Routes.licence(it)) })
                }
                composable(Routes.LICENCE_TEXT, arguments = listOf(navArgument("index") { type = NavType.IntType })) { e ->
                    val comp = Licences.all.getOrNull(e.arguments?.getInt("index") ?: -1)
                    if (comp != null) {
                        val text = remember(comp) { readAsset(context, comp.asset) }
                        val facts = listOfNotNull(
                            comp.version?.let { stringResource(R.string.licences_reader_version) to it },
                            stringResource(R.string.licences_reader_licence) to comp.licence.label,
                            stringResource(R.string.licences_reader_source) to comp.source,
                        )
                        LicenceReaderScreen(
                            comp.name, text, onBack = { nav.popBackStack() },
                            licence = comp.licence.label, notice = comp.notice, facts = facts,
                        )
                    }
                }
                composable(
                    Routes.COACH,
                    arguments = listOf(
                        navArgument("id") { type = NavType.StringType },
                        navArgument("from") { type = NavType.StringType },
                        navArgument("target") { type = NavType.IntType; defaultValue = -1 },
                    ),
                ) { e ->
                    val ex = repo.exercise(e.arguments?.getString("id").orEmpty())
                    val origin = CoachOrigin.entries.firstOrNull { it.name == e.arguments?.getString("from") } ?: CoachOrigin.STANDALONE
                    val target = e.arguments?.getInt("target")?.takeIf { it > 0 }
                    if (ex != null && hasCoach(ex)) {
                        CameraCoachRoute(
                            ex, origin, target, settings, onSettings, log,
                            onClose = { nav.popBackStack() },
                            onManual = {
                                nav.popBackStack()
                                if (origin == CoachOrigin.STANDALONE) play(PlayerLaunch.Single(ex.id))
                            },
                            onPlayerSet = { set ->
                                nav.previousBackStackEntry?.savedStateHandle?.set(CameraSetCodec.KEY, CameraSetCodec.encode(set, ex.id))
                                nav.popBackStack()
                            },
                            onWatchReplay = { id -> nav.navigate(Routes.replay(id)) { launchSingleTop = true } },
                        )
                    }
                }
                composable(Routes.REPLAY, arguments = listOf(navArgument("id") { type = NavType.StringType })) { e ->
                    val id = e.arguments?.getString("id").orEmpty()
                    val store = replays
                    if (store != null && ReplayStore.valid(id)) {
                        ReplayRoute(id, repo, store, log, mirrorPreference = settings.cameraMirror, onBack = { nav.popBackStack() })
                    }
                }
                composable(Routes.MORE_APPS) {
                    MoreAppsScreen(onBack = { nav.popBackStack() }, onOpen = { openStore(context, it) })
                }
            }
    }
    // Above the keyboard while it is up (88dp clears the bottom bar otherwise).
    KtToastHost(toast, Modifier.align(androidx.compose.ui.Alignment.BottomCenter).imePadding().padding(bottom = 88.dp))
    }
}

private val swept = java.util.concurrent.atomic.AtomicBoolean(false)

/** Tidies the replay folder once per process ([ReplayStore.sweep]), off the main thread, in [AppScope]. */
private fun sweepReplaysOnce(store: ReplayStore, log: TrainingRepository) {
    if (!swept.compareAndSet(false, true)) return
    AppScope.launch(Dispatchers.IO) { runCatching { sweepReplaysNow(store, log) } }
}

/** Sweeps the replay folder now (blocking file work: call it on an I/O thread). */
suspend fun sweepReplaysNow(store: ReplayStore, log: TrainingRepository) {
    val referenced = log.recordingIds() + ReplayStore.idsIn(log.draftNow())
    store.sweep(referenced)
}
