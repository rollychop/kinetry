package app.klabs.kinetry.core.render3d

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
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
 * The 360° orbit camera (R8 + Plan v2): yaw unlimited with fling inertia, pitch −5…85°, zoom 0.6–3× (at 1× the whole
 * clip fits the view; 3× comes close enough to frame a face, [CLOSE_HALF_VIEW]), presets and a reset. The body faces
 * +Z; yaw 0 looks at its front, yaw 90 at its left side. Pure maths: the GL thread steps it once per frame.
 *
 * Zoom focus (M2 review): the camera looks at a **target** that may sit off the fit centre (an offset kept inside
 * the clip's cylinder). A pinch zooms toward the point between the fingers ([zoomAt]: that point stays under them);
 * zooming back out to 1× brings the target home. A double-tap on the body ([pick], then [focusOn]) glides to that
 * part at 3× and follows it while the move plays; a double-tap off the body or [reset] glides back. Every glide is a
 * critically damped spring (smooth start and stop, no overshoot), or a jump with Reduce motion. The camera always
 * stays outside the clip's cylinder (every vertex of every frame is inside it), so it never enters the body, and
 * above the floor ([EYE_FLOOR_CLEAR], [floorPitch]): the floor is drawn opaque with depth, so an eye under it hid the
 * whole body (a push-up or plank, framed low and wide, dragged to −5° went 6-55 cm under the floor; Rohit, release-18).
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

    /**
     * Parts of the view's height (top 0…0.35, bottom 0…0.5: big text's chips, play row and credit) that controls cover (full screen: the top bar, the chips
     * and play row). The body is framed in the free band between them: an off-centre projection, so the band's
     * centre is the view's centre for fit, zoom, pinch and picks (UI critique 12).
     */
    var insetTop = 0f
        set(v) { field = v.coerceIn(0f, MAX_INSET) }
    var insetBottom = 0f
        set(v) { field = v.coerceIn(0f, MAX_INSET_BOTTOM) }
    /** The free band's height as a part of the view's. */
    private val band: Float get() = 1f - insetTop - insetBottom
    /** The free band's aspect: what the framing fits. */
    val fitAspect: Float get() = aspect / band
    /** The free band's centre in the view's NDC y. */
    private val bandCentre: Float get() = insetBottom - insetTop

    /** View NDC y → the free band's own NDC y (−1…1 inside it). */
    fun bandY(ny: Float): Float = (ny - bandCentre) / band

    /** The target's offset from the fit centre (world, metres). */
    var offX = 0f; private set
    var offY = 0f; private set
    var offZ = 0f; private set

    // spring state: value goals and velocities (yaw, pitch, zoom, offset x, y, z)
    private val goal = FloatArray(6)
    private val vel = FloatArray(6)
    private val cur = FloatArray(6)
    private var springing = false

    /** A body triangle the camera follows ([focusOn]); -1 when none. Read by the renderer each frame. */
    var followTri = -1; private set
    /** Barycentric weights of the followed point in [followTri] (the third is 1 − both). */
    var followU = 0f; private set
    var followV = 0f; private set
    /** The skeleton segment ([PosedBody.SEGMENTS]) the followed point turns round, and the place along it. */
    var followSeg = 0; private set
    var followT = 0f; private set

    /** A double-tap waiting for the renderer's hit test: NDC x, y ([pick]); NaN when none. */
    var pickX = Float.NaN; private set
    var pickY = Float.NaN; private set
    /** The pick's move jumps (Reduce motion). */
    var pickInstant = false; private set
    val pickPending: Boolean get() = !pickX.isNaN()

    /** The zoom a glide is heading for (the zoom itself when none). */
    val zoomGoal: Float get() = goal[2]

    /** True while the camera still moves by itself (fling or glide): the view must keep drawing. */
    val moving: Boolean get() = springing || abs(yawVelocity) > 0.5f

    /** Upright cylinder around the fit centre's vertical axis that holds the clip: lowest and highest y, x-z radius. */
    var halfHeight = 0.9f; var radiusXZ = 0.5f
    var bottomY = 0f; var topY = 1.8f

    fun setFit(x: Float, y: Float, z: Float, r: Float) {
        cx = x; cy = y; cz = z; radius = r.coerceAtLeast(0.2f); halfHeight = radius; radiusXZ = radius
        bottomY = y - radius; topY = y + radius
        keepAboveFloor()
    }

    /** The fit from [PosedBody.clipBounds]' 7 values: sphere for the distance floor, cylinder for framing. */
    fun setFit(b: FloatArray) {
        setFit(b[0], (b[4] + b[5]) / 2, b[2], b[3])
        halfHeight = ((b[5] - b[4]) / 2).coerceAtLeast(0.1f)
        radiusXZ = b[6].coerceAtLeast(0.1f)
        bottomY = cy - halfHeight; topY = cy + halfHeight
        keepAboveFloor()
    }

    /** A drag of [dYaw], [dPitch] degrees; stops any fling and the turn part of a glide (zoom and target go on). */
    fun drag(dYaw: Float, dPitch: Float) {
        yawVelocity = 0f
        // a NaN or infinite step (a bad velocity sample) is dropped: it would stick in yaw/pitch and blank the view
        if (dYaw.isFinite()) yaw += dYaw
        if (dPitch.isFinite()) pitch = (pitch + dPitch).coerceIn(MIN_PITCH, MAX_PITCH)
        goal[0] = yaw; vel[0] = 0f; goal[1] = pitch; vel[1] = 0f
        keepAboveFloor()
    }

    /** Lift-off with this yaw speed (degrees per second). */
    fun fling(yawSpeed: Float) {
        goal[0] = yaw; vel[0] = 0f
        yawVelocity = if (yawSpeed.isNaN()) 0f else yawSpeed.coerceIn(-MAX_FLING, MAX_FLING)
    }

    /**
     * Zooms by [factor] about the free band's centre (the −/+ buttons, TalkBack): where the body is framed. The view's
     * own centre sits below it in full screen (the controls cover more at the bottom), so zooming there drifted down
     * to the feet and the floor (release-18).
     */
    fun zoomBy(factor: Float) = zoomAt(factor, 0f, bandCentre)

    /**
     * A pinch step: zooms by [factor] toward the point under ([nx], [ny]) in normalised device coordinates (−1…1, y
     * up), which stays under the fingers; zooming out pulls the target back home, reaching the fit centre at 1×.
     * Stops a glide of zoom and target and any follow.
     */
    fun zoomAt(factor: Float, nx: Float, ny: Float) {
        stopFollow()
        if (factor.isNaN() || nx.isNaN() || ny.isNaN()) return
        val z0 = zoom
        val z1 = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (z1 > z0) {
            val d0 = baseDistance(z0)
            val half = (fovYDeg * PI.toFloat() / 180f) / 2f
            val ty = tan(half); val tx = ty * fitAspect
            val yr = yaw * PI.toFloat() / 180f; val pr = pitch * PI.toFloat() / 180f
            // camera basis: right = (cos yaw, 0, −sin yaw), up = (−sin p sin yaw, cos p, −sin p cos yaw)
            val sx = nx.coerceIn(-1f, 1f) * tx * d0; val sy = bandY(ny).coerceIn(-1f, 1f) * ty * d0
            val px = cos(yr) * sx - sin(pr) * sin(yr) * sy
            val py = cos(pr) * sy
            val pz = -sin(yr) * sx - sin(pr) * cos(yr) * sy
            val k = 1f - baseDistance(z1) / d0
            offX += px * k; offY += py * k; offZ += pz * k
        } else if (z1 < z0) {
            val s = if (z0 > 1f) ((z1 - 1f) / (z0 - 1f)).coerceIn(0f, 1f) else 0f
            offX *= s; offY *= s; offZ *= s
        }
        zoom = z1
        clampOffset()
        for (i in 2 until 6) vel[i] = 0f
        goal[2] = zoom; goal[3] = offX; goal[4] = offY; goal[5] = offZ
        keepAboveFloor()
        springing = !settled()
    }

    fun setZoom(z: Float) {
        if (z.isNaN()) return
        zoom = z.coerceIn(MIN_ZOOM, MAX_ZOOM); goal[2] = zoom; vel[2] = 0f
        if (zoom <= 1f) { offX = 0f; offY = 0f; offZ = 0f; for (i in 3 until 6) { goal[i] = 0f; vel[i] = 0f } }
        keepAboveFloor()
    }

    /** Points the camera at world ([x], [y], [z]) (kept inside the clip's cylinder): a glide, or a jump with [instant]. */
    fun setTarget(x: Float, y: Float, z: Float, instant: Boolean) {
        targetGoal(x, y, z)
        if (instant) { offX = goal[3]; offY = goal[4]; offZ = goal[5]; for (i in 3 until 6) vel[i] = 0f }
        springing = !settled()
    }

    /** Turns the view by [deg] (TalkBack's rotate actions): a glide, or a jump with [instant]. */
    fun rotateBy(deg: Float, instant: Boolean) = goTo(yaw + deg, pitch, zoom, instant)

    fun preset(p: Preset, instant: Boolean) {
        // the nearest equivalent yaw, so a preset never spins the long way round
        val target = yaw + wrap180(p.yaw - yaw)
        goTo(target, p.pitch, goal[2], instant)
    }

    /** Back to the default view: three-quarter, 1×, the target home, no follow. */
    fun reset(instant: Boolean) {
        stopFollow()
        // whatever happened before, Reset brings the body back: a non-finite value would stay so through the glide
        if (!yaw.isFinite() || !yawVelocity.isFinite()) { yaw = DEFAULT_YAW; yawVelocity = 0f }
        if (!pitch.isFinite()) pitch = DEFAULT_PITCH
        if (!zoom.isFinite()) zoom = 1f
        if (!offX.isFinite() || !offY.isFinite() || !offZ.isFinite()) { offX = 0f; offY = 0f; offZ = 0f }
        for (i in 0 until 6) if (!vel[i].isFinite()) vel[i] = 0f
        goal[3] = 0f; goal[4] = 0f; goal[5] = 0f
        if (instant) { offX = 0f; offY = 0f; offZ = 0f; for (i in 3 until 6) vel[i] = 0f }
        goTo(yaw + wrap180(DEFAULT_YAW - yaw), DEFAULT_PITCH, 1f, instant)
    }

    /** A double-tap at ([nx], [ny]) (NDC): the renderer hit-tests it at its next draw and calls [focusOn] or [reset]. */
    fun pick(nx: Float, ny: Float, instant: Boolean) { pickX = nx; pickY = ny; pickInstant = instant }

    /** The renderer took the pick. */
    fun pickDone() { pickX = Float.NaN; pickY = Float.NaN }

    /** A single tap in Muscles mode waiting for the renderer's hit test (NDC); NaN when none (M4). */
    var nameX = Float.NaN; private set
    var nameY = Float.NaN; private set
    val namePending: Boolean get() = !nameX.isNaN()
    fun requestName(nx: Float, ny: Float) { nameX = nx; nameY = ny }
    fun nameDone() { nameX = Float.NaN; nameY = Float.NaN }
    /** Called on the GL thread with the tapped muscle's group index and side (0 mid, 1 left, 2 right), or -1 on a miss. */
    @Volatile var onNamed: ((group: Int, side: Int) -> Unit)? = null

    /**
     * Glides to [toZoom] on the body point in triangle [tri] at barycentric ([u], [v]), pulled toward its place [t]
     * on skeleton segment [seg] (the part's middle), and follows it as the body moves (the renderer feeds the posed
     * point through [followPoint]); with [instant], jumps at the next point.
     */
    fun focusOn(tri: Int, u: Float, v: Float, seg: Int, t: Float, toZoom: Float, instant: Boolean) {
        followTri = tri; followU = u; followV = v; followSeg = seg; followT = t
        jumpToFollow = instant
        goal[2] = toZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (instant) { zoom = goal[2]; vel[2] = 0f }
        springing = !settled()
    }

    private var jumpToFollow = false

    /** The followed point's posed position this frame (world); sets the target's goal (or the target, once, after an instant focus). */
    fun followPoint(x: Float, y: Float, z: Float) {
        if (followTri < 0) return
        targetGoal(x, y, z)
        if (jumpToFollow) { offX = goal[3]; offY = goal[4]; offZ = goal[5]; for (i in 3 until 6) vel[i] = 0f; jumpToFollow = false }
        springing = !settled()
    }

    private fun stopFollow() { followTri = -1; jumpToFollow = false }

    private fun targetGoal(x: Float, y: Float, z: Float) {
        if (x.isNaN() || y.isNaN() || z.isNaN()) return
        var ox = x - cx; var oz = z - cz
        val h = sqrt(ox * ox + oz * oz)
        if (h > radiusXZ) { ox *= radiusXZ / h; oz *= radiusXZ / h }
        goal[3] = ox; goal[4] = y.coerceIn(bottomY, topY) - cy; goal[5] = oz
    }

    private fun clampOffset() {
        val h = sqrt(offX * offX + offZ * offZ)
        if (h > radiusXZ) { offX *= radiusXZ / h; offZ *= radiusXZ / h }
        offY = (cy + offY).coerceIn(bottomY, topY) - cy
    }

    private fun goTo(y: Float, p: Float, z: Float, instant: Boolean) {
        yawVelocity = 0f
        goal[0] = if (y.isFinite()) y else yaw
        goal[1] = if (p.isNaN()) pitch else p.coerceIn(MIN_PITCH, MAX_PITCH)
        goal[2] = if (z.isNaN()) zoom else z.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (instant) {
            yaw = goal[0]; pitch = goal[1]; zoom = goal[2]
            for (i in 0 until 3) vel[i] = 0f
        }
        keepAboveFloor()
        springing = !settled()
    }

    private fun settled(): Boolean {
        load()
        for (i in 0 until 6) {
            val eps = if (i < 2) 0.05f else if (i == 2) 0.001f else 0.0005f
            if (abs(goal[i] - cur[i]) > eps || abs(vel[i]) > 20f * eps) return false
        }
        return true
    }

    private fun load() { cur[0] = yaw; cur[1] = pitch; cur[2] = zoom; cur[3] = offX; cur[4] = offY; cur[5] = offZ }

    /** Advances fling and glide by [dt] seconds. */
    fun step(dt: Float) {
        val t = dt.coerceIn(0f, 0.1f)
        if (springing) {
            load()
            // exact critically damped step: x(t) = g + (c1 + c2 t) e^(−ωt)
            val e = exp(-GLIDE_OMEGA * t)
            for (i in 0 until 6) {
                val c1 = cur[i] - goal[i]
                val c2 = vel[i] + GLIDE_OMEGA * c1
                cur[i] = goal[i] + (c1 + c2 * t) * e
                vel[i] = (c2 - GLIDE_OMEGA * (c1 + c2 * t)) * e
            }
            yaw = cur[0]; pitch = cur[1].coerceIn(MIN_PITCH, MAX_PITCH); zoom = cur[2].coerceIn(MIN_ZOOM, MAX_ZOOM)
            offX = cur[3]; offY = cur[4]; offZ = cur[5]
            if (settled()) {
                yaw = goal[0]; pitch = goal[1]; zoom = goal[2]; offX = goal[3]; offY = goal[4]; offZ = goal[5]
                for (i in 0 until 6) vel[i] = 0f
                springing = false
            }
        }
        if (yawVelocity != 0f) {
            yaw += yawVelocity * t
            goal[0] = yaw
            yawVelocity *= exp(-t / FLING_TAU)
            if (abs(yawVelocity) <= 0.5f) yawVelocity = 0f
        }
        keepAboveFloor()
    }

    /**
     * The lowest pitch (degrees, [MIN_PITCH]…[MAX_PITCH]) at which the eye is [EYE_FLOOR_CLEAR] above the floor for
     * this fit, zoom, target and yaw. [MIN_PITCH] for a standing move; a few degrees up for a lying one (push-up,
     * plank), framed from far. The first safe whole degree up from [MIN_PITCH], then a bisection inside it (the
     * eye's height need not rise with the pitch everywhere: the distance changes with it); allocation-free.
     */
    fun floorPitch(): Float {
        val need = FLOOR_LEVEL + EYE_FLOOR_CLEAR
        if (eyeHeight(MIN_PITCH) >= need) return MIN_PITCH
        var hi = MIN_PITCH
        while (hi < MAX_PITCH) {
            hi = minOf(hi + 1f, MAX_PITCH)
            if (eyeHeight(hi) >= need) break
        }
        if (eyeHeight(hi) < need) return MAX_PITCH
        var lo = hi - 1f
        for (i in 0 until 12) {
            val mid = (lo + hi) / 2f
            if (eyeHeight(mid) >= need) hi = mid else lo = mid
        }
        return hi
    }

    /** The eye's height (world y) at pitch [p] degrees, all else as now. */
    private fun eyeHeight(p: Float): Float = cy + offY + distance(p) * sin(p * PI.toFloat() / 180f)

    /** Raises the pitch (and its glide goal) to [floorPitch] where the eye would be under or at the floor. */
    private fun keepAboveFloor() {
        val f = floorPitch()
        if (pitch < f) { pitch = f; if (vel[1] < 0f) vel[1] = 0f }
        if (goal[1] < f) goal[1] = f
    }

    /**
     * The distance at 1× that fits the clip's cylinder in both the vertical and horizontal field of view at this
     * pitch (a cylinder about the vertical axis looks the same from every yaw, so turning never changes the size):
     * every point of its top and bottom rims must project inside the view. Allocation-free.
     */
    fun fitDistance(pitchDeg: Float = pitch): Float {
        val half = (fovYDeg * PI.toFloat() / 180f) / 2f
        val ty = tan(half)
        val tx = ty * fitAspect
        val pr = pitchDeg * PI.toFloat() / 180f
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

    /**
     * The distance a zoom asks for: the fit distance over the zoom up to 1×; above it a log-linear glide from the fit
     * distance to the close distance at 3×, the nearer of a third of the fit distance and the one where the view is
     * [CLOSE_HALF_VIEW] × 2 tall (head and neck), so 3× frames a face in portrait and landscape alike.
     */
    fun baseDistance(z: Float = zoom, pitchDeg: Float = pitch): Float {
        val fit = fitDistance(pitchDeg)
        if (z <= 1f) return fit / z
        val ty = tan((fovYDeg * PI.toFloat() / 180f) / 2f)
        val close = minOf(fit / MAX_ZOOM, CLOSE_HALF_VIEW / ty)
        val k = ((z - 1f) / (MAX_ZOOM - 1f)).coerceIn(0f, 1f)
        return fit * exp(k * ln(close / fit))
    }

    /**
     * Camera distance from the target: [baseDistance], pushed back where needed so the eye stays outside the clip's
     * cylinder (by [CYL_MARGIN]) or above its top; at least [MIN_DIST].
     */
    fun distance(pitchDeg: Float = pitch): Float {
        var d = baseDistance(zoom, pitchDeg).coerceAtLeast(MIN_DIST)
        val yr = yaw * PI.toFloat() / 180f; val pr = pitchDeg * PI.toFloat() / 180f
        val c = cos(pr); val sp = sin(pr)
        val ux = sin(yr); val uz = cos(yr)
        val r = radiusXZ + CYL_MARGIN
        // horizontal: |off + d c u| >= r
        val b = 2f * c * (offX * ux + offZ * uz)
        val a = c * c
        val k = offX * offX + offZ * offZ - r * r
        val disc = b * b - 4f * a * k
        val dSide = if (a < 1e-6f) Float.MAX_VALUE else if (disc < 0f) 0f else (-b + sqrt(disc)) / (2f * a)
        // or over the top: cy + offY + d sp >= topY + margin
        val dTop = if (sp > 1e-3f) (topY + CYL_MARGIN - cy - offY) / sp else Float.MAX_VALUE
        val need = minOf(dSide, maxOf(dTop, 0f))
        if (need > d) d = need
        return d
    }

    /** The eye's least distance from the target at this view (the floor [distance] applies). */
    fun minDistance(): Float = MIN_DIST

    /** Eye position into [out] (x, y, z). */
    fun eye(out: FloatArray) {
        val d = distance()
        val yr = yaw * PI.toFloat() / 180f; val pr = pitch * PI.toFloat() / 180f
        out[0] = cx + offX + d * cos(pr) * sin(yr)
        out[1] = cy + offY + d * sin(pr)
        out[2] = cz + offZ + d * cos(pr) * cos(yr)
    }

    /**
     * The ray through ([nx], [ny]) (NDC) of the current view: origin (the eye) into [o], unit direction into [dir].
     * Uses [aspect] as last set (the renderer sets it every draw).
     */
    fun ray(nx: Float, ny: Float, o: FloatArray, dir: FloatArray) {
        eye(o)
        val ty = tan((fovYDeg * PI.toFloat() / 180f) / 2f); val tx = ty * fitAspect
        val yr = yaw * PI.toFloat() / 180f; val pr = pitch * PI.toFloat() / 180f
        // forward = −(cos p sin y, sin p, cos p cos y); right = (cos y, 0, −sin y); up = (−sin p sin y, cos p, −sin p cos y)
        val sx = nx * tx; val sy = bandY(ny) * ty
        var x = -cos(pr) * sin(yr) + cos(yr) * sx - sin(pr) * sin(yr) * sy
        var y = -sin(pr) + cos(pr) * sy
        var z = -cos(pr) * cos(yr) - sin(yr) * sx - sin(pr) * cos(yr) * sy
        val l = sqrt(x * x + y * y + z * z); x /= l; y /= l; z /= l
        dir[0] = x; dir[1] = y; dir[2] = z
    }

    private val eyeTmp = FloatArray(3)
    private val v = FloatArray(16)
    private val p = FloatArray(16)

    /** view-projection into [out] at [o]; the eye into [eyeOut]. */
    fun viewProj(out: FloatArray, o: Int, eyeOut: FloatArray) {
        eye(eyeTmp)
        val d = distance()
        // the floor runs under the camera: a near plane past it would cut the floor (and its shadow) off with a line.
        // Far just past the floor's visible end (the backdrop hides it): a tight range keeps 16-bit depth (EGL
        // fallback) fine enough for soles on the floor and hair cards on the scalp (S7)
        // the near plane as far out as is safe (S7): 0.3 of the gap to the clip's cylinder, never past half the eye's
        // height (the floor under the view), at least 10 cm
        val near = minOf(0.3f * (d - radiusXZ), 0.5f * eyeTmp[1]).coerceAtLeast(NEAR)
        val far = d + 6f * radius + 8f
        Mat4.lookAt(v, 0, eyeTmp[0], eyeTmp[1], eyeTmp[2], cx + offX, cy + offY, cz + offZ, 0f, 1f, 0f)
        Mat4.perspective(p, 0, fovYDeg * PI.toFloat() / 180f, fitAspect, near, far)
        // the band's frustum stretched over the whole view: y' = band * y + centre * w (column-major [5], [13] of S·P)
        val b = band; val c = bandCentre
        p[0 + 1] = b * p[1] + c * p[3]; p[4 + 1] = b * p[5] + c * p[7]; p[8 + 1] = b * p[9] + c * p[11]; p[12 + 1] = b * p[13] + c * p[15]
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

    init { load(); System.arraycopy(cur, 0, goal, 0, 6) }

    companion object {
        const val DEFAULT_YAW = 30f
        const val DEFAULT_PITCH = 8f
        const val MIN_PITCH = -5f
        const val MAX_PITCH = 85f
        const val MIN_ZOOM = 0.6f
        const val MAX_ZOOM = 3f
        /** A double-tap on the head zooms to this (the face fills the view); on any other part to [PART_ZOOM]. */
        const val FOCUS_ZOOM = 3f
        const val PART_ZOOM = 2.5f
        /** Half the view's height at 3× (metres): about a head and neck. */
        const val CLOSE_HALF_VIEW = 0.2f
        const val MIN_DIST = 0.45f
        /** The eye keeps this far outside the clip's cylinder (metres; the near plane is 0.1). */
        const val CYL_MARGIN = 0.15f
        const val FIT_MARGIN = 1.06f
        private const val RIM_SAMPLES = 24
        const val FLING_TAU = 0.45f
        /** The glide spring's rate (1/s): about 0.4 s to come close, 0.8 s to settle, no overshoot. */
        const val GLIDE_OMEGA = 12f
        const val MAX_FLING = 720f
        const val MAX_INSET = 0.35f
        /** The bottom bars may cover more (full screen at big text measures about 43 %); the band keeps 15 % at least. */
        const val MAX_INSET_BOTTOM = 0.5f
        const val NEAR = 0.1f
        /** The floor's top (world y): the renderer draws it a hair below, at [HumanRenderer.FLOOR_Y]. */
        const val FLOOR_LEVEL = 0f
        /**
         * The eye stays at least this far (metres) above the floor, so the opaque floor can never hide the body; and
         * with the near plane at [NEAR] the floor is never cut at the view's bottom edge, even under big-text insets
         * (the view's lowest ray there is about 40° under the axis: 0.1 / tan 40° > [NEAR]).
         */
        const val EYE_FLOOR_CLEAR = 0.1f

        fun wrap180(d: Float): Float {
            var x = d % 360f
            if (x > 180f) x -= 360f
            if (x < -180f) x += 360f
            return x
        }
    }
}
