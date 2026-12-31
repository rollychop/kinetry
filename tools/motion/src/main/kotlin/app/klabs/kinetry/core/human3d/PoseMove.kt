package app.klabs.kinetry.core.human3d

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A held or slow floor move (packs P3: yoga and floor basics, B1): the pose at each time is built by [build] from
 * plain anatomical directions (each limb segment's direction and its hinge, the trunk's flexion, side bend and twist)
 * in a body frame that the whole figure turns with (upright, lying on the back, ...), then:
 * - the limbs in [plants] are planted: their ends are fixed in the world for the whole loop (a foot flat on its sole, a
 *   hand flat on its palm, the height from the body's own measures as the squat's and the plank's), each limb reaching
 *   its end by two-bone IK, so a planted hand or foot never slides;
 * - a move with no planted limb rests on its skin: the figure is lifted so the lowest point of the deformed body (the
 *   app's own deformer, the body pack's mesh) over the whole loop touches the floor, never under it.
 * Breathing is the only motion of a hold: a slow 6 s cycle in the chest, shoulders and head.
 */
abstract class PoseMove(
    id: String,
    period: Double,
    private val keys: DoubleArray,
    private val still: Double,
    private val bits: Int,
    /** Limbs planted on the floor by IK ([Move3d.FOOT_L], [Move3d.FOOT_R], [Move3d.HAND_L], [Move3d.HAND_R]). */
    val plants: Int = 0,
) : Move3d(id, period) {
    override val keyTimes: DoubleArray get() = keys.copyOf()
    override fun stillTime(): Double = still
    override fun contacts(time: Double): Int = bits

    /** Builds the pose at [t] into [k] (directions in the body frame, see [PoseKit]). */
    abstract fun build(k: PoseKit, t: Double)

    /** After the built pose's joints are placed (lifted): limbs that reach a point of the body ([PoseKit.legIk] ...). */
    open fun after(k: PoseKit, t: Double) {}

    /**
     * Two groups of logical joints (KMesh.LOGICAL names) whose skin should rest on the floor together: the whole figure
     * is tipped about the world x axis until their lowest points are level (lying on the back: the pelvis and the
     * upper back), or null.
     */
    open val level: Pair<Set<String>, Set<String>>? get() = null

    /**
     * More groups to bring level with [level]'s first group, each by its own angle that [build] reads as
     * [PoseKit.extra] (in order, degrees): the legs' lift, the head's tilt ...
     */
    open val levelMore: List<Set<String>> get() = emptyList()

    /** [level] by [PoseKit.extra] 0 instead of tipping the figure ([levelMore] then from extra 1). */
    open val levelByExtra: Boolean get() = false

    /**
     * Balance a figure on its feet: its body (the deformed skin's volume centroid) is moved over the middle of what
     * touches the floor (the pelvis shifts; feet placed in [after] stay where they are).
     */
    open val balance: Boolean get() = false

    /** A planted hand's elbow bend at the still time (degrees): slack for the breath. */
    open val plantElbow: Double get() = 6.0

    companion object {
        /** Contact bits past the generator's own ([Move3d.FOOT_L] ...): the seat, the back and the head on the floor. */
        const val SEAT_ON = 256
        const val BACK_ON = 512
        const val HEAD_ON = 1024
        const val SHIN_L_ON = 2048
        const val SHIN_R_ON = 4096
    }
}

/**
 * What a [PoseMove] builds with: the body frame, the trunk's joints, and each limb's segments by direction. Vectors are
 * in the body frame (x = the body's left, y = up, z = forward, as the rest pose stands); [body] turns them into the
 * world.
 */
class PoseKit internal constructor(private val mo: Motion3d) {
    internal val bodyRot = DoubleArray(9)
    /** Per joint (hips and shoulders): where its limb's knee or elbow points (world, unit), set by [leg] and [arm]. */
    internal val point = DoubleArray(3 * Motion3d.N)

    /** The solver's current lift (m), for [legIk] and [standY]. */
    internal var liftX = 0.0
    internal var liftY = 0.0
    internal var liftZ = 0.0
    /** Angles the solver sets for [PoseMove.levelMore] (degrees), read by [PoseMove.build]. */
    val extra = DoubleArray(4)
    internal val pelvis = DoubleArray(3)
    private val loc = DoubleArray(9)
    private val tmp = DoubleArray(27)
    private val v = DoubleArray(12)
    private val scratch = DoubleArray(18)
    internal val foot = BooleanArray(2)
    internal val hand = BooleanArray(2)
    /** Per side: the fingers' direction and the palm's normal in the world (hand set by [arm]). */
    internal val handDir = DoubleArray(12)
    /** Per side: the foot's heel-to-toe direction and its sole's normal in the world (foot set by [leg]). */
    internal val footDir = DoubleArray(12)

    internal fun reset() {
        H3.identity(bodyRot, 0); pelvis.fill(0.0); foot.fill(false); hand.fill(false)
    }

    /** The body frame: [r] (row-major) maps body vectors to the world. */
    fun body(r: DoubleArray) = H3.copy9(r, 0, bodyRot, 0)

    /** The pelvis joint's place (world, before the floor lift). */
    fun pelvisAt(x: Double, y: Double, z: Double) { pelvis[0] = x; pelvis[1] = y; pelvis[2] = z }

    private fun local(flex: Double, side: Double, twist: Double, out: DoubleArray, o: Int) {
        // twist (turn to the left +) * side bend (to the left +) * flexion (forward +), each about the parent's axes
        H3.rodrigues(0.0, 1.0, 0.0, twist * H3.DEG, tmp, 0)
        H3.rodrigues(0.0, 0.0, 1.0, -side * H3.DEG, tmp, 9)
        H3.rodrigues(1.0, 0.0, 0.0, flex * H3.DEG, tmp, 18)
        H3.mul(tmp, 0, tmp, 9, loc, 0)
        H3.mul(loc, 0, tmp, 18, out, o)
    }

    /**
     * The pelvis placed so the middle of the hips (side -1), or hip [sd], is at the world point (x, y, z) (call after
     * [pelvisTurn]): a pelvis tipping or rolling about its hips, not about its own joint.
     */
    fun hipsAt(x: Double, y: Double, z: Double, sd: Int = -1) {
        val r = mo.rest
        for (k in 0 until 3) {
            v[k] = when (sd) {
                0 -> r[3 * Motion3d.HIP_L + k]; 1 -> r[3 * Motion3d.HIP_R + k]
                else -> (r[3 * Motion3d.HIP_L + k] + r[3 * Motion3d.HIP_R + k]) / 2
            } - r[3 * Motion3d.PELVIS + k]
        }
        H3.apply(mo.globals, 9 * Motion3d.PELVIS, v, 0, v, 3)
        pelvis[0] = x - v[3]; pelvis[1] = y - v[4]; pelvis[2] = z - v[5]
    }

    /**
     * The pelvis placed so the point at body offset (ox, oy, oz) from its rest joint (turned with it) is at the world
     * point (x, y, z) (call after [pelvisTurn]): a pelvis rolling about the back of the sacrum on the floor.
     */
    fun pelvisPivot(ox: Double, oy: Double, oz: Double, x: Double, y: Double, z: Double) {
        v[0] = ox; v[1] = oy; v[2] = oz
        H3.apply(mo.globals, 9 * Motion3d.PELVIS, v, 0, v, 3)
        pelvis[0] = x - v[3]; pelvis[1] = y - v[4]; pelvis[2] = z - v[5]
    }

    /** A joint's world place (in [PoseMove.after]: lifted). */
    fun joint(j: Int) = DoubleArray(3) { mo.joints[3 * j + it] }

    /** The ankle's height over the floor for a foot flat on its sole, and the wrist's for a hand flat on its palm. */
    fun soleAnkleY(sd: Int): Double {
        val an = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
        return mo.rest[3 * an + 1] - (if (sd == 0) mo.frame.soleYL else mo.frame.soleYR)
    }
    fun palmWristY(sd: Int): Double = (if (sd == 0) mo.frame.handL else mo.frame.handR)[6] + PoseSolver.HAND_CLEAR

    /** Leg [sd]'s length from hip to ankle with the knee bent [knee] degrees. */
    fun legReach(sd: Int, knee: Double): Double {
        val a = mo.lt[sd]; val b = mo.ls[sd]
        return sqrt(a * a + b * b + 2 * a * b * cos(knee * H3.DEG))
    }

    /**
     * Pelvis height (after [pelvisTurn], with the pelvis at x, z) at which leg [sd] reaches the ankle at world (ax, ay,
     * az) with its knee bent [knee] degrees.
     */
    fun standY(sd: Int, x: Double, z: Double, ax: Double, ay: Double, az: Double, knee: Double): Double {
        val r = mo.rest
        val h = if (sd == 0) Motion3d.HIP_L else Motion3d.HIP_R
        for (k in 0 until 3) v[k] = r[3 * h + k] - r[3 * Motion3d.PELVIS + k]
        H3.apply(mo.globals, 9 * Motion3d.PELVIS, v, 0, v, 3)
        // the balance's shift ([PoseMove.balance]) moves the pelvis over feet that stay put
        val dx = x + liftX + v[3] - ax; val dz = z + liftZ + v[5] - az; val d = legReach(sd, knee)
        return ay - v[4] + sqrt(maxOf(d * d - dx * dx - dz * dz, 0.0))
    }

    /**
     * Leg [sd] (in [PoseMove.after]) reaching its ankle to world (ax, ay, az), the knee toward [pole], the foot as [leg]'s.
     * [fromFloor]: ay is a height over the floor as built (the solver's lift raises it with the body, so a foot on the floor
     * stays on it); false for a point already taken from the lifted body ([joint]).
     */
    fun legIk(sd: Int, ax: Double, ay: Double, az: Double, pole: DoubleArray, toe: DoubleArray, sole: DoubleArray, fromFloor: Boolean = true) {
        val o = if (sd == 0) 0 else 4
        world(pole[0], pole[1], pole[2], 3)
        mo.legTo(sd, ax, ay + (if (fromFloor) liftY else 0.0), az, v[3], v[4], v[5])
        world(toe[0], toe[1], toe[2], 0); val fx = v[0]; val fy = v[1]; val fz = v[2]
        world(sole[0], sole[1], sole[2], 0)
        footRot(sd, fx, fy, fz, v[0], v[1], v[2], mo.globals, 9 * (Motion3d.ANKLE_L + o))
        H3.copy9(mo.globals, 9 * (Motion3d.ANKLE_L + o), mo.globals, 9 * (Motion3d.TOE_L + o))
        mo.fk(Motion3d.TOE_L + o)
    }

    /**
     * Arm [sd] (in [PoseMove.after]) reaching the wrist to world (wx, wy, wz), the elbow toward [pole] (body), the hand's
     * fingers along [fingers] with the palm facing [palm] (body vectors).
     */
    fun armIk(sd: Int, wx: Double, wy: Double, wz: Double, pole: DoubleArray, fingers: DoubleArray, palm: DoubleArray) {
        val a = if (sd == 0) 0 else 4
        world(pole[0], pole[1], pole[2], 3)
        mo.armTo(sd, wx, wy, wz, v[3], v[4], v[5])
        mo.fk(Motion3d.ELBOW_L + a)
        world(fingers[0], fingers[1], fingers[2], 0); val fx = v[0]; val fy = v[1]; val fz = v[2]
        world(palm[0], palm[1], palm[2], 0)
        handRot(sd, fx, fy, fz, v[0], v[1], v[2], mo.globals, 9 * (Motion3d.WRIST_L + a))
        mo.fk(Motion3d.WRIST_L + a)
    }

    /**
     * The wrist place (world, into [out]) that puts hand [sd]'s palm middle on world point p with the fingers along
     * world f and the palm facing world n (the palm's normal: toward what it rests on).
     */
    fun wristForPalm(sd: Int, p: DoubleArray, f: DoubleArray, n: DoubleArray, out: DoubleArray) {
        handRot(sd, f[0], f[1], f[2], n[0], n[1], n[2], tmp, 0)
        val h = if (sd == 0) mo.frame.handL else mo.frame.handR
        // the palm's middle at rest: PALM_AT of the length along the axis, the palm's surface along the normal
        val al = Motion3d.PALM_AT * h[7]; val nl = h[8]
        for (k in 0 until 3) v[k] = al * h[k] + nl * h[3 + k]
        H3.apply(tmp, 0, v, 0, v, 3)
        for (k in 0 until 3) out[k] = p[k] - v[3 + k]
    }

    /** A world vector from a body one. */
    fun toWorld(b: DoubleArray): DoubleArray { world(b[0], b[1], b[2], 0); return doubleArrayOf(v[0], v[1], v[2]) }

    /** The pelvis turned from the body frame (flexion = tipping forward, degrees). */
    fun pelvisTurn(flex: Double, side: Double = 0.0, twist: Double = 0.0) {
        local(flex, side, twist, v, 0)
        H3.mul(bodyRot, 0, v, 0, mo.globals, 9 * Motion3d.PELVIS)
    }

    /** A trunk or head joint ([Motion3d.SPINE1] .. [Motion3d.HEAD]) turned from its parent (degrees). */
    fun turn(j: Int, flex: Double, side: Double = 0.0, twist: Double = 0.0) {
        local(flex, side, twist, v, 0)
        H3.mul(mo.globals, 9 * Motion3d.PARENT[j], v, 0, mo.globals, 9 * j)
    }

    /** A body-frame vector into the world. */
    private fun world(x: Double, y: Double, z: Double, o: Int) {
        v[0] = x; v[1] = y; v[2] = z
        H3.apply(bodyRot, 0, v, 0, v, o)
    }

    /**
     * Leg [sd]: the thigh along body direction [thigh], the kneecap facing [kneecap] (made square to the thigh), the
     * knee bent [knee] degrees (the shin turns back from the kneecap's side). The foot: heel-to-toe along [toe] with the
     * sole's normal [sole] (body vectors), or (null) in line with the shin as it stands at rest.
     */
    fun leg(sd: Int, thigh: DoubleArray, kneecap: DoubleArray, knee: Double, toe: DoubleArray? = null, sole: DoubleArray? = null) {
        val o = if (sd == 0) 0 else 4
        world(thigh[0], thigh[1], thigh[2], 3); world(kneecap[0], kneecap[1], kneecap[2], 6)
        limb(Motion3d.HIP_L + o, Motion3d.KNEE_L + o, Motion3d.ANKLE_L + o, 1.0, 0.0, 0.0, knee)
        if (toe != null && sole != null) {
            world(toe[0], toe[1], toe[2], 0); val fx = v[0]; val fy = v[1]; val fz = v[2]
            world(sole[0], sole[1], sole[2], 0)
            footDir[6 * sd] = fx; footDir[6 * sd + 1] = fy; footDir[6 * sd + 2] = fz
            footDir[6 * sd + 3] = v[0]; footDir[6 * sd + 4] = v[1]; footDir[6 * sd + 5] = v[2]
            footRot(sd, fx, fy, fz, v[0], v[1], v[2], mo.globals, 9 * (Motion3d.ANKLE_L + o))
            foot[sd] = true
        } else {
            H3.copy9(mo.globals, 9 * (Motion3d.KNEE_L + o), mo.globals, 9 * (Motion3d.ANKLE_L + o))
        }
        H3.copy9(mo.globals, 9 * (Motion3d.ANKLE_L + o), mo.globals, 9 * (Motion3d.TOE_L + o))
    }

    /**
     * Arm [sd]: the upper arm along body direction [upper], the elbow's point facing [elbowPoint] (made square), the
     * elbow bent [elbow] degrees (the forearm turns away from the point). The hand: fingers along [fingers] with the
     * palm facing [palm] (body vectors), or (null) in line with the forearm.
     */
    fun arm(sd: Int, upper: DoubleArray, elbowPoint: DoubleArray, elbow: Double, fingers: DoubleArray? = null, palm: DoubleArray? = null) {
        val a = if (sd == 0) 0 else 4
        world(upper[0], upper[1], upper[2], 3); world(elbowPoint[0], elbowPoint[1], elbowPoint[2], 6)
        limb(Motion3d.ARM_L + a, Motion3d.ELBOW_L + a, Motion3d.WRIST_L + a, mo.hinge0[3 * sd], mo.hinge0[3 * sd + 1], mo.hinge0[3 * sd + 2], elbow)
        if (fingers != null && palm != null) {
            world(fingers[0], fingers[1], fingers[2], 0); val fx = v[0]; val fy = v[1]; val fz = v[2]
            world(palm[0], palm[1], palm[2], 0)
            handDir[6 * sd] = fx; handDir[6 * sd + 1] = fy; handDir[6 * sd + 2] = fz
            handDir[6 * sd + 3] = v[0]; handDir[6 * sd + 4] = v[1]; handDir[6 * sd + 5] = v[2]
            handRot(sd, fx, fy, fz, v[0], v[1], v[2], mo.globals, 9 * (Motion3d.WRIST_L + a))
            hand[sd] = true
        } else {
            H3.copy9(mo.globals, 9 * (Motion3d.ELBOW_L + a), mo.globals, 9 * (Motion3d.WRIST_L + a))
        }
    }

    /**
     * Segments [j] -> [c] -> [e] from the world direction at v[3..5] and the point at v[6..8]: the hinge is point x
     * direction, the second segment the first turned about it by [bend] degrees; each segment's rest hinge reference
     * ([hx], [hy], [hz]) goes onto it (as [Motion3d.legTo] and [Motion3d.armTo]).
     */
    private fun limb(j: Int, c: Int, e: Int, hx: Double, hy: Double, hz: Double, bend: Double) {
        var dx = v[3]; var dy = v[4]; var dz = v[5]
        val dn = sqrt(dx * dx + dy * dy + dz * dz); dx /= dn; dy /= dn; dz /= dn
        var px = v[6]; var py = v[7]; var pz = v[8]
        val pd = px * dx + py * dy + pz * dz
        px -= pd * dx; py -= pd * dy; pz -= pd * dz
        val pn = sqrt(px * px + py * py + pz * pz); px /= pn; py /= pn; pz /= pn
        val nx = py * dz - pz * dy; val ny = pz * dx - px * dz; val nz = px * dy - py * dx
        // the knee or elbow sticks out toward its point: the planted limb's IK pole
        point[3 * j] = px; point[3 * j + 1] = py; point[3 * j + 2] = pz
        H3.rodrigues(nx, ny, nz, bend * H3.DEG, tmp, 0)
        v[9] = dx; v[10] = dy; v[11] = dz
        H3.apply(tmp, 0, v, 9, v, 9)
        val r = mo.rest
        H3.alignFrames(r[3 * c] - r[3 * j], r[3 * c + 1] - r[3 * j + 1], r[3 * c + 2] - r[3 * j + 2], hx, hy, hz, dx, dy, dz, nx, ny, nz, mo.globals, 9 * j, tmp)
        H3.alignFrames(r[3 * e] - r[3 * c], r[3 * e + 1] - r[3 * c + 1], r[3 * e + 2] - r[3 * c + 2], hx, hy, hz, v[9], v[10], v[11], nx, ny, nz, mo.globals, 9 * c, tmp)
    }

    /** Foot [sd]'s rotation: rest heel-to-toe (horizontal) and up onto the world (fx..) and (nx..). */
    internal fun footRot(sd: Int, fx: Double, fy: Double, fz: Double, nx: Double, ny: Double, nz: Double, out: DoubleArray, o: Int) {
        val r = mo.rest
        val an = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R; val to = if (sd == 0) Motion3d.TOE_L else Motion3d.TOE_R
        H3.alignFrames(r[3 * to] - r[3 * an], 0.0, r[3 * to + 2] - r[3 * an + 2], 0.0, 1.0, 0.0, fx, fy, fz, nx, ny, nz, out, o, tmp)
    }

    /** Hand [sd]'s rotation: the fingers' rest direction and palm normal ([BodyDeformer.gripAxes]) onto the world. */
    internal fun handRot(sd: Int, fx: Double, fy: Double, fz: Double, nx: Double, ny: Double, nz: Double, out: DoubleArray, o: Int) {
        val h = if (sd == 0) mo.frame.handL else mo.frame.handR
        BodyDeformer.gripAxes(h, tmp)
        val gx = tmp[0]; val gy = tmp[1]; val gz = tmp[2]
        H3.alignFrames(gx, gy, gz, h[3], h[4], h[5], fx, fy, fz, nx, ny, nz, out, o, scratch)
    }

    companion object {
        /** A unit body vector from the straight-down limb turned forward by [flex] then out by [abd] (degrees) on side [sd]. */
        fun down(sd: Int, flex: Double, abd: Double): DoubleArray {
            val sg = if (sd == 0) 1.0 else -1.0
            val f = flex * H3.DEG; val a = abd * H3.DEG
            // Rz(sg a) * Rx(-f) * (0, -1, 0)
            val y0 = -cos(f); val z0 = sin(f)
            return doubleArrayOf(-sin(sg * a) * y0, cos(sg * a) * y0, z0)
        }

        /** [d] turned about the unit axis [axis] by [deg] degrees. */
        fun turned(d: DoubleArray, axis: DoubleArray, deg: Double): DoubleArray {
            val m = DoubleArray(9); H3.rodrigues(axis[0], axis[1], axis[2], deg * H3.DEG, m, 0)
            val o = DoubleArray(3); H3.apply(m, 0, d, 0, o, 0); return o
        }

        fun vec(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)

        fun unit(x: Double, y: Double, z: Double): DoubleArray { val n = sqrt(x * x + y * y + z * z); return doubleArrayOf(x / n, y / n, z / n) }

        fun rot(ax: Double, ay: Double, az: Double, deg: Double) = DoubleArray(9).also { H3.rodrigues(ax, ay, az, deg * H3.DEG, it, 0) }

        fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9).also { H3.mul(a, 0, b, 0, it, 0) }

        /** Lying on the back, head toward +z (as the planks' head), the face up: the body's left on -x. */
        val SUPINE = doubleArrayOf(-1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0)
    }
}

