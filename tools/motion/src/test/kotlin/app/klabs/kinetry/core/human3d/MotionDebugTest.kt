package app.klabs.kinetry.core.human3d

import org.junit.Test

class MotionDebugTest {
    @Test
    fun dump() {
        if (System.getenv("H3D_DEBUG") != "1") return
        val f = BodyFrameTest.load("f")
        val mo = Motion3d(f)
        val p = Pose3d()
        val c = SquatClips.BODYWEIGHT
        var t = 0.0
        while (t < c.period) {
            mo.evaluate(c, t, p)
            println("roll %.2f ".format(mo.pelvisRoll) + "asym knee %.2f dorsi %.2f/%.2f hip %.2f/%.2f thigh %.2f/%.2f front %.1f/%.1f".format(mo.kneeAngle(0)-mo.kneeAngle(1), mo.dorsiflexion(0), mo.dorsiflexion(1), mo.hipFlexion(0), mo.hipFlexion(1), mo.thighBelowParallel(0), mo.thighBelowParallel(1), mo.kneeFrontOffset(0)*1e3, mo.kneeFrontOffset(1)*1e3))
            println("t=%.2f pelvis=(%.3f %.3f %.3f) knee %.1f/%.1f dorsi %.1f/%.1f hip %.1f thigh %.1f lean %.1f margin %.3f com z %.3f".format(
                t, mo.joints[0], mo.joints[1], mo.joints[2], mo.kneeAngle(0), mo.kneeAngle(1), mo.dorsiflexion(0), mo.dorsiflexion(1),
                mo.hipFlexion(0), mo.thighBelowParallel(0), mo.trunkLean(), mo.comMargin, mo.com[2]))
            t += 0.25
        }
        for (sx in listOf("f", "m")) for (cl in SquatClips.ALL) {
            val m2 = Motion3d(BodyFrameTest.load(sx))
            var bt = 0.0; var bk = -1.0; var md = 0.0; var mm = 1.0
            var tt = 0.0
            while (tt < cl.period) { m2.evaluate(cl, tt, p); if (m2.kneeAngle(0) > bk) { bk = m2.kneeAngle(0); bt = tt }; md = maxOf(md, m2.dorsiflexion(0)); mm = minOf(mm, m2.comMargin); tt += 0.02 }
            m2.evaluate(cl, bt, p)
            println("bottom $sx ${cl.id}: knee %.1f dorsi(max) %.1f thigh %.1f lean %.1f hip %.1f margin %.3f plane %.1f mm front %.1f mm".format(
                bk, md, m2.thighBelowParallel(0), m2.trunkLean(), m2.hipFlexion(0), mm, m2.kneeOffPlane(0) * 1e3, m2.kneeFrontOffset(0) * 1e3))
        }
    }
}
