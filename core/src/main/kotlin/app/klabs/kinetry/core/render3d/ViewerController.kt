package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.Move3d

/** Quality tiers (R10): what the device can carry. */
enum class RenderTier(val lod: Int, val samples: Int, val fps: Int) {
    HIGH(0, 4, 60),
    LOW(1, 2, 30);

    companion object {
        /** Auto: a phone with under 3 GB of memory (or one Android calls low-RAM) gets the low tier. */
        fun auto(totalMemBytes: Long, lowRamDevice: Boolean): RenderTier =
            if (lowRamDevice || totalMemBytes in 1 until 3_000_000_000L) LOW else HIGH
    }
}

/**
 * Frame caps (R10): 60 fps at most even on 120 Hz screens; 30 on the low tier, in Battery saver, or at thermal
 * status MODERATE or worse; at SEVERE or worse the motion stops (the view still turns on touch).
 * [thermal] is PowerManager's THERMAL_STATUS_* (0 none … 6 shutdown), 0 below API 29.
 */
object FramePolicy {
    const val THERMAL_MODERATE = 2
    const val THERMAL_SEVERE = 3

    fun fps(tier: RenderTier, powerSave: Boolean, thermal: Int): Int =
        if (powerSave || thermal >= THERMAL_MODERATE) 30 else tier.fps

    fun motionAllowed(thermal: Int): Boolean = thermal < THERMAL_SEVERE
}

/**
 * The viewer's clock and camera, shared by the UI thread (gestures, buttons, TalkBack actions) and the GL thread
 * (one [frame] per vsync from the Choreographer). Inputs are queued under a lock and applied at the start of the next
 * frame; the GL thread alone touches the camera and the time. Animation time comes from the vsync's timestamp, so
 * the motion keeps real speed whatever frames are skipped. Nothing is allocated per frame.
 *
 * Rendering happens only when something changed (the clip plays, the camera moves, a resize); otherwise [frame]
 * says to stop ticking, and the next input asks for a frame again ([onWake]).
 */
class ViewerController(val clip: Move3d, reduceMotion: Boolean, private val onWake: () -> Unit = {}) {
    val camera = OrbitCamera()

    /** What the GL thread does this vsync. */
    class Decision {
        /** Pose the body (time changed) before drawing. */
        var pose = false
        var draw = false
        /** Ask for another vsync. */
        var keepTicking = false
    }

    private val lock = Any()
    // queued input (UI thread)
    private var qYaw = 0f; private var qPitch = 0f; private var qZoom = 1f; private var qFling = Float.NaN
    private var qZoomX = 0f; private var qZoomY = 0f
    private var qPickX = Float.NaN; private var qPickY = Float.NaN
    private var qPreset: OrbitCamera.Preset? = null; private var qReset = false; private var qRotate = 0f
    private var qDirty = true
    private var qPlaying: Boolean = !reduceMotion
    private var qHalf = false
    private var qInsetTop = 0f; private var qInsetBottom = 0f
    @Volatile var instantMoves = reduceMotion

    /** Frames per second cap; set from [FramePolicy] by the host. */
    @Volatile var fpsCap = 60
    /** False at SEVERE heat: the motion holds still. */
    @Volatile var motionAllowed = true

    // GL thread state
    /** Seconds into the clip (looping). A still (Reduce motion) shows the bottom of the move. */
    @Volatile var time: Double = if (reduceMotion) bottomTime(clip) else 0.0
        private set
    private var lastFrame = 0L
    private var lastDraw = 0L
    private var posed = false
    private val decision = Decision()
    /** The last [VSYNC_WINDOW] gaps between ticks; their smallest is the screen's vsync period (skipped vsyncs are longer). */
    private val gaps = LongArray(VSYNC_WINDOW)
    private var gapAt = 0

    /**
     * The GL thread that may run [frame] now (inline card or full screen, F3). A thread that isn't the owner gets a
     * decision that draws nothing, so two threads never share the camera, the time or the pose.
     */
    @Volatile private var owner: Any? = null
    private val frameLock = Any()
    private val idle = Decision()

