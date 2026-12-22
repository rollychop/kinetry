package app.klabs.kinetry.core.coach

import app.klabs.kinetry.core.content.CameraKind
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.content.JointTarget
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.glyph.Archetypes
import app.klabs.kinetry.core.glyph.GlyphPoint
import app.klabs.kinetry.core.glyph.GlyphPose
import app.klabs.kinetry.core.glyph.GlyphView
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import app.klabs.kinetry.core.testing.FrameOps
import app.klabs.kinetry.core.testing.SyntheticPose
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.archetypePoses
import app.klabs.kinetry.core.testing.SyntheticPose.Companion.cycle
import app.klabs.kinetry.core.testing.TestContent
import app.klabs.kinetry.core.testing.at
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One regression test per finding of the :core code review (blockers, majors and the coach minors). */
class ReviewRegressionTest {
    private fun run(coach: ExerciseCoach, frames: List<PoseFrame>): Pair<SessionSummary, List<CoachState>> {
        val s = CoachSession(coach)
        val states = frames.map(s::update)
        return s.summary() to states
    }

    private val lungeStand = archetypePoses("lunge")[0]
    private val lungeLeft = archetypePoses("lunge")[1]
    private val lungeRight = lungeLeft.copy(lHip = lungeLeft.rHip, lKnee = lungeLeft.rKnee, rHip = lungeLeft.lHip, rKnee = lungeLeft.lKnee)

    /** 1.5 s standing, [n] alternating lunges (left front first), 1.5 s standing. */
    private fun lunges(farVis: Float, n: Int = 6, period: Long = 1500, noise: Double = 0.005, seed: Int = 7) =
        SyntheticPose(GlyphView.SIDE, seed = seed, farVisibility = farVis).at(30, 0, 1500 + n * period + 1500, noise) { t ->
            val l = t - 1500
            if (l < 0 || l >= n * period) lungeStand
            else GlyphPose.lerp(lungeStand, if ((l / period) % 2 == 0L) lungeLeft else lungeRight, cycle(l, period))
        }

    // --- Blocker 2: lunge with a realistic far side ------------------------------------------------

