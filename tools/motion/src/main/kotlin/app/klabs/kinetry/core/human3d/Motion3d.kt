package app.klabs.kinetry.core.human3d

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The 3D motion layer (R7): turns a [Clip3d] and a time into a [Pose3d], ground up:
 * 1. the feet are placed first (stance, toe-out) and never move: foot contact is exact by construction;
 * 2. the trunk lean, arms and head come from the clip's smooth channels ([Curve], C1 across keys and the loop);
 * 3. the pelvis height comes from the leg chain (hip-to-ankle distance for the knee angle), and its fore-aft
 *    position from the balance: the centre of mass (de Leva 1996 segments, plus any held load) is put over
 *    mid-foot every frame;
 * 4. the knees come from two-bone IK aimed at the toes (knee tracks the 2nd toe), and each leg segment's rotation
 *    keeps its hinge axis across the leg's plane, so the thigh turns out with the foot.
 * Evaluating a frame allocates nothing (after the first call for a clip); the same (clip, time) always gives the
 * same pose.
 */
class Motion3d(val frame: BodyFrame) {
    /** Posed logical joints after [evaluate], 3 per joint. */
    val joints = DoubleArray(3 * N)
    /** Global rotations after [evaluate], 9 per joint. */
    val globals = DoubleArray(9 * N)
    /** Centre of mass after [evaluate] (body + load). */
    val com = DoubleArray(3)
    /** Signed distance (m) of the centre of mass's floor projection inside the support polygon (+ inside). */
    var comMargin = 0.0
        internal set
    /** The pelvis's roll (degrees) that gives both knees the same angle on a body whose legs differ a little. */
    var pelvisRoll = 0.0
        private set
    internal var pelvisTilt = 0.0
    /** Support polygon (x, z pairs, counter-clockwise) of the prepared clip. */
    var support = DoubleArray(0)
        internal set
    /**
     * How far the ground has moved forward under the body since time 0 (m, +z): a walk or jog plays in place, as on a
     * treadmill, so a stance foot moves back with the ground; 0 for every other move.
     */
    var groundShift = 0.0
        internal set
    /** Each foot's heel lift about its ball (degrees) after [evaluate] (lunges; 0 for flat feet). */
    val footPitch = DoubleArray(2)
    /** How far (m) the last [evaluate]'s leg and arm IK fell short of a target (0 when every limb reached). */
    var ikMiss = 0.0
        internal set
    /** The 2nd-toe point of each foot (x, y, z for left then right), for the knee-tracking check. */
    val toePoint = DoubleArray(6)
    /**
     * A dumbbell held in both hands ([BellHold], [Prop.GOBLET]) after [evaluate]: the mesh's local axes in the world
     * (x = the handle, then y, z; 3 each) and its middle (3).
     */
    val bell = DoubleArray(12)

    internal val rest = DoubleArray(3 * N).also { for (j in 0 until N) frame.rest(j, it, 3 * j) }
    internal val mass = if (frame.sex == "m") DE_LEVA_M else DE_LEVA_F
    internal val lt = DoubleArray(2); internal val ls = DoubleArray(2)
    internal val hipWidth by lazy { dist(HIP_L, HIP_R) }
    internal val lu = DoubleArray(2); internal val lf = DoubleArray(2)
    internal val sideRot = DoubleArray(18) // per side: rest upper arm -> hanging at the side
    internal val hinge0 = DoubleArray(6) // per side: rest elbow hinge axis
    internal val soles = arrayOf(frame.soleL.toDoubleArray(), frame.soleR.toDoubleArray())

    // prepared per clip
    private var prepared: Clip3d? = null
    private var standSupport = DoubleArray(0)
    private val ankle = DoubleArray(6)
    private val yaw = DoubleArray(18)
    internal val fwd = DoubleArray(6)
    private var targetZ = 0.0
    private val soleCentroid = DoubleArray(4)
    private val midFoot = DoubleArray(4)
    private val pole = DoubleArray(6)
    internal val shinTilt0 = DoubleArray(2)

    // per-frame scratch
    private val s = DoubleArray(96)
    private val m = DoubleArray(9 * 8)
    private val tmp = DoubleArray(24)
    private var kneeNow = 0.0; private var leanNow = 0.0
    internal var flexNow = 0.0; internal var abdNow = 0.0; internal var elbowNow = 0.0
    /** Supination of the next [armAngles] (degrees). */
    internal var supNow = 0.0
    private var clip: Clip3d? = null

    init {
        for (sd in 0 until 2) {
            val o = if (sd == 0) 0 else 4
            lt[sd] = dist(HIP_L + o, KNEE_L + o); ls[sd] = dist(KNEE_L + o, ANKLE_L + o)
            val a = if (sd == 0) 0 else 4
            lu[sd] = dist(ARM_L + a, ELBOW_L + a); lf[sd] = dist(ELBOW_L + a, WRIST_L + a)
            val ux = rest[3 * (ELBOW_L + a)] - rest[3 * (ARM_L + a)]
            val uy = rest[3 * (ELBOW_L + a) + 1] - rest[3 * (ARM_L + a) + 1]
            val uz = rest[3 * (ELBOW_L + a) + 2] - rest[3 * (ARM_L + a) + 2]
            H3.swing(ux, uy, uz, 0.0, -1.0, 0.0, sideRot, 9 * sd)
            // h0 = unit(upper x Z)
            val hx = uy; val hy = -ux
            val hn = sqrt(hx * hx + hy * hy)
            hinge0[3 * sd] = hx / hn; hinge0[3 * sd + 1] = hy / hn; hinge0[3 * sd + 2] = 0.0
        }
    }

