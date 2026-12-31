package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.BodyFrame
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.Motion3d
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.Pose3d

/**
 * The app's [PosedBody] driven by the generator (tools/motion only): the solvers' moves play through [motion], baked
 * ones through the app's own player, so a test can put the two side by side on the same deformer and renderer.
 */
class GenBody(mesh: KMesh, sex: String, parts: List<KMesh> = emptyList()) : PosedBody(mesh, sex, parts) {
    val frame: BodyFrame = BodyFrame.of(mesh, sex)
    val motion = Motion3d(frame)

    init {
        prepareHands(frame.handL, frame.handR)
        propReach = PropMesh.REACH
    }

    override fun pose(move: Move3d, time: Double, out: Pose3d, bell: DoubleArray) {
        if (move is BakedMove) { super.pose(move, time, out, bell); return }
        motion.evaluate(move, time, out)
        System.arraycopy(motion.bell, 0, bell, 0, 12)
    }
}