    // read by the UI (any thread)
    @Volatile var playing: Boolean = !reduceMotion; private set
    @Volatile var halfSpeed = false; private set
    @Volatile var facing: OrbitCamera.Preset = OrbitCamera.Preset.THREE_QUARTER; private set
    @Volatile var zoomNow = 1f; private set
    /** The camera's yaw and pitch after the last frame, for saving the view. */
    @Volatile var yawNow = OrbitCamera.DEFAULT_YAW; private set
    @Volatile var pitchNow = OrbitCamera.DEFAULT_PITCH; private set

    /** Camera degrees (yaw + moves the eye toward the body's left, +x). Gestures use [dragScreen] / [flingScreen]. */
    fun drag(dYawDeg: Float, dPitchDeg: Float) = queue { qYaw += dYawDeg; qPitch += dPitchDeg }
    fun fling(yawDegPerSec: Float) = queue { qFling = yawDegPerSec }

    /**
     * A finger drag on the view, in pixels (x right, y down): the body follows the finger like a turntable grabbed
     * at its front (Rohit, release-17): finger right → the front of the body turns right on screen. That is the
     * camera turning the other way ([yawForDragPx]). Finger down tips the top of the body toward the viewer (the eye
     * rises: pitch +), as grabbing the front and pulling down would.
     */
    fun dragScreen(dxPx: Float, dyPx: Float, degPerPx: Float) = drag(yawForDragPx(dxPx, degPerPx), dyPx * degPerPx)

    /** Lift-off at [vxPxPerSec] (finger speed, x right): the turn carries on the way the finger went. */
    fun flingScreen(vxPxPerSec: Float, degPerPx: Float) = fling(yawForDragPx(vxPxPerSec, degPerPx))

    /** TalkBack "Turn left": the front of the body turns left on screen, as a drag to the left does. */
    fun turnLeft() = rotate(yawForDragPx(-1f, TURN_STEP_DEG))
    /** TalkBack "Turn right": the front turns right on screen, as a drag to the right does. */
    fun turnRight() = rotate(yawForDragPx(1f, TURN_STEP_DEG))
    /** The −/+ buttons and TalkBack: zoom by [factor] about the framed body's centre ([OrbitCamera.zoomBy]). */
    fun zoom(factor: Float) = queue { qZoom *= factor; qZoomX = 0f; qZoomY = Float.NaN }
    /** A pinch step: zoom by [factor] toward ([nx], [ny]) in normalised device coordinates (−1…1, y up). */
    fun zoomAt(factor: Float, nx: Float, ny: Float) = queue { qZoom *= factor; qZoomX = nx; qZoomY = ny }
    /** A double-tap at ([nx], [ny]) (NDC): on the body, zoom to that part; on the part in focus or off the body, back out. */
    fun doubleTap(nx: Float, ny: Float) = queue { qPickX = nx; qPickY = ny; qReset = false }
    /** A single tap at ([nx], [ny]) (NDC) in Muscles mode: names the muscle there ([OrbitCamera.onNamed]). */
    fun tapName(nx: Float, ny: Float) = queue { qNameX = nx; qNameY = ny; qDirty = true }
    private var qNameX = Float.NaN; private var qNameY = Float.NaN
    fun preset(p: OrbitCamera.Preset) = queue { qPreset = p; qRotate = 0f }
    fun rotate(deg: Float) = queue { qRotate += deg }
    fun reset() = queue { qReset = true; qPreset = null; qRotate = 0f; qPickX = Float.NaN }
    fun setPlaying(on: Boolean) = queue { qPlaying = on; playing = on }
    fun setHalfSpeed(on: Boolean) = queue { qHalf = on; halfSpeed = on }
    /**
     * Parts of the view's height that controls cover (top, bottom): the body is framed between them. The full-screen
     * viewer sets them from its measured bars; the inline card leaves them at 0.
     */
    fun setInsets(top: Float, bottom: Float) = queue { qInsetTop = top; qInsetBottom = bottom; qDirty = true }

    /** Jumps the clip to [t] seconds (a saved view after process death); applied at the next frame. */
    fun seek(t: Double) = queue { qSeek = t; qDirty = true }
    private var qSeek = Double.NaN

