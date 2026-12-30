package app.klabs.kinetry.core.human3d

import kotlin.math.sqrt

/**
 * A pose of the 22 logical joints (poses.py): for each joint either a GLOBAL rotation (rest world -> posed
 * world, row-major 3x3) or "inherit the parent's", plus a root translation. Reused between frames.
 */
class Pose3d {
    /** 9 values per logical joint, in [KMesh.LOGICAL] order. */
    val rot = DoubleArray(9 * N)
    /** false: the joint turns with its parent (rigmath.fk_globals). */
    val named = BooleanArray(N)
    /** Added to the pelvis's rest position, metres. */
    val root = DoubleArray(3)

    init { clear() }

    fun clear() {
        for (j in 0 until N) { H3.identity(rot, 9 * j); named[j] = false }
        root.fill(0.0)
    }

    fun set(joint: Int, m: DoubleArray, o: Int = 0) {
        System.arraycopy(m, o, rot, 9 * joint, 9)
        named[joint] = true
    }

    fun copyFrom(p: Pose3d) {
        System.arraycopy(p.rot, 0, rot, 0, rot.size)
        System.arraycopy(p.named, 0, named, 0, N)
        System.arraycopy(p.root, 0, root, 0, 3)
    }

    companion object {
        const val N = 22
        fun index(name: String): Int = KMesh.LOGICAL.indexOf(name).also { require(it >= 0) { "no logical joint $name" } }
    }
}

/**
 * The body's skeleton: forward kinematics over the control bones, then the deformation bones' skinning matrices
 * including GNM's swing-twist helpers. Matches the pipeline's per-bone matrices (.kfix) to float precision.
 *
 * Twist rule (verified on every human3d-v1 fixture pose, both bodies, max 2e-6):
 * - no driver: the control bone's own global rotation;
 * - driver = its control (upper arm, thigh): G_parent * swing(L) * twist(L)^f, L = G_parent^T G the control's
 *   local rotation, the twist about the control bone's rest axis (toward its child);
 * - driver = another bone (elbow helpers driven by the hand, knee helpers by the foot): G_control * twist(L_d)^f,
 *   about the control bone's rest axis.
 * Skinning matrix of bone b: [R_b | p_c - R_b * bind_c].
 */
class Skeleton(val bones: List<KBone>, logicalMap: List<Pair<String, Int>>) {
    val boneCount = bones.size
    /** Logical joint (Pose3d order) -> bone. */
    val logicalBone = IntArray(Pose3d.N)
    /** Bone -> logical joint or -1. */
    private val boneLogical = IntArray(boneCount) { -1 }
    private val isControl = BooleanArray(boneCount)
    /** Unit rest axis toward the child control bone (only used for twist). */
    private val axis = DoubleArray(3 * boneCount)
    val bind = DoubleArray(3 * boneCount)

    // per-frame scratch (allocated once)
    private val g = DoubleArray(9 * boneCount)
    private val p = DoubleArray(3 * boneCount)
    private val s = DoubleArray(40)

    init {
        for ((i, name) in KMesh.LOGICAL.withIndex()) {
            logicalBone[i] = logicalMap.firstOrNull { it.first == name }?.second
                ?: throw KMeshFormatException("skeleton: no logical joint $name")
            boneLogical[logicalBone[i]] = i
        }
        for ((b, bone) in bones.withIndex()) {
            isControl[b] = bone.control == b
            bind[3 * b] = bone.bindX; bind[3 * b + 1] = bone.bindY; bind[3 * b + 2] = bone.bindZ
        }
        for ((b, bone) in bones.withIndex()) {
            val needsAxis = bone.twistDriver >= 0
            if (!needsAxis) continue
            val c = bone.control
            val kids = bones.indices.filter { isControl[it] && bones[it].parent == c }
            if (kids.size != 1) throw KMeshFormatException("skeleton: twist bone ${bone.name}: control has ${kids.size} child joints")
            val k = kids[0]
            val dx = bind[3 * k] - bind[3 * c]; val dy = bind[3 * k + 1] - bind[3 * c + 1]; val dz = bind[3 * k + 2] - bind[3 * c + 2]
            val n = sqrt(dx * dx + dy * dy + dz * dz)
            if (n < 1e-6) throw KMeshFormatException("skeleton: zero-length bone at ${bones[c].name}")
            axis[3 * c] = dx / n; axis[3 * c + 1] = dy / n; axis[3 * c + 2] = dz / n
        }
    }

