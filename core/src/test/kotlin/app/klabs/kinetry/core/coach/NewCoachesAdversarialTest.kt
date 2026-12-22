package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.at
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Adversarial checks on the coaches for the new moves (review of wip/new-coaches): one coach watching
 * another move, 1.5–2% landmark noise, 15 fps and dropped frames, a dim or hidden side, legs alternating
 * rep by rep, and holds drifting out of the pose. The bugs these found are fixed (V-up leg lift, signed
 * crunch lift, side-lying leg raise noise, no "Chest up" face-on).
 */
class NewCoachesAdversarialTest {
    private class Move(val name: String, val view: GlyphView, val poses: String, val period: Long = 2000)
    private class CoachCase(val name: String, val make: () -> ExerciseCoach, val move: Move, val side: Side? = null)

    private val hinge = Move("single_leg_rdl", GlyphView.SIDE, "hinge")
    private val crunch = Move("crunch", GlyphView.SIDE, "crunch")
    private val reverseCrunch = Move("reverse_crunch", GlyphView.SIDE, "reverse_crunch")
    private val legRaise = Move("leg_raise", GlyphView.SIDE, "leg_raise")
    private val vUp = Move("v_up", GlyphView.SIDE, "v_up")
    private val donkey = Move("donkey_kick", GlyphView.SIDE, "donkey_kick", 1600)
    private val frontRaise = Move("front_raise", GlyphView.SIDE, "front_raise")
    private val sumo = Move("sumo_squat", GlyphView.FRONT, "squat_sumo")
    private val sideLunge = Move("side_lunge", GlyphView.FRONT, "lunge_lateral")
    private val sideLegRaise = Move("side_leg_raise", GlyphView.FRONT, "side_leg_raise", 1600)

    /** Moves of the older coaches, as things a new coach may see by mistake. */
    private val others = listOf(
        Move("squat", GlyphView.SIDE, "squat"), Move("push_up", GlyphView.SIDE, "push_up"),
        Move("lunge", GlyphView.SIDE, "lunge"), Move("glute_bridge", GlyphView.SIDE, "bridge"),
        Move("jumping_jack", GlyphView.FRONT, "jump_jack", 1000),
    )

    private val coaches = listOf(
        CoachCase("single_leg_rdl", { HingeCoach() }, hinge, Side.LEFT),
        CoachCase("crunch", { LyingCoreCoach(LyingMove.CRUNCH) }, crunch),
        CoachCase("reverse_crunch", { LyingCoreCoach(LyingMove.REVERSE_CRUNCH) }, reverseCrunch),
        CoachCase("leg_raise", { LyingCoreCoach(LyingMove.LEG_RAISE) }, legRaise),
        CoachCase("v_up", { LyingCoreCoach(LyingMove.V_UP) }, vUp),
        CoachCase("donkey_kick", { DonkeyKickCoach() }, donkey, Side.LEFT),
        CoachCase("front_raise", { FrontRaiseCoach() }, frontRaise),
        CoachCase("sumo_squat", { SumoSquatCoach() }, sumo),
        CoachCase("side_lunge", { SideLungeCoach() }, sideLunge, Side.RIGHT),
        CoachCase("side_leg_raise", { SideLegRaiseCoach() }, sideLegRaise, Side.RIGHT),
    )

    private fun coach(name: String) = coaches.first { it.name == name }

    private fun reps(
        view: GlyphView, a: GlyphPose, b: GlyphPose, period: Long, n: Int = 5, depth: Double = 0.95,
        fps: Int = 30, noise: Double = 0.003, seed: Int = 7, startMs: Long = 0,
        visibility: (Long) -> Float = { 0.95f },
    ): List<PoseFrame> = SyntheticPose(view, seed = seed).at(fps, startMs, 1000 + n * period + 1000, jitterFrac = noise, visibility = visibility) { t ->
        val l = t - startMs - 1000
        if (l < 0 || l >= n * period) a else GlyphPose.lerp(a, b, depth * cycle(l, period))
    }

