package app.klabs.kinetry.diet.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.diet.vision.PhotoSuggestion
import app.klabs.kinetry.diet.vision.PhotoViewModel
import app.klabs.kinetry.ui.kit.AnnotationText
import app.klabs.kinetry.ui.kit.Headline
import app.klabs.kinetry.ui.kit.KtButton
import app.klabs.kinetry.ui.kit.KtButtonStyle
import app.klabs.kinetry.ui.kit.KtIcons
import app.klabs.kinetry.ui.kit.KtScreen
import app.klabs.kinetry.ui.kit.KtTopBar
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.kit.screenMargin
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KtShape
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import java.util.concurrent.Executors

/**
 * Photo suggestions as a destination (Beta, §2.7, §9): the camera explainer until the camera is allowed, then the
 * always-dark photo screen. Take photo captures one picture into memory (ImageCapture's in-memory callback; no
 * file), which the view model embeds and drops at once. A pick opens the serving sheet with S · M · L and the
 * other portions; only Add there logs (method PHOTO). Not here? Search (Search instead before any suggestion) goes to
 * food search for the same slot.
 */
@Composable
fun PhotoRoute(
    vm: DietViewModel,
    slot: MealSlot,
    onBack: () -> Unit,
    onSearch: () -> Unit,
) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val photoVm: PhotoViewModel = viewModel(factory = PhotoViewModel.factory(context))
    val shot by photoVm.shot.collectAsStateWithLifecycle()
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    fun deniedForGood(): Boolean {
        val activity = context.findActivity() ?: return false
        return prefs.getBoolean(DENIED, false) && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
    }
    // The model is opened only once the camera is allowed: a user who declines pays no load and no memory.
    LaunchedEffect(granted) { if (granted) photoVm.prepare() }
    var asked by rememberSaveable { mutableStateOf(!granted && prefs.getBoolean(DENIED, false)) }
    var settingsOnly by rememberSaveable { mutableStateOf(!granted && deniedForGood()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = !ok
        prefs.edit().putBoolean(DENIED, !ok).apply()
        settingsOnly = !ok && deniedForGood()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = has()
        if (granted && prefs.getBoolean(DENIED, false)) prefs.edit().putBoolean(DENIED, false).apply()
    }

    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var cameraFailed by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<FoodChoice?>(null) }
    val toast = rememberToast()
    val added = remember { mutableStateOf<FoodLogEntry?>(null) }
    added.value?.let { e ->
        val msg = stringResource(R.string.food_added, displayName(e.name, e.nameHi))
        val undo = stringResource(R.string.food_undo)
        LaunchedEffect(e.uid) {
            toast.show(msg, undo) { vm.undoLog(e) }
            added.value = null
        }
    }
    val executor = remember { Executors.newSingleThreadExecutor { r -> Thread(r, "kinetry-photo") } }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    val actions = object : PhotoActions {
        override fun back() = onBack()
        override fun search() = onSearch()
        override fun retake() = photoVm.retake()
        override fun pick(s: PhotoSuggestion) { picked = s.choice }
        override fun retry() {
            // The camera comes back by being bound again; a model that failed opens again.
            if (cameraFailed) cameraFailed = false else photoVm.retry()
        }
        override fun take() {
            val c = capture ?: return
            takeInMemory(c, executor, onPhoto = { bmp, rot -> photoVm.captured(bmp, rot) }, onFailed = { cameraFailed = true })
        }
    }

    if (!granted) {
        PhotoPermissionScreen(
            denied = asked, settingsOnly = settingsOnly,
            onAllow = {
                if (!settingsOnly) launcher.launch(Manifest.permission.CAMERA)
                else runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            onSearch = onSearch,
            onBack = onBack,
        )
        return
    }
    val reduceMotion = if (Kt.reduceMotion) ReduceMotionChoice.ON else ReduceMotionChoice.OFF
    KinetryTheme(darkTheme = true, reduceMotion = reduceMotion) {
        PhotoScreen(
            shot, actions,
            preview = { CaptureFeed(onBound = { capture = it }, onFailed = { cameraFailed = true }) },
            cameraFailed = cameraFailed,
            toast = toast,
        )
        picked?.let { choice ->
            ServingSheet(
                choice, choice.defaultServing(), slot, ui.slots, ui.showKcal,
                showNutrients = ui.showNutrients,
                onAdd = { s, to ->
                    vm.log(choice, s, to, "PHOTO") { added.value = it }
                    vm.setSlot(to)
                    picked = null
                    photoVm.retake()
                },
                onDismiss = { picked = null },
            )
        }
    }
}

