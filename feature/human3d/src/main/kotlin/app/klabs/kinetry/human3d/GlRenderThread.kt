package app.klabs.kinetry.human3d

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Choreographer
import android.view.Surface
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.RenderException
import app.klabs.kinetry.core.render3d.ViewerController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One GL thread per surface (R10): its own EGL context (GLES 3, MSAA as the tier asks, falling back to fewer
 * samples and then none, never a crash), frames paced by the Choreographer on this thread with the vsync's own
 * timestamp, rendering only while something changes ([ViewerController]). Only one thread moves the controller's
 * clock at a time: a thread claims it when it is visible and ready, and lets go when hidden or stopped (F3). A lost
 * context (EGL_CONTEXT_LOST after a power event) is rebuilt once from the assets in memory (S1). Any other EGL or GL
 * failure, a shader that won't build, or a GL error that sticks (checked every 30 frames: the watchdog) ends the
 * thread and calls [onFailure] on the main thread, so the screen falls back to the 2D drawing.
 */
class GlRenderThread(
    private val surface: Surface,
    @Volatile private var width: Int,
    @Volatile private var height: Int,
    private val assets: HumanRenderer.Assets,
    private val controller: ViewerController,
    private val samples: Int,
    @Volatile private var look: HumanRenderer.Look,
    @Volatile private var tone: Int,
    private val onFirstFrame: () -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : Choreographer.FrameCallback {
    private val thread = HandlerThread("h3d-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var renderer: HumanRenderer? = null
    private var choreographer: Choreographer? = null
    @Volatile private var running = false
    /** [stop] was called: a [start] still setting up bails out instead of taking the window (S2). */
    @Volatile private var stopping = false
    @Volatile private var visible = true
    private var config: EGLConfig? = null
    private var contextRebuilds = 0
    /** The cap last passed to Surface.setFrameRate (API 30+), 0 before the first frame. */
    private var rateSet = 0
    private var ticking = false
    private var frames = 0L
    private var firstShown = false
    private var toneSet = -1
    /** Muscles mode (M4): what the UI wants and what the renderer has; applied on this thread at the next frame. */
    @Volatile private var musclesWanted: MuscleView? = null
    private var musclesApplied: MuscleView? = null
    /** Called on the main thread when the muscles can't be bound to this body (a pack for another LOD or body). */
    @Volatile var onMusclesFailed: ((Throwable) -> Unit)? = null

    /** Samples the EGL config really has (0 when the phone gave none). */
    @Volatile var actualSamples = 0; private set

    fun start() {
        handler.post {
            try {
                initEgl()
                newRenderer()
                choreographer = Choreographer.getInstance()
                if (stopping) return@post
                running = true
                if (visible) controller.claim(this)
                wakeOnThread()
            } catch (t: Throwable) {
                fail(t)
            }
        }
    }

    /** Called by [ViewerController]'s wake hook: asks for a vsync if the loop is idle. Any thread. */
    fun wake() { handler.post { wakeOnThread() } }

    private fun wakeOnThread() {
        if (!running || !visible || ticking) return
        ticking = true
        choreographer?.postFrameCallback(this)
    }

    fun resize(w: Int, h: Int) {
        width = w; height = h
        controller.invalidate()
    }

    fun setLook(l: HumanRenderer.Look) { look = l; controller.invalidate() }
    fun setTone(t: Int) { tone = t; controller.invalidate() }

    /** Muscles mode on, off, or its highlight changed (any thread): applied at the next frame, which poses again. */
    fun setMuscles(v: MuscleView?) {
        if (v === musclesWanted) return
        musclesWanted = v
        controller.surfaceChanged()
    }

    private fun applyMuscles(r: HumanRenderer) {
        val want = musclesWanted
        if (want === musclesApplied) return
        val had = musclesApplied
        musclesApplied = want
        try {
            if (want?.data !== had?.data) r.setMuscles(want?.data)
        } catch (e: app.klabs.kinetry.core.human3d.KMeshFormatException) {
            // a muscles file that doesn't fit this body: skin only, the UI says why (the 3D view itself carries on)
            r.setMuscles(null)
            r.showMuscles = false
            onMusclesFailed?.let { cb -> main.post { cb(e) } }
            return
        }
        r.setHighlight(want?.levels ?: FloatArray(0))
        r.showMuscles = want != null && want.show
    }

    private fun newRenderer() {
        val r = HumanRenderer(AndroidGles())
        renderer = r
        r.setup(assets)
        r.setClip(controller.clip)
    }

    /**
     * Off screen or the activity paused: no frames at all until [setVisible] true. Shown again, this thread takes
     * the controller's clock (from the other surface, say) and poses before it draws.
     */
    fun setVisible(v: Boolean) {
        visible = v
        handler.post {
            if (!running) return@post
            if (v) { controller.claim(this); wakeOnThread() } else controller.release(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        ticking = false
        if (!running || !visible) return
        val r = renderer ?: return
        try {
            if (toneSet != tone) { r.setTone(tone); toneSet = tone }
            applyMuscles(r)
            frameRate(controller.fpsCap)
            val d = controller.frame(this, frameTimeNanos)
            // a renderer that never posed (it just took the clock from the other surface while paused) poses first
            if (d.pose || (d.draw && !r.posed)) r.pose(controller.time)
            // the camera step runs under the controller's frame lock, and not at all once the other surface took over (R1-b)
            if (d.draw && controller.aim(this, r, width, height)) {
                r.drawAimed(0, width, height, look)
                if (!EGL14.eglSwapBuffers(display, eglSurface)) {
                    val e = EGL14.eglGetError()
                    // the surface went away under us (it is being destroyed): stop quietly
                    if (e == EGL14.EGL_BAD_SURFACE || e == EGL14.EGL_BAD_NATIVE_WINDOW) { running = false; return }
                    // a lost context (power events): rebuild it once from the assets in memory, then draw again
                    if (e == EGL_CONTEXT_LOST && contextRebuilds++ == 0) { rebuild(); return }
                    throw RenderException("eglSwapBuffers 0x${Integer.toHexString(e)}")
                }
                frames++
                if (frames % WATCHDOG_EVERY == 1L) r.checkError("frame $frames")
                if (!firstShown) { firstShown = true; main.post(onFirstFrame) }
            }
            if (d.keepTicking) { ticking = true; choreographer?.postFrameCallback(this) }
        } catch (t: Throwable) {
            fail(t)
        }
    }

    /** API 30+: ask the panel for the cap (a 90 Hz screen may drop to 60 rather than draw every vsync: F1). */
    private fun frameRate(cap: Int) {
        if (cap == rateSet || Build.VERSION.SDK_INT < 30) return
        rateSet = cap
        runCatching { surface.setFrameRate(cap.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
    }

    /** EGL_CONTEXT_LOST: a new context and renderer on the same window; the pose and frame come again. */
    private fun rebuild() {
        runCatching { renderer?.release() }
        renderer = null
        releaseEgl()
        initEgl()
        newRenderer()
        toneSet = -1
        musclesApplied = null
        controller.surfaceChanged()
        ticking = true
        choreographer?.postFrameCallback(this)
    }

    /**
     * Ends the thread and frees the context; safe from any thread, more than once. Waits (at most 2 s: a low-end
     * GPU's setup can take that long) for the GL thread to let go of the window, as SurfaceView asks of
     * surfaceDestroyed.
     */
    fun stop() {
        stopping = true
        running = false
        val latch = CountDownLatch(1)
        val posted = handler.post {
            controller.release(this)
            choreographer?.removeFrameCallback(this)
            runCatching { renderer?.release() }
            renderer = null
            releaseEgl()
            thread.quitSafely()
            latch.countDown()
        }
        if (posted && Looper.myLooper() != thread.looper) latch.await(STOP_WAIT_MS, TimeUnit.MILLISECONDS)
    }

    private fun fail(t: Throwable) {
        running = false
        controller.release(this)
        runCatching { renderer?.release() }
        renderer = null
        releaseEgl()
        thread.quitSafely()
        main.post { onFailure(t) }
    }

    private fun initEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw RenderException("no EGL display")
        val v = IntArray(2)
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw RenderException("eglInitialize")
        val config = this.config ?: chooseConfig() ?: throw RenderException("no GLES 3 EGL config")
        this.config = config
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw RenderException("eglCreateContext 0x${Integer.toHexString(EGL14.eglGetError())}")
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) throw RenderException("eglCreateWindowSurface 0x${Integer.toHexString(EGL14.eglGetError())}")
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) throw RenderException("eglMakeCurrent")
        EGL14.eglSwapInterval(display, 1)
    }

    /**
     * 24-bit depth with the tier's samples, then fewer, then none; only then 16-bit (S7: 16-bit depth steps are a
     * few mm at the camera's distance, so soles and hair cards could fight). [actualSamples] is the config's own.
     */
    private fun chooseConfig(): EGLConfig? {
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        for (depth in intArrayOf(24, 16)) for (s in listOf(samples, 2, 0).distinct().filter { it <= samples }) {
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, depth,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_SAMPLE_BUFFERS, if (s > 0) 1 else 0,
                EGL14.EGL_SAMPLES, s,
                EGL14.EGL_NONE,
            )
            if (EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0 && configs[0] != null) {
                val got = IntArray(1)
                actualSamples = if (EGL14.eglGetConfigAttrib(display, configs[0], EGL14.EGL_SAMPLES, got, 0)) got[0] else s
                return configs[0]
            }
        }
        return null
    }

    private fun releaseEgl() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        display = EGL14.EGL_NO_DISPLAY
    }

    companion object {
        /** The watchdog reads glGetError every this many frames (it can stall the pipeline, so not every frame). */
        const val WATCHDOG_EVERY = 30L
        const val STOP_WAIT_MS = 2_000L
        /** EGL_CONTEXT_LOST (EGL 1.4). */
        const val EGL_CONTEXT_LOST = 0x300E
    }
}