    private fun reps(m: Move, n: Int = 5, fps: Int = 30, noise: Double = 0.003, seed: Int = 7, startMs: Long = 0): List<PoseFrame> {
        val (a, b) = archetypePoses(m.poses)
        return reps(m.view, a, b, m.period, n, fps = fps, noise = noise, seed = seed, startMs = startMs)
    }

    private fun run(c: ExerciseCoach, frames: List<PoseFrame>): List<CoachFrame> = frames.map(c::update)
    private fun cues(fr: List<CoachFrame>): Set<String> = fr.flatMap { f -> f.faults.map { it.key } + f.oneShots.map { it.key } }.toSet()

    // ---- One coach watching another move -------------------------------------------------------------

    /**
     * No new coach counts a rep for another move filmed the same way. A sumo squat coach watching a wide
     * squat is the one exception (it is a sumo squat).
     */
    @Test fun noCoachCountsAnotherMove() {
        val moves = coaches.map { it.move } + others
        for (c in coaches) for (m in moves) {
            if (m.view != c.move.view || m === c.move) continue
            for (fps in listOf(30, 15)) {
                val last = run(c.make(), reps(m, fps = fps)).last()
                assertEquals(0, last.reps, "${c.name} coach watching ${m.name} at $fps fps (no-reps ${last.noReps})")
            }
        }
    }

    /** The lying coaches watching each other never count; a crunch coach watching leg raises sees nothing at all. */
    @Test fun crunchCoachIgnoresLegRaisesAndLegRaiseCoachIgnoresCrunches() {
        val a = run(LyingCoreCoach(LyingMove.CRUNCH), reps(legRaise)).last()
        assertEquals(0 to 0, a.reps to a.noReps, "crunch coach watching leg raises")
        val b = run(LyingCoreCoach(LyingMove.LEG_RAISE), reps(crunch)).last()
        assertEquals(0 to 0, b.reps to b.noReps, "leg raise coach watching crunches")
        val c = run(LyingCoreCoach(LyingMove.REVERSE_CRUNCH), reps(legRaise)).last()
        assertEquals(0, c.reps, "reverse crunch coach watching leg raises")
    }

    @Test fun crunchCoachGivesNoNoRepsForGluteBridges() {
        val last = run(LyingCoreCoach(LyingMove.CRUNCH), reps(others.first { it.name == "glute_bridge" })).last()
        assertEquals(0 to 0, last.reps to last.noReps)
    }

    /** Glute bridges (feet on the floor, hips up) give the leg raise and V-up coaches nothing: the legs never lift. */
    @Test fun legRaiseAndVUpCoachesIgnoreGluteBridges() {
        val bridge = others.first { it.name == "glute_bridge" }
        for (move in listOf(LyingMove.LEG_RAISE, LyingMove.V_UP)) for (fps in listOf(30, 15)) {
            val last = run(LyingCoreCoach(move), reps(bridge, fps = fps)).last()
            assertEquals(0 to 0, last.reps to last.noReps, "$move at $fps fps")
        }
    }

    /** A straight-legged sit-up (torso to upright, legs flat on the floor) is not a V-up. */
    @Test fun straightLegSitUpIsNotAVUp() {
        val (flat, _) = archetypePoses("v_up")
        // At the top of a sit-up the torso leans a little forward over the legs (hip angle about 75°).
        val sitUp = flat.copy(torso = 15.0, lShoulder = 60.0, rShoulder = 60.0, lHip = 105.0, rHip = 105.0)
        val last = run(LyingCoreCoach(LyingMove.V_UP), reps(GlyphView.SIDE, flat, sitUp, 2000)).last()
        assertEquals(0, last.reps)
    }

    /** After a V-up set the user stands up and sits on a chair a few times, staying in the picture. */
    @Test fun sittingOnAChairAfterAVUpSetCountsNothing() {
        val coach = LyingCoreCoach(LyingMove.V_UP)
        val set = reps(vUp, n = 3)
        val end = set.last().timestampMs
        val stand = archetypePoses("stand")[0]
        // Sitting down and standing up, the torso leans forward over the knees (hip angle about 70°).
        val chair = GlyphPose.sym(torso = 35.0, shoulder = 20.0, hip = 110.0, knee = 90.0)
        val after = reps(GlyphView.SIDE, stand, chair, 2500, n = 3, startMs = end + 100)
        val last = run(coach, set + after).last()
        assertEquals(3, last.reps, "no-reps ${last.noReps}")
    }