    /** Rest position of logical joint [j] (index in [Pose3d] order) into out[o..o+2]. */
    fun restJoint(j: Int, out: DoubleArray, o: Int) {
        val b = logicalBone[j]
        out[o] = bind[3 * b]; out[o + 1] = bind[3 * b + 1]; out[o + 2] = bind[3 * b + 2]
    }

    /**
     * Fills [outM] (12 per bone: a row-major 3x4) and [outJoints] (3 per logical joint, posed positions) for
     * [pose]. Allocation-free.
     */
    fun pose(pose: Pose3d, outM: DoubleArray, outJoints: DoubleArray) {
        // pass 1: control bones, parents first
        for (b in 0 until boneCount) {
            if (!isControl[b]) continue
            val par = bones[b].parent
            val lj = boneLogical[b]
            when {
                lj >= 0 && pose.named[lj] -> H3.copy9(pose.rot, 9 * lj, g, 9 * b)
                par < 0 -> H3.identity(g, 9 * b)
                else -> H3.copy9(g, 9 * controlOf(par), g, 9 * b)
            }
            if (par < 0) {
                for (k in 0 until 3) p[3 * b + k] = bind[3 * b + k] + pose.root[k]
            } else {
                val pc = controlOf(par)
                s[0] = bind[3 * b] - bind[3 * pc]; s[1] = bind[3 * b + 1] - bind[3 * pc + 1]; s[2] = bind[3 * b + 2] - bind[3 * pc + 2]
                H3.apply(g, 9 * pc, s, 0, s, 3)
                for (k in 0 until 3) p[3 * b + k] = p[3 * pc + k] + s[3 + k]
            }
        }
        // pass 2: deformation matrices
        for (b in 0 until boneCount) {
            val bone = bones[b]
            val c = bone.control
            val d = bone.twistDriver
            val r = 12 * b
            // R into s[0..8]
            when {
                d < 0 -> H3.copy9(g, 9 * c, s, 0)
                d == c -> {
                    val par = bones[c].parent
                    val gp = if (par < 0) -1 else controlOf(par)
                    // L = Gp^T G
                    if (gp < 0) H3.copy9(g, 9 * c, s, 9) else H3.mulTA(g, 9 * gp, g, 9 * c, s, 9)
                    val ax = axis[3 * c]; val ay = axis[3 * c + 1]; val az = axis[3 * c + 2]
                    val ta = H3.twistAngle(s, 9, ax, ay, az, tw)
                    // swing * twist^f = L * twist(-ta) * twist(f ta) = L * twist((f - 1) ta)
                    H3.rodrigues(ax, ay, az, (bone.twistFraction - 1) * ta, s, 18)
                    H3.mul(s, 9, s, 18, s, 27)
                    if (gp < 0) H3.copy9(s, 27, s, 0) else H3.mul(g, 9 * gp, s, 27, s, 0)
                }
                else -> {
                    val dp = bones[d].parent
                    val gp = if (dp < 0) -1 else controlOf(dp)
                    if (gp < 0) H3.copy9(g, 9 * d, s, 9) else H3.mulTA(g, 9 * gp, g, 9 * d, s, 9)
                    val ax = axis[3 * c]; val ay = axis[3 * c + 1]; val az = axis[3 * c + 2]
                    val ta = H3.twistAngle(s, 9, ax, ay, az, tw)
                    H3.rodrigues(ax, ay, az, bone.twistFraction * ta, s, 18)
                    H3.mul(g, 9 * c, s, 18, s, 0)
                }
            }
            for (row in 0 until 3) {
                outM[r + 4 * row] = s[3 * row]; outM[r + 4 * row + 1] = s[3 * row + 1]; outM[r + 4 * row + 2] = s[3 * row + 2]
                outM[r + 4 * row + 3] = p[3 * c + row] -
                    (s[3 * row] * bind[3 * c] + s[3 * row + 1] * bind[3 * c + 1] + s[3 * row + 2] * bind[3 * c + 2])
            }
        }
        for (j in 0 until Pose3d.N) {
            val b = logicalBone[j]
            outJoints[3 * j] = p[3 * b]; outJoints[3 * j + 1] = p[3 * b + 1]; outJoints[3 * j + 2] = p[3 * b + 2]
        }
    }

    private val tw = DoubleArray(3)

    /** Global rotation of a control bone after [pose] (9 values into out). */
    fun globalOf(bone: Int, out: DoubleArray, o: Int) = H3.copy9(g, 9 * controlOf(bone), out, o)

    private fun controlOf(b: Int) = bones[b].control

    companion object {
        fun of(mesh: KMesh) = Skeleton(mesh.bones, mesh.logical)
    }
}
