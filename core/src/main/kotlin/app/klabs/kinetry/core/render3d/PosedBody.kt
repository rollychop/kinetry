package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.BodyDeformer
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.MuscleDeformer
import app.klabs.kinetry.core.human3d.Pose3d
import app.klabs.kinetry.core.human3d.Prop
import kotlin.math.sqrt

/**
 * One body on the CPU, per frame (the M1 carry: skinning on the CPU, so the picture is exactly [BodyDeformer], the
 * reference `runtime.py` reproduces to 0.0001 mm): move + time → pose ([BakedMove], packs P2: the generator runs in
 * tools/motion, never in the app) → [BodyDeformer] (LBS, correctives, contact) → float vertices for upload, 6 per
 * vertex (position, normal).
 *
 * Normals: the pack's normals carry the full-resolution detail, so each frame's normal is the posed geometric normal
 * (area-weighted, welded across UV seams so no seam shows) plus the pack's rest detail (pack normal minus the rest
 * geometric normal) turned by the vertex's skinning rotation. Correctives and the contact step change the geometry,
 * so their shading follows. Allocation-free after construction.
 *
 * [parts] (human3d-v2: eyes, hair cards) are rigid: every vertex is weighted 1 to one bone of the same skeleton (the
 * head), so they are drawn from static buffers with that bone's skinning matrix ([partMatrix]); nothing of them is
 * uploaded per frame. They count in the framing ([clipBounds]): the ponytail swings with the head.
 */
open class PosedBody(val mesh: KMesh, val sex: String, val parts: List<KMesh> = emptyList()) {
    val deformer = BodyDeformer(mesh, appRules = true)
    private val pose = Pose3d()
    /** A dumbbell held in both hands ([Prop.GOBLET]) after [update]: its axes in the world (x, y, z; 3 each) and its middle. */
    val bell = DoubleArray(12)
    /** How far a held prop reaches from its middle (its mesh's, [KProp.reach]), for the framing. */
    var propReach = DEFAULT_PROP_REACH
    private val boneM = DoubleArray(12 * mesh.bones.size)
    private val v = mesh.vertexCount
    /** Interleaved position + normal, 6 floats per vertex, after [update]. */
    val vertices = FloatArray(6 * v)
    /** Rest-pose welded vertex for each vertex (same rest position). */
    private val weld = IntArray(v)
    private val acc = FloatArray(3 * v)
    /** Pack normal minus the rest geometric normal, bind space. */
    private val detail = FloatArray(3 * v)
    /** True when the mesh's triangles are counter-clockwise seen from outside (positive signed volume). */
    val ccw: Boolean
    /** The bone each part rides on. */
    val partBone = IntArray(parts.size)

    init {
        for ((n, part) in parts.withIndex()) {
            if (part.bones.size != mesh.bones.size || part.bones.indices.any { part.bones[it].name != mesh.bones[it].name })
                throw RenderException("part $n: not the body's skeleton")
            val b = part.joints[0]
            for (i in 0 until part.vertexCount) {
                if (part.joints[4 * i] != b || kotlin.math.abs(part.weights[4 * i] - 1.0) > 1e-3) throw RenderException("part $n: not rigid on one bone")
            }
            partBone[n] = b
        }
        val key = HashMap<Long, Int>(v * 2)
        val p = mesh.positions
        for (i in 0 until v) {
            // positions are decoded from int16 grid values: equal rest positions are bit-equal doubles
            val k = (java.lang.Double.doubleToLongBits(p[3 * i]) * 31 + java.lang.Double.doubleToLongBits(p[3 * i + 1])) * 31 +
                java.lang.Double.doubleToLongBits(p[3 * i + 2])
            val prev = key[k]
            weld[i] = if (prev != null && p[3 * prev] == p[3 * i] && p[3 * prev + 1] == p[3 * i + 1] && p[3 * prev + 2] == p[3 * i + 2]) prev else { key[k] = i; i }
        }
        ccw = signedVolume(mesh) > 0
        geometricNormals(p)
        val n = mesh.normals
        for (i in 0 until v) {
            for (k in 0 until 3) detail[3 * i + k] = n[3 * i + k] - vertices[6 * i + 3 + k]
        }
    }