    internal fun dist(a: Int, b: Int): Double {
        val dx = rest[3 * b] - rest[3 * a]; val dy = rest[3 * b + 1] - rest[3 * a + 1]; val dz = rest[3 * b + 2] - rest[3 * a + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private var splitSolver: SplitSolver? = null
    private var plankSolver: PlankSolver? = null
    private var gaitSolver: GaitSolver? = null
    private var poseSolver: PoseSolver? = null

    /** The move [evaluate] last posed: a new one starts from a clean state ([reset]). */
    private var lastMove: Move3d? = null

    /**
     * Forgets everything a move left behind (its solver, warm starts, foot pitches, the arm angles and diagnostics), so
     * a move's poses never depend on which move this generator played before (P2 review: the bake uses a fresh one per
     * move; tests reuse one).
     */
    private fun reset() {
        splitSolver = null; plankSolver = null; gaitSolver = null; poseSolver = null
        prepared = null; clip = null; standSupport = DoubleArray(0); targetZ = 0.0
        kneeNow = 0.0; leanNow = 0.0; flexNow = 0.0; abdNow = 0.0; elbowNow = 0.0; supNow = 0.0
        comMargin = 0.0; pelvisRoll = 0.0; pelvisTilt = 0.0; support = DoubleArray(0); groundShift = 0.0; ikMiss = 0.0
        for (a in arrayOf(joints, globals, com, footPitch, toePoint, bell, fwd, shinTilt0)) a.fill(0.0)
    }

    /** Fills [out] with the pose at [time] seconds of [move] (looping) and updates the diagnostics. */
    fun evaluate(move: Move3d, time: Double, out: Pose3d) {
        if (move !== lastMove) { reset(); lastMove = move }
        when (move) {
            is Clip3d -> evaluateStanding(move, time, out)
            is SplitClip -> (splitSolver ?: SplitSolver(this).also { splitSolver = it }).evaluate(move, time, out)
            is PlankClip -> (plankSolver ?: PlankSolver(this).also { plankSolver = it }).evaluate(move, time, out)
            is GaitMove -> (gaitSolver ?: GaitSolver(this).also { gaitSolver = it }).evaluate(move, time, out)
            is PoseMove -> (poseSolver ?: PoseSolver(this).also { poseSolver = it }).evaluate(move, time, out)
            else -> throw IllegalArgumentException("no solver for ${move.javaClass.simpleName}")
        }
    }

    /** Copies the solved globals and root into [out]. */
    internal fun emit(out: Pose3d) {
        out.clear()
        for (j in 0 until N) out.set(j, globals, 9 * j)
        for (k in 0 until 3) out.root[k] = joints[3 * PELVIS + k] - rest[3 * PELVIS + k]
    }

    private fun evaluateStanding(clip: Clip3d, time: Double, out: Pose3d) {
        groundShift = 0.0
        ikMiss = 0.0
        if (prepared !== clip) prepare(clip)
        support = standSupport
        footPitch[0] = 0.0; footPitch[1] = 0.0
        this.clip = clip
        kneeNow = clip.knee.at(time).coerceIn(MIN_KNEE, clip.limits.maxKnee)
        leanNow = clip.lean.at(time)
        flexNow = clip.armFlex.at(time); abdNow = clip.armAbd.at(time); elbowNow = clip.elbow.at(time)
        // balance: Newton on the pelvis's fore-aft position (deterministic start, so no history)
        var z = rest[3 * PELVIS + 2]
        var f = solve(z) - targetZ
        var it = 0
        while (abs(f) > 1e-10 && it < 30) {
            val h = 1e-5
            val d = (solve(z + h) - targetZ - f) / h
            if (abs(d) < 1e-6) break
            z -= f / d
            f = solve(z) - targetZ
            it++
        }
        comMargin = margin(com[0], com[2])
        emit(out)
    }

    /** Places the feet, support polygon and balance target for a clip (allocates; once per clip). */
    private fun prepare(clip: Clip3d) {
        val shoulder = dist(ARM_L, ARM_R)
        val pts = ArrayList<DoubleArray>()
        for (sd in 0 until 2) {
            val sg = if (sd == 0) 1.0 else -1.0
            val a = if (sd == 0) ANKLE_L else ANKLE_R
            val sole = soles[sd]
            val ax0 = rest[3 * a]; val az0 = rest[3 * a + 2]
            // rest 2nd toe: the sole point furthest forward, with a little weight toward the inside of the foot
            var tip = 0; var best = -1e9
            for (i in 0 until sole.size / 2) {
                val score = sole[2 * i + 1] - 0.25 * sg * sole[2 * i]
                if (score > best) { best = score; tip = i }
            }
            // the foot axis (ankle -> 2nd toe) is turned to the clip's toe-out
            val restAngle = BodyFrame.footAngle(ax0, az0, sole[2 * tip], sole[2 * tip + 1], sd)
            val turn = sg * (clip.toeOut * H3.DEG - restAngle)
            H3.rodrigues(0.0, 1.0, 0.0, turn, yaw, 9 * sd)
            ankle[3 * sd] = sg * clip.stance * shoulder / 2
            // the sole on the floor (each foot's own lowest point; the bodies are not exactly symmetric)
            ankle[3 * sd + 1] = rest[3 * a + 1] - (if (sd == 0) frame.soleYL else frame.soleYR)
            ankle[3 * sd + 2] = az0
            var cx = 0.0; var cz = 0.0
            for (i in 0 until sole.size / 2) {
                // sole point in the world: ankle + yaw (p - rest ankle)
                tmp[0] = sole[2 * i] - ax0; tmp[1] = 0.0; tmp[2] = sole[2 * i + 1] - az0
                H3.apply(yaw, 9 * sd, tmp, 0, tmp, 3)
                val x = ankle[3 * sd] + tmp[3]; val zz = ankle[3 * sd + 2] + tmp[5]
                pts += doubleArrayOf(x, zz)
                cx += x; cz += zz
                if (i == tip) { toePoint[3 * sd] = x; toePoint[3 * sd + 1] = 0.02; toePoint[3 * sd + 2] = zz }
            }
            // foot axis (horizontal), ankle -> 2nd toe; the knee's IK pole is the 3D ankle -> 2nd toe direction, so the
            // knee stays in the hip-ankle-2nd-toe plane
            val fx = toePoint[3 * sd] - ankle[3 * sd]; val fz = toePoint[3 * sd + 2] - ankle[3 * sd + 2]
            val fn = sqrt(fx * fx + fz * fz)
            fwd[3 * sd] = fx / fn; fwd[3 * sd + 1] = 0.0; fwd[3 * sd + 2] = fz / fn
            val py = toePoint[3 * sd + 1] - ankle[3 * sd + 1]
            val pn = sqrt(fx * fx + py * py + fz * fz)
            pole[3 * sd] = fx / pn; pole[3 * sd + 1] = py / pn; pole[3 * sd + 2] = fz / pn
            soleCentroid[2 * sd] = cx / (sole.size / 2); soleCentroid[2 * sd + 1] = cz / (sole.size / 2)
            // mid-foot: MIDFOOT of the way from the heel to the 2nd toe along the foot axis
            var heel = 1e9
            for (i in 0 until pts.size) {
                if (i < pts.size - sole.size / 2) continue
                val q = pts[i]
                heel = minOf(heel, (q[0] - ankle[3 * sd]) * fwd[3 * sd] + (q[1] - ankle[3 * sd + 2]) * fwd[3 * sd + 2])
            }
            val along = heel + MIDFOOT * (fn - heel)
            midFoot[2 * sd] = ankle[3 * sd] + along * fwd[3 * sd]; midFoot[2 * sd + 1] = ankle[3 * sd + 2] + along * fwd[3 * sd + 2]
            // the shin's rest tilt in the foot's plane (the ankle's neutral angle), for dorsiflexion
            val kn = if (sd == 0) KNEE_L else KNEE_R
            tmp[0] = rest[3 * kn] - rest[3 * a]; tmp[1] = rest[3 * kn + 1] - rest[3 * a + 1]; tmp[2] = rest[3 * kn + 2] - rest[3 * a + 2]
            H3.apply(yaw, 9 * sd, tmp, 0, tmp, 3)
            shinTilt0[sd] = Math.toDegrees(atan2(tmp[3] * fwd[3 * sd] + tmp[5] * fwd[3 * sd + 2], tmp[4]))
        }
        val hull = BodyFrame.hull(pts)
        standSupport = DoubleArray(2 * hull.size).also { for ((i, p) in hull.withIndex()) { it[2 * i] = p[0]; it[2 * i + 1] = p[1] } }
        targetZ = (midFoot[1] + midFoot[3]) / 2
        prepared = clip
    }

    /** Builds the whole pose for pelvis fore-aft position z; returns the centre of mass's z. */
    private fun solve(z: Double): Double {
        val c = clip!!
        // trunk: lean spread pelvis 50 / spine 30 / chest 20
        val l = leanNow * H3.DEG
        rotX(0.65 * l, SPINE1); rotX(0.8 * l, SPINE2); rotX(l, SPINE3)
        rotX(0.35 * l, NECK); rotX(0.0, HEAD)
        H3.copy9(globals, 9 * SPINE3, globals, 9 * CLAV_L); H3.copy9(globals, 9 * SPINE3, globals, 9 * CLAV_R)
        // pelvis height from the leg chain: each hip at the hip-ankle distance of the knee angle. The bodies' legs
        // differ by a few mm, so the pelvis rolls a little (about 1-2 deg) to give both knees the same angle.
        val k = kneeNow * H3.DEG
        var roll = 0.0
        var y = 0.0
        for (iter in 0 until ROLL_ITERS) {
            // tilt forward, then the small roll about the pelvis's own forward axis
            H3.rodrigues(1.0, 0.0, 0.0, 0.5 * l, m, 0)
            H3.rodrigues(0.0, 0.0, 1.0, roll, m, 9)
            H3.mul(m, 0, m, 9, globals, 9 * PELVIS)
            var sum = 0.0; var diff = 0.0
            for (sd in 0 until 2) {
                val hj = if (sd == 0) HIP_L else HIP_R
                relRest(hj, PELVIS, tmp, 0)
                H3.apply(globals, 9 * PELVIS, tmp, 0, tmp, 3) // hip offset from the pelvis, posed
                val d = sqrt(lt[sd] * lt[sd] + ls[sd] * ls[sd] + 2 * lt[sd] * ls[sd] * cos(k))
                val dx = ankle[3 * sd] - rest[3 * PELVIS] - tmp[3]
                val dz = ankle[3 * sd + 2] - z - tmp[5]
                val pelvisY = ankle[3 * sd + 1] + sqrt(maxOf(d * d - dx * dx - dz * dz, 0.0)) - tmp[4]
                sum += pelvisY
                diff += if (sd == 0) pelvisY else -pelvisY
            }
            y = sum / 2
            roll += diff / (hipWidth * cos(0.5 * l))
        }
        pelvisRoll = Math.toDegrees(roll)
        pelvisTilt = 0.5 * l
        joints[3 * PELVIS] = rest[3 * PELVIS]; joints[3 * PELVIS + 1] = y; joints[3 * PELVIS + 2] = z
        for (j in UPPER_FK) fk(j)
        // legs: IK toward the toes
        for (sd in 0 until 2) leg(sd)
        // arms
        val h = c.hold
        if (h != null) holdBell(h) else for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            fk(ARM_L + a)
            armAngles(sd)
            fk(ELBOW_L + a)
            supNow = c.supination
            hand(sd)
            fk(WRIST_L + a)
        }
        computeCom(c.load, if (h != null) Prop.GOBLET else c.prop, jointFeet = false)
        return com[2]
    }

    internal fun rotX(angle: Double, j: Int) = H3.rodrigues(1.0, 0.0, 0.0, angle, globals, 9 * j)

    /** p_j = p_parent + G_parent (rest_j - rest_parent). */
    internal fun fk(j: Int) {
        val p = PARENT[j]
        relRest(j, p, s, 90)
        H3.apply(globals, 9 * p, s, 90, s, 93)
        for (q in 0 until 3) joints[3 * j + q] = joints[3 * p + q] + s[93 + q]
    }

    internal fun relRest(j: Int, p: Int, out: DoubleArray, o: Int) {
        for (q in 0 until 3) out[o + q] = rest[3 * j + q] - rest[3 * p + q]
    }

    private fun leg(sd: Int) {
        val o = if (sd == 0) 0 else 4
        val hip = HIP_L + o; val kn = KNEE_L + o; val an = ANKLE_L + o; val toe = TOE_L + o
        val hx = joints[3 * hip]; val hy = joints[3 * hip + 1]; val hz = joints[3 * hip + 2]
        val ax = ankle[3 * sd]; val ay = ankle[3 * sd + 1]; val az = ankle[3 * sd + 2]
        var ux = ax - hx; var uy = ay - hy; var uz = az - hz
        var d = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= d; uy /= d; uz /= d
        d = d.coerceIn(abs(lt[sd] - ls[sd]) + 1e-9, lt[sd] + ls[sd] - 1e-9)
        val ca = ((lt[sd] * lt[sd] + d * d - ls[sd] * ls[sd]) / (2 * lt[sd] * d)).coerceIn(-1.0, 1.0)
        val sa = sqrt(1 - ca * ca)
        // pole: ankle -> 2nd toe, made perpendicular to the hip-ankle line
        val fx = pole[3 * sd]; val fy = pole[3 * sd + 1]; val fz = pole[3 * sd + 2]
        val fu = fx * ux + fy * uy + fz * uz
        var vx = fx - fu * ux; var vy = fy - fu * uy; var vz = fz - fu * uz
        val vn = sqrt(vx * vx + vy * vy + vz * vz)
        vx /= vn; vy /= vn; vz /= vn
        val kx = hx + lt[sd] * (ca * ux + sa * vx); val ky = hy + lt[sd] * (ca * uy + sa * vy); val kz = hz + lt[sd] * (ca * uz + sa * vz)
        joints[3 * kn] = kx; joints[3 * kn + 1] = ky; joints[3 * kn + 2] = kz
        // hinge axis across the leg's plane: n = v x u (+X for a straight leg facing +Z)
        val nx = vy * uz - vz * uy; val ny = vz * ux - vx * uz; val nz = vx * uy - vy * ux
        // thigh and shin: rest (segment, +X) -> posed (segment, n)
        H3.alignFrames(
            rest[3 * kn] - rest[3 * hip], rest[3 * kn + 1] - rest[3 * hip + 1], rest[3 * kn + 2] - rest[3 * hip + 2], 1.0, 0.0, 0.0,
            kx - hx, ky - hy, kz - hz, nx, ny, nz, globals, 9 * hip, tmp,
        )
        H3.alignFrames(
            rest[3 * an] - rest[3 * kn], rest[3 * an + 1] - rest[3 * kn + 1], rest[3 * an + 2] - rest[3 * kn + 2], 1.0, 0.0, 0.0,
            ax - kx, ay - ky, az - kz, nx, ny, nz, globals, 9 * kn, tmp,
        )
        H3.copy9(yaw, 9 * sd, globals, 9 * an)
        H3.copy9(yaw, 9 * sd, globals, 9 * toe)
        joints[3 * an] = ax; joints[3 * an + 1] = ay; joints[3 * an + 2] = az
        fk(toe)
    }

    /**
     * Two-bone IK of leg [sd] from its posed hip to the ankle at ([ax], [ay], [az]), the knee bending toward the
     * pole direction ([px], [py], [pz]); sets the knee and ankle positions and the hip and knee rotations (each
     * segment's hinge axis across the leg's plane, as the squat's legs).
     */
    internal fun legTo(sd: Int, ax: Double, ay: Double, az: Double, px: Double, py: Double, pz: Double) {
        val o = if (sd == 0) 0 else 4
        val hip = HIP_L + o; val kn = KNEE_L + o; val an = ANKLE_L + o
        val hx = joints[3 * hip]; val hy = joints[3 * hip + 1]; val hz = joints[3 * hip + 2]
        var ux = ax - hx; var uy = ay - hy; var uz = az - hz
        var d = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= d; uy /= d; uz /= d
        d = d.coerceIn(abs(lt[sd] - ls[sd]) + 1e-9, lt[sd] + ls[sd] - 1e-9)
        val ca = ((lt[sd] * lt[sd] + d * d - ls[sd] * ls[sd]) / (2 * lt[sd] * d)).coerceIn(-1.0, 1.0)
        val sa = sqrt(1 - ca * ca)
        val fu = px * ux + py * uy + pz * uz
        var vx = px - fu * ux; var vy = py - fu * uy; var vz = pz - fu * uz
        val vn = sqrt(vx * vx + vy * vy + vz * vz)
        vx /= vn; vy /= vn; vz /= vn
        val kx = hx + lt[sd] * (ca * ux + sa * vx); val ky = hy + lt[sd] * (ca * uy + sa * vy); val kz = hz + lt[sd] * (ca * uz + sa * vz)
        joints[3 * kn] = kx; joints[3 * kn + 1] = ky; joints[3 * kn + 2] = kz
        val nx = vy * uz - vz * uy; val ny = vz * ux - vx * uz; val nz = vx * uy - vy * ux
        // the ankle where the leg really ends (the target when it is in reach)
        val dl = sqrt((ax - kx) * (ax - kx) + (ay - ky) * (ay - ky) + (az - kz) * (az - kz))
        val qx = kx + ls[sd] * (ax - kx) / dl; val qy = ky + ls[sd] * (ay - ky) / dl; val qz = kz + ls[sd] * (az - kz) / dl
        val miss = sqrt((ax - qx) * (ax - qx) + (ay - qy) * (ay - qy) + (az - qz) * (az - qz))
        if (miss > ikMiss) ikMiss = miss
        H3.alignFrames(
            rest[3 * kn] - rest[3 * hip], rest[3 * kn + 1] - rest[3 * hip + 1], rest[3 * kn + 2] - rest[3 * hip + 2], 1.0, 0.0, 0.0,
            kx - hx, ky - hy, kz - hz, nx, ny, nz, globals, 9 * hip, tmp,
        )
        H3.alignFrames(
            rest[3 * an] - rest[3 * kn], rest[3 * an + 1] - rest[3 * kn + 1], rest[3 * an + 2] - rest[3 * kn + 2], 1.0, 0.0, 0.0,
            qx - kx, qy - ky, qz - kz, nx, ny, nz, globals, 9 * kn, tmp,
        )
        joints[3 * an] = qx; joints[3 * an + 1] = qy; joints[3 * an + 2] = qz
    }

    /**
     * Two-bone IK of arm [sd] from its posed shoulder to the wrist at ([wx], [wy], [wz]), the elbow bending toward
     * the pole direction ([px], [py], [pz]); sets the elbow and wrist positions and the upper arm and forearm
     * rotations about the elbow's rest hinge (as the goblet hold's arms). Records a miss in [ikMiss].
     */
    internal fun armTo(sd: Int, wx: Double, wy: Double, wz: Double, px: Double, py: Double, pz: Double) {
        val a = if (sd == 0) 0 else 4
        val sx = joints[3 * (ARM_L + a)]; val sy = joints[3 * (ARM_L + a) + 1]; val sz = joints[3 * (ARM_L + a) + 2]
        var ux = wx - sx; var uy = wy - sy; var uz = wz - sz
        val d0 = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= d0; uy /= d0; uz /= d0
        val d = d0.coerceIn(abs(lu[sd] - lf[sd]) + 1e-9, lu[sd] + lf[sd] - 1e-9)
        if (d0 - d > ikMiss) ikMiss = d0 - d
        val ca = ((lu[sd] * lu[sd] + d * d - lf[sd] * lf[sd]) / (2 * lu[sd] * d)).coerceIn(-1.0, 1.0)
        val sa = sqrt(1 - ca * ca)
        val pu = px * ux + py * uy + pz * uz
        var vx = px - pu * ux; var vy = py - pu * uy; var vz = pz - pu * uz
        val vn = sqrt(vx * vx + vy * vy + vz * vz)
        vx /= vn; vy /= vn; vz /= vn
        val ex = sx + lu[sd] * (ca * ux + sa * vx); val ey = sy + lu[sd] * (ca * uy + sa * vy); val ez = sz + lu[sd] * (ca * uz + sa * vz)
        val qx0 = sx + d * ux - ex; val qy0 = sy + d * uy - ey; val qz0 = sz + d * uz - ez
        val ax = ex - sx; val ay = ey - sy; val az = ez - sz
        // the bend plane's normal from the pole (v x u, as the legs'): upper arm x forearm is the same direction while
        // the arm bends, but it vanishes as the arm goes straight, and its rounding then spun the arm about its own
        // line (the female LOD1 push-up's left arm, P2 review)
        val nx = vy * uz - vz * uy; val ny = vz * ux - vx * uz; val nz = vx * uy - vy * ux
        val hx = hinge0[3 * sd]; val hy = hinge0[3 * sd + 1]; val hz = hinge0[3 * sd + 2]
        relRest(ELBOW_L + a, ARM_L + a, s, 0)
        H3.alignFrames(s[0], s[1], s[2], hx, hy, hz, ax, ay, az, nx, ny, nz, globals, 9 * (ARM_L + a), tmp)
        relRest(WRIST_L + a, ELBOW_L + a, s, 0)
        H3.alignFrames(s[0], s[1], s[2], hx, hy, hz, qx0, qy0, qz0, nx, ny, nz, globals, 9 * (ELBOW_L + a), tmp)
    }

    /** Arm from the clip's angles, relative to the chest. */
    internal fun armAngles(sd: Int) {
        val a = if (sd == 0) 0 else 4
        val sg = if (sd == 0) 1.0 else -1.0
        H3.rodrigues(1.0, 0.0, 0.0, -flexNow * H3.DEG, m, 0)
        H3.rodrigues(0.0, 0.0, 1.0, sg * abdNow * H3.DEG, m, 9)
        H3.mul(m, 9, sideRot, 9 * sd, m, 18)
        H3.mul(m, 0, m, 18, m, 27)
        H3.mul(globals, 9 * SPINE3, m, 27, globals, 9 * (ARM_L + a))
        // elbow: forearm = rod(h0, angle) * rest upper arm, about the rest hinge, carried by the arm
        val hx = hinge0[3 * sd]; val hy = hinge0[3 * sd + 1]; val hz = hinge0[3 * sd + 2]
        relRest(ELBOW_L + a, ARM_L + a, s, 0)
        H3.rodrigues(hx, hy, hz, elbowNow * H3.DEG, m, 36)
        H3.apply(m, 36, s, 0, s, 3)
        relRest(WRIST_L + a, ELBOW_L + a, s, 6)
        H3.alignFrames(s[6], s[7], s[8], hx, hy, hz, s[3], s[4], s[5], hx, hy, hz, m, 45, tmp)
        H3.mul(globals, 9 * (ARM_L + a), m, 45, globals, 9 * (ELBOW_L + a))
    }

    /** The hand in line with the forearm, turned about the forearm's rest axis by [supNow] (palms up +). */
    internal fun hand(sd: Int) {
        val a = if (sd == 0) 0 else 4
        if (supNow == 0.0) { H3.copy9(globals, 9 * (ELBOW_L + a), globals, 9 * (WRIST_L + a)); return }
        val sg = if (sd == 0) 1.0 else -1.0
        relRest(WRIST_L + a, ELBOW_L + a, s, 0)
        // supination turns the left forearm clockwise seen from the hand toward the elbow: +angle about -axis on the left
        H3.rodrigues(s[0], s[1], s[2], -sg * supNow * H3.DEG, m, 54)
        H3.mul(globals, 9 * (ELBOW_L + a), m, 54, globals, 9 * (WRIST_L + a))
    }

    private val handRot = DoubleArray(18)

    /**
     * Both hands on one upright dumbbell ([BellHold]): places the bell ([bell]), each palm on its top head, the hand's
     * rotation from that, and reaches each wrist by IK (elbows down, or back for hanging arms).
     */
    private fun holdBell(h: BellHold) {
        for (sd in 0 until 2) fk(ARM_L + (if (sd == 0) 0 else 4))
        require(frame.handL.size >= 11 && frame.handR.size >= 11) { "bell hold: body frame without the palm profile" }
        // the bell's frame: axis u (the handle, up), forward f; lateral = u x f (+x)
        var ux = 0.0; var uy = 1.0; var uz = 0.0; var fx = 0.0; var fy = 0.0; var fz = 1.0
        var bx: Double; var by: Double; var bz: Double
        val spin: Double
        if (h.kind == BellHold.Kind.CHEST) {
            val k = h.follow * leanNow * H3.DEG
            val ck = cos(k); val sk = sin(k)
            uy = ck; uz = sk; fy = -sk; fz = ck
            // the top head's underside middle, from the chest joint
            bx = joints[3 * SPINE3]
            by = joints[3 * SPINE3 + 1] + h.up * ck - h.forward * sk
            bz = joints[3 * SPINE3 + 2] + h.up * sk + h.forward * ck
            spin = 0.0
            for (sd in 0 until 2) {
                val sg = if (sd == 0) 1.0 else -1.0
                // fingers forward, turned a little in; the palm up, tilted a little in (a cup under the head)
                val ci = cos(CUP_TURN); val si = sin(CUP_TURN); val cn = cos(CUP_TILT); val sn = sin(CUP_TILT)
                palm(sd, ci * fx - sg * si, ci * fy, ci * fz, cn * ux - sg * sn, cn * uy, cn * uz)
                // the palm's middle under the head's front half, just below its underside
                wristFromPalm(sd, sg * h.apart, CUP_FWD * fy - CUP_GAP * uy, CUP_FWD * fz - CUP_GAP * uz)
            }
        } else {
            // the palms on the head's flat sides, fingers down; the wrists' offset from the head's underside middle
            spin = 30 * H3.DEG
            for (sd in 0 until 2) {
                val sg = if (sd == 0) 1.0 else -1.0
                palm(sd, 0.0, -1.0, 0.0, -sg, 0.0, 0.0)
                wristFromPalm(sd, sg * (Dumbbell.PLATE_APOTHEM + HANG_GAP), HANG_PALM, 0.0)
            }
            // hung from the shoulders: the higher of the two heights that give each arm its reach (the other bends a bit)
            bx = 0.5 * (joints[3 * ARM_L] + joints[3 * ARM_R])
            bz = joints[3 * SPINE3 + 2] + h.forward
            val l1 = 0.5 * (lu[0] + lu[1]); val l2 = 0.5 * (lf[0] + lf[1])
            val reach = sqrt(l1 * l1 + l2 * l2 + 2 * l1 * l2 * cos(h.elbow * H3.DEG))
            by = -1e9
            for (sd in 0 until 2) {
                val a = if (sd == 0) 0 else 4
                val dx = bx + wOff[3 * sd] - joints[3 * (ARM_L + a)]; val dz = bz + wOff[3 * sd + 2] - joints[3 * (ARM_L + a) + 2]
                val y = joints[3 * (ARM_L + a) + 1] - sqrt(maxOf(reach * reach - dx * dx - dz * dz, 0.0)) - wOff[3 * sd + 1]
                if (y > by) by = y
            }
        }
        // the bell: local x = u, y and z spun about it; middle half a handle below the top head's underside
        val lx = uy * fz - uz * fy; val ly = uz * fx - ux * fz; val lz = ux * fy - uy * fx
        val cs = cos(spin); val ss = sin(spin)
        bell[0] = ux; bell[1] = uy; bell[2] = uz
        bell[3] = cs * fx + ss * lx; bell[4] = cs * fy + ss * ly; bell[5] = cs * fz + ss * lz
        bell[6] = -ss * fx + cs * lx; bell[7] = -ss * fy + cs * ly; bell[8] = -ss * fz + cs * lz
        bell[9] = bx - Dumbbell.HALF_HANDLE * ux; bell[10] = by - Dumbbell.HALF_HANDLE * uy; bell[11] = bz - Dumbbell.HALF_HANDLE * uz
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            val sg = if (sd == 0) 1.0 else -1.0
            val wx = bx + wOff[3 * sd]; val wy = by + wOff[3 * sd + 1]; val wz = bz + wOff[3 * sd + 2]
            // elbows down and a little out (the chest frame) at the chest; back and a little out when hanging
            if (h.kind == BellHold.Kind.CHEST) { s[0] = sg * 0.35; s[1] = -1.0; s[2] = 0.0 } else { s[0] = sg * 0.3; s[1] = 0.0; s[2] = -1.0 }
            H3.apply(globals, 9 * SPINE3, s, 0, s, 3)
            armTo(sd, wx, wy, wz, s[3], s[4], s[5])
            fk(ELBOW_L + a)
            H3.copy9(handRot, 9 * sd, globals, 9 * (WRIST_L + a))
            fk(WRIST_L + a)
        }
    }

