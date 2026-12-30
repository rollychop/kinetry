package app.klabs.kinetry.core.human3d

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Debug only (H3D_DEBUG=1): a flat-shaded software render of the CPU-deformed body for a quick look at a clip
 * without the GL renderer: orthographic views, z-buffer, the floor as a line. Writes build/m3-preview/<id>.png.
 */
object M3Preview {
    fun sheet(mesh: KMesh, sex: String, move: Move3d, times: DoubleArray, extra: ((Motion3d, BodyDeformer) -> List<DoubleArray>)? = null, name: String = move.id,
        focus: ((Motion3d) -> DoubleArray)? = null, zoom: Double = 1.0, yawList: DoubleArray? = null) {
        val body = app.klabs.kinetry.core.render3d.PosedBody(mesh, sex)
        val mo = body.motion
        val def = body.deformer
        val pm = app.klabs.kinetry.core.render3d.PropMesh.dumbbell()
        val yaws = yawList ?: doubleArrayOf(0.0, 90.0, 35.0, 180.0)
        val cw = 260; val ch = 320
        val img = BufferedImage(cw * yaws.size, ch * times.size, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics(); g.color = Color(225, 225, 230); g.fillRect(0, 0, img.width, img.height)
        for ((ti, t) in times.withIndex()) {
            body.update(move, t)
            val tris = extra?.invoke(mo, def).orEmpty().toMutableList()
            for (k in 0 until body.propCount) {
                val m = body.propM; val o = 16 * k
                fun w(i: Int, out: DoubleArray, q: Int) {
                    val x = pm.vertices[6 * i]; val y = pm.vertices[6 * i + 1]; val z = pm.vertices[6 * i + 2]
                    for (r in 0 until 3) out[q + r] = (m[o + r] * x + m[o + 4 + r] * y + m[o + 8 + r] * z + m[o + 12 + r]).toDouble()
                }
                for (tt in 0 until pm.indices.size / 3) {
                    val e = DoubleArray(9)
                    w(pm.indices[3 * tt].toInt(), e, 0); w(pm.indices[3 * tt + 1].toInt(), e, 3); w(pm.indices[3 * tt + 2].toInt(), e, 6)
                    tris += e
                }
            }
            val fc = focus?.invoke(mo)
            for ((yi, yaw) in yaws.withIndex()) draw(img, cw * yi, ch * ti, cw, ch, def.positions, mesh.indices, yaw, tris, mo, fc, zoom)
        }
        g.color = Color.BLACK
        for ((ti, t) in times.withIndex()) g.drawString("t=%.2f".format(t), 4, ch * ti + 14)
        val out = File("build/m3-preview").apply { mkdirs() }
        ImageIO.write(img, "png", File(out, "$name-$sex.png"))
    }

    private fun draw(img: BufferedImage, ox: Int, oy: Int, w: Int, h: Int, p: DoubleArray, idx: IntArray, yawDeg: Double, extra: List<DoubleArray>, mo: Motion3d, fc: DoubleArray? = null, zoom: Double = 1.0) {
        val yaw = Math.toRadians(yawDeg); val pitch = Math.toRadians(12.0)
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        // camera looks at the body from +Z rotated by yaw about Y, tilted down by pitch
        val s = h / 2.1 * zoom
        val cx0 = fc?.get(0) ?: mo.joints[0]; val cz0 = fc?.get(2) ?: mo.joints[2]
        fun proj(x: Double, y: Double, z: Double, o: DoubleArray) {
            val dx = x - cx0; val dz = z - cz0
            val xr = cy * dx - sy * dz; val zr = sy * dx + cy * dz
            val yy = y - (fc?.get(1) ?: if (mo.joints[1] < 0.6) 0.35 else 0.85)
            val y2 = cp * yy - sp * zr; val z2 = sp * yy + cp * zr
            o[0] = w / 2 + xr * s; o[1] = (if (fc != null) 0.5 else 0.52) * h - y2 * s; o[2] = z2
        }
        val zb = DoubleArray(w * h) { -1e9 }
        val a = DoubleArray(3); val b = DoubleArray(3); val c = DoubleArray(3)
        val L = doubleArrayOf(0.4, 0.7, 0.6).let { v -> val n = sqrt(v.sumOf { it * it }); DoubleArray(3) { v[it] / n } }
        fun tri(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double, qx: Double, qy: Double, qz: Double, col: Int) {
            val ux = bx - ax; val uy = by - ay; val uz = bz - az; val vx = qx - ax; val vy = qy - ay; val vz = qz - az
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val nn = sqrt(nx * nx + ny * ny + nz * nz); if (nn < 1e-14) return
            nx /= nn; ny /= nn; nz /= nn
            val lam = 0.35 + 0.65 * kotlin.math.abs(nx * L[0] + ny * L[1] + nz * L[2])
            proj(ax, ay, az, a); proj(bx, by, bz, b); proj(qx, qy, qz, c)
            val minX = maxOf(0, minOf(a[0], b[0], c[0]).toInt()); val maxX = minOf(w - 1, maxOf(a[0], b[0], c[0]).toInt() + 1)
            val minY = maxOf(0, minOf(a[1], b[1], c[1]).toInt()); val maxY = minOf(h - 1, maxOf(a[1], b[1], c[1]).toInt() + 1)
            val den = (b[1] - c[1]) * (a[0] - c[0]) + (c[0] - b[0]) * (a[1] - c[1]); if (kotlin.math.abs(den) < 1e-12) return
            val r = ((col shr 16) and 255) * lam; val gg = ((col shr 8) and 255) * lam; val bb = (col and 255) * lam
            val rgb = (r.toInt() shl 16) or (gg.toInt() shl 8) or bb.toInt()
            for (y in minY..maxY) for (x in minX..maxX) {
                val px = x + 0.5; val py = y + 0.5
                val l1 = ((b[1] - c[1]) * (px - c[0]) + (c[0] - b[0]) * (py - c[1])) / den
                val l2 = ((c[1] - a[1]) * (px - c[0]) + (a[0] - c[0]) * (py - c[1])) / den
                val l3 = 1 - l1 - l2
                if (l1 < 0 || l2 < 0 || l3 < 0) continue
                val z = l1 * a[2] + l2 * b[2] + l3 * c[2]
                if (z > zb[y * w + x]) { zb[y * w + x] = z; img.setRGB(ox + x, oy + y, rgb) }
            }
        }
        // floor grid first (no depth), then the body
        // floor line and a grid mark every 10 cm
        val gr = img.createGraphics(); gr.color = Color(90, 90, 160)
        for (k in -10..10) {
            proj(cx0 + k * 0.1, 0.0, cz0 - 1.0, a); proj(cx0 + k * 0.1, 0.0, cz0 + 1.0, b)
            gr.drawLine(ox + a[0].toInt(), oy + a[1].toInt(), ox + b[0].toInt(), oy + b[1].toInt())
            proj(cx0 - 1.0, 0.0, cz0 + k * 0.1, a); proj(cx0 + 1.0, 0.0, cz0 + k * 0.1, b)
            gr.drawLine(ox + a[0].toInt(), oy + a[1].toInt(), ox + b[0].toInt(), oy + b[1].toInt())
        }
        for (t in 0 until idx.size / 3) {
            val i = idx[3 * t]; val j = idx[3 * t + 1]; val k = idx[3 * t + 2]
            tri(p[3 * i], p[3 * i + 1], p[3 * i + 2], p[3 * j], p[3 * j + 1], p[3 * j + 2], p[3 * k], p[3 * k + 1], p[3 * k + 2], 0xd8a080)
        }
        for (e in extra) tri(e[0], e[1], e[2], e[3], e[4], e[5], e[6], e[7], e[8], 0x404048)
    }
}