/** Poses a [PoseMove]: builds, lifts to the floor or plants, and keeps the planted ends fixed. */
internal class PoseSolver(private val mo: Motion3d) {
    private val kit = PoseKit(mo)
    private var prepared: PoseMove? = null
    private val lift = DoubleArray(3)
    private var tilt = 0.0
    private val tiltM = DoubleArray(18)
    /** Planted ends: per side the ankle (3) and the wrist (3) targets, and their rotations (9 each). */
    private val ankleAt = DoubleArray(6); private val ankleRot = DoubleArray(18)
    private val wristAt = DoubleArray(6); private val wristRot = DoubleArray(18)
    private val pose = Pose3d()
    private val deformer by lazy { BodyDeformer(mo.frame.mesh ?: error("floor moves need the body mesh (BodyFrame.of)"), appRules = true) }
    private val boneM by lazy { DoubleArray(12 * (mo.frame.mesh!!.bones.size)) }
    /** Per side: how far the back of the hand reaches from the wrist joint against the palm's normal (m, at rest). */
    private val backOfHand by lazy {
        val mesh = mo.frame.mesh!!
        DoubleArray(2) { sd ->
            val h = if (sd == 0) mo.frame.handL else mo.frame.handR
            val wb = mesh.bones[mesh.logicalBone(if (sd == 0) "wrist_l" else "wrist_r")]
            var back = 0.0
            for (v in 0 until mesh.vertexCount) {
                if (!handVertex[v] || (mesh.positions[3 * v] > 0) != (sd == 0)) continue
                val d = (mesh.positions[3 * v] - wb.bindX) * h[3] + (mesh.positions[3 * v + 1] - wb.bindY) * h[4] + (mesh.positions[3 * v + 2] - wb.bindZ) * h[5]
                back = maxOf(back, -d)
            }
            back
        }
    }

