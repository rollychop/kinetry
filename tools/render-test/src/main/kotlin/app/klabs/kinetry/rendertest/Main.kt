package app.klabs.kinetry.rendertest

import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMuscles
import app.klabs.kinetry.core.human3d.MuscleMap
import app.klabs.kinetry.core.content.Muscle
import app.klabs.kinetry.core.human3d.BakedMove
import app.klabs.kinetry.core.human3d.KMove
import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.Prop
import app.klabs.kinetry.core.render3d.KProp
import app.klabs.kinetry.core.render3d.GL
import app.klabs.kinetry.core.render3d.Gles
import app.klabs.kinetry.core.render3d.HumanRenderer
import app.klabs.kinetry.core.render3d.Ktx1
import app.klabs.kinetry.core.render3d.Mat4
import app.klabs.kinetry.core.render3d.OrbitCamera
import app.klabs.kinetry.core.render3d.RenderTier
import app.klabs.kinetry.core.render3d.StudioProbe
import app.klabs.kinetry.core.render3d.ViewerController
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.system.exitProcess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The baked moves (packs P2: tools/content/moves, listed in tools/content/moves-src.json), as the app downloads and
 * plays them: each body and LOD plays its own file. Moves are named here by their LOD0 female file; [variant] gives
 * the one a renderer's body and LOD plays.
 */
