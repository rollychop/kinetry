package app.klabs.kinetry.core.replay

import app.klabs.kinetry.core.coach.CoachSession
import app.klabs.kinetry.core.coach.PoseHoldCoach
import app.klabs.kinetry.core.geom.Side

/** Helpers for re-running a [Replay] through a coach rebuilt from its header. */
object ReplayRerun {
    /**
     * Makes [session] repeat the live coach's own choices that rounding could tip: a front-view AUTO hold
     * takes, on its first judgement, the working side recorded on that frame. Call before the first frame.
     */
    fun restoreSides(session: CoachSession, replay: Replay) {
        val coach = session.coach as? PoseHoldCoach ?: return
        var from = 0
        coach.firstSide = { t ->
            var side: Side? = null
            for (i in from until replay.frameCount) {
                if (replay.time(i) == t) { side = replay.workingSide(i); from = i; break }
            }
            side
        }
    }
}
