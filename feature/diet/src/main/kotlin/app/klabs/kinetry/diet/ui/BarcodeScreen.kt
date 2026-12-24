package app.klabs.kinetry.diet.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import app.klabs.kinetry.diet.barcode.BarcodeReader
import app.klabs.kinetry.ui.kit.Hairline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.klabs.kinetry.core.diet.Gtin
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.pack.PackProgress
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtCard
import app.klabs.kinetry.ui.kit.KtIconButton
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtSheet
import app.klabs.kinetry.ui.kit.KtToastHost
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.SheetTitle
import app.klabs.kinetry.ui.kit.ToastState
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape

/** What the barcode screen shows besides the camera (docs/diet-plan.md §2.6). */
data class BarcodeUi(
    val pack: PackUi = PackUi(),
    val wifiOnly: Boolean = true,
    val torch: Boolean = false,
    /** The camera has a torch (known once it is bound). */
    val hasTorch: Boolean = false,
    /** The last lookup that found nothing (a found product opens the serving sheet instead). */
    val notFound: BarcodeLookup.NotFound? = null,
    /** The camera couldn't start: only typing is offered, and the screen says why. */
    val cameraFailed: Boolean = false,
    /** The user chose Type the number without allowing the camera: no picture, no message. */
    val typingOnly: Boolean = false,
) {
    val camera: Boolean get() = !cameraFailed && !typingOnly
}

/** What the barcode screen can ask for. */
interface BarcodeActions {
    fun back() {}
    fun torch(on: Boolean) {}
    /** A typed number, already checked with [Gtin]. */
    fun lookUp(code: String) {}
    fun scanAgain() {}
    fun addAsMine(code: String) {}
    fun download(mobileDataOnce: Boolean) {}
    fun cancelDownload() {}
    /** The Type the number sheet opened or closed (reading pauses while it is up). */
    fun typing(open: Boolean) {}
    /** Where the guide box is drawn, in pixels of the screen's own area (the preview fills it): only that part is read. */
    fun guide(box: BarcodeReader.Box, viewW: Float, viewH: Float) {}
}

/**
 * The barcode scan (§2.6): always-dark camera chrome like the coach, `SCAN A BARCODE`, a wide guide box with
 * corner ticks at one fixed place below the top bar (it never moves between states, and only the picture inside it
 * is read), a torch toggle, and a panel underneath: the hint and "Looked up on this phone", the barcode data's card
 * when it isn't downloaded (nothing is fetched before that tap), or Not found with Add as my food. The panel's
 * text scrolls; its buttons are pinned under it, so big text never hides them.
 * [preview] is the camera picture (a plain dark box in screenshots and tests).
 */
