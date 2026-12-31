package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.GenBody
import app.klabs.kinetry.core.render3d.PosedBody
import org.junit.Test
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.assertTrue

/**
 * Packs P3 pre-publish gates for the content batches' floor moves (lying, kneeling, seated, one-leg; [PoseMove]),
 * on what the app plays (the baked file through [PosedBody]), both bodies at both LODs, besides the P2 gates every move
 * passes (BakedMovesTest, MoveGatesTest, OldReadersTest):
 * - the floor: no skin point (any part: a back, a knee, a hand) under the floor by more than [FLOOR_MM], 96 times a loop;
 * - planted hands and feet stay put: wrist and ankle joints move <= 1 mm over the loop, and the generator's IK reaches
 *   every planted or placed end (miss <= 0.5 mm);
 * - joint limits: knee <= 150 deg (and its outer radius keeps >= 0.85 of the straight knee's, the deformer's 145 check),
 *   elbow likewise, when bent past [HINGE_MIN], on LOD0 as DeformationTest; LOD1 reported), the thigh within 130 deg of the pelvis's down axis (hip flexion, or flexion and
 *   abduction together), a flat planted
 *   foot's dorsiflexion <= 38 deg;
 * - the skin doesn't pass through itself: at 8 times a loop, no more than [SELF_PCT] of a sample of skin points lies inside
 *   another part of the body (generalised winding number of the closed skin > 1.5: a point on the skin counts 0.5, so
 *   over 1.5 it is inside some other part as well);
 * - every batch move has its caption in EN and HI.
 */
class FloorMovesTest {
    private val variants = listOf("f" to 0, "f" to 1, "m" to 0, "m" to 1)
    private val floorMoves: List<PoseMove> get() = app.klabs.kinetry.motion.Bake.batches().flatMap { it.moves }.filterIsInstance<PoseMove>()

