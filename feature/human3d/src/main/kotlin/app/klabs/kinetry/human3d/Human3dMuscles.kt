package app.klabs.kinetry.human3d

import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.style.TextAlign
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
import kotlinx.coroutines.delay
import java.util.Locale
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
    /** The muscles couldn't open (out of memory, GL): Skin again, and the line under the switch says so. */
    var openError by mutableStateOf(false)
    /** A legend chip was tapped: its muscle's groups alone are lit for a moment (flash on/off). */
    var flash by mutableStateOf<Muscle?>(null)
    var flashOn by mutableStateOf(false)
    internal var onFailed: (Throwable) -> Unit = {}
    internal var onDownload: (Boolean) -> Unit = {}
    internal var onCancel: () -> Unit = {}
    internal var nameOf: (Int, Int) -> String? = { _, _ -> null }
    /** Switches Skin / Muscles (kept across rotation by [rememberMuscles]). */
    var setMode: (Boolean) -> Unit = { mode = it }
    /** Lights [m]'s groups alone for a moment (a legend chip's tap). */
    fun flash(m: Muscle) { flash = m; flashGen++ }
    var flashGen by mutableIntStateOf(0)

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
    // one download work serves both bodies: another body's run is not this body's progress (tests B1)
    st.progress = if (progress.body == null || progress.body == body) progress else H3dProgress(H3dProgress.State.IDLE)
    // installed.json is read again once a download finishes or the files were removed
    var reload by remember { mutableIntStateOf(0) }
    val installed = remember(body, st.progress.state, reload) { st.available && src.musclesInstalled(body) }
    st.installed = installed
    st.bytes = remember(body) { src.musclesBytes(body) }
    val loaded by produceState<Result<KMuscles>?>(null, body, lod, installed, mode) {
        value = if (!installed || !mode) null else try {
            Result.success(src.loadMuscles(body, lod))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }
    }
    LaunchedEffect(loaded) {
        val e = loaded?.exceptionOrNull() ?: return@LaunchedEffect
        if (isPackFileError(e)) {
            // bad files: remove them; Muscles stays chosen, so its card says why and offers the download again (B2)
            runCatching { src.discardMuscles(body) }; st.filesError = true; reload++
        } else {
            // anything else (out of memory): Skin again, with a line that says so (UI 9)
            st.openError = true; mode = false
        }
    }
    // the loaded muscles (~3 MB) are kept only while a view uses them (S3)
    DisposableEffect(src) { src.holdMuscles(); onDispose { src.releaseMuscles() } }
    val data = loaded?.getOrNull()
    st.data = data
    val levels = remember(data, primary, secondary) {
        FloatArray(data?.groups?.size ?: 0).also { if (data != null) MuscleMap.levelsFor(data.groups, primary.map { it.first }, secondary.map { it.first }, it) }
    }
    // a legend chip's flash: that tag's groups alone, twice on and off (Reduce motion: held once, no blinking) (UI 13)
    val reduce = app.klabs.kinetry.ui.theme.Kt.reduceMotion
    LaunchedEffect(st.flashGen) {
        if (st.flash == null) return@LaunchedEffect
        if (reduce) { st.flashOn = true; delay(1200); st.flashOn = false } else repeat(2) { st.flashOn = true; delay(300); st.flashOn = false; delay(300) }
        st.flash = null
    }
    val flashLevels = remember(data, st.flash) {
        val f = st.flash
        if (data == null || f == null) null else FloatArray(data.groups.size).also { MuscleMap.levelsFor(data.groups, listOf(f), emptyList(), it) }
    }
    val shownLevels = if (st.flashOn && flashLevels != null) flashLevels else levels
    st.view = remember(data, shownLevels, mode) { if (data != null && mode) MuscleView(data, shownLevels, true) else null }
    st.onFailed = { st.openError = true; mode = false }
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
    st.setMode = { v -> if (v) st.openError = false; mode = v }
    return st
}

/**
 * The highlights' colours on screen (display sRGB of the renderer's [HumanRenderer.HIGHLIGHT] and [HumanRenderer.ALSO]):
 * Main a deep orange, Also a light peach (lighter by more than 15 L* on the body: the render test checks it), so the two read apart on the body and in the
 * legend, and the legend's words name them too (UI 1).
 */