    /** Per side: the wrist joint's offset from the bell's top head's underside middle (set by [wristFromPalm]). */
    private val wOff = DoubleArray(6)
    /** Per side: the posed hand axis, palm normal and axis x normal, from [palm]. */
    private val handAxes = DoubleArray(18)

    /**
     * Hand [sd]'s rotation that turns its fingers' rest direction (the finger centreline, [BodyFrame.handL]) to
     * (fx, fy, fz) and its palm normal toward (nx, ny, nz).
     */
    private fun palm(sd: Int, fx: Double, fy: Double, fz: Double, nx: Double, ny: Double, nz: Double) {
        val h = if (sd == 0) frame.handL else frame.handR
        // the fingers' rest direction: axis + slope (axis x normal), normalised
        val cx = h[1] * h[5] - h[2] * h[4]; val cy = h[2] * h[3] - h[0] * h[5]; val cz = h[0] * h[4] - h[1] * h[3]
        var ax = h[0] + h[10] * cx; var ay = h[1] + h[10] * cy; var az = h[2] + h[10] * cz
        val an = sqrt(ax * ax + ay * ay + az * az); ax /= an; ay /= an; az /= an
        H3.alignFrames(ax, ay, az, h[3], h[4], h[5], fx, fy, fz, nx, ny, nz, handRot, 9 * sd, tmp)
        // the posed hand axis, normal and across (axis x normal) for the palm's middle
        s[0] = h[0]; s[1] = h[1]; s[2] = h[2]; s[3] = h[3]; s[4] = h[4]; s[5] = h[5]; s[6] = cx; s[7] = cy; s[8] = cz
        H3.apply(handRot, 9 * sd, s, 0, handAxes, 9 * sd)
        H3.apply(handRot, 9 * sd, s, 3, handAxes, 9 * sd + 3)
        H3.apply(handRot, 9 * sd, s, 6, handAxes, 9 * sd + 6)
    }