    /** Vertices whose main bone is an arm's (upper arm, forearm, hand, or under them): [0] the left arm's, [1] the right's, [2] both. */
    private val armVertex by lazy {
        val mesh = mo.frame.mesh!!
        val roots = listOf(mesh.logicalBone("arm_l"), mesh.logicalBone("arm_r"))
        val side = IntArray(mesh.vertexCount) { v ->
            var best = 0; var bw = -1.0
            for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
            var x = best; var hit = -1
            while (x >= 0) { val r = roots.indexOf(x); if (r >= 0) { hit = r; break }; x = mesh.bones[x].parent }
            hit
        }
        arrayOf(BooleanArray(side.size) { side[it] == 0 }, BooleanArray(side.size) { side[it] == 1 }, BooleanArray(side.size) { side[it] >= 0 })
    }

    /** Vertices whose main bone is a hand's (or under it). */
    private val handVertex by lazy {
        val mesh = mo.frame.mesh!!
        val roots = setOf(mesh.logicalBone("wrist_l"), mesh.logicalBone("wrist_r"))
        BooleanArray(mesh.vertexCount) { v ->
            var best = 0; var bw = -1.0
            for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
            var x = best; var hit = false
            while (x >= 0) { if (x in roots) { hit = true; break }; x = mesh.bones[x].parent }
            hit
        }
    }
    /** The lowest skin point (m) found while preparing, before the lift (diagnostics). */
    var skinLow = 0.0
        private set