@Composable
fun BarcodeScreen(
    ui: BarcodeUi,
    actions: BarcodeActions,
    preview: @Composable () -> Unit,
    toast: ToastState = rememberToast(),
    /** Opens with the number sheet up (screenshots). */
    initialTyping: Boolean = false,
    initialTyped: String = "",
) {
    val c = Kt.colors
    val margin = screenMargin()
    val density = LocalDensity.current
    var typing by rememberSaveable { mutableStateOf(initialTyping) }
    val openTyping = { typing = true; actions.typing(true) }
    var outer by remember { mutableStateOf<Pair<Offset, IntSize>?>(null) }
    var area by remember { mutableStateOf<Pair<Offset, IntSize>?>(null) }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.bg).onGloballyPositioned { outer = it.positionInRoot() to it.size },
    ) {
        val boxW = minOf(maxWidth * 0.84f, 420.dp)
        val boxH = boxW * 0.46f
        val areaH = boxH + 48.dp
        // The analysis band follows the box as drawn.
        val o = outer
        val g = area
        LaunchedEffect(o, g, boxW) {
            if (o != null && g != null) {
                val bw = with(density) { boxW.toPx() }
                val bh = with(density) { boxH.toPx() }
                val left = g.first.x - o.first.x + (g.second.width - bw) / 2
                val top = g.first.y - o.first.y + (g.second.height - bh) / 2
                actions.guide(BarcodeReader.Box(left, top, left + bw, top + bh), o.second.width.toFloat(), o.second.height.toFloat())
            }
        }
        if (ui.camera) preview()
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().background(c.bg.copy(alpha = 0.72f)).windowInsetsPadding(WindowInsets.statusBars)) {
                KtTopBar(onBack = actions::back, annotation = stringResource(R.string.food_barcode)) {
                    if (ui.hasTorch && ui.camera) {
                        KtIconButton(
                            if (ui.torch) TorchOn else TorchOff,
                            stringResource(if (ui.torch) R.string.barcode_torch_off else R.string.barcode_torch_on),
                            { actions.torch(!ui.torch) },
                        )
                    }
                }
            }
            val areaModifier = Modifier.fillMaxWidth().height(areaH).onGloballyPositioned { area = it.positionInRoot() to it.size }
            when {
                ui.camera -> ScanGuide(boxW, boxH, areaModifier)
                ui.cameraFailed -> Box(areaModifier, contentAlignment = Alignment.Center) {
                    // The picture that would be here: a dimmed barcode, so the screen doesn't look broken.
                    Icon(BarcodeIcon, null, tint = c.inkMuted.copy(alpha = 0.5f), modifier = Modifier.size(boxH * 0.6f))
                }
                else -> Spacer(areaModifier)
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(if (ui.camera) Color.Black.copy(alpha = 0.45f) else Color.Transparent)) {
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(c.bg.copy(alpha = 0.86f)).navigationBarsPadding(),
                ) {
                    val scroll = rememberScrollState()
                    val nf = ui.notFound
                    val bigText = density.fontScale >= 1.3f
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll)
                            .padding(start = margin, end = margin, top = 12.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when {
                            nf != null -> NotFoundCard(nf, ui)
                            ui.cameraFailed -> Text(stringResource(R.string.barcode_no_camera), style = Kt.type.body, color = c.ink)
                            ui.typingOnly -> Unit
                            else -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.barcode_hint), style = Kt.type.body, color = c.ink, textAlign = TextAlign.Center)
                                Text(stringResource(R.string.barcode_on_phone), style = Kt.type.bodyS, color = c.inkMuted, textAlign = TextAlign.Center)
                            }
                        }
                        // With a Not found card up, its own Download line offers the data (one accent button per panel).
                        if (!ui.pack.installed && nf == null) {
                            DataCard(
                                ui.pack, ui.wifiOnly, foodActions(actions),
                                wifiNote = false,
                                title = stringResource(R.string.barcode_data_title),
                                about = stringResource(R.string.barcode_data_body),
                                privacy = if (bigText) "" else stringResource(R.string.barcode_data_private),
                                withActions = false,
                            )
                        }
                    }
                    // The buttons stay in view; a hairline marks where the text scrolls under them.
                    if (scroll.maxValue > 0) Hairline()
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (nf != null) {
                            NotFoundActions(nf, ui, actions, onType = openTyping)
                        } else {
                            if (!ui.pack.installed) DataCardActions(ui.pack, ui.wifiOnly, foodActions(actions))
                            // The only way on without a camera (and no data download to offer): the filled button.
                            val onlyPath = !ui.camera && ui.pack.installed
                            KtButton(
                                stringResource(R.string.barcode_type), openTyping, Modifier.fillMaxWidth(),
                                style = if (onlyPath) KtButtonStyle.Primary else KtButtonStyle.Outlined, tall = onlyPath,
                            )
                        }
                    }
                }
            }
        }
        KtToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
    if (typing) {
        TypeNumberSheet(
            initialTyped,
            onLookUp = { code -> typing = false; actions.lookUp(code) },
            onDismiss = { typing = false; actions.typing(false) },
        )
    }
}

private fun foodActions(actions: BarcodeActions) = object : FoodActions {
    override fun download(mobileDataOnce: Boolean) = actions.download(mobileDataOnce)
    override fun cancelDownload() = actions.cancelDownload()
}

/** "This barcode isn't in the offline data yet": the number and why (the data may not be downloaded yet). */
@Composable
private fun NotFoundCard(nf: BarcodeLookup.NotFound, ui: BarcodeUi) {
    val c = Kt.colors
    KtCard(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        AnnotationText(stringResource(R.string.barcode_code, nf.code))
        Spacer(Modifier.height(6.dp))
        // Once the data has arrived the number is looked up again; until then the card doesn't say it's missing.
        val packThere = nf.packInstalled || ui.pack.installed
        Text(
            stringResource(if (packThere) R.string.barcode_not_found else R.string.barcode_not_found_nopack),
            style = Kt.type.title, color = c.ink,
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.barcode_add_mine_sub), style = Kt.type.bodyS, color = c.inkMuted)
    }
}