    @Test
    fun lungeCountsBothLegsWithTheFarSideBarelyVisible() {
        for (vis in listOf(0.3f, 0.4f, 0.5f)) for (seed in 1..3) {
            val (sum, _) = run(LungeCoach(), lunges(vis, seed = seed))
            assertEquals(6 to 0, sum.reps to sum.noReps, "far visibility $vis seed $seed: ${sum.noRepsByReason}")
            assertEquals(mapOf(Side.LEFT to 3, Side.RIGHT to 3), sum.repsBySide, "far visibility $vis")
            assertEquals(listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT), sum.traces.map { it.side })
        }
    }

    @Test
    fun lungeLabelsTheFrontLegWhenTurnedRound() {
        val (sum, _) = run(LungeCoach(), lunges(0.4f).map(FrameOps::turnAround))
        assertEquals(6, sum.reps)
        // Turned round, the anatomical legs are swapped: the right leg leads first.
        assertEquals(listOf(Side.RIGHT, Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT, Side.LEFT), sum.traces.map { it.side })
    }

    @Test
    fun lungeBackKneeCueFiresWhenTheBackLegIsTheNearOne() {
        // Right leg in front (far), left (near) back knee nearly straight.
        val bad = lungeRight.copy(lKnee = 20.0)
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3, farVisibility = 0.4f).at(30, 0, 1500 + 2 * 1500 + 1500, 0.003) { t ->
            val l = t - 1500
            if (l < 0 || l >= 3000) lungeStand else GlyphPose.lerp(lungeStand, bad, cycle(l, 1500))
        }
        val (sum, states) = run(LungeCoach(), frames)
        assertEquals(2, sum.reps)
        assertTrue(states.any { it.cue?.key == CueKey.BACK_KNEE_LOWER.key })
        assertEquals(mapOf(Side.RIGHT to 2), sum.repsBySide)
    }

    // --- Blocker 1: jumping jacks at a normal tempo -------------------------------------------------

    @Test
    fun jumpingJacksCountAt65To80RepsPerMinute() {
        val (closed, open) = archetypePoses("jump_jack")
        for (period in listOf(650L, 700L, 750L, 800L)) for (noise in listOf(0.0, 0.005)) for (fps in listOf(30, 60)) {
            val frames = SyntheticPose(GlyphView.FRONT, seed = 2).at(fps, 0, 1500 + 12 * period + 1500, noise) { t ->
                val l = t - 1500
                if (l < 0 || l >= 12 * period) closed else GlyphPose.lerp(closed, open, cycle(l, period))
            }
            val (sum, _) = run(JumpingJackCoach(), frames)
            assertEquals(12 to 0, sum.reps to sum.noReps, "period $period noise $noise fps $fps: ${sum.noRepsByReason}")
        }
    }

    // --- Major 3: start-posture gates ---------------------------------------------------------------

    @Test
    fun bendingTheArmsWhileStandingIsNotAPushUp() {
        val stand = archetypePoses("stand")[0]
        val frames = SyntheticPose(GlyphView.SIDE, seed = 4).at(30, 0, 12_000, 0.005) { t ->
            stand.copy(lShoulder = 60.0, rShoulder = 60.0, lElbow = 10 + 110 * cycle(t, 1500), rElbow = 10 + 110 * cycle(t, 1500))
        }
        val (sum, states) = run(PushUpCoach(), frames)
        assertEquals(0 to 0, sum.reps to sum.noReps)
        assertTrue(states.none { it.spoken != null }, "spoke ${states.mapNotNull { it.spoken?.key }}")
        assertTrue(states.drop(15).all { !it.ready && it.cue?.key == CueKey.GET_READY.key }, "standing shows 'Get into the start position'")
    }

    /** Side-view gait: hips swing ±25°, the swing knee bends up to 60°; one stride per [periodMs]. */
    private fun gait(t: Long, periodMs: Double = 1100.0): GlyphPose {
        val stand = archetypePoses("squat")[0]
        val ph = 2 * Math.PI * t / periodMs
        fun knee(p: Double) = if (sin(p) > 0) 60 * sin(p) else 5.0
        val lh = 25 * sin(ph)
        return stand.copy(lHip = lh, rHip = -lh, lKnee = knee(ph + 1.2), rKnee = knee(ph + 1.2 + Math.PI), lShoulder = -lh * 0.8, rShoulder = lh * 0.8)
    }

    @Test
    fun walkingPastTheCameraNeverCountsNoRepsOrSpeaks() {
        for ((name, coach) in listOf<Pair<String, () -> ExerciseCoach>>("squat" to { SquatCoach() }, "lunge" to { LungeCoach() }, "push_up" to { PushUpCoach() }, "bridge" to { GluteBridgeCoach() })) {
            for (vis in listOf(0.4f, 0.9f)) for (stride in listOf(1100.0, 2200.0)) {
                val (sum, states) = run(coach(), SyntheticPose(GlyphView.SIDE, seed = 5, farVisibility = vis).at(30, 0, 20_000, 0.005) { gait(it, stride) })
                assertEquals(0 to 0, sum.reps to sum.noReps, "$name far $vis stride $stride: ${sum.noRepsByReason}")
                assertTrue(states.none { it.spoken != null }, "$name far $vis spoke ${states.mapNotNull { it.spoken?.key }}")
            }
        }
    }

    @Test
    fun standingUpDuringABridgeSetIsNotReady() {
        val stand = archetypePoses("stand")[0]
        val frames = SyntheticPose(GlyphView.SIDE, seed = 4).at(30, 0, 5000, 0.005) { stand }
        val (sum, states) = run(GluteBridgeCoach(), frames)
        assertEquals(0 to 0, sum.reps to sum.noReps)
        assertTrue(states.drop(15).all { !it.ready })
    }

    // --- Major 4: frame stalls ----------------------------------------------------------------------

    @Test
    fun aFrameStallMidRepAbandonsIt() {
        val (a, b) = archetypePoses("squat")
        val gen = SyntheticPose(GlyphView.SIDE, seed = 3)
        // Stand 1 s, go halfway down, no frames at all for 5 s, then finish the rep and stand.
        val frames = gen.at(30, 0, 1000) { a } + gen.at(30, 1000, 400) { t -> GlyphPose.lerp(a, b, (t - 1000) / 400.0) } +
            gen.at(30, 6400, 400) { t -> GlyphPose.lerp(a, b, 1 - (t - 6400) / 400.0) } + gen.at(30, 6800, 1500) { a }
        val (sum, states) = run(SquatCoach(), frames)
        assertEquals(0 to 0, sum.reps to sum.noReps)
        assertTrue(states.any { it.event is RepEvent.Abandoned })
        // A stall at the top just needs re-arming; the next rep counts.
        val more = gen.at(30, 8300, 1500) { t -> GlyphPose.lerp(a, b, cycle(t - 8300, 1500)) } + gen.at(30, 9800, 1000) { a }
        val s = CoachSession(SquatCoach())
        frames.forEach { s.update(it) }
        more.forEach { s.update(it) }
        assertEquals(1, s.summary().reps)
    }

    @Test
    fun counterAbandonsAfterAStallEvenWhenTheNextFrameIsValid() {
        val c = RepCounter(RepConfig(160.0, 140.0, 100.0, RepDirection.DECREASING))
        for (t in 0..300L step 33) c.update(t, 175.0)
        c.update(333, 130.0)
        assertEquals(RepPhase.MOVING, c.phase)
        val ev = c.update(5333, 95.0)
        assertTrue(ev is RepEvent.Abandoned, "$ev")
        assertEquals(RepPhase.IDLE, c.phase)
    }

    // --- Major 5 and minor 9: hold timers and timestamps --------------------------------------------

    @Test
    fun aFrameStallNeverCountsAsHoldTime() {
        val t = HoldTimer()
        for (ts in 0..1000L step 33) t.update(ts, true)
        val before = t.heldMs
        t.update(6000, true)
        assertTrue(t.heldMs <= before, "a 5 s stall added ${t.heldMs - before} ms")
        assertEquals(HoldPhase.PAUSED, t.phase)
        // Back in pose: the start delay applies again, then time counts.
        for (ts in 6033..8000L step 33) t.update(ts, true)
        assertTrue(t.heldMs in (before + 1400)..(before + 2000), "held ${t.heldMs}")
        // A short stall (under the grace period) keeps the timer running but adds nothing for the gap.
        val u = HoldTimer()
        for (ts in 0..1000L step 33) u.update(ts, true)
        val b2 = u.heldMs
        u.update(1700, true)
        assertEquals(HoldPhase.HOLDING, u.phase)
        assertTrue(u.heldMs == b2, "held ${u.heldMs - b2} ms over a 700 ms stall")
    }

    @Test
    fun graceIsOneSecond() {
        fun out(ms: Long): Long {
            val t = HoldTimer()
            for (ts in 0..3000L step 33) t.update(ts, true)
            for (ts in 3033..(3033 + ms) step 33) t.update(ts, false)
            for (ts in (3066 + ms)..(3066 + ms + 1000) step 33) t.update(ts, true)
            return t.heldMs
        }
        assertTrue(out(900) >= 4900, "900 ms out is forgiven: ${out(900)}")
        assertTrue(out(1200) <= 4000, "1.2 s out drops the grace time: ${out(1200)}")
        assertEquals(1000, CoachThresholds().hold.graceMs)
    }

    @Test
    fun sessionIgnoresDuplicateAndLateFrames() {
        val (a, b) = archetypePoses("squat")
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 1500 + 3 * 1500 + 1500, 0.005) { t ->
            val l = t - 1500
            if (l < 0 || l >= 4500) a else GlyphPose.lerp(a, b, cycle(l, 1500))
        }
        val s = CoachSession(SquatCoach())
        var prev: CoachState? = null
        for ((i, f) in frames.withIndex()) {
            val st = s.update(f)
            if (i % 5 == 4) {
                val dup = s.update(FrameOps.at(frames[i - 2], f.timestampMs - 66))
                assertEquals(st.copy(spoken = null, event = null), dup, "a late frame returns the last state")
            }
            prev = st
        }
        assertEquals(3, s.summary().reps)
        assertTrue(prev != null)
    }

    // --- Major 6 and minor 23: "Looks good" ---------------------------------------------------------

    @Test
    fun hiddenWristsNeverShowLooksGoodAndSayKeepInView() {
        val spec = TestContent.repo.exercise("warrior_2")!!.camera!!
        val pose = Archetypes.forRef(TestContent.repo.exercise("warrior_2")!!.glyph)!!.poses.last()
        val frames = SyntheticPose(GlyphView.FRONT, seed = 2).at(30, 0, 6000, 0.003) { pose }
            .map { if (it.timestampMs >= 2000) FrameOps.visibility(it, intArrayOf(PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST), 0.1f) else it }
        val (sum, states) = run(Coaches.create(spec), frames)
        val hidden = states.filter { it.timestampMs >= 2000 }
        assertTrue(hidden.none { it.cue?.key == CueKey.LOOKS_GOOD.key }, "'Looks good' while the wrists are hidden")
        assertTrue(hidden.all { !it.tracking })
        assertEquals(1, states.count { it.spoken?.key == CueKey.KEEP_IN_VIEW.key })
        assertTrue(hidden.last().cue?.key == CueKey.KEEP_IN_VIEW.key)
        assertTrue(sum.holdSeconds < 2.0)
    }

    @Test
    fun wristsOutOfTheFrameAreAFramingProblemForJacks() {
        val (closed, open) = archetypePoses("jump_jack")
        val f = SyntheticPose(GlyphView.FRONT).frame(0, open)
        val cut = FrameOps.edit(f, intArrayOf(PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST)) { it.copy(y = 0.005f) }
        val jack = JumpingJackCoach()
        assertEquals(FramingStatus.OK, FramingCheck.check(f, CameraView.FRONT, required = jack.requiredLandmarks))
        assertEquals(FramingStatus.STEP_BACK, FramingCheck.check(cut, CameraView.FRONT, required = jack.requiredLandmarks))
        assertEquals(FramingStatus.OK, FramingCheck.check(SyntheticPose(GlyphView.FRONT).frame(0, closed), CameraView.FRONT, required = jack.requiredLandmarks))
    }

    @Test
    fun looksGoodIsNotSpokenAfterEveryCorrection() {
        val push = archetypePoses("push_up")[0]
        val sag = push.copy(lHip = -25.0, rHip = -25.0)
        // Sag for 2 s, clean for 2 s, five times.
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 20_000, 0.003) { t -> if ((t / 2000) % 2 == 0L) sag else push }
        val (_, states) = run(PushUpCoach(), frames)
        val goodSpoken = states.filter { it.spoken?.key == CueKey.LOOKS_GOOD.key }.map { it.timestampMs }
        assertTrue(goodSpoken.zipWithNext().all { (x, y) -> y - x >= 8000 }, "spoken at $goodSpoken")
        assertTrue(goodSpoken.size <= 3)
        assertTrue(states.count { it.spoken?.key == CueKey.HIPS_SAG.key } >= 3)
    }

    // --- Minor 13: squat heel cue --------------------------------------------------------------------

    @Test
    fun deepSquatsWithFlatHeelsNeverSayKeepHeelsDown() {
        val (a, b) = archetypePoses("squat")
        for (seed in 1..3) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = seed).at(30, 0, 1500 + 5 * 2000 + 1500, 0.005) { t ->
                val l = t - 1500
                if (l < 0 || l >= 10_000) a else GlyphPose.lerp(a, b, cycle(l, 2000))
            }
            assertTrue(run(SquatCoach(), frames).second.none { it.cue?.key == CueKey.HEELS_DOWN.key }, "seed $seed")
            // Turned round mid-set (the other heel is measured against its own baseline): still no false cue.
            val turned = frames.map { if (it.timestampMs > 6000) FrameOps.turnAround(it) else it }
            assertTrue(run(SquatCoach(), turned).second.none { it.cue?.key == CueKey.HEELS_DOWN.key }, "seed $seed turned")
            // Real heel rise at the bottom is still cued.
            val lifted = frames.map { f ->
                val l = f.timestampMs - 1500
                if (l in 0 until 10_000 && cycle(l, 2000) > 0.6) FrameOps.edit(f, intArrayOf(PoseLandmark.LEFT_HEEL)) { it.copy(y = it.y - 0.04f) } else f
            }
            assertTrue(run(SquatCoach(), lifted).second.any { it.cue?.key == CueKey.HEELS_DOWN.key }, "seed $seed lifted")
        }
    }

    // --- Minor 14: plank arms -----------------------------------------------------------------------

    @Test
    fun forearmPlankWithStraightArmsAsksForForearms() {
        val high = GlyphPose.sym(torso = 66.0, shoulder = 66.0)
        val frames = SyntheticPose(GlyphView.SIDE, seed = 3).at(30, 0, 3000, 0.003, GlyphPoint.L_WRIST to GlyphPoint.L_ANKLE) { high }
        val (sum, states) = run(PlankCoach(PlankStyle.FOREARM), frames)
        assertTrue(states.any { it.cue?.key == CueKey.FOREARMS_DOWN.key })
        assertTrue(states.none { it.cue?.key == CueKey.STACK_SHOULDERS.key })
        assertEquals(0.0, sum.holdSeconds)
        assertTrue(run(PlankCoach(PlankStyle.HIGH), frames).first.holdSeconds > 2.0)
    }

    // --- Minor 24: yoga orientation hysteresis and per-side time ------------------------------------

    @Test
    fun yogaHoldSplitsTimePerWorkingSide() {
        val spec = TestContent.repo.exercise("tree_pose")!!.camera!!
        val pose = Archetypes.forRef(TestContent.repo.exercise("tree_pose")!!.glyph)!!.poses.last()
        val frames = SyntheticPose(GlyphView.FRONT, seed = 2).at(30, 0, 12_000, 0.003) { t -> if (t < 6000) pose else pose.mirrored() }
        val (sum, states) = run(Coaches.create(spec), frames)
        assertEquals(Side.RIGHT, states[100].workingSide)
        assertEquals(Side.LEFT, states.last().workingSide)
        val r = sum.holdSecondsBySide[Side.RIGHT] ?: 0.0
        val l = sum.holdSecondsBySide[Side.LEFT] ?: 0.0
        assertTrue(r in 5.0..6.1 && l in 4.0..6.0, "right $r left $l")
        assertEquals(sum.holdSeconds, r + l, 0.001)
    }

    @Test
    fun brieflyBetterMirrorDoesNotFlipTheSide() {
        val spec = TestContent.repo.exercise("tree_pose")!!.camera!!
        val pose = Archetypes.forRef(TestContent.repo.exercise("tree_pose")!!.glyph)!!.poses.last()
        // 300 ms of the other leg mid-hold.
        val frames = SyntheticPose(GlyphView.FRONT, seed = 2).at(30, 0, 6000, 0.003) { t -> if (t in 3000 until 3300) pose.mirrored() else pose }
        val (_, states) = run(Coaches.create(spec), frames)
        assertTrue(states.all { it.workingSide == Side.RIGHT })
    }

    // --- Minor 15: coach spec checks ----------------------------------------------------------------

    @Test
    fun builtInCoachesCheckKindViewAndVariant() {
        assertTrue(Coaches.supports(CameraSpec("plank", CameraKind.HOLD, CameraView.SIDE, "high")))
        assertFalse(Coaches.supports(CameraSpec("plank", CameraKind.REPS, CameraView.SIDE)))
        assertFalse(Coaches.supports(CameraSpec("plank", CameraKind.HOLD, CameraView.FRONT)))
        assertFalse(Coaches.supports(CameraSpec("squat", CameraKind.REPS, CameraView.SIDE, "sumo")))
        val t = JointTarget("right_knee", 90.0, 15.0, "Bend more", "Bend less")
        assertTrue(Coaches.supports(CameraSpec("x", CameraKind.HOLD, CameraView.FRONT, targets = listOf(t))))
        assertFalse(Coaches.supports(CameraSpec("x", CameraKind.HOLD, CameraView.FRONT, targets = listOf(t.copy(tolerance = 0.0)))))
        assertFalse(Coaches.supports(CameraSpec("x", CameraKind.HOLD, CameraView.FRONT, targets = listOf(t.copy(target = 200.0)))))
        assertFalse(Coaches.supports(CameraSpec("x", CameraKind.HOLD, CameraView.SIDE, targets = listOf(t, t.copy(joint = "left_knee")))))
        assertFalse(Coaches.supports(CameraSpec("x", CameraKind.REPS, CameraView.FRONT, targets = listOf(t))))
    }

    // --- Minor 22: summary snapshot -----------------------------------------------------------------

    @Test
    fun repsBySideIsStableBetweenCounts() {
        val coach = LungeCoach()
        val outs = lunges(0.4f).map { coach.update(it) }
        val maps = outs.map { it.repsBySide }
        // The same map instance is handed out until a rep is counted (no per-frame copies).
        assertTrue(maps.zipWithNext().count { (x, y) -> x !== y } <= 6)
        assertNull(outs.first().event)
    }

    // --- Deep squat bottom ankle drift / setup gate / side lock -------------------------------------

    @Test
    fun squatCountsWhenFarAnkleDriftsAtBottomWithoutGetReadyCue() {
        val (a, b) = archetypePoses("squat")
        val raw = SyntheticPose(GlyphView.SIDE, seed = 3, farVisibility = 0.35f).at(30, 0, 1500 + 5 * 2000 + 1500, 0.004) { t ->
            val l = t - 1500
            if (l < 0 || l >= 10_000) a else GlyphPose.lerp(a, b, cycle(l, 2000))
        }
        // Shift far ankle vertically past plantedMax (0.1 * leg) whenever deep in the squat.
        val drifted = raw.map { f ->
            val l = f.timestampMs - 1500
            if (l in 0 until 10_000 && cycle(l, 2000) > 0.65) {
                FrameOps.edit(f, intArrayOf(PoseLandmark.RIGHT_ANKLE)) { it.copy(y = it.y - 0.08f) }
            } else f
        }
        val (sum, states) = run(SquatCoach(), drifted)
        assertEquals(5 to 0, sum.reps to sum.noReps, "no-reps: ${sum.noRepsByReason}")
        assertTrue(states.none { it.cue?.key == CueKey.GET_READY.key }, "unexpected GET_READY during squat set")
    }

    @Test
    fun squatSideLockUsesLegVisibilityAndHoldsOneSecond() {
        val stand = archetypePoses("squat")[0]
        val gen = SyntheticPose(GlyphView.SIDE, seed = 2)
        // Left leg is clearly visible; right leg is occluded. Arms deliberately favour right.
        fun frame(t: Long, rightLegBetter: Boolean) = gen.frame(t, stand).let { f ->
            f.copy(landmarks = f.landmarks.mapIndexed { i, l ->
                val isLeftLeg = i in listOf(PoseLandmark.LEFT_HIP, PoseLandmark.LEFT_KNEE, PoseLandmark.LEFT_ANKLE)
                val isRightLeg = i in listOf(PoseLandmark.RIGHT_HIP, PoseLandmark.RIGHT_KNEE, PoseLandmark.RIGHT_ANKLE)
                val isLeftArm = i in listOf(PoseLandmark.LEFT_SHOULDER, PoseLandmark.LEFT_ELBOW, PoseLandmark.LEFT_WRIST)
                val isRightArm = i in listOf(PoseLandmark.RIGHT_SHOULDER, PoseLandmark.RIGHT_ELBOW, PoseLandmark.RIGHT_WRIST)
                when {
                    isLeftArm -> l.copy(visibility = 0.2f)
                    isRightArm -> l.copy(visibility = 0.95f)
                    isLeftLeg -> l.copy(visibility = if (rightLegBetter) 0.3f else 0.95f)
                    isRightLeg -> l.copy(visibility = if (rightLegBetter) 0.95f else 0.3f)
                    else -> l
                }
            })
        }
        val coach = SquatCoach()
        // Picks LEFT from leg visibility despite arms favouring RIGHT.
        assertEquals(Side.LEFT, coach.update(frame(0, false)).side)
        // Challenger better for 700 ms (< 1000 ms): still locked to LEFT.
        var lastSide: Side? = null
        for (t in 33L..700L step 33) lastSide = coach.update(frame(t, true)).side
        assertEquals(Side.LEFT, lastSide)
        // Sustained past 1000 ms: switches to RIGHT.
        for (t in 733L..1200L step 33) lastSide = coach.update(frame(t, true)).side
        assertEquals(Side.RIGHT, lastSide)
    }

    @Test
    fun setupGateReengagesOnlyAfterLeavingFrameFor1500ms() {
        val (a, b) = archetypePoses("squat")
        val gen = SyntheticPose(GlyphView.SIDE, seed = 2)
        val s = CoachSession(SquatCoach())
        // Arm standing, do a short absence (800 ms), return with drifted ankle: no GET_READY.
        val armed = gen.at(30, 0, 600) { a }.map(s::update)
        assertTrue(armed.last().ready)
        val shortGap = gen.at(30, 633, 800) { a }.map { s.update(gen.empty(it.timestampMs)) }
        assertTrue(shortGap.isNotEmpty())
        val unplanted = FrameOps.edit(gen.frame(1500, b), intArrayOf(PoseLandmark.RIGHT_ANKLE)) { it.copy(y = it.y - 0.1f) }
        val backSoon = (1500L..2000L step 33).map { s.update(FrameOps.at(unplanted, it)) }
        assertTrue(backSoon.all { it.ready } && backSoon.none { it.cue?.key == CueKey.GET_READY.key })
        // Leave frame for 1600 ms (>= 1500 ms), return unplanted: setup gate re-engages.
        (2033L..3700L step 33).forEach { s.update(gen.empty(it)) }
        // Allow framing debounce (700 ms) + GET_READY_AFTER_MS (300 ms) after returning.
        val backLate = (3733L..4800L step 33).map { s.update(FrameOps.at(unplanted, it)) }
        assertTrue(backLate.none { it.ready })
        assertTrue(backLate.last().cue?.key == CueKey.GET_READY.key)
    }

    // --- fix-squat review: opt-in setup gate, march rejection, smoothed window minimum --------------

    @Test
    fun pushUpGateStaysOnAfterTheSetWhenStandingAndBendingArms() {
        val (top, bottom) = archetypePoses("push_up")
        val stand = archetypePoses("stand")[0]
        val setEnd = 1500L + 3 * 2000 + 500
        val frames = SyntheticPose(GlyphView.SIDE, seed = 4).at(30, 0, setEnd + 8_000, 0.004) { t ->
            val l = t - 1500
            when {
                t >= setEnd -> stand.copy(lShoulder = 60.0, rShoulder = 60.0, lElbow = 10 + 110 * cycle(t, 1500), rElbow = 10 + 110 * cycle(t, 1500))
                l < 0 || l >= 6_000 -> top
                else -> GlyphPose.lerp(top, bottom, cycle(l, 2000))
            }
        }
        val (sum, states) = run(PushUpCoach(), frames)
        assertEquals(3 to 0, sum.reps to sum.noReps, "no-reps: ${sum.noRepsByReason}")
        val after = states.filter { it.timestampMs >= setEnd }
        assertTrue(after.none { it.spoken != null }, "spoke ${after.mapNotNull { it.spoken?.key }}")
    }

    @Test
    fun highKneeMarchingNeverCountsAsSquats() {
        val stand = archetypePoses("squat")[0]
        for (vis in listOf(0.3f, 0.9f)) for (period in listOf(1000L, 1600L)) {
            val frames = SyntheticPose(GlyphView.SIDE, seed = 6, farVisibility = vis).at(30, 0, 1500 + 12_000, 0.004) { t ->
                val l = t - 1500
                if (l < 0) stand else {
                    val c = cycle(l, period)
                    // Near (left) and far legs take turns: thigh up to level, near knee down to ~80°.
                    if ((l / period) % 2 == 0L) stand.copy(lHip = 95 * c, lKnee = 100 * c) else stand.copy(rHip = 95 * c, rKnee = 100 * c)
                }
            }
            val (sum, states) = run(SquatCoach(), frames)
            assertEquals(0 to 0, sum.reps to sum.noReps, "far $vis period $period: ${sum.noRepsByReason}")
            assertTrue(states.none { it.spoken != null }, "far $vis spoke ${states.mapNotNull { it.spoken?.key }}")
        }
    }

    @Test
    fun noisyKneeDipsWhileWalkingNeverSayGoLower() {
        for (vis in listOf(0.4f, 0.9f)) {
            // One-frame raw dips of the near knee to ~90° every 700 ms; the smoothed knee never gets there.
            val frames = SyntheticPose(GlyphView.SIDE, seed = 8, farVisibility = vis).at(30, 0, 20_000, 0.005) { t ->
                val g = gait(t)
                if (t % 700 < 33) g.copy(lKnee = 90.0) else g
            }
            val (sum, states) = run(SquatCoach(), frames)
            assertEquals(0 to 0, sum.reps to sum.noReps, "far $vis: ${sum.noRepsByReason}")
            assertTrue(states.none { it.cue?.key == CueKey.GO_LOWER.key || it.spoken?.key == CueKey.GO_LOWER.key }, "far $vis said go lower")
        }
    }

    @Test
    fun realPhoneSideSquatWithFarLegDimCountsEveryRepAt15And30Fps() {
        val stand = archetypePoses("squat")[0]
        // Measured knee angle at the bottom of each rep, as seen on the phone.
        val bottoms = listOf(56.0, 70.0, 94.0, 62.0, 80.0, 88.0).map { m ->
            val knee = 180 - m
            GlyphPose.sym(torso = 40.0, shoulder = 130.0, hip = knee + 20, knee = knee)
        }
        val n = bottoms.size
        for (fps in listOf(15, 30)) for (farVis in listOf(0.15f, 0.3f)) for (drift in listOf(false, true)) {
            val raw = SyntheticPose(GlyphView.SIDE, seed = 9, farVisibility = farVis).at(fps, 0, 1500L + n * 2000 + 1500, 0.004) { t ->
                val l = t - 1500
                if (l < 0 || l >= n * 2000L) stand else GlyphPose.lerp(stand, bottoms[(l / 2000).toInt()], cycle(l, 2000))
            }
            val frames = if (!drift) raw else raw.map { f ->
                val l = f.timestampMs - 1500
                if (l in 0 until n * 2000L && cycle(l, 2000) > 0.65) FrameOps.edit(f, intArrayOf(PoseLandmark.RIGHT_ANKLE)) { it.copy(y = it.y - 0.08f) } else f
            }
            val (sum, states) = run(SquatCoach(), frames)
            assertEquals(n to 0, sum.reps to sum.noReps, "fps $fps far $farVis drift $drift: ${sum.noRepsByReason}")
            assertTrue(states.none { it.cue?.key == CueKey.GET_READY.key }, "fps $fps far $farVis drift $drift: GET_READY")
        }
    }
}