    fun evaluate(m: PoseMove, t: Double, out: Pose3d) {
        if (prepared !== m) prepare(m)
        posed(m, t, true)
        mo.emit(out)
    }

    /** Builds [m] at [t], places it (lift), and reaches the planted ends ([plant]). */
    private fun posed(m: PoseMove, t: Double, plant: Boolean) {
        mo.groundShift = 0.0; mo.ikMiss = 0.0; mo.footPitch[0] = 0.0; mo.footPitch[1] = 0.0
        kit.reset()
        kit.liftX = lift[0]; kit.liftZ = lift[2]
        m.build(kit, t)
        // the trunk and head turn with their parents as built; the clavicles with the chest
        val g = mo.globals
        H3.copy9(g, 9 * Motion3d.SPINE3, g, 9 * Motion3d.CLAV_L); H3.copy9(g, 9 * Motion3d.SPINE3, g, 9 * Motion3d.CLAV_R)
        if (tilt != 0.0) {
            // the whole figure tipped about the world x axis through the origin ([PoseMove.level])
            H3.rodrigues(1.0, 0.0, 0.0, tilt, tiltM, 0)
            for (j in 0 until Motion3d.N) { H3.mul(tiltM, 0, g, 9 * j, tiltM, 9); H3.copy9(tiltM, 9, g, 9 * j) }
            H3.apply(tiltM, 0, kit.pelvis, 0, kit.pelvis, 0)
        }
        for (k in 0 until 3) mo.joints[3 * Motion3d.PELVIS + k] = kit.pelvis[k] + lift[k]
        for (j in 1 until Motion3d.N) mo.fk(j)
        kit.liftY = lift[1]
        m.after(kit, t)
        if (!plant) return
        for (sd in 0 until 2) {
            val o = if (sd == 0) 0 else 4
            val fb = if (sd == 0) Move3d.FOOT_L else Move3d.FOOT_R
            if (m.plants and fb != 0) {
                val h = Motion3d.HIP_L + o; val kn = Motion3d.KNEE_L + o
                val j = mo.joints
                // the knee goes where the built kneecap points
                val q = kit.point
                mo.legTo(sd, ankleAt[3 * sd], ankleAt[3 * sd + 1], ankleAt[3 * sd + 2], q[3 * h], q[3 * h + 1], q[3 * h + 2])
                H3.copy9(ankleRot, 9 * sd, g, 9 * (Motion3d.ANKLE_L + o)); H3.copy9(ankleRot, 9 * sd, g, 9 * (Motion3d.TOE_L + o))
                mo.fk(Motion3d.TOE_L + o)
            }
            val hb = if (sd == 0) Move3d.HAND_L else Move3d.HAND_R
            if (m.plants and hb != 0) {
                val a = Motion3d.ARM_L + o; val e = Motion3d.ELBOW_L + o
                val j = mo.joints
                // the elbow goes where the built elbow points
                val q = kit.point
                mo.armTo(sd, wristAt[3 * sd], wristAt[3 * sd + 1], wristAt[3 * sd + 2], q[3 * a], q[3 * a + 1], q[3 * a + 2])
                mo.fk(e)
                H3.copy9(wristRot, 9 * sd, g, 9 * (Motion3d.WRIST_L + o))
                mo.fk(Motion3d.WRIST_L + o)
            }
        }
    }