    /** Poses the body for [clip] at [time] seconds and fills [vertices] (and the props' matrices, [propM]). */
    fun update(clip: Move3d, time: Double) {
        pose(clip, time, pose, bell)
        deformer.grip = clip.grip
        update(pose)
        props(clip.prop)
    }

    /**
     * The pose of [move] at [time] into [out], and a held bell into [bell]. The app plays baked moves only (packs P2);
     * the generator's own body (tools/motion) plays the solvers' moves here too. The first move with hand profiles
     * prepares the grips ([prepareHands]).
     */
    protected open fun pose(move: Move3d, time: Double, out: Pose3d, bell: DoubleArray) {
        val m = move as? BakedMove ?: throw RenderException("not a baked move: ${move.id}")
        if (!handsReady && m.handL.size >= 8) prepareHands(m.handL, m.handR)
        m.evaluate(time, out, bell)
    }

    /** Model matrices (column-major mat4 each) of the props after [update]: [propCount] of them. */
    val propM = FloatArray(32)
    var propCount = 0
        private set
    /** Per hand: the grip frame in bind space (3x3 rows: handle axis, palm normal, -finger axis) and its centre. */
    private val gripRot = DoubleArray(18)
    private val gripAt = DoubleArray(6)
    private val handBone = IntArray(2)
    private val pq = DoubleArray(24)
    private val ga = DoubleArray(13)

    /** The grips are ready (the hand profiles came with the first move that has them, or from the generator). */
    protected var handsReady = false
        private set

    /** Each hand's grip frame from its profile at rest (the body's; [BakedMove.handL]) and the closed-fist shape. */
    protected fun prepareHands(handL: List<Double>, handR: List<Double>) {
        handsReady = true
        deformer.prepareGrip(handL, handR)
        for (sd in 0 until 2) {
            val h = if (sd == 0) handL else handR
            handBone[sd] = mesh.logicalBone(if (sd == 0) "wrist_l" else "wrist_r")
            if (h.size < 8) continue
            val b = mesh.bones[handBone[sd]]
            BodyDeformer.gripAxes(h, ga)
            val ax = ga[0]; val ay = ga[1]; val az = ga[2]; val nx = ga[3]; val ny = ga[4]; val nz = ga[5]
            val cx = ga[6]; val cy = ga[7]; val cz = ga[8]
            // columns: handle axis (across the fingers), palm normal, minus the fingers' direction (right-handed)
            val r = gripRot; val o = 9 * sd
            r[o] = cx; r[o + 1] = nx; r[o + 2] = -ax
            r[o + 3] = cy; r[o + 4] = ny; r[o + 5] = -ay
            r[o + 6] = cz; r[o + 7] = nz; r[o + 8] = -az
            // the handle's middle: on the fingers' centreline at the knuckles, its axis where the deformer wraps them
            val sk = ga[12]; val t = h[6] + BodyDeformer.GRIP_HANDLE_R
            gripAt[3 * sd] = b.bindX + ga[9] + sk * ax + t * nx; gripAt[3 * sd + 1] = b.bindY + ga[10] + sk * ay + t * ny; gripAt[3 * sd + 2] = b.bindZ + ga[11] + sk * az + t * nz
        }
    }

    /** The props' model matrices for this pose: a dumbbell in each closed hand, or one held upright in both ([bell]). */
    private fun props(prop: Prop) {
        val m = boneM
        when (prop) {
            Prop.NONE -> propCount = 0
            Prop.DUMBBELLS -> {
                propCount = 2
                for (sd in 0 until 2) {
                    val b = 12 * handBone[sd]
                    for (r in 0 until 3) {
                        for (c in 0 until 3) pq[3 * r + c] = m[b + 4 * r] * gripRot[9 * sd + c] + m[b + 4 * r + 1] * gripRot[9 * sd + 3 + c] + m[b + 4 * r + 2] * gripRot[9 * sd + 6 + c]
                        pq[9 + r] = m[b + 4 * r] * gripAt[3 * sd] + m[b + 4 * r + 1] * gripAt[3 * sd + 1] + m[b + 4 * r + 2] * gripAt[3 * sd + 2] + m[b + 4 * r + 3]
                    }
                    writeMat(pq, 16 * sd)
                }
            }
            Prop.GOBLET -> {
                propCount = 1
                // one bell in both hands: the move placed it and the palms on it ([bell])
                val b = bell
                for (r in 0 until 3) {
                    pq[3 * r] = b[r]; pq[3 * r + 1] = b[3 + r]; pq[3 * r + 2] = b[6 + r]
                    pq[9 + r] = b[9 + r]
                }
                writeMat(pq, 0)
            }
        }
    }

