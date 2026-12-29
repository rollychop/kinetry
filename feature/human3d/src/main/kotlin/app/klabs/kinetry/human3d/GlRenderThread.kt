package app.klabs.kinetry.human3d

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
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
 * timestamp, rendering only while something changes ([ViewerController]). Any EGL or GL failure, a shader that
 * won't build, or a GL error that sticks (checked every 30 frames: the watchdog) ends the thread and calls
 * [onFailure] on the main thread, so the screen falls back to the 2D drawing.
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
    @Volatile private var visible = true
    private var ticking = false
    private var frames = 0L
    private var firstShown = false
    private var toneSet = -1

    /** Samples the EGL config really has (0 when the phone gave none). */
    @Volatile var actualSamples = 0; private set

    fun start() {
        handler.post {
            try {
                initEgl()
                val r = HumanRenderer(AndroidGles())
                renderer = r
                r.setup(assets)
                r.setClip(controller.clip)
                choreographer = Choreographer.getInstance()
                running = true
                controller.surfaceChanged()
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

    /** Off screen or the activity paused: no frames at all until [setVisible] true. */
    fun setVisible(v: Boolean) {
        visible = v
        if (v) controller.invalidate()
    }

    override fun doFrame(frameTimeNanos: Long) {
        ticking = false
        if (!running || !visible) return
        val r = renderer ?: return
        try {
            if (toneSet != tone) { r.setTone(tone); toneSet = tone }
            val d = controller.frame(frameTimeNanos)
            if (d.pose) r.pose(controller.time)
            if (d.draw) {
                r.draw(0, width, height, controller.camera, look)
                if (!EGL14.eglSwapBuffers(display, eglSurface)) {
                    val e = EGL14.eglGetError()
                    // the surface went away under us (it is being destroyed): stop quietly; anything else fails
                    if (e == EGL14.EGL_BAD_SURFACE || e == EGL14.EGL_BAD_NATIVE_WINDOW) { running = false; return }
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

    /**
     * Ends the thread and frees the context; safe from any thread, more than once. Waits (at most 500 ms) for the
     * GL thread to let go of the window, as SurfaceView asks of surfaceDestroyed.
     */
    fun stop() {
        running = false
        val latch = CountDownLatch(1)
        val posted = handler.post {
            choreographer?.removeFrameCallback(this)
            runCatching { renderer?.release() }
            renderer = null
            releaseEgl()
            thread.quitSafely()
            latch.countDown()
        }
        if (posted && Looper.myLooper() != thread.looper) latch.await(500, TimeUnit.MILLISECONDS)
    }

    private fun fail(t: Throwable) {
        running = false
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
        val config = chooseConfig() ?: throw RenderException("no GLES 3 EGL config")
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) throw RenderException("eglCreateContext 0x${Integer.toHexString(EGL14.eglGetError())}")
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) throw RenderException("eglCreateWindowSurface 0x${Integer.toHexString(EGL14.eglGetError())}")
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) throw RenderException("eglMakeCurrent")
        EGL14.eglSwapInterval(display, 1)
    }

    /** The tier's samples, then fewer, then none; 24-bit depth, then 16. */
    private fun chooseConfig(): EGLConfig? {
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        for (s in listOf(samples, 2, 0).distinct().filter { it <= samples }) for (depth in intArrayOf(24, 16)) {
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
                actualSamples = s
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
    }
}