    private fun prepare(m: PoseMove) {
        prepared = m
        lift.fill(0.0)
        tilt = 0.0
        kit.extra.fill(0.0)
        m.level?.let { (a, b) ->
            val e0 = if (m.levelByExtra) 1 else 0
            levelOn(m, a, b, if (m.levelByExtra) 0 else -1)
            for ((i, c) in m.levelMore.withIndex()) levelOn(m, a, c, i + e0)
        }
        val f = mo.frame
        val feet = m.plants and (Move3d.FOOT_L or Move3d.FOOT_R) != 0
        if (feet) {
            // planted feet flat on their soles (as the squat's): the ankle at its rest height over the sole
            posed(m, m.stillTime(), false)
            var dy = Double.MAX_VALUE
            for (sd in 0 until 2) {
                if (m.plants and (if (sd == 0) Move3d.FOOT_L else Move3d.FOOT_R) == 0) continue
                val an = if (sd == 0) Motion3d.ANKLE_L else Motion3d.ANKLE_R
                dy = minOf(dy, mo.rest[3 * an + 1] - (if (sd == 0) f.soleYL else f.soleYR) - mo.joints[3 * an + 1])
            }
            lift[1] = dy
            capture(m)
            skinLow = lowest(m, null)
            return
        }
        // resting on the skin: the lowest deformed point over the loop on the floor. Planted hands are placed on the
        // floor by construction, so their forearms and hands are left out and the rest of the body comes down to it;
        // then a planted hand is raised until its forearm rests on the floor, never under it
        raise.fill(0.0)
        repeat(5) {
            capture(m)
            if (m.balance) balanceOn(m)
            val low = lowest(m, if (m.plants != 0) armVertex[2] else null)
            if (it == 0) skinLow = low
            lift[1] += -low + SKIN_CLEAR
            if (m.plants != 0) {
                capture(m)
                for (sd in 0 until 2) {
                    if (m.plants and (if (sd == 0) Move3d.HAND_L else Move3d.HAND_R) == 0) continue
                    val la = lowest(m, armVertex[sd], only = true)
                    raise[sd] = maxOf(0.0, raise[sd] - la + ARM_CLEAR)
                }
            }
        }
        capture(m)
    }

