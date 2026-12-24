package app.klabs.kinetry.diet.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.diet.MealSlot
import app.klabs.kinetry.diet.R
import app.klabs.kinetry.diet.barcode.BarcodeAnalyzer
import app.klabs.kinetry.diet.data.BarcodeLookup
import app.klabs.kinetry.diet.data.FoodChoice
import app.klabs.kinetry.diet.data.user.FoodLogEntry
import app.klabs.kinetry.ui.kit.rememberToast
import app.klabs.kinetry.ui.theme.Kt
import app.klabs.kinetry.ui.theme.KinetryTheme
import app.klabs.kinetry.ui.theme.ReduceMotionChoice
import java.util.concurrent.Executors

/**
 * The barcode scan as a destination (§2.6, §9.5): the camera explainer until the camera is allowed, then the
 * always-dark scan screen with CameraX bound to this screen's lifecycle (stopped whenever another screen is on
 * top). A read opens the serving sheet with the product, logged only on Add (method BARCODE). Not found offers
 * Add as my food, which opens the custom food form with the number filled in, so the next scan finds it.
 * Frames are read in memory and dropped; nothing is saved or sent, and no lookup leaves the phone.
 */
@Composable
fun BarcodeRoute(
    vm: DietViewModel,
    slot: MealSlot,
    onBack: () -> Unit,
    onAddAsMine: (String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    fun has() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has()) }
    // Denied for good on an earlier visit (the last answer was a denial, and the phone won't show the reason again):
    // Open settings from the start, instead of an Allow that returns at once with no dialog. Only the last result
    // counts: after an expired "Only this time" grant or a revoke in Settings, the dialog works, so Allow is shown.
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    fun deniedForGood(): Boolean {
        val activity = context.findActivity() ?: return false
        return prefs.getBoolean(DENIED, false) && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
    }
    var asked by rememberSaveable { mutableStateOf(!granted && prefs.getBoolean(DENIED, false)) }
    var settingsOnly by rememberSaveable { mutableStateOf(!granted && deniedForGood()) }
    var typingOnly by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = !ok
        prefs.edit().putBoolean(DENIED, !ok).apply()
        settingsOnly = !ok && deniedForGood()
    }
    // Back from the phone's settings with the camera allowed: the denial no longer holds.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = has()
        if (granted && prefs.getBoolean(DENIED, false)) prefs.edit().putBoolean(DENIED, false).apply()
    }

    var found by remember { mutableStateOf<FoodChoice?>(null) }
    var notFound by remember { mutableStateOf<BarcodeLookup.NotFound?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var cameraFailed by remember { mutableStateOf(false) }
    val toast = rememberToast()
    val added = remember { mutableStateOf<FoodLogEntry?>(null) }
    val analyzer = remember { mutableStateOf<BarcodeAnalyzer?>(null) }
    var typingOpen by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf<BarcodeAnalyzer.Guide?>(null) }
    val resume: () -> Unit = { analyzer.value?.paused = false }

    val onResult: (BarcodeLookup) -> Unit = { r ->
        when (r) {
            is BarcodeLookup.Found -> { notFound = null; found = r.choice }
            is BarcodeLookup.NotFound -> { found = null; notFound = r }
            // A typed number is checked before lookup; a scan is checked by the reader. Nothing to show.
            is BarcodeLookup.Invalid -> resume()
        }
    }
    // Not found because the barcode data wasn't there: once it arrives, the same number is looked up again.
    val packIn = ui.barcodePack.installed
    androidx.compose.runtime.LaunchedEffect(packIn) {
        val nf = notFound
        if (packIn && nf != null && !nf.packInstalled) vm.lookupBarcode(nf.code, onResult)
    }
    val onCode: (String) -> Unit = { code ->
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        vm.lookupBarcode(code, onResult)
    }

    added.value?.let { e ->
        val msg = stringResource(R.string.food_added, displayName(e.name, e.nameHi))
        val undo = stringResource(R.string.food_undo)
        androidx.compose.runtime.LaunchedEffect(e.uid) {
            toast.show(msg, undo) { vm.undoLog(e) }
            added.value = null
        }
    }

    val actions = object : BarcodeActions {
        override fun back() = onBack()
        override fun torch(on: Boolean) {
            torchOn = on
            camera?.cameraControl?.enableTorch(on)
        }
        override fun lookUp(code: String) {
            // The number sheet closes with the look-up, so reading is no longer held for typing.
            typingOpen = false
            analyzer.value?.paused = true
            vm.lookupBarcode(code, onResult)
        }
        override fun scanAgain() { notFound = null; resume() }
        override fun addAsMine(code: String) { notFound = null; onAddAsMine(code) }
        override fun download(mobileDataOnce: Boolean) = vm.downloadBarcode(mobileDataOnce)
        override fun cancelDownload() = vm.cancelBarcode()
        override fun typing(open: Boolean) {
            typingOpen = open
            // Nothing is read while the number is typed; closing the sheet resumes only if no result is up.
            if (open) analyzer.value?.paused = true else if (found == null && notFound == null) resume()
        }
        override fun guide(box: app.klabs.kinetry.diet.barcode.BarcodeReader.Box, viewW: Float, viewH: Float) {
            val g = BarcodeAnalyzer.Guide(box, viewW, viewH)
            guide = g
            analyzer.value?.guide = g
        }
    }

    val screenUi = BarcodeUi(
        pack = ui.barcodePack, wifiOnly = ui.settings.wifiOnly, torch = torchOn,
        hasTorch = camera?.cameraInfo?.hasFlashUnit() == true, notFound = notFound, cameraFailed = cameraFailed && !typingOnly,
        typingOnly = typingOnly || !granted,
    )
    when {
        granted || typingOnly -> {
            val reduceMotion = if (Kt.reduceMotion) ReduceMotionChoice.ON else ReduceMotionChoice.OFF
            KinetryTheme(darkTheme = true, reduceMotion = reduceMotion) {
                BarcodeScreen(
                    screenUi, actions,
                    preview = {
                        if (granted && !typingOnly) {
                            CameraFeed(
                                onCode = onCode,
                                onBound = { cam, a ->
                                    camera = cam
                                    a.guide = guide
                                    a.paused = typingOpen || found != null || notFound != null
                                    analyzer.value = a
                                    if (torchOn) cam.cameraControl.enableTorch(true)
                                },
                                onFailed = { cameraFailed = true },
                            )
                        }
                    },
                    toast = toast,
                    initialTyping = typingOnly,
                )
                found?.let { choice ->
                    ServingSheet(
                        choice, choice.defaultServing(), slot, ui.slots, ui.showKcal,
                        showNutrients = ui.showNutrients,
                        onAdd = { s, to ->
                            vm.log(choice, s, to, "BARCODE") { added.value = it }
                            vm.setSlot(to)
                            found = null
                            resume()
                        },
                        onDismiss = { found = null; resume() },
                    )
                }
            }
        }
        else -> BarcodePermissionScreen(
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
            onType = { typingOnly = true },
            onBack = onBack,
        )
    }
}

