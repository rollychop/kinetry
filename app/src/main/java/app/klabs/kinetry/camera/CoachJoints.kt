package app.klabs.kinetry.camera

import app.klabs.kinetry.core.coach.CoachThresholds
import app.klabs.kinetry.core.coach.Coaches
import app.klabs.kinetry.core.coach.Cue
import app.klabs.kinetry.core.coach.CueKey
import app.klabs.kinetry.core.coach.RepTrace
import app.klabs.kinetry.core.content.CameraSpec
import app.klabs.kinetry.core.content.CameraView
import app.klabs.kinetry.core.geom.Side
import app.klabs.kinetry.core.pose.JointId
import app.klabs.kinetry.core.pose.PoseFrame
import app.klabs.kinetry.core.pose.PoseLandmark
import kotlin.math.abs
import kotlin.math.atan2

/** Which landmarks the camera overlay marks: the key angle's three points and the joint behind a cue. */
object CoachJoints {
    /** An angle at [vertex] between the segments to [a] and [c] (landmark indices). */
    data class Triple(val a: Int, val vertex: Int, val c: Int)

    private enum class Kind { KNEE, HIP, ELBOW, SHOULDER, WRIST, ANKLE }

    private fun triple(kind: Kind, side: Side, armToWrist: Boolean = false): Triple {
        val s = PoseLandmark.of(side)
        return when (kind) {
            Kind.KNEE -> Triple(s.hip, s.knee, s.ankle)
            Kind.HIP -> Triple(s.shoulder, s.hip, s.knee)
            Kind.ELBOW -> Triple(s.shoulder, s.elbow, s.wrist)
            Kind.SHOULDER -> Triple(s.hip, s.shoulder, if (armToWrist) s.wrist else s.elbow)
            Kind.WRIST -> Triple(s.elbow, s.wrist, s.wrist)
            Kind.ANKLE -> Triple(s.knee, s.ankle, s.footIndex)
        }
    }

    private fun kindOf(label: String): Kind? = when (label) {
        "KNEE" -> Kind.KNEE
        "HIP" -> Kind.HIP
        "ELBOW" -> Kind.ELBOW
        "SHOULDER" -> Kind.SHOULDER
        else -> null
    }

    private fun kindOf(j: JointId): Kind = when (j) {
        JointId.LEFT_KNEE, JointId.RIGHT_KNEE -> Kind.KNEE
        JointId.LEFT_HIP, JointId.RIGHT_HIP, JointId.TORSO_LEAN -> Kind.HIP
        JointId.LEFT_ELBOW, JointId.RIGHT_ELBOW -> Kind.ELBOW
        JointId.LEFT_SHOULDER, JointId.RIGHT_SHOULDER -> Kind.SHOULDER
    }

    /** Interior angle in pixel space (0–180), or null when a point is missing. */
    fun angleAt(frame: PoseFrame, t: Triple): Double? {
        if (frame.isEmpty || t.a == t.c) return null
        val a = frame.point(t.a); val b = frame.point(t.vertex); val c = frame.point(t.c)
        val v1x = a.x - b.x; val v1y = a.y - b.y
        val v2x = c.x - b.x; val v2y = c.y - b.y
        val cross = v1x * v2y - v1y * v2x
        val dot = v1x * v2x + v1y * v2y
        if (cross == 0.0 && dot == 0.0) return null
        return Math.toDegrees(atan2(abs(cross), dot))
    }

    /**
     * The key angle's three landmarks, for the arc. A yoga hold's key joint is its first target (on the
     * working side for a front view); otherwise, of the left and right joint, the one whose drawn angle is
     * closest to the coach's [keyAngle] (the near side, or a lunge's front knee).
     */
    fun keyTriple(spec: CameraSpec, keyLabel: String, keyAngle: Double?, frame: PoseFrame, workingSide: Side?): Triple? {
        if (frame.isEmpty) return null
        val target = spec.targets.firstOrNull()?.let { JointId.fromKey(it.joint) }
        if (target != null && spec.view == CameraView.FRONT && target.side != null) {
            val j = if (workingSide == Side.LEFT) target.mirrored else target
            return triple(kindOf(j), j.side!!)
        }
        val kind = (if (target != null) kindOf(target) else kindOf(keyLabel)) ?: return null
        val toWrist = spec.id == "jumping_jack" || spec.id == "front_raise"
        val left = triple(kind, Side.LEFT, toWrist)
        val right = triple(kind, Side.RIGHT, toWrist)
        if (keyAngle == null) return nearer(frame, left, right)
        val k = if (keyAngle > 180) 360 - keyAngle else keyAngle
        val dl = angleAt(frame, left)?.let { abs(it - k) } ?: Double.MAX_VALUE
        val dr = angleAt(frame, right)?.let { abs(it - k) } ?: Double.MAX_VALUE
        if (dl == Double.MAX_VALUE && dr == Double.MAX_VALUE) return null
        return if (dl <= dr) left else right
    }