    /**
     * Tips the figure ([tilt]; or with [extra] >= 0 that angle of [PoseKit.extra]) until the skin of the joints [a] and
     * of [b] is equally low at the still time.
     */
    private fun levelOn(m: PoseMove, a: Set<String>, b: Set<String>, extra: Int) {
        val mesh = mo.frame.mesh!!
        val own = IntArray(mesh.vertexCount) { v ->
            var best = 0; var bw = -1.0
            for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
            var x = best
            while (x >= 0 && KMesh.LOGICAL.none { mesh.logicalBone(it) == x }) x = mesh.bones[x].parent
            if (x < 0) -1 else KMesh.LOGICAL.indexOfFirst { mesh.logicalBone(it) == x }
        }
        val ia = a.map { KMesh.LOGICAL.indexOf(it) }.toSet(); val ib = b.map { KMesh.LOGICAL.indexOf(it) }.toSet()
        fun gap(phi: Double): Double {
            if (extra < 0) tilt = phi else kit.extra[extra] = phi / H3.DEG
            posed(m, m.stillTime(), false)
            mo.emit(pose); deformer.deform(pose, boneM)
            val p = deformer.positions
            var la = Double.MAX_VALUE; var lb = Double.MAX_VALUE
            for (v in 0 until mesh.vertexCount) {
                if (own[v] in ia) la = minOf(la, p[3 * v + 1]) else if (own[v] in ib) lb = minOf(lb, p[3 * v + 1])
            }
            return la - lb
        }
        var lo = -LEVEL_MAX; var hi = LEVEL_MAX
        val glo = gap(lo)
        repeat(40) { val mid = 0.5 * (lo + hi); if ((gap(mid) > 0) == (glo > 0)) lo = mid else hi = mid }
        gap(0.5 * (lo + hi))
    }

