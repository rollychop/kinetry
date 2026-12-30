package app.klabs.kinetry.core.human3d

/**
 * Hero clips for the lunge family (M3 batch 2), as reviewable data: the right leg in front (the split squat, the
 * forward lunge's stepping foot) or stepping back (the reverse lunge). Arms hang relaxed at the sides.
 */
object LungeClips {
    private fun c(period: Double, vararg tv: Double) = Curve.of(period, *tv)

    /** Split squat: a fixed split stance, straight down and up; the back heel high, the trunk upright. */
    val SPLIT_SQUAT: SplitClip = run {
        val p = 4.4
        // down 1.8 s, hold 0.3, up 1.5, rest 0.8
        val keys = doubleArrayOf(0.0, 1.8, 2.1, 3.6)
        SplitClip(
            "split_squat", p, front = 1, length = 0.8, width = 1.0, toeOut = 6.0,
            kneeFront = c(p, 0.0, 12.0, 1.8, 96.0, 2.1, 96.0, 3.6, 12.0),
            kneeBack = c(p, 0.0, 22.0, 1.8, 98.0, 2.1, 98.0, 3.6, 22.0),
            lean = c(p, 0.0, 3.0, 1.8, 7.0, 2.1, 7.0, 3.6, 3.0),
            share = Curve.constant(p, 0.58),
            drive = Curve.constant(p, 0.0),
            armFlex = c(p, 0.0, 2.0, 1.8, 8.0, 2.1, 8.0, 3.6, 2.0),
            armAbd = Curve.constant(p, 7.0),
            elbow = c(p, 0.0, 10.0, 1.8, 16.0, 2.1, 16.0, 3.6, 10.0),
            keys = keys,
        )
    }

    /**
     * Forward lunge: from standing, the weight moves onto the left foot, the right foot steps forward (0.6 s) while the
     * body falls into the step (the left knee bends, the weight travels toward the landing foot), lands flat, both
     * knees bend to about 95 deg (the back heel rises), then the front foot pushes back home.
     */
    val FORWARD: SplitClip = run {
        val p = 6.4
        val out0 = 0.9; val out1 = 1.5; val back0 = 4.45; val back1 = 5.05
        SplitClip(
            "lunge", p, front = 1, length = 0.72, width = 0.8, toeOut = 6.0,
            kneeFront = c(p, 0.0, 8.0, out1, 40.0, 3.3, 96.0, 3.6, 96.0, back0, 40.0, back1, 12.0, back1 + 0.45, 8.0),
            kneeBack = c(p, 0.0, 4.0, out0, 4.0, out0 + 0.35, 28.0, out1, 36.0, 3.3, 98.0, 3.6, 98.0, back0, 36.0, back0 + 0.25, 28.0, back1, 4.0),
            lean = c(p, 0.0, 2.0, out1, 6.0, 3.3, 8.0, 3.6, 8.0, back1, 2.0),
            share = c(p, 0.0, 0.5, 0.35, 0.5, out0 - 0.05, 0.0, out1, 0.45, out1 + 0.9, 0.58, back0 - 0.9, 0.58, back0, 0.45, back1, 0.0, back1 + 0.45, 0.5),
            drive = c(p, 0.0, 0.0, 0.35, 0.0, out0 - 0.05, 1.0, out1, 1.0, out1 + 0.9, 0.0, back0 - 0.9, 0.0, back0 - 0.05, 1.0, back1, 1.0, back1 + 0.45, 0.0),
            armFlex = c(p, 0.0, 2.0, 3.3, 8.0, 3.6, 8.0),
            armAbd = Curve.constant(p, 7.0),
            elbow = c(p, 0.0, 10.0, 3.3, 16.0, 3.6, 16.0),
            step = SplitClip.Step(SplitClip.FRONT, out0, out1, back0, back1, lift = 0.045, dynamic = true),
            keys = doubleArrayOf(0.0, 0.35, out0 - 0.05, out0, out0 + 0.35, out1, out1 + 0.9, 3.3, 3.6, back0 - 0.9, back0 - 0.05, back0, back0 + 0.25, back1, back1 + 0.45),
        )
    }

    /**
     * Reverse lunge: the weight moves onto the left (front) foot, its knee bends while the right foot steps back
     * (0.6 s) onto its ball, both knees bend to about 95 deg, then the back foot steps home. The centre of mass stays
     * over the front foot while the back foot is in the air.
     */
    val REVERSE: SplitClip = run {
        val p = 6.4
        val out0 = 0.9; val out1 = 1.6; val back0 = 4.35; val back1 = 5.05
        SplitClip(
            "lunge_reverse", p, front = 0, length = 0.62, width = 0.8, toeOut = 6.0,
            kneeFront = c(p, 0.0, 6.0, out0 - 0.05, 10.0, out0 + 0.35, 70.0, out1, 76.0, out1 + 0.12, 76.0, 3.3, 96.0, 3.6, 96.0, back0 - 0.12, 76.0, back0, 76.0, back0 + 0.25, 70.0, back1, 12.0, back1 + 0.45, 6.0),
            kneeBack = c(p, 0.0, 10.0, out0, 10.0, out1, 34.0, out1 + 0.12, 34.0, out1 + 0.6, 78.0, 3.3, 98.0, 3.6, 98.0, back0 - 0.12, 34.0, back0, 34.0, back1, 10.0),
            lean = c(p, 0.0, 2.0, out0 - 0.05, 2.0, out1, 7.0, out1 + 0.12, 7.0, 3.3, 9.0, 3.6, 9.0, back0 - 0.12, 7.0, back0, 7.0, back1, 2.0),
            share = c(p, 0.0, 0.5, 0.35, 0.5, out0 - 0.05, 0.0, out1, 0.0, out1 + 0.45, 0.42, back0 - 0.5, 0.42, back0 - 0.05, 0.0, back1, 0.0, back1 + 0.45, 0.5),
            drive = Curve.constant(p, 0.0),
            armFlex = c(p, 0.0, 2.0, out1 + 0.12, 2.0, 3.3, 8.0, 3.6, 8.0, back0 - 0.12, 2.0),
            armAbd = Curve.constant(p, 7.0),
            elbow = c(p, 0.0, 10.0, out1 + 0.12, 10.0, 3.3, 16.0, 3.6, 16.0, back0 - 0.12, 10.0),
            step = SplitClip.Step(SplitClip.BACK, out0, out1, back0, back1, lift = 0.03),
            keys = doubleArrayOf(0.0, 0.35, out0 - 0.05, out0, out0 + 0.35, out1, out1 + 0.12, out1 + 0.45, out1 + 0.6, 3.3, 3.6, back0 - 0.5, back0 - 0.12, back0 - 0.05, back0, back0 + 0.25, back1, back1 + 0.45),
        )
    }

    val ALL: List<SplitClip> get() = listOf(SPLIT_SQUAT, FORWARD, REVERSE)
}