    @Test fun singleLegRdlIgnoresAHighKneeMarchAndAStepUp() {
        val stand = archetypePoses("stand")[0]
        val march = run(HingeCoach(), reps(GlyphView.SIDE, stand, stand.copy(lHip = 100.0, lKnee = 100.0), 1200, n = 6)).last()
        assertEquals(0 to 0, march.reps to march.noReps, "march")
        // Reaching down to the floor with one foot lifted a little (a toe tap) and the torso upright.
        val tap = run(HingeCoach(), reps(GlyphView.SIDE, stand, stand.copy(torso = 15.0, lHip = 60.0, lKnee = 60.0, rHip = -20.0), 1600)).last()
        assertEquals(0, tap.reps, "toe tap")
    }

    /** Single-leg RDL with the far foot hidden (ankle visibility 0.1): counts on the hinge alone, not dropped silently. */
    @Test fun singleLegRdlCountsWithTheFarAnkleHidden() {
        val farAnkle = intArrayOf(28, 30, 32)
        for (fps in listOf(30, 15)) {
            val frames = reps(hinge, fps = fps).map { FrameOps.visibility(it, farAnkle, 0.1f) }
            val last = run(HingeCoach(), frames).last()
            assertEquals(5, last.reps, "$fps fps (no-reps ${last.noReps})")
        }
        // With the far ankle hidden, a squat (standing knee deeply bent) is still not an RDL.
        val stand = archetypePoses("stand")[0]
        val squat = archetypePoses("squat")[1]
        val frames = reps(GlyphView.SIDE, stand, squat, 2000).map { FrameOps.visibility(it, farAnkle, 0.1f) }
        assertEquals(0, run(HingeCoach(), frames).last().reps, "squat with the far ankle hidden")
    }

    // ---- Noise, frame rate and dropped frames --------------------------------------------------------

    @Test fun cleanRepsCountWithOneAndAHalfPercentNoise() {
        for (c in coaches) {
            if (c.name == "side_leg_raise") continue // see sideLegRaiseWithOneAndAHalfPercentNoise
            for (fps in listOf(30, 15)) for (seed in 1..3) {
                val last = run(c.make(), reps(c.move, fps = fps, noise = 0.015, seed = seed)).last()
                assertEquals(5 to 0, last.reps to last.noReps, "${c.name} $fps fps seed $seed")
            }
        }
    }

    @Test fun sideLegRaiseWithOneAndAHalfPercentNoise() {
        val c = coach("side_leg_raise")
        for (fps in listOf(30, 15)) for (seed in 1..3) {
            val last = run(c.make(), reps(c.move, fps = fps, noise = 0.015, seed = seed)).last()
            assertEquals(5 to 0, last.reps to last.noReps, "$fps fps seed $seed")
        }
    }

    /** At 2% noise a rep may be lost, but no coach counts more reps than were done. */
    @Test fun twoPercentNoiseNeverOverCounts() {
        for (c in coaches) for (fps in listOf(30, 15)) for (seed in 1..3) {
            val last = run(c.make(), reps(c.move, fps = fps, noise = 0.02, seed = seed)).last()
            assertTrue(last.reps <= 5, "${c.name} $fps fps seed $seed: ${last.reps} reps")
            if (c.name != "side_leg_raise") assertTrue(last.reps >= 4, "${c.name} $fps fps seed $seed: ${last.reps} reps")
        }
    }

    @Test fun lyingOrKneelingStillWithTwoPercentNoiseCountsNothing() {
        for (c in coaches) {
            if (c.name == "side_leg_raise") continue // see sideLegRaiseLyingStillWithTwoPercentNoise
            val top = archetypePoses(c.move.poses)[0]
            for (fps in listOf(30, 15)) {
                val frames = SyntheticPose(c.move.view, seed = 9).at(fps, 0, 10_000, jitterFrac = 0.02) { top }
                val last = run(c.make(), frames).last()
                assertEquals(0 to 0, last.reps to last.noReps, "${c.name} still at $fps fps")
            }
        }
    }

