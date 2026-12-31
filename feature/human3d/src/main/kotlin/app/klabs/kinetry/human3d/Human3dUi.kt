package app.klabs.kinetry.human3d

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.packs.ContentIndex
import app.klabs.kinetry.core.human3d.Human3dPackException
import app.klabs.kinetry.core.human3d.KMeshFormatException
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.OrbitCamera
import app.klabs.kinetry.core.render3d.TextureFormatException
import app.klabs.kinetry.core.render3d.ViewerController
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtChip
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtRow
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * The detail screen's top tile (M2): a Drawing | 3D switch over either the existing 2D drawing ([drawing]) or the 3D
 * view. With automatic downloads on (the default) the body the app preselects downloads by itself on a new install
 * (D2, Rohit: no Get 3D tap), and the files arrive and update by themselves (P1): the 3D card shows only progress, a
 * wait reason, Try again after a failure or Download after a Cancel, always with the body to change. With them off,
 * the setup card asks for a Download tap. A move whose own file isn't here yet keeps the drawing with one line (M1).
 * Exercises without a 3D move, phones without GLES 3 and builds without pinned packs show only the drawing.
 */
@Composable
fun Human3dHeader(
    exerciseName: String,
    archetype: String?,
    /** The exercise uses a weight; the view says so when its move holds none (the dumbbell moves draw one). */
    withoutWeight: Boolean,
    modifier: Modifier = Modifier,
    /** The exercise's id: M3 moves play by id (lunges, push-ups, curls, walk, jog ...); the squat family also by archetype. */
    exerciseId: String? = null,
    source: BodyPackSource? = null,
    store: H3dSettingsSource? = null,
    /** Tests: force GLES 3 support on or off. */
    gles3: Boolean? = null,
    /** Tests: open the full-screen viewer at once. */
    fullScreenOpen: Boolean = false,
    /** The exercise's main and helper muscle tags with their plain names (the legend in Muscles mode, M4). */
    primaryMuscles: List<Pair<Muscle, String>> = emptyList(),
    secondaryMuscles: List<Pair<Muscle, String>> = emptyList(),
    /** Tests: open in Muscles mode. */
    musclesOpen: Boolean = false,
    drawing: @Composable (Modifier) -> Unit,
) {
    val context = LocalContext.current
    val src = source ?: Human3dTestHooks.source ?: remember { Human3dPacks.get(context) }
    // packs P2: the move is data in the content index (its baked file is read when the view opens, for the body and
    // LOD it shows); not listed: the drawing stays
    val ref = remember(src, exerciseId, archetype) { src.moveFor(exerciseId, archetype) }
    if (ref == null) { drawing(modifier); return }
    val st = store ?: Human3dTestHooks.settings ?: remember { Human3dSettingsStore.get(context) }
    val settingsFlow = remember(st) { st.settings }
    val settings by settingsFlow.collectAsStateWithLifecycle(initialValue = (settingsFlow as? StateFlow<Human3dSettings>)?.value)
    val progressFlow: Flow<H3dProgress> = remember(src) { src.progress() }
    val progress by progressFlow.collectAsStateWithLifecycle(initialValue = H3dProgress(H3dProgress.State.IDLE))
    val hasGl = gles3 ?: Human3dTestHooks.gles3 ?: remember { Human3d.gles3(context) }
    var failed by remember { mutableStateOf(Human3d.failedThisSession) }
    var picked by rememberSaveable { mutableStateOf<Body?>(null) }
    // the installed files failed to load and were removed (F2): the setup card says so
    var loadError by remember { mutableStateOf<H3dError?>(null) }
    val scope = rememberCoroutineScope()
    // read installed.json off the main thread before the tile asks (S5)
    LaunchedEffect(src) { if (src is Human3dPacks) withContext(Dispatchers.IO) { src.prime() } }
    val s = settings
    if (s == null) { drawing(modifier); return }
    val tile = tileFor(s, picked, hasGl, failed, src.available(), src::installed, src::downloadBytes, progress, loadError, src.dataSaverOn(), src.heldForTap())
    // D2: the body isn't here and nothing fetches it yet: choose the preselected one (if none was) and queue it now
    LaunchedEffect(tile is H3dTile.Starting, (tile as? H3dTile.Starting)?.body) {
        val t = tile as? H3dTile.Starting ?: return@LaunchedEffect
        if (s.body == null) st.update { it.copy(body = it.body ?: t.body) }
        withContext(Dispatchers.IO) { runCatching { src.ensureAuto(s.copy(body = s.body ?: t.body), manual = false) } }
    }
    // a body picked on a card is the body from now on: the new one downloads (the one in use stays until it is in)
    val switchBody: (Body) -> Unit = { b ->
        picked = b
        scope.launch { st.update { it.copy(body = b) } }
        src.download(b, s.wifiOnly, mobileDataOnce = false)
    }
    if (tile is H3dTile.Unavailable && !tile.failed) { drawing(modifier); return }
    var show3d by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val glFailed = tile is H3dTile.Unavailable
    val view3d = !glFailed && (show3d ?: (s.prefer3d && tile is H3dTile.Ready))
    val margin = screenMargin()
    Column(modifier) {
        KtSegmented(
            listOf(false to stringResource(R.string.h3d_tab_drawing), true to stringResource(R.string.h3d_tab_3d)),
            view3d,
            { v ->
                // GL failed: nothing to switch to on this phone this session; the note below says why
                if (!glFailed) {
                    show3d = v
                    scope.launch { st.update { it.copy(prefer3d = v) } }
                }
            },
            Modifier.padding(start = margin, end = margin, bottom = 12.dp),
            role = Role.Tab,
            // GL failed: the 3D segment is greyed and can't be picked (UI 14 nit)
            disabledOptions = if (glFailed) setOf(true) else emptySet(),
        )
        if (glFailed) {
            // Drawing stays selected, with the reason right under it (UI 14)
            drawing(Modifier)
            Text(
                stringResource(R.string.h3d_unavailable), style = Kt.type.bodyS, color = Kt.colors.inkMuted,
                modifier = Modifier.padding(start = margin, end = margin, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else if (!view3d) {
            drawing(Modifier)
        } else when (tile) {
            is H3dTile.Unavailable -> drawing(Modifier)
            is H3dTile.Setup -> SetupCard(
                tile,
                // P1: the muscles pack follows the body by itself, so its size is named too, unless it is here (R-S2)
                extraBytes = if (tile.auto && !src.musclesInstalled(tile.body)) src.musclesBytes(tile.body) ?: 0L else 0L,
                onPick = { b ->
                    picked = b
                    // a body already chosen: the pick is the body from now on (the tap below downloads it)
                    if (s.body != null) scope.launch { st.update { it.copy(body = b) } }
                },
                onDownload = { body, wifi ->
                    picked = body
                    loadError = null
                    scope.launch { st.update { it.copy(body = body, wifiOnly = wifi, prefer3d = true) } }
                    src.download(body, wifi, mobileDataOnce = false)
                },
                onWifi = { wifi -> scope.launch { st.update { it.copy(wifiOnly = wifi) } } },
                onNotNow = {
                    show3d = false
                    scope.launch { st.update { it.copy(prefer3d = false) } }
                },
            )
            is H3dTile.Starting -> ProgressCard(
                waiting = null, body = tile.body, done = 0, total = tile.bytes ?: 0, onMobileData = null, onCancel = { src.cancel() },
                starting = true, onBody = switchBody,
            )
            is H3dTile.Waiting -> {
                // Wi-Fi only holds it: offer mobile data once; no network, a retry's backoff or low storage: no button
                val wait = tile.wait ?: if (tile.wifiOnly) H3dWait.WIFI else H3dWait.CONNECTION
                ProgressCard(
                    waiting = wait, body = tile.body, done = 0, total = tile.bytes ?: 0,
                    onMobileData = if (wait == H3dWait.WIFI) ({ src.download(tile.body, wifiOnly = true, mobileDataOnce = true) }) else null,
                    onCancel = { src.cancel() },
                    dataSaver = tile.dataSaver,
                    onBody = switchBody,
                )
            }
            is H3dTile.Downloading -> ProgressCard(
                waiting = null, body = tile.body, done = tile.done, total = tile.total, onMobileData = null, onCancel = { src.cancel() },
                onBody = switchBody,
            )
            is H3dTile.Ready -> Viewer3dCard(
                exerciseName, ref, tile.body, s, src, progress, withoutWeight && ref.props.isEmpty(), fullScreenOpen, drawing,
                primaryMuscles, secondaryMuscles, musclesOpen,
                onGlFailed = {
                    Human3d.failedThisSession = true
                    failed = true
                },
                onPackFailed = {
                    // the files on the phone are bad (a pin, zip or format error): remove them and ask again
                    scope.launch {
                        runCatching { src.discard(tile.body) }
                        loadError = H3dError.FILES
                        // stay on the 3D tab: its setup card now says what happened and offers the download again
                        show3d = true
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupCard(
    tile: H3dTile.Setup,
    extraBytes: Long,
    onPick: (Body) -> Unit,
    onDownload: (Body, Boolean) -> Unit,
    onWifi: (Boolean) -> Unit,
    onNotNow: () -> Unit,
) {
    val c = Kt.colors
    val context = LocalContext.current
    var wifi by rememberSaveable(tile.wifiOnly) { mutableStateOf(tile.wifiOnly) }
    KtCard(Modifier.padding(horizontal = screenMargin()), padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.h3d_setup_title), style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.h3d_setup_body), style = Kt.type.bodyS, color = c.inkMuted)
            Text(stringResource(R.string.h3d_body_title), style = Kt.type.label, color = c.ink)
            KtSegmented(
                listOf(Body.FEMALE to stringResource(R.string.h3d_body_female), Body.MALE to stringResource(R.string.h3d_body_male)),
                tile.body, onPick,
            )
            Text(stringResource(R.string.h3d_body_note), style = Kt.type.bodyS, color = c.inkMuted)
            // D2: with automatic downloads on this card shows only after a failure (Try again) or a Cancel (Download)
            if (tile.held) Text(stringResource(R.string.h3d_auto_held), style = Kt.type.bodyS, color = c.inkMuted)
            if (tile.auto && extraBytes > 0 && tile.bytes != null) {
                // U-S3: the body's own size, then the muscles' that follow it by themselves
                Text(
                    stringResource(R.string.h3d_auto_then_muscles, Formatter.formatShortFileSize(context, extraBytes)),
                    style = Kt.type.bodyS, color = c.inkMuted,
                )
            }
            KtRow(
                stringResource(R.string.h3d_wifi_only), checked = wifi,
                onCheckedChange = { wifi = it; onWifi(it) }, horizontalPadding = 0.dp,
            )
            tile.error?.let {
                Text(
                    stringResource(errorText(it)), style = Kt.type.bodyS, color = c.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // what this tap fetches now: only what isn't here (R-S2); the muscles follow by themselves
                val size = tile.bytes?.let { Formatter.formatShortFileSize(context, it) }
                KtButton(
                    when {
                        tile.error != null -> stringResource(R.string.h3d_try_again)
                        size != null -> stringResource(R.string.h3d_download_size, size)
                        else -> stringResource(R.string.h3d_download)
                    },
                    { onDownload(tile.body, wifi) },
                    enabled = tile.bytes != null,
                )
                KtButton(stringResource(R.string.h3d_not_now), onNotNow, style = KtButtonStyle.Ghost)
            }
        }
    }
}

/** Content-index text in the app's language (Hindi when the UI is in Hindi, else English): shown as plain text. */
@Composable
internal fun localText(t: ContentIndex.Text): String =
    if (androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language == "hi") t.hi else t.en

/** The move's data credit in the app's language, or null when its data needs none. */
@Composable
internal fun creditText(ref: ContentIndex.MoveRef): String? = ref.credit?.let { localText(it.text) }

/**
 * True when a load failed because the files on the phone are bad (missing, a pin, zip, mesh or texture format error),
 * so removing them and downloading again can help (F2). False for anything else, such as an `OutOfMemoryError` on a
 * low-RAM phone: good files stay, and the 3D view is off for this session (R1-a).
 */
internal fun isPackFileError(e: Throwable): Boolean =
    e is IOException || e is Human3dPackException || e is KMeshFormatException || e is TextureFormatException

internal fun errorText(e: H3dError): Int = when (e) {
    H3dError.CHECK -> R.string.h3d_failed_check
    H3dError.NETWORK -> R.string.h3d_failed_network
    H3dError.SPACE -> R.string.h3d_failed_space
    H3dError.OTHER -> R.string.h3d_failed_other
    H3dError.FILES -> R.string.h3d_failed_files
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProgressCard(
    waiting: H3dWait?, body: Body, done: Long, total: Long, onMobileData: (() -> Unit)?, onCancel: () -> Unit, dataSaver: Boolean = false,
    /** D2: queued just now, no progress yet. */
    starting: Boolean = false,
    /** The body can be changed here (D2): the other one downloads instead. */
    onBody: ((Body) -> Unit)? = null,
) {
    val c = Kt.colors
    val context = LocalContext.current
    KtCard(Modifier.padding(horizontal = screenMargin()), padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val name = stringResource(if (body == Body.FEMALE) R.string.h3d_body_female else R.string.h3d_body_male)
            val size = Formatter.formatShortFileSize(context, total)
            val text = if (starting) stringResource(R.string.h3d_starting, name, size) else when (waiting) {
                H3dWait.WIFI -> stringResource(if (dataSaver) R.string.h3d_waiting_datasaver else R.string.h3d_waiting_wifi, name, size)
                H3dWait.CONNECTION -> stringResource(R.string.h3d_waiting_connection, name, size)
                H3dWait.SPACE -> stringResource(R.string.h3d_waiting_space, name, size)
                H3dWait.BATTERY -> stringResource(R.string.h3d_waiting_battery, name, size)
                null -> stringResource(R.string.h3d_downloading, Formatter.formatShortFileSize(context, done), size)
            }
            Text(text, style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (waiting == null && !starting) {
                val f = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surfaceSunk)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(CircleShape).background(c.accent))
                }
            }
            if (onBody != null) {
                KtSegmented(
                    listOf(Body.FEMALE to stringResource(R.string.h3d_body_female), Body.MALE to stringResource(R.string.h3d_body_male)),
                    body, { b -> if (b != body) onBody(b) },
                )
                Text(stringResource(R.string.h3d_body_note), style = Kt.type.bodyS, color = c.inkMuted)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onMobileData != null) KtButton(stringResource(R.string.h3d_use_mobile), onMobileData, style = KtButtonStyle.Outlined)
                KtButton(stringResource(R.string.h3d_cancel), onCancel, style = KtButtonStyle.Ghost)
            }
        }
    }
}

/** Backdrop colour the card shows before the first frame (and behind the surface): the studio's floor tone. */
@Composable
internal fun backdropColor(): Color {
    val l = if (Kt.colors.isDark) HumanRenderer.Look.DARK else HumanRenderer.Look.LIGHT
    return Color(l.bottom[0], l.bottom[1], l.bottom[2])
}

@Composable
private fun Viewer3dCard(
    exerciseName: String,
    ref: ContentIndex.MoveRef,
    body: Body,
    settings: Human3dSettings,
    src: BodyPackSource,
    progress: H3dProgress,
    withoutWeight: Boolean,
    fullScreenOpen: Boolean,
    drawing: @Composable (Modifier) -> Unit,
    primaryMuscles: List<Pair<Muscle, String>>,
    secondaryMuscles: List<Pair<Muscle, String>>,
    musclesOpen: Boolean,
    /** The GL side failed (EGL, shaders, a stuck GL error), or a load failed without a file error (R1-a): 3D is off for this session. */
    onGlFailed: () -> Unit,
    /** The files failed to load (pin, zip or format): they are removed and the setup card asks again (F2). */
    onPackFailed: () -> Unit,
) {
    val context = LocalContext.current
    val tier = remember(settings.quality) { Human3d.tier(context, settings.quality) }
    // the move's own file is here (R-B1/M1: a body in 3D whose move is still on its way keeps the drawing for that
    // move only); asked again on every progress change, so the view opens once the file is in
    val here = src.moveInstalled(body, tier.lod, ref)
    var reloads by remember { mutableIntStateOf(0) }
    // the baked move for this body and LOD, read off the main thread (a few KB; a small cache opens it at once)
    val move by produceState(src.cachedMove(body, tier.lod, ref)?.let { Result.success(it) }, ref.id, body, tier.lod, here, reloads) {
        if (value?.isSuccess == true) return@produceState
        value = try { Result.success(src.loadMove(body, tier.lod, ref)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    val err = move?.exceptionOrNull()
    LaunchedEffect(err) {
        val e = err ?: return@LaunchedEffect
        when {
            // not here yet, not for this body, not listed: nothing on the phone is wrong (R-S1)
            e is MoveUnavailable -> {}
            // this move's file (or its prop) failed its check: drop that move only, never the body, and fetch it again
            // (twice at most: a file that can't be removed is no reason to spin)
            isPackFileError(e) && reloads < 2 -> {
                runCatching { src.discardMove(body, ref) }
                reloads++
            }
            else -> onGlFailed()
        }
    }
    // not downloaded yet (the load said so, or the file isn't here before the first load ends)
    val missing = if (err is MoveUnavailable) err.missing else move == null && !here
    // fetch a missing move under the automatic rules (a Cancel or a failed check waits for a tap)
    LaunchedEffect(missing, settings.autoDownload) {
        if (missing && settings.autoDownload && !src.heldForTap()) withContext(Dispatchers.IO) { runCatching { src.ensureAuto(settings.copy(body = body), manual = false) } }
    }
    val clip = move?.getOrNull()
    when {
        clip != null -> Viewer3dLoaded(exerciseName, clip, ref, body, settings, src, withoutWeight, fullScreenOpen, tier, primaryMuscles, secondaryMuscles, musclesOpen,
            onGlFailed, onPackFailed)
        missing -> {
            drawing(Modifier)
            MovesLine(body, src.movesMissingBytes(body), progress, settings, src)
        }
        err is MoveUnavailable -> {
            // the index has this move, but not for this body: the drawing, and why
            drawing(Modifier)
            val name = stringResource(if (body == Body.FEMALE) R.string.h3d_body_female else R.string.h3d_body_male)
            Text(
                stringResource(R.string.h3d_move_no_body, name), style = Kt.type.bodyS, color = Kt.colors.inkMuted,
                modifier = Modifier.padding(start = screenMargin(), end = screenMargin(), top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        // the file is here and being read: the 3D card's own frame, never the drawing first (no flash, no height jump)
        else -> LoadingFrame()
    }
}

/** The 3D card's frame with "Getting the 3D view ready…", while a move file is read. */
@Composable
private fun LoadingFrame() {
    Box(
        Modifier.padding(horizontal = screenMargin()).fillMaxWidth().aspectRatio(4f / 3f).clip(KtShape.card).background(backdropColor()),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.h3d_loading), style = Kt.type.bodyS, color = Kt.colors.inkMuted, textAlign = TextAlign.Center, modifier = Modifier.padding(24.dp))
    }
}

/**
 * M1: the body is in but this move's files aren't yet (an upgrade, or a newer index that lists more moves): one line
 * under the drawing with how they come (getting them, why they wait, or a tap when automatic downloads are off, after
 * a Cancel or a failure), never the first-time card.
 */
@Composable
private fun MovesLine(body: Body, missingBytes: Long, progress: H3dProgress, settings: Human3dSettings, src: BodyPackSource) {
    val c = Kt.colors
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, missingBytes)
    val mine = progress.body == null || progress.body == body
    val tap = !settings.autoDownload || src.heldForTap() || (mine && progress.state == H3dProgress.State.FAILED)
    val text = when {
        mine && progress.state == H3dProgress.State.RUNNING -> stringResource(
            R.string.h3d_moves_downloading, Formatter.formatShortFileSize(context, progress.done), Formatter.formatShortFileSize(context, progress.total),
        )
        mine && progress.state == H3dProgress.State.WAITING -> stringResource(
            when (progress.wait ?: if (settings.wifiOnly) H3dWait.WIFI else H3dWait.CONNECTION) {
                H3dWait.WIFI -> if (src.dataSaverOn() && !settings.wifiOnly) R.string.h3d_moves_waiting_datasaver else R.string.h3d_moves_waiting_wifi
                H3dWait.CONNECTION -> R.string.h3d_moves_waiting_connection
                H3dWait.SPACE -> R.string.h3d_moves_waiting_space
                H3dWait.BATTERY -> R.string.h3d_moves_waiting_battery
            },
            size,
        )
        mine && progress.state == H3dProgress.State.FAILED -> stringResource(errorText(progress.error ?: H3dError.OTHER))
        tap -> stringResource(R.string.h3d_moves_missing, size)
        else -> stringResource(R.string.h3d_moves_getting, size)
    }
    Column(Modifier.padding(start = screenMargin(), end = screenMargin(), top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (tap && missingBytes > 0) {
            KtButton(
                if (mine && progress.state == H3dProgress.State.FAILED) stringResource(R.string.h3d_try_again) else stringResource(R.string.h3d_download_size, size),
                { src.download(body, settings.wifiOnly, mobileDataOnce = false) },
                style = KtButtonStyle.Outlined,
            )
        }
    }
}

@Composable
private fun Viewer3dLoaded(
    exerciseName: String,
    clip: Move3d,
    ref: ContentIndex.MoveRef,
    body: Body,
    settings: Human3dSettings,
    src: BodyPackSource,
    withoutWeight: Boolean,
    fullScreenOpen: Boolean,
    tier: app.klabs.kinetry.core.render3d.RenderTier,
    primaryMuscles: List<Pair<Muscle, String>>,
    secondaryMuscles: List<Pair<Muscle, String>>,
    musclesOpen: Boolean,
    onGlFailed: () -> Unit,
    onPackFailed: () -> Unit,
) {
    val assets by produceState<Result<HumanRenderer.Assets>?>(null, body, tier.lod) {
        value = try { Result.success(src.load(body, tier.lod)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    val hub = remember(clip) { WakeHub() }
    val reduce = Kt.reduceMotion
    // the view survives the activity being re-created (process death) and the card scrolling away (S8)
    val saved = rememberSaveable(clip, saver = SavedView.Saver) { SavedView() }
    val spy = LocalH3dControllerSpy.current
    val controller = remember(clip) {
        ViewerController(clip, reduce) { hub.wake() }.also { c -> saved.applyTo(c); spy?.invoke(c) }
    }
    LaunchedEffect(reduce) { controller.instantMoves = reduce }
    var firstFrame by remember(body, tier) { mutableStateOf(false) }
    var full by rememberSaveable { mutableStateOf(fullScreenOpen) }
    val look = if (Kt.colors.isDark) HumanRenderer.Look.DARK else HumanRenderer.Look.LIGHT
    val margin = screenMargin()
    val c = Kt.colors
    LaunchedEffect(assets) {
        val e = assets?.exceptionOrNull() ?: return@LaunchedEffect
        // R1-a: only a file or format error removes the files; out of memory or anything else keeps them, 3D off for now
        if (isPackFileError(e)) onPackFailed() else onGlFailed()
    }
    val ui = rememberViewerUi(controller, saved)
    val mus = rememberMuscles(src, body, tier.lod, controller, primaryMuscles, secondaryMuscles, musclesOpen, settings.wifiOnly)
    val musclesDesc = musclesDescription(mus, primaryMuscles, secondaryMuscles)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            // Muscles mode: a square card, so the body (framed by its height) is a third bigger and the muscles read (UI 5)
            Modifier.padding(horizontal = margin).fillMaxWidth().aspectRatio(if (mus.shown) 1f else 4f / 3f).clip(KtShape.card).background(backdropColor()),
        ) {
            val a = assets?.getOrNull()
            if (a != null || LocalH3dPoster.current != null) {
                val degPerPx = with(LocalDensity.current) { 0.45f / 1.dp.toPx() }
                Human3dSurface(
                    a, controller, hub, embedded = true, tier = tier, look = look, tone = settings.skinTone, active = !full,
                    onFirstFrame = { firstFrame = true }, onFailure = { onGlFailed() },
                    muscles = mus.view, onMusclesFailed = { mus.failed(it) },
                    modifier = Modifier.matchParentSize()
                        .pointerInput(controller, mus.shown) {
                            // Muscles mode: a tap names the muscle under the finger
                            if (mus.shown) detectTapGestures(onTap = { at ->
                                if (size.width > 0 && size.height > 0) controller.tapName(2f * at.x / size.width - 1f, 1f - 2f * at.y / size.height)
                            })
                        }
                        .pointerInput(controller) {
                            val tracker = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = { tracker.resetTracking() },
                                onDragEnd = { controller.flingScreen(tracker.calculateVelocity().x, degPerPx) },
                            ) { change, dx ->
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                controller.dragScreen(dx, 0f, degPerPx)
                            }
                        }
                        .viewerSemantics(exerciseName, controller, ui, musclesDesc, mus),
                )
            }
            if (!firstFrame) {
                Text(
                    stringResource(R.string.h3d_loading), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
            // Muscles chosen but not downloaded yet: the view still shows skin, so say so on it (UI 14)
            if (mus.mode && !mus.installed) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.2f)))
                Text(
                    stringResource(R.string.h3d_muscles_not_downloaded), style = Kt.type.label, color = c.ink,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(10.dp)).background(c.surface)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        // the controls sit under the view, so they never cover the feet or the floor contact
        Row(Modifier.padding(horizontal = margin).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayControls(controller, ui)
            Box(Modifier.weight(1f))
            KtIconButton(FullScreenIcon, stringResource(R.string.h3d_full_screen), { full = true }, background = c.surface)
        }
        if (mus.available) MusclesPanel(mus, primaryMuscles, secondaryMuscles, Modifier.padding(horizontal = margin))
        val notes = buildList {
            if (withoutWeight) add(stringResource(R.string.h3d_without_weight))
            // the move's own caption (a walk or jog plays in place, as on a treadmill), from the content index
            ref.caption?.let { add(localText(it)) }
            add(stringResource(R.string.h3d_hint_inline))
            if (ui.hot) add(stringResource(R.string.h3d_hot))
        }
        Text(notes.joinToString(" "), style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(horizontal = margin))
        // CC BY data (walk, jog): its credit (from the content index) shows wherever it plays, on its own line
        creditText(ref)?.let { t ->
            Text(t, style = Kt.type.bodyS, color = c.inkMuted, modifier = Modifier.padding(horizontal = margin))
        }
    }
    val a = assets?.getOrNull()
    if (full && (a != null || LocalH3dPoster.current != null)) {
        FullScreenViewer(exerciseName, a, controller, hub, tier, look, settings.skinTone, ui, credit = creditText(ref), onClose = { full = false }, onFailed = onGlFailed,
            mus = mus, musclesDesc = musclesDesc, primaryMuscles = primaryMuscles, secondaryMuscles = secondaryMuscles)
    }
}

/** What the controls and TalkBack read from the controller (polled: the GL thread owns the camera). */
internal class ViewerUi(playing: Boolean, half: Boolean, facing: OrbitCamera.Preset) {
    var playing by mutableStateOf(playing)
    var half by mutableStateOf(half)
    var facing by mutableStateOf(facing)
    var hot by mutableStateOf(false)
}

/**
 * The view's state worth keeping when the activity is re-created (process death) or the card scrolls away:
 * play/pause, half speed, and the camera's turn, tilt and zoom (S8). Null fields: nothing saved yet.
 */
internal class SavedView(
    var playing: Boolean? = null,
    var half: Boolean = false,
    var yaw: Float = Float.NaN,
    var pitch: Float = Float.NaN,
    var zoom: Float = 1f,
    /** Seconds into the clip (a view paused at the bottom comes back at the bottom); NaN: not saved. */
    var time: Float = Float.NaN,
) {
    fun applyTo(c: ViewerController) {
        playing?.let { if (it != c.playing) c.setPlaying(it) }
        if (half) c.setHalfSpeed(true)
        if (!yaw.isNaN() && !pitch.isNaN()) c.restore(yaw, pitch, zoom)
        if (!time.isNaN()) c.seek(time.toDouble())
    }

    fun readFrom(c: ViewerController) {
        playing = c.playing; half = c.halfSpeed; yaw = c.yawNow; pitch = c.pitchNow; zoom = c.zoomNow; time = c.time.toFloat()
    }

    companion object {
        val Saver: androidx.compose.runtime.saveable.Saver<SavedView, Any> = androidx.compose.runtime.saveable.listSaver(
            save = { listOf(it.playing?.let { p -> if (p) 1f else 0f } ?: -1f, if (it.half) 1f else 0f, it.yaw, it.pitch, it.zoom, it.time) },
            restore = { l -> SavedView(if (l[0] < 0f) null else l[0] > 0.5f, l[1] > 0.5f, l[2], l[3], l[4], l.getOrElse(5) { Float.NaN }) },
        )
    }
}

@Composable
private fun rememberViewerUi(controller: ViewerController, saved: SavedView): ViewerUi {
    // seeded from the controller (Reduce motion starts paused: the first frames must not say Playing)
    val ui = remember(controller) { ViewerUi(controller.playing, controller.halfSpeed, controller.facing) }
    LaunchedEffect(controller) {
        while (true) {
            ui.playing = controller.playing
            ui.half = controller.halfSpeed
            ui.facing = controller.facing
            ui.hot = !controller.motionAllowed
            saved.readFrom(controller)
            delay(300)
        }
    }
    return ui
}

@Composable
private fun facingWord(p: OrbitCamera.Preset): String = stringResource(
    when (p) {
        OrbitCamera.Preset.FRONT -> R.string.h3d_facing_front
        OrbitCamera.Preset.THREE_QUARTER -> R.string.h3d_facing_three_quarter
        OrbitCamera.Preset.SIDE -> R.string.h3d_facing_side
        OrbitCamera.Preset.BACK -> R.string.h3d_facing_back
        OrbitCamera.Preset.TOP -> R.string.h3d_facing_top
    },
)

@Composable
private fun presetLabel(p: OrbitCamera.Preset): String = stringResource(
    when (p) {
        OrbitCamera.Preset.FRONT -> R.string.h3d_preset_front
        OrbitCamera.Preset.THREE_QUARTER -> R.string.h3d_preset_three_quarter
        OrbitCamera.Preset.SIDE -> R.string.h3d_preset_side
        OrbitCamera.Preset.BACK -> R.string.h3d_preset_back
        OrbitCamera.Preset.TOP -> R.string.h3d_preset_top
    },
)

/** TalkBack: what the view shows, and actions to turn it, jump to a side and play or pause (R8, M2). */
@Composable
private fun Modifier.viewerSemantics(
    exerciseName: String, controller: ViewerController, ui: ViewerUi, musclesDesc: String? = null, mus: MusclesState? = null,
): Modifier {
    val state = when {
        !ui.playing -> stringResource(R.string.h3d_state_paused)
        ui.half -> stringResource(R.string.h3d_state_half)
        else -> stringResource(R.string.h3d_state_playing)
    }
    val desc = stringResource(R.string.h3d_view_desc, exerciseName, facingWord(ui.facing), state) + (musclesDesc?.let { " $it" } ?: "")
    val toggle = if (mus != null && mus.available && mus.installed) stringResource(if (mus.mode) R.string.h3d_show_skin else R.string.h3d_show_muscles) else null
    val left = stringResource(R.string.h3d_turn_left); val right = stringResource(R.string.h3d_turn_right)
    val zoomIn = stringResource(R.string.h3d_zoom_in); val zoomOut = stringResource(R.string.h3d_zoom_out)
    // "Show from: the front-left", in the words the description uses (the chip's own label is short: UI 13)
    val presets = OrbitCamera.Preset.entries.map { p -> stringResource(R.string.h3d_show_from, facingWord(p)) to p }
    val playLabel = stringResource(if (ui.playing) R.string.h3d_pause else R.string.h3d_play)
    val actions = buildList {
        add(CustomAccessibilityAction(left) { controller.turnLeft(); true })
        add(CustomAccessibilityAction(right) { controller.turnRight(); true })
        add(CustomAccessibilityAction(zoomIn) { controller.zoom(1.5f); true })
        add(CustomAccessibilityAction(zoomOut) { controller.zoom(1f / 1.5f); true })
        for ((label, p) in presets) add(CustomAccessibilityAction(label) { controller.preset(p); true })
        add(CustomAccessibilityAction(playLabel) { controller.setPlaying(!controller.playing); true })
        if (toggle != null && mus != null) add(CustomAccessibilityAction(toggle) { mus.setMode(!mus.mode); true })
    }
    return this.semantics {
        contentDescription = desc
        customActions = actions
    }
}

@Composable
private fun PlayControls(controller: ViewerController, ui: ViewerUi) {
    val c = Kt.colors
    KtIconButton(
        if (ui.playing) KtIcons.Pause else KtIcons.Play,
        stringResource(if (ui.playing) R.string.h3d_pause else R.string.h3d_play),
        { controller.setPlaying(!ui.playing); ui.playing = !ui.playing },
        background = c.surface,
    )
    HalfSpeedToggle(ui.half) { v -> controller.setHalfSpeed(v); ui.half = v }
    KtIconButton(Icons.Filled.Refresh, stringResource(R.string.h3d_reset), { controller.reset() }, background = c.surface)
}

/** "½×" as a 48dp round toggle (on: ink fill). */
@Composable
private fun HalfSpeedToggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Kt.colors
    val label = stringResource(R.string.h3d_half_speed)
    val stateText = stringResource(if (on) R.string.h3d_on else R.string.h3d_off)
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(if (on) c.ink else c.surface)
            .clickable(role = Role.Switch) { onChange(!on) }
            .semantics(mergeDescendants = true) { contentDescription = label; stateDescription = stateText },
        contentAlignment = Alignment.Center,
    ) {
        Text("½×", style = Kt.type.label, color = if (on) c.bg else c.ink)
    }
}

/**
 * Full screen (R8): every gesture is the view's: drag turns (both ways), pinch zooms to 3× toward the fingers,
 * double-tap on the body zooms to that part (again, or off the body: back out); Reset glides home.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullScreenViewer(
    exerciseName: String,
    assets: HumanRenderer.Assets?,
    controller: ViewerController,
    hub: WakeHub,
    tier: app.klabs.kinetry.core.render3d.RenderTier,
    look: HumanRenderer.Look,
    tone: Int,
    ui: ViewerUi,
    /** The move's data credit (CC BY: walk, jog) to show under the controls, or null. */
    credit: String?,
    onClose: () -> Unit,
    onFailed: () -> Unit,
    mus: MusclesState? = null,
    musclesDesc: String? = null,
    primaryMuscles: List<Pair<Muscle, String>> = emptyList(),
    secondaryMuscles: List<Pair<Muscle, String>> = emptyList(),
) {
    val c = Kt.colors
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(backdropColor())) {
            val degPerPx = with(LocalDensity.current) { 0.4f / 1.dp.toPx() }
            var touched by rememberSaveable { mutableStateOf(false) }
            val hintAlpha by androidx.compose.animation.core.animateFloatAsState(if (touched) 0f else 1f, label = "hint")
            Human3dSurface(
                assets, controller, hub, embedded = false, tier = tier, look = look, tone = tone, active = true,
                onFirstFrame = {}, onFailure = { onClose(); onFailed() },
                muscles = mus?.view, onMusclesFailed = { mus?.failed(it) },
                modifier = Modifier.fillMaxSize()
                    .pointerInput(controller) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            touched = true
                            val tracker = VelocityTracker()
                            var multi = false
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size > 1) multi = true
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f) {
                                    // toward the point between the fingers (it stays under them)
                                    val at = event.calculateCentroid(useCurrent = true)
                                    if (at.isSpecified && size.width > 0 && size.height > 0) {
                                        controller.zoomAt(zoom, 2f * at.x / size.width - 1f, 1f - 2f * at.y / size.height)
                                    } else {
                                        controller.zoom(zoom)
                                    }
                                }
                                if (pan != Offset.Zero) controller.dragScreen(pan.x, pan.y, degPerPx)
                                event.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } while (event.changes.any { it.pressed })
                            if (!multi) {
                                val vx = tracker.calculateVelocity().x
                                if (kotlin.math.abs(vx * degPerPx) > 30f) controller.flingScreen(vx, degPerPx)
                            }
                        }
                    }
                    .pointerInput(controller, mus?.shown) {
                        // on the body: zoom to that part (face, knee, shoulder…); again, or off the body: back out.
                        // Muscles mode: a single tap names the muscle under the finger
                        val shown = mus?.shown == true
                        detectTapGestures(
                            onDoubleTap = { at ->
                                if (size.width > 0 && size.height > 0) controller.doubleTap(2f * at.x / size.width - 1f, 1f - 2f * at.y / size.height)
                                else controller.reset()
                            },
                            onTap = if (!shown) null else { at ->
                                if (size.width > 0 && size.height > 0) controller.tapName(2f * at.x / size.width - 1f, 1f - 2f * at.y / size.height)
                            },
                        )
                    }
                    .viewerSemantics(exerciseName, controller, ui, musclesDesc, mus),
            )
            // the body is framed in the band between the top bar and the bottom controls (UI 12): measured here
            var topPx by remember { mutableStateOf(0) }
            var bottomPx by remember { mutableStateOf(0) }
            var heightPx by remember { mutableStateOf(0) }
            LaunchedEffect(topPx, bottomPx, heightPx) {
                if (heightPx > 0) controller.setInsets(topPx.toFloat() / heightPx, bottomPx.toFloat() / heightPx)
            }
            Box(Modifier.fillMaxSize().onSizeChanged { heightPx = it.height })
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().statusBarsPadding().padding(8.dp)
                    .onGloballyPositioned { topPx = (it.positionInParent().y + it.size.height).toInt() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KtIconButton(Icons.Filled.Close, stringResource(R.string.h3d_close), onClose, background = c.surface)
                Text(exerciseName, style = Kt.type.titleS, color = c.ink, maxLines = 2, modifier = Modifier.weight(1f))
            }
            // the controls never take more than 45 % of the screen (big text scrolls inside them), so the body framed
            // above them is never under a block of words (UI 4)
            val maxControls = with(LocalDensity.current) { (heightPx * 0.45f).toDp() }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    .onGloballyPositioned { if (heightPx > 0) bottomPx = (heightPx - it.positionInParent().y).toInt() }
                    .then(if (heightPx > 0) Modifier.heightIn(max = maxControls) else Modifier)
                    .verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // one row that scrolls sideways, so big text or Hindi never wraps the chips over the body
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    for (p in OrbitCamera.Preset.entries) {
                        KtChip(presetLabel(p), { controller.preset(p) }, selected = ui.facing == p, description = stringResource(R.string.h3d_show_from, facingWord(p)), role = Role.Button)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayControls(controller, ui)
                    // visible zoom for one hand and Switch Access (pinch stays): UI 15
                    KtIconButton(MinusIcon, stringResource(R.string.h3d_zoom_out), { controller.zoom(1f / ZOOM_STEP) }, background = c.surface)
                    KtIconButton(PlusIcon, stringResource(R.string.h3d_zoom_in), { controller.zoom(ZOOM_STEP) }, background = c.surface)
                }
                // Skin | Muscles, the one-line legend, the tapped name, "Illustrative, not measured" + Credits (UI 3)
                if (mus != null && mus.available) MusclesFullControls(mus, primaryMuscles, secondaryMuscles)
                // the hint fades after the first gesture; it keeps its place, so the framing doesn't jump (in Muscles
                // mode it leaves once faded: the legend needs the room more)
                if (!(mus?.shown == true && touched && hintAlpha == 0f)) {
                    Text(
                        stringResource(R.string.h3d_hint_full), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 12.dp).alpha(hintAlpha),
                    )
                }
                if (credit != null) {
                    Text(
                        credit, style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

/** One zoom button press: the same step as TalkBack's Zoom in / out. */
private const val ZOOM_STEP = 1.5f

private fun lineIcon(name: String, vertical: Boolean): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
        fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(6f, 12f); lineTo(18f, 12f)
        if (vertical) { moveTo(12f, 6f); lineTo(12f, 18f) }
    }.build()

internal val PlusIcon: ImageVector by lazy { lineIcon("Plus", vertical = true) }
internal val MinusIcon: ImageVector by lazy { lineIcon("Minus", vertical = false) }

/** Four corner brackets: open full screen (drawn like KtIcons: 24dp grid, 1.75dp round stroke). */
internal val FullScreenIcon: ImageVector by lazy {
    ImageVector.Builder("FullScreen", 24.dp, 24.dp, 24f, 24f).path(
        fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f)
        moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f)
        moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
    }.build()
}
