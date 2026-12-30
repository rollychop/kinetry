package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.PosedBody
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.assertTrue

/** Signed distance (m, + outside) from a point to a posed dumbbell's solid: the handle and two hexagonal heads. */
internal object BellSdf {
    /** [m]: the prop's column-major mat4 at [o] (PosedBody.propM). */
    fun at(m: FloatArray, o: Int, px: Double, py: Double, pz: Double): Double {
        val dx = px - m[o + 12]; val dy = py - m[o + 13]; val dz = pz - m[o + 14]
        val x = dx * m[o] + dy * m[o + 1] + dz * m[o + 2]
        val y = dx * m[o + 4] + dy * m[o + 5] + dz * m[o + 6]
        val z = dx * m[o + 8] + dy * m[o + 9] + dz * m[o + 10]
        // handle: a cylinder through both heads
        val r = sqrt(y * y + z * z)
        val handle = box2(r - Dumbbell.HANDLE_RADIUS, abs(x) - (Dumbbell.HALF_HANDLE + Dumbbell.PLATE_WIDTH))
        // heads: hexagonal prisms (corners at 30 + 60 k deg from local y), centred at +-(half handle + half plate)
        var hex = -1e9
        for (k in 0 until 3) {
            val a = Math.toRadians(60.0 * k)
            hex = max(hex, abs(y * kotlin.math.cos(a) + z * kotlin.math.sin(a)))
        }
        val head = box2(hex - Dumbbell.PLATE_APOTHEM, abs(abs(x) - (Dumbbell.HALF_HANDLE + Dumbbell.PLATE_WIDTH / 2)) - Dumbbell.PLATE_WIDTH / 2)
        return min(handle, head)
    }

    private fun box2(a: Double, b: Double): Double {
        val oa = max(a, 0.0); val ob = max(b, 0.0)
        return sqrt(oa * oa + ob * ob) + min(max(a, b), 0.0)
    }
}

/**
 * One dumbbell in both hands ([BellHold]) where the exercise's steps put it, on the published LOD0 meshes, every
 * 1/60 of the loop:
 * - goblet squat ("hold one dumbbell vertically against your chest ... keeping the weight close to your chest"): the
 *   bell's top within 5 cm of the chest joint's height and its middle at most 15 cm below it, all rep;
 * - dumbbell sumo squat ("by the top end with both hands, arms hanging between your legs"): the bell's middle below
 *   the pelvis, clear of the floor;
 * - both: no hand vertex more than 2 mm inside the steel (skin contact), the palms touching it (some hand vertex
 *   within 4 mm), no other body vertex inside it at all, and the bell 2 cm clear of the thighs.
 */
class BellHoldTest {
    private fun dominant(mesh: KMesh, v: Int): Int {
        var best = 0; var bw = -1.0
        for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
        return best
    }

