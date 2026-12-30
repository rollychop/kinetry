package app.klabs.kinetry.human3d

import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.MuscleMap
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.ViewerController
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtSegmented
import app.klabs.kinetry.ui.theme.Kt

/**
 * Muscles mode of one 3D view (M4): which mode is on, the pack's download and load, the move's highlight and the
 * last tapped name. The pack (CC BY-SA 4.0) downloads only on its own Download tap, its size on the button.
 */
@Stable
internal class MusclesState {
    /** A muscles pack for this body is pinned in this build. */
    var available by mutableStateOf(false)
    var installed by mutableStateOf(false)
    /** Muscles chosen (the segmented Skin | Muscles). */
    var mode by mutableStateOf(false)
    var bytes by mutableStateOf<Long?>(null)
    var progress by mutableStateOf(H3dProgress(H3dProgress.State.IDLE))
    /** The files failed their check and were removed (the card says so). */
    var filesError by mutableStateOf(false)
    /** What the GL thread draws (null: skin only). */
    var view by mutableStateOf<MuscleView?>(null)
    /** The loaded muscles (for names). */
    var data by mutableStateOf<KMuscles?>(null)
    /** Last tap: group index and side, or null. */
    var named by mutableStateOf<Pair<Int, Int>?>(null)
    internal var onFailed: (Throwable) -> Unit = {}
    internal var onDownload: (Boolean) -> Unit = {}
    internal var onCancel: () -> Unit = {}
    internal var nameOf: (Int, Int) -> String? = { _, _ -> null }
    /** Switches Skin / Muscles (kept across rotation by [rememberMuscles]). */
    var setMode: (Boolean) -> Unit = { mode = it }

    /** Muscles show on the view now. */
    val shown: Boolean get() = mode && view?.show == true

    fun failed(t: Throwable) = onFailed(t)
    fun namedText(): String? = named?.let { (g, s) -> nameOf(g, s) }
}

