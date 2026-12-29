package app.klabs.kinetry.core.render3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Column-major 4x4 float matrices in a FloatArray at an offset (GL's layout). Allocation-free. */
object Mat4 {
    fun identity(m: FloatArray, o: Int = 0) {
        for (i in 0 until 16) m[o + i] = 0f
        m[o] = 1f; m[o + 5] = 1f; m[o + 10] = 1f; m[o + 15] = 1f
    }

    /** out = a * b (out must not alias a or b). */
    fun mul(a: FloatArray, ao: Int, b: FloatArray, bo: Int, out: FloatArray, oo: Int) {
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[ao + 4 * k + r] * b[bo + 4 * c + k]
            out[oo + 4 * c + r] = s
        }
    }

    fun perspective(m: FloatArray, o: Int, fovYRad: Float, aspect: Float, near: Float, far: Float) {
        val f = 1f / tan(fovYRad / 2f)
        for (i in 0 until 16) m[o + i] = 0f
        m[o] = f / aspect
        m[o + 5] = f
        m[o + 10] = (far + near) / (near - far)
        m[o + 11] = -1f
        m[o + 14] = 2f * far * near / (near - far)
    }

    fun lookAt(m: FloatArray, o: Int, ex: Float, ey: Float, ez: Float, cx: Float, cy: Float, cz: Float, ux: Float, uy: Float, uz: Float) {
        var fx = cx - ex; var fy = cy - ey; var fz = cz - ez
        val fl = sqrt(fx * fx + fy * fy + fz * fz); fx /= fl; fy /= fl; fz /= fl
        var sx = fy * uz - fz * uy; var sy = fz * ux - fx * uz; var sz = fx * uy - fy * ux
        val sl = sqrt(sx * sx + sy * sy + sz * sz); sx /= sl; sy /= sl; sz /= sl
        val vx = sy * fz - sz * fy; val vy = sz * fx - sx * fz; val vz = sx * fy - sy * fx
        m[o] = sx; m[o + 4] = sy; m[o + 8] = sz
        m[o + 1] = vx; m[o + 5] = vy; m[o + 9] = vz
        m[o + 2] = -fx; m[o + 6] = -fy; m[o + 10] = -fz
        m[o + 3] = 0f; m[o + 7] = 0f; m[o + 11] = 0f
        m[o + 12] = -(sx * ex + sy * ey + sz * ez)
        m[o + 13] = -(vx * ex + vy * ey + vz * ez)
        m[o + 14] = fx * ex + fy * ey + fz * ez
        m[o + 15] = 1f
    }

    fun ortho(m: FloatArray, o: Int, l: Float, r: Float, b: Float, t: Float, n: Float, f: Float) {
        for (i in 0 until 16) m[o + i] = 0f
        m[o] = 2f / (r - l); m[o + 5] = 2f / (t - b); m[o + 10] = -2f / (f - n)
        m[o + 12] = -(r + l) / (r - l); m[o + 13] = -(t + b) / (t - b); m[o + 14] = -(f + n) / (f - n); m[o + 15] = 1f
    }

    /** Transforms the point (x, y, z, 1) by [m]; writes clip-space x, y, z, w into [out]. */
    fun transform(m: FloatArray, o: Int, x: Float, y: Float, z: Float, out: FloatArray) {
        for (r in 0 until 4) out[r] = m[o + r] * x + m[o + 4 + r] * y + m[o + 8 + r] * z + m[o + 12 + r]
    }
}

/**
 * The 360° orbit camera (R8 + Plan v2): yaw unlimited with fling inertia, pitch −5…85°, zoom 0.6–3× of the
 * auto-fit distance (the whole clip's bounding sphere fits the view at 1×), a distance floor so the camera never
 * enters the body, presets and a reset that glide (or jump with Reduce motion). The body faces +Z; yaw 0 looks at
 * its front, yaw 90 at its left side. Pure maths: the GL thread steps it once per frame with the frame's time.
 */
class OrbitCamera {
    enum class Preset(val yaw: Float, val pitch: Float) {
        FRONT(0f, 6f), THREE_QUARTER(35f, 10f), SIDE(90f, 6f), BACK(180f, 6f), TOP(0f, 85f)
    }

    /** Degrees; any value (wraps for display only). */
    var yaw = DEFAULT_YAW; private set
    var pitch = DEFAULT_PITCH; private set
    var zoom = 1f; private set
    /** Degrees per second, decaying ([FLING_TAU]). */
    var yawVelocity = 0f; private set