/**
 * CameraX preview (FILL_CENTER) and analysis (YUV, about 1280×720, keep only the latest frame) on the back camera,
 * bound to this screen's lifecycle; the analyzer runs on its own thread, which is shut down with the screen.
 */
@Composable
private fun CameraFeed(onCode: (String) -> Unit, onBound: (Camera, BarcodeAnalyzer) -> Unit, onFailed: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val code by rememberUpdatedState(onCode)
    val bound by rememberUpdatedState(onBound)
    val failed by rememberUpdatedState(onFailed)
    DisposableEffect(lifecycleOwner) {
        // One background-priority thread, so reading never competes with the screen.
        val executor = Executors.newSingleThreadExecutor { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "kinetry-barcode")
        }
        val main = ContextCompat.getMainExecutor(context)
        // Debug builds log the mean read time every 60 frames (real-phone check 49).
        val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        var frameNs = 0L
        var frameCount = 0
        val timing: ((Long) -> Unit)? = if (!debuggable) null else { ns ->
            frameNs += ns
            if (++frameCount == 60) {
                Log.d("KinetryBarcode", "read time %.1f ms per frame".format(frameNs / 60 / 1e6))
                frameNs = 0
                frameCount = 0
            }
        }
        lateinit var analyzer: BarcodeAnalyzer
        analyzer = BarcodeAnalyzer(
            // A read that finishes as the screen closes is dropped, not handed to a screen that is gone.
            onCode = { c -> main.execute { if (!analyzer.closed) code(c) } },
            onFrameNanos = timing,
        )
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var analysis: ImageAnalysis? = null
        var disposed = false
        future.addListener({
            if (disposed) return@addListener
            try {
                val p = future.get().also { provider = it }
                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                if (!p.hasCamera(selector)) { failed(); return@addListener }
                val ratio = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                val preview = Preview.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
                    .build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val a = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(ratio)
                            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                            .build(),
                    )
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                a.setAnalyzer(executor, analyzer)
                analysis = a
                p.unbindAll()
                val cam = p.bindToLifecycle(lifecycleOwner, selector, preview, a)
                bound(cam, analyzer)
            } catch (e: Exception) {
                failed()
            }
        }, main)
        onDispose {
            disposed = true
            analyzer.close()
            analysis?.clearAnalyzer()
            runCatching { provider?.unbindAll() }
            // The band's bytes are cleared on the analysis thread, after any read still running there.
            runCatching { executor.execute { analyzer.clearBand() } }
            executor.shutdown()
        }
    }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
}

private const val PREFS = "diet_barcode"
private const val DENIED = "camera_denied"

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