    @Test fun noSkinUnderTheFloorAndPlantedEndsStayPut() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val app = PosedBody(mesh, sx)
            val gen = GenBody(mesh, sx)
            for (mv in floorMoves) {
                val baked = GateMoves.load(mv.id, sx, lod)
                var low = Double.MAX_VALUE; var lowAt = 0.0
                var slide = 0.0; var miss = 0.0
                val first = DoubleArray(12)
                val ends = intArrayOf(Motion3d.WRIST_L, Motion3d.WRIST_R, Motion3d.ANKLE_L, Motion3d.ANKLE_R)
                val planted = booleanArrayOf(mv.plants and Move3d.HAND_L != 0, mv.plants and Move3d.HAND_R != 0,
                    mv.plants and Move3d.FOOT_L != 0, mv.plants and Move3d.FOOT_R != 0)
                for (i in 0 until 96) {
                    val t = mv.period * i / 96
                    app.update(baked, t)
                    val p = app.vertices
                    for (k in 0 until mesh.vertexCount) if (p[6 * k + 1] < low) { low = p[6 * k + 1].toDouble(); lowAt = t }
                    for ((e, j) in ends.withIndex()) {
                        if (!planted[e]) continue
                        for (c in 0 until 3) {
                            val x = app.joints[3 * j + c]
                            if (i == 0) first[3 * e + c] = x else slide = max(slide, abs(x - first[3 * e + c]))
                        }
                    }
                    gen.update(mv, t)
                    miss = max(miss, gen.motion.ikMiss)
                }
                println("floor $sx$lod ${mv.id}: lowest skin ${"%.2f".format(low * 1000)} mm (at ${"%.2f".format(lowAt)} s), planted ends move ${"%.2f".format(slide * 1000)} mm, IK miss ${"%.2f".format(miss * 1000)} mm")
                if (low < -FLOOR_MM / 1000) fails += "$sx$lod ${mv.id}: skin ${-low * 1000} mm under the floor at $lowAt s"
                if (slide > 0.001) fails += "$sx$lod ${mv.id}: a planted hand or foot moves ${slide * 1000} mm"
                if (miss > 0.0005) fails += "$sx$lod ${mv.id}: a limb misses its target by ${miss * 1000} mm"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    private fun angle(j: DoubleArray, a: Int, b: Int, c: Int): Double {
        val ux = j[3 * a] - j[3 * b]; val uy = j[3 * a + 1] - j[3 * b + 1]; val uz = j[3 * a + 2] - j[3 * b + 2]
        val vx = j[3 * c] - j[3 * b]; val vy = j[3 * c + 1] - j[3 * b + 1]; val vz = j[3 * c + 2] - j[3 * b + 2]
        val d = (ux * vx + uy * vy + uz * vz) / sqrt((ux * ux + uy * uy + uz * uz) * (vx * vx + vy * vy + vz * vz))
        return Math.toDegrees(acos(d.coerceIn(-1.0, 1.0)))
    }

    @Test fun jointsStayInsideTheirLimits() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in variants) {
            val mesh = H3dPacks.mesh(sx, lod)
            val skel = Skeleton.of(mesh)
            val app = PosedBody(mesh, sx)
            val d = app.deformer
            val pose = Pose3d(); val bell = DoubleArray(12)
            val m = DoubleArray(12 * skel.boneCount); val j = DoubleArray(3 * Pose3d.N)
            // the straight knee's and elbow's outer radius (the deformer's 145 check, M3MovesTest)
            val straight = DoubleArray(4)
            d.grip = 0.0
            d.deform(PoseKeys.pose("knee0", skel), m)
            for (s in 0..1) straight[s] = Hinges.knee(mesh, d, s)
            d.deform(PoseKeys.pose("elbow0", skel), m)
            for (s in 0..1) straight[2 + s] = Hinges.elbow(mesh, d, s)
            val rest = DoubleArray(3 * Pose3d.N)
            run { pose.clear(); skel.pose(pose, m, rest) }
            for (mv in floorMoves) {
                val baked = GateMoves.load(mv.id, sx, lod)
                var knee = 0.0; var elbow = 0.0; var hip = -180.0; var dorsi = -180.0
                for (i in 0 until 120) {
                    baked.evaluate(mv.period * i / 120, pose, bell)
                    skel.pose(pose, m, j)
                    for (s in 0..1) {
                        val o = 4 * s
                        knee = max(knee, 180 - angle(j, Motion3d.HIP_L + o, Motion3d.KNEE_L + o, Motion3d.ANKLE_L + o))
                        elbow = max(elbow, 180 - angle(j, Motion3d.ARM_L + o, Motion3d.ELBOW_L + o, Motion3d.WRIST_L + o))
                        // hip flexion: the thigh in the pelvis's own frame (down -y, forward +z), seen from the side
                        val pr = pose.rot; val pb = 9 * Motion3d.PELVIS
                        val tx = j[3 * (Motion3d.KNEE_L + o)] - j[3 * (Motion3d.HIP_L + o)]; val ty = j[3 * (Motion3d.KNEE_L + o) + 1] - j[3 * (Motion3d.HIP_L + o) + 1]
                        val tz = j[3 * (Motion3d.KNEE_L + o) + 2] - j[3 * (Motion3d.HIP_L + o) + 2]
                        // pelvis axes: columns of its global rotation
                        val up = pr[pb + 1] * tx + pr[pb + 4] * ty + pr[pb + 7] * tz
                        val fw = pr[pb + 2] * tx + pr[pb + 5] * ty + pr[pb + 8] * tz
                        // the thigh's angle from the pelvis's down axis (flexion, or flexion and abduction together)
                        hip = max(hip, Math.toDegrees(acos((-up / sqrt(tx * tx + ty * ty + tz * tz)).coerceIn(-1.0, 1.0))) * (if (fw >= 0) 1.0 else 1.0))
                        // a flat planted foot: the shin's tilt toward the toes from the foot's up axis, past its rest tilt
                        if (mv.plants and (if (s == 0) Move3d.FOOT_L else Move3d.FOOT_R) != 0) {
                            dorsi = max(dorsi, shinTilt(j, pose, s) - shinTilt(rest, Pose3d(), s))
                        }
                    }
                }
                // the hinge's outer radius at the still frame
                app.update(baked, baked.stillTime())
                var kr = 1e9; var er = 1e9
                // only a hinge bent past HINGE_MIN deg: the measure's bisector means nothing on a near-straight limb
                val js = app.joints
                for (s in 0..1) {
                    val o = 4 * s
                    if (180 - angle(js, Motion3d.HIP_L + o, Motion3d.KNEE_L + o, Motion3d.ANKLE_L + o) >= HINGE_MIN) kr = minOf(kr, Hinges.knee(mesh, d, s) / straight[s])
                    if (180 - angle(js, Motion3d.ARM_L + o, Motion3d.ELBOW_L + o, Motion3d.WRIST_L + o) >= HINGE_MIN) er = minOf(er, Hinges.elbow(mesh, d, s) / straight[2 + s])
                }
                println("limits $sx$lod ${mv.id}: knee ${"%.1f".format(knee)}, elbow ${"%.1f".format(elbow)}, hip flexion ${"%.1f".format(hip)}, dorsiflexion ${if (dorsi > -180) "%.1f".format(dorsi) else "-"}, knee radius ${"%.3f".format(kr)}, elbow radius ${"%.3f".format(er)}")
                if (knee > 150.0) fails += "$sx$lod ${mv.id}: knee $knee deg"
                if (elbow > 150.0) fails += "$sx$lod ${mv.id}: elbow $elbow deg"
                if (hip > 130.0) fails += "$sx$lod ${mv.id}: hip flexion $hip deg"
                if (dorsi > 38.0) fails += "$sx$lod ${mv.id}: dorsiflexion $dorsi deg"
                // on LOD0, as the deformer's own 145 check (DeformationTest) and M3MovesTest: LOD1's coarse knee is reported only
                if (lod == 0 && kr < 0.85) fails += "$sx$lod ${mv.id}: knee keeps $kr of its outer radius"
                if (lod == 0 && er < 0.85) fails += "$sx$lod ${mv.id}: elbow keeps $er of its outer radius"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** The shin's tilt (degrees) toward the toes from foot [s]'s up axis (its rotation's y column). */
    private fun shinTilt(j: DoubleArray, pose: Pose3d, s: Int): Double {
        val a = Motion3d.ANKLE_L + 4 * s; val k = Motion3d.KNEE_L + 4 * s; val toe = Motion3d.TOE_L + 4 * s
        val r = pose.rot; val o = 9 * a
        val ux = r[o + 1]; val uy = r[o + 4]; val uz = r[o + 7]
        // the foot's forward: ankle -> toe, made square to up
        var fx = j[3 * toe] - j[3 * a]; var fy = j[3 * toe + 1] - j[3 * a + 1]; var fz = j[3 * toe + 2] - j[3 * a + 2]
        val fu = fx * ux + fy * uy + fz * uz
        fx -= fu * ux; fy -= fu * uy; fz -= fu * uz
        val sx = j[3 * k] - j[3 * a]; val sy = j[3 * k + 1] - j[3 * a + 1]; val sz = j[3 * k + 2] - j[3 * a + 2]
        return Math.toDegrees(atan2(sx * fx + sy * fy + sz * fz, (sx * ux + sy * uy + sz * uz) * sqrt(fx * fx + fy * fy + fz * fz)))
    }

    /** Generalised winding number of point p for the closed mesh [idx] over posed [v] (6 floats a vertex). */
    private fun winding(px: Double, py: Double, pz: Double, v: FloatArray, idx: IntArray, flip: Boolean): Double {
        var sum = 0.0
        for (t in 0 until idx.size / 3) {
            val a = 6 * idx[3 * t]; val b = 6 * idx[3 * t + (if (flip) 2 else 1)]; val c = 6 * idx[3 * t + (if (flip) 1 else 2)]
            val ax = v[a] - px; val ay = v[a + 1] - py; val az = v[a + 2] - pz
            val bx = v[b] - px; val by = v[b + 1] - py; val bz = v[b + 2] - pz
            val cx = v[c] - px; val cy = v[c + 1] - py; val cz = v[c + 2] - pz
            val la = sqrt(ax * ax + ay * ay + az * az); val lb = sqrt(bx * bx + by * by + bz * bz); val lc = sqrt(cx * cx + cy * cy + cz * cz)
            val det = ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)
            val den = la * lb * lc + (ax * bx + ay * by + az * bz) * lc + (bx * cx + by * cy + bz * cz) * la + (cx * ax + cy * ay + cz * az) * lb
            sum += 2 * atan2(det, den)
        }
        return sum / (4 * Math.PI)
    }

    @Test fun theSkinDoesNotPassThroughItself() {
        H3dPacks.require()
        val fails = ArrayList<String>()
        for ((sx, lod) in listOf("f" to 1, "m" to 1)) {
            val mesh = H3dPacks.mesh(sx, lod)
            val app = PosedBody(mesh, sx)
            val flip = PosedBody.signedVolume(mesh) < 0
            val sample = (0 until mesh.vertexCount step SELF_STEP).toList()
            // the rest pose's own count: hair, eyes and folds the mesh has anyway are not the move's
            val rest = Pose3d()
            app.update(rest)
            val base = sample.filter { abs(winding(app.vertices[6 * it].toDouble(), app.vertices[6 * it + 1].toDouble(), app.vertices[6 * it + 2].toDouble(), app.vertices, mesh.indices, flip)) > SELF_W }.toSet()
            for (mv in floorMoves) {
                val baked = GateMoves.load(mv.id, sx, lod)
                var worst = 0.0; var at = 0.0; var whereWorst = ""
                for (i in 0 until 8) {
                    val t = mv.period * (i + 0.25) / 8
                    app.update(baked, t)
                    val v = app.vertices
                    var n = 0
                    val where = HashMap<String, Int>()
                    for (k in sample) if (k !in base && abs(winding(v[6 * k].toDouble(), v[6 * k + 1].toDouble(), v[6 * k + 2].toDouble(), v, mesh.indices, flip)) > SELF_W) {
                        n++; val sg = KMesh.SEGMENTS[mesh.segments[k].toInt()]; where[sg] = (where[sg] ?: 0) + 1
                    }
                    val pct = 100.0 * n / sample.size
                    if (pct > worst) { worst = pct; at = t; whereWorst = where.toString() }
                }
                println("self $sx$lod ${mv.id}: ${"%.3f".format(worst)} % of the skin inside another part (at ${"%.2f".format(at)} s) $whereWorst")
                if (worst > SELF_PCT) fails += "$sx$lod ${mv.id}: ${"%.3f".format(worst)} % of the skin inside another part at $at s"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    @Test fun everyBatchMoveHasItsCaptionInBothLanguages() {
        for (b in app.klabs.kinetry.motion.Bake.batches()) for (mv in b.moves) {
            val c = b.captions[mv.id]
            assertTrue(c != null && c.first.isNotBlank() && c.second.isNotBlank() && c.first.length <= 160 && c.second.length <= 160, "${mv.id} caption")
        }
    }

    companion object {
        /** The skin may sink this far into the floor (mm): the P2 contact gate's 0.5 mm. */
        const val FLOOR_MM = 0.5
        /** Self-penetration: every SELF_STEP-th skin point is looked at; inside another part above this winding. */
        const val SELF_STEP = 5
        const val SELF_W = 1.5
        /** At most this share (%) of the sampled skin inside another part. */
        const val SELF_PCT = 1.0
        /** The knee and elbow radius check looks at hinges bent at least this far (degrees). */
        const val HINGE_MIN = 60.0
    }
}