    /** pm (3x3 rows + translation) into [propM] at [o], column-major mat4. */
    private fun writeMat(pm: DoubleArray, o: Int) {
        for (c in 0 until 3) {
            propM[o + 4 * c] = pm[c].toFloat(); propM[o + 4 * c + 1] = pm[3 + c].toFloat(); propM[o + 4 * c + 2] = pm[6 + c].toFloat(); propM[o + 4 * c + 3] = 0f
        }
        propM[o + 12] = pm[9].toFloat(); propM[o + 13] = pm[10].toFloat(); propM[o + 14] = pm[11].toFloat(); propM[o + 15] = 1f
    }

    /** Poses the body for a logical [p] and fills [vertices] (and [muscleVertices] while [musclesOn]). */
    fun update(p: Pose3d) {
        val md = muscleDeformer
        deformer.keepLbs = md != null && musclesOn
        deformer.deform(p, boneM)
        geometricNormals(deformer.positions)
        addDetail()
        if (md != null && musclesOn) {
            md.deform(boneM, deformer.lbsPositions, deformer.positions)
            val mp = md.positions; val mn = md.normals; val out = muscleVertices
            for (i in 0 until md.muscles.vertexCount) {
                val o = 6 * i
                out[o] = mp[3 * i].toFloat(); out[o + 1] = mp[3 * i + 1].toFloat(); out[o + 2] = mp[3 * i + 2].toFloat()
                out[o + 3] = mn[3 * i]; out[o + 4] = mn[3 * i + 1]; out[o + 5] = mn[3 * i + 2]
            }
        }
    }

    /** The muscles layer bound to this body's LOD (M4), or null. */
    var muscleDeformer: MuscleDeformer? = null
        private set
    /** Interleaved posed position + normal of the muscles, 6 floats per vertex, after [update] with [musclesOn]. */
    var muscleVertices = FloatArray(0)
        private set
    /** Pose the muscles too (Muscles mode); off, they cost nothing. */
    var musclesOn = false

    /** Binds [m] (bound to this LOD's skin: [KMuscles.checkSkin]) or removes the layer (null). */
    fun attachMuscles(m: KMuscles?) {
        muscleDeformer = m?.let { MuscleDeformer(it, mesh) }
        muscleVertices = FloatArray(6 * (m?.vertexCount ?: 0))
    }

