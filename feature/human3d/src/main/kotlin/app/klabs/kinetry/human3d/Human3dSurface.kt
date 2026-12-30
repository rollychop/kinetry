package app.klabs.kinetry.human3d

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.AndroidEmbeddedExternalSurface
import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.AndroidExternalSurfaceScope
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.klabs.kinetry.core.render3d.FramePolicy
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.RenderTier
import app.klabs.kinetry.core.render3d.ViewerController
import kotlinx.coroutines.awaitCancellation
import java.util.concurrent.atomic.AtomicReference

/**
 * Screenshot tests can't run GL (Robolectric): with a poster here, the surface draws this picture instead (an
 * llvmpipe render of the same view, tools/render-test). Null in the app.
 */
val LocalH3dPoster = staticCompositionLocalOf<H3dPosters?> { null }

/** Tests only: told the viewer's controller when the tile makes one (to check what gestures do to the camera). */
val LocalH3dControllerSpy = staticCompositionLocalOf<((app.klabs.kinetry.core.render3d.ViewerController) -> Unit)?> { null }

/**
 * The inline card's (4:3) and the full-screen viewer's (portrait) test posters; [muscles] / [musclesFull] stand in
 * for Muscles mode (M4) when the test has them.
 */
class H3dPosters(val inline: Painter, val full: Painter, val muscles: Painter? = null, val musclesFull: Painter? = null)

/**
 * Muscles mode for the GL thread (M4): the loaded muscles of this body's LOD, the move's highlight per group
 * ([app.klabs.kinetry.core.human3d.MuscleMap.levelsFor], the pack's group order) and whether they show now.
 */
class MuscleView(val data: app.klabs.kinetry.core.human3d.KMuscles, val levels: FloatArray, val show: Boolean)

/** The controller's wake hook goes to whichever GL thread is live (inline card or full screen). */
class WakeHub {
    @Volatile var target: (() -> Unit)? = null
    fun wake() { target?.invoke() }
}

/**
 * Hosts the 3D view on a surface of its own: SurfaceView ([embedded] false, the full-screen viewer) or TextureView
 * (the inline card, so it scrolls with the page), R10. One [GlRenderThread] per surface; it draws only while
 * [active], the activity is resumed, and the surface exists.
 */
@Composable
internal fun Human3dSurface(
    /** Null only while a test poster stands in (no GL then). */
    assets: HumanRenderer.Assets?,
    controller: ViewerController,
    hub: WakeHub,
    embedded: Boolean,
    tier: RenderTier,
    look: HumanRenderer.Look,
    tone: Int,
    active: Boolean,
    onFirstFrame: () -> Unit,
    onFailure: (Throwable) -> Unit,
    modifier: Modifier = Modifier,
    /** Muscles mode (M4), null: skin only. */
    muscles: MuscleView? = null,
    /** The muscles couldn't be bound to this body: the view stays on the skin. */
    onMusclesFailed: (Throwable) -> Unit = {},
) {
    val poster = LocalH3dPoster.current
    if (poster != null) {
        val mp = if (muscles?.show == true) (if (embedded) poster.muscles else poster.musclesFull) else null
        Image(mp ?: if (embedded) poster.inline else poster.full, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
        LaunchedEffect(Unit) { onFirstFrame() }
        return
    }
    if (assets == null) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val visible = active && state.isAtLeast(Lifecycle.State.RESUMED)
    val thread = remember { AtomicReference<GlRenderThread?>() }
    val visibleNow by rememberUpdatedState(visible)
    val lookNow by rememberUpdatedState(look)
    val toneNow by rememberUpdatedState(tone)
    val first by rememberUpdatedState(onFirstFrame)
    val failure by rememberUpdatedState(onFailure)
    val musclesNow by rememberUpdatedState(muscles)
    val musclesFailed by rememberUpdatedState(onMusclesFailed)
    LaunchedEffect(muscles) { thread.get()?.setMuscles(muscles) }
    LaunchedEffect(visible) {
        val t = thread.get() ?: return@LaunchedEffect
        // shown: this thread takes the controller's clock (from the full-screen viewer, say) and gets its wakes
        if (visible) hub.target = t::wake
        t.setVisible(visible)
    }
    LaunchedEffect(look) { thread.get()?.setLook(look) }
    LaunchedEffect(tone) { thread.get()?.setTone(tone) }
    HeatWatcher(controller, tier)

    val init: AndroidExternalSurfaceScope.() -> Unit = {
        onSurface { surface, w, h ->
            val t = GlRenderThread(surface, w, h, assets, controller, tier.samples, lookNow, toneNow, { first() }, { failure(it) })
            t.onMusclesFailed = { musclesFailed(it) }
            t.setMuscles(musclesNow)
            thread.set(t)
            if (visibleNow) hub.target = t::wake
            t.setVisible(visibleNow)
            t.start()
            surface.onChanged { nw, nh -> t.resize(nw, nh) }
            surface.onDestroyed {
                t.stop()
                thread.compareAndSet(t, null)
                if (hub.target == t::wake) hub.target = null
            }
            try {
                awaitCancellation()
            } finally {
                t.stop()
            }
        }
    }
    if (embedded) {
        AndroidEmbeddedExternalSurface(modifier, isOpaque = true, onInit = init)
    } else {
        AndroidExternalSurface(modifier, isOpaque = true, onInit = init)
    }
}

/**
 * Battery saver and the phone's heat set the frame cap (R10: 30 fps in Battery saver or at MODERATE heat; at SEVERE
 * the motion holds still). Thermal status is API 29+; on API 28 only Battery saver counts.
 */
@Composable
private fun HeatWatcher(controller: ViewerController, tier: RenderTier) {
    val context = LocalContext.current
    var thermal by remember { mutableIntStateOf(0) }
    var saver by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        saver = pm?.isPowerSaveMode == true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { saver = pm?.isPowerSaveMode == true }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        var listener: Any? = null
        if (Build.VERSION.SDK_INT >= 29 && pm != null) {
            thermal = pm.currentThermalStatus
            val l = PowerManager.OnThermalStatusChangedListener { thermal = it }
            pm.addThermalStatusListener(ContextCompat.getMainExecutor(context), l)
            listener = l
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            if (Build.VERSION.SDK_INT >= 29 && pm != null && listener != null) {
                pm.removeThermalStatusListener(listener as PowerManager.OnThermalStatusChangedListener)
            }
        }
    }
    LaunchedEffect(thermal, saver, tier) {
        controller.fpsCap = FramePolicy.fps(tier, saver, thermal)
        controller.motionAllowed = FramePolicy.motionAllowed(thermal)
        controller.invalidate()
    }
}