@Composable
internal fun rememberMuscles(
    src: BodyPackSource,
    body: Body,
    lod: Int,
    controller: ViewerController,
    primary: List<Pair<Muscle, String>>,
    secondary: List<Pair<Muscle, String>>,
    open: Boolean,
    wifiOnly: Boolean,
): MusclesState {
    val st = remember(body) { MusclesState() }
    var mode by rememberSaveable(body) { mutableStateOf(open) }
    st.mode = mode
    st.available = src.musclesAvailable(body)
    val progressFlow = remember(src) { src.musclesProgress() }
    val progress by progressFlow.collectAsStateWithLifecycle(initialValue = H3dProgress(H3dProgress.State.IDLE))
    st.progress = progress
    // installed.json is read again once a download finishes or the files were removed
    var reload by remember { mutableIntStateOf(0) }
    val installed = remember(body, progress.state, reload) { st.available && src.musclesInstalled(body) }
    st.installed = installed
    st.bytes = remember(body) { src.musclesBytes(body) }
    val loaded by produceState<Result<KMuscles>?>(null, body, lod, installed, mode) {
        value = if (!installed || !mode) null else try {
            Result.success(src.loadMuscles(body, lod))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    LaunchedEffect(loaded) {
        val e = loaded?.exceptionOrNull() ?: return@LaunchedEffect
        // bad files: remove them and offer the download again; anything else: skin only, quietly
        if (isPackFileError(e)) { runCatching { src.discardMuscles(body) }; st.filesError = true; reload++ }
        mode = false
    }
    val data = loaded?.getOrNull()
    st.data = data
    val levels = remember(data, primary, secondary) {
        FloatArray(data?.groups?.size ?: 0).also { if (data != null) MuscleMap.levelsFor(data.groups, primary.map { it.first }, secondary.map { it.first }, it) }
    }
    st.view = remember(data, levels, mode) { if (data != null && mode) MuscleView(data, levels, true) else null }
    st.onFailed = { mode = false }
    st.onDownload = { mobileOnce ->
        st.filesError = false
        src.downloadMuscles(body, wifiOnly, mobileOnce)
    }
    st.onCancel = { src.cancelMuscles() }
    val context = LocalContext.current
    st.nameOf = { g, side ->
        val key = data?.groups?.getOrNull(g)
        val res = key?.let { MuscleNames.RES[it] }
        if (res == null) null else {
            val n = context.getString(res)
            context.getString(R.string.h3d_tapped, when (side) {
                1 -> context.getString(R.string.h3d_side_left, n)
                2 -> context.getString(R.string.h3d_side_right, n)
                else -> n
            })
        }
    }
    // a tap's answer comes from the GL thread
    DisposableEffect(controller) {
        val main = Handler(Looper.getMainLooper())
        controller.camera.onNamed = { g, s -> main.post { st.named = if (g < 0) null else g to s } }
        onDispose { controller.camera.onNamed = null }
    }
    LaunchedEffect(mode) { if (!mode) st.named = null }
    st.setMode = { v -> mode = v }
    return st
}

/** The highlight's colour on screen (the renderer's [HumanRenderer.HIGHLIGHT], display sRGB). */
internal val HighlightColor = Color(0xFFF7A24A)

/** TalkBack's extra sentence in Muscles mode: the main and helper muscles by their plain names. */
@Composable
internal fun musclesDescription(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>): String? {
    if (!mus.shown) return null
    val main = primary.filter { MuscleMap.lights(it.first) }.map { it.second }
    val also = secondary.filter { MuscleMap.lights(it.first) }.map { it.second }
    if (main.isEmpty() && also.isEmpty()) return stringResource(R.string.h3d_view_muscles_many)
    val first = stringResource(R.string.h3d_view_muscles_main, (main.ifEmpty { also }).joinToString(", "))
    return if (main.isNotEmpty() && also.isNotEmpty()) first + " " + stringResource(R.string.h3d_view_muscles_also, also.joinToString(", ")) else first
}

/**
 * Under the inline view: Skin | Muscles, then in Muscles mode either the pack's download card or the legend (main
 * muscles filled, helpers outlined, named in words so nothing relies on colour), the "illustrative" line, the tapped
 * name and the pack's credit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MusclesPanel(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>, modifier: Modifier = Modifier) {
    val c = Kt.colors
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KtSegmented(
            listOf(false to stringResource(R.string.h3d_mode_skin), true to stringResource(R.string.h3d_mode_muscles)),
            mus.mode, { mus.setMode(it) },
        )
        if (!mus.mode) return@Column
        val p = mus.progress
        val size = mus.bytes?.let { Formatter.formatShortFileSize(context, it) }
        when {
            !mus.installed && (p.state == H3dProgress.State.RUNNING || p.state == H3dProgress.State.WAITING) -> KtCard(padding = 20.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val total = Formatter.formatShortFileSize(context, if (p.total > 0) p.total else mus.bytes ?: 0)
                    val text = when (p.wait.takeIf { p.state == H3dProgress.State.WAITING }) {
                        H3dWait.WIFI -> stringResource(R.string.h3d_muscles_waiting_wifi, total)
                        H3dWait.SPACE -> stringResource(R.string.h3d_muscles_waiting_space, total)
                        H3dWait.CONNECTION -> stringResource(R.string.h3d_muscles_waiting_connection, total)
                        null -> if (p.state == H3dProgress.State.WAITING) stringResource(R.string.h3d_muscles_waiting_connection, total)
                        else stringResource(R.string.h3d_downloading, Formatter.formatShortFileSize(context, p.done), total)
                    }
                    Text(text, style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (p.state == H3dProgress.State.RUNNING) {
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surfaceSunk)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(p.fraction).clip(CircleShape).background(c.accent))
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.state == H3dProgress.State.WAITING && p.wait == H3dWait.WIFI) {
                            KtButton(stringResource(R.string.h3d_use_mobile), { mus.onDownload(true) }, style = KtButtonStyle.Outlined)
                        }
                        KtButton(stringResource(R.string.h3d_cancel), { mus.onCancel() }, style = KtButtonStyle.Ghost)
                    }
                }
            }
            !mus.installed -> KtCard(padding = 20.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.h3d_muscles_title), style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.h3d_muscles_body), style = Kt.type.bodyS, color = c.inkMuted)
                    val err = when {
                        mus.filesError -> stringResource(R.string.h3d_muscles_failed_files)
                        p.state == H3dProgress.State.FAILED -> p.error?.let { stringResource(errorText(it)) }
                        else -> null
                    }
                    err?.let { Text(it, style = Kt.type.bodyS, color = c.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        KtButton(
                            when {
                                err != null -> stringResource(R.string.h3d_try_again)
                                size != null -> stringResource(R.string.h3d_download_size, size)
                                else -> stringResource(R.string.h3d_download)
                            },
                            { mus.onDownload(false) },
                            enabled = mus.bytes != null,
                        )
                        KtButton(stringResource(R.string.h3d_not_now), { mus.setMode(false) }, style = KtButtonStyle.Ghost)
                    }
                    Text(stringResource(R.string.h3d_credit_muscles_short), style = Kt.type.bodyS, color = c.inkMuted)
                }
            }
            else -> {
                MuscleLegend(primary, secondary)
                Text(
                    mus.namedText() ?: stringResource(R.string.h3d_tap_hint),
                    style = if (mus.named != null) Kt.type.label else Kt.type.bodyS,
                    color = if (mus.named != null) c.ink else c.inkMuted,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text(stringResource(R.string.h3d_illustrative), style = Kt.type.bodyS, color = c.inkMuted)
                Text(stringResource(R.string.h3d_credit_muscles_short), style = Kt.type.bodyS, color = c.inkMuted)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MuscleLegend(primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>) {
    val c = Kt.colors
    val main = primary.filter { MuscleMap.lights(it.first) }.map { it.second }
    val also = secondary.filter { MuscleMap.lights(it.first) }.map { it.second }
    if (main.isEmpty() && also.isEmpty()) {
        Text(stringResource(R.string.h3d_many_muscles), style = Kt.type.bodyS, color = c.inkMuted)
        return
    }
    @Composable
    fun row(label: String, names: List<String>, filled: Boolean) {
        if (names.isEmpty()) return
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Kt.type.label, color = c.inkMuted)
            for (n in names) {
                val shape = RoundedCornerShape(10.dp)
                Box(
                    Modifier.heightIn(min = 32.dp).clip(shape)
                        .then(if (filled) Modifier.background(HighlightColor) else Modifier.border(1.5.dp, HighlightColor, shape))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(n, style = Kt.type.label, color = if (filled) Color(0xFF1B1B1B) else c.ink)
                }
            }
        }
    }
    row(stringResource(R.string.h3d_legend_main), main, filled = true)
    row(stringResource(R.string.h3d_legend_also), also, filled = false)
}
