package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.Clip3d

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
class ViewerController(val clip: Clip3d, reduceMotion: Boolean, private val onWake: () -> Unit = {}) {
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
    @Volatile var instantMoves = reduceMotion

    /** Frames per second cap; set from [FramePolicy] by the host. */
    @Volatile var fpsCap = 60
    /** False at SEVERE heat: the motion holds still. */
    @Volatile var motionAllowed = true

    // GL thread state
    /** Seconds into the clip (looping). A still (Reduce motion) shows the bottom of the move. */
    var time: Double = if (reduceMotion) bottomTime(clip) else 0.0
        private set
    private var lastFrame = 0L
    private var lastDraw = 0L
    private var posed = false
    private val decision = Decision()

    // read by the UI (any thread)
    @Volatile var playing: Boolean = !reduceMotion; private set
    @Volatile var halfSpeed = false; private set
    @Volatile var facing: OrbitCamera.Preset = OrbitCamera.Preset.THREE_QUARTER; private set
    @Volatile var zoomNow = 1f; private set

    fun drag(dYawDeg: Float, dPitchDeg: Float) = queue { qYaw += dYawDeg; qPitch += dPitchDeg }
    fun fling(yawDegPerSec: Float) = queue { qFling = yawDegPerSec }
    fun zoom(factor: Float) = queue { qZoom *= factor; qZoomX = 0f; qZoomY = 0f }
    /** A pinch step: zoom by [factor] toward ([nx], [ny]) in normalised device coordinates (−1…1, y up). */
    fun zoomAt(factor: Float, nx: Float, ny: Float) = queue { qZoom *= factor; qZoomX = nx; qZoomY = ny }
    /** A double-tap at ([nx], [ny]) (NDC): on the body, zoom to that part; on the part in focus or off the body, back out. */
    fun doubleTap(nx: Float, ny: Float) = queue { qPickX = nx; qPickY = ny; qReset = false }
    fun preset(p: OrbitCamera.Preset) = queue { qPreset = p; qRotate = 0f }
    fun rotate(deg: Float) = queue { qRotate += deg }
    fun reset() = queue { qReset = true; qPreset = null; qRotate = 0f; qPickX = Float.NaN }
    fun setPlaying(on: Boolean) = queue { qPlaying = on; playing = on }
    fun setHalfSpeed(on: Boolean) = queue { qHalf = on; halfSpeed = on }
    /** Draw once (surface resized, look or tone changed). */
    fun invalidate() = queue { qDirty = true }

    private inline fun queue(block: () -> Unit) {
        synchronized(lock) { block() }
        onWake()
    }

    /** Called by the GL thread at each vsync with its timestamp. */
    fun frame(frameTimeNanos: Long): Decision {
        val dt = if (lastFrame == 0L) 0f else ((frameTimeNanos - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = frameTimeNanos
        var input: Boolean
        var playNow: Boolean
        var half: Boolean
        synchronized(lock) {
            input = qDirty || qYaw != 0f || qPitch != 0f || qZoom != 1f || !qFling.isNaN() || qPreset != null || qReset || qRotate != 0f ||
                !qPickX.isNaN()
            if (qYaw != 0f || qPitch != 0f) camera.drag(qYaw, qPitch)
            if (qZoom != 1f) camera.zoomAt(qZoom, qZoomX, qZoomY)
            if (!qFling.isNaN()) camera.fling(qFling)
            qPreset?.let { camera.preset(it, instantMoves) }
            if (qRotate != 0f) camera.rotateBy(qRotate, instantMoves)
            if (qReset) camera.reset(instantMoves)
            // the renderer hit-tests it at this frame's draw
            if (!qPickX.isNaN()) camera.pick(qPickX, qPickY, instantMoves)
            qYaw = 0f; qPitch = 0f; qZoom = 1f; qFling = Float.NaN; qPreset = null; qReset = false; qRotate = 0f; qDirty = false
            qPickX = Float.NaN
            playNow = qPlaying
            half = qHalf
        }
        val wasMoving = camera.moving
        camera.step(dt)
        var poseNow = !posed
        if (playNow && motionAllowed) {
            time = (time + dt * (if (half) 0.5 else 1.0)) % clip.period
            poseNow = true
        }
        facing = camera.facing(); zoomNow = camera.zoom
        val want = poseNow || input || wasMoving || camera.moving
        val minGap = 1_000_000_000L / fpsCap.coerceIn(1, 120) - SLACK_NANOS
        val d = decision
        if (want && (lastDraw == 0L || frameTimeNanos - lastDraw >= minGap)) {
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
        posed = false
        invalidate()
    }

    companion object {
        /** 2 ms of slack, so a 60 fps cap on a 60 Hz screen never drops a frame to vsync jitter. */
        const val SLACK_NANOS = 2_000_000L

        /** The deepest point of the move (the knee's largest value), for a still frame. */
        fun bottomTime(clip: Clip3d): Double {
            var best = 0.0; var bk = -1.0
            val n = 200
            for (i in 0 until n) {
                val t = clip.period * i / n
                val k = clip.knee.at(t)
                if (k > bk) { bk = k; best = t }
            }
            return best
        }
    }
}