private object Baked {
    private val root = File("tools/content")
    private val src by lazy { Json.parseToJsonElement(File(root, "moves-src.json").readText()).jsonObject }
    private val cache = HashMap<String, BakedMove>()
    fun load(id: String, sex: String = "f", lod: Int = 0): BakedMove = cache.getOrPut("$id/$sex/$lod") {
        val m = src["moves"]!!.jsonArray.map { it.jsonObject }.first { it["id"]!!.jsonPrimitive.content == id }
        val key = if (lod == 0) sex else "${sex}_lod$lod"
        KMove.read(File(root, "moves/" + m["files"]!!.jsonObject[key]!!.jsonObject["file"]!!.jsonPrimitive.content).readBytes(), id)
    }
    /** The moves M3 added (all but the M2 squat and chair), in the order of their goldens. */
    val M3 by lazy { src["moves"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.filter { it != "squat" && it != "chair_pose" }.map { load(it) } }
    val prop: KProp by lazy { KProp.read(File(root, "moves/" + src["props"]!!.jsonArray[0].jsonObject["file"]!!.jsonPrimitive.content).readBytes()) }
    val variantOf = HashMap<HumanRenderer, Pair<String, Int>>()
    fun variant(m: Move3d, r: HumanRenderer): Move3d = variantOf[r]?.let { (sx, lod) -> load(m.id, sx, lod) } ?: m
}

/** Plays [m] as this renderer's body and LOD has it baked. */
private fun HumanRenderer.play(m: Move3d) = setClip(Baked.variant(m, this))

/**
 * Renders the 3D human with the app's own renderer on Mesa llvmpipe (R11b) and:
 * 1. writes the golden set (5 views x squat top/bottom x both bodies, the low tier, dark look, 4 skin tones) and
 *    compares it with tools/render-test/goldens (at most 0.5 % of pixels may differ by more than 8/255);
 * 2. writes a 6 s orbit (one full turn while the squat plays) as frames for an MP4 + GIF (the UI critic watches it);
 * 3. writes the posters the app's Roborazzi screenshots show in place of the GL view, and a review sheet;
 * 4. checks GL errors, that the body is drawn (not an empty frame) and the per-frame CPU time.
 *
 *   run --args="<packs dir> <out dir> [goldens dir] [--write-goldens]"
 */
fun main(args: Array<String>) {
    if (args.size < 2) { System.err.println("usage: <packs> <out> [goldens] [--write-goldens]"); exitProcess(2) }
    val packs = File(args[0]); val out = File(args[1]).apply { mkdirs() }
    val goldens = args.getOrNull(2)?.takeIf { !it.startsWith("--") }?.let(::File)
    val writeGoldens = "--write-goldens" in args
    println(HeadlessEgl.start())
    val gl = LwjglGles()
    val probe = StudioProbe.read(File(packs, "studio-probe.kprb").readBytes())
    val failures = ArrayList<String>()
    val report = StringBuilder()

    fun renderer(sex: String, lod: Int, albedo: Ktx1? = null): HumanRenderer {
        val dir = File(packs, "body-$sex")
        fun ktx(n: String) = Ktx1.read(File(dir, n).readBytes())
        fun kmesh(n: String) = KMesh.read(File(dir, n).readBytes())
        // the albedo's own skin colour, from the pack's body.json (as the manifest pins it)
        val skin = Regex("\"albedo_skin_srgb\"\\s*:\\s*\\[\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)")
            .find(File(dir, "body.json").readText())?.groupValues?.drop(1)?.map { it.toInt() }?.toIntArray()
        val assets = HumanRenderer.Assets(
            kmesh("body-$sex-lod$lod.kmesh"), sex, albedo ?: ktx("albedo.ktx"), probe,
            skinMask = ktx("skinmask.ktx"), skinSrgb = skin,
            parts = listOf(
                HumanRenderer.Part(HumanRenderer.Part.Kind.EYES, kmesh("body-$sex-eyes.kmesh"), ktx("eyes.ktx")),
                HumanRenderer.Part(HumanRenderer.Part.Kind.HAIR, kmesh("body-$sex-hair.kmesh"), ktx("hair.ktx")),
            ),
            // as the app: the v3 normal map on the high tier (LOD0) only, when the pack has one
            normalMap = File(dir, "normal.ktx").takeIf { lod == 0 && it.isFile }?.let { Ktx1.read(it.readBytes()) },
            // as the app: the v4 baked occlusion on every tier, when the pack has one
            ao = File(dir, "ao.ktx").takeIf { it.isFile }?.let { Ktx1.read(it.readBytes()) },
            // packs P2: our dumbbell, from its .kprop as the app downloads it
            prop = Baked.prop,
        )
        return HumanRenderer(gl).also { it.setup(assets); Baked.variantOf[it] = sex to lod }
    }

    val clip = Baked.load("squat")
    val bottom = ViewerController.bottomTime(clip)
    val gw = 320; val gh = 240
    val goldenSet = LinkedHashMap<String, BufferedImage>()

    for (sex in listOf("f", "m")) {
        val r = renderer(sex, RenderTier.HIGH.lod)
        r.play(clip)
        val target = Target(gl, gw, gh, RenderTier.HIGH.samples)
        for ((tName, t) in listOf("top" to 0.0, "bottom" to bottom)) {
            r.pose(t)
            for (p in OrbitCamera.Preset.entries) {
                val cam = OrbitCamera(); cam.preset(p, instant = true)
                goldenSet["$sex-${p.name.lowercase()}-$tName"] = target.render(r, cam, HumanRenderer.Look.LIGHT)
            }
        }
        // dark look and the four skin tones, three-quarter at the bottom
        val cam = OrbitCamera()
        goldenSet["$sex-dark-bottom"] = target.render(r, cam, HumanRenderer.Look.DARK)
        if (sex == "f") {
            for (tone in HumanRenderer.SKIN_TONES.indices) {
                r.setTone(tone)
                goldenSet["f-tone$tone-bottom"] = target.render(r, cam, HumanRenderer.Look.LIGHT)
            }
            r.setTone(0)
        }
        // CPU time per animated frame (pose: deformation + normals + upload + shadow) on this runner
        val n = 120
        val t0 = System.nanoTime()
        for (i in 0 until n) r.pose(i / 60.0)
        target.render(r, cam, HumanRenderer.Look.LIGHT)
        report.append("body-$sex LOD0: pose (CPU deform + upload + shadow mask) ${"%.2f".format((System.nanoTime() - t0) / 1e6 / n)} ms/frame on llvmpipe\n")
        r.checkError("goldens $sex")
        target.release(); r.release()
    }
    // M3 moves: each at its still pose (the bottom of a lunge, push-up or curl; mid-stance for a gait), three-quarter,
    // both bodies, so a solver change that moves a hand, a foot or a dumbbell shows as a golden diff
    for (sex in listOf("f", "m")) {
        val r = renderer(sex, RenderTier.HIGH.lod)
        val target = Target(gl, gw, gh, RenderTier.HIGH.samples)
        for (m in Baked.M3) {
            r.play(m); r.pose(ViewerController.bottomTime(m))
            goldenSet["$sex-m3-${m.id}"] = target.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT)
        }
        // a second pose from the side for the moves whose other half matters: the push-up's top, the lunge's step
        // out, the walk's swing (a third of the stride on), so a hand, a foot or a swing leg that moves shows too
        for ((m, t) in listOf(Baked.load("push_up") to 0.0, Baked.load("lunge") to 0.35 * Baked.load("lunge").period, Baked.load("walk") to 0.33 * Baked.load("walk").period)) {
            r.play(m); r.pose(t)
            val cam = OrbitCamera(); cam.preset(OrbitCamera.Preset.SIDE, instant = true)
            goldenSet["$sex-m3-${m.id}-side"] = target.render(r, cam, HumanRenderer.Look.LIGHT)
        }
        r.checkError("m3 goldens $sex")
        target.release(); r.release()
    }
    // low tier: LOD1, 2x MSAA
    run {
        val r = renderer("f", RenderTier.LOW.lod)
        r.play(clip); r.pose(bottom)
        val target = Target(gl, gw, gh, RenderTier.LOW.samples)
        goldenSet["f-low-three_quarter-bottom"] = target.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT)
        target.release(); r.release()
    }

    // M4 Muscles mode (when the muscles packs were fetched): the squat's bottom with its highlight (quads and glutes
    // main, hamstrings and adductors helping), front, back and three-quarter, both bodies, the low tier and dark;
    // plus the posters, a review sheet and a tap-to-name check through the viewer clock
    val musclesNew = HashSet<String>()
    if (File(packs, "muscles-f").isDirectory) {
        fun muscles(sex: String, lod: Int) = KMuscles.read(File(packs, "muscles-$sex/muscles-$sex-lod$lod.kmus").readBytes())
        val main = listOf(Muscle.QUADS, Muscle.GLUTES); val help = listOf(Muscle.HAMSTRINGS, Muscle.ADDUCTORS)
        fun setUp(r: HumanRenderer, m: KMuscles) {
            r.setMuscles(m)
            r.setHighlight(FloatArray(m.groups.size).also { MuscleMap.levelsFor(m.groups, main, help, it) })
            r.showMuscles = true
        }
        val mreview = File(out, "review-muscles").apply { mkdirs() }
        val big = Target(gl, 800, 600, 4)
        for (sex in listOf("f", "m")) {
            val r = renderer(sex, RenderTier.HIGH.lod)
            setUp(r, muscles(sex, RenderTier.HIGH.lod))
            r.play(clip)
            val target = Target(gl, gw, gh, RenderTier.HIGH.samples)
            for ((tName, t) in listOf("top" to 0.0, "bottom" to bottom)) {
                r.pose(t)
                for (p in listOf(OrbitCamera.Preset.FRONT, OrbitCamera.Preset.THREE_QUARTER, OrbitCamera.Preset.BACK)) {
                    val cam = OrbitCamera(); cam.preset(p, instant = true)
                    goldenSet["mus-$sex-${p.name.lowercase()}-$tName"] = target.render(r, cam, HumanRenderer.Look.LIGHT)
                    musclesNew += "mus-$sex-${p.name.lowercase()}-$tName"
                }
            }
            goldenSet["mus-$sex-dark-bottom"] = target.render(r, OrbitCamera(), HumanRenderer.Look.DARK); musclesNew += "mus-$sex-dark-bottom"
            // nothing lit (a full-body move): every muscle in its own colour
            r.setHighlight(FloatArray(0)); r.pose(bottom)
            goldenSet["mus-$sex-unlit-bottom"] = target.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT); musclesNew += "mus-$sex-unlit-bottom"
            setUp(r, muscles(sex, RenderTier.HIGH.lod))
            val n = 120; val t0 = System.nanoTime()
            for (i in 0 until n) r.pose(i / 60.0)
            report.append("body-$sex LOD0 + muscles: pose ${"%.2f".format((System.nanoTime() - t0) / 1e6 / n)} ms/frame on llvmpipe\n")
            // the review sheet: every preset at top, middle and bottom, 800x600, plus a 3x close on the thigh and back
            for ((tName, t) in listOf("top" to 0.0, "mid" to 1.0, "bottom" to bottom)) {
                r.pose(t)
                for (p in OrbitCamera.Preset.entries) {
                    val cam = OrbitCamera(); cam.preset(p, instant = true)
                    ImageIO.write(big.render(r, cam, HumanRenderer.Look.LIGHT), "png", File(mreview, "$sex-${p.name.lowercase()}-$tName.png"))
                }
            }
            r.pose(bottom)
            for ((name, preset, joint) in listOf(Triple("thigh", OrbitCamera.Preset.THREE_QUARTER, 14), Triple("back", OrbitCamera.Preset.BACK, 2), Triple("shoulder", OrbitCamera.Preset.THREE_QUARTER, 7))) {
                val j = r.body.joints
                val cam = OrbitCamera(); cam.preset(preset, instant = true); cam.aspect = 4f / 3f; cam.setFit(r.fit); cam.setZoom(2.5f)
                cam.setTarget(j[3 * joint].toFloat(), j[3 * joint + 1].toFloat(), j[3 * joint + 2].toFloat(), instant = true)
                ImageIO.write(big.render(r, cam, HumanRenderer.Look.LIGHT), "png", File(mreview, "closeup-$sex-$name.png"))
            }
            ImageIO.write(big.render(r, OrbitCamera(), HumanRenderer.Look.DARK), "png", File(mreview, "$sex-three_quarter-bottom-dark.png"))
            // logo review M1: the glass skin takes no colour from the clothes (the print showed on the muscles as a
            // tattoo). The same close-ups on the logo prints with the albedo swapped for flat magenta: on the cloth
            // (the middle of the shirt around the print) the two must match within a few levels
            run {
                val flat = renderer(sex, RenderTier.HIGH.lod, albedo = solidEtc2(255, 0, 255))
                setUp(flat, muscles(sex, RenderTier.HIGH.lod)); flat.play(clip)
                r.pose(0.0); flat.pose(0.0)
                for ((name, preset, lift) in logoShots(sex).filter { it.first == "logo-back" || (sex == "m" && it.first == "logo-chest") }) {
                    val j = r.body.joints
                    val cam = OrbitCamera(); cam.preset(preset, instant = true); cam.aspect = 4f / 3f; cam.setFit(r.fit); cam.setZoom(3f)
                    cam.setTarget(j[3 * 4].toFloat(), j[3 * 4 + 1].toFloat() + lift, j[3 * 4 + 2].toFloat(), instant = true)
                    val a = big.render(r, cam, HumanRenderer.Look.LIGHT)
                    val b = big.render(flat, cam, HumanRenderer.Look.LIGHT)
                    ImageIO.write(a, "png", File(mreview, "closeup-$sex-$name.png"))
                    var over = 0; var n = 0; var maxd = 0
                    val (x0, x1) = (a.width * 0.42).toInt() to (a.width * 0.58).toInt()
                    val (y0, y1) = (a.height * 0.40).toInt() to (a.height * 0.60).toInt()
                    for (y in y0 until y1) for (x in x0 until x1) {
                        val d = rgbDist(a.getRGB(x, y), b.getRGB(x, y)); n++
                        if (d > 3) over++
                        if (d > maxd) maxd = d
                    }
                    report.append("Muscles glass vs clothes, $sex $name: $over of $n px over 3/255 (max $maxd)\n")
                    if (over > n / 200) failures += "Muscles mode shows the clothes' colour on the $sex $name: $over of $n px over 3/255"
                }
                flat.release(); r.pose(bottom)
            }
            // tap to name: a tap on the left thigh at the bottom names a thigh muscle (left side)
            run {
                val ctl = ViewerController(clip, reduceMotion = true)
                var got: Pair<Int, Int>? = null
                ctl.camera.onNamed = { g, sd -> got = g to sd }
                var nanos = 1_000_000_000L
                ctl.frame(nanos); r.pose(ctl.time)
                big.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
                val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
                ctl.camera.viewProj(vp, 0, e)
                val j = r.body.joints
                // aim at the middle of the posed left rectus femoris (the muscle's own vertices), so the ray meets the
                // front of the thigh on both bodies whatever the belly or the kneecap do at the squat's bottom
                val mm = muscles(sex, 0)
                val rf = mm.groups.indexOf("rectus_femoris")
                val mv = r.body.muscleVertices
                var sx = 0.0; var sy = 0.0; var sz = 0.0; var n = 0
                for (v in 0 until mm.vertexCount) {
                    if ((mm.group[v].toInt() and 0xFF) != rf || (mm.flags[v].toInt() and 3) != 1) continue
                    sx += mv[6 * v]; sy += mv[6 * v + 1]; sz += mv[6 * v + 2]; n++
                }
                check(n > 0) { "no left rectus femoris in the $sex muscles" }
                val x = sx / n; val y = sy / n; val z = sz / n
                Mat4.transform(vp, 0, x.toFloat(), y.toFloat(), z.toFloat(), q)
                ctl.tapName(q[0] / q[3], q[1] / q[3])
                nanos += 16_666_667L; ctl.frame(nanos)
                big.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
                val m = muscles(sex, 0)
                val key = got?.let { m.groups.getOrNull(it.first) }
                report.append("tap on the $sex left thigh named $key (side ${got?.second})\n")
                if (key == null || key !in setOf("rectus_femoris", "vastus_lateralis", "vastus_medialis", "sartorius", "adductor_longus", "tensor_fasciae_latae", "gracilis", "vastus_intermedius")) failures += "tap on the $sex thigh named $key"
            }
            // UI critique M4 #1: Main and Also read apart on the body itself. The same muscle, light and view drawn at
            // level 1 and at 0.5 (another group lit, so the rest is greyed as in use); its pixels are where those
            // frames differ from one with it unlit; their mean L* must differ by MAIN_ALSO_MIN_DL
            run {
                val m = muscles(sex, 0)
                val other = m.groups.indexOf("triceps")
                for ((key, preset) in listOf("gluteus_maximus" to OrbitCamera.Preset.BACK, "vastus_lateralis" to OrbitCamera.Preset.SIDE)) {
                    val g = m.groups.indexOf(key)
                    fun at(x: Float): BufferedImage {
                        r.setHighlight(FloatArray(m.groups.size).also { it[other] = 1f; it[g] = x })
                        r.pose(bottom)
                        val cam = OrbitCamera(); cam.preset(preset, instant = true)
                        return target.render(r, cam, HumanRenderer.Look.LIGHT)
                    }
                    val off = at(0f); val main1 = at(1f); val also1 = at(0.5f)
                    var sm = 0.0; var sa = 0.0; var n = 0
                    for (y in 0 until off.height) for (x in 0 until off.width) {
                        val a = main1.getRGB(x, y); val b = also1.getRGB(x, y); val o = off.getRGB(x, y)
                        if (rgbDist(a, o) < 30 || rgbDist(b, o) < 30) continue
                        sm += lstar(a); sa += lstar(b); n++
                    }
                    val dl = if (n > 0) (sa - sm) / n else 0.0
                    report.append("Main vs Also, $sex $key (${preset.name.lowercase()}): $n px, L* main ${"%.1f".format(sm / maxOf(n, 1))}, also ${"%.1f".format(sa / maxOf(n, 1))}, gap ${"%.1f".format(dl)}\n")
                    if (n < 100 || dl < MAIN_ALSO_MIN_DL) failures += "Main vs Also too close on the $sex $key: L* gap ${"%.1f".format(dl)} over $n px (need $MAIN_ALSO_MIN_DL)"
                }
                setUp(r, muscles(sex, RenderTier.HIGH.lod))
            }
            // S1: a dumbbell behind or inside the glass skin shows through it (the sumo bell between the legs from
            // behind, the goblet bell at the chest from the side), drawn opaque before the skin
            for ((m, preset) in listOf(Baked.load("squat_sumo") to OrbitCamera.Preset.BACK, Baked.load("squat_goblet") to OrbitCamera.Preset.SIDE)) {
                r.play(m); r.pose(ViewerController.bottomTime(m))
                val cam = OrbitCamera(); cam.preset(preset, instant = true)
                val k = "mus-$sex-${m.id}-${preset.name.lowercase()}"
                goldenSet[k] = target.render(r, cam, HumanRenderer.Look.LIGHT); musclesNew += k
            }
            r.play(clip); r.pose(bottom)
            r.checkError("muscles $sex")
            if (sex == "f") {
                // posters for the UI screenshots: inline 4:3 and full screen, light and dark
                val pdir = File(out, "posters").apply { mkdirs() }
                val tall = Target(gl, 540, 1080, 4)
                // the inline card is square in Muscles mode (UI critique M4 #5)
                val square = Target(gl, 800, 800, 4)
                r.pose(bottom)
                for (look in listOf(HumanRenderer.Look.LIGHT, HumanRenderer.Look.DARK)) {
                    val l = if (look == HumanRenderer.Look.DARK) "dark" else "light"
                    ImageIO.write(square.render(r, OrbitCamera().apply { aspect = 1f }, look), "png", File(pdir, "h3d-poster-muscles-$l.png"))
                    ImageIO.write(tall.render(r, OrbitCamera().apply { insetTop = 0.11f; insetBottom = 0.40f }, look), "png", File(pdir, "h3d-poster-muscles-full-$l.png"))
                    // at 1.6x text the full-screen controls take their cap (45 % plus the navigation bar)
                    ImageIO.write(tall.render(r, OrbitCamera().apply { insetTop = 0.11f; insetBottom = 0.50f }, look), "png", File(pdir, "h3d-poster-muscles-full-big-$l.png"))
                }
                tall.release(); square.release()
            }
            run {
                // the orbit in Muscles mode: one turn in 6 s while the squat plays
                val odir = File(out, if (sex == "f") "orbit-muscles" else "orbit-muscles-m").apply { mkdirs() }
                val ot = Target(gl, 540, 720, 4)
                val ctl = ViewerController(clip, reduceMotion = false)
                var nanos = 1_000_000_000L
                ctl.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
                for (i in 0 until 180) {
                    ctl.drag(2f, 0f)
                    val d = ctl.frame(nanos)
                    if (d.pose) r.pose(ctl.time)
                    ImageIO.write(ot.render(r, ctl.camera, HumanRenderer.Look.LIGHT), "png", File(odir, "f%03d.png".format(i)))
                    nanos += 33_333_333L
                }
                ot.release()
                r.play(clip)
            }
            target.release(); r.release()
        }
        // low tier: LOD1 body + LOD1 muscles, 2x MSAA
        run {
            val r = renderer("f", RenderTier.LOW.lod)
            setUp(r, muscles("f", RenderTier.LOW.lod))
            r.play(clip); r.pose(bottom)
            val target = Target(gl, gw, gh, RenderTier.LOW.samples)
            goldenSet["mus-f-low-three_quarter-bottom"] = target.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT); musclesNew += "mus-f-low-three_quarter-bottom"
            val n = 120; val t0 = System.nanoTime()
            for (i in 0 until n) r.pose(i / 60.0)
            report.append("body-f LOD1 + muscles LOD1: pose ${"%.2f".format((System.nanoTime() - t0) / 1e6 / n)} ms/frame on llvmpipe\n")
            target.release(); r.release()
        }
        big.release()
    } else {
        report.append("no muscles packs: Muscles mode not rendered\n")
    }

    // non-empty: the body must change a good share of the frame away from the empty studio
    for ((k, img) in goldenSet) {
        val frac = bodyFraction(img)
        report.append("$k body pixels ${"%.1f".format(100 * frac)} %\n")
        if (frac < 0.01) failures += "$k: body not drawn (${"%.2f".format(100 * frac)} % of pixels)"
    }
    val gdir = File(out, "goldens").apply { mkdirs() }
    for ((k, img) in goldenSet) ImageIO.write(img, "png", File(gdir, "$k.png"))
    if (goldens != null) {
        if (writeGoldens) {
            goldens.mkdirs()
            for ((k, img) in goldenSet) ImageIO.write(img, "png", File(goldens, "$k.png"))
            report.append("goldens written to $goldens\n")
        } else if (goldens.isDirectory && goldens.listFiles().orEmpty().any { it.name.endsWith(".png") }) {
            for ((k, img) in goldenSet) {
                val f = File(goldens, "$k.png")
                // a Muscles mode golden not committed yet (M4's first run) is reported, not failed
                if (!f.isFile && k in musclesNew) { report.append("$k: no golden yet\n"); continue }
                if (!f.isFile) { failures += "$k: no golden"; continue }
                val want = ImageIO.read(f)
                val (frac, maxd) = diff(img, want)
                report.append("$k vs golden: ${"%.3f".format(100 * frac)} % pixels over 8/255 (max $maxd)\n")
                if (frac > 0.005) failures += "$k differs from its golden in ${"%.2f".format(100 * frac)} % of pixels"
            }
        } else {
            report.append("no goldens committed yet: compare skipped\n")
        }
    }

    // posters for the UI screenshots (4:3 card, light and dark), and a bigger review sheet for the UI critic
    run {
        val r = renderer("f", 0)
        r.play(clip); r.pose(0.0)
        val big = Target(gl, 800, 600, 4)
        val pdir = File(out, "posters").apply { mkdirs() }
        ImageIO.write(big.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT), "png", File(pdir, "h3d-poster-light.png"))
        ImageIO.write(big.render(r, OrbitCamera(), HumanRenderer.Look.DARK), "png", File(pdir, "h3d-poster-dark.png"))
        val tall = Target(gl, 540, 1080, 4)
        // full screen frames the body between the top bar and the bottom controls, as the app does (about 11 % and 27 %)
        fun fullCam() = OrbitCamera().apply { insetTop = 0.11f; insetBottom = 0.27f }
        ImageIO.write(tall.render(r, fullCam(), HumanRenderer.Look.LIGHT), "png", File(pdir, "h3d-poster-full-light.png"))
        ImageIO.write(tall.render(r, fullCam(), HumanRenderer.Look.DARK), "png", File(pdir, "h3d-poster-full-dark.png"))
        tall.release()
        val review = File(out, "review").apply { mkdirs() }
        for (sex in listOf("f", "m")) {
            val rr = if (sex == "f") r else renderer("m", 0).also { it.play(clip) }
            for ((tName, t) in listOf("top" to 0.0, "mid" to 1.0, "bottom" to bottom)) {
                rr.pose(t)
                for (p in OrbitCamera.Preset.entries) {
                    val cam = OrbitCamera(); cam.preset(p, instant = true)
                    ImageIO.write(big.render(rr, cam, HumanRenderer.Look.LIGHT), "png", File(review, "$sex-${p.name.lowercase()}-$tName.png"))
                }
            }
            // close views: zoom 3x (face, knees)
            rr.pose(bottom)
            val cam = OrbitCamera(); cam.preset(OrbitCamera.Preset.THREE_QUARTER, true); cam.setZoom(3f)
            ImageIO.write(big.render(rr, cam, HumanRenderer.Look.LIGHT), "png", File(review, "$sex-zoom3-bottom.png"))
            if (rr !== r) rr.release()
        }
        // close-ups through the app's own path: zoom 3x with the target on the part (what a double-tap or a pinch toward
        // it gives), rendered at 2x and kept whole: face, hair (back, side), knee, shoulder, armpit
        val hi = Target(gl, 1600, 1200, 4)
        for (sex in listOf("f", "m")) {
            val rr = if (sex == "f") r else renderer("m", 0)
            rr.play(clip)
            val shots = listOf(
                Triple("face", 0.0, Triple(OrbitCamera.Preset.FRONT, 5, 0.06f)),
                Triple("face34", 0.0, Triple(OrbitCamera.Preset.THREE_QUARTER, 5, 0.06f)),
                Triple("hair-back", 0.0, Triple(OrbitCamera.Preset.BACK, 5, 0.04f)),
                Triple("hair-side", 0.0, Triple(OrbitCamera.Preset.SIDE, 5, 0.04f)),
                Triple("knee", bottom, Triple(OrbitCamera.Preset.THREE_QUARTER, 15, 0f)),
                Triple("shoulder", bottom, Triple(OrbitCamera.Preset.THREE_QUARTER, 7, 0f)),
                Triple("armpit", bottom, Triple(OrbitCamera.Preset.SIDE, 7, -0.05f)),
                Triple("back", bottom, Triple(OrbitCamera.Preset.BACK, 3, 0f)),
            ) + logoShots(sex).map { (name, preset, lift) -> Triple(name, if (name.endsWith("34") || name.endsWith("bottom")) bottom else 0.0, Triple(preset, 4, lift)) }
            // the Deep tone (the darkest, where the baked occlusion and the lower exposure show most) on the face and
            // the back at the squat's bottom, next to the Light ones
            val deep = setOf("face34", "back", "shoulder", "logo-back")
            for (tone in listOf(0, HumanRenderer.SKIN_TONES.lastIndex)) {
                rr.setTone(tone)
                for ((name, t, view) in shots) {
                    if (tone != 0 && name !in deep) continue
                    rr.pose(t)
                    val (preset, joint, lift) = view
                    val j = rr.body.joints
                    val cam = OrbitCamera(); cam.preset(preset, instant = true)
                    cam.aspect = 4f / 3f; cam.setFit(rr.fit); cam.setZoom(3f)
                    cam.setTarget(j[3 * joint].toFloat(), j[3 * joint + 1].toFloat() + lift, j[3 * joint + 2].toFloat(), instant = true)
                    val suffix = if (tone == 0) "" else "-deep"
                    ImageIO.write(hi.render(rr, cam, HumanRenderer.Look.LIGHT), "png", File(review, "closeup-$sex-$name$suffix.png"))
                }
                if (tone != 0) {
                    rr.pose(bottom)
                    ImageIO.write(big.render(rr, OrbitCamera(), HumanRenderer.Look.LIGHT), "png", File(review, "$sex-three_quarter-bottom-deep.png"))
                    val back = OrbitCamera(); back.preset(OrbitCamera.Preset.BACK, instant = true)
                    ImageIO.write(big.render(rr, back, HumanRenderer.Look.LIGHT), "png", File(review, "$sex-back-bottom-deep.png"))
                }
            }
            rr.setTone(0)
            if (rr !== r) rr.release()
        }
        // the app's 3x on a standing body in the portrait full-screen view: target at the head joint (a pinch toward the
        // face), and a double-tap on the face from the default 1x view, run through the viewer clock until it settles
        val tallHi = Target(gl, 720, 1440, 4)
        run {
            r.play(clip); r.pose(0.0)
            val cam = OrbitCamera(); cam.preset(OrbitCamera.Preset.FRONT, true)
            cam.aspect = 0.5f; cam.setFit(r.fit); cam.setZoom(3f)
            val j = r.body.joints
            cam.setTarget(j[15].toFloat(), j[16].toFloat() + 0.06f, j[17].toFloat(), instant = true)
            ImageIO.write(tallHi.render(r, cam, HumanRenderer.Look.LIGHT), "png", File(review, "full-f-3x-face.png"))
            val ctl = ViewerController(clip, reduceMotion = false)
            ctl.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
            var nanos = 1_000_000_000L
            ctl.setPlaying(false)
            // first frame: find where the face is on screen, then double-tap it
            ctl.frame(nanos); r.pose(ctl.time)
            tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
            val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
            ctl.camera.viewProj(vp, 0, e)
            Mat4.transform(vp, 0, j[15].toFloat(), j[16].toFloat() + 0.05f, j[17].toFloat() + 0.09f, q)
            ctl.doubleTap(q[0] / q[3], q[1] / q[3])
            var frames = 0
            do {
                nanos += 16_666_667L
                val d = ctl.frame(nanos)
                if (d.pose) r.pose(ctl.time)
                if (d.draw) tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
                frames++
            } while ((d.keepTicking || ctl.camera.moving) && frames < 300)
            report.append("double-tap on the face: settled in $frames frames at zoom ${ctl.camera.zoom} (follow ${ctl.camera.followTri >= 0})\n")
            if (ctl.camera.followTri < 0 || ctl.camera.zoom < 2.99f) failures += "double-tap on the face did not focus it"
            ImageIO.write(tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT), "png", File(review, "full-f-doubletap-face.png"))
            // and on the knee at the bottom of the squat, from the reset view
            ctl.reset(); repeat(60) { nanos += 16_666_667L; ctl.frame(nanos) }
            r.pose(bottom)
            tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
            ctl.camera.viewProj(vp, 0, e)
            val jb = r.body.joints
            Mat4.transform(vp, 0, jb[45].toFloat(), jb[46].toFloat(), jb[47].toFloat() + 0.05f, q)
            ctl.doubleTap(q[0] / q[3], q[1] / q[3])
            frames = 0
            do {
                nanos += 16_666_667L
                val d = ctl.frame(nanos)
                if (d.draw) tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT)
                frames++
            } while ((d.keepTicking || ctl.camera.moving) && frames < 300)
            report.append("double-tap on the knee: settled in $frames frames (follow ${ctl.camera.followTri >= 0})\n")
            ImageIO.write(tallHi.render(r, ctl.camera, HumanRenderer.Look.LIGHT), "png", File(review, "full-f-doubletap-knee.png"))
        }
        tallHi.release()
        hi.release()
        r.play(clip)
        // every squat-family clip, three-quarter at its bottom
        for (c in listOf("squat", "squat_goblet", "squat_sumo", "chair_pose").map { Baked.load(it) }) {
            r.play(c); r.pose(ViewerController.bottomTime(c))
            ImageIO.write(big.render(r, OrbitCamera(), HumanRenderer.Look.LIGHT), "png", File(review, "f-clip-${c.id}-bottom.png"))
        }
        // M3: every move at its still pose and its start, three-quarter and side, both bodies; the dumbbell moves dark too
        val m3 = File(out, "review-m3").apply { mkdirs() }
        for (sex in listOf("f", "m")) {
            val rr = if (sex == "f") r else renderer("m", 0)
            for (m in Baked.M3) {
                rr.play(m)
                for ((tName, t) in listOf("still" to ViewerController.bottomTime(m), "start" to 0.0)) {
                    rr.pose(t)
                    for (p in listOf(OrbitCamera.Preset.THREE_QUARTER, OrbitCamera.Preset.SIDE)) {
                        val cam = OrbitCamera(); cam.preset(p, instant = true)
                        ImageIO.write(big.render(rr, cam, HumanRenderer.Look.LIGHT), "png", File(m3, "$sex-${m.id}-$tName-${p.name.lowercase()}.png"))
                    }
                }
                if (m.prop != Prop.NONE && sex == "f") {
                    rr.pose(ViewerController.bottomTime(m))
                    ImageIO.write(big.render(rr, OrbitCamera(), HumanRenderer.Look.DARK), "png", File(m3, "f-${m.id}-still-dark.png"))
                }
            }
            if (sex == "m") rr.release()
        }
        // posters for the M3 UI screenshots: the curl (a dumbbell) and the walk (the credit), inline and full screen
        val tallM3 = Target(gl, 540, 1080, 4)
        for (m in listOf(Baked.load("curl"), Baked.load("walk"))) {
            r.play(m); r.pose(ViewerController.bottomTime(m))
            for (look in listOf(HumanRenderer.Look.LIGHT, HumanRenderer.Look.DARK)) {
                val l = if (look == HumanRenderer.Look.DARK) "dark" else "light"
                ImageIO.write(big.render(r, OrbitCamera(), look), "png", File(pdir, "h3d-poster-${m.id}-$l.png"))
                ImageIO.write(tallM3.render(r, fullCam(), look), "png", File(pdir, "h3d-poster-${m.id}-full-$l.png"))
                // at 1.6x text the chips, play row and credit cover about 43 % (UI critique 4): framed above them
                val bigCam = OrbitCamera().apply { insetTop = 0.11f; insetBottom = 0.44f }
                ImageIO.write(tallM3.render(r, bigCam, look), "png", File(pdir, "h3d-poster-${m.id}-full-big-$l.png"))
            }
        }
        tallM3.release()
        // M3 motion check: every move's loop, twice, at 30 fps, three-quarter (female; the male too for the held dumbbells)
        val small = Target(gl, 360, 480, 4)
        for (sex in listOf("f", "m")) {
            val rr = if (sex == "f") r else renderer("m", 0)
            for (m in Baked.M3) {
                if (sex == "m" && m.prop == Prop.NONE) continue
                val cdir = File(out, "clips/$sex-${m.id}").apply { mkdirs() }
                rr.play(m)
                val frames = minOf((2 * m.period * 30).toInt(), 999)
                for (i in 0 until frames) {
                    rr.pose(i / 30.0)
                    ImageIO.write(small.render(rr, OrbitCamera(), HumanRenderer.Look.LIGHT), "png", File(cdir, "f%03d.png".format(i)))
                }
            }
            if (sex == "m") rr.release()
        }
        small.release()
        big.release(); r.release()
    }

    // release-18 bug (Rohit: Push-up, full screen, Back, dragged down: the body vanished, the eye was under the
    // opaque floor): the lying moves and a few standing ones, both bodies, every side preset dragged as low as it goes,
    // at 0.6x and 1x, and 3x with the zoom button (also from the side, where the fit's middle can be air), full screen
    // at normal and big text: the body must be drawn in every frame
    run {
        val vdir = File(out, "vanish").apply { mkdirs() }
        val tall = Target(gl, 270, 585, 2)
        val moves = listOf(Baked.load("push_up"), Baked.load("push_up_knees"), Baked.load("plank_high"), Baked.load("plank"), Baked.load("squat"), Baked.load("lunge"), Baked.load("front_raise"))
        var worst = 1.0; var worstName = ""
        for (sex in listOf("f", "m")) {
            val r = renderer(sex, RenderTier.LOW.lod)
            for (m in moves) {
                r.play(m); r.pose(ViewerController.bottomTime(m))
                for ((tag, bottomInset) in listOf("full" to 0.27f, "big" to 0.44f)) {
                    for (p in listOf(OrbitCamera.Preset.FRONT, OrbitCamera.Preset.THREE_QUARTER, OrbitCamera.Preset.SIDE, OrbitCamera.Preset.BACK)) {
                        for (z in listOf(0.6f, 1f, 3f)) {
                            val cam = OrbitCamera().apply { insetTop = 0.11f; insetBottom = bottomInset }
                            cam.preset(p, instant = true)
                            tall.render(r, cam, HumanRenderer.Look.DARK) // sets the fit and aspect, as the app's first frame
                            if (z < 1f) cam.setZoom(z) else if (z > 1f) cam.zoomBy(z)
                            cam.drag(0f, -500f)
                            var img = tall.render(r, cam, HumanRenderer.Look.DARK)
                            // a zoom glide settles over a few frames (the joint-in-frame step may glide too)
                            var n = 0
                            while (cam.moving && n < 120) { cam.step(1 / 30f); img = tall.render(r, cam, HumanRenderer.Look.DARK); n++ }
                            val name = "$sex-${m.id}-$tag-${p.name.lowercase()}-z$z"
                            val frac = bodyFractionDark(img)
                            if (frac < worst) { worst = frac; worstName = name }
                            if (frac < 0.001) failures += "vanish $name: body not drawn (${"%.3f".format(100 * frac)} % of pixels)"
                            if (p == OrbitCamera.Preset.BACK || frac < 0.003) ImageIO.write(img, "png", File(vdir, "$name.png"))
                        }
                    }
                }
            }
            r.release()
        }
        tall.release()
        report.append("vanish check: least body share ${"%.3f".format(100 * worst)} % ($worstName)\n")
    }

    // the orbit: one full turn in 6 s at 30 fps while the squat plays in real time (portrait, the full-screen viewer)
    run {
        val r = renderer("f", 0)
        r.play(clip)
        val t = Target(gl, 540, 720, 4)
        val odir = File(out, "orbit").apply { mkdirs() }
        val ctl = ViewerController(clip, reduceMotion = false)
        var nanos = 1_000_000_000L
        ctl.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
        for (i in 0 until 180) {
            ctl.drag(2f, 0f)
            val d = ctl.frame(nanos)
            if (d.pose) r.pose(ctl.time)
            ImageIO.write(t.render(r, ctl.camera, HumanRenderer.Look.LIGHT), "png", File(odir, "f%03d.png".format(i)))
            nanos += 33_333_333L
        }
        // a second turn close up: 3x on the face (a double-tap) while the squat plays, the camera following the head
        val cdir = File(out, "orbit-close").apply { mkdirs() }
        val c2 = ViewerController(clip, reduceMotion = false)
        c2.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
        nanos = 1_000_000_000L
        var d0 = c2.frame(nanos); r.pose(c2.time)
        t.render(r, c2.camera, HumanRenderer.Look.LIGHT)
        val vp = FloatArray(16); val e = FloatArray(3); val q = FloatArray(4)
        c2.camera.viewProj(vp, 0, e)
        val j = r.body.joints
        Mat4.transform(vp, 0, j[15].toFloat(), j[16].toFloat() + 0.05f, j[17].toFloat() + 0.09f, q)
        c2.doubleTap(q[0] / q[3], q[1] / q[3])
        for (i in 0 until 180) {
            if (i >= 15) c2.drag(2f, 0f)
            nanos += 33_333_333L
            d0 = c2.frame(nanos)
            if (d0.pose) r.pose(c2.time)
            ImageIO.write(t.render(r, c2.camera, HumanRenderer.Look.LIGHT), "png", File(cdir, "f%03d.png".format(i)))
        }
        t.release(); r.release()
    }

    // packs P3: the content batches' moves (tools/content/batches) for the UI critic, not goldens: each at its still
    // pose, both bodies, front / side / back / three-quarter, the Muscles mode with its catalog muscles, and a turn
    // round it as frames for a short clip (b1/<move>/)
    val batchDir = File("tools/content/batches")
    if (batchDir.isDirectory) {
        val catalog = Json.parseToJsonElement(File("app/src/main/assets/content/exercises.json").readText()).let { e ->
            (e as? kotlinx.serialization.json.JsonArray ?: e.jsonObject["exercises"]!!.jsonArray).map { it.jsonObject }
        }.associateBy { it["id"]!!.jsonPrimitive.content }
        fun tags(id: String, k: String) = catalog[id]?.get(k)?.jsonArray?.mapNotNull { t -> Muscle.entries.firstOrNull { it.name == t.jsonPrimitive.content.uppercase() } }.orEmpty()
        val ids = batchDir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.sortedBy { it.name }
            .flatMap { f -> Json.parseToJsonElement(f.readText()).jsonObject["moves"]!!.jsonArray.map { it.jsonObject } }
        val sheet = Target(gl, 480, 640, 4)
        val clipT = Target(gl, 360, 480, 4)
        for (mv in ids) {
            val id = mv["id"]!!.jsonPrimitive.content
            val dir = File(out, "b1/$id").apply { mkdirs() }
            for (sex in listOf("f", "m")) {
                val key = sex
                val m = KMove.read(File("tools/content/moves/" + mv["files"]!!.jsonObject[key]!!.jsonObject["file"]!!.jsonPrimitive.content).readBytes(), id)
                val r = renderer(sex, RenderTier.HIGH.lod)
                r.setClip(m); r.pose(m.stillTime())
                for (p in OrbitCamera.Preset.entries) {
                    val cam = OrbitCamera(); cam.preset(p, instant = true); cam.aspect = 0.75f
                    ImageIO.write(sheet.render(r, cam, HumanRenderer.Look.LIGHT), "png", File(dir, "$sex-${p.name.lowercase()}.png"))
                }
                if (File(packs, "muscles-$sex").isDirectory) {
                    val mus = KMuscles.read(File(packs, "muscles-$sex/muscles-$sex-lod0.kmus").readBytes())
                    r.setMuscles(mus)
                    r.setHighlight(FloatArray(mus.groups.size).also { MuscleMap.levelsFor(mus.groups, tags(id, "primaryMuscles"), tags(id, "secondaryMuscles"), it) })
                    r.showMuscles = true
                    r.pose(m.stillTime())
                    for (p in listOf(OrbitCamera.Preset.THREE_QUARTER, OrbitCamera.Preset.BACK)) {
                        val cam = OrbitCamera(); cam.preset(p, instant = true); cam.aspect = 0.75f
                        ImageIO.write(sheet.render(r, cam, HumanRenderer.Look.LIGHT), "png", File(dir, "$sex-muscles-${p.name.lowercase()}.png"))
                    }
                    r.showMuscles = false
                }
                r.pose(m.stillTime())
                // a turn round the move while it plays (4 s, 120 frames)
                val fdir = File(dir, "orbit-$sex").apply { mkdirs() }
                val ctl = ViewerController(m, reduceMotion = false)
                var nanos = 1_000_000_000L
                ctl.camera.preset(OrbitCamera.Preset.FRONT, instant = true)
                for (i in 0 until 120) {
                    ctl.drag(3f, 0f)
                    val d = ctl.frame(nanos)
                    if (d.pose || i == 0) r.pose(ctl.time)
                    ImageIO.write(clipT.render(r, ctl.camera, HumanRenderer.Look.LIGHT), "png", File(fdir, "f%03d.png".format(i)))
                    nanos += 33_333_333L
                }
                r.checkError("b1 $id $sex")
                r.release()
            }
            report.append("b1 $id: rendered\n")
        }
        sheet.release(); clipT.release()
    }

    File(out, "report.txt").writeText(report.toString() + failures.joinToString("") { "FAIL $it\n" })
    print(report)
    if (failures.isNotEmpty()) {
        failures.forEach { System.err.println("FAIL $it") }
        exitProcess(1)
    }
    println("render-test ok: ${goldenSet.size} goldens")
}