    /** Restores a saved view (process death): yaw, pitch and zoom jump there; the target goes home. */
    fun restore(yaw: Float, pitch: Float, zoom: Float) = queue { qRestore[0] = yaw; qRestore[1] = pitch; qRestore[2] = zoom; qRestoreSet = true }
    private val qRestore = FloatArray(3)
    private var qRestoreSet = false

    /** Draw once (surface resized, look or tone changed). */
    fun invalidate() = queue { qDirty = true }

    private inline fun queue(block: () -> Unit) {
        synchronized(lock) { block() }
        onWake()
    }

    /**
     * [token]'s thread takes the clock (its surface became visible and its renderer is ready): it poses and draws at
     * its next vsync, and any other thread's [frame] draws nothing from now on.
     */
    fun claim(token: Any) {
        synchronized(frameLock) {
            owner = token
            posed = false
            lastFrame = 0L
        }
        invalidate()
    }

    /** [token]'s thread lets go (hidden, stopped or failed); nothing if another thread owns the clock already. */
    fun release(token: Any) {
        synchronized(frameLock) { if (owner === token) owner = null }
    }

    fun isOwner(token: Any): Boolean = owner === token

    /**
     * Runs [renderer]'s camera step ([HumanRenderer.aim]) under the frame lock, only while [token] owns the clock
     * (R1-b): in a hand-over the old owner can still be mid-frame while the new one steps the camera. False: another
     * thread owns it now, so skip this draw.
     */
    fun aim(token: Any, renderer: HumanRenderer, width: Int, height: Int): Boolean = synchronized(frameLock) {
        if (owner !== token) false else { renderer.aim(width, height, camera); true }
    }

    /**
     * The vsync period the frames show (ns), 0 before two ticks in a row: the mean of the window's one-vsync gaps
     * (those under 1.5× the smallest; skipped vsyncs are longer, and jitter averages out).
     */
    val vsyncNanos: Long get() {
        var m = Long.MAX_VALUE
        for (g in gaps) if (g in 1 until m) m = g
        if (m == Long.MAX_VALUE) return 0L
        var sum = 0L; var n = 0
        for (g in gaps) if (g > 0 && g < m + m / 2) { sum += g; n++ }
        return sum / n
    }

    /**
     * Called by [token]'s GL thread at each vsync with its timestamp. Only the owner ([claim]) moves the clock; for
     * any other thread the answer is to draw nothing and stop ticking.
     */
    fun frame(token: Any, frameTimeNanos: Long): Decision = synchronized(frameLock) {
        if (owner !== token) idle else frameOwned(frameTimeNanos)
    }

    /** One owner only (tests, golden renders): the controller's own clock. */
    fun frame(frameTimeNanos: Long): Decision = synchronized(frameLock) {
        if (owner == null) owner = this
        if (owner !== this) idle else frameOwned(frameTimeNanos)
    }