    /** Fit sphere (world, metres). */
    var cx = 0f; var cy = 0.9f; var cz = 0f; var radius = 1f
    var fovYDeg = 30f
    var aspect = 1f

    private var glide = false
    private var glideYaw = 0f; private var glidePitch = 0f; private var glideZoom = 1f

    /** True while the camera still moves by itself (fling or glide): the view must keep drawing. */
    val moving: Boolean get() = glide || abs(yawVelocity) > 0.5f

    /** Upright cylinder around the fit centre's vertical axis that holds the clip: half height and x-z radius. */
    var halfHeight = 0.9f; var radiusXZ = 0.5f

    /**
     * Review renders only (tools/render-test close-ups): look at this point (x, y, z) from this distance in place of
     * the fit centre and the zoomed fit distance. The app never sets it.
     */
    var focus: FloatArray? = null

    fun setFit(x: Float, y: Float, z: Float, r: Float) { cx = x; cy = y; cz = z; radius = r.coerceAtLeast(0.2f); halfHeight = radius; radiusXZ = radius }

    /** The fit from [PosedBody.clipBounds]' 7 values: sphere for the distance floor, cylinder for framing. */
    fun setFit(b: FloatArray) {
        setFit(b[0], (b[4] + b[5]) / 2, b[2], b[3])
        halfHeight = ((b[5] - b[4]) / 2).coerceAtLeast(0.1f)
        radiusXZ = b[6].coerceAtLeast(0.1f)
    }

    /** A drag of [dYaw], [dPitch] degrees; stops any fling or glide. */
    fun drag(dYaw: Float, dPitch: Float) {
        glide = false
        yawVelocity = 0f
        yaw += dYaw
        pitch = (pitch + dPitch).coerceIn(MIN_PITCH, MAX_PITCH)
    }

    /** Lift-off with this yaw speed (degrees per second). */
    fun fling(yawSpeed: Float) {
        glide = false
        yawVelocity = yawSpeed.coerceIn(-MAX_FLING, MAX_FLING)
    }