    @Test fun sideLegRaiseLyingStillWithTwoPercentNoise() {
        val top = archetypePoses("side_leg_raise")[0]
        for (seed in 1..3) {
            val frames = SyntheticPose(GlyphView.FRONT, seed = seed).at(30, 0, 10_000, jitterFrac = 0.02) { top }
            val last = run(SideLegRaiseCoach(), frames).last()
            assertEquals(0 to 0, last.reps to last.noReps, "seed $seed")
        }
    }

    @Test fun tenPercentDroppedFramesAt15FpsStillCount() {
        for (c in coaches) for (seed in 1..2) {
            val frames = FrameOps.drop(reps(c.move, fps = 15, noise = 0.005), 0.1, seed)
            val last = run(c.make(), frames).last()
            assertEquals(5, last.reps, "${c.name} seed $seed (no-reps ${last.noReps})")
        }
    }

    // ---- Partial visibility --------------------------------------------------------------------------

    /** Side view: the far side dim (visibility 0.3, as MediaPipe reports a hidden leg) still counts. */
    @Test fun sideViewCoachesCountWithTheFarSideDim() {
        for (c in coaches.filter { it.move.view == GlyphView.SIDE }) {
            val dim = reps(c.move).map { FrameOps.visibility(it, FrameOps.RIGHT_BODY, 0.3f) }
            val last = run(c.make(), dim).last()
            assertEquals(5, last.reps, "${c.name} far side dim (no-reps ${last.noReps})")
        }
    }

    /** A 1.5 s dropout (person not detected) mid-set never adds reps, and counting resumes. */
    @Test fun aDropoutMidSetNeverAddsReps() {
        for (c in coaches) {
            val frames = reps(c.move, n = 6).map {
                val l = it.timestampMs - 1000
                if (l >= 2 * c.move.period + c.move.period / 4 && l < 2 * c.move.period + c.move.period / 4 + 1500) PoseFrame(it.timestampMs, emptyList(), it.width, it.height) else it
            }
            val last = run(c.make(), frames).last()
            assertTrue(last.reps in 4..6, "${c.name}: ${last.reps} reps after a dropout")
        }
    }

    /** A front raise filmed with the legs out of the picture (seated or close to the phone) still counts. */
    @Test fun frontRaiseCountsWithTheLegsHidden() {
        val legs = intArrayOf(25, 26, 27, 28, 29, 30, 31, 32)
        val frames = reps(frontRaise).map { FrameOps.visibility(it, legs, 0.05f) }
        assertEquals(5, run(FrontRaiseCoach(), frames).last().reps)
    }

    // ---- Legs alternating rep by rep -----------------------------------------------------------------

    private fun alternating(view: GlyphView, top: GlyphPose, l: GlyphPose, r: GlyphPose, period: Long, n: Int = 6, fps: Int = 30): List<PoseFrame> =
        SyntheticPose(view, seed = 11).at(fps, 0, 1000 + n * period + 1000, jitterFrac = 0.005) { t ->
            val k = t - 1000
            if (k < 0 || k >= n * period) top else GlyphPose.lerp(top, if ((k / period) % 2 == 0L) l else r, 0.95 * cycle(k, period))
        }