    private fun frameOwned(frameTimeNanos: Long): Decision {
        if (lastFrame != 0L) {
            val g = frameTimeNanos - lastFrame
            // a tick within 4–50 ms of the last one is one or more vsyncs; the smallest of the window is one
            if (g in MIN_VSYNC until MAX_VSYNC) { gaps[gapAt] = g; gapAt = (gapAt + 1) % VSYNC_WINDOW }
        }
        val dt = if (lastFrame == 0L) 0f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = frameTimeNanos
        var input: Boolean
        var playNow: Boolean
        var half: Boolean
        synchronized(lock) {
            input = qDirty || qYaw != 0f || qPitch != 0f || qZoom != 1f || !qFling.isNaN() || qPreset != null || qReset || qRotate != 0f ||
                !qPickX.isNaN()
            camera.insetTop = qInsetTop; camera.insetBottom = qInsetBottom
            if (qRestoreSet) {
                camera.reset(true)
                camera.drag(qRestore[0] - camera.yaw, qRestore[1] - camera.pitch)
                camera.setZoom(qRestore[2])
                qRestoreSet = false
                input = true
            }
            if (qYaw != 0f || qPitch != 0f) camera.drag(qYaw, qPitch)
            if (qZoom != 1f) { if (qZoomY.isNaN()) camera.zoomBy(qZoom) else camera.zoomAt(qZoom, qZoomX, qZoomY) }
            if (!qFling.isNaN()) camera.fling(qFling)
            qPreset?.let { camera.preset(it, instantMoves) }
            if (qRotate != 0f) camera.rotateBy(qRotate, instantMoves)
            if (qReset) camera.reset(instantMoves)
            // the renderer hit-tests it at this frame's draw
            if (!qPickX.isNaN()) camera.pick(qPickX, qPickY, instantMoves)
            if (!qNameX.isNaN()) { camera.requestName(qNameX, qNameY); qNameX = Float.NaN; qNameY = Float.NaN }
            qYaw = 0f; qPitch = 0f; qZoom = 1f; qFling = Float.NaN; qPreset = null; qReset = false; qRotate = 0f; qDirty = false
            qPickX = Float.NaN
            playNow = qPlaying
            half = qHalf
            if (!qSeek.isNaN()) {
                time = ((qSeek % clip.period) + clip.period) % clip.period
                qSeek = Double.NaN
                posed = false
            }
        }
        val wasMoving = camera.moving
        camera.step(dt)
        var poseNow = !posed
        if (playNow && motionAllowed) {
            time = (time + dt * (if (half) 0.5 else 1.0)) % clip.period
            poseNow = true
        }
        facing = camera.facing(); zoomNow = camera.zoom; yawNow = camera.yaw; pitchNow = camera.pitch
        val want = poseNow || input || wasMoving || camera.moving
        val d = decision
        if (want && (lastDraw == 0L || frameTimeNanos - lastDraw >= minGap(vsyncNanos, fpsCap))) {
            d.pose = poseNow; d.draw = true
            lastDraw = frameTimeNanos
            if (poseNow) posed = true
        } else {
            d.pose = false; d.draw = false
        }
        // a skipped frame that wanted to draw keeps ticking, so it draws at the next allowed vsync
        // a pick sets the camera moving at this frame's draw: keep ticking so the glide runs
        d.keepTicking = (playNow && motionAllowed) || camera.moving || (want && !d.draw) || camera.pickPending
        if (!d.keepTicking) lastFrame = 0L
        return d
    }

    /** The GL surface was recreated: pose and draw again at the next frame. */
    fun surfaceChanged() {
        synchronized(frameLock) { posed = false }
        invalidate()
    }

    companion object {
        /** One TalkBack turn (degrees). */
        const val TURN_STEP_DEG = 45f

        /**
         * Camera yaw for a finger move of [dxPx] (x right). The eye sits at yaw·(sin, cos) round the body; a point on
         * the body's front lands at screen x ∝ −sin(yaw). So the yaw goes against the finger for the front to go with it.
         */
        fun yawForDragPx(dxPx: Float, degPerPx: Float): Float = -dxPx * degPerPx

        /** 2 ms of slack, so a 60 fps cap on a 60 Hz screen never drops a frame to vsync jitter (period unknown yet). */
        const val SLACK_NANOS = 2_000_000L
        const val VSYNC_WINDOW = 16
        private const val MIN_VSYNC = 4_000_000L
        private const val MAX_VSYNC = 50_000_000L

        /**
         * How many vsyncs a frame lasts at [cap] fps on a screen of [vsync] ns (F1): every vsync when the screen
         * is under 1.6× the cap (90 Hz under a 60 cap draws 90, never an uneven 45/60 mix), else the nearest whole
         * count (120 Hz → 2 = 60 fps, 144 Hz → 2 = 72, 30 cap at 144 Hz → 5 = 28.8). Every gap is the same.
         */
        fun vsyncsPerFrame(vsync: Long, cap: Int): Int {
            if (vsync <= 0L) return 1
            val ratio = 1e9 / vsync / cap.coerceIn(1, 120)
            return if (ratio < 1.6) 1 else kotlin.math.round(ratio).toInt()
        }

        /** The least time between two drawn frames: [vsyncsPerFrame] vsyncs less half a vsync (Choreographer jitter). */
        fun minGap(vsync: Long, cap: Int): Long =
            if (vsync <= 0L) 1_000_000_000L / cap.coerceIn(1, 120) - SLACK_NANOS
            else vsyncsPerFrame(vsync, cap) * vsync - vsync / 2

        /** The deepest point of the move, for a still frame ([Move3d.stillTime]). */
        fun bottomTime(clip: Move3d): Double = clip.stillTime()
    }
}