    /**
     * Front view: the lifted leg, the one whose knee is higher in the picture (the side-lying leg raise's
     * top leg), so "Keep your legs straight" marks it and not the leg on the floor; [fallback] if unknown.
     */
    private fun liftedLeg(frame: PoseFrame, fallback: Side): Side {
        val l = frame[PoseLandmark.LEFT_KNEE]
        val r = frame[PoseLandmark.RIGHT_KNEE]
        val lOk = l.visibility >= MIN_VISIBLE
        val rOk = r.visibility >= MIN_VISIBLE
        return when {
            lOk && rOk -> if (l.y <= r.y) Side.LEFT else Side.RIGHT
            lOk -> Side.LEFT
            rOk -> Side.RIGHT
            else -> fallback
        }
    }

    private fun nearer(frame: PoseFrame, l: Triple, r: Triple): Triple =
        if (frame[l.vertex].visibility >= frame[r.vertex].visibility) l else r

    /**
     * The landmarks behind [cue] (one, or both sides for a front-view cue such as "Jump your feet wider"),
     * for the accent ring and diamond. Empty for cues about the whole movement (tempo, framing, "Looks good").
     * [side] is the near side in a side view.
     */
    fun flagged(spec: CameraSpec, cue: Cue?, frame: PoseFrame, side: Side?): List<Int> {
        if (cue == null || frame.isEmpty) return emptyList()
        val near = side ?: Side.LEFT
        val front = spec.view == CameraView.FRONT
        fun at(kind: Kind, s: Side = near) = listOf(triple(kind, s).vertex)
        fun both(kind: Kind) = listOf(triple(kind, Side.LEFT).vertex, triple(kind, Side.RIGHT).vertex)
        if (cue.key.startsWith("pose.")) {
            val jointKey = cue.key.removePrefix("pose.").split('.').dropLast(1).lastOrNull() ?: return emptyList()
            val j = JointId.fromKey(jointKey) ?: return emptyList()
            val s = when {
                j.side == null -> near
                front -> j.side!!
                else -> near
            }
            return at(kindOf(j), s)
        }
        return when (CueKey.fromKey(cue.key)) {
            CueKey.GO_LOWER, CueKey.STAND_TALL -> at(Kind.KNEE)
            CueKey.CHEST_UP, CueKey.STAY_TALL -> at(Kind.HIP)
            CueKey.HEELS_DOWN, CueKey.LONGER_STEP -> at(Kind.ANKLE)
            CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.DONT_ARCH, CueKey.HIPS_HIGHER -> at(Kind.HIP)
            CueKey.CHEST_LOWER, CueKey.STRAIGHTEN_ARMS, CueKey.FOREARMS_DOWN -> at(Kind.ELBOW)
            CueKey.STACK_SHOULDERS -> at(Kind.SHOULDER)
            CueKey.BACK_KNEE_LOWER -> backKnee(frame)
            CueKey.FEET_FURTHER, CueKey.HEELS_CLOSER -> at(Kind.KNEE)
            CueKey.HANDS_OVERHEAD -> if (front) both(Kind.WRIST) else at(Kind.WRIST)
            CueKey.FEET_WIDER -> both(Kind.ANKLE)
            CueKey.KNEES_OUT, CueKey.OTHER_LEG_STRAIGHT -> both(Kind.KNEE)
            CueKey.LEGS_STRAIGHT -> at(Kind.KNEE, if (front) liftedLeg(frame, near) else near)
            CueKey.HINGE_HIPS, CueKey.HINGE_LOWER, CueKey.BACK_LEG_LONG, CueKey.NO_LEAN_BACK, CueKey.KNEES_TO_CHEST,
            CueKey.LEGS_HIGHER, CueKey.LEG_HIGHER, CueKey.REACH_SHINS, CueKey.KICK_HIGHER, CueKey.CURL_HIGHER,
            CueKey.SHOULDERS_ONLY -> at(Kind.HIP)
            CueKey.RAISE_HIGHER, CueKey.STOP_AT_SHOULDER -> at(Kind.SHOULDER)
            else -> emptyList()
        }
    }