    /**
     * The wrist offset for hand [sd] whose palm's middle (its own surface, [PALM_AT] of the hand's length out, on the
     * fingers' centreline) is at ([px], [py], [pz]) from the bell's top head's underside middle; stored in [wOff].
     */
    private fun wristFromPalm(sd: Int, px: Double, py: Double, pz: Double) {
        val h = if (sd == 0) frame.handL else frame.handR
        val al = PALM_AT * h[7]; val nl = h[8]; val bl = h[9]
        val o = 9 * sd
        for (k in 0 until 3) wOff[3 * sd + k] = (if (k == 0) px else if (k == 1) py else pz) - al * handAxes[o + k] - nl * handAxes[o + 3 + k] - bl * handAxes[o + 6 + k]
    }

    private var mx = 0.0; private var my = 0.0; private var mz = 0.0; private var mt = 0.0

    private fun add(w: Double, x: Double, y: Double, z: Double) { mx += w * x; my += w * y; mz += w * z; mt += w }

    private fun seg(w: Double, a: Int, b: Int, f: Double) = add(
        w, joints[3 * a] + f * (joints[3 * b] - joints[3 * a]), joints[3 * a + 1] + f * (joints[3 * b + 1] - joints[3 * a + 1]),
        joints[3 * a + 2] + f * (joints[3 * b + 2] - joints[3 * a + 2]),
    )