    /** Moves the pelvis ([lift] x, z) until the skin's volume centroid is over the middle of what touches the floor. */
    private fun balanceOn(m: PoseMove) {
        val mesh = mo.frame.mesh!!
        repeat(6) {
            posed(m, m.stillTime(), true)
            mo.emit(pose); deformer.deform(pose, boneM)
            val p = deformer.positions
            var low = Double.MAX_VALUE
            for (i in 0 until mesh.vertexCount) low = minOf(low, p[3 * i + 1])
            var sx = 0.0; var sz = 0.0; var n = 0
            for (i in 0 until mesh.vertexCount) if (p[3 * i + 1] - low <= BALANCE_BAND) { sx += p[3 * i]; sz += p[3 * i + 2]; n++ }
            var vol = 0.0; var cx = 0.0; var cz = 0.0
            val idx = mesh.indices
            for (t in 0 until idx.size / 3) {
                val a = 3 * idx[3 * t]; val b = 3 * idx[3 * t + 1]; val c = 3 * idx[3 * t + 2]
                val d = (p[a] * (p[b + 1] * p[c + 2] - p[b + 2] * p[c + 1]) - p[a + 1] * (p[b] * p[c + 2] - p[b + 2] * p[c]) + p[a + 2] * (p[b] * p[c + 1] - p[b + 1] * p[c])) / 6
                vol += d; cx += d * (p[a] + p[b] + p[c]) / 4; cz += d * (p[a + 2] + p[b + 2] + p[c + 2]) / 4
            }
            lift[0] += sx / n - cx / vol; lift[2] += sz / n - cz / vol
        }
    }

    /** Per side: how far a planted hand is raised so its forearm rests on the floor (m). */
    private val raise = DoubleArray(2)