/** A multisampled colour + depth target resolved into a plain one for reading. */
class Target(private val gl: Gles, val w: Int, val h: Int, samples: Int) {
    private val msFbo = gl.genFramebuffer(); private val msColor = gl.genRenderbuffer(); private val msDepth = gl.genRenderbuffer()
    private val fbo = gl.genFramebuffer(); private val color = gl.genRenderbuffer()
    private val buf = ByteBuffer.allocateDirect(4 * w * h).order(ByteOrder.nativeOrder())

    init {
        val s = minOf(samples, gl.getInteger(GL.MAX_SAMPLES))
        gl.bindRenderbuffer(GL.RENDERBUFFER, msColor)
        gl.renderbufferStorageMultisample(GL.RENDERBUFFER, s, GL.RGBA8, w, h)
        gl.bindRenderbuffer(GL.RENDERBUFFER, msDepth)
        gl.renderbufferStorageMultisample(GL.RENDERBUFFER, s, GL.DEPTH_COMPONENT24, w, h)
        gl.bindFramebuffer(GL.FRAMEBUFFER, msFbo)
        gl.framebufferRenderbuffer(GL.FRAMEBUFFER, GL.COLOR_ATTACHMENT0, GL.RENDERBUFFER, msColor)
        gl.framebufferRenderbuffer(GL.FRAMEBUFFER, GL.DEPTH_ATTACHMENT, GL.RENDERBUFFER, msDepth)
        check(gl.checkFramebufferStatus(GL.FRAMEBUFFER) == GL.FRAMEBUFFER_COMPLETE) { "MSAA framebuffer incomplete" }
        gl.bindRenderbuffer(GL.RENDERBUFFER, color)
        gl.renderbufferStorageMultisample(GL.RENDERBUFFER, 0, GL.RGBA8, w, h)
        gl.bindFramebuffer(GL.FRAMEBUFFER, fbo)
        gl.framebufferRenderbuffer(GL.FRAMEBUFFER, GL.COLOR_ATTACHMENT0, GL.RENDERBUFFER, color)
        check(gl.checkFramebufferStatus(GL.FRAMEBUFFER) == GL.FRAMEBUFFER_COMPLETE) { "resolve framebuffer incomplete" }
        gl.bindFramebuffer(GL.FRAMEBUFFER, 0)
    }