    /**
     * Centre of mass of the posed joints plus [load] (fraction of body mass): at the held bell's middle ([bell]) for
     * [Prop.GOBLET], half in each hand for [Prop.DUMBBELLS]. [jointFeet]: the feet at their posed ankle-toe middle
     * (moves whose feet leave their rest sole); else the prepared sole centroids (planted feet).
     */
    internal fun computeCom(load: Double, prop: Prop, jointFeet: Boolean) {
        val tb = mass
        mx = 0.0; my = 0.0; mz = 0.0; mt = 0.0
        // head: from the vertex (straight up from the head joint at rest, turned with the head) toward the neck
        s[0] = 0.0; s[1] = frame.heightM - rest[3 * HEAD + 1]; s[2] = 0.0
        H3.apply(globals, 9 * HEAD, s, 0, s, 3)
        val vx = joints[3 * HEAD] + s[3]; val vy = joints[3 * HEAD + 1] + s[4]; val vz = joints[3 * HEAD + 2] + s[5]
        add(tb[0], vx + tb[1] * (joints[3 * NECK] - vx), vy + tb[1] * (joints[3 * NECK + 1] - vy), vz + tb[1] * (joints[3 * NECK + 2] - vz))
        // trunk: along neck -> spine3 -> spine2 -> spine1 -> pelvis -> mid-hip, at its share of the arc length
        val mhx = (joints[3 * HIP_L] + joints[3 * HIP_R]) / 2; val mhy = (joints[3 * HIP_L + 1] + joints[3 * HIP_R + 1]) / 2; val mhz = (joints[3 * HIP_L + 2] + joints[3 * HIP_R + 2]) / 2
        var total = 0.0
        for (i in 0 until 5) total += chainLen(i, mhx, mhy, mhz)
        var want = tb[3] * total
        for (i in 0 until 5) {
            val len = chainLen(i, mhx, mhy, mhz)
            if (want <= len || i == 4) {
                val f = if (len > 0) (want / len).coerceIn(0.0, 1.0) else 0.0
                val a = TRUNK[i]
                val bx = if (i == 4) mhx else joints[3 * TRUNK[i + 1]]; val by = if (i == 4) mhy else joints[3 * TRUNK[i + 1] + 1]; val bz = if (i == 4) mhz else joints[3 * TRUNK[i + 1] + 2]
                add(tb[2], joints[3 * a] + f * (bx - joints[3 * a]), joints[3 * a + 1] + f * (by - joints[3 * a + 1]), joints[3 * a + 2] + f * (bz - joints[3 * a + 2]))
                break
            }
            want -= len
        }
        for (sd in 0 until 2) {
            val a = if (sd == 0) 0 else 4
            seg(tb[4], ARM_L + a, ELBOW_L + a, tb[5])
            seg(tb[6], ELBOW_L + a, WRIST_L + a, tb[7])
            // hand: from the wrist along the forearm's line, de Leva length ~4.9 % of height
            val e = ELBOW_L + a; val w = WRIST_L + a
            var dx = joints[3 * w] - joints[3 * e]; var dy = joints[3 * w + 1] - joints[3 * e + 1]; var dz = joints[3 * w + 2] - joints[3 * e + 2]
            val dn = sqrt(dx * dx + dy * dy + dz * dz); dx /= dn; dy /= dn; dz /= dn
            val hl = HAND_LEN * frame.heightM * tb[9]
            add(tb[8], joints[3 * w] + hl * dx, joints[3 * w + 1] + hl * dy, joints[3 * w + 2] + hl * dz)
            seg(tb[10], HIP_L + a, KNEE_L + a, tb[11])
            seg(tb[12], KNEE_L + a, ANKLE_L + a, tb[13])
            if (jointFeet) seg(tb[14], ANKLE_L + a, TOE_L + a, 0.5)
            else add(tb[14], soleCentroid[2 * sd], 0.5 * ankle[3 * sd + 1], soleCentroid[2 * sd + 1])
            if (load > 0 && prop == Prop.DUMBBELLS) {
                val hl = HAND_LEN * frame.heightM * 0.5
                add(load / 2, joints[3 * w] + hl * dx, joints[3 * w + 1] + hl * dy, joints[3 * w + 2] + hl * dz)
            }
        }
        // one bell in both hands: at its middle
        if (load > 0 && prop == Prop.GOBLET) add(load, bell[9], bell[10], bell[11])
        com[0] = mx / mt; com[1] = my / mt; com[2] = mz / mt
    }