internal val HighlightColor = Color(0xFFE78227)
internal val AlsoColor = Color(0xFFFFC58A)

/** Bytes as megabytes with two decimals, rounded half up (0.98 for 979,912 B): one unit for both sides (UI 10). */
internal fun mb(bytes: Long): String = String.format(Locale.ROOT, "%.2f", java.math.BigDecimal(bytes).divide(java.math.BigDecimal(1_000_000)).setScale(2, java.math.RoundingMode.HALF_UP))

/** TalkBack's extra sentence in Muscles mode: the main and helper muscles by their plain names. */
@Composable
internal fun musclesDescription(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>): String? {
    if (!mus.shown) return null
    // same lists as the legend: a tag in Main is not named again under Also (S10)
    val (mainTags, alsoTags) = legendTags(primary, secondary)
    val main = mainTags.map { it.second }
    val also = alsoTags.map { it.second }
    if (main.isEmpty() && also.isEmpty()) return stringResource(R.string.h3d_view_muscles_many)
    val first = stringResource(R.string.h3d_view_muscles_main, (main.ifEmpty { also }).joinToString(", "))
    return if (main.isNotEmpty() && also.isNotEmpty()) first + " " + stringResource(R.string.h3d_view_muscles_also, also.joinToString(", ")) else first
}