    /** The angle a cue is about, for the overlay's pill: its label (`HIP`), its three points and its value. */
    data class CueAngle(val label: String, val triple: Triple, val degrees: Double)

    /**
     * The angle behind [cue] when it isn't the coach's key angle ([keyLabel]): the hip for "Chest up"
     * during squats, the elbow for "Straighten your arms", the back knee for "Drop your back knee". Null
     * for cues about the key angle itself, about no angle (tempo, feet, hands), or when the joint isn't
     * seen; the pill then shows the key angle.
     */
    fun cueAngle(spec: CameraSpec, keyLabel: String, cue: Cue?, frame: PoseFrame, side: Side?): CueAngle? {
        if (cue == null || frame.isEmpty) return null
        val near = side ?: Side.LEFT
        val front = spec.view == CameraView.FRONT
        val t: Triple
        val kind: Kind
        if (cue.key.startsWith("pose.")) {
            val jointKey = cue.key.removePrefix("pose.").split('.').dropLast(1).lastOrNull() ?: return null
            val j = JointId.fromKey(jointKey) ?: return null
            kind = kindOf(j)
            if (kind.name == keyLabel) return null
            t = triple(kind, if (j.side != null && front) j.side!! else near)
        } else {
            val k = CueKey.fromKey(cue.key) ?: return null
            kind = when (k) {
                CueKey.GO_LOWER, CueKey.STAND_TALL, CueKey.FEET_FURTHER, CueKey.HEELS_CLOSER, CueKey.BACK_KNEE_LOWER -> Kind.KNEE
                CueKey.CHEST_UP, CueKey.STAY_TALL, CueKey.HIPS_SAG, CueKey.HIPS_HIGH, CueKey.DONT_ARCH, CueKey.HIPS_HIGHER -> Kind.HIP
                CueKey.CHEST_LOWER, CueKey.STRAIGHTEN_ARMS, CueKey.FOREARMS_DOWN -> Kind.ELBOW
                CueKey.STACK_SHOULDERS -> Kind.SHOULDER
                CueKey.LEGS_STRAIGHT -> Kind.KNEE
                CueKey.NO_LEAN_BACK -> Kind.HIP
                else -> return null
            }
            t = if (k == CueKey.BACK_KNEE_LOWER) {
                val knee = backKnee(frame).firstOrNull() ?: return null
                triple(Kind.KNEE, if (knee == PoseLandmark.LEFT_KNEE) Side.LEFT else Side.RIGHT)
            } else {
                // Same joint as the key angle: the key pill already shows it.
                if (kind.name == keyLabel) return null
                triple(kind, if (k == CueKey.LEGS_STRAIGHT && front) liftedLeg(frame, near) else near)
            }
        }
        if (frame[t.vertex].visibility < MIN_VISIBLE || frame[t.a].visibility < MIN_VISIBLE || frame[t.c].visibility < MIN_VISIBLE) return null
        val deg = angleAt(frame, t) ?: return null
        return CueAngle(kind.name, t, deg)
    }

    private const val MIN_VISIBLE = 0.5f

    /** A lunge's back knee: the knee with the larger angle (the front knee is the bent one). */
    private fun backKnee(frame: PoseFrame): List<Int> {
        val l = angleAt(frame, triple(Kind.KNEE, Side.LEFT))
        val r = angleAt(frame, triple(Kind.KNEE, Side.RIGHT))
        return when {
            l == null && r == null -> emptyList()
            r == null || (l != null && l >= r) -> listOf(PoseLandmark.LEFT_KNEE)
            else -> listOf(PoseLandmark.RIGHT_KNEE)
        }
    }
}

/**
 * Where a rep exercise starts and the depth it must reach, in key-angle degrees, for the summary's
 * per-rep chart. [progress] is 0 at the top and 1 at the target depth (more is deeper).
 */
data class RepTarget(val top: Double, val target: Double) {
    /** How far [trace] got toward the target: its lowest key angle for a bend, highest for a lift. */
    fun progress(trace: RepTrace): Double {
        val extreme = if (target < top) trace.minAngle else trace.maxAngle
        val span = top - target
        return if (span == 0.0) 0.0 else (top - extreme) / span
    }

    /** The angle reached toward the target by [trace]. */
    fun reached(trace: RepTrace): Double = if (target < top) trace.minAngle else trace.maxAngle

    companion object {
        /** The target for coach [coachId], or null for holds. */
        fun of(coachId: String, t: CoachThresholds = CoachThresholds()): RepTarget? =
            Coaches.repRange(coachId, t)?.let { (top, target) -> RepTarget(top, target) }
    }
}