/** Not found's buttons: Add as my food, the barcode data's download (outlined) and Scan again (Type the number with no camera). */
@Composable
private fun NotFoundActions(nf: BarcodeLookup.NotFound, ui: BarcodeUi, actions: BarcodeActions, onType: () -> Unit) {
    KtButton(stringResource(R.string.barcode_add_mine), { actions.addAsMine(nf.code) }, Modifier.fillMaxWidth(), tall = true)
    val pack = ui.pack
    if (!pack.installed && pack.downloadBytes != null) {
        when (pack.progress.state) {
            PackProgress.State.RUNNING, PackProgress.State.WAITING -> {
                AnnotationText(
                    if (pack.progress.state == PackProgress.State.RUNNING) stringResource(R.string.food_data_progress, (pack.progress.fraction * 100).toInt())
                    else stringResource(R.string.food_data_waiting),
                )
                if (pack.progress.state == PackProgress.State.WAITING && ui.wifiOnly && pack.metered) {
                    KtButton(stringResource(R.string.food_data_mobile_once), { actions.download(true) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            }
            else -> {
                KtButton(
                    stringResource(R.string.barcode_data_button, DietFormat.mb(pack.downloadBytes)), { actions.download(false) },
                    Modifier.fillMaxWidth(), style = KtButtonStyle.Outlined,
                )
                if (ui.wifiOnly && pack.metered) {
                    KtButton(stringResource(R.string.food_data_mobile_once), { actions.download(true) }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
                }
            }
        }
    }
    if (ui.camera) {
        KtButton(stringResource(R.string.barcode_scan_again), actions::scanAgain, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    } else {
        KtButton(stringResource(R.string.barcode_type), { actions.scanAgain(); onType() }, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
    }
}

/**
 * Type the number: digits with the GS1 check digit checked before any lookup (a UPC-E as printed is accepted).
 * The keyboard's action key looks it up too. A wrong number is shown as an error (icon, red edge, read once by TalkBack).
 */
@Composable
private fun TypeNumberSheet(initial: String, onLookUp: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf(initial) }
    var tried by rememberSaveable { mutableStateOf(initial.isNotEmpty()) }
    val problem = Gtin.problem(typed)
    val submit = { tried = true; if (problem == null) onLookUp(Gtin.clean(typed)) }
    KtSheet(onDismiss) {
        SheetTitle(stringResource(R.string.barcode_type_sheet))
        DietField(
            stringResource(R.string.barcode_type_title), typed, { typed = it }, number = true, maxDigits = 14,
            hint = stringResource(R.string.barcode_type_hint),
            error = problem?.takeIf { tried && it != Gtin.Problem.EMPTY }?.let { stringResource(problemText(it)) },
            onDone = { if (typed.isNotEmpty()) submit() },
            showLabel = false,
        )
        Spacer(Modifier.height(16.dp))
        KtButton(stringResource(R.string.barcode_look_up), submit, Modifier.fillMaxWidth(), tall = true, enabled = typed.isNotEmpty())
        Spacer(Modifier.height(8.dp))
    }
}

private fun problemText(p: Gtin.Problem): Int = when (p) {
    Gtin.Problem.NOT_DIGITS -> R.string.barcode_err_digits
    Gtin.Problem.LENGTH, Gtin.Problem.EMPTY -> R.string.barcode_err_length
    Gtin.Problem.CHECK_DIGIT -> R.string.barcode_err_check
}

/**
 * The guide box ([boxW] × [boxH], centred in this area) with the picture around it dimmed, hairline edges and
 * heavier corner ticks. Decorative only (the hint says what to do).
 */
@Composable
fun ScanGuide(boxW: Dp, boxH: Dp, modifier: Modifier = Modifier, plumb: Boolean = true) {
    val c = Kt.colors
    Canvas(modifier.clearAndSetSemantics {}) {
        val bw = boxW.toPx()
        val bh = boxH.toPx()
        val left = (size.width - bw) / 2
        val top = (size.height - bh) / 2
        val dim = Color.Black.copy(alpha = 0.45f)
        drawRect(dim, Offset.Zero, Size(size.width, top))
        drawRect(dim, Offset(0f, top + bh), Size(size.width, size.height - top - bh))
        drawRect(dim, Offset(0f, top), Size(left, bh))
        drawRect(dim, Offset(left + bw, top), Size(size.width - left - bw, bh))
        val hair = 1.dp.toPx()
        drawRoundRect(c.ink.copy(alpha = 0.55f), Offset(left, top), Size(bw, bh), CornerRadius(4.dp.toPx()), style = Stroke(hair))
        val tick = 22.dp.toPx()
        val heavy = 3.dp.toPx()
        for ((x, dx) in listOf(left to 1f, left + bw to -1f)) for ((y, dy) in listOf(top to 1f, top + bh to -1f)) {
            drawLine(c.ink, Offset(x, y), Offset(x + dx * tick, y), heavy, StrokeCap.Round)
            drawLine(c.ink, Offset(x, y), Offset(x, y + dy * tick), heavy, StrokeCap.Round)
        }
        // A plumb line across the middle, the ruler idiom's one accent (the barcode's; a plate needs none).
        if (plumb) drawLine(c.accent.copy(alpha = 0.9f), Offset(left + 12.dp.toPx(), top + bh / 2), Offset(left + bw - 12.dp.toPx(), top + bh / 2), hair * 1.5f)
    }
}

/** Before the camera is allowed: what the scan does with the camera, Allow camera (or Open settings), Type the number. */
@Composable
fun BarcodePermissionScreen(denied: Boolean, settingsOnly: Boolean, onAllow: () -> Unit, onType: () -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(
        topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.food_barcode)) },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding().padding(horizontal = margin, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KtButton(
                    stringResource(if (settingsOnly) R.string.barcode_perm_settings else R.string.barcode_perm_allow), onAllow,
                    Modifier.fillMaxWidth(), icon = KtIcons.Camera, tall = true,
                )
                KtButton(stringResource(R.string.barcode_type), onType, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Headline(stringResource(R.string.barcode_perm_title))
            BarcodePlate()
            Text(stringResource(R.string.barcode_perm_body), style = Kt.type.body, color = c.ink)
            if (denied) Text(stringResource(R.string.barcode_perm_denied), style = Kt.type.body, color = c.inkMuted)
        }
    }
}

/** A drawn barcode on a ruled plate (no photo, no stock art): bars of the GS1 widths with the guide's corner ticks. */
@Composable
private fun BarcodePlate() {
    val c = Kt.colors
    Box(
        Modifier.fillMaxWidth().height(132.dp).background(c.surface, KtShape.card).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth(0.62f).height(84.dp)) {
            // A decorative EAN-style pattern: guards at both ends and the middle, bars one to three modules wide.
            val pattern = "101011000101000110100111000110110001101011101010100111011100101110010111001110010100111001110101"
            val m = size.width / pattern.length
            pattern.forEachIndexed { i, ch ->
                if (ch == '1') drawRect(c.ink, Offset(i * m, 0f), Size(m, size.height))
            }
        }
        ScanTicks(Modifier.fillMaxWidth(0.74f).height(108.dp))
    }
}

@Composable
internal fun ScanTicks(modifier: Modifier) {
    val c = Kt.colors
    Canvas(modifier) {
        val tick = 16.dp.toPx()
        val heavy = 2.5.dp.toPx()
        for ((x, dx) in listOf(0f to 1f, size.width to -1f)) for ((y, dy) in listOf(0f to 1f, size.height to -1f)) {
            drawLine(c.inkMuted, Offset(x, y), Offset(x + dx * tick, y), heavy, StrokeCap.Round)
            drawLine(c.inkMuted, Offset(x, y), Offset(x, y + dy * tick), heavy, StrokeCap.Round)
        }
        drawLine(c.accent, Offset(8.dp.toPx(), size.height / 2), Offset(size.width - 8.dp.toPx(), size.height / 2), 1.5.dp.toPx())
    }
}

/** A barcode on the 24dp grid (bars of two widths), 1.75dp strokes like the kit's icons. */
val BarcodeIcon: ImageVector by lazy {
    ImageVector.Builder("Barcode", 24.dp, 24.dp, 24f, 24f).apply {
        // Corner brackets.
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f, strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round) {
            moveTo(3f, 7.5f); lineTo(3f, 4f); lineTo(6.5f, 4f)
            moveTo(17.5f, 4f); lineTo(21f, 4f); lineTo(21f, 7.5f)
            moveTo(21f, 16.5f); lineTo(21f, 20f); lineTo(17.5f, 20f)
            moveTo(6.5f, 20f); lineTo(3f, 20f); lineTo(3f, 16.5f)
        }
        // Bars.
        path(fill = SolidColor(Color.Black)) {
            for ((x, w) in listOf(6.5f to 1.2f, 8.6f to 2.2f, 11.7f to 1.2f, 13.8f to 1.2f, 15.6f to 2.2f)) {
                moveTo(x, 7.5f); lineTo(x + w, 7.5f); lineTo(x + w, 16.5f); lineTo(x, 16.5f); close()
            }
        }
    }.build()
}

/** A torch: lit (filled, with rays) when on, an unlit outline when off (not struck out: it's there, just off). */
private fun torch(lit: Boolean): ImageVector = ImageVector.Builder(if (lit) "TorchOn" else "TorchOff", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = if (lit) SolidColor(Color.Black) else null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f, strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round) {
        moveTo(8f, 9f); lineTo(16f, 9f); lineTo(14.5f, 13f); lineTo(14.5f, 21f); lineTo(9.5f, 21f); lineTo(9.5f, 13f); close()
    }
    if (lit) {
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.75f, strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round) {
            moveTo(12f, 2.5f); lineTo(12f, 5.5f)
            moveTo(6f, 4.5f); lineTo(7.8f, 6.6f)
            moveTo(18f, 4.5f); lineTo(16.2f, 6.6f)
        }
    }
}.build()

private val TorchOn: ImageVector by lazy { torch(true) }
private val TorchOff: ImageVector by lazy { torch(false) }