/**
 * Under the inline view: Skin | Muscles, then in Muscles mode either the pack's download card or the legend (main
 * muscles in orange, helpers in light peach, named in words so nothing relies on colour; a chip flashes its muscles on
 * the body), the "illustrative" line, the tapped name and the pack's credit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MusclesPanel(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>, modifier: Modifier = Modifier) {
    val c = Kt.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ModeSwitch(mus)
        if (!mus.mode) return@Column
        when {
            !mus.installed && mus.downloading -> DownloadingCard(mus)
            !mus.installed -> OfferCard(mus)
            else -> {
                MuscleLegend(mus, primary, secondary, compact = false)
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

private val MusclesState.downloading: Boolean
    get() = progress.state == H3dProgress.State.RUNNING || progress.state == H3dProgress.State.WAITING

/** Skin | Muscles, and the line that says why Muscles went back to Skin (UI 9). */
@Composable
internal fun ModeSwitch(mus: MusclesState, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        KtSegmented(
            listOf(false to stringResource(R.string.h3d_mode_skin), true to stringResource(R.string.h3d_mode_muscles)),
            mus.mode, { mus.setMode(it) },
        )
        if (mus.openError && !mus.mode) {
            Text(stringResource(R.string.h3d_muscles_failed_open), style = Kt.type.bodyS, color = Kt.colors.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadingCard(mus: MusclesState) {
    val c = Kt.colors
    val p = mus.progress
    KtCard(padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val totalBytes = if (p.total > 0) p.total else mus.bytes ?: 0
            val total = stringResource(R.string.h3d_size_mb, mb(totalBytes))
            val text = when (p.wait.takeIf { p.state == H3dProgress.State.WAITING }) {
                H3dWait.WIFI -> stringResource(R.string.h3d_muscles_waiting_wifi, total)
                H3dWait.SPACE -> stringResource(R.string.h3d_muscles_waiting_space, total)
                H3dWait.BATTERY -> stringResource(R.string.h3d_muscles_waiting_battery, total)
                H3dWait.CONNECTION -> stringResource(R.string.h3d_muscles_waiting_connection, total)
                null -> if (p.state == H3dProgress.State.WAITING) stringResource(R.string.h3d_muscles_waiting_connection, total)
                else stringResource(R.string.h3d_downloading_mb, mb(p.done), mb(totalBytes))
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
}

/** The offer: title, the buttons (above the longer words, so big text keeps Download on screen: UI 8), then why. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfferCard(mus: MusclesState) {
    val c = Kt.colors
    val p = mus.progress
    KtCard(padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.h3d_muscles_title), style = Kt.type.titleS, color = c.ink, modifier = Modifier.semantics { heading() })
            val err = when {
                mus.filesError -> stringResource(R.string.h3d_muscles_failed_files)
                p.state == H3dProgress.State.FAILED -> p.error?.let { stringResource(errorText(it)) }
                else -> null
            }
            err?.let { Text(it, style = Kt.type.bodyS, color = c.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val size = mus.bytes?.let { stringResource(R.string.h3d_size_mb, mb(it)) }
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
            Text(stringResource(R.string.h3d_muscles_body), style = Kt.type.bodyS, color = c.inkMuted)
            Text(stringResource(R.string.h3d_credit_muscles_short), style = Kt.type.bodyS, color = c.inkMuted)
        }
    }
}

/** Main / Also as the legend names them: Also leaves out what Main already names (S10). */
internal fun legendTags(primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>): Pair<List<Pair<Muscle, String>>, List<Pair<Muscle, String>>> {
    val main = primary.filter { MuscleMap.lights(it.first) }
    val mainTags = main.map { it.first }.toSet()
    val also = secondary.filter { MuscleMap.lights(it.first) && it.first !in mainTags }
    return main to also
}

/**
 * The legend: "Main" and "Also" with a pill per muscle, filled with the colour it has on the body. A pill's tap flashes
 * its muscles on the body (TalkBack: "Quads, show on the body"). [compact]: one line that scrolls sideways (full screen).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MuscleLegend(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>, compact: Boolean) {
    val c = Kt.colors
    val (main, also) = legendTags(primary, secondary)
    if (main.isEmpty() && also.isEmpty()) {
        Text(stringResource(R.string.h3d_many_muscles), style = Kt.type.bodyS, color = c.inkMuted, textAlign = if (compact) TextAlign.Center else null)
        return
    }
    val flashLabel = stringResource(R.string.h3d_legend_flash)
    @Composable
    fun pill(m: Muscle, n: String, fill: Color) {
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier.heightIn(min = 32.dp).clip(shape).background(fill)
                .border(1.dp, HighlightColor, shape)
                .clickable(onClickLabel = flashLabel, role = Role.Button) { mus.flash(m) }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(n, style = Kt.type.label, color = Color(0xFF1B1B1B))
        }
    }
    @Composable
    fun label(t: String) = Text(t, style = Kt.type.label, color = c.inkMuted)
    if (compact) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (main.isNotEmpty()) { label(stringResource(R.string.h3d_legend_main)); main.forEach { pill(it.first, it.second, HighlightColor) } }
            if (also.isNotEmpty()) { Box(Modifier.padding(start = 6.dp)) { label(stringResource(R.string.h3d_legend_also)) }; also.forEach { pill(it.first, it.second, AlsoColor) } }
        }
        return
    }
    @Composable
    fun row(t: String, names: List<Pair<Muscle, String>>, fill: Color) {
        if (names.isEmpty()) return
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            label(t)
            for ((m, n) in names) pill(m, n, fill)
        }
    }
    row(stringResource(R.string.h3d_legend_main), main, HighlightColor)
    row(stringResource(R.string.h3d_legend_also), also, AlsoColor)
}

/**
 * Full screen's Muscles controls (UI 3, 4): Skin | Muscles, the one-line legend, the tapped name and one short line
 * "Illustrative, not measured. Credits" (the full credit behind the Credits tap), so big text never stacks a block of
 * words over the body.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MusclesFullControls(mus: MusclesState, primary: List<Pair<Muscle, String>>, secondary: List<Pair<Muscle, String>>) {
    val c = Kt.colors
    ModeSwitch(mus, Modifier.widthIn(max = 360.dp).padding(horizontal = 12.dp))
    if (!mus.mode) return
    if (!mus.installed) {
        Text(stringResource(R.string.h3d_muscles_not_downloaded), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp))
        return
    }
    if (!mus.shown) return
    MuscleLegend(mus, primary, secondary, compact = true)
    mus.namedText()?.let {
        Text(it, style = Kt.type.label, color = c.ink, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    var credits by rememberSaveable { mutableStateOf(false) }
    // the words wrap as a whole (big text: "Credits" goes under the line, never split)
    FlowRow(
        Modifier.padding(horizontal = 12.dp), itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Text(stringResource(R.string.h3d_illustrative_short), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center)
        Text(
            stringResource(if (credits) R.string.h3d_credits_hide else R.string.h3d_credits), style = Kt.type.label, color = c.accent,
            modifier = Modifier.clickable(role = Role.Button) { credits = !credits }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 12.dp),
        )
    }
    if (credits) {
        Text(stringResource(R.string.h3d_credit_muscles_short), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp).padding(horizontal = 12.dp))
    }
}