    fun render(r: HumanRenderer, cam: OrbitCamera, look: HumanRenderer.Look): BufferedImage {
        r.draw(msFbo, w, h, cam, look)
        gl.bindFramebuffer(GL.READ_FRAMEBUFFER, msFbo)
        gl.bindFramebuffer(GL.DRAW_FRAMEBUFFER, fbo)
        gl.blitFramebuffer(0, 0, w, h, 0, 0, w, h, GL.COLOR_BUFFER_BIT, GL.NEAREST)
        gl.bindFramebuffer(GL.READ_FRAMEBUFFER, fbo)
        (buf as java.nio.Buffer).clear()
        gl.readPixels(0, 0, w, h, buf)
        r.checkError("render")
        gl.bindFramebuffer(GL.FRAMEBUFFER, 0)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) {
            val i = 4 * ((h - 1 - y) * w + x)
            val rr = buf.get(i).toInt() and 0xff; val gg = buf.get(i + 1).toInt() and 0xff; val bb = buf.get(i + 2).toInt() and 0xff
            img.setRGB(x, y, (rr shl 16) or (gg shl 8) or bb)
        }
        return img
    }

    fun release() {
        gl.deleteFramebuffer(msFbo); gl.deleteFramebuffer(fbo)
        gl.deleteRenderbuffer(msColor); gl.deleteRenderbuffer(msDepth); gl.deleteRenderbuffer(color)
    }
}