    fun zoomBy(factor: Float) {
        glide = false
        zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun setZoom(z: Float) { zoom = z.coerceIn(MIN_ZOOM, MAX_ZOOM) }

    /** Turns the view by [deg] (TalkBack's rotate actions): a glide, or a jump with [instant]. */
    fun rotateBy(deg: Float, instant: Boolean) = goTo(yaw + deg, pitch, zoom, instant)

    fun preset(p: Preset, instant: Boolean) {
        // the nearest equivalent yaw, so a preset never spins the long way round
        val target = yaw + wrap180(p.yaw - yaw)
        goTo(target, p.pitch, zoom, instant)
    }

    fun reset(instant: Boolean) = goTo(yaw + wrap180(DEFAULT_YAW - yaw), DEFAULT_PITCH, 1f, instant)

    private fun goTo(y: Float, p: Float, z: Float, instant: Boolean) {
        yawVelocity = 0f
        if (instant) {
            yaw = y; pitch = p.coerceIn(MIN_PITCH, MAX_PITCH); zoom = z.coerceIn(MIN_ZOOM, MAX_ZOOM); glide = false
        } else {
            glideYaw = y; glidePitch = p.coerceIn(MIN_PITCH, MAX_PITCH); glideZoom = z.coerceIn(MIN_ZOOM, MAX_ZOOM); glide = true
        }
    }

    /** Advances fling and glide by [dt] seconds. */
    fun step(dt: Float) {
        val t = dt.coerceIn(0f, 0.1f)
        if (glide) {
            val k = 1f - exp(-t / GLIDE_TAU)
            yaw += (glideYaw - yaw) * k
            pitch += (glidePitch - pitch) * k
            zoom += (glideZoom - zoom) * k
            if (abs(glideYaw - yaw) < 0.05f && abs(glidePitch - pitch) < 0.05f && abs(glideZoom - zoom) < 0.001f) {
                yaw = glideYaw; pitch = glidePitch; zoom = glideZoom; glide = false
            }
        } else if (yawVelocity != 0f) {
            yaw += yawVelocity * t
            yawVelocity *= exp(-t / FLING_TAU)
            if (abs(yawVelocity) <= 0.5f) yawVelocity = 0f
        }
    }

    /**
     * The distance at 1× that fits the clip's cylinder in both the vertical and horizontal field of view at this
     * pitch (a cylinder about the vertical axis looks the same from every yaw, so turning never changes the size):
     * every point of its top and bottom rims must project inside the view. Allocation-free.
     */
    fun fitDistance(): Float {
        val half = (fovYDeg * PI.toFloat() / 180f) / 2f
        val ty = tan(half)
        val tx = ty * aspect
        val pr = pitch * PI.toFloat() / 180f
        val sp = sin(pr); val cp = cos(pr)
        var d = 0f
        for (rim in 0 until 2) {
            val y = if (rim == 0) -halfHeight else halfHeight
            for (k in 0 until RIM_SAMPLES) {
                val a = 2f * PI.toFloat() * k / RIM_SAMPLES
                // camera frame at yaw 0: right = +x, up = (0, cp, -sp), toward the camera = (0, sp, cp)
                val x = radiusXZ * cos(a); val z = radiusXZ * sin(a)
                val up = y * cp - z * sp
                val toward = y * sp + z * cp
                d = maxOf(d, toward + kotlin.math.abs(x) / tx, toward + kotlin.math.abs(up) / ty)
            }
        }
        return d * FIT_MARGIN
    }

    /** Camera distance from the fit centre: the fit distance over the zoom, never inside the body. */
    fun distance(): Float = (fitDistance() / zoom).coerceAtLeast(minDistance())

    /** The camera stays outside the clip's bounding sphere (which holds every vertex of every frame): never in the body. */
    fun minDistance(): Float = maxOf(MIN_DIST, 1.12f * radius)

    /** Eye position into [out] (x, y, z). */
    fun eye(out: FloatArray) {
        // plain ifs, no nullable Float: nothing boxed per frame
        val f = focus
        val d = if (f != null) f[3] else distance()
        val tx = if (f != null) f[0] else cx; val ty = if (f != null) f[1] else cy; val tz = if (f != null) f[2] else cz
        val yr = yaw * PI.toFloat() / 180f; val pr = pitch * PI.toFloat() / 180f
        out[0] = tx + d * cos(pr) * sin(yr)
        out[1] = ty + d * sin(pr)
        out[2] = tz + d * cos(pr) * cos(yr)
    }

    private val eyeTmp = FloatArray(3)
    private val v = FloatArray(16)
    private val p = FloatArray(16)

    /** view-projection into [out] at [o]; the eye into [eyeOut]. */
    fun viewProj(out: FloatArray, o: Int, eyeOut: FloatArray) {
        eye(eyeTmp)
        val d = distance()
        // the floor runs under the camera: a near plane past it would cut the floor (and its shadow) off with a line
        val near = 0.1f
        val far = d + 12f * radius + 20f
        val f = focus
        if (f == null) Mat4.lookAt(v, 0, eyeTmp[0], eyeTmp[1], eyeTmp[2], cx, cy, cz, 0f, 1f, 0f)
        else Mat4.lookAt(v, 0, eyeTmp[0], eyeTmp[1], eyeTmp[2], f[0], f[1], f[2], 0f, 1f, 0f)
        Mat4.perspective(p, 0, fovYDeg * PI.toFloat() / 180f, aspect, near, far)
        Mat4.mul(p, 0, v, 0, out, o)
        eyeOut[0] = eyeTmp[0]; eyeOut[1] = eyeTmp[1]; eyeOut[2] = eyeTmp[2]
    }

    /** Facing as words for TalkBack: which side of the body the camera looks at. */
    fun facing(): Preset {
        if (pitch > 60f) return Preset.TOP
        val y = ((yaw % 360f) + 360f) % 360f
        return when {
            y < 22.5f || y >= 337.5f -> Preset.FRONT
            y < 67.5f || y >= 292.5f -> Preset.THREE_QUARTER
            y < 112.5f || y >= 247.5f -> Preset.SIDE
            else -> Preset.BACK
        }
    }

    companion object {
        const val DEFAULT_YAW = 30f
        const val DEFAULT_PITCH = 8f
        const val MIN_PITCH = -5f
        const val MAX_PITCH = 85f
        const val MIN_ZOOM = 0.6f
        const val MAX_ZOOM = 3f
        const val MIN_DIST = 0.6f
        const val FIT_MARGIN = 1.06f
        private const val RIM_SAMPLES = 24
        const val FLING_TAU = 0.45f
        const val GLIDE_TAU = 0.12f
        const val MAX_FLING = 720f

        fun wrap180(d: Float): Float {
            var x = d % 360f
            if (x > 180f) x -= 360f
            if (x < -180f) x += 360f
            return x
        }
    }
}
