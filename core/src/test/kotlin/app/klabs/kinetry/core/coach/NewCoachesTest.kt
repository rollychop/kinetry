package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.at
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The coaches added for the new moves (docs/missing-workouts.md#camera-candidates), on synthetic frames:
 * clean reps count at 30 and 15 fps and with 1% landmark noise, shallow reps are no-reps with a reason and
 * a cue, standing and walking count nothing, and one-sided moves tally each side.
 */
class NewCoachesTest {
    /** One rep coach under test: its poses (top, bottom), view and the cue a shallow rep gets. */
    private class Case(
        val name: String,
        val make: () -> ExerciseCoach,
        val view: GlyphView,
        val poses: String,
        val shallowDepth: Double,
        val shallowCue: CueKey,
        /** The side a clean set is tallied to, for one-sided moves. */
        val side: Side? = null,
        val period: Long = 1600,
    )

    private val cases = listOf(
        Case("single_leg_rdl", { HingeCoach() }, GlyphView.SIDE, "hinge", 0.6, CueKey.HINGE_LOWER, Side.LEFT, period = 2000),
        Case("crunch", { LyingCoreCoach(LyingMove.CRUNCH) }, GlyphView.SIDE, "crunch", 0.6, CueKey.CURL_HIGHER),
        Case("reverse_crunch", { LyingCoreCoach(LyingMove.REVERSE_CRUNCH) }, GlyphView.SIDE, "reverse_crunch", 0.5, CueKey.KNEES_TO_CHEST),
        Case("leg_raise", { LyingCoreCoach(LyingMove.LEG_RAISE) }, GlyphView.SIDE, "leg_raise", 0.5, CueKey.LEGS_HIGHER, period = 2000),
        Case("v_up", { LyingCoreCoach(LyingMove.V_UP) }, GlyphView.SIDE, "v_up", 0.5, CueKey.REACH_SHINS, period = 2000),
        Case("donkey_kick", { DonkeyKickCoach() }, GlyphView.SIDE, "donkey_kick", 0.5, CueKey.KICK_HIGHER, Side.LEFT),
        Case("front_raise", { FrontRaiseCoach() }, GlyphView.SIDE, "front_raise", 0.5, CueKey.RAISE_HIGHER, period = 2000),
        Case("sumo_squat", { SumoSquatCoach() }, GlyphView.FRONT, "squat_sumo", 0.65, CueKey.GO_LOWER, period = 2000),
        Case("side_lunge", { SideLungeCoach() }, GlyphView.FRONT, "lunge_lateral", 0.55, CueKey.GO_LOWER, Side.RIGHT, period = 2000),
        Case("side_leg_raise", { SideLegRaiseCoach() }, GlyphView.FRONT, "side_leg_raise", 0.5, CueKey.LEG_HIGHER, Side.RIGHT),
    )

    private class Run(val frames: List<CoachFrame>, val coach: ExerciseCoach) {
        val last get() = frames.last()
        val reps get() = last.reps
        val noReps get() = last.noReps
        val cues: Set<String> get() = frames.flatMap { f -> f.faults.map { it.key } + f.oneShots.map { it.key } }.toSet()
        val reasons: Map<NoRepReason?, Int> get() = coach.traces().filter { !it.counted }.groupingBy { it.reason }.eachCount()
    }

    private fun run(coach: ExerciseCoach, frames: List<PoseFrame>) = Run(frames.map(coach::update), coach)

    /** [n] cosine reps to [depth] of the way to the bottom pose, after and before 1 s at the top. */
    private fun reps(
        c: Case, n: Int = 5, depth: Double = 0.95, fps: Int = 30, noise: Double = 0.003, seed: Int = 7,
        poses: Pair<GlyphPose, GlyphPose> = archetypePoses(c.poses).let { it[0] to it[1] },
    ): List<PoseFrame> {
        val (a, b) = poses
        return SyntheticPose(c.view, seed = seed).at(fps, 0, 1000 + n * c.period + 1000, jitterFrac = noise) { t ->
            val l = t - 1000
            if (l < 0 || l >= n * c.period) a else GlyphPose.lerp(a, b, depth * cycle(l, c.period))
        }
    }

    /** 6 s walking past side-on: legs and arms swing, knees bend in the swing. */
    private fun walking(view: GlyphView, fps: Int = 30, seed: Int = 3): List<PoseFrame> =
        SyntheticPose(view, seed = seed).at(fps, 0, 6000, jitterFrac = 0.003) { t ->
            val s = sin(2 * PI * t / 1100.0)
            GlyphPose(
                torso = 4.0, lShoulder = -25 * s, rShoulder = 25 * s, lElbow = 15.0, rElbow = 15.0,
                lHip = 25 * s, rHip = -25 * s, lKnee = 35 * maxOf(0.0, -s) + 5, rKnee = 35 * maxOf(0.0, s) + 5,
            )
        }

    /** 3 s standing still, then 4 s walking toward the camera (the figure grows). */
    private fun standThenApproach(view: GlyphView, fps: Int = 30): List<PoseFrame> {
        val gen = SyntheticPose(view, seed = 5)
        val stand = archetypePoses("stand")[0]
        val still = gen.at(fps, 0, 3000, jitterFrac = 0.003) { stand }
        val walk = gen.at(fps, 3000, 4000, jitterFrac = 0.003) { t ->
            val s = sin(2 * PI * t / 1000.0)
            stand.copy(lHip = 3 + 8 * s, rHip = 3 - 8 * s, lKnee = 10 * maxOf(0.0, s), rKnee = 10 * maxOf(0.0, -s))
        }.map { FrameOps.scale(it, 0.75 + 0.5 * (it.timestampMs - 3000) / 4000.0) }
        return still + walk
    }

    @Test fun cleanRepsCountAt30And15Fps() {
        for (c in cases) for (fps in listOf(30, 15)) {
            val r = run(c.make(), reps(c, fps = fps))
            assertEquals(5, r.reps, "${c.name} at $fps fps: reps (no-reps ${r.reasons})")
            assertEquals(0, r.noReps, "${c.name} at $fps fps: no-reps ${r.reasons}")
            if (c.side != null) assertEquals(mapOf(c.side to 5), r.last.repsBySide, "${c.name} at $fps fps: side")
        }
    }

    @Test fun cleanRepsCountWithOnePercentNoise() {
        for (c in cases) for (seed in listOf(1, 2, 3)) {
            val r = run(c.make(), reps(c, noise = 0.01, seed = seed))
            assertEquals(5, r.reps, "${c.name} seed $seed: reps (no-reps ${r.reasons})")
            assertEquals(0, r.noReps, "${c.name} seed $seed: no-reps ${r.reasons}")
        }
    }

    @Test fun shallowRepsAreNoRepsWithAReasonAndACue() {
        for (c in cases) {
            val r = run(c.make(), reps(c, n = 3, depth = c.shallowDepth))
            assertEquals(0, r.reps, "${c.name}: reps")
            assertEquals(3, r.noReps, "${c.name}: no-reps")
            assertEquals(mapOf<NoRepReason?, Int>(NoRepReason.DEPTH to 3), r.reasons, c.name)
            assertTrue(c.shallowCue.key in r.cues, "${c.name}: ${r.cues}")
        }
    }

    @Test fun standingAndWalkingCountNothing() {
        for (c in cases) for (fps in listOf(30, 15)) {
            for ((label, frames) in listOf("walking" to walking(c.view, fps), "stand and approach" to standThenApproach(c.view, fps))) {
                val r = run(c.make(), frames)
                assertEquals(0 to 0, r.reps to r.noReps, "${c.name} $label at $fps fps")
            }
        }
    }

    @Test fun oneSidedMovesTallyEachSideTurnedRoundOrMirrored() {
        for (c in cases.filter { it.side != null }) {
            val frames = reps(c)
            // Side view: the person turned round; front view: the other leg (a mirror image).
            val other = if (c.view == GlyphView.SIDE) frames.map(FrameOps::turnAround)
            else reps(c, poses = archetypePoses(c.poses).let { it[0].mirrored() to it[1].mirrored() })
            val r = run(c.make(), other)
            assertEquals(mapOf(c.side!!.other to 5), r.last.repsBySide, "${c.name} other side")
            // Both sides in one set: 3 one way, then 3 the other.
            val both = c.make()
            val first = reps(c, n = 3)
            val second = other.filter { it.timestampMs < 1000 + 3 * c.period + 1000 }.map { it.copy(timestampMs = it.timestampMs + 20_000) }
            val rb = run(both, first + second)
            assertEquals(mapOf(c.side to 3, c.side.other to 3), rb.last.repsBySide, "${c.name} both sides")
        }
    }

    // ---- Coach-specific checks ----------------------------------------------------------------------

    private fun case(name: String) = cases.first { it.name == name }

    @Test fun singleLegRdlIgnoresATwoFootedBendAndCountsOnTheFarLeg() {
        val c = case("single_leg_rdl")
        val bend = run(HingeCoach(), reps(c, poses = archetypePoses("bend").let { it[0] to it[1] }))
        assertEquals(0 to 0, bend.reps to bend.noReps, "two-footed bend")
        // Standing on the far (right) leg, the near leg reaching back.
        val (a, b) = archetypePoses("hinge")
        val far = b.copy(lHip = 0.0, lKnee = 0.0, rHip = 75.0, rKnee = 15.0)
        val r = run(HingeCoach(), reps(c, poses = a to far))
        assertEquals(5, r.reps)
        assertEquals(mapOf(Side.RIGHT to 5), r.last.repsBySide)
        // Squatting down on the standing leg instead of hinging: counted, with the hinge cue.
        val squatty = b.copy(torso = 55.0, lHip = 95.0, lKnee = 80.0, rHip = -10.0)
        val sq = run(HingeCoach(), reps(c, poses = a to squatty, n = 3))
        assertEquals(3, sq.reps, "squatting reps ${sq.reasons}")
        assertTrue(CueKey.HINGE_HIPS.key in sq.cues, "${sq.cues}")
    }

    @Test fun crunchRisingToASitUpGetsTheShoulderCue() {
        val c = case("crunch")
        val (a, _) = archetypePoses("crunch")
        val situp = a.copy(torso = -10.0, lHip = 130.0, rHip = 130.0)
        val r = run(LyingCoreCoach(LyingMove.CRUNCH), reps(c, n = 3, poses = a to situp))
        assertEquals(3, r.reps)
        assertTrue(CueKey.SHOULDERS_ONLY.key in r.cues, "${r.cues}")
    }

    @Test fun legRaiseWithBentKneesIsCuedAndLyingIsRequired() {
        val c = case("leg_raise")
        val (a, b) = archetypePoses("leg_raise")
        val r = run(LyingCoreCoach(LyingMove.LEG_RAISE), reps(c, n = 3, poses = a to b.copy(lKnee = 70.0, rKnee = 70.0)))
        assertTrue(CueKey.LEGS_STRAIGHT.key in r.cues, "${r.cues}")
        // Standing and raising one knee (a march) never counts: not lying down.
        val march = run(LyingCoreCoach(LyingMove.LEG_RAISE), reps(c, poses = GlyphPose() to GlyphPose(lHip = 90.0, lKnee = 90.0)))
        assertEquals(0 to 0, march.reps to march.noReps)
    }

    @Test fun donkeyKickPastTheLineIsCuedAsArching() {
        val c = case("donkey_kick")
        val (a, b) = archetypePoses("donkey_kick")
        val r = run(DonkeyKickCoach(), reps(c, n = 3, poses = a to b.copy(lHip = -25.0)))
        assertEquals(3, r.reps)
        assertTrue(CueKey.DONT_ARCH.key in r.cues, "${r.cues}")
        // Standing and kicking a leg back: not on all fours, never counted.
        val stand = run(DonkeyKickCoach(), reps(c, poses = GlyphPose() to GlyphPose(lHip = -40.0, lKnee = 90.0)))
        assertEquals(0 to 0, stand.reps to stand.noReps)
    }

    @Test fun frontRaiseTooHighOrLeaningBackIsCued() {
        val c = case("front_raise")
        val (a, b) = archetypePoses("front_raise")
        val high = run(FrontRaiseCoach(), reps(c, n = 3, poses = a to b.copy(lShoulder = 150.0, rShoulder = 150.0)))
        assertEquals(3, high.reps)
        assertTrue(CueKey.STOP_AT_SHOULDER.key in high.cues, "${high.cues}")
        val lean = run(FrontRaiseCoach(), reps(c, n = 3, poses = a to b.copy(torso = -22.0)))
        assertTrue(CueKey.NO_LEAN_BACK.key in lean.cues, "${lean.cues}")
    }

    @Test fun sumoSquatNeedsAWideStanceAndCuesCavingKnees() {
        val c = case("sumo_squat")
        val caving = run(SumoSquatCoach(), reps(c, n = 3, poses = archetypePoses("squat_sumo_caving").let { it[0] to it[1] }))
        assertEquals(3, caving.reps)
        assertTrue(CueKey.KNEES_OUT.key in caving.cues, "${caving.cues}")
        val clean = run(SumoSquatCoach(), reps(c, n = 3))
        assertTrue(CueKey.KNEES_OUT.key !in clean.cues, "${clean.cues}")
        // Feet together (an ordinary squat stance): not set up for a sumo squat.
        val narrow = run(SumoSquatCoach(), reps(c, poses = GlyphPose.sym(shoulder = -8.0, hip = 2.0) to GlyphPose.sym(shoulder = -8.0, hip = 50.0, knee = 76.0)))
        assertEquals(0 to 0, narrow.reps to narrow.noReps)
    }

    @Test fun sideLungeIgnoresAWideSquatAndCuesABentOtherLeg() {
        val c = case("side_lunge")
        val squat = run(SideLungeCoach(), reps(c, poses = archetypePoses("wide_squat").let { it[0] to it[1] }))
        assertEquals(0 to 0, squat.reps to squat.noReps, "wide squat")
        val (a, b) = archetypePoses("lunge_lateral")
        val bent = run(SideLungeCoach(), reps(c, n = 3, poses = a to b.copy(lKnee = 40.0)))
        assertEquals(3, bent.reps, "bent other leg ${bent.reasons}")
        assertTrue(CueKey.OTHER_LEG_STRAIGHT.key in bent.cues, "${bent.cues}")
    }

    @Test fun sideLegRaiseCuesABentLegAndNeedsLyingDown() {
        val c = case("side_leg_raise")
        val (a, b) = archetypePoses("side_leg_raise")
        val bent = run(SideLegRaiseCoach(), reps(c, n = 3, poses = a to b.copy(rKnee = 70.0)))
        assertTrue(CueKey.LEGS_STRAIGHT.key in bent.cues, "${bent.cues}")
        // Standing and lifting a leg out to the side (front view): not lying, never counted.
        val stand = run(SideLegRaiseCoach(), reps(c, poses = GlyphPose.sym(shoulder = 10.0) to GlyphPose(lShoulder = 10.0, rShoulder = 10.0, rHip = 45.0)))
        assertEquals(0 to 0, stand.reps to stand.noReps)
    }

    @Test fun jumpLungeCountsEachLandingOnAlternateLegs() {
        val left = GlyphPose(torso = 5.0, lShoulder = 15.0, lElbow = 15.0, lHip = 95.0, lKnee = 90.0, rShoulder = -10.0, rElbow = 10.0, rHip = -10.0, rKnee = 80.0)
        val right = GlyphPose(torso = 5.0, rShoulder = 15.0, rElbow = 15.0, rHip = 95.0, rKnee = 90.0, lShoulder = -10.0, lElbow = 10.0, lHip = -10.0, lKnee = 80.0)
        val airLong = GlyphPose(torso = 3.0, lShoulder = 60.0, rShoulder = 60.0, lHip = 20.0, lKnee = 12.0, rHip = -15.0, rKnee = 12.0, lift = 0.08)
        val stand = archetypePoses("stand")[0]
        val n = 6
        val period = 1100L
        // Legs long in the air (knees 168°), and a lower jump with the knees at 155°, which never reaches the
        // plain lunge's 160° rest (only 5° past the jump rest for ~100 ms, so at 30 fps with light noise only).
        for (airKnee in listOf(12.0, 25.0)) for (fps in listOf(30, 15)) for (noise in listOf(0.003, 0.01)) {
            if (airKnee > 20 && (noise > 0.005 || fps < 30)) continue
            val air = airLong.copy(lKnee = airKnee, rKnee = airKnee)
            val frames = SyntheticPose(GlyphView.SIDE, seed = 4).at(fps, 0, 1000 + n * period + 1500, jitterFrac = noise) { t ->
                val l = t - 1000
                when {
                    l < 0 -> left
                    l >= n * period -> if (l < n * period + 400) GlyphPose.lerp(if (n % 2 == 0) left else right, stand, (l - n * period) / 400.0) else stand
                    else -> {
                        val rep = (l / period).toInt()
                        val from = if (rep % 2 == 0) left else right
                        val to = if (rep % 2 == 0) right else left
                        val p = (l % period).toDouble() / period
                        // Sink and hold the lunge, jump (40%–75% of the period, legs long for ~100 ms in the air),
                        // land in the other lunge.
                        when {
                            p < 0.4 -> from
                            p < 0.52 -> GlyphPose.lerp(from, air, (p - 0.4) / 0.12)
                            p < 0.62 -> air
                            p < 0.75 -> GlyphPose.lerp(air, to, (p - 0.62) / 0.13)
                            else -> to
                        }
                    }
                }
            }
            val r = run(LungeCoach(jump = true), frames)
            assertEquals(n, r.reps, "jump lunge air knee $airKnee, $fps fps, noise $noise (no-reps ${r.reasons})")
            assertEquals(0, r.noReps, "jump lunge $fps fps noise $noise")
            val bySide = r.last.repsBySide
            assertEquals(n, bySide.values.sum(), "$bySide")
            assertTrue(bySide.size == 2 && abs((bySide[Side.LEFT] ?: 0) - (bySide[Side.RIGHT] ?: 0)) <= 1, "alternating legs $bySide")
            if (airKnee > 20) assertTrue(run(LungeCoach(), frames).reps <= 1, "plain lunge counts (almost) none")
        }
    }

    // ---- Registry and content ----------------------------------------------------------------------

    @Test fun everyNewMoveHasACoachFromItsContentSpec() {
        val expected = mapOf(
            "decline_push_up" to PushUpCoach::class, "jump_lunge" to LungeCoach::class, "single_leg_rdl" to HingeCoach::class,
            "crunch" to LyingCoreCoach::class, "reverse_crunch" to LyingCoreCoach::class, "lying_leg_raise" to LyingCoreCoach::class,
            "v_up" to LyingCoreCoach::class, "donkey_kick" to DonkeyKickCoach::class, "front_raise" to FrontRaiseCoach::class,
            "sumo_squat" to SumoSquatCoach::class, "lateral_lunge" to SideLungeCoach::class, "side_lying_leg_raise" to SideLegRaiseCoach::class,
            "thunderbolt_pose" to PoseHoldCoach::class, "reverse_tabletop" to PoseHoldCoach::class, "raised_leg_pose" to PoseHoldCoach::class,
        )
        for ((id, cls) in expected) {
            val spec = TestContent.repo.exercise(id)!!.camera!!
            assertTrue(Coaches.supports(spec), "$id: ${Coaches.problems(spec)}")
            val coach = Coaches.create(spec)
            assertEquals(cls, coach::class, id)
            assertEquals(spec.view, coach.view, id)
            assertEquals(spec.kind, coach.kind, id)
            assertTrue(coach.keyLabel in setOf("KNEE", "HIP", "ELBOW", "SHOULDER", "TORSO"), "$id ${coach.keyLabel}")
        }
        assertEquals(CameraView.FRONT, Coaches.create(TestContent.repo.exercise("lateral_lunge")!!.camera!!).view)
    }

    @Test fun everyBuiltInRepCoachListsItsChecksAndChartRange() {
        for (e in TestContent.repo.cameraExercises()) {
            val spec = e.camera!!
            if (spec.id !in Coaches.BUILT_IN) continue
            assertTrue(Coaches.checks(spec).isNotEmpty(), "${e.id}: no checks")
            if (spec.kind == CameraKind.REPS) {
                val (top, target) = Coaches.repRange(spec.id) ?: error("${e.id}: no chart range")
                assertTrue(top != target, e.id)
            }
            // Every cue a coach can give is on its checks list (the exercise page's "What the camera checks").
        }
        assertEquals(null, Coaches.repRange("plank"))
        assertEquals(null, Coaches.repRange("tree_pose"))
    }

    @Test fun theNewHoldsAreHeldInTheirStickFigurePoses() {
        for (id in listOf("thunderbolt_pose", "reverse_tabletop", "raised_leg_pose")) {
            val e = TestContent.repo.exercise(id)!!
            val pose = app.klabs.kinetry.core.glyph.Archetypes.forRef(e.glyph)!!.poses.last()
            for (noise in listOf(0.003, 0.01)) {
                val frames = SyntheticPose(GlyphView.SIDE, seed = 2).at(30, 0, 5000, jitterFrac = noise) { pose }
                val s = CoachSession(Coaches.create(e.camera!!))
                frames.forEach(s::update)
                assertTrue(s.summary().holdSeconds >= 4.0, "$id noise $noise held ${s.summary().holdSeconds}")
                // Turned round (the other side nearer the camera) it is the same pose.
                val t = CoachSession(Coaches.create(e.camera!!))
                frames.map(FrameOps::turnAround).forEach(t::update)
                assertTrue(t.summary().holdSeconds >= 4.0, "$id turned round, noise $noise")
            }
            // Standing is not the pose.
            val st = CoachSession(Coaches.create(e.camera!!))
            SyntheticPose(GlyphView.SIDE).at(30, 0, 4000, jitterFrac = 0.003) { archetypePoses("stand")[0] }.forEach(st::update)
            assertEquals(0.0, st.summary().holdSeconds, id)
        }
    }

    @Test fun reverseTabletopIsNotAGluteBridge() {
        // A bridge top has the same hip and knee, but the arms lie along the floor.
        val e = TestContent.repo.exercise("reverse_tabletop")!!
        val bridgeTop = archetypePoses("bridge")[1]
        val s = CoachSession(Coaches.create(e.camera!!))
        SyntheticPose(GlyphView.SIDE).at(30, 0, 4000, jitterFrac = 0.003, level = app.klabs.kinetry.core.glyph.GlyphPoint.L_SHOULDER to app.klabs.kinetry.core.glyph.GlyphPoint.L_ANKLE) { bridgeTop }.forEach(s::update)
        assertEquals(0.0, s.summary().holdSeconds)
    }
}