/** Share of pixels that are clearly not studio grey (the body: skin and clothes have colour or are much darker). */
/**
 * v6: the close-ups on the Kinetry mark on the top (camera target: joint 4 lifted to the print's centre), standing and
 * at the squat's bottom (folds). Fix round 1: the female back print is 8.8 cm, 5 mm lower.
 */
fun logoShots(sex: String): List<Triple<String, OrbitCamera.Preset, Float>> = listOf(
    Triple("logo-chest", OrbitCamera.Preset.FRONT, if (sex == "m") -0.118f else -0.128f),
    Triple("logo-back", OrbitCamera.Preset.BACK, if (sex == "m") -0.105f else -0.199f),
    Triple("logo-chest34", OrbitCamera.Preset.THREE_QUARTER, if (sex == "m") -0.118f else -0.128f),
    Triple("logo-back-bottom", OrbitCamera.Preset.BACK, if (sex == "m") -0.105f else -0.199f),
)

/** A 4 x 4 albedo of one colour (ETC2 differential blocks, every texel at base + 2), full mip chain (4, 2, 1). */
fun solidEtc2(r: Int, g: Int, b: Int): Ktx1 {
    val q = { c: Int -> maxOf(0, minOf(31, (c - 2) shr 3)) }
    // R5 dR3 G5 dG3 B5 dB3 table1 table2 diff flip, then 32 index bits (all 0: modifier +2 of table 0)
    val hi = (q(r).toLong() shl 27) or (q(g).toLong() shl 19) or (q(b).toLong() shl 11) or (1L shl 1)
    val block = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt(hi.toInt()).putInt(0).array()
    val bb = ByteBuffer.allocate(64 + 3 * 12).order(ByteOrder.LITTLE_ENDIAN)
    bb.put(byteArrayOf(0xAB.toByte(), 'K'.code.toByte(), 'T'.code.toByte(), 'X'.code.toByte(), ' '.code.toByte(), '1'.code.toByte(),
        '1'.code.toByte(), 0xBB.toByte(), '\r'.code.toByte(), '\n'.code.toByte(), 0x1A, '\n'.code.toByte()))
    for (v in intArrayOf(0x04030201, 0, 1, 0, GL.COMPRESSED_RGB8_ETC2, 0x1907, 4, 4, 0, 0, 1, 3, 0)) bb.putInt(v)
    repeat(3) { bb.putInt(8); bb.put(block) }
    return Ktx1.read(bb.array())
}