    /** The planted ends' targets from the built pose at the still time (with the current lift). */
    private fun capture(m: PoseMove) {
        if (m.plants == 0) return
        val f = mo.frame
        posed(m, m.stillTime(), false)
        val j = mo.joints
        for (sd in 0 until 2) {
            val o = if (sd == 0) 0 else 4
            if (m.plants and (if (sd == 0) Move3d.FOOT_L else Move3d.FOOT_R) != 0) {
                val an = Motion3d.ANKLE_L + o
                require(kit.foot[sd]) { "${m.id}: a planted foot needs its toe and sole directions" }
                ankleAt[3 * sd] = j[3 * an]; ankleAt[3 * sd + 2] = j[3 * an + 2]
                ankleAt[3 * sd + 1] = mo.rest[3 * an + 1] - (if (sd == 0) f.soleYL else f.soleYR)
                // flat: the heel-to-toe direction laid on the floor, the sole's normal straight up
                val d = kit.footDir
                kit.footRot(sd, d[6 * sd], 0.0, d[6 * sd + 2], 0.0, 1.0, 0.0, ankleRot, 9 * sd)
            }
            if (m.plants and (if (sd == 0) Move3d.HAND_L else Move3d.HAND_R) != 0) {
                val w = Motion3d.WRIST_L + o
                require(kit.hand[sd]) { "${m.id}: a planted hand needs its finger and palm directions" }
                // the wrist on the floor where the arm, kept in its built direction (seen from above), reaches with
                // the elbow at plantElbow: bodies' arms differ, so a fixed place would lock one arm and bend the other
                // palm down on the floor, or palm up (the back of the hand on it)
                val d = kit.handDir
                val ny = if (d[6 * sd + 4] > 0) 1.0 else -1.0
                val y0 = if (ny > 0) backOfHand[sd] + BACK_CLEAR else (if (sd == 0) f.handL else f.handR)[6] + HAND_CLEAR
                val sh = Motion3d.ARM_L + o
                val dx = j[3 * w] - j[3 * sh]; val dz = j[3 * w + 2] - j[3 * sh + 2]
                val hn = sqrt(dx * dx + dz * dz)
                val l1 = mo.lu[sd]; val l2 = mo.lf[sd]
                val reach = sqrt(l1 * l1 + l2 * l2 + 2 * l1 * l2 * cos(m.plantElbow * H3.DEG))
                val dy = j[3 * sh + 1] - y0 - raise[sd]
                if (hn > 1e-6 && reach > dy) {
                    val h = sqrt(reach * reach - dy * dy)
                    wristAt[3 * sd] = j[3 * sh] + h * dx / hn; wristAt[3 * sd + 2] = j[3 * sh + 2] + h * dz / hn
                } else { wristAt[3 * sd] = j[3 * w]; wristAt[3 * sd + 2] = j[3 * w + 2] }
                wristAt[3 * sd + 1] = y0 + raise[sd]
                // every time of the loop within reach (the breath or the flow moves the shoulder): pull the wrist in
                // toward the shoulder until the farthest time leaves the elbow REACH_SLACK bent
                if (hn > 1e-6) {
                    val far = sqrt(l1 * l1 + l2 * l2 + 2 * l1 * l2 * cos(REACH_SLACK * H3.DEG))
                    val sx = DoubleArray(SLACK_TIMES); val sy = DoubleArray(SLACK_TIMES); val sz = DoubleArray(SLACK_TIMES)
                    for (i in 0 until SLACK_TIMES) {
                        posed(m, m.period * i / SLACK_TIMES, false)
                        sx[i] = mo.joints[3 * sh]; sy[i] = mo.joints[3 * sh + 1]; sz[i] = mo.joints[3 * sh + 2]
                    }
                    repeat(4) {
                        var dMax = 0.0
                        for (i in 0 until SLACK_TIMES) {
                            val ex = wristAt[3 * sd] - sx[i]; val ey = wristAt[3 * sd + 1] - sy[i]; val ez = wristAt[3 * sd + 2] - sz[i]
                            dMax = maxOf(dMax, sqrt(ex * ex + ey * ey + ez * ez))
                        }
                        if (dMax > far) { wristAt[3 * sd] -= (dMax - far) * dx / hn; wristAt[3 * sd + 2] -= (dMax - far) * dz / hn }
                    }
                    posed(m, m.stillTime(), false)
                }
                // flat: the fingers laid on the floor
                kit.handRot(sd, d[6 * sd], 0.0, d[6 * sd + 2], 0.0, ny, 0.0, wristRot, 9 * sd)
            }
        }
    }

    /** The lowest deformed skin point over the loop (the move's keys and 48 times). */
    /**
     * The lowest deformed skin point over the loop (the move's keys and 48 times): of every vertex but those in [skip],
     * or ([only]) of those in [skip] alone.
     */
    private fun lowest(m: PoseMove, skip: BooleanArray?, only: Boolean = false): Double {
        var low = Double.MAX_VALUE
        val times = DoubleArray(48) { m.period * it / 48 } + m.keyTimes + m.stillTime()
        for (t in times) {
            posed(m, t, m.plants != 0)
            mo.emit(pose)
            deformer.deform(pose, boneM)
            val p = deformer.positions
            for (i in 0 until p.size / 3) if (p[3 * i + 1] < low && (skip == null || skip[i] == only)) low = p[3 * i + 1]
        }
        return low
    }

    companion object {
        /** The palm sits this much above the floor (m), as the plank's. */
        const val HAND_CLEAR = 0.0005
        /** A move resting on its skin: its lowest point this far over the floor (m). */
        const val SKIN_CLEAR = 0.0003
        /** A planted arm's least elbow bend over its loop (degrees), and how many times are looked at for it. */
        const val REACH_SLACK = 3.0
        const val SLACK_TIMES = 32
        /** [PoseMove.balance]: the skin this close to the floor (m) is what the body stands on. */
        const val BALANCE_BAND = 0.006
        /** A planted hand's arm: its lowest point this far over the floor (m). */
        const val ARM_CLEAR = 0.001
        /** The most [PoseMove.level] tips a figure (radians). */
        val LEVEL_MAX = 15 * H3.DEG
        /** A hand planted palm up: the back of the hand this far over the floor at rest (m; it deforms a little). */
        const val BACK_CLEAR = 0.0015
    }
}