    @Test fun singleLegRdlAlternatingLegsTalliesEachLeg() {
        val (a, b) = archetypePoses("hinge")
        val right = b.copy(lHip = 0.0, lKnee = 0.0, rHip = 75.0, rKnee = 15.0)
        for (fps in listOf(30, 15)) {
            val last = run(HingeCoach(), alternating(GlyphView.SIDE, a, b, right, 2000, fps = fps)).last()
            assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), last.repsBySide, "$fps fps")
        }
    }

    @Test fun sideLungeAlternatingLegsTalliesEachLeg() {
        val (a, b) = archetypePoses("lunge_lateral")
        for (fps in listOf(30, 15)) {
            val last = run(SideLungeCoach(), alternating(GlyphView.FRONT, a, b, b.mirrored(), 2000, fps = fps)).last()
            assertEquals(mapOf(Side.RIGHT to 3, Side.LEFT to 3), last.repsBySide, "$fps fps")
        }
    }

    @Test fun donkeyKickAlternatingLegsTalliesEachLeg() {
        val (a, b) = archetypePoses("donkey_kick")
        val right = b.copy(lHip = 90.0, lKnee = 90.0, rHip = 2.0, rKnee = 94.0)
        for (fps in listOf(30, 15)) {
            val last = run(DonkeyKickCoach(), alternating(GlyphView.SIDE, a, b, right, 1600, fps = fps)).last()
            assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), last.repsBySide, "$fps fps")
        }
    }

    // ---- Front-view posture cues ---------------------------------------------------------------------

    /**
     * Face-on, a forward lean of the chest doesn't show (torso lean only sees a sideways tilt), so neither
     * front-view coach promises or gives "Chest up".
     */
    @Test fun frontViewCoachesNeitherListNorGiveChestUp() {
        for (id in listOf("sumo_squat", "side_lunge")) {
            val spec = TestContent.repo.exercises.mapNotNull { it.camera }.first { it.id == id }
            assertTrue(CueKey.CHEST_UP !in Coaches.checks(spec), "$id lists Chest up")
        }
        val (a, b) = archetypePoses("squat_sumo")
        val sumoFr = run(SumoSquatCoach(), reps(GlyphView.FRONT, a, b.copy(torso = 40.0), 2000, n = 3))
        assertTrue(CueKey.CHEST_UP.key !in cues(sumoFr), "${cues(sumoFr)}")
        val (c, d) = archetypePoses("lunge_lateral")
        val lungeFr = run(SideLungeCoach(), reps(GlyphView.FRONT, c, d.copy(torso = 50.0), 2000, n = 3))
        assertTrue(CueKey.CHEST_UP.key !in cues(lungeFr), "${cues(lungeFr)}")
    }

    /** Caving knees are still cued on the way down when the set ends up leaning (the cue fires before the lean passes 30°). */
    @Test fun sumoSquatCavingKneesAreCuedWhileLeaning() {
        val (a, b) = archetypePoses("squat_sumo_caving")
        val fr = run(SumoSquatCoach(), reps(GlyphView.FRONT, a, b.copy(torso = 40.0), 2000, n = 3))
        assertTrue(CueKey.KNEES_OUT.key in cues(fr), "${cues(fr)}")
    }

    // ---- Holds drifting out --------------------------------------------------------------------------

    private fun holdDrift(id: String, out: (GlyphPose) -> GlyphPose): Double {
        val e = TestContent.repo.exercise(id)!!
        val pose = Archetypes.forRef(e.glyph)!!.poses.last()
        val away = out(pose)
        val frames = SyntheticPose(GlyphView.SIDE, seed = 6).at(30, 0, 10_000, jitterFrac = 0.005) { t ->
            when {
                t < 4000 -> pose
                t < 5000 -> GlyphPose.lerp(pose, away, (t - 4000) / 1000.0)
                else -> away
            }
        }
        val s = CoachSession(Coaches.create(e.camera!!))
        frames.forEach(s::update)
        return s.summary().holdSeconds
    }

    @Test fun holdsStopCountingWhenTheyDriftOut() {
        // Thunderbolt: rising up off the heels to a tall kneel.
        val tb = holdDrift("thunderbolt_pose") { it.copy(lHip = 0.0, rHip = 0.0, lKnee = -90.0, rKnee = -90.0) }
        assertTrue(tb in 3.0..5.5, "thunderbolt held $tb s")
        // Raised leg pose: legs lowered to the floor.
        val rl = holdDrift("raised_leg_pose") { it.copy(lHip = 0.0, rHip = 0.0) }
        assertTrue(rl in 3.0..5.5, "raised leg held $rl s")
        // Reverse tabletop: hips sagging toward the floor.
        val rt = holdDrift("reverse_tabletop") { it.copy(lHip = 45.0, rHip = 45.0) }
        assertTrue(rt in 3.0..5.5, "reverse tabletop held $rt s")
    }
}
