package app.klabs.kinetry.core.human3d

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * CPU reference deformation of a .kmesh body (tools/human3d/runtime.py), what the GPU path must reproduce:
 * 1. LBS with the file's 4 u8 weights;
 * 2. logical joints = each logical bone's matrix applied to its bind position;
 * 3. each corrective shape: weight from its driver (hinge tent or swing RBF), delta turned by the half-way rotation
 *    of its two frame bones, added after skinning ([correctiveOffsets] gives this part alone, for upload). M1 rule:
 *    a hinge (knee, elbow) shape's parent frame is the parent segment's deformation bone nearest the joint (its
 *    largest twist share, e.g. left_leg_twist_3), so the shape turns with the skin it corrects when the thigh or
 *    upper arm is twisted (a squat's toe-out); at the bake poses that bone has no twist, so the shapes are unchanged;
 * 4. the contact step (calf/thigh, forearm/upper arm, hip crease, armpit) with the constants stored in the file;
 *    v3 files: the first pass's push is smoothed over the mesh's edges (smooth_rounds Jacobi rounds on the contact
 *    segments) and the step runs again from the smoothed result.
 * Swing shapes: v3 (kind 2) normalised RBF, weight = clamp(sum coef_i phi_i / sum phi_i, 0, 1) with
 * phi_i = exp(-(a_i^2 - min a^2) / sigma^2); v2 (kind 1) unnormalised.
 * Allocation-free after construction.
 *
 * [appRules] (the app and the M3 tests; off for the parity tests against runtime.py): the ball of each foot's sole
 * follows the toes. With the heel up on the ball (a lunge's back foot, a push-up's feet) the pack's weights let the
 * pad ahead of the toe joint follow the tilted foot, so it dipped into the floor and slid; the sole layer from 8 mm
 * behind the toe joint forward now takes the toe bone's transform, fading out over 3.5 cm behind it and 8–25 mm up
 * the foot. While the toes are in line with the foot (standing, squats) both transforms agree: nothing changes.
 */
class BodyDeformer(val mesh: KMesh, val appRules: Boolean = false) {
    private val v = mesh.vertexCount
    /** Posed positions after [deform], 3 per vertex (metres). */
    val positions = DoubleArray(3 * v)
    /** Posed logical joints after [deform], 3 per joint (Pose3d order). */
    val joints = DoubleArray(3 * Pose3d.N)
    /**
     * The LBS-only positions of the last [deform] (3 per vertex), kept while [keepLbs] is set: the muscles layer (M4)
     * takes the skin's own pose offset (final - LBS) at each anchor. Made on first use, so a skin-only view never holds
     * it (about 0.3 MB a body; code review M4).
     */
    val lbsPositions: DoubleArray by lazy { DoubleArray(3 * v) }
    var keepLbs = false
    /** Corrective weights after [deform], per [KMesh.correctives] entry. */
    val shapeWeights = DoubleArray(mesh.correctives.size)

    private val skel = Skeleton.of(mesh)
    private val segIdx: Array<IntArray> = Array(KMesh.SEGMENTS.size) { s ->
        (0 until v).filter { mesh.segments[it].toInt() == s }.toIntArray()
    }
    private val drvJoint = IntArray(mesh.correctives.size) { Pose3d.index(mesh.correctives[it].driver) }
    /** The parent frame bone each shape is turned by at runtime ([hingeParentFrame]). */
    private val frameA = IntArray(mesh.correctives.size) { hingeParentFrame(mesh, it) }
    private val c = mesh.contact
    private val soft = c.getValue("soft")
    private val margin = c.getValue("margin")
    private val hipR = c.getValue("hip_torso_radius")
    private val hipFade = c.getValue("hip_fade")
    private val hipMid0 = c.getValue("hip_mid0")
    private val hipMid1 = c.getValue("hip_mid1")
    private val s = DoubleArray(64)
    private val smoothRounds = c.getValue("smooth_rounds").toInt()
    private val smoothLambda = c.getValue("smooth_lambda")
    // contact smoothing (v3): CSR adjacency of the unique edges, the contact-segment mask, scratch
    private val adjStart: IntArray
    private val adj: IntArray
    private val inContact = BooleanArray(v) { mesh.segments[it].toInt() != 0 }
    private val pre = DoubleArray(if (smoothRounds > 0) 3 * v else 0)
    private val push = DoubleArray(if (smoothRounds > 0) 3 * v else 0)
    private val acc = DoubleArray(if (smoothRounds > 0) 3 * v else 0)
    private val angles = DoubleArray(256)

    init {
        if (smoothRounds > 0) {
            val keys = HashSet<Long>()
            val ix = mesh.indices
            for (t in 0 until ix.size / 3) for (e in 0 until 3) {
                val a = ix[3 * t + e]; val b = ix[3 * t + (e + 1) % 3]
                if (a != b) keys += minOf(a, b).toLong() shl 32 or maxOf(a, b).toLong()
            }
            val deg = IntArray(v)
            for (k in keys) { deg[(k ushr 32).toInt()]++; deg[(k and 0xffffffffL).toInt()]++ }
            adjStart = IntArray(v + 1)
            for (i in 0 until v) adjStart[i + 1] = adjStart[i] + deg[i]
            adj = IntArray(adjStart[v])
            val fill = adjStart.copyOf(v)
            for (k in keys.sorted()) {
                val a = (k ushr 32).toInt(); val b = (k and 0xffffffffL).toInt()
                adj[fill[a]++] = b; adj[fill[b]++] = a
            }
        } else {
            adjStart = IntArray(0); adj = IntArray(0)
        }
    }
    private val frameScratch = DoubleArray(24)

    private fun j(name: String) = Pose3d.index(name)
    private val jPelvis = j("pelvis"); private val jSpine1 = j("spine1"); private val jSpine3 = j("spine3"); private val jNeck = j("neck")
    private val jClavL = j("clav_l"); private val jClavR = j("clav_r"); private val jHipL = j("hip_l"); private val jHipR = j("hip_r")
    // per side (0 = l, 1 = r): arm, elbow, wrist, hip, knee, ankle
    private val sideJ = Array(2) { sd ->
        val x = if (sd == 0) "l" else "r"
        intArrayOf(j("arm_$x"), j("elbow_$x"), j("wrist_$x"), j("hip_$x"), j("knee_$x"), j("ankle_$x"))
    }
    private fun seg(name: String) = segIdx[KMesh.SEGMENTS.indexOf(name)]

    /** Full deformation for bone matrices [m] (12 per bone, as [Skeleton.pose] and .kfix give). */
    fun deform(m: DoubleArray) {
        lbs(m)
        if (keepLbs) System.arraycopy(positions, 0, lbsPositions, 0, 3 * v)
        logicalJoints(m)
        addCorrectives(m, positions)
        contact()
    }

    /** Skeleton + full deformation for a logical pose. [boneM] is scratch of 12 per bone. */
    fun deform(pose: Pose3d, boneM: DoubleArray) {
        skel.pose(pose, boneM, joints)
        deform(boneM)
    }

    /**
     * The corrective part alone: out = sum of weighted, turned deltas (3 per vertex, zero elsewhere), for a GPU path
     * that skins on the GPU and adds this buffer. Call after the logical joints are known ([deform] or the pose).
     */
    fun correctiveOffsets(m: DoubleArray, out: DoubleArray) {
        out.fill(0.0)
        logicalJoints(m)
        addCorrectives(m, out)
    }

    private val appJoints: IntArray
    private val appWeights: DoubleArray

    init {
        val jn = mesh.joints.copyOf(); val w = mesh.weights.copyOf()
        if (appRules) {
            val p = mesh.positions
            for (side in listOf("l", "r")) {
                val foot = mesh.logicalBone("ankle_$side"); val toe = mesh.logicalBone("toe_$side")
                val tz = mesh.bones[toe].bindZ
                var soleY = Double.MAX_VALUE
                for (i in 0 until v) for (k in 0 until 4) if (w[4 * i + k] > 0.5 && (jn[4 * i + k] == foot || jn[4 * i + k] == toe)) soleY = minOf(soleY, p[3 * i + 1])
                for (i in 0 until v) {
                    var fs = -1; var ts = -1; var free = -1
                    for (k in 0 until 4) {
                        if (jn[4 * i + k] == foot && w[4 * i + k] > 0) fs = k
                        if (jn[4 * i + k] == toe && w[4 * i + k] > 0) ts = k
                        if (w[4 * i + k] == 0.0 && free < 0) free = k
                    }
                    if (fs < 0 || (ts < 0 && free < 0)) continue
                    val f = H3.smooth(p[3 * i + 2], tz - 0.035, tz - 0.008) * (1 - H3.smooth(p[3 * i + 1], soleY + 0.008, soleY + 0.025))
                    if (f <= 0) continue
                    val moved = f * w[4 * i + fs]
                    if (ts < 0) { ts = free; jn[4 * i + ts] = toe; w[4 * i + ts] = 0.0 }
                    w[4 * i + fs] -= moved; w[4 * i + ts] += moved
                }
            }
        }
        appJoints = jn; appWeights = w
    }

    /** Finger curl round a handle, 0..1 (app rule; needs [prepareGrip]). */
    var grip = 0.0
    private var gripDelta: DoubleArray? = null

    /**
     * The fist on a handle (M3 props; the pack has no finger bones): each hand's vertices past the knuckle line are
     * wrapped round the handle's axis (across the fingers, on their palm side) in the rest pose, arc length kept, so
     * the fingers close round the bar; [grip] blends it in. Axes from each hand's profile at rest ([BakedMove.handL],
     * [gripAxes]).
     */
    fun prepareGrip(handL: List<Double>, handR: List<Double>) {
        if (handL.size < 8 || handR.size < 8) return
        val d = DoubleArray(3 * v)
        val p = mesh.positions
        val g = DoubleArray(13)
        for ((sd, h) in listOf(handL, handR).withIndex()) {
            val hb = mesh.logicalBone(if (sd == 0) "wrist_l" else "wrist_r")
            val wb = mesh.bones[hb]
            gripAxes(h, g)
            val ax = g[0]; val ay = g[1]; val az = g[2]; val nx = g[3]; val ny = g[4]; val nz = g[5]
            val bx = g[6]; val by = g[7]; val bz = g[8]
            val qx = wb.bindX + g[9]; val qy = wb.bindY + g[10]; val qz = wb.bindZ + g[11]
            val sk = g[12]
            val axisT = h[6] + GRIP_HANDLE_R
            fun handW(i: Int): Double { var hw = 0.0; for (k in 0 until 4) if (mesh.joints[4 * i + k] == hb) hw = mesh.weights[4 * i + k]; return hw }
            // the fingers' half width (across, just past the knuckles) and the thumb's side (where the hand reaches
            // furthest across before the knuckles)
            var half = 0.0; var far = 0.0
            for (i in 0 until v) {
                if (handW(i) < 0.5) continue
                val ex = p[3 * i] - qx; val ey = p[3 * i + 1] - qy; val ez = p[3 * i + 2] - qz
                val s0 = ex * ax + ey * ay + ez * az; val w0 = ex * bx + ey * by + ez * bz
                if (s0 > sk * 1.05 && s0 < sk * 1.45) half = maxOf(half, kotlin.math.abs(w0))
                if (s0 < sk && kotlin.math.abs(w0) > kotlin.math.abs(far)) far = w0
            }
            val side = if (far < 0) -1.0 else 1.0
            val palmT = if (h.size >= 9) h[8] else 0.7 * h[6]
            val beta = side * THUMB_TURN
            val cb = kotlin.math.cos(beta); val sb = kotlin.math.sin(beta)
            for (i in 0 until v) {
                if (handW(i) < 0.5) continue
                val ex = p[3 * i] - qx; val ey = p[3 * i + 1] - qy; val ez = p[3 * i + 2] - qz
                val s0 = ex * ax + ey * ay + ez * az; val w0 = ex * bx + ey * by + ez * bz
                // the thumb (past the fingers' edge on its side): turned toward the palm side about the hand's direction
                // through its base, so it closes over the handle instead of poking out along it; its root stays
                val out = side * w0 - half
                if (out > 0) {
                    val wgt = H3.smooth(out, 0.0, THUMB_BLEND) * H3.smooth(s0, 0.3 * sk, 0.7 * sk)
                    val t0 = ex * nx + ey * ny + ez * nz
                    val dw = w0 - side * half; val dt = t0 - palmT
                    val w1 = side * half + dw * cb - dt * sb; val t1 = palmT + dw * sb + dt * cb
                    val dW = wgt * (w1 - w0); val dT = wgt * (t1 - t0)
                    d[3 * i] = dW * bx + dT * nx; d[3 * i + 1] = dW * by + dT * ny; d[3 * i + 2] = dW * bz + dT * nz
                    continue
                }
                val sAlong = s0 - sk
                if (sAlong <= 0) continue
                val t = ex * nx + ey * ny + ez * nz
                val wAcross = ex * bx + ey * by + ez * bz
                val rho = axisT - t
                if (rho <= 0.004) continue
                val phi = minOf(sAlong / rho, GRIP_MAX)
                // new = knuckle + n axisT + rho (sin phi a - cos phi n) + w b
                val la = sk + rho * kotlin.math.sin(phi); val ln = axisT - rho * kotlin.math.cos(phi)
                d[3 * i] = qx + la * ax + ln * nx + wAcross * bx - p[3 * i]
                d[3 * i + 1] = qy + la * ay + ln * ny + wAcross * by - p[3 * i + 1]
                d[3 * i + 2] = qz + la * az + ln * nz + wAcross * bz - p[3 * i + 2]
            }
            // nothing of the closed hand inside the handle: push any vertex left in it (the thumb's root as it turns)
            // out to the steel's surface, radially from the handle's axis
            for (i in 0 until v) {
                if (handW(i) < 0.5) continue
                val ex = p[3 * i] + d[3 * i] - qx; val ey = p[3 * i + 1] + d[3 * i + 1] - qy; val ez = p[3 * i + 2] + d[3 * i + 2] - qz
                val ds = ex * ax + ey * ay + ez * az - sk; val dt = ex * nx + ey * ny + ez * nz - axisT
                val rr = kotlin.math.sqrt(ds * ds + dt * dt)
                val want = GRIP_HANDLE_R + 0.0005
                if (rr >= want) continue
                val us = if (rr > 1e-6) ds / rr else 0.0; val ut = if (rr > 1e-6) dt / rr else -1.0
                val push = want - rr
                d[3 * i] += push * (us * ax + ut * nx); d[3 * i + 1] += push * (us * ay + ut * ny); d[3 * i + 2] += push * (us * az + ut * nz)
            }
        }
        gripDelta = d
    }

    private fun lbs(m: DoubleArray) {
        val p = mesh.positions; val jn = appJoints; val w = appWeights
        val gd = if (grip > 0.0) gripDelta else null
        val g = grip
        for (i in 0 until v) {
            var x = p[3 * i]; var y = p[3 * i + 1]; var z = p[3 * i + 2]
            if (gd != null) { x += g * gd[3 * i]; y += g * gd[3 * i + 1]; z += g * gd[3 * i + 2] }
            var ox = 0.0; var oy = 0.0; var oz = 0.0
            for (k in 0 until 4) {
                val wk = w[4 * i + k]
                if (wk == 0.0) continue
                val b = 12 * jn[4 * i + k]
                ox += wk * (m[b] * x + m[b + 1] * y + m[b + 2] * z + m[b + 3])
                oy += wk * (m[b + 4] * x + m[b + 5] * y + m[b + 6] * z + m[b + 7])
                oz += wk * (m[b + 8] * x + m[b + 9] * y + m[b + 10] * z + m[b + 11])
            }
            positions[3 * i] = ox; positions[3 * i + 1] = oy; positions[3 * i + 2] = oz
        }
    }

    private fun logicalJoints(m: DoubleArray) {
        for (jj in 0 until Pose3d.N) {
            val b = skel.logicalBone[jj]
            val o = 12 * b
            val x = skel.bind[3 * b]; val y = skel.bind[3 * b + 1]; val z = skel.bind[3 * b + 2]
            joints[3 * jj] = m[o] * x + m[o + 1] * y + m[o + 2] * z + m[o + 3]
            joints[3 * jj + 1] = m[o + 4] * x + m[o + 5] * y + m[o + 6] * z + m[o + 7]
            joints[3 * jj + 2] = m[o + 8] * x + m[o + 9] * y + m[o + 10] * z + m[o + 11]
        }
    }

    private fun addCorrectives(m: DoubleArray, out: DoubleArray) {
        // an index loop: a List's iterator would be one allocation per frame, and ART has no escape analysis (M2)
        for (ci in mesh.correctives.indices) {
            val cor = mesh.correctives[ci]
            val wt = shapeWeight(cor, drvJoint[ci])
            shapeWeights[ci] = wt
            if (wt <= 0) continue
            // R_mid of the two frame bones' rotations (taken from their 3x4 rows)
            rot3(m, frameA[ci], s, 0)
            rot3(m, cor.frameB, s, 9)
            H3.slerpHalf(s, 0, s, 9, s, 18, frameScratch)
            val d = cor.deltas
            val verts = cor.verts
            for (k in verts.indices) {
                val vi = verts[k]
                val dx = d[3 * k]; val dy = d[3 * k + 1]; val dz = d[3 * k + 2]
                out[3 * vi] += wt * (s[18] * dx + s[19] * dy + s[20] * dz)
                out[3 * vi + 1] += wt * (s[21] * dx + s[22] * dy + s[23] * dz)
                out[3 * vi + 2] += wt * (s[24] * dx + s[25] * dy + s[26] * dz)
            }
        }
    }

    private fun rot3(m: DoubleArray, bone: Int, out: DoubleArray, o: Int) {
        val b = 12 * bone
        for (r in 0 until 3) { out[o + 3 * r] = m[b + 4 * r]; out[o + 3 * r + 1] = m[b + 4 * r + 1]; out[o + 3 * r + 2] = m[b + 4 * r + 2] }
    }

    /** runtime.shape_weight. */
    private fun shapeWeight(cor: KCorrective, drv: Int): Double {
        val side = if (cor.driver.endsWith("_l")) 0 else 1
        if (cor.kind == 0) {
            val sj = sideJ[side]
            val knee = cor.driver.startsWith("knee")
            val a = if (knee) sj[3] else sj[0]; val b = if (knee) sj[4] else sj[1]; val cc = if (knee) sj[5] else sj[2]
            val value = angle3(a, b, cc)
            val x = if (value <= cor.key) {
                if (cor.key > cor.lo) (value - cor.lo) / (cor.key - cor.lo) else 1.0
            } else if (cor.hold) 1.0 else 1 - (value - cor.key) / (cor.hi - cor.key)
            return x.coerceIn(0.0, 1.0)
        }
        // swing: the child segment direction in the parent frame
        val hip = cor.driver.startsWith("hip")
        frame(hip, s, 30)
        val sj = sideJ[side]
        val from = if (hip) sj[3] else sj[0]
        val to = if (hip) sj[4] else sj[1]
        var dx = joints[3 * to] - joints[3 * from]; var dy = joints[3 * to + 1] - joints[3 * from + 1]; var dz = joints[3 * to + 2] - joints[3 * from + 2]
        val n = sqrt(dx * dx + dy * dy + dz * dz)
        dx /= n; dy /= n; dz /= n
        val vx = s[30] * dx + s[31] * dy + s[32] * dz
        val vy = s[33] * dx + s[34] * dy + s[35] * dz
        val vz = s[36] * dx + s[37] * dy + s[38] * dz
        val n2 = cor.coef.size
        if (cor.kind == 1) {
            var sum = 0.0
            for (i in 0 until n2) {
                val dot = (cor.samples[3 * i] * vx + cor.samples[3 * i + 1] * vy + cor.samples[3 * i + 2] * vz).coerceIn(-1.0, 1.0)
                val a = acos(dot) / cor.sigma
                sum += exp(-a * a) * cor.coef[i]
            }
            return sum.coerceIn(0.0, 1.0)
        }
        var minA2 = Double.MAX_VALUE
        for (i in 0 until n2) {
            val dot = (cor.samples[3 * i] * vx + cor.samples[3 * i + 1] * vy + cor.samples[3 * i + 2] * vz).coerceIn(-1.0, 1.0)
            val a = acos(dot)
            angles[i] = a * a
            if (a * a < minA2) minA2 = a * a
        }
        val s2 = cor.sigma * cor.sigma
        var num = 0.0; var den = 0.0
        for (i in 0 until n2) {
            val ph = exp(-(angles[i] - minA2) / s2)
            num += ph * cor.coef[i]; den += ph
        }
        return (num / den).coerceIn(0.0, 1.0)
    }

    /** Angle (radians) between segments a->b and b->c of the posed logical joints. */
    private fun angle3(a: Int, b: Int, c: Int): Double {
        var ux = joints[3 * b] - joints[3 * a]; var uy = joints[3 * b + 1] - joints[3 * a + 1]; var uz = joints[3 * b + 2] - joints[3 * a + 2]
        var wx = joints[3 * c] - joints[3 * b]; var wy = joints[3 * c + 1] - joints[3 * b + 1]; var wz = joints[3 * c + 2] - joints[3 * b + 2]
        val nu = sqrt(ux * ux + uy * uy + uz * uz); val nw = sqrt(wx * wx + wy * wy + wz * wz)
        ux /= nu; uy /= nu; uz /= nu; wx /= nw; wy /= nw; wz /= nw
        return acos((ux * wx + uy * wy + uz * wz).coerceIn(-1.0, 1.0))
    }

    /** correctives.frame: rows x, y, z of the pelvis (hip) or chest (arm) frame, into out[o..o+8]. */
    private fun frame(hip: Boolean, out: DoubleArray, o: Int) {
        val a = if (hip) jHipL else jClavL; val b = if (hip) jHipR else jClavR
        val c0 = if (hip) jPelvis else jSpine3; val c1 = if (hip) jSpine1 else jNeck
        var xx = joints[3 * a] - joints[3 * b]; var xy = joints[3 * a + 1] - joints[3 * b + 1]; var xz = joints[3 * a + 2] - joints[3 * b + 2]
        val nx = sqrt(xx * xx + xy * xy + xz * xz)
        xx /= nx; xy /= nx; xz /= nx
        val yx = joints[3 * c1] - joints[3 * c0]; val yy = joints[3 * c1 + 1] - joints[3 * c0 + 1]; val yz = joints[3 * c1 + 2] - joints[3 * c0 + 2]
        var zx = xy * yz - xz * yy; var zy = xz * yx - xx * yz; var zz = xx * yy - xy * yx
        val nz = sqrt(zx * zx + zy * zy + zz * zz)
        zx /= nz; zy /= nz; zz /= nz
        out[o] = xx; out[o + 1] = xy; out[o + 2] = xz
        out[o + 3] = zy * xz - zz * xy; out[o + 4] = zz * xx - zx * xz; out[o + 5] = zx * xy - zy * xx
        out[o + 6] = zx; out[o + 7] = zy; out[o + 8] = zz
    }

    // ------------------------------------------------------------------------------------------------------------
    // Contact step (correctives.runtime_contact)

    private val segTorso = seg("torso")
    private val segThigh = arrayOf(seg("thigh_l"), seg("thigh_r"))
    private val segShin = arrayOf(seg("shin_l"), seg("shin_r"))
    private val segUpper = arrayOf(seg("upperarm_l"), seg("upperarm_r"))
    private val segFore = arrayOf(seg("forearm_l"), seg("forearm_r"))
    private val k = DoubleArray(12) // hinge frame: o, n, m, k

    private fun contact() {
        if (smoothRounds <= 0) { contactPass(); return }
        System.arraycopy(positions, 0, pre, 0, 3 * v)
        contactPass()
        for (i in 0 until 3 * v) push[i] = positions[i] - pre[i]
        repeat(smoothRounds) {
            for (i in 0 until v) {
                val st = adjStart[i]; val en = adjStart[i + 1]
                var ax = 0.0; var ay = 0.0; var az = 0.0
                for (q in st until en) { val nb = 3 * adj[q]; ax += push[nb]; ay += push[nb + 1]; az += push[nb + 2] }
                val dg = maxOf(en - st, 1).toDouble()
                acc[3 * i] = ax / dg; acc[3 * i + 1] = ay / dg; acc[3 * i + 2] = az / dg
            }
            for (i in 0 until v) if (inContact[i]) for (k in 0 until 3) {
                push[3 * i + k] += smoothLambda * (acc[3 * i + k] - push[3 * i + k])
            }
        }
        for (i in 0 until 3 * v) positions[i] = pre[i] + push[i]
        contactPass()
    }

    private fun contactPass() {
        val cw = mesh.contactWeight
        val fade0 = c.getValue("hinge_fade0_deg"); val fade1 = c.getValue("hinge_fade1_deg")
        val in0 = c.getValue("hinge_in0"); val in1 = c.getValue("hinge_in1")
        for (side in 0 until 2) {
            val sj = sideJ[side]
            for (stem in 0 until 3) {
                // knee (thigh, shin), elbow (upperarm, forearm), hip (torso, thigh)
                val a: Int; val b: Int; val cc: Int
                when (stem) {
                    0 -> { a = sj[3]; b = sj[4]; cc = sj[5] }
                    1 -> { a = sj[0]; b = sj[1]; cc = sj[2] }
                    else -> { a = jSpine1; b = sj[3]; cc = sj[4] }
                }
                val g = H3.smooth(Math.toDegrees(angle3(a, b, cc)), fade0, fade1)
                if (g <= 0) continue
                hingeFrame(a, b, cc)
                val parent = when (stem) { 0 -> segThigh[side]; 1 -> segUpper[side]; else -> segTorso }
                val child = when (stem) { 0 -> segShin[side]; 1 -> segFore[side]; else -> segThigh[side] }
                for (pass in 0 until 2) {
                    val idx = if (pass == 0) child else parent
                    val sign = if (pass == 0) 1.0 else -1.0
                    val torso = idx === segTorso
                    for (vi in idx) {
                        val cwv = if (torso) torsoWeight(vi, side) else 1.0
                        if (cwv <= 0) continue
                        val px = positions[3 * vi] - k[0]; val py = positions[3 * vi + 1] - k[1]; val pz = positions[3 * vi + 2] - k[2]
                        val inner = H3.smooth(px * k[6] + py * k[7] + pz * k[8], in0, in1) * cw[vi] * cwv
                        val sd = (px * k[9] + py * k[10] + pz * k[11]) * sign
                        val push = (H3.softFloor(sd, soft, margin) - sd) * inner * g * sign
                        positions[3 * vi] += push * k[9]; positions[3 * vi + 1] += push * k[10]; positions[3 * vi + 2] += push * k[11]
                    }
                }
            }
            armpit(side)
        }
    }

    /** contact_idx weight of a torso vertex at the hip crease (0 = not part of it). */
    private fun torsoWeight(vi: Int, side: Int): Double {
        var xx = joints[3 * jHipL] - joints[3 * jHipR]; var xy = joints[3 * jHipL + 1] - joints[3 * jHipR + 1]; var xz = joints[3 * jHipL + 2] - joints[3 * jHipR + 2]
        val n = sqrt(xx * xx + xy * xy + xz * xz) * (if (side == 0) 1.0 else -1.0)
        xx /= n; xy /= n; xz /= n
        val px = positions[3 * vi] - joints[3 * jPelvis]; val py = positions[3 * vi + 1] - joints[3 * jPelvis + 1]; val pz = positions[3 * vi + 2] - joints[3 * jPelvis + 2]
        val dx = positions[3 * vi] - k[0]; val dy = positions[3 * vi + 1] - k[1]; val dz = positions[3 * vi + 2] - k[2]
        return H3.smooth(px * xx + py * xy + pz * xz, hipMid0, hipMid1) *
            (1 - H3.smooth(sqrt(dx * dx + dy * dy + dz * dz), hipR - hipFade, hipR))
    }

    /** correctives.hinge_frame into k: o (0..2), n (3..5), m (6..8), k (9..11). */
    private fun hingeFrame(a: Int, b: Int, cc: Int) {
        val ox = joints[3 * b]; val oy = joints[3 * b + 1]; val oz = joints[3 * b + 2]
        var px = ox - joints[3 * a]; var py = oy - joints[3 * a + 1]; var pz = oz - joints[3 * a + 2]
        var cx = joints[3 * cc] - ox; var cy = joints[3 * cc + 1] - oy; var cz = joints[3 * cc + 2] - oz
        var l = sqrt(px * px + py * py + pz * pz); px /= l; py /= l; pz /= l
        l = sqrt(cx * cx + cy * cy + cz * cz); cx /= l; cy /= l; cz /= l
        var nx = py * cz - pz * cy; var ny = pz * cx - px * cz; var nz = px * cy - py * cx
        l = sqrt(nx * nx + ny * ny + nz * nz); nx /= l; ny /= l; nz /= l
        var mx = cx - px; var my = cy - py; var mz = cz - pz
        l = sqrt(mx * mx + my * my + mz * mz); mx /= l; my /= l; mz /= l
        k[0] = ox; k[1] = oy; k[2] = oz
        k[3] = nx; k[4] = ny; k[5] = nz
        k[6] = mx; k[7] = my; k[8] = mz
        k[9] = my * nz - mz * ny; k[10] = mz * nx - mx * nz; k[11] = mx * ny - my * nx
    }

    private fun armpit(side: Int) {
        val sj = sideJ[side]
        val sh = sj[0]; val el = sj[1]
        var ax = joints[3 * el] - joints[3 * sh]; var ay = joints[3 * el + 1] - joints[3 * sh + 1]; var az = joints[3 * el + 2] - joints[3 * sh + 2]
        val len = sqrt(ax * ax + ay * ay + az * az)
        ax /= len; ay /= len; az /= len
        frame(false, s, 40)
        // down = -F[1]
        val lift = Math.toDegrees(acos((-(ax * s[43] + ay * s[44] + az * s[45])).coerceIn(-1.0, 1.0)))
        val g = 1 - H3.smooth(lift, c.getValue("armpit_fade0_deg"), c.getValue("armpit_fade1_deg"))
        if (g <= 0) return
        val sg = if (side == 0) 1.0 else -1.0
        val ox = sg * s[40]; val oy = sg * s[41]; val oz = sg * s[42]
        val d = ox * ax + oy * ay + oz * az
        var ux = ox - ax * d; var uy = oy - ay * d; var uz = oz - az * d
        val un = sqrt(ux * ux + uy * uy + uz * uz)
        ux /= un; uy /= un; uz /= un
        val wx = ay * uz - az * uy; val wy = az * ux - ax * uz; val wz = ax * uy - ay * ux
        val r = c.getValue(if (side == 0) "arm_radius_l" else "arm_radius_r")
        val plane = c.getValue("arm_plane")
        val p0x = joints[3 * sh] - ux * plane * r; val p0y = joints[3 * sh + 1] - uy * plane * r; val p0z = joints[3 * sh + 2] - uz * plane * r
        val a0 = c.getValue("armpit_along0") * len; val a1 = c.getValue("armpit_along1") * len
        val a2 = c.getValue("armpit_along2") * len; val a3 = c.getValue("armpit_along3") * len
        val c0 = c.getValue("armpit_across0") * r; val c1 = c.getValue("armpit_across1") * r
        val cw = mesh.contactWeight
        for (pass in 0 until 2) {
            val idx = if (pass == 0) segUpper[side] else segTorso
            val sign = if (pass == 0) 1.0 else -1.0
            for (vi in idx) {
                val x = positions[3 * vi]; val y = positions[3 * vi + 1]; val z = positions[3 * vi + 2]
                val px = x - p0x; val py = y - p0y; val pz = z - p0z
                val t = (x - joints[3 * sh]) * ax + (y - joints[3 * sh + 1]) * ay + (z - joints[3 * sh + 2]) * az
                val along = H3.smooth(t, a0, a1) * (1 - H3.smooth(t, a2, a3))
                val across = if (sign < 0) 1 - H3.smooth(abs(px * wx + py * wy + pz * wz), c0, c1) else 1.0
                val sd = (px * ux + py * uy + pz * uz) * sign
                val push = (H3.softFloor(sd, soft, margin) - sd) * along * across * g * cw[vi] * sign
                positions[3 * vi] += push * ux; positions[3 * vi + 1] += push * uy; positions[3 * vi + 2] += push * uz
            }
        }
    }

    companion object {
        /** The knuckle line, as a fraction of the hand's length from the wrist joint. */
        const val GRIP_KNUCKLE = 0.52
        /** A dumbbell handle's radius (m, the mesh's own); its axis lies this far out from the palm's surface. */
        const val GRIP_HANDLE_R = Dumbbell.HANDLE_RADIUS
        /** Where along the hand (share of its length from the wrist) its profile's palm values are measured. */
        const val PALM_AT = 0.45
        /** The fingers wrap at most this far round the handle (radians). */
        const val GRIP_MAX = 3.6
        /** The thumb turns this far toward the palm side in a full grip (radians), blended in over its first 15 mm. */
        const val THUMB_TURN = 1.5
        const val THUMB_BLEND = 0.015

        /**
         * The runtime parent frame of shape [i]: for a hinge shape, the deformation bone with the same control as the
         * file's frame A and the largest twist fraction; for a swing shape, frame A itself (runtime.py does the same).
         */
        /**
         * A hand's grip axes from its profile ([BakedMove.handL]) into [out] (13): the fingers' real direction (3; the
         * centreline's, not the whole hand's long axis), the palm normal (3), across = direction x normal (3, the
         * handle's axis), the centreline's base point from the wrist joint (3) and the knuckle line's distance along
         * the direction from it (1). An old 8-value profile has no centreline: the long axis through the wrist.
         */
        fun gripAxes(h: List<Double>, out: DoubleArray) {
            val cx = h[1] * h[5] - h[2] * h[4]; val cy = h[2] * h[3] - h[0] * h[5]; val cz = h[0] * h[4] - h[1] * h[3]
            val slope = if (h.size >= 11) h[10] else 0.0; val off = if (h.size >= 11) h[9] else 0.0
            val k = kotlin.math.sqrt(1 + slope * slope)
            out[0] = (h[0] + slope * cx) / k; out[1] = (h[1] + slope * cy) / k; out[2] = (h[2] + slope * cz) / k
            out[3] = h[3]; out[4] = h[4]; out[5] = h[5]
            out[6] = out[1] * h[5] - out[2] * h[4]; out[7] = out[2] * h[3] - out[0] * h[5]; out[8] = out[0] * h[4] - out[1] * h[3]
            // the centreline: wrist + s a + (off + slope (s - PALM_AT len)) c = base + (s k) direction
            val base = off - slope * PALM_AT * h[7]
            out[9] = base * cx; out[10] = base * cy; out[11] = base * cz
            out[12] = GRIP_KNUCKLE * h[7] * k
        }

        fun hingeParentFrame(mesh: KMesh, i: Int): Int {
            val c = mesh.correctives[i]
            if (c.kind != 0) return c.frameA
            val ctl = mesh.bones[c.frameA].control
            var best = c.frameA
            for ((b, bone) in mesh.bones.withIndex()) {
                if (bone.control == ctl && bone.twistFraction > mesh.bones[best].twistFraction) best = b
            }
            return best
        }
    }
}