/**
 * One picture into memory: ImageCapture's in-memory callback (never OutputFileOptions, so no file is written),
 * turned into a bitmap and the camera buffer closed at once. The bitmap goes to [onPhoto], which recycles it.
 */
internal fun takeInMemory(
    capture: ImageCapture,
    executor: java.util.concurrent.Executor,
    onPhoto: (Bitmap, Int) -> Unit,
    onFailed: () -> Unit,
) {
    capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
        override fun onCaptureSuccess(image: ImageProxy) {
            val rotation = image.imageInfo.rotationDegrees
            // Throwable: an OutOfMemoryError decoding the frame must not crash the camera thread (the buffer is closed
            // either way, and the screen stays ready for another try).
            val bitmap = try { image.toBitmap() } catch (t: Throwable) { null } finally { image.close() }
            if (bitmap != null) onPhoto(bitmap, rotation)
        }

        override fun onError(exception: ImageCaptureException) {
            // A capture that failed (camera closed, busy) leaves the screen ready for another try.
            if (exception.imageCaptureError == ImageCapture.ERROR_CAMERA_CLOSED) onFailed()
        }
    })
}

/**
 * CameraX preview (FILL_CENTER) and in-memory still capture (about 640×480: the model sees 224×224, and a small frame
 * keeps the decode near 1.2 MB on low-RAM phones) on the back camera, bound to this screen.
 */
@Composable
private fun CaptureFeed(onBound: (ImageCapture) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val bound by rememberUpdatedState(onBound)
    val failed by rememberUpdatedState(onFailed)
    DisposableEffect(lifecycleOwner) {
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            try {
                val p = future.get().also { provider = it }
                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                if (!p.hasCamera(selector)) { failed(); return@addListener }
                val ratio = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                val preview = Preview.Builder().setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build()).build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val still = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(ratio)
                            .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                            .build(),
                    )
                    .build()
                p.unbindAll()
                p.bindToLifecycle(lifecycleOwner, selector, preview, still)
                bound(still)
            } catch (e: Exception) {
                failed()
            }
        }, main)
        onDispose {
            disposed = true
            runCatching { provider?.unbindAll() }
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

/** Before the camera is allowed: what the photo is used for, Allow camera (or Open settings), Search instead. */
@Composable
fun PhotoPermissionScreen(denied: Boolean, settingsOnly: Boolean, onAllow: () -> Unit, onSearch: () -> Unit, onBack: () -> Unit) {
    val c = Kt.colors
    val margin = screenMargin()
    KtScreen(
        topBar = { KtTopBar(onBack = onBack, annotation = stringResource(R.string.photo_title)) },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding().padding(horizontal = margin, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KtButton(
                    stringResource(if (settingsOnly) R.string.barcode_perm_settings else R.string.barcode_perm_allow), onAllow,
                    Modifier.fillMaxWidth(), icon = KtIcons.Camera, tall = true,
                )
                KtButton(stringResource(R.string.photo_search_instead), onSearch, Modifier.fillMaxWidth(), style = KtButtonStyle.Ghost)
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = margin).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Headline(stringResource(R.string.photo_perm_title))
                AnnotationText(stringResource(R.string.photo_beta), color = c.accent)
            }
            PlatePlate()
            Text(stringResource(R.string.photo_perm_body), style = Kt.type.body, color = c.ink)
            Text(stringResource(R.string.photo_switch_sub), style = Kt.type.bodyS, color = c.inkMuted)
            if (denied) Text(stringResource(R.string.photo_perm_denied), style = Kt.type.body, color = c.inkMuted)
        }
    }
}

/** A drawn plate inside the guide's corner ticks (no photo, no stock art): what the camera will be pointed at. */
@Composable
private fun PlatePlate() {
    val c = Kt.colors
    Box(
        Modifier.fillMaxWidth().height(132.dp).background(c.surface, KtShape.card).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(96.dp)) {
            val hair = 1.5.dp.toPx()
            val r = size.minDimension / 2
            drawCircle(c.ink, r - hair, style = Stroke(hair))
            drawCircle(c.inkMuted, r * 0.68f, style = Stroke(hair))
            // A katori on the plate and a roti beside it, in outline.
            drawCircle(c.inkMuted, r * 0.22f, center = Offset(center.x - r * 0.26f, center.y - r * 0.18f), style = Stroke(hair))
            drawCircle(c.inkMuted, r * 0.26f, center = Offset(center.x + r * 0.22f, center.y + r * 0.2f), style = Stroke(hair))
        }
        ScanTicks(Modifier.size(width = 132.dp, height = 116.dp))
    }
}

private const val PREFS = "diet_photo"
private const val DENIED = "camera_denied"

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