    @Test fun heldBellsSitWhereTheirStepsSay() {
        val fails = ArrayList<String>()
        for (sx in listOf("f", "m")) {
            val mesh = H3dPacks.mesh(sx)
            val body = PosedBody(mesh, sx)
            val skel = Skeleton.of(mesh)
            val hands = setOf(skel.logicalBone[Motion3d.WRIST_L], skel.logicalBone[Motion3d.WRIST_R])
            val thighs = setOf(KMesh.SEGMENTS.indexOf("thigh_l"), KMesh.SEGMENTS.indexOf("thigh_r"))
            for (move in listOf(SquatClips.GOBLET, SquatClips.SUMO)) {
                var handIn = 0.0; var handInAt = 0.0; var touch = 1e9; var bodyIn = 0; var bodyInAt = 0.0
                var thigh = 1e9; var thighAt = 0.0; var topHi = -1e9; var topLo = 1e9; var midBelow = -1e9; var overPelvis = -1e9; var floor = 1e9
                var bodyMin = 1e9; var bodyMinAt = 0.0
                val who = HashMap<String, Int>()
                val n = 60
                for (i in 0 until n) {
                    val t = move.period * i / n
                    body.update(move, t)
                    val p = body.deformer.positions; val m = body.propM
                    var tc = 1e9
                    for (v in 0 until mesh.vertexCount) {
                        val d = BellSdf.at(m, 0, p[3 * v], p[3 * v + 1], p[3 * v + 2])
                        if (dominant(mesh, v) in hands) {
                            if (-d > handIn) { handIn = -d; handInAt = t }
                            tc = min(tc, d)
                        } else {
                            if (d < 0) { bodyIn++; bodyInAt = t; who.merge(skel.bones[dominant(mesh, v)].name, 1, Int::plus) }
                            if (d < bodyMin) { bodyMin = d; bodyMinAt = t }
                            if (mesh.segments[v].toInt() in thighs && d < thigh) { thigh = d; thighAt = t }
                        }
                    }
                    touch = min(touch, max(tc, 0.0)).let { if (i == 0) max(tc, 0.0) else max(touch, max(tc, 0.0)) }
                    val j = body.motion.joints
                    val b = body.motion.bell
                    val top = b[10] + b[1] * (Dumbbell.HALF_HANDLE + Dumbbell.PLATE_WIDTH)
                    val bottom = b[10] - abs(b[1]) * (Dumbbell.HALF_HANDLE + Dumbbell.PLATE_WIDTH) - Dumbbell.PLATE_RADIUS * sqrt(1 - b[1] * b[1])
                    topHi = max(topHi, top - j[3 * Motion3d.SPINE3 + 1]); topLo = min(topLo, top - j[3 * Motion3d.SPINE3 + 1])
                    midBelow = max(midBelow, j[3 * Motion3d.SPINE3 + 1] - b[10])
                    overPelvis = max(overPelvis, b[10] - j[3 * Motion3d.PELVIS + 1])
                    floor = min(floor, bottom)
                }
                println(
                    "bell $sx ${move.id}: hands up to ${"%.1f".format(handIn * 1e3)} mm in (${"%.2f".format(handInAt)} s), palms within ${"%.1f".format(touch * 1e3)} mm (worst frame), " +
                        "body in $bodyIn (closest ${"%.1f".format(bodyMin * 1e3)} mm at ${"%.2f".format(bodyMinAt)} s), thighs ${"%.1f".format(thigh * 100)} cm (${"%.2f".format(thighAt)} s), " +
                        "top ${"%.1f".format(topLo * 100)}..${"%.1f".format(topHi * 100)} cm from spine3, middle up to ${"%.1f".format(midBelow * 100)} cm below it, " +
                        "middle up to ${"%.1f".format(overPelvis * 100)} cm over the pelvis, lowest ${"%.1f".format(floor * 100)} cm",
                )
                if (who.isNotEmpty()) println("bell $sx ${move.id} inside: $who")
                val id = "$sx ${move.id}"
                if (handIn > 0.002) fails += "$id: a hand is ${handIn * 1e3} mm inside the bell at $handInAt s"
                if (touch > 0.004) fails += "$id: the palms are ${touch * 1e3} mm off the bell"
                if (bodyIn > 0) fails += "$id: $bodyIn body vertices inside the bell (last at $bodyInAt s)"
                if (thigh < 0.02) fails += "$id: the bell comes ${thigh * 100} cm from a thigh at $thighAt s"
                if (move === SquatClips.GOBLET) {
                    if (topLo < -0.05 || topHi > 0.05) fails += "$id: the bell's top ${topLo * 100}..${topHi * 100} cm from the chest joint's height"
                    if (midBelow > 0.15) fails += "$id: the bell's middle ${midBelow * 100} cm below the chest joint"
                } else {
                    if (overPelvis > 0) fails += "$id: the bell's middle ${overPelvis * 100} cm above the pelvis (its steps: arms hanging)"
                    if (floor < 0.03) fails += "$id: the bell comes ${floor * 100} cm from the floor"
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** Two held dumbbells (curl, raises) keep 3 cm of air between them at every frame (from the front they read as touching closer). */
    @Test fun twoDumbbellsKeepThreeCentimetresApart() {
        val fails = ArrayList<String>()
        for (sx in listOf("f", "m")) {
            val body = PosedBody(H3dPacks.mesh(sx), sx)
            for (move in Moves3d.M3.filter { it.prop == Prop.DUMBBELLS }) {
                var gap = 1e9; var at = 0.0
                for (i in 0 until 120) {
                    val t = move.period * i / 120
                    body.update(move, t)
                    val m = body.propM
                    // bell 0's heads: hex corners and face middles on both faces of each head, against bell 1's solid
                    for (side in listOf(-1.0, 1.0)) for (face in listOf(Dumbbell.HALF_HANDLE, Dumbbell.HALF_HANDLE + Dumbbell.PLATE_WIDTH)) for (k in 0 until 12) {
                        val a = Math.toRadians(30.0 * k)
                        val r = if (k % 2 == 1) Dumbbell.PLATE_RADIUS else Dumbbell.PLATE_APOTHEM
                        val lx = side * face; val ly = r * kotlin.math.cos(a); val lz = r * kotlin.math.sin(a)
                        val wx = m[0] * lx + m[4] * ly + m[8] * lz + m[12]
                        val wy = m[1] * lx + m[5] * ly + m[9] * lz + m[13]
                        val wz = m[2] * lx + m[6] * ly + m[10] * lz + m[14]
                        val d = BellSdf.at(m, 16, wx.toDouble(), wy.toDouble(), wz.toDouble())
                        if (d < gap) { gap = d; at = t }
                    }
                }
                println("bells apart $sx ${move.id}: ${"%.1f".format(gap * 100)} cm at ${"%.2f".format(at)} s")
                if (gap < 0.03) fails += "$sx ${move.id}: the dumbbells come ${gap * 100} cm apart at $at s"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }
}
