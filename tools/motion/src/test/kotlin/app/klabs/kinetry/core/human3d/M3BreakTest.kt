package app.klabs.kinetry.core.human3d

import app.klabs.kinetry.core.render3d.OrbitCamera
import app.klabs.kinetry.core.render3d.GenBody
import app.klabs.kinetry.core.render3d.PropMesh
import app.klabs.kinetry.core.render3d.ViewerController
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Ignore
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M3 tester (reviews/3d-human-m3-tests.md): tries to break the 15 new moves. Tests only; a check that found a bug is
 * @Ignore("BUG: …") and was run once without the @Ignore to see it fail.
 * Body axes: +x is the body's left, +y up, +z forward.
 */
class M3BreakTest {
    private val sexes = listOf("f", "m")

    private fun dominant(mesh: KMesh, v: Int): Int {
        var best = 0; var bw = -1.0
        for (k in 0 until 4) if (mesh.weights[4 * v + k] > bw) { bw = mesh.weights[4 * v + k]; best = mesh.joints[4 * v + k] }
        return best
    }

    private fun motionRun(sx: String): Pair<Motion3d, Pose3d> = Motion3d(BodyFrameTest.load(sx)) to Pose3d()

    // ---- loop boundaries, ½× and the viewer's clock

    /**
     * The viewer's clock (60 Hz vsyncs, 1× and ½×) across 2.3 loops: time steps by dt × speed and wraps modulo the
     * period, and no joint moves more in the frame that wraps than 1.5× the largest step anywhere else (+0.1 mm).
     */
    @Test fun everyClipWrapsCleanlyUnderTheViewerClockAtFullAndHalfSpeed() {
        val fails = ArrayList<String>()
        for (sx in sexes) for (move in Moves3d.M3) for (half in listOf(false, true)) {
            val (mo, pose) = motionRun(sx)
            val c = ViewerController(move, false)
            c.setHalfSpeed(half)
            val speed = if (half) 0.5 else 1.0
            val dtN = 16_666_667L
            var now = 1_000_000_000L
            c.frame(now)
            var prevT = c.time
            mo.evaluate(move, prevT, pose)
            val prevJ = mo.joints.copyOf()
            var wrapStep = 0.0; var maxStep = 0.0; var wraps = 0
            val frames = (2.3 * move.period / (speed * dtN / 1e9)).toInt()
            for (i in 0 until frames) {
                now += dtN
                c.frame(now)
                val t = c.time
                if (t < 0 || t >= move.period) fails += "$sx ${move.id} half=$half: time $t outside [0, ${move.period})"
                val expect = (prevT + speed * (dtN / 1e9f)) % move.period
                if (abs(t - expect) > 1e-5) { fails += "$sx ${move.id} half=$half: time $t, expected $expect"; break }
                mo.evaluate(move, t, pose)
                var step = 0.0
                for (k in prevJ.indices) step = max(step, abs(mo.joints[k] - prevJ[k]))
                if (t < prevT) { wraps++; wrapStep = max(wrapStep, step) } else maxStep = max(maxStep, step)
                prevT = t; System.arraycopy(mo.joints, 0, prevJ, 0, prevJ.size)
            }
            println("m3t wrap $sx ${move.id} ${if (half) "½x" else "1x"}: wraps $wraps, wrap step ${"%.2f".format(wrapStep * 1e3)} mm, max step ${"%.2f".format(maxStep * 1e3)} mm")
            if (wraps < 2) fails += "$sx ${move.id} half=$half: wrapped only $wraps times"
            if (wrapStep > 1.5 * maxStep + 1e-4) fails += "$sx ${move.id} half=$half: wrap frame moves ${wrapStep * 1e3} mm (elsewhere ≤ ${maxStep * 1e3})"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** A pose depends only on time modulo the period (t, t ± k periods agree), and the still frame is inside the loop. */
    @Test fun posesArePeriodicAndTheStillFrameIsInsideTheLoop() {
        val fails = ArrayList<String>()
        for (sx in sexes) for (move in Moves3d.M3) {
            val (mo, pose) = motionRun(sx)
            val st = move.stillTime()
            if (st < 0 || st >= move.period) fails += "$sx ${move.id}: still time $st outside the loop"
            if (ViewerController.bottomTime(move) != st) fails += "$sx ${move.id}: Reduce motion shows ${ViewerController.bottomTime(move)}, not the still $st"
            for (t in doubleArrayOf(0.0, 0.37 * move.period, st)) {
                mo.evaluate(move, t, pose); val a = mo.joints.copyOf()
                for (shift in doubleArrayOf(move.period, 7 * move.period, -move.period)) {
                    mo.evaluate(move, t + shift, pose)
                    var d = 0.0
                    for (k in a.indices) d = max(d, abs(a[k] - mo.joints[k]))
                    if (d > 1e-6) fails += "$sx ${move.id}: t=$t and t${if (shift > 0) "+" else ""}$shift differ by ${d * 1e3} mm"
                }
            }
            // what is planted just before the wrap is what is planted at 0, unless the loop starts on a key
            val before = move.contacts(move.period - 1e-6); val after = move.contacts(0.0)
            if (before != after && move.keyTimes.none { abs(it) < 1e-9 }) fails += "$sx ${move.id}: contacts change at the wrap ($before -> $after)"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    // ---- contacts, slide margins, CoM and props on the mesh: 3× denser than M3MovesTest, runs across the wrap

    /**
     * Both bodies, 480 samples per loop plus the keys: planted regions slide < 2 mm (the M3 gate; each vertex from its touch, within 1 mm of the floor, until it lifts), also in runs that
     * cross the wrap (M3MovesTest splits them there); nothing goes 2 mm through the floor; static moves keep the CoM
     * 2 cm inside the support; nothing is inside a prop (a hand's skin may press 2 mm on it).
     */
    @Test fun denseSamplingKeepsContactsBalanceAndPropsInsideTheGates() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val body = GenBody(mesh, sx)
            val skel = Skeleton.of(mesh)
            val reg = regions(mesh, body.frame)
            val handBones = setOf(skel.logicalBone[Motion3d.WRIST_L], skel.logicalBone[Motion3d.WRIST_R])
            for (move in Moves3d.M3) {
                val times = (DoubleArray(480) { move.period * it / 480 } + move.keyTimes.map { ((it % move.period) + move.period) % move.period })
                    .sorted().distinct()
                val pos = Array(times.size) { FloatArray(0) }
                val ground = DoubleArray(times.size)
                var minY = 1e9; var margin = 1e9; var marginAt = 0.0; var inProp = 0; var inPropAt = 0.0
                for ((i, t) in times.withIndex()) {
                    body.update(move, t)
                    val p = body.deformer.positions
                    pos[i] = FloatArray(3 * mesh.vertexCount) { p[it].toFloat() }
                    ground[i] = body.motion.groundShift
                    for (v in 0 until mesh.vertexCount) minY = min(minY, p[3 * v + 1])
                    if (move.staticBalance && body.motion.comMargin < margin) { margin = body.motion.comMargin; marginAt = t }
                    val n = Props.inside(body, mesh, isHand = { dominant(mesh, it) in handBones })
                    if (n > inProp) { inProp = n; inPropAt = t }
                }
                // the belt (gait): the ground moves back at a constant speed; 0 for the others
                body.update(move, 0.5 * move.period)
                val belt = body.motion.groundShift / (0.5 * move.period)
                var slide = 0.0; var slideWhat = ""
                for (bit in 0 until 8) {
                    val on = BooleanArray(times.size) { move.contacts(times[it]) and (1 shl bit) != 0 }
                    if (on.none { it }) continue
                    // runs on the loop's circle: each starts where the sample before it is off (all on: one run from 0)
                    val starts = times.indices.filter { on[it] && !on[(it - 1 + times.size) % times.size] }.ifEmpty { listOf(0) }
                    for (s in starts) {
                        // each vertex from its touch (within TOUCH_Y) until it lifts, against the ground under it
                        val cand = reg.getValue(bit)
                        val at = IntArray(cand.size) { -1 }; val atLaps = DoubleArray(cand.size)
                        var k = s; var laps = 0.0; var steps = 0
                        while (steps < times.size && on[k]) {
                            for ((ci, v) in cand.withIndex()) {
                                if (pos[k][3 * v + 1] >= TOUCH_Y) { at[ci] = -1; continue }
                                if (at[ci] < 0) { at[ci] = k; atLaps[ci] = laps; continue }
                                val a0 = at[ci]
                                val dx = (pos[k][3 * v] - pos[a0][3 * v]).toDouble()
                                val dz = pos[k][3 * v + 2] - pos[a0][3 * v + 2] + (ground[k] + laps - ground[a0] - atLaps[ci])
                                val d = sqrt(dx * dx + dz * dz)
                                if (d > slide) { slide = d; slideWhat = "${M3MovesTest.BITS[bit]} ${"%.3f".format(times[a0])}->${"%.3f".format(times[k])} s" }
                            }
                            val nk = (k + 1) % times.size
                            if (nk == 0) laps += belt * move.period
                            k = nk; steps++
                        }
                    }
                }
                println(
                    "m3t dense $sx ${move.id}: slide ${"%.2f".format(slide * 1e3)} mm ($slideWhat), lowest ${"%.2f".format(minY * 1e3)} mm" +
                        (if (move.staticBalance) ", CoM ${"%.1f".format(margin * 100)} cm at ${"%.2f".format(marginAt)} s" else "") +
                        (if (move.prop != Prop.NONE) ", in prop $inProp" else ""),
                )
                val id = "$sx ${move.id}"
                if (slide >= 0.002) fails += "$id: contact slides ${slide * 1e3} mm ($slideWhat)"
                if (minY < -0.002) fails += "$id: ${-minY * 1e3} mm through the floor"
                if (move.staticBalance && margin < 0.02) fails += "$id: CoM ${margin * 100} cm inside the support at $marginAt s"
                if (inProp > 0) fails += "$id: $inProp body vertices inside the prop at $inPropAt s"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    // ---- props under every pose

    /** A dumbbell is rigid in the hand that holds it: its middle keeps its distance from that wrist joint (±1 mm) at every frame, 4–14 cm. */
    @Test fun dumbbellsStayRigidlyInTheHandAtEveryFrame() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val body = GenBody(H3dPacks.mesh(sx), sx)
            for (move in Moves3d.M3.filter { it.prop == Prop.DUMBBELLS }) {
                val lo = DoubleArray(2) { 1e9 }; val hi = DoubleArray(2) { -1e9 }
                for (i in 0 until 240) {
                    body.update(move, move.period * i / 240)
                    assertEquals(2, body.propCount, "$sx ${move.id}: one dumbbell per hand")
                    val j = body.motion.joints
                    for (k in 0 until 2) {
                        val w = if (k == 0) Motion3d.WRIST_L else Motion3d.WRIST_R
                        var d = 1e9
                        for (n in 0 until 2) {
                            val dx = body.propM[16 * n + 12] - j[3 * w]; val dy = body.propM[16 * n + 13] - j[3 * w + 1]; val dz = body.propM[16 * n + 14] - j[3 * w + 2]
                            d = min(d, sqrt(dx * dx + dy * dy + dz * dz))
                        }
                        lo[k] = min(lo[k], d); hi[k] = max(hi[k], d)
                    }
                }
                println("m3t grip $sx ${move.id}: wrist→bell L ${"%.1f".format(lo[0] * 100)}–${"%.1f".format(hi[0] * 100)} cm, R ${"%.1f".format(lo[1] * 100)}–${"%.1f".format(hi[1] * 100)} cm")
                for (k in 0 until 2) {
                    if (hi[k] - lo[k] > 0.001) fails += "$sx ${move.id}: bell drifts ${(hi[k] - lo[k]) * 1e3} mm in hand $k"
                    if (lo[k] < 0.04 || hi[k] > 0.14) fails += "$sx ${move.id}: bell ${lo[k]}–${hi[k]} m from wrist $k"
                }
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /**
     * Goblet squat ("hold one dumbbell vertically against your chest … keeping the weight close to your chest"): the
     * bell's middle stays within 15 cm below the upper-chest joint (spine3) at every frame, standing and at the bottom.
     */
    @Test fun gobletBellStaysAtTheChestAllRep() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val body = GenBody(H3dPacks.mesh(sx), sx)
            val move = SquatClips.GOBLET
            var worst = 0.0; var at = 0.0
            for (i in 0 until 120) {
                val t = move.period * i / 120
                body.update(move, t)
                val below = body.motion.joints[3 * Motion3d.SPINE3 + 1] - body.propM[13]
                if (below > worst) { worst = below; at = t }
            }
            println("m3t goblet $sx: bell up to ${"%.1f".format(worst * 100)} cm below spine3 at ${"%.2f".format(at)} s")
            if (worst > 0.15) fails += "$sx goblet: bell ${worst * 100} cm below the chest at $at s"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /**
     * Dumbbell sumo squat's steps: "Hold one dumbbell by the top end with both hands, arms hanging between your legs".
     * The 3D must not contradict them: at the top of the rep the bell's middle hangs below the pelvis joint.
     */
    @Test fun sumoSquatHoldMatchesItsSteps() {
        val steps = exercise("sumo_squat")["steps"]!!.jsonArray.joinToString(" ") { it.jsonPrimitive.content }
        assertTrue("hanging between your legs" in steps, steps)
        for (sx in sexes) {
            val body = GenBody(H3dPacks.mesh(sx), sx)
            body.update(SquatClips.SUMO, 0.0)
            val pelvisY = body.motion.joints[3 * Motion3d.PELVIS + 1]
            println("m3t sumo $sx: bell middle ${"%.2f".format(body.propM[13])} m, pelvis ${"%.2f".format(pelvisY)} m")
            assertTrue(body.propM[13] < pelvisY, "$sx sumo: bell middle ${body.propM[13]} m above the pelvis ($pelvisY m)")
        }
    }

    /** Distance from a point to a dumbbell's solid (its bounding cylinder: the heads' corner radius, full length). */
    private fun toBell(m: FloatArray, o: Int, px: Double, py: Double, pz: Double): Double {
        val dx = px - m[o + 12]; val dy = py - m[o + 13]; val dz = pz - m[o + 14]
        val x = dx * m[o] + dy * m[o + 1] + dz * m[o + 2]
        val y = dx * m[o + 4] + dy * m[o + 5] + dz * m[o + 6]
        val z = dx * m[o + 8] + dy * m[o + 9] + dz * m[o + 10]
        val ax = max(abs(x) - (PropMesh.HALF_HANDLE + PropMesh.PLATE_WIDTH), 0.0)
        val r = max(sqrt(y * y + z * z) - PropMesh.PLATE_RADIUS, 0.0)
        return sqrt(ax * ax + r * r)
    }

    /**
     * Curl top: the bells finish in front of the shoulders, never at the face: every head vertex keeps ≥ 3 cm from either
     * bell, and the bell middles rise at most 10 cm above the shoulder joints.
     */
    @Test fun curlKeepsTheBellsOffTheFace() {
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val mesh = H3dPacks.mesh(sx)
            val body = GenBody(mesh, sx)
            val head = Skeleton.of(mesh).logicalBone[Motion3d.HEAD]
            val hv = (0 until mesh.vertexCount).filter { dominant(mesh, it) == head }
            var gap = 1e9; var at = 0.0; var rise = -1e9
            for (i in 0 until 120) {
                val t = ArmClips.CURL.period * i / 120
                body.update(ArmClips.CURL, t)
                val j = body.motion.joints
                for (k in 0 until body.propCount) rise = max(rise, body.propM[16 * k + 13] - 0.5 * (j[3 * Motion3d.ARM_L + 1] + j[3 * Motion3d.ARM_R + 1]))
                val p = body.deformer.positions
                for (k in 0 until body.propCount) for (v in hv) {
                    val d = toBell(body.propM, 16 * k, p[3 * v], p[3 * v + 1], p[3 * v + 2])
                    if (d < gap) { gap = d; at = t }
                }
            }
            println("m3t curl face $sx: head to bell ${"%.1f".format(gap * 100)} cm at ${"%.2f".format(at)} s, bell up to ${"%.1f".format(rise * 100)} cm above the shoulder joints")
            if (gap < 0.03) fails += "$sx curl: bell ${gap * 100} cm from the face at $at s"
            // "curl the weights toward your shoulders": the top stays near shoulder height, not at the face
            if (rise > 0.10) fails += "$sx curl: bell ${rise * 100} cm above the shoulders"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** The two held dumbbells never pass through each other: no sample inside one bell's heads is inside the other's (any frame). */
    @Test fun heldDumbbellsNeverIntersectEachOther() {
        val fails = ArrayList<String>()
        val ri = PropMesh.PLATE_RADIUS * 0.866
        for (sx in sexes) {
            val body = GenBody(H3dPacks.mesh(sx), sx)
            for (move in Moves3d.M3.filter { it.prop == Prop.DUMBBELLS }) {
                var hits = 0; var at = 0.0
                for (i in 0 until 120) {
                    val t = move.period * i / 120
                    body.update(move, t)
                    val m = body.propM
                    var n = 0
                    for (side in listOf(-1.0, 1.0)) for (a in 0..4) for (b in -4..4) for (c in -4..4) {
                        val lx = side * (PropMesh.HALF_HANDLE + PropMesh.PLATE_WIDTH * a / 4)
                        val ly = ri * b / 4; val lz = ri * c / 4
                        if (ly * ly + lz * lz > ri * ri) continue
                        val wx = m[0] * lx + m[4] * ly + m[8] * lz + m[12]
                        val wy = m[1] * lx + m[5] * ly + m[9] * lz + m[13]
                        val wz = m[2] * lx + m[6] * ly + m[10] * lz + m[14]
                        val dx = wx - m[28]; val dy = wy - m[29]; val dz = wz - m[30]
                        val x = dx * m[16] + dy * m[17] + dz * m[18]
                        val y = dx * m[20] + dy * m[21] + dz * m[22]
                        val z = dx * m[24] + dy * m[25] + dz * m[26]
                        if (abs(x) > PropMesh.HALF_HANDLE && abs(x) < PropMesh.HALF_HANDLE + PropMesh.PLATE_WIDTH && y * y + z * z < ri * ri) n++
                    }
                    if (n > hits) { hits = n; at = t }
                }
                println("m3t bells $sx ${move.id}: $hits sample points of one bell inside the other at ${"%.2f".format(at)} s")
                if (hits > 0) fails += "$sx ${move.id}: the two dumbbells intersect at $at s"
            }
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    // ---- gait

    private fun corr(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average(); val mb = b.average()
        var s = 0.0; var sa = 0.0; var sb = 0.0
        for (i in a.indices) { s += (a[i] - ma) * (b[i] - mb); sa += (a[i] - ma) * (a[i] - ma); sb += (b[i] - mb) * (b[i] - mb) }
        return s / sqrt(sa * sb)
    }

    /**
     * Walk and jog: each arm swings opposite its own leg (the wrist ahead of the shoulder while that side's ankle is
     * behind the hip: correlation < −0.5 per side), swings at least 8 cm, and neither hand crosses the midline (≥ 3 cm off it).
     */
    @Test fun gaitArmsSwingOppositeTheirLegAndStayOffTheMidline() {
        val fails = ArrayList<String>()
        for (sx in sexes) for (move in listOf(GaitMove.WALK, GaitMove.JOG)) {
            val (mo, pose) = motionRun(sx)
            val n = 200
            val arm = Array(2) { DoubleArray(n) }; val leg = Array(2) { DoubleArray(n) }
            var mid = 1e9
            for (i in 0 until n) {
                mo.evaluate(move, move.period * i / n, pose)
                val j = mo.joints
                for (s in 0..1) {
                    arm[s][i] = j[3 * (Motion3d.WRIST_L + 4 * s) + 2] - j[3 * (Motion3d.ARM_L + 4 * s) + 2]
                    leg[s][i] = j[3 * (Motion3d.ANKLE_L + 4 * s) + 2] - j[3 * (Motion3d.HIP_L + 4 * s) + 2]
                }
                val cx = j[3 * Motion3d.SPINE3]
                mid = min(mid, min(j[3 * Motion3d.WRIST_L] - cx, cx - j[3 * Motion3d.WRIST_R]))
            }
            val cl = corr(arm[0], leg[0]); val cr = corr(arm[1], leg[1])
            val swing = DoubleArray(2) { arm[it].max() - arm[it].min() }
            println("m3t arms $sx ${move.id}: arm/leg correlation L ${"%.2f".format(cl)} R ${"%.2f".format(cr)}, swing ${"%.1f".format(swing[0] * 100)}/${"%.1f".format(swing[1] * 100)} cm, hand to midline ≥ ${"%.1f".format(mid * 100)} cm")
            if (cl > -0.5 || cr > -0.5) fails += "$sx ${move.id}: arms don't swing opposite the legs ($cl, $cr)"
            if (mid < 0.03) fails += "$sx ${move.id}: a hand comes within ${mid * 100} cm of the midline"
            if (swing.any { it < 0.08 }) fails += "$sx ${move.id}: arm swing only ${swing.toList()} m"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /** A runner's hands are loose fists, not open palms (UI critique 3): the jog curls the fingers at least half way. */
    @Test fun jogCarriesLooseFists() {
        assertTrue(GaitMove.JOG.grip >= 0.5, "jog grip ${GaitMove.JOG.grip}")
    }

    /**
     * Moves3d.forExercise says a gait move "loads its data on first use, so call this off the main thread", and the
     * app calls it in composition (Human3dUi: `remember(exerciseId, archetype) { Human3d.clipFor(...) }`), i.e. on the
     * main thread. Asking which move an exercise plays must not parse the gait JSON on the caller's thread: in a fresh
     * class loader, the walk's lazy data is still unloaded after forExercise("brisk_walk").
     */
    @Test fun askingForTheWalkDoesNotParseItsDataOnTheCallersThread() {
        IsolatedLoader().use { cl ->
            val moves = cl.loadClass("app.klabs.kinetry.core.human3d.Moves3d")
            assertTrue(moves.classLoader === cl, "isolated class loader")
            val inst = moves.getField("INSTANCE").get(null)
            val gm0 = cl.loadClass("app.klabs.kinetry.core.human3d.GaitMove")
            val isInit = cl.loadClass("kotlin.Lazy").getMethod("isInitialized")
            val walk = { isInit.invoke(gm0.getDeclaredField("WALK\$delegate").also { it.isAccessible = true }.get(null)) as Boolean }
            // control: a non-gait exercise leaves the walk unloaded in this class loader
            moves.getMethod("forExercise", String::class.java, String::class.java).invoke(inst, "push_up", null)
            assertTrue(!walk(), "the walk was already loaded in the fresh class loader")
            val got = moves.getMethod("forExercise", String::class.java, String::class.java).invoke(inst, "brisk_walk", null)
            assertNotNull(got)
            val gm = cl.loadClass("app.klabs.kinetry.core.human3d.GaitMove")
            // the Lazy lives in the other class loader: ask it by reflection
            val lazy = gm.getDeclaredField("WALK\$delegate").also { it.isAccessible = true }.get(null)
            val loaded = cl.loadClass("kotlin.Lazy").getMethod("isInitialized").invoke(lazy) as Boolean
            assertTrue(!loaded, "forExercise parsed the walk's gait data on the caller's thread")
        }
    }

    // ---- exercise → move mapping

    private val exercises: List<JsonObject> by lazy {
        val dir = File(System.getProperty("kinetry.content") ?: "../../app/src/main/assets/content")
        Json.parseToJsonElement(File(dir, "exercises.json").readText()).jsonObject["exercises"]!!.jsonArray.map { it.jsonObject }
    }
    private fun exercise(id: String) = exercises.single { it["id"]!!.jsonPrimitive.content == id }
    private fun archetype(e: JsonObject): String? = (e["glyph"] as? JsonObject)?.get("archetype")?.jsonPrimitive?.content

    /**
     * Every shipped exercise gets a 3D move (and so the Drawing | 3D switch) exactly when its id has one or its archetype
     * is the squat family's; every M3 move plays for some exercise; every mapped id exists; a move that draws a
     * dumbbell plays only for an exercise that uses one; unknown ids get nothing.
     */
    @Test fun everyExerciseMapsToTheRightMoveOrToNone() {
        val fails = ArrayList<String>()
        val ids = exercises.map { it["id"]!!.jsonPrimitive.content }.toSet()
        for (id in Moves3d.EXERCISE_IDS) if (id !in ids) fails += "$id is not an exercise"
        val reached = HashSet<String>()
        var with = 0
        for (e in exercises) {
            val id = e["id"]!!.jsonPrimitive.content
            val a = archetype(e)
            val m = Moves3d.forExercise(id, a)
            val expected = id in Moves3d.EXERCISE_IDS || a in SquatClips.BY_ARCHETYPE.keys
            if ((m != null) != expected) fails += "$id (archetype $a): move ${m?.id}, expected ${if (expected) "one" else "none"}"
            if (m == null) continue
            with++
            reached += m.id
            val equipment = (e["equipment"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
            if (m.prop != Prop.NONE && "dumbbell" !in equipment) fails += "$id draws a dumbbell but uses $equipment"
            if (id in Moves3d.EXERCISE_IDS && Moves3d.forExercise(id, "squat") !== m) fails += "$id: an archetype overrides its own move"
        }
        for (m in Moves3d.M3) if (m.id !in reached) fails += "move ${m.id} plays for no exercise"
        for (id in listOf(null, "", "unknown_exercise", "PUSH_UP", "push_up ")) if (Moves3d.forExercise(id, null) != null) fails += "id '$id' gets a move"
        println("m3t mapping: $with of ${exercises.size} exercises play in 3D, ${reached.size} moves reached")
        if (with != 17) fails += "$with exercises in 3D, the report says 17"
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    /**
     * "Close-grip push-up" (diamond_push_up): its steps put the hands "under or just inside the shoulders"; the wrists
     * at the bottom stay at least 70 % of the shoulder joints' spacing apart.
     */
    @Test fun closeGripPushUpPutsTheHandsWhereItsStepsSay() {
        val steps = exercise("diamond_push_up")["steps"]!!.jsonArray.joinToString(" ") { it.jsonPrimitive.content }
        assertTrue("just inside the shoulders" in steps, steps)
        val fails = ArrayList<String>()
        for (sx in sexes) {
            val (mo, pose) = motionRun(sx)
            mo.evaluate(PushClips.CLOSE_GRIP, PushClips.CLOSE_GRIP.stillTime(), pose)
            val j = mo.joints
            fun dist(a: Int, b: Int) = sqrt((0..2).sumOf { (j[3 * a + it] - j[3 * b + it]).let { d -> d * d } })
            val r = dist(Motion3d.WRIST_L, Motion3d.WRIST_R) / dist(Motion3d.ARM_L, Motion3d.ARM_R)
            println("m3t close grip $sx: wrists ${"%.2f".format(r)} × shoulder spacing")
            if (r < 0.7) fails += "$sx: wrists only $r of the shoulder spacing apart"
        }
        assertTrue(fails.isEmpty(), fails.joinToString("\n"))
    }

    // ---- credit on every path that plays a gait clip

    /**
     * Exactly the gait moves carry a credit; the credit the view shows for them (packs P2: the content index's credit,
     * baked by tools/motion, EN and HI) carries its author, year, dataset and licence, and only they name it; full
     * screen takes the credit from the move; the 3D view is mounted only on the exercise screen (no other path plays a
     * gait move).
     */
    @Test fun theOnScreenCreditCarriesEveryCreditedMovesFacts() {
        val root = File(System.getProperty("kinetry.root") ?: "../..").absoluteFile
        val src = kotlinx.serialization.json.Json.parseToJsonElement(File(root, "tools/content/moves-src.json").readText()) as kotlinx.serialization.json.JsonObject
        fun s(e: kotlinx.serialization.json.JsonElement?) = (e as kotlinx.serialization.json.JsonPrimitive).content
        val credit = (src["credits"] as kotlinx.serialization.json.JsonArray).map { it as kotlinx.serialization.json.JsonObject }.single { s(it["id"]) == app.klabs.kinetry.motion.Bake.CREDIT_GAIT }
        val shown = listOf(s(credit["en"]), s(credit["hi"]))
        val creditOf = (src["moves"] as kotlinx.serialization.json.JsonArray).map { it as kotlinx.serialization.json.JsonObject }
            .associate { s(it["id"]) to (it["credit"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p !is kotlinx.serialization.json.JsonNull }?.content }
        for (m in Moves3d.M3 + SquatClips.BY_ARCHETYPE.values) {
            assertEquals(m is GaitMove, m.credit != null, "${m.id} credit ${m.credit}")
            assertEquals(if (m.credit != null) app.klabs.kinetry.motion.Bake.CREDIT_GAIT else null, creditOf[m.id], "${m.id}: the index names its credit")
            val c = m.credit ?: continue
            for (fact in listOf("Carter", "2024", "1341", "CC BY 4.0")) {
                assertTrue(fact in c, "${m.id}'s own credit lacks $fact: $c")
                for (t in shown) assertTrue(fact in t, "the shown credit lacks $fact: $t")
            }
        }
        val ui = File(root, "feature/human3d/src/main/kotlin/app/klabs/kinetry/human3d/Human3dUi.kt").readText()
        assertTrue("credit = creditText(ref)" in ui, "full screen takes the credit from the move")
        assertEquals(2, Regex("FullScreenViewer\\(").findAll(ui).count(), "one full-screen viewer, one call site")
        val callers = File(root, "app/src/main/java").walkTopDown().filter { it.extension == "kt" && "Human3dHeader(" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("ExerciseDetailScreen.kt"), callers, "the 3D view plays only on the exercise screen")
    }

    // ---- full screen at big text

    /**
     * Full screen at big text (screens/3d-m3/ui/86d-h3d-walk-full-big-text): chips, play row, hint and the 4-line credit
     * cover about 43 % of the view's height from the bottom. The camera must frame the body above them, so the bottom
     * inset it is given must hold; OrbitCamera clamps insets to 0.35, which leaves the feet behind the controls.
     */
    @Test fun bigTextFullScreenInsetIsNotClamped() {
        val cam = OrbitCamera()
        cam.insetTop = 0.07f
        cam.insetBottom = 0.43f
        assertEquals(0.43f, cam.insetBottom, 1e-6f)
    }

    /**
     * A fresh class loader over the test classpath (directories and jars, read as files) with only the JDK as parent,
     * so the gait moves' lazy data starts unloaded whatever ran before in this JVM.
     */
    private class IsolatedLoader : ClassLoader(getPlatformClassLoader()), AutoCloseable {
        private val entries = System.getProperty("java.class.path").split(File.pathSeparator).filter { it.isNotEmpty() }.map { File(it) }
        private val jars = entries.filter { it.isFile }.map { java.util.zip.ZipFile(it) }
        private fun bytes(name: String): ByteArray? {
            for (d in entries.filter { it.isDirectory }) File(d, name).takeIf { it.isFile }?.let { return it.readBytes() }
            for (z in jars) z.getEntry(name)?.let { e -> return z.getInputStream(e).use { it.readBytes() } }
            return null
        }
        override fun findClass(name: String): Class<*> {
            val b = bytes(name.replace('.', '/') + ".class") ?: throw ClassNotFoundException(name)
            return defineClass(name, b, 0, b.size)
        }
        override fun getResourceAsStream(name: String): java.io.InputStream? = bytes(name.removePrefix("/"))?.inputStream()
        override fun close() { for (z in jars) z.close() }
    }

    companion object {
        const val CONTACT_Y = M3MovesTest.CONTACT_Y
        const val TOUCH_Y = M3MovesTest.TOUCH_Y

        /** M3MovesTest's contact regions (bit index -> vertex ids). */
        fun regions(mesh: KMesh, frame: BodyFrame): Map<Int, IntArray> {
            val m = M3MovesTest::class.java.getDeclaredMethod("regions", KMesh::class.java, BodyFrame::class.java).also { it.isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            return m.invoke(M3MovesTest(), mesh, frame) as Map<Int, IntArray>
        }
    }
}