fun bodyFraction(img: BufferedImage): Double {
    var n = 0
    for (y in 0 until img.height) for (x in 0 until img.width) {
        val c = img.getRGB(x, y)
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        val sat = maxOf(r, g, b) - minOf(r, g, b)
        if (sat > 22) n++
    }
    return n.toDouble() / (img.width * img.height)
}

/**
 * [bodyFraction] for the dark look close up: a 3x view can be all dark clothes (no colour), so pixels much darker or
 * lighter than any dark-look studio pixel count too (backdrop and floor 40-63 in the largest channel, the soft shadow
 * down to about 32; clothes under 28, lit skin and highlights over 80). An eye under the floor sees floor only.
 */
fun bodyFractionDark(img: BufferedImage): Double {
    var n = 0
    for (y in 0 until img.height) for (x in 0 until img.width) {
        val c = img.getRGB(x, y)
        val r = c shr 16 and 0xff; val g = c shr 8 and 0xff; val b = c and 0xff
        val hi = maxOf(r, g, b)
        if (hi - minOf(r, g, b) > 22 || hi < 28 || hi > 80) n++
    }
    return n.toDouble() / (img.width * img.height)
}

/** (fraction of pixels whose largest channel difference is over 8, the largest difference). */
fun diff(a: BufferedImage, b: BufferedImage): Pair<Double, Int> {
    if (a.width != b.width || a.height != b.height) return 1.0 to 255
    var n = 0; var maxd = 0
    for (y in 0 until a.height) for (x in 0 until a.width) {
        val p = a.getRGB(x, y); val q = b.getRGB(x, y)
        var d = 0
        for (s in intArrayOf(16, 8, 0)) d = maxOf(d, abs((p shr s and 0xff) - (q shr s and 0xff)))
        if (d > 8) n++
        if (d > maxd) maxd = d
    }
    return n.toDouble() / (a.width * a.height) to maxd
}

/** UI critique M4 #1: Also is lighter than Main on the same muscle, lit and under the glass, by at least this much (CIE L*; the flat colours differ by 20). */
const val MAIN_ALSO_MIN_DL = 12.0

fun rgbDist(a: Int, b: Int): Int =
    kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) + kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) + kotlin.math.abs((a and 255) - (b and 255))

/** CIE L* of a display sRGB pixel. */
fun lstar(rgb: Int): Double {
    fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
    val y = 0.2126 * lin(rgb shr 16 and 255) + 0.7152 * lin(rgb shr 8 and 255) + 0.0722 * lin(rgb and 255)
    return if (y > 216.0 / 24389) 116 * Math.cbrt(y) - 16 else y * 24389.0 / 27
}