    /**
     * Ray test against the posed muscles (after [update] with [musclesOn]): the nearest triangle's group index and
     * side into [out] (group, side, distance); false on a miss. Bones and fill count as hits (they hide what is
     * behind them) but report their own group.
     */
    fun raycastMuscles(o: FloatArray, d: FloatArray, out: FloatArray): Boolean {
        val md = muscleDeformer ?: return false
        val idx = md.muscles.indices; val p = muscleVertices
        // ranked as drawn: each triangle's hit counts its source layer's push (Shaders.MUSCLE_LAYER_PUSH) further away
        val ms = md.muscles
        var best = Float.MAX_VALUE; var bestRank = Float.MAX_VALUE; var bt = -1
        for (t in 0 until idx.size / 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + 1]; val c = 6 * idx[3 * t + 2]
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val hx = d[1] * e2z - d[2] * e2y; val hy = d[2] * e2x - d[0] * e2z; val hz = d[0] * e2y - d[1] * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (det > -1e-12f && det < 1e-12f) continue
            val inv = 1f / det
            val sx = o[0] - p[a]; val sy = o[1] - p[a + 1]; val sz = o[2] - p[a + 2]
            val u = inv * (sx * hx + sy * hy + sz * hz)
            if (u < 0f || u > 1f) continue
            val qx = sy * e1z - sz * e1y; val qy = sz * e1x - sx * e1z; val qz = sx * e1y - sy * e1x
            val v = inv * (d[0] * qx + d[1] * qy + d[2] * qz)
            if (v < 0f || u + v > 1f) continue
            val dist = inv * (e2x * qx + e2y * qy + e2z * qz)
            if (dist <= 1e-4f) continue
            val lay = (1f - u - v) * ms.layer(idx[3 * t]) + u * ms.layer(idx[3 * t + 1]) + v * ms.layer(idx[3 * t + 2])
            val rank = dist + lay * Shaders.MUSCLE_LAYER_PUSH
            if (rank < bestRank) { bestRank = rank; best = dist; bt = t }
        }
        if (bt < 0) return false
        val vi = idx[3 * bt]
        out[0] = (md.muscles.group[vi].toInt() and 0xff).toFloat(); out[1] = md.muscles.side(vi).toFloat(); out[2] = best
        return true
    }

    /**
     * Part [n]'s model matrix after [update] (its bone's skinning matrix, bind space to posed), column-major mat4
     * into [out] at [o].
     */
    fun partMatrix(n: Int, out: FloatArray, o: Int) = boneMatrix(partBone[n], out, o)

    /** Bone [bone]'s skinning matrix after [update], column-major mat4 into [out] at [o]. */
    fun boneMatrix(bone: Int, out: FloatArray, o: Int) {
        val b = 12 * bone
        for (c in 0 until 4) {
            out[o + 4 * c] = boneM[b + c].toFloat()
            out[o + 4 * c + 1] = boneM[b + 4 + c].toFloat()
            out[o + 4 * c + 2] = boneM[b + 8 + c].toFloat()
            out[o + 4 * c + 3] = if (c == 3) 1f else 0f
        }
    }

    /** The pose's logical joints (after [update]), 3 per joint, metres. */
    val joints: DoubleArray get() = deformer.joints

    private fun geometricNormals(p: DoubleArray) {
        acc.fill(0f)
        val idx = mesh.indices
        val sign = if (ccw) 1f else -1f
        for (t in 0 until idx.size / 3) {
            val a = idx[3 * t]; val b = idx[3 * t + 1]; val c = idx[3 * t + 2]
            val ax = p[3 * a]; val ay = p[3 * a + 1]; val az = p[3 * a + 2]
            val ux = p[3 * b] - ax; val uy = p[3 * b + 1] - ay; val uz = p[3 * b + 2] - az
            val wx = p[3 * c] - ax; val wy = p[3 * c + 1] - ay; val wz = p[3 * c + 2] - az
            // cross product length = 2 x area: area-weighted
            val nx = (uy * wz - uz * wy).toFloat() * sign
            val ny = (uz * wx - ux * wz).toFloat() * sign
            val nz = (ux * wy - uy * wx).toFloat() * sign
            val wa = 3 * weld[a]; val wb = 3 * weld[b]; val wc = 3 * weld[c]
            acc[wa] += nx; acc[wa + 1] += ny; acc[wa + 2] += nz
            acc[wb] += nx; acc[wb + 1] += ny; acc[wb + 2] += nz
            acc[wc] += nx; acc[wc + 1] += ny; acc[wc + 2] += nz
        }
        for (i in 0 until v) {
            val w = 3 * weld[i]
            val x = acc[w]; val y = acc[w + 1]; val z = acc[w + 2]
            val l = sqrt(x * x + y * y + z * z)
            val inv = if (l > 0f) 1f / l else 0f
            val o = 6 * i
            vertices[o] = p[3 * i].toFloat(); vertices[o + 1] = p[3 * i + 1].toFloat(); vertices[o + 2] = p[3 * i + 2].toFloat()
            vertices[o + 3] = x * inv; vertices[o + 4] = y * inv; vertices[o + 5] = z * inv
        }
    }

    private fun addDetail() {
        val jn = mesh.joints; val w = mesh.weights; val m = boneM
        for (i in 0 until v) {
            val dx = detail[3 * i]; val dy = detail[3 * i + 1]; val dz = detail[3 * i + 2]
            var rx = 0.0; var ry = 0.0; var rz = 0.0
            for (k in 0 until 4) {
                val wk = w[4 * i + k]
                if (wk == 0.0) continue
                val b = 12 * jn[4 * i + k]
                rx += wk * (m[b] * dx + m[b + 1] * dy + m[b + 2] * dz)
                ry += wk * (m[b + 4] * dx + m[b + 5] * dy + m[b + 6] * dz)
                rz += wk * (m[b + 8] * dx + m[b + 9] * dy + m[b + 10] * dz)
            }
            val o = 6 * i
            val nx = vertices[o + 3] + rx.toFloat(); val ny = vertices[o + 4] + ry.toFloat(); val nz = vertices[o + 5] + rz.toFloat()
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            val inv = if (l > 1e-6f) 1f / l else 0f
            vertices[o + 3] = nx * inv; vertices[o + 4] = ny * inv; vertices[o + 5] = nz * inv
        }
    }

    /**
     * Auto-framing (R8) over [samples] evenly spaced times of [clip], into [out] (7 values): the bounding sphere of
     * every vertex (centre x, y, z at the AABB's centre, radius), then the upright cylinder around the same vertical
     * axis (lowest y, highest y, radius in x-z). Allocates nothing; poses the body as a side effect.
     */
    fun clipBounds(clip: Move3d, samples: Int, out: FloatArray) {
        var x0 = Double.MAX_VALUE; var y0 = Double.MAX_VALUE; var z0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE; var y1 = -Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
        for (s in 0 until samples) {
            pose(clip, clip.period * s / samples, pose, bell)
            deformer.grip = clip.grip
            deformer.deform(pose, boneM)
            val p = deformer.positions
            for (i in 0 until v) {
                val x = p[3 * i]; val y = p[3 * i + 1]; val z = p[3 * i + 2]
                if (x < x0) x0 = x; if (x > x1) x1 = x
                if (y < y0) y0 = y; if (y > y1) y1 = y
                if (z < z0) z0 = z; if (z > z1) z1 = z
            }
            // a prop's reach round its middle
            props(clip.prop)
            for (n in 0 until propCount) {
                val r = propReach
                val px = propM[16 * n + 12].toDouble(); val py = propM[16 * n + 13].toDouble(); val pz = propM[16 * n + 14].toDouble()
                if (px - r < x0) x0 = px - r; if (px + r > x1) x1 = px + r
                if (py - r < y0) y0 = py - r; if (py + r > y1) y1 = py + r
                if (pz - r < z0) z0 = pz - r; if (pz + r > z1) z1 = pz + r
            }
            for (n in parts.indices) {
                val q = parts[n].positions; val b = 12 * partBone[n]; val m = boneM
                for (i in 0 until parts[n].vertexCount) {
                    val rx = q[3 * i]; val ry = q[3 * i + 1]; val rz = q[3 * i + 2]
                    val x = m[b] * rx + m[b + 1] * ry + m[b + 2] * rz + m[b + 3]
                    val y = m[b + 4] * rx + m[b + 5] * ry + m[b + 6] * rz + m[b + 7]
                    val z = m[b + 8] * rx + m[b + 9] * ry + m[b + 10] * rz + m[b + 11]
                    if (x < x0) x0 = x; if (x > x1) x1 = x
                    if (y < y0) y0 = y; if (y > y1) y1 = y
                    if (z < z0) z0 = z; if (z > z1) z1 = z
                }
            }
        }
        val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2; val cz = (z0 + z1) / 2
        var r2 = 0.0
        var rxz2 = 0.0
        for (s in 0 until samples) {
            pose(clip, clip.period * s / samples, pose, bell)
            deformer.deform(pose, boneM)
            val p = deformer.positions
            for (i in 0 until v) {
                val dx = p[3 * i] - cx; val dy = p[3 * i + 1] - cy; val dz = p[3 * i + 2] - cz
                val d = dx * dx + dy * dy + dz * dz
                if (d > r2) r2 = d
                val h = dx * dx + dz * dz
                if (h > rxz2) rxz2 = h
            }
            props(clip.prop)
            for (n in 0 until propCount) {
                val dx = propM[16 * n + 12] - cx; val dy = propM[16 * n + 13] - cy; val dz = propM[16 * n + 14] - cz
                val d = sqrt(dx * dx + dy * dy + dz * dz) + propReach
                if (d * d > r2) r2 = d * d
                val h = sqrt(dx * dx + dz * dz) + propReach
                if (h * h > rxz2) rxz2 = h * h
            }
            for (n in parts.indices) {
                val q = parts[n].positions; val b = 12 * partBone[n]; val m = boneM
                for (i in 0 until parts[n].vertexCount) {
                    val rx = q[3 * i]; val ry = q[3 * i + 1]; val rz = q[3 * i + 2]
                    val dx = m[b] * rx + m[b + 1] * ry + m[b + 2] * rz + m[b + 3] - cx
                    val dy = m[b + 4] * rx + m[b + 5] * ry + m[b + 6] * rz + m[b + 7] - cy
                    val dz = m[b + 8] * rx + m[b + 9] * ry + m[b + 10] * rz + m[b + 11] - cz
                    val d = dx * dx + dy * dy + dz * dz
                    if (d > r2) r2 = d
                    val h = dx * dx + dz * dz
                    if (h > rxz2) rxz2 = h
                }
            }
        }
        out[0] = cx.toFloat(); out[1] = cy.toFloat(); out[2] = cz.toFloat(); out[3] = sqrt(r2).toFloat()
        out[4] = y0.toFloat(); out[5] = y1.toFloat(); out[6] = sqrt(rxz2).toFloat()
    }

    /**
     * The first triangle the ray ([o], unit [d]) hits on the posed body (after [update]), either side: triangle index,
     * barycentric u, v and the distance into [out]; false when it misses. Möller–Trumbore over every triangle (a tap,
     * not per frame); allocation-free.
     */
    fun raycast(o: FloatArray, d: FloatArray, out: FloatArray): Boolean {
        val idx = mesh.indices; val p = vertices
        var best = Float.MAX_VALUE; var bt = -1; var bu = 0f; var bv = 0f
        for (t in 0 until idx.size / 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + 1]; val c = 6 * idx[3 * t + 2]
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val hx = d[1] * e2z - d[2] * e2y; val hy = d[2] * e2x - d[0] * e2z; val hz = d[0] * e2y - d[1] * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (det > -1e-12f && det < 1e-12f) continue
            val inv = 1f / det
            val sx = o[0] - p[a]; val sy = o[1] - p[a + 1]; val sz = o[2] - p[a + 2]
            val u = inv * (sx * hx + sy * hy + sz * hz)
            if (u < 0f || u > 1f) continue
            val qx = sy * e1z - sz * e1y; val qy = sz * e1x - sx * e1z; val qz = sx * e1y - sy * e1x
            val v = inv * (d[0] * qx + d[1] * qy + d[2] * qz)
            if (v < 0f || u + v > 1f) continue
            val dist = inv * (e2x * qx + e2y * qy + e2z * qz)
            if (dist > 1e-4f && dist < best) { best = dist; bt = t; bu = u; bv = v }
        }
        if (bt < 0) return false
        out[0] = bt.toFloat(); out[1] = bu; out[2] = bv; out[3] = best
        return true
    }

    private val pm = FloatArray(16)
    private val tri3 = FloatArray(9)
    private val po = FloatArray(3)
    private val pd = FloatArray(3)

    /**
     * Ray test against rigid part [n] (eyes, hair cards) as posed now: the ray goes into the part's bind space through
     * its bone's inverse (rigid, so the transpose), then Möller–Trumbore over its triangles, both sides. Returns the
     * distance along the ray (world units, the matrix has no scale), or -1 on a miss. Triangles count a little past
     * their edges ([EDGE]): hair cards are thin strips, and a fingertip is wider than a strand. [sag] (4: axis + angle,
     * [HairSag.axisAngle]) and [centre] (the head's centre in bind space): the hair as the vertex shader draws it,
     * bent by gravity ([HairSag.bend]), so a tap meets the ponytail where it shows. Allocation-free.
     */
    fun raycastPart(n: Int, o: FloatArray, d: FloatArray, sag: FloatArray? = null, centre: FloatArray? = null): Float {
        partMatrix(n, pm, 0)
        val tx = o[0] - pm[12]; val ty = o[1] - pm[13]; val tz = o[2] - pm[14]
        for (r in 0 until 3) {
            po[r] = pm[4 * r] * tx + pm[4 * r + 1] * ty + pm[4 * r + 2] * tz
            pd[r] = pm[4 * r] * d[0] + pm[4 * r + 1] * d[1] + pm[4 * r + 2] * d[2]
        }
        val m = parts[n]; val idx = m.indices; val p = m.positions
        val bend = sag != null && centre != null && sag[3] != 0f
        var best = Float.MAX_VALUE
        for (t in 0 until idx.size / 3) {
            val a = 3 * idx[3 * t]; val b = 3 * idx[3 * t + 1]; val c = 3 * idx[3 * t + 2]
            if (bend) {
                HairSag.bend(p[a].toFloat(), p[a + 1].toFloat(), p[a + 2].toFloat(), centre!!, sag!!, tri3, 0)
                HairSag.bend(p[b].toFloat(), p[b + 1].toFloat(), p[b + 2].toFloat(), centre, sag, tri3, 3)
                HairSag.bend(p[c].toFloat(), p[c + 1].toFloat(), p[c + 2].toFloat(), centre, sag, tri3, 6)
            } else {
                for (k in 0 until 3) { tri3[k] = p[a + k].toFloat(); tri3[3 + k] = p[b + k].toFloat(); tri3[6 + k] = p[c + k].toFloat() }
            }
            val ax = tri3[0]; val ay = tri3[1]; val az = tri3[2]
            val e1x = tri3[3] - ax; val e1y = tri3[4] - ay; val e1z = tri3[5] - az
            val e2x = tri3[6] - ax; val e2y = tri3[7] - ay; val e2z = tri3[8] - az
            val hx = pd[1] * e2z - pd[2] * e2y; val hy = pd[2] * e2x - pd[0] * e2z; val hz = pd[0] * e2y - pd[1] * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (det > -1e-12f && det < 1e-12f) continue
            val inv = 1f / det
            val sx = po[0] - ax; val sy = po[1] - ay; val sz = po[2] - az
            val u = inv * (sx * hx + sy * hy + sz * hz)
            if (u < -EDGE || u > 1f + EDGE) continue
            val qx = sy * e1z - sz * e1y; val qy = sz * e1x - sx * e1z; val qz = sx * e1y - sy * e1x
            val v = inv * (pd[0] * qx + pd[1] * qy + pd[2] * qz)
            if (v < -EDGE || u + v > 1f + EDGE) continue
            val dist = inv * (e2x * qx + e2y * qy + e2z * qz)
            if (dist > 1e-4f && dist < best) best = dist
        }
        return if (best == Float.MAX_VALUE) -1f else best
    }

    /**
     * The posed point at barycentric ([u], [v]) of triangle [tri] (the weight of its first corner is 1 − u − v),
     * moved [depth] metres in along the interpolated normal, into [out] (x, y, z). Allocation-free.
     */
    fun surfacePoint(tri: Int, u: Float, v: Float, depth: Float, out: FloatArray) {
        val idx = mesh.indices
        val t = tri.coerceIn(0, idx.size / 3 - 1)
        val w0 = 1f - u - v
        for (k in 0 until 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + 1]; val c = 6 * idx[3 * t + 2]
            val pos = w0 * vertices[a + k] + u * vertices[b + k] + v * vertices[c + k]
            val n = w0 * vertices[a + 3 + k] + u * vertices[b + 3 + k] + v * vertices[c + 3 + k]
            out[k] = pos - depth * n
        }
    }

    /**
     * The skeleton segment nearest to world ([x], [y], [z]) after [update]: its index in [SEGMENTS] and the point's
     * place along it (0…1) into [out]. Allocation-free.
     */
    fun nearestSegment(x: Float, y: Float, z: Float, out: FloatArray) {
        var best = Float.MAX_VALUE
        for (s in 0 until SEGMENTS.size / 2) {
            segmentEnd(SEGMENTS[2 * s], seg, 0); segmentEnd(SEGMENTS[2 * s + 1], seg, 3)
            val dx = seg[3] - seg[0]; val dy = seg[4] - seg[1]; val dz = seg[5] - seg[2]
            val l2 = dx * dx + dy * dy + dz * dz
            val t = if (l2 < 1e-10f) 0f else (((x - seg[0]) * dx + (y - seg[1]) * dy + (z - seg[2]) * dz) / l2).coerceIn(0f, 1f)
            val ex = seg[0] + t * dx - x; val ey = seg[1] + t * dy - y; val ez = seg[2] + t * dz - z
            val d = ex * ex + ey * ey + ez * ez
            if (d < best) { best = d; out[0] = s.toFloat(); out[1] = t }
        }
    }

    /** The point at [t] along segment [s] of [SEGMENTS] (posed, after [update]) into [out]. */
    fun segmentPoint(s: Int, t: Float, out: FloatArray) {
        val k = s.coerceIn(0, SEGMENTS.size / 2 - 1)
        segmentEnd(SEGMENTS[2 * k], seg, 0); segmentEnd(SEGMENTS[2 * k + 1], seg, 3)
        for (i in 0 until 3) out[i] = seg[i] + t * (seg[3 + i] - seg[i])
    }

    private val seg = FloatArray(6)

    /** A logical joint's posed position, or ([HEAD_CENTRE]) the head's middle: past the head joint along the neck. */
    private fun segmentEnd(j: Int, out: FloatArray, o: Int) {
        val p = deformer.joints
        if (j == HEAD_CENTRE) {
            for (i in 0 until 3) out[o + i] = (p[15 + i] + 0.65 * (p[15 + i] - p[12 + i])).toFloat()
        } else {
            for (i in 0 until 3) out[o + i] = p[3 * j + i].toFloat()
        }
    }

    /** Lowest point of each foot area for the floor's contact shading: ankle and toe joints (x, y, z) x 4. */
    fun contactPoints(out: FloatArray) {
        val j = deformer.joints
        // an index loop: withIndex() allocates per frame on ART (no escape analysis)
        for (n in CONTACT_JOINTS.indices) {
            val jj = CONTACT_JOINTS[n]
            out[3 * n] = j[3 * jj].toFloat(); out[3 * n + 1] = j[3 * jj + 1].toFloat(); out[3 * n + 2] = j[3 * jj + 2].toFloat()
        }
    }

    companion object {
        /** Six times the signed volume of [m]'s rest mesh: positive when its triangles wind counter-clockwise outward. */
        fun signedVolume(m: KMesh): Double {
            var vol = 0.0
            val idx = m.indices; val p = m.positions
            for (t in 0 until idx.size / 3) {
                val a = 3 * idx[3 * t]; val b = 3 * idx[3 * t + 1]; val c = 3 * idx[3 * t + 2]
                vol += p[a] * (p[b + 1] * p[c + 2] - p[b + 2] * p[c + 1]) - p[a + 1] * (p[b] * p[c + 2] - p[b + 2] * p[c]) +
                    p[a + 2] * (p[b] * p[c + 1] - p[b + 1] * p[c])
            }
            return vol
        }

        /** How far past its edges (barycentric) a part's triangle still takes a tap. */
        const val EDGE = 0.05f

        /** Our dumbbell's reach from its middle (its .kprop says the same), until a prop mesh says otherwise. */
        const val DEFAULT_PROP_REACH = 0.14

        /** A segment end that stands for the head's middle (0.65 of the neck-to-head bone past the head joint). */
        const val HEAD_CENTRE = -1

        /**
         * The skeleton as segments of logical joints (Pose3d order): spine, the head (neck → head → its middle), arms,
         * legs. A double-tap's focus rides on the nearest one, so the camera turns round the part's middle.
         */
        val SEGMENTS = intArrayOf(
            0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, HEAD_CENTRE,
            3, 6, 6, 7, 7, 8, 8, 9, 3, 10, 10, 11, 11, 12, 12, 13,
            0, 14, 14, 15, 15, 16, 16, 17, 0, 18, 18, 19, 19, 20, 20, 21,
        )

        /** Segments of [SEGMENTS] that are the head (neck → head, head → its middle): focus on the head's middle. */
        fun isHead(s: Int): Boolean = s == 4 || s == 5

        /** ankle_l, toe_l, ankle_r, toe_r, wrist_l, wrist_r (Pose3d order). */
        val CONTACT_JOINTS = intArrayOf(16, 17, 20, 21, 9, 13)
    }
}