    private fun chainLen(i: Int, mhx: Double, mhy: Double, mhz: Double): Double {
        val a = TRUNK[i]
        val bx = if (i == 4) mhx else joints[3 * TRUNK[i + 1]]; val by = if (i == 4) mhy else joints[3 * TRUNK[i + 1] + 1]; val bz = if (i == 4) mhz else joints[3 * TRUNK[i + 1] + 2]
        val dx = bx - joints[3 * a]; val dy = by - joints[3 * a + 1]; val dz = bz - joints[3 * a + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Signed distance (m) of (x, z) inside the prepared support polygon (+ inside). */
    fun margin(x: Double, z: Double): Double {
        val p = support
        val n = p.size / 2
        var best = Double.MAX_VALUE
        for (i in 0 until n) {
            val ax = p[2 * i]; val az = p[2 * i + 1]
            val bx = p[2 * ((i + 1) % n)]; val bz = p[2 * ((i + 1) % n) + 1]
            val ex = bx - ax; val ez = bz - az
            val d = (ex * (z - az) - ez * (x - ax)) / sqrt(ex * ex + ez * ez)
            if (d < best) best = d
        }
        return best
    }

    // ---- measurements used by the tests and the auto path (no allocation)

    /** Knee flexion (degrees) of side 0/1: angle between thigh and shin. */
    fun kneeAngle(sd: Int): Double = angle(HIP_L + 4 * sd, KNEE_L + 4 * sd, ANKLE_L + 4 * sd)

    /** Ankle dorsiflexion (degrees): the shin's forward tilt in the foot's plane, from its rest (neutral) tilt. */
    fun dorsiflexion(sd: Int): Double {
        val k = KNEE_L + 4 * sd; val a = ANKLE_L + 4 * sd
        val sx = joints[3 * k] - joints[3 * a]; val sy = joints[3 * k + 1] - joints[3 * a + 1]; val sz = joints[3 * k + 2] - joints[3 * a + 2]
        return Math.toDegrees(atan2(sx * fwd[3 * sd] + sz * fwd[3 * sd + 2], sy)) - shinTilt0[sd]
    }

    /** Thigh angle below horizontal (degrees): + when the hip is lower than the knee, - above parallel. */
    fun thighBelowParallel(sd: Int): Double {
        val h = HIP_L + 4 * sd; val k = KNEE_L + 4 * sd
        val dx = joints[3 * k] - joints[3 * h]; val dy = joints[3 * k + 1] - joints[3 * h + 1]; val dz = joints[3 * k + 2] - joints[3 * h + 2]
        // hip below the knee = thigh below parallel
        return Math.toDegrees(atan2(dy, sqrt(dx * dx + dz * dz)))
    }

    /** Trunk lean (degrees): mid-hip to neck from vertical. */
    fun trunkLean(): Double {
        val dx = joints[3 * NECK] - (joints[3 * HIP_L] + joints[3 * HIP_R]) / 2
        val dy = joints[3 * NECK + 1] - (joints[3 * HIP_L + 1] + joints[3 * HIP_R + 1]) / 2
        val dz = joints[3 * NECK + 2] - (joints[3 * HIP_L + 2] + joints[3 * HIP_R + 2]) / 2
        return Math.toDegrees(acos(dy / sqrt(dx * dx + dy * dy + dz * dz)))
    }

    /**
     * Hip flexion (degrees): the thigh's angle from the pelvis's down axis in its sagittal plane, the pelvis taken
     * as the clip tilts it (without the small [pelvisRoll] that evens out the body's leg lengths).
     */
    fun hipFlexion(sd: Int): Double {
        val h = HIP_L + 4 * sd; val k = KNEE_L + 4 * sd
        val dx = joints[3 * k] - joints[3 * h]; val dy = joints[3 * k + 1] - joints[3 * h + 1]; val dz = joints[3 * k + 2] - joints[3 * h + 2]
        // tilt about +X: up = (0, cos, sin), forward = (0, -sin, cos)
        val c = cos(pelvisTilt); val sn = sin(pelvisTilt)
        val up = dy * c + dz * sn
        val fw = -dy * sn + dz * c
        return Math.toDegrees(atan2(fw, -up))
    }

    /**
     * Knee tracking: distance (m) of the knee from the leg plane through the hip, the ankle and the 2nd toe
     * (3D), and from the hip-2nd-toe line in the front view (x, y).
     */
    fun kneeOffPlane(sd: Int): Double {
        val h = HIP_L + 4 * sd; val k = KNEE_L + 4 * sd; val a = ANKLE_L + 4 * sd
        val ax = joints[3 * a] - joints[3 * h]; val ay = joints[3 * a + 1] - joints[3 * h + 1]; val az = joints[3 * a + 2] - joints[3 * h + 2]
        val tx = toePoint[3 * sd] - joints[3 * h]; val ty = toePoint[3 * sd + 1] - joints[3 * h + 1]; val tz = toePoint[3 * sd + 2] - joints[3 * h + 2]
        var nx = ay * tz - az * ty; var ny = az * tx - ax * tz; var nz = ax * ty - ay * tx
        val nn = sqrt(nx * nx + ny * ny + nz * nz); nx /= nn; ny /= nn; nz /= nn
        return abs((joints[3 * k] - joints[3 * h]) * nx + (joints[3 * k + 1] - joints[3 * h + 1]) * ny + (joints[3 * k + 2] - joints[3 * h + 2]) * nz)
    }

    /**
     * Front view (x, y): the knee's signed horizontal offset from the hip-2nd-toe line at the knee's height, + to
     * the outside of the leg, - to the inside (valgus).
     */
    fun kneeFrontOffset(sd: Int): Double {
        val h = HIP_L + 4 * sd; val k = KNEE_L + 4 * sd
        val hx = joints[3 * h]; val hy = joints[3 * h + 1]
        val tx = toePoint[3 * sd]; val ty = toePoint[3 * sd + 1]
        val kx = joints[3 * k]; val ky = joints[3 * k + 1]
        // x of the line at the knee's height
        val lineX = if (abs(hy - ty) < 1e-9) hx else hx + (tx - hx) * (ky - hy) / (ty - hy)
        return (if (sd == 0) 1.0 else -1.0) * (kx - lineX)
    }

    private fun angle(a: Int, b: Int, c: Int): Double {
        var ux = joints[3 * b] - joints[3 * a]; var uy = joints[3 * b + 1] - joints[3 * a + 1]; var uz = joints[3 * b + 2] - joints[3 * a + 2]
        var wx = joints[3 * c] - joints[3 * b]; var wy = joints[3 * c + 1] - joints[3 * b + 1]; var wz = joints[3 * c + 2] - joints[3 * b + 2]
        val nu = sqrt(ux * ux + uy * uy + uz * uz); val nw = sqrt(wx * wx + wy * wy + wz * wz)
        ux /= nu; uy /= nu; uz /= nu; wx /= nw; wy /= nw; wz /= nw
        return Math.toDegrees(acos((ux * wx + uy * wy + uz * wz).coerceIn(-1.0, 1.0)))
    }

    companion object {
        const val N = Pose3d.N
        const val PELVIS = 0; const val SPINE1 = 1; const val SPINE2 = 2; const val SPINE3 = 3; const val NECK = 4; const val HEAD = 5
        const val CLAV_L = 6; const val ARM_L = 7; const val ELBOW_L = 8; const val WRIST_L = 9
        const val CLAV_R = 10; const val ARM_R = 11; const val ELBOW_R = 12; const val WRIST_R = 13
        const val HIP_L = 14; const val KNEE_L = 15; const val ANKLE_L = 16; const val TOE_L = 17
        const val HIP_R = 18; const val KNEE_R = 19; const val ANKLE_R = 20; const val TOE_R = 21
        /** poses.LOGICAL parents. */
        val PARENT = intArrayOf(-1, 0, 1, 2, 3, 4, 3, 6, 7, 8, 3, 10, 11, 12, 0, 14, 15, 16, 0, 18, 19, 20)
        private val TRUNK = intArrayOf(NECK, SPINE3, SPINE2, SPINE1, PELVIS)
        private val UPPER_FK = intArrayOf(SPINE1, SPINE2, SPINE3, NECK, HEAD, CLAV_L, CLAV_R, HIP_L, HIP_R)
        /** Knees never fully lock (a straight leg is the IK's singular point). */
        const val MIN_KNEE = 4.0
        /** The palm's middle on the hand's axis, as a fraction of its length from the wrist (where a bell rests). */
        const val PALM_AT = BodyDeformer.PALM_AT
        /** Goblet cup: the palms' surface this far above the head's underside (m; negative: the skin pressed on it). */
        const val CUP_GAP = -0.003
        /** Goblet cup: the fingers turned in from straight ahead, the palm tilted in from facing up (radians). */
        val CUP_TURN = 20 * H3.DEG
        val CUP_TILT = 25 * H3.DEG
        /** Goblet cup: the palms' middles this far ahead of the handle (under the head's front half). */
        const val CUP_FWD = 0.04
        /** Sumo hang: the palms' middles this far above the top head's underside (on its sides). */
        const val HANG_PALM = 0.006
        /** Sumo hang: the palms' surface this far off the head's sides (the hooked fingers reach under it). */
        const val HANG_GAP = 0.0025
        private const val ROLL_ITERS = 4
        /** Balance target along the foot, heel (0) to 2nd toe (1): mid-foot. */
        const val MIDFOOT = 0.45
        private const val HAND_LEN = 0.049

        // de Leva (1996) adjusted Zatsiorsky–Seluyanov tables: mass fraction, CoM position from the proximal end.
        // [head m, head com from vertex, trunk m, trunk com from cervicale, upper arm m, com, forearm m, com,
        //  hand m, com, thigh m, com, shank m, com, foot m]
        private val DE_LEVA_M = doubleArrayOf(0.0694, 0.5976, 0.4346, 0.4486, 0.0271, 0.5772, 0.0162, 0.4574, 0.0061, 0.7900, 0.1416, 0.4095, 0.0433, 0.4459, 0.0137)
        private val DE_LEVA_F = doubleArrayOf(0.0668, 0.5894, 0.4257, 0.4151, 0.0255, 0.5754, 0.0138, 0.4559, 0.0056, 0.7474, 0.1478, 0.3612, 0.0481, 0.4416, 0.0129)
    }
}
