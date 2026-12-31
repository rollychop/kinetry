package app.klabs.kinetry.core.render3d

import app.klabs.kinetry.core.human3d.Move3d
import app.klabs.kinetry.core.human3d.KMesh
import app.klabs.kinetry.core.human3d.KMuscles
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The GL side failed (a shader didn't compile, a framebuffer isn't complete, an error stuck): show the 2D glyph. */
class RenderException(message: String) : RuntimeException(message)

/**
 * Draws one body in the studio (R8, R10, Plan v2): backdrop, floor with the soft planar shadow (a 256² mask of the
 * body projected along the key light, blurred twice) and contact shading under the feet, then the body lit by the
 * pinned studio probe (L2 SH diffuse + prefiltered specular cube). The body is posed on the CPU each animated frame
 * ([PosedBody]) and streamed to one VBO; a frame that only turns the camera reuses the pose and the shadow.
 *
 * Call everything on the thread that owns the GL context. Nothing is allocated per frame. MSAA comes from the
 * surface (Android EGL config) or the caller's multisampled framebuffer (goldens).
 */
class HumanRenderer(private val gl: Gles) {
    /**
     * What a body needs to draw: its mesh (one LOD), sex (for the balance tables), albedo and the studio probe; from
     * human3d-v2 also the skin mask (R11) with the albedo's own skin colour (sRGB, for the tone ratio) and the rigid
     * parts (eyes, hair cards). Without a mask the skin keeps the painted colour (no tint). From human3d-v3 an
     * optional tangent-space [normalMap] (linear ETC2, green = +v): the loader passes it on the high tier only, and
     * without it the skin draws with the mesh normals (no cost).
     */
    class Assets(
        val mesh: KMesh,
        val sex: String,
        val albedo: Ktx1,
        val probe: StudioProbe,
        val skinMask: Ktx1? = null,
        val skinSrgb: IntArray? = null,
        val parts: List<Part> = emptyList(),
        val normalMap: Ktx1? = null,
        /** From human3d-v4: the skin's baked ambient occlusion (one channel, linear, rest pose); none = 1. */
        val ao: Ktx1? = null,
        /** The held prop's mesh (packs P2: our dumbbell, downloaded with the moves); none: nothing is drawn in the hands. */
        val prop: KProp? = null,
    )

    /** A rigid part of the body pack and its map: eyes (opaque, glossy) or hair cards (alpha, two-sided, matte). */
    class Part(val kind: Kind, val mesh: KMesh, val texture: Ktx1) {
        enum class Kind { EYES, HAIR }
    }

    /** Display settings for a frame. */
    class Look(
        /** Backdrop top and bottom in display sRGB, 0..1. */
        val top: FloatArray,
        val bottom: FloatArray,
        val exposure: Float = 1.0f,
        val shadowStrength: Float = 0.42f,
    ) {
        companion object {
            val LIGHT = Look(floatArrayOf(0.800f, 0.808f, 0.824f), floatArrayOf(0.905f, 0.905f, 0.912f))
            val DARK = Look(floatArrayOf(0.150f, 0.156f, 0.168f), floatArrayOf(0.235f, 0.238f, 0.248f), shadowStrength = 0.55f)
        }
    }

    lateinit var body: PosedBody; private set
    private var clip: Move3d? = null
    private var vertexCount = 0
    private var indexCount = 0

    private var progBody = 0; private var progShadow = 0; private var progBlur = 0; private var progFloor = 0; private var progBack = 0
    private var progEye = 0; private var progHair = 0; private var progHairCut = 0
    private var vaoBody = 0; private var vaoFloor = 0; private var vaoEmpty = 0
    /** Our dumbbell (M3): VAO, its buffers, index counts, and the steel and rubber colours. */
    private var vaoProp = 0; private var vboProp = 0; private var iboProp = 0; private var propMat = IntArray(0); private var propGroupSize = IntArray(0); private var propAll = 0
    private var texSteel = 0; private var texRubber = 0
    private var vboDyn = 0; private var vboUv = 0; private var ibo = 0; private var vboFloor = 0
    private var texAlbedo = 0; private var texEnv = 0; private var texMask = 0; private var texNormal = 0; private var texAo = 0
    /** Per part: kind, VAO, its two buffers + index buffer, texture, index count, winding; drawn eyes then hair. */
    private var partKind = IntArray(0); private var partVao = IntArray(0); private var partBuf = IntArray(0)
    private var partTex = IntArray(0); private var partCount = IntArray(0); private var partCcw = BooleanArray(0)
    private var partTexSize = FloatArray(0)
    /** Each part's model matrix this pose (column-major mat4 each). */
    private var partM = FloatArray(0)
    /** The albedo's own skin colour, linear: the tone is applied as target / this. */
    private val skinLin = floatArrayOf(SKIN_BASE_LIN[0], SKIN_BASE_LIN[1], SKIN_BASE_LIN[2])
    private val texShadow = IntArray(2); private val fboShadow = IntArray(2)
    private var envMaxLod = 0f
    private val sh = FloatArray(27)
    private lateinit var dyn: FloatBuffer
    private var ready = false

    // uniform locations
    private var uBodyVP = 0; private var uBodyEye = 0; private var uBodySh = 0; private var uBodyTone = 0; private var uBodySkin = 0; private var uBodyExp = 0
    private var uBodyLod = 0; private var uBodyAlbedo = 0; private var uBodyEnv = 0; private var uBodyModel = 0; private var uBodyMat = 0
    private var uBodyMask = 0; private var uBodyNormal = 0; private var uBodyAo = 0
    private var uBodyKeyDir = 0; private var uBodyKeyCol = 0; private var uBodyAmbient = 0
    private var uBodyFillDir = 0; private var uBodyFillCol = 0
    private val fillDir = FloatArray(3)
    private val fillCol = FloatArray(3)
    /** The key light's colour (linear): [KEY_RATIO] x the ambient left under it, slightly warm. */
    private val keyCol = FloatArray(3)
    /** Direction toward the key, for shading (world). */
    private val keyDir = FloatArray(3)
    /** MSAA samples of the framebuffer last drawn to (read once per framebuffer, not every frame: S6). */
    private var samplesFb = -1; private var samplesNow = 0
    /** The head's centre in bind space (the hair cards' round-normal origin). */
    private val hairCenter = FloatArray(3)
    /** The ponytail's bend this frame (axis, angle: [HairSag]). */
    private val sag = FloatArray(4)
    /** Uniform locations of the eye (0), hair (1) and cut hair (2) programs, [SurfaceU] order. */
    private val uPart = Array(3) { IntArray(SurfaceU.N) }
    private var uShLight = 0; private var uShRect = 0; private var uShModel = 0
    private var uBlurSrc = 0; private var uBlurStep = 0
    private var uFlVP = 0; private var uFlY = 0; private var uFlShadow = 0; private var uFlRect = 0; private var uFlStrength = 0
    private var uFlContact = 0; private var uFlViewport = 0; private var uFlTop = 0; private var uFlBottom = 0
    private var uBkViewport = 0; private var uBkTop = 0; private var uBkBottom = 0

    // M4 Muscles mode: the muscles' program, the glass skin's two passes, buffers, highlight table
    private var progMuscle = 0; private var progXray = 0; private var progDepth = 0
    private var vaoMuscle = 0; private var vboMuscleDyn = 0; private var vboMuscleStatic = 0; private var iboMuscle = 0
    private var vboOpaque = 0
    private var muscleVerts = 0; private var muscleIndexCount = 0
    private var muscleDyn: FloatBuffer? = null
    private var muscleKinds = CharArray(0)
    private val levels = FloatArray(4 * Shaders.MUSCLE_SLOTS)
    private var anyLit = 0f
    private var uMu = IntArray(MuscleU.N); private var uXr = IntArray(MuscleU.N); private var uDpVP = 0; private var uDpModel = 0
    /** Muscles mode is drawn (the layer is loaded and [showMuscles] is on). */
    val musclesShown: Boolean get() = showMuscles && muscleVerts > 0

    /**
     * Muscles mode (M4): the muscles and bones opaque, then the skin as glass over them (R15: a depth-only pre-pass,
     * then one colour pass with GL_EQUAL, so only the nearest skin layer blends, once, in any order). Setting it
     * re-poses the muscles at the next [pose].
     */
    var showMuscles = false
        set(v) { field = v; body.musclesOn = v; poseValid = false }

    /** Fit of the current clip ([PosedBody.clipBounds]): sphere x, y, z, r, then cylinder y0, y1, rxz. */
    val fit = FloatArray(7)
    private val light = FloatArray(3)
    private val rect = FloatArray(4)
    private val contact = FloatArray(18)
    private val contactU = FloatArray(24)
    private val vp = FloatArray(16)
    private val eye = FloatArray(3)
    /** Skin tone as a ratio over the albedo's own skin (linear): target ([SKIN_BASE_LIN] x [SKIN_TONES]) / [skinLin]. */
    private val tone = floatArrayOf(1f, 1f, 1f)
    private var toneIndex = 0
    private var poseValid = false
    /** True once [pose] ran for the current clip: a renderer that never posed must pose before it draws (F3). */
    val posed: Boolean get() = poseValid

    /** Creates every GL object; throws [RenderException] (or a format error) on failure. */
    fun setup(a: Assets) {
        val parts = a.parts.sortedBy { it.kind.ordinal }
        body = PosedBody(a.mesh, a.sex, parts.map { it.mesh })
        vertexCount = a.mesh.vertexCount
        indexCount = a.mesh.indices.size
        progBack = program(Shaders.BACKDROP_VS, Shaders.BACKDROP_FS, "backdrop")
        progBody = program(Shaders.BODY_VS, if (a.normalMap != null) Shaders.BODY_NORMAL_FS else Shaders.BODY_FS, "body")
        progEye = program(Shaders.BODY_VS, Shaders.EYE_FS, "eyes")
        progHair = program(Shaders.HAIR_VS, Shaders.HAIR_FS, "hair")
        progHairCut = program(Shaders.HAIR_VS, Shaders.HAIR_CUT_FS, "hair cut")
        progShadow = program(Shaders.SHADOW_VS, Shaders.SHADOW_FS, "shadow")
        progBlur = program(Shaders.BACKDROP_VS, Shaders.BLUR_FS, "blur")
        progFloor = program(Shaders.FLOOR_VS, Shaders.FLOOR_FS, "floor")
        progMuscle = program(Shaders.MUSCLE_VS, Shaders.MUSCLE_FS, "muscles")
        progXray = program(Shaders.XRAY_VS, Shaders.BODY_XRAY_FS, "glass skin")
        progDepth = program(Shaders.DEPTH_VS, Shaders.DEPTH_FS, "depth")
        locations()

        // body buffers
        dyn = ByteBuffer.allocateDirect(6 * 4 * vertexCount).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vaoBody = gl.genVertexArray(); gl.bindVertexArray(vaoBody)
        vboDyn = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboDyn)
        gl.bufferData(GL.ARRAY_BUFFER, 6 * 4 * vertexCount, null, GL.STREAM_DRAW)
        gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, GL.FLOAT, false, 24, 0)
        gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 3, GL.FLOAT, false, 24, 12)
        val uv = ByteBuffer.allocateDirect(2 * 4 * vertexCount).order(ByteOrder.nativeOrder()).asFloatBuffer()
        uv.put(a.mesh.uvs, 0, 2 * vertexCount).flipped()
        vboUv = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboUv)
        gl.bufferData(GL.ARRAY_BUFFER, 2 * 4 * vertexCount, uv, GL.STATIC_DRAW)
        gl.enableVertexAttribArray(2); gl.vertexAttribPointer(2, 2, GL.FLOAT, false, 8, 0)
        val idx = ByteBuffer.allocateDirect(2 * indexCount).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (i in a.mesh.indices) idx.put(i.toShort())
        idx.flipped()
        ibo = gl.genBuffer(); gl.bindBuffer(GL.ELEMENT_ARRAY_BUFFER, ibo)
        gl.bufferData(GL.ELEMENT_ARRAY_BUFFER, 2 * indexCount, idx, GL.STATIC_DRAW)
        // Muscles mode: how opaque the glass skin stays per vertex (head, hands, feet: 1), attribute 3
        val op = ByteBuffer.allocateDirect(4 * vertexCount).order(ByteOrder.nativeOrder()).asFloatBuffer()
        op.put(opaqueSkin(a.mesh)).flipped()
        vboOpaque = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboOpaque)
        gl.bufferData(GL.ARRAY_BUFFER, 4 * vertexCount, op, GL.STATIC_DRAW)
        gl.enableVertexAttribArray(3); gl.vertexAttribPointer(3, 1, GL.FLOAT, false, 4, 0)
        gl.bindVertexArray(0)

        // floor: one big quad, the backdrop's colour hides its far edge
        vaoFloor = gl.genVertexArray(); gl.bindVertexArray(vaoFloor)
        val f = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        f.put(floatArrayOf(-FLOOR, -FLOOR, FLOOR, -FLOOR, -FLOOR, FLOOR, FLOOR, FLOOR)).flipped()
        vboFloor = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboFloor)
        gl.bufferData(GL.ARRAY_BUFFER, 32, f, GL.STATIC_DRAW)
        gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, GL.FLOAT, false, 8, 0)
        gl.bindVertexArray(0)
        vaoEmpty = gl.genVertexArray()

        // the held prop (packs P2: our dumbbell as data, a .kprop); drawn only while the move holds one
        a.prop?.let { pmesh ->
            body.propReach = pmesh.reach
            vaoProp = gl.genVertexArray(); gl.bindVertexArray(vaoProp)
            val pv = ByteBuffer.allocateDirect(4 * pmesh.vertices.size).order(ByteOrder.nativeOrder()).asFloatBuffer()
            pv.put(pmesh.vertices).flipped()
            vboProp = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboProp)
            gl.bufferData(GL.ARRAY_BUFFER, 4 * pmesh.vertices.size, pv, GL.STATIC_DRAW)
            gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, GL.FLOAT, false, 24, 0)
            gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 3, GL.FLOAT, false, 24, 12)
            val pIdx = ByteBuffer.allocateDirect(2 * pmesh.indices.size).order(ByteOrder.nativeOrder()).asShortBuffer()
            pIdx.put(pmesh.indices).flipped()
            iboProp = gl.genBuffer(); gl.bindBuffer(GL.ELEMENT_ARRAY_BUFFER, iboProp)
            gl.bufferData(GL.ELEMENT_ARRAY_BUFFER, 2 * pmesh.indices.size, pIdx, GL.STATIC_DRAW)
            gl.bindVertexArray(0)
            // per frame: plain arrays, no list iterator (the animated path allocates nothing)
            propMat = IntArray(pmesh.groups.size) { pmesh.groups[it].first.ordinal }
            propGroupSize = IntArray(pmesh.groups.size) { pmesh.groups[it].second }
            propAll = pmesh.indices.size
        }
        texSteel = flatRgb(STEEL); texRubber = flatRgb(RUBBER)

        // albedo: ETC2 with its mips, decoded as sRGB by the GPU
        texAlbedo = upload(a.albedo, srgb = true)
        // skin mask (R11 EAC, linear); without one a 1x1 zero: no skin, no tint
        texMask = if (a.skinMask != null) upload(a.skinMask, srgb = false) else flat(0)
        // ambient occlusion (one channel, linear); without one a 1x1 white: nothing occluded
        texAo = if (a.ao != null) upload(a.ao, srgb = false) else flat(255)
        // normal map: linear (never the sRGB twin), only when the loader passed one
        a.normalMap?.let { k ->
            if (k.internalFormat != GL.COMPRESSED_RGB8_ETC2) throw RenderException("normal map format 0x${k.internalFormat.toString(16)}")
            texNormal = upload(k, srgb = false)
        }
        a.skinSrgb?.let { c -> if (c.size == 3) for (k in 0 until 3) skinLin[k] = srgbToLinear(c[k] / 255f).coerceAtLeast(1e-3f) }
        setTone(toneIndex)

        // rigid parts: static buffers in bind space, posed by their bone's matrix
        val n = parts.size
        partKind = IntArray(n); partVao = IntArray(n); partBuf = IntArray(3 * n); partTex = IntArray(n); partCount = IntArray(n)
        partCcw = BooleanArray(n); partTexSize = FloatArray(n); partM = FloatArray(16 * n)
        for ((i, part) in parts.withIndex()) {
            val m = part.mesh
            partKind[i] = part.kind.ordinal
            partCcw[i] = PosedBody.signedVolume(m) > 0
            partCount[i] = m.indices.size
            partVao[i] = gl.genVertexArray(); gl.bindVertexArray(partVao[i])
            val pn = ByteBuffer.allocateDirect(6 * 4 * m.vertexCount).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (k in 0 until m.vertexCount) {
                pn.put(m.positions[3 * k].toFloat()).put(m.positions[3 * k + 1].toFloat()).put(m.positions[3 * k + 2].toFloat())
                pn.put(m.normals[3 * k]).put(m.normals[3 * k + 1]).put(m.normals[3 * k + 2])
            }
            pn.flipped()
            partBuf[3 * i] = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, partBuf[3 * i])
            gl.bufferData(GL.ARRAY_BUFFER, 6 * 4 * m.vertexCount, pn, GL.STATIC_DRAW)
            gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, GL.FLOAT, false, 24, 0)
            gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 3, GL.FLOAT, false, 24, 12)
            val puv = ByteBuffer.allocateDirect(2 * 4 * m.vertexCount).order(ByteOrder.nativeOrder()).asFloatBuffer()
            puv.put(m.uvs, 0, 2 * m.vertexCount).flipped()
            partBuf[3 * i + 1] = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, partBuf[3 * i + 1])
            gl.bufferData(GL.ARRAY_BUFFER, 2 * 4 * m.vertexCount, puv, GL.STATIC_DRAW)
            gl.enableVertexAttribArray(2); gl.vertexAttribPointer(2, 2, GL.FLOAT, false, 8, 0)
            val pi = ByteBuffer.allocateDirect(2 * m.indices.size).order(ByteOrder.nativeOrder()).asShortBuffer()
            for (x in m.indices) pi.put(x.toShort())
            pi.flipped()
            partBuf[3 * i + 2] = gl.genBuffer(); gl.bindBuffer(GL.ELEMENT_ARRAY_BUFFER, partBuf[3 * i + 2])
            gl.bufferData(GL.ELEMENT_ARRAY_BUFFER, 2 * m.indices.size, pi, GL.STATIC_DRAW)
            gl.bindVertexArray(0)
            partTex[i] = upload(part.texture, srgb = true)
            partTexSize[i] = part.texture.width.toFloat()
            if (part.kind == Part.Kind.HAIR && !part.texture.hasAlpha) throw RenderException("hair map has no alpha")
        }

        headCenter(parts, hairCenter)

        // probe: RGB9E5 cube with its prefiltered levels
        val p = a.probe
        texEnv = gl.genTexture()
        gl.bindTexture(GL.TEXTURE_CUBE_MAP, texEnv)
        for (lv in 0 until p.levelCount) {
            val s = p.faceSize shr lv
            for (face in 0 until 6) {
                gl.texImage2D(GL.TEXTURE_CUBE_MAP_POSITIVE_X + face, lv, GL.RGB9_E5, s, s, GL.RGB, GL.UNSIGNED_INT_5_9_9_9_REV, p.faces[lv][face])
            }
        }
        gl.texParameteri(GL.TEXTURE_CUBE_MAP, GL.TEXTURE_BASE_LEVEL, 0)
        gl.texParameteri(GL.TEXTURE_CUBE_MAP, GL.TEXTURE_MAX_LEVEL, p.levelCount - 1)
        gl.texParameteri(GL.TEXTURE_CUBE_MAP, GL.TEXTURE_MIN_FILTER, GL.LINEAR_MIPMAP_LINEAR)
        gl.texParameteri(GL.TEXTURE_CUBE_MAP, GL.TEXTURE_MAG_FILTER, GL.LINEAR)
        for (w in intArrayOf(GL.TEXTURE_WRAP_S, GL.TEXTURE_WRAP_T, GL.TEXTURE_WRAP_R)) gl.texParameteri(GL.TEXTURE_CUBE_MAP, w, GL.CLAMP_TO_EDGE)
        envMaxLod = (p.levelCount - 1).toFloat()
        System.arraycopy(p.sh, 0, sh, 0, 27)
        // the key light the shadow falls from: the probe puts its strongest light 30° to the body's front-left
        val yaw = KEY_YAW
        val el = KEY_ELEVATION * PI.toFloat() / 180f
        val yr = yaw * PI.toFloat() / 180f
        light[0] = sin(yr) * cos(el); light[1] = sin(el); light[2] = cos(yr) * cos(el)
        // the key's shading direction: the same side as the shadow's light, lower (a 62° key leaves a face flat)
        val ke = KEY_SHADE_ELEVATION * PI.toFloat() / 180f
        val ky = KEY_SHADE_YAW * PI.toFloat() / 180f
        keyDir[0] = sin(ky) * cos(ke); keyDir[1] = sin(ke); keyDir[2] = cos(ky) * cos(ke)
        // the key's strength: KEY_RATIO times the probe's mean irradiance left as fill (its DC term), warm white
        val dc = 0.282095f * (0.2126f * sh[0] + 0.7152f * sh[1] + 0.0722f * sh[2])
        for (k in 0 until 3) keyCol[k] = KEY_RATIO * AMBIENT * dc * KEY_TINT[k]
        val fe = FILL_ELEVATION * PI.toFloat() / 180f
        val fy = FILL_YAW * PI.toFloat() / 180f
        fillDir[0] = sin(fy) * cos(fe); fillDir[1] = sin(fe); fillDir[2] = cos(fy) * cos(fe)
        for (k in 0 until 3) fillCol[k] = FILL_RATIO * keyCol[k] * FILL_TINT[k]

        // shadow mask ping-pong
        for (i in 0 until 2) {
            texShadow[i] = gl.genTexture()
            gl.bindTexture(GL.TEXTURE_2D, texShadow[i])
            gl.texImage2D(GL.TEXTURE_2D, 0, GL.R8, SHADOW_SIZE, SHADOW_SIZE, GL.RED, GL.UNSIGNED_BYTE, null)
            gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MIN_FILTER, GL.LINEAR)
            gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MAG_FILTER, GL.LINEAR)
            gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_S, GL.CLAMP_TO_EDGE)
            gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_T, GL.CLAMP_TO_EDGE)
            fboShadow[i] = gl.genFramebuffer()
            gl.bindFramebuffer(GL.FRAMEBUFFER, fboShadow[i])
            gl.framebufferTexture2D(GL.FRAMEBUFFER, GL.COLOR_ATTACHMENT0, GL.TEXTURE_2D, texShadow[i], 0)
            val st = gl.checkFramebufferStatus(GL.FRAMEBUFFER)
            if (st != GL.FRAMEBUFFER_COMPLETE) throw RenderException("shadow framebuffer 0x${st.toString(16)}")
        }
        gl.bindFramebuffer(GL.FRAMEBUFFER, 0)
        gl.bindTexture(GL.TEXTURE_2D, 0)
        checkError("setup")
        ready = true
    }

    /** Picks the clip and frames it: the bounding sphere of every vertex over the loop (24 samples). */
    fun setClip(c: Move3d) {
        clip = c
        body.clipBounds(c, FIT_SAMPLES, fit)
        val off = 0.35f / light[1]
        rect[0] = fit[0] - light[0] * off; rect[1] = fit[2] - light[2] * off; rect[2] = SHADOW_HALF; rect[3] = 0f
        poseValid = false
    }

    /** Picks skin tone [index] of [SKIN_TONES]: the same skin colour on either body, whatever its painted skin. */
    fun setTone(index: Int) {
        toneIndex = index.coerceIn(0, SKIN_TONES.size - 1)
        val t = SKIN_TONES[toneIndex]
        for (k in 0 until 3) tone[k] = SKIN_BASE_LIN[k] * t[k] / skinLin[k]
    }

    /**
     * Poses the body at [time] seconds of the clip: CPU deformation, VBO upload and the shadow mask. Call when the
     * time changed; a camera-only frame skips it.
     */
    fun pose(time: Double) {
        val c = clip ?: throw RenderException("no clip")
        body.update(c, time)
        dyn.rewound(); dyn.put(body.vertices, 0, 6 * vertexCount); dyn.flipped()
        gl.bindBuffer(GL.ARRAY_BUFFER, vboDyn)
        // orphan, then fill: the driver never waits for the previous frame's draw
        gl.bufferData(GL.ARRAY_BUFFER, 6 * 4 * vertexCount, null, GL.STREAM_DRAW)
        gl.bufferSubData(GL.ARRAY_BUFFER, 0, 6 * 4 * vertexCount, dyn)
        gl.bindBuffer(GL.ARRAY_BUFFER, 0)
        if (musclesShown) {
            val md = muscleDyn!!
            md.rewound(); md.put(body.muscleVertices, 0, 6 * muscleVerts); md.flipped()
            gl.bindBuffer(GL.ARRAY_BUFFER, vboMuscleDyn)
            gl.bufferData(GL.ARRAY_BUFFER, 6 * 4 * muscleVerts, null, GL.STREAM_DRAW)
            gl.bufferSubData(GL.ARRAY_BUFFER, 0, 6 * 4 * muscleVerts, md)
            gl.bindBuffer(GL.ARRAY_BUFFER, 0)
        }
        for (i in partKind.indices) body.partMatrix(i, partM, 16 * i)
        body.contactPoints(contact)
        for (i in 0 until 6) {
            val y = contact[3 * i + 1]
            val (lo, hi, r) = when (i) { 0, 2 -> CONTACT_ANKLE; 1, 3 -> CONTACT_TOE; else -> CONTACT_HAND }
            val w = 1f - smooth(lo, hi, y)
            contactU[4 * i] = contact[3 * i]; contactU[4 * i + 1] = contact[3 * i + 2]; contactU[4 * i + 2] = r; contactU[4 * i + 3] = w
        }
        drawShadow()
        poseValid = true
    }

    private fun drawShadow() {
        gl.disable(GL.DEPTH_TEST); gl.disable(GL.CULL_FACE)
        gl.viewport(0, 0, SHADOW_SIZE, SHADOW_SIZE)
        gl.bindFramebuffer(GL.FRAMEBUFFER, fboShadow[0])
        gl.clearColor(0f, 0f, 0f, 0f); gl.clear(GL.COLOR_BUFFER_BIT)
        gl.enable(GL.BLEND); gl.blendEquation(GL.MAX); gl.blendFunc(GL.ONE, GL.ONE)
        gl.useProgram(progShadow)
        gl.uniform3f(uShLight, light[0], light[1], light[2])
        gl.uniform4f(uShRect, rect[0], rect[1], rect[2], rect[3])
        gl.uniformMatrix4fv(uShModel, IDENTITY, 0)
        gl.bindVertexArray(vaoBody)
        gl.drawElements(GL.TRIANGLES, indexCount, GL.UNSIGNED_SHORT, 0)
        // the hair casts too (the ponytail); the eyes are inside the head's own shadow
        for (i in partKind.indices) {
            if (partKind[i] != Part.Kind.HAIR.ordinal) continue
            gl.uniformMatrix4fv(uShModel, partM, 16 * i)
            gl.bindVertexArray(partVao[i])
            gl.drawElements(GL.TRIANGLES, partCount[i], GL.UNSIGNED_SHORT, 0)
        }
        // a held dumbbell casts too
        if (propAll > 0) for (n in 0 until body.propCount) {
            gl.uniformMatrix4fv(uShModel, body.propM, 16 * n)
            gl.bindVertexArray(vaoProp)
            gl.drawElements(GL.TRIANGLES, propAll, GL.UNSIGNED_SHORT, 0)
        }
        gl.disable(GL.BLEND); gl.blendEquation(GL.FUNC_ADD)
        // two separable blur rounds: about 6 cm of softness
        gl.useProgram(progBlur)
        gl.uniform1i(uBlurSrc, 0)
        gl.activeTexture(GL.TEXTURE0)
        gl.bindVertexArray(vaoEmpty)
        val t = BLUR_SPACING / SHADOW_SIZE
        for (round in 0 until 2) {
            blur(0, 1, t, 0f)
            blur(1, 0, 0f, t)
        }
        gl.bindVertexArray(0)
    }

    private fun blur(from: Int, to: Int, sx: Float, sy: Float) {
        gl.bindFramebuffer(GL.FRAMEBUFFER, fboShadow[to])
        gl.bindTexture(GL.TEXTURE_2D, texShadow[from])
        gl.uniform2f(uBlurStep, sx, sy)
        gl.drawArrays(GL.TRIANGLES, 0, 3)
    }

    /**
     * Draws a frame into [framebuffer] (0 = the window) of [width] x [height] from [camera]. [pose] must have run
     * at least once since [setClip].
     */
    fun draw(framebuffer: Int, width: Int, height: Int, camera: OrbitCamera, look: Look) {
        aim(width, height, camera)
        drawAimed(framebuffer, width, height, look)
    }

    /**
     * The camera part of [draw]: writes the shared camera (aspect, fit, a pending pick, the follow point) and keeps
     * its view-projection for [drawAimed]. No GL calls. Two surfaces hand the camera over, so the GL thread runs this
     * through [ViewerController.aim], under the controller's frame lock (R1-b).
     */
    fun aim(width: Int, height: Int, camera: OrbitCamera) {
        if (!ready || !poseValid) throw RenderException("draw before pose")
        camera.aspect = width.toFloat() / height.coerceAtLeast(1)
        camera.setFit(fit)
        if (camera.pickPending) pick(camera)
        if (camera.namePending) nameAt(camera)
        if (camera.followTri >= 0) {
            focusPoint(camera.followTri, camera.followU, camera.followV, camera.followSeg, camera.followT, hit)
            camera.followPoint(hit[0], hit[1], hit[2])
        }
        camera.viewProj(vp, 0, eye)
        if (camera.zoom > 1f && camera.zoomGoal > 1f && camera.followTri < 0 && !camera.pickPending && !jointInFrame(camera)) {
            // zoomed in on air (the fit's middle can sit off the body: a lunge or a front raise from the side, 3x):
            // look at the body's joint nearest to where the camera looks, so zoom never leaves the frame empty.
            // Never while zooming back out to 1x or under (Reset, a double-tap off the body): the target goes home then.
            // A jump when nothing moves (no frame would come for a glide), else a glide with the zoom's own
            nearestJoint(camera.cx + camera.offX, camera.cy + camera.offY, camera.cz + camera.offZ, hit)
            camera.setTarget(hit[0], hit[1], hit[2], instant = !camera.moving)
            camera.viewProj(vp, 0, eye)
        }
    }

    private val jq = FloatArray(4)

    /** Any of the pose's joints inside the free band, in front of the near plane, in this view-projection ([vp]). */
    private fun jointInFrame(camera: OrbitCamera): Boolean {
        val j = body.joints
        for (i in 0 until j.size / 3) {
            Mat4.transform(vp, 0, j[3 * i].toFloat(), j[3 * i + 1].toFloat(), j[3 * i + 2].toFloat(), jq)
            if (jq[3] <= OrbitCamera.NEAR) continue
            val nx = jq[0] / jq[3]; val by = camera.bandY(jq[1] / jq[3])
            if (nx in -1f..1f && by in -1f..1f) return true
        }
        return false
    }

    /** The pose's joint nearest to world ([x], [y], [z]) into [out] (x, y, z). */
    private fun nearestJoint(x: Float, y: Float, z: Float, out: FloatArray) {
        val j = body.joints
        var best = Float.MAX_VALUE
        for (i in 0 until j.size / 3) {
            val dx = j[3 * i].toFloat() - x; val dy = j[3 * i + 1].toFloat() - y; val dz = j[3 * i + 2].toFloat() - z
            val d = dx * dx + dy * dy + dz * dz
            if (d < best) { best = d; out[0] = j[3 * i].toFloat(); out[1] = j[3 * i + 1].toFloat(); out[2] = j[3 * i + 2].toFloat() }
        }
    }

    /** The GL part of [draw], from the view-projection the last [aim] kept. */
    fun drawAimed(framebuffer: Int, width: Int, height: Int, look: Look) {
        if (!ready || !poseValid) throw RenderException("draw before pose")
        lookExposure = look.exposure
        gl.bindFramebuffer(GL.FRAMEBUFFER, framebuffer)
        gl.viewport(0, 0, width, height)
        gl.depthMask(true)
        gl.clearColor(look.bottom[0], look.bottom[1], look.bottom[2], 1f)
        gl.clear(GL.COLOR_BUFFER_BIT or GL.DEPTH_BUFFER_BIT)
        val vw = width.toFloat(); val vh = height.toFloat()

        // backdrop
        gl.disable(GL.DEPTH_TEST); gl.disable(GL.CULL_FACE); gl.disable(GL.BLEND)
        gl.useProgram(progBack)
        gl.uniform2f(uBkViewport, vw, vh)
        gl.uniform3f(uBkTop, look.top[0], look.top[1], look.top[2])
        gl.uniform3f(uBkBottom, look.bottom[0], look.bottom[1], look.bottom[2])
        gl.bindVertexArray(vaoEmpty)
        gl.drawArrays(GL.TRIANGLES, 0, 3)

        // floor
        gl.enable(GL.DEPTH_TEST); gl.depthFunc(GL.LEQUAL)
        gl.useProgram(progFloor)
        gl.uniformMatrix4fv(uFlVP, vp, 0)
        gl.uniform1f(uFlY, FLOOR_Y)
        gl.uniform2f(uFlViewport, vw, vh)
        gl.uniform3f(uFlTop, look.top[0], look.top[1], look.top[2])
        gl.uniform3f(uFlBottom, look.bottom[0], look.bottom[1], look.bottom[2])
        gl.uniform4f(uFlRect, rect[0], rect[1], rect[2], rect[3])
        gl.uniform1f(uFlStrength, look.shadowStrength)
        gl.uniform4fv(uFlContact, 6, contactU)
        gl.activeTexture(GL.TEXTURE0); gl.bindTexture(GL.TEXTURE_2D, texShadow[0])
        gl.uniform1i(uFlShadow, 0)
        gl.bindVertexArray(vaoFloor)
        gl.drawArrays(GL.TRIANGLE_STRIP, 0, 4)

        // body: two-sided, so where a deep crease folds a few triangles inside out (the groin at the squat's bottom)
        // they shade as the crease instead of opening a see-through slit; the shader turns their normals round
        gl.disable(GL.CULL_FACE); gl.frontFace(if (body.ccw) GL.CCW else GL.CW)
        gl.useProgram(progBody)
        gl.uniformMatrix4fv(uBodyVP, vp, 0)
        gl.uniformMatrix4fv(uBodyModel, IDENTITY, 0)
        gl.uniform3f(uBodyEye, eye[0], eye[1], eye[2])
        gl.uniform3fv(uBodySh, 9, sh)
        gl.uniform3f(uBodyTone, tone[0], tone[1], tone[2])
        gl.uniform3f(uBodySkin, skinLin[0], skinLin[1], skinLin[2])
        gl.uniform3f(uBodyMat, 0.6f, 1f, 1f)
        gl.uniform1f(uBodyExp, look.exposure * BODY_EXPOSURE)
        gl.uniform1f(uBodyLod, envMaxLod)
        gl.activeTexture(GL.TEXTURE0); gl.bindTexture(GL.TEXTURE_2D, texAlbedo); gl.uniform1i(uBodyAlbedo, 0)
        gl.activeTexture(GL.TEXTURE0 + 1); gl.bindTexture(GL.TEXTURE_CUBE_MAP, texEnv); gl.uniform1i(uBodyEnv, 1)
        gl.activeTexture(GL.TEXTURE0 + 2); gl.bindTexture(GL.TEXTURE_2D, texMask); gl.uniform1i(uBodyMask, 2)
        if (texNormal != 0) { gl.activeTexture(GL.TEXTURE0 + 3); gl.bindTexture(GL.TEXTURE_2D, texNormal); gl.uniform1i(uBodyNormal, 3) }
        gl.activeTexture(GL.TEXTURE0 + 4); gl.bindTexture(GL.TEXTURE_2D, texAo); gl.uniform1i(uBodyAo, 4)
        gl.uniform3f(uBodyKeyDir, keyDir[0], keyDir[1], keyDir[2])
        gl.uniform3f(uBodyKeyCol, keyCol[0], keyCol[1], keyCol[2])
        gl.uniform1f(uBodyAmbient, AMBIENT)
        gl.uniform3f(uBodyFillDir, fillDir[0], fillDir[1], fillDir[2])
        gl.uniform3f(uBodyFillCol, fillCol[0], fillCol[1], fillCol[2])
        if (musclesShown) {
            drawMuscles()
            gl.frontFace(if (body.ccw) GL.CCW else GL.CW)
            // a dumbbell behind or inside the glass shows through it, like the muscles (S1): opaque, before the skin
            drawProps()
            gl.activeTexture(GL.TEXTURE0); gl.bindTexture(GL.TEXTURE_2D, texAlbedo)
            // the glass skin: depth only first (nearest skin layer), then colour where depth is equal, blended once
            gl.useProgram(progDepth)
            gl.uniformMatrix4fv(uDpVP, vp, 0)
            gl.uniformMatrix4fv(uDpModel, IDENTITY, 0)
            gl.colorMask(false, false, false, false)
            gl.depthFunc(GL.LESS)
            gl.bindVertexArray(vaoBody)
            gl.drawElements(GL.TRIANGLES, indexCount, GL.UNSIGNED_SHORT, 0)
            gl.colorMask(true, true, true, false)
            gl.depthFunc(GL.EQUAL); gl.depthMask(false)
            gl.enable(GL.BLEND); gl.blendFunc(GL.SRC_ALPHA, GL.ONE_MINUS_SRC_ALPHA)
            gl.useProgram(progXray)
            skinUniforms(uXr, look)
            gl.drawElements(GL.TRIANGLES, indexCount, GL.UNSIGNED_SHORT, 0)
            gl.disable(GL.BLEND); gl.depthMask(true); gl.depthFunc(GL.LEQUAL)
            gl.colorMask(true, true, true, true)
        } else {
            gl.bindVertexArray(vaoBody)
            gl.drawElements(GL.TRIANGLES, indexCount, GL.UNSIGNED_SHORT, 0)
        }

        if (!musclesShown) drawProps()

        // parts, eyes first (opaque), then the hair cards (alpha-to-coverage under MSAA, else cut at 0.5; they write
        // depth either way, so no sorting is needed and the cards never fight over blending order)
        if (framebuffer != samplesFb && partKind.isNotEmpty()) { samplesNow = gl.getInteger(GL.SAMPLES); samplesFb = framebuffer }
        val msaa = partKind.isNotEmpty() && samplesNow > 1
        for (i in partKind.indices) {
            val hair = partKind[i] == Part.Kind.HAIR.ordinal
            val slot = if (!hair) 0 else if (msaa) 1 else 2
            val u = uPart[slot]
            gl.useProgram(when (slot) { 0 -> progEye; 1 -> progHair; else -> progHairCut })
            gl.uniformMatrix4fv(u[SurfaceU.VP], vp, 0)
            gl.uniformMatrix4fv(u[SurfaceU.MODEL], partM, 16 * i)
            gl.uniform3f(u[SurfaceU.EYE], eye[0], eye[1], eye[2])
            gl.uniform3fv(u[SurfaceU.SH], 9, sh)
            gl.uniform1f(u[SurfaceU.EXPOSURE], look.exposure * BODY_EXPOSURE)
            gl.uniform1f(u[SurfaceU.ENV_LOD], envMaxLod)
            gl.activeTexture(GL.TEXTURE0); gl.bindTexture(GL.TEXTURE_2D, partTex[i]); gl.uniform1i(u[SurfaceU.ALBEDO], 0)
            gl.uniform1i(u[SurfaceU.ENV], 1)
            gl.uniform3f(u[SurfaceU.KEY_DIR], keyDir[0], keyDir[1], keyDir[2])
            gl.uniform3f(u[SurfaceU.KEY_COL], keyCol[0], keyCol[1], keyCol[2])
            gl.uniform1f(u[SurfaceU.AMBIENT], AMBIENT)
            gl.uniform3f(u[SurfaceU.FILL_DIR], fillDir[0], fillDir[1], fillDir[2])
            gl.uniform3f(u[SurfaceU.FILL_COL], fillCol[0], fillCol[1], fillCol[2])
            if (hair) {
                gl.uniform3f(u[SurfaceU.MAT], HAIR_ROUGHNESS, HAIR_SPECULAR, 1f)
                gl.uniform2f(u[SurfaceU.TEX_SIZE], partTexSize[i], partTexSize[i])
                gl.uniform3f(u[SurfaceU.CENTER], hairCenter[0], hairCenter[1], hairCenter[2])
                HairSag.axisAngle(partM, 16 * i, sag)
                gl.uniform4f(u[SurfaceU.SAG], sag[0], sag[1], sag[2], sag[3])
                gl.disable(GL.CULL_FACE)
                if (msaa) gl.enable(GL.SAMPLE_ALPHA_TO_COVERAGE)
                // the window keeps alpha 1: coverage only blends colour
                gl.colorMask(true, true, true, false)
            } else {
                gl.uniform3f(u[SurfaceU.MAT], EYE_ROUGHNESS, EYE_SPECULAR, EYE_DIFFUSE)
                gl.enable(GL.CULL_FACE); gl.frontFace(if (partCcw[i]) GL.CCW else GL.CW)
            }
            gl.bindVertexArray(partVao[i])
            gl.drawElements(GL.TRIANGLES, partCount[i], GL.UNSIGNED_SHORT, 0)
            if (hair) {
                gl.disable(GL.SAMPLE_ALPHA_TO_COVERAGE)
                gl.colorMask(true, true, true, true)
                gl.enable(GL.CULL_FACE)
            }
        }
        gl.bindVertexArray(0)
        gl.activeTexture(GL.TEXTURE0)
    }

    /** The dumbbell(s): the eye program's plain lit surface (steel handle, rubber heads), two-sided. */
    private fun drawProps() {
        if (body.propCount > 0 && propAll > 0) {
            val u = uPart[0]
            gl.useProgram(progEye)
            gl.disable(GL.CULL_FACE)
            gl.uniformMatrix4fv(u[SurfaceU.VP], vp, 0)
            gl.uniform3f(u[SurfaceU.EYE], eye[0], eye[1], eye[2])
            gl.uniform3fv(u[SurfaceU.SH], 9, sh)
            gl.uniform1f(u[SurfaceU.EXPOSURE], lookExposure * BODY_EXPOSURE)
            gl.uniform1f(u[SurfaceU.ENV_LOD], envMaxLod)
            gl.uniform1i(u[SurfaceU.ALBEDO], 0)
            gl.uniform1i(u[SurfaceU.ENV], 1)
            gl.uniform3f(u[SurfaceU.KEY_DIR], keyDir[0], keyDir[1], keyDir[2])
            gl.uniform3f(u[SurfaceU.KEY_COL], keyCol[0], keyCol[1], keyCol[2])
            gl.uniform1f(u[SurfaceU.AMBIENT], AMBIENT)
            gl.uniform3f(u[SurfaceU.FILL_DIR], fillDir[0], fillDir[1], fillDir[2])
            gl.uniform3f(u[SurfaceU.FILL_COL], fillCol[0], fillCol[1], fillCol[2])
            gl.activeTexture(GL.TEXTURE0 + 1); gl.bindTexture(GL.TEXTURE_CUBE_MAP, texEnv)
            gl.bindVertexArray(vaoProp)
            for (n in 0 until body.propCount) {
                gl.uniformMatrix4fv(u[SurfaceU.MODEL], body.propM, 16 * n)
                var first = 0
                for (g in propMat.indices) {
                    gl.activeTexture(GL.TEXTURE0)
                    if (propMat[g] == KProp.Material.STEEL.ordinal) {
                        gl.bindTexture(GL.TEXTURE_2D, texSteel); gl.uniform3f(u[SurfaceU.MAT], 0.32f, 1.0f, 1.0f)
                    } else {
                        // rubber with a little sheen, so the flat hex faces and their edges catch the key (UI critique 11)
                        gl.bindTexture(GL.TEXTURE_2D, texRubber); gl.uniform3f(u[SurfaceU.MAT], 0.48f, 0.7f, 1.0f)
                    }
                    gl.drawElements(GL.TRIANGLES, propGroupSize[g], GL.UNSIGNED_SHORT, 2 * first)
                    first += propGroupSize[g]
                }
            }
        }
    }

    /**
     * Loads the muscles layer bound to this body's LOD ([KMuscles.checkSkin]), or removes it (null). GL thread, after
     * [setup]. Muscles mode shows it once [showMuscles] is on.
     */
    fun setMuscles(m: KMuscles?) {
        releaseMuscles()
        body.attachMuscles(m)
        if (m == null) return
        val n = m.vertexCount
        muscleKinds = CharArray(m.groups.size) { m.kinds[it] }
        vaoMuscle = gl.genVertexArray(); gl.bindVertexArray(vaoMuscle)
        muscleDyn = ByteBuffer.allocateDirect(6 * 4 * n).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vboMuscleDyn = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboMuscleDyn)
        gl.bufferData(GL.ARRAY_BUFFER, 6 * 4 * n, null, GL.STREAM_DRAW)
        gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 3, GL.FLOAT, false, 24, 0)
        gl.enableVertexAttribArray(1); gl.vertexAttribPointer(1, 3, GL.FLOAT, false, 24, 12)
        // static, 8 bytes a vertex: sRGB colour (3, normalised), group (1), source layer (1), padding (3)
        val st = ByteBuffer.allocateDirect(8 * n).order(ByteOrder.nativeOrder())
        for (i in 0 until n) {
            st.put(m.colour[3 * i]); st.put(m.colour[3 * i + 1]); st.put(m.colour[3 * i + 2]); st.put(m.group[i])
            st.put(m.layer(i).toByte()); st.put(0); st.put(0); st.put(0)
        }
        st.flipped()
        vboMuscleStatic = gl.genBuffer(); gl.bindBuffer(GL.ARRAY_BUFFER, vboMuscleStatic)
        gl.bufferData(GL.ARRAY_BUFFER, 8 * n, st, GL.STATIC_DRAW)
        gl.enableVertexAttribArray(2); gl.vertexAttribPointer(2, 3, GL.UNSIGNED_BYTE, true, 8, 0)
        gl.enableVertexAttribArray(3); gl.vertexAttribPointer(3, 1, GL.UNSIGNED_BYTE, false, 8, 3)
        gl.enableVertexAttribArray(4); gl.vertexAttribPointer(4, 1, GL.UNSIGNED_BYTE, false, 8, 4)
        val ix = ByteBuffer.allocateDirect(2 * m.indices.size).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (x in m.indices) ix.put(x.toShort())
        ix.flipped()
        iboMuscle = gl.genBuffer(); gl.bindBuffer(GL.ELEMENT_ARRAY_BUFFER, iboMuscle)
        gl.bufferData(GL.ELEMENT_ARRAY_BUFFER, 2 * m.indices.size, ix, GL.STATIC_DRAW)
        gl.bindVertexArray(0)
        muscleVerts = n; muscleIndexCount = m.indices.size
        setHighlight(FloatArray(0))
        poseValid = false
    }

    /**
     * The move's highlight per group (the pack's order, [app.klabs.kinetry.core.human3d.MuscleMap.levelsFor]): 1 main,
     * 0.5 helper, 0 unlit. Bones and fill never grey out.
     */
    fun setHighlight(perGroup: FloatArray) {
        levels.fill(0f)
        var any = false
        for (g in 0 until minOf(muscleKinds.size, levels.size)) {
            val l = if (g < perGroup.size) perGroup[g] else 0f
            levels[g] = if (muscleKinds[g] != 'm') -1f else l
            if (muscleKinds[g] == 'm' && l > 0f) any = true
        }
        anyLit = if (any) 1f else 0f
    }

    private fun releaseMuscles() {
        if (vaoMuscle != 0) gl.deleteVertexArray(vaoMuscle)
        for (b in intArrayOf(vboMuscleDyn, vboMuscleStatic, iboMuscle)) if (b != 0) gl.deleteBuffer(b)
        vaoMuscle = 0; vboMuscleDyn = 0; vboMuscleStatic = 0; iboMuscle = 0; muscleVerts = 0; muscleIndexCount = 0
        muscleDyn = null
    }

    private fun drawMuscles() {
        // the meshes wind counter-clockwise outward (glTF); two-sided, back faces lit as their front would be
        gl.disable(GL.CULL_FACE); gl.frontFace(GL.CCW)
        gl.useProgram(progMuscle)
        val u = uMu
        gl.uniformMatrix4fv(u[MuscleU.VP], vp, 0)
        gl.uniformMatrix4fv(u[MuscleU.MODEL], IDENTITY, 0)
        gl.uniform3f(u[MuscleU.EYE], eye[0], eye[1], eye[2])
        gl.uniform3fv(u[MuscleU.SH], 9, sh)
        gl.uniform1f(u[MuscleU.EXPOSURE], lookExposure * BODY_EXPOSURE)
        gl.uniform1f(u[MuscleU.ENV_LOD], envMaxLod)
        gl.uniform1i(u[MuscleU.ENV], 1)
        gl.uniform3f(u[MuscleU.MAT], MUSCLE_ROUGHNESS, MUSCLE_SPECULAR, 1f)
        gl.uniform3f(u[MuscleU.KEY_DIR], keyDir[0], keyDir[1], keyDir[2])
        gl.uniform3f(u[MuscleU.KEY_COL], keyCol[0], keyCol[1], keyCol[2])
        gl.uniform1f(u[MuscleU.AMBIENT], MUSCLE_AMBIENT)
        gl.uniform3f(u[MuscleU.FILL_DIR], fillDir[0], fillDir[1], fillDir[2])
        gl.uniform3f(u[MuscleU.FILL_COL], fillCol[0], fillCol[1], fillCol[2])
        gl.uniform4fv(u[MuscleU.LEVEL], Shaders.MUSCLE_SLOTS, levels)
        gl.uniform1f(u[MuscleU.ANY_LIT], anyLit)
        gl.uniform3f(u[MuscleU.HIGHLIGHT], HIGHLIGHT[0], HIGHLIGHT[1], HIGHLIGHT[2])
        gl.uniform3f(u[MuscleU.ALSO], ALSO[0], ALSO[1], ALSO[2])
        gl.bindVertexArray(vaoMuscle)
        gl.drawElements(GL.TRIANGLES, muscleIndexCount, GL.UNSIGNED_SHORT, 0)
    }

    private var lookExposure = 1f

    /** The glass skin's uniforms (the body's own, plus nothing): textures stay on the units the body bound. */
    private fun skinUniforms(u: IntArray, look: Look) {
        gl.uniformMatrix4fv(u[MuscleU.VP], vp, 0)
        gl.uniformMatrix4fv(u[MuscleU.MODEL], IDENTITY, 0)
        gl.uniform3f(u[MuscleU.EYE], eye[0], eye[1], eye[2])
        gl.uniform3fv(u[MuscleU.SH], 9, sh)
        gl.uniform3f(u[MuscleU.TONE], tone[0], tone[1], tone[2])
        gl.uniform3f(u[MuscleU.SKIN], skinLin[0], skinLin[1], skinLin[2])
        gl.uniform3f(u[MuscleU.MAT], 0.6f, 1f, 1f)
        gl.uniform1f(u[MuscleU.EXPOSURE], look.exposure * BODY_EXPOSURE)
        gl.uniform1f(u[MuscleU.ENV_LOD], envMaxLod)
        gl.uniform1i(u[MuscleU.ALBEDO], 0); gl.uniform1i(u[MuscleU.ENV], 1); gl.uniform1i(u[MuscleU.MASK], 2); gl.uniform1i(u[MuscleU.AO], 4)
        gl.uniform3f(u[MuscleU.KEY_DIR], keyDir[0], keyDir[1], keyDir[2])
        gl.uniform3f(u[MuscleU.KEY_COL], keyCol[0], keyCol[1], keyCol[2])
        gl.uniform1f(u[MuscleU.AMBIENT], AMBIENT)
        gl.uniform3f(u[MuscleU.FILL_DIR], fillDir[0], fillDir[1], fillDir[2])
        gl.uniform3f(u[MuscleU.FILL_COL], fillCol[0], fillCol[1], fillCol[2])
    }

    /** Uniform slots of the muscles and glass-skin programs. */
    private object MuscleU {
        const val VP = 0; const val MODEL = 1; const val EYE = 2; const val SH = 3; const val EXPOSURE = 4; const val ENV_LOD = 5
        const val ALBEDO = 6; const val ENV = 7; const val MAT = 8; const val KEY_DIR = 9; const val KEY_COL = 10; const val AMBIENT = 11
        const val FILL_DIR = 12; const val FILL_COL = 13; const val TONE = 14; const val SKIN = 15; const val MASK = 16; const val AO = 17
        const val LEVEL = 18; const val ANY_LIT = 19; const val HIGHLIGHT = 20; const val ALSO = 21
        const val N = 22
        val NAMES = arrayOf(
            "uViewProj", "uModel", "uEye", "uSh", "uExposure", "uEnvMaxLod", "uAlbedo", "uEnv", "uMat", "uKeyDir", "uKeyCol",
            "uAmbient", "uFillDir", "uFillCol", "uTone", "uSkinPaint", "uMask", "uAo", "uLevel", "uAnyLit", "uHighlight", "uAlso",
        )
    }

    private val nameHit = FloatArray(3)
    private val pickSag = FloatArray(4)

    /** The ray (rayO, rayD) against part [i] as drawn: the hair bent by gravity like its vertex shader (HairSag). */
    private fun partHit(i: Int): Float {
        if (partKind[i] != Part.Kind.HAIR.ordinal) return body.raycastPart(i, rayO, rayD)
        body.partMatrix(i, partM, 16 * i)
        HairSag.axisAngle(partM, 16 * i, pickSag)
        return body.raycastPart(i, rayO, rayD, pickSag, hairCenter)
    }

    /** A single tap in Muscles mode: the muscle under the finger, named through [OrbitCamera.onNamed]. */
    private fun nameAt(camera: OrbitCamera) {
        camera.ray(camera.nameX, camera.nameY, rayO, rayD)
        camera.nameDone()
        val cb = camera.onNamed ?: return
        if (!musclesShown) return
        // the glass skin's opaque parts (head, hands, feet) hide what is under them
        val onBody = body.raycast(rayO, rayD, hit)
        val hitBody = if (onBody) hit[3] else Float.MAX_VALUE
        val onMuscle = body.raycastMuscles(rayO, rayD, nameHit)
        if (!onMuscle) { cb(-1, 0); return }
        if (onBody && hitBody < nameHit[2] && opaqueAt(hit[0].toInt(), hit[1], hit[2]) > 0.5f) { cb(-1, 0); return }
        // the hair cards and eyes are opaque too: a tap on the ponytail over the back names nothing
        for (i in partKind.indices) { val d = partHit(i); if (d >= 0f && d < nameHit[2]) { cb(-1, 0); return } }
        cb(nameHit[0].toInt(), nameHit[1].toInt())
    }

    private var opaque = FloatArray(0)

    private fun opaqueAt(tri: Int, u: Float, v: Float): Float {
        val ix = body.mesh.indices
        return (1 - u - v) * opaque[ix[3 * tri]] + u * opaque[ix[3 * tri + 1]] + v * opaque[ix[3 * tri + 2]]
    }

    /** Per skin vertex: 1 on the head, hands and feet (contact segment 0), blended over a few edges into the glass. */
    private fun opaqueSkin(m: KMesh): FloatArray {
        val n = m.vertexCount
        var o = FloatArray(n) { if (m.segments[it].toInt() == 0) 1f else 0f }
        val sum = FloatArray(n); val cnt = IntArray(n)
        val ix = m.indices
        repeat(OPAQUE_BLEND_ROUNDS) {
            sum.fill(0f); cnt.fill(0)
            for (t in 0 until ix.size / 3) for (e in 0 until 3) {
                val a = ix[3 * t + e]; val b = ix[3 * t + (e + 1) % 3]
                sum[a] += o[b]; cnt[a]++; sum[b] += o[a]; cnt[b]++
            }
            o = FloatArray(n) { if (cnt[it] > 0) 0.5f * o[it] + 0.5f * sum[it] / cnt[it] else o[it] }
        }
        for (i in 0 until n) o[i] = smooth(0.15f, 0.85f, o[i])
        opaque = o
        return o
    }

    private val rayO = FloatArray(3)
    private val rayD = FloatArray(3)
    /** Hit test: triangle, u, v, distance. */
    private val hit = FloatArray(4)

    /**
     * A double-tap (M2 zoom focus): the ray through the tap hits the posed body → glide to that part at 3× and follow
     * it, unless it is the part already in focus (then back to the default view); a tap off the body resets.
     */
    private fun pick(camera: OrbitCamera) {
        val instant = camera.pickInstant
        camera.ray(camera.pickX, camera.pickY, rayO, rayD)
        camera.pickDone()
        val onBody = body.raycast(rayO, rayD, hit)
        // the hair cards and eyes count as the head (a tap on the ponytail or the crown zooms to the face: S4)
        var partDist = Float.MAX_VALUE
        for (i in partKind.indices) { val d = partHit(i); if (d in 0f..partDist) partDist = d }
        val onPart = partDist < Float.MAX_VALUE && (!onBody || partDist < hit[3])
        if (!onBody && !onPart) { camera.reset(instant); return }
        val tri: Int; val u: Float; val v: Float; val seg: Int; val t: Float
        if (onPart) {
            // the focus point of a head segment is the head's middle, whatever skin point carries it
            tri = if (onBody) hit[0].toInt() else 0; u = 0f; v = 0f; seg = HEAD_SEGMENT; t = 1f
        } else {
            tri = hit[0].toInt(); u = hit[1]; v = hit[2]
            body.surfacePoint(tri, u, v, 0f, hit)
            body.nearestSegment(hit[0], hit[1], hit[2], segHit)
            seg = segHit[0].toInt(); t = segHit[1]
        }
        focusPoint(tri, u, v, seg, t, hit)
        if (camera.zoom > 1.5f || camera.followTri >= 0) {
            // the same part again: within 12 cm of where the camera looks now
            val dx = hit[0] - camera.cx - camera.offX; val dy = hit[1] - camera.cy - camera.offY; val dz = hit[2] - camera.cz - camera.offZ
            if (dx * dx + dy * dy + dz * dz < SAME_PART * SAME_PART) { camera.reset(instant); return }
        }
        val head = PosedBody.isHead(seg)
        camera.focusOn(tri, u, v, seg, t, if (head) OrbitCamera.FOCUS_ZOOM else OrbitCamera.PART_ZOOM, instant)
    }

    private val segHit = FloatArray(2)
    private val anchor = FloatArray(3)

    /**
     * The point a focus turns round: the tapped skin point pulled [FOCUS_PULL] of the way to its place on the
     * skeleton (the limb's middle); on the head, the head's middle itself. Into [out].
     */
    private fun focusPoint(tri: Int, u: Float, v: Float, seg: Int, t: Float, out: FloatArray) {
        body.surfacePoint(tri, u, v, 0f, out)
        body.segmentPoint(seg, t, anchor)
        val k = if (PosedBody.isHead(seg)) 1f else FOCUS_PULL
        for (i in 0 until 3) out[i] += (anchor[i] - out[i]) * k
    }

    private fun upload(k: Ktx1, srgb: Boolean): Int {
        val t = gl.genTexture()
        gl.bindTexture(GL.TEXTURE_2D, t)
        val fmt = if (srgb) k.srgbFormat else k.internalFormat
        for (lv in k.levels.indices) {
            gl.compressedTexImage2D(GL.TEXTURE_2D, lv, fmt, maxOf(1, k.width shr lv), maxOf(1, k.height shr lv), k.levels[lv])
        }
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MIN_FILTER, GL.LINEAR_MIPMAP_LINEAR)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MAG_FILTER, GL.LINEAR)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_S, GL.CLAMP_TO_EDGE)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_T, GL.CLAMP_TO_EDGE)
        return t
    }

    /** Uniform slots shared by the eye and hair programs. */
    private object SurfaceU {
        const val VP = 0; const val MODEL = 1; const val EYE = 2; const val SH = 3; const val EXPOSURE = 4; const val ENV_LOD = 5
        const val ALBEDO = 6; const val ENV = 7; const val MAT = 8; const val TEX_SIZE = 9; const val CENTER = 10
        const val KEY_DIR = 11; const val KEY_COL = 12; const val AMBIENT = 13; const val FILL_DIR = 14; const val FILL_COL = 15
        const val SAG = 16
        const val N = 17
        val NAMES = arrayOf(
            "uViewProj", "uModel", "uEye", "uSh", "uExposure", "uEnvMaxLod", "uAlbedo", "uEnv", "uMat", "uTexSize", "uCenter",
            "uKeyDir", "uKeyCol", "uAmbient", "uFillDir", "uFillCol", "uSag",
        )
    }

    /** Throws [RenderException] if GL reports an error (the watchdog's check). */
    fun checkError(where: String) {
        val e = gl.getError()
        if (e != GL.NO_ERROR) {
            // drain the queue so the next check sees new errors only
            var n = 0
            while (gl.getError() != GL.NO_ERROR && n++ < 16) Unit
            throw RenderException("GL error 0x${e.toString(16)} at $where")
        }
    }

    /** Deletes every GL object (the context may already be gone: then this does nothing harmful). */
    fun release() {
        if (!ready) return
        ready = false
        releaseMuscles()
        for (p in intArrayOf(progBody, progEye, progHair, progHairCut, progShadow, progBlur, progFloor, progBack, progMuscle, progXray, progDepth)) gl.deleteProgram(p)
        for (b in intArrayOf(vboDyn, vboUv, ibo, vboFloor, vboProp, iboProp, vboOpaque) + partBuf) gl.deleteBuffer(b)
        for (v in intArrayOf(vaoBody, vaoFloor, vaoEmpty, vaoProp) + partVao) gl.deleteVertexArray(v)
        for (t in intArrayOf(texAlbedo, texMask, texAo, texEnv, texShadow[0], texShadow[1], texSteel, texRubber) + partTex) gl.deleteTexture(t)
        if (texNormal != 0) gl.deleteTexture(texNormal)
        texNormal = 0
        for (f in fboShadow) gl.deleteFramebuffer(f)
    }

    private fun locations() {
        fun u(p: Int, n: String) = gl.getUniformLocation(p, n)
        uBodyVP = u(progBody, "uViewProj"); uBodyEye = u(progBody, "uEye"); uBodySh = u(progBody, "uSh")
        uBodyTone = u(progBody, "uTone"); uBodySkin = u(progBody, "uSkinPaint"); uBodyExp = u(progBody, "uExposure"); uBodyLod = u(progBody, "uEnvMaxLod")
        uBodyAlbedo = u(progBody, "uAlbedo"); uBodyEnv = u(progBody, "uEnv"); uBodyModel = u(progBody, "uModel")
        uBodyMat = u(progBody, "uMat"); uBodyMask = u(progBody, "uMask"); uBodyNormal = u(progBody, "uNormal")
        uBodyAo = u(progBody, "uAo"); uBodyKeyDir = u(progBody, "uKeyDir"); uBodyKeyCol = u(progBody, "uKeyCol"); uBodyAmbient = u(progBody, "uAmbient")
        uBodyFillDir = u(progBody, "uFillDir"); uBodyFillCol = u(progBody, "uFillCol")
        for ((k, prog) in intArrayOf(progEye, progHair, progHairCut).withIndex()) for (j in 0 until SurfaceU.N) uPart[k][j] = u(prog, SurfaceU.NAMES[j])
        uShLight = u(progShadow, "uLight"); uShRect = u(progShadow, "uRect"); uShModel = u(progShadow, "uModel")
        uBlurSrc = u(progBlur, "uSrc"); uBlurStep = u(progBlur, "uStep")
        uFlVP = u(progFloor, "uViewProj"); uFlY = u(progFloor, "uFloorY"); uFlShadow = u(progFloor, "uShadow")
        uFlRect = u(progFloor, "uRect"); uFlStrength = u(progFloor, "uShadowStrength"); uFlContact = u(progFloor, "uContact")
        uFlViewport = u(progFloor, "uViewport"); uFlTop = u(progFloor, "uTop"); uFlBottom = u(progFloor, "uBottom")
        uBkViewport = u(progBack, "uViewport"); uBkTop = u(progBack, "uTop"); uBkBottom = u(progBack, "uBottom")
        for (j in 0 until MuscleU.N) { uMu[j] = u(progMuscle, MuscleU.NAMES[j]); uXr[j] = u(progXray, MuscleU.NAMES[j]) }
        uDpVP = u(progDepth, "uViewProj"); uDpModel = u(progDepth, "uModel")
    }

    private fun program(vs: String, fs: String, name: String): Int {
        fun shader(type: Int, src: String): Int {
            val s = gl.createShader(type)
            if (s == 0) throw RenderException("$name: createShader failed")
            gl.shaderSource(s, src)
            gl.compileShader(s)
            if (!gl.getShaderCompiled(s)) {
                val log = gl.getShaderInfoLog(s)
                gl.deleteShader(s)
                throw RenderException("$name ${if (type == GL.VERTEX_SHADER) "vertex" else "fragment"} shader: ${log.take(400)}")
            }
            return s
        }
        val v = shader(GL.VERTEX_SHADER, vs)
        val f = shader(GL.FRAGMENT_SHADER, fs)
        val p = gl.createProgram()
        gl.attachShader(p, v); gl.attachShader(p, f)
        gl.linkProgram(p)
        gl.deleteShader(v); gl.deleteShader(f)
        if (!gl.getProgramLinked(p)) {
            val log = gl.getProgramInfoLog(p)
            gl.deleteProgram(p)
            throw RenderException("$name link: ${log.take(400)}")
        }
        return p
    }

    /** A 1x1 one-channel texture of [value] (0..255). */
    private fun flat(value: Int): Int = gl.genTexture().also {
        gl.bindTexture(GL.TEXTURE_2D, it)
        val z = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        z.put(0, value.toByte())
        gl.texImage2D(GL.TEXTURE_2D, 0, GL.R8, 1, 1, GL.RED, GL.UNSIGNED_BYTE, z)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MIN_FILTER, GL.NEAREST)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MAG_FILTER, GL.NEAREST)
    }

    /** A 1x1 linear RGBA texture of [c] (0..1). */
    private fun flatRgb(c: FloatArray): Int = gl.genTexture().also {
        gl.bindTexture(GL.TEXTURE_2D, it)
        val z = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        for (k in 0 until 3) z.put(k, (c[k] * 255f + 0.5f).toInt().toByte())
        z.put(3, 255.toByte())
        gl.texImage2D(GL.TEXTURE_2D, 0, GL.RGBA8, 1, 1, GL.RGBA, GL.UNSIGNED_BYTE, z)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MIN_FILTER, GL.NEAREST)
        gl.texParameteri(GL.TEXTURE_2D, GL.TEXTURE_MAG_FILTER, GL.NEAREST)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    companion object {
        const val SHADOW_SIZE = 256
        const val SHADOW_HALF = 2.2f
        const val BLUR_SPACING = 1.6f
        const val FIT_SAMPLES = 24
        const val FLOOR = 40f
        /** A hair below the soles, so the planted soles never fight the floor for depth. */
        const val FLOOR_Y = -0.0015f
        /** How far a focus moves from the tapped skin to the limb's middle (1 = the bone). */
        const val FOCUS_PULL = 0.8f
        /** A double-tap this close (metres) to the point in focus means "zoom back out". */
        const val SAME_PART = 0.12f
        /** [PosedBody.SEGMENTS]' head → head-middle segment: where a tap on the hair or eyes focuses. */
        const val HEAD_SEGMENT = 5
        const val KEY_YAW = 30f
        const val KEY_ELEVATION = 62f
        /** Share of the probe's ambient kept under the key (UI critique 1: the body read flat and washed out). */
        const val AMBIENT = 0.22f
        /** Key over the ambient fill it leaves, facing the key (about 4.5:1; the probe's own light still fills). */
        const val KEY_RATIO = 4.5f
        /** The key's shading direction: 45° to the body's front-left, 35° up (form on the face, a terminator on the limbs). */
        const val KEY_SHADE_YAW = 45f
        const val KEY_SHADE_ELEVATION = 35f
        /** A cool fill from behind the other side (0.3 of the key), so the back and the far side keep their shape. */
        const val FILL_YAW = -140f
        const val FILL_ELEVATION = 25f
        const val FILL_RATIO = 0.3f
        /** The dumbbell's colours (linear): brushed steel handle, dark rubber heads (not black: they read on the dark stage). */
        private val STEEL = floatArrayOf(0.30f, 0.31f, 0.33f)
        private val RUBBER = floatArrayOf(0.075f, 0.075f, 0.082f)
        private val FILL_TINT = floatArrayOf(0.92f, 0.97f, 1.05f)
        /** The body's exposure under the key (the lit side stays below the tone map's shoulder: UI critique 1). */
        const val BODY_EXPOSURE = 0.82f
        /** Warm white, as the studio's softbox. */
        private val KEY_TINT = floatArrayOf(1.0f, 0.97f, 0.92f)
        /** Height at which an ankle / toe / wrist point starts and stops darkening the floor, and the blob radius. */
        private val CONTACT_ANKLE = floatArrayOf(0.09f, 0.22f, 0.075f)
        private val CONTACT_TOE = floatArrayOf(0.04f, 0.16f, 0.055f)
        private val CONTACT_HAND = floatArrayOf(0.05f, 0.15f, 0.06f)

        private val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        /**
         * Hair cards: matte, low specular (flat cards show plates under a sharp highlight; v2/v3 pack notes). The
         * shader also rounds their normals toward the head's centre and fades the grazing rim.
         */
        const val HAIR_ROUGHNESS = 0.78f
        const val HAIR_SPECULAR = 0.22f

        /**
         * The head's centre in bind space (the body faces +Z, y up): 2 cm above and 8.5 cm behind the eyes' centroid
         * (a head is about 19 cm deep, the eyes sit at its front); with no eyes, the middle of the hair's box.
         */
        fun headCenter(parts: List<Part>, out: FloatArray) {
            val eyes = parts.firstOrNull { it.kind == Part.Kind.EYES }?.mesh
            if (eyes != null && eyes.vertexCount > 0) {
                var x = 0.0; var y = 0.0; var z = 0.0
                for (i in 0 until eyes.vertexCount) { x += eyes.positions[3 * i]; y += eyes.positions[3 * i + 1]; z += eyes.positions[3 * i + 2] }
                val n = eyes.vertexCount.toDouble()
                out[0] = (x / n).toFloat(); out[1] = (y / n).toFloat() + 0.02f; out[2] = (z / n).toFloat() - 0.085f
                return
            }
            val hair = parts.firstOrNull { it.kind == Part.Kind.HAIR }?.mesh ?: run { out.fill(0f); return }
            for (k in 0 until 3) {
                var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
                for (i in 0 until hair.vertexCount) { val c = hair.positions[3 * i + k]; if (c < lo) lo = c; if (c > hi) hi = c }
                out[k] = ((lo + hi) / 2).toFloat()
            }
        }
        /** Muscles mode: wet-ish muscle (some sheen), more ambient so the deep red keeps its form, the highlight's colour (linear). */
        const val MUSCLE_ROUGHNESS = 0.42f
        const val MUSCLE_SPECULAR = 0.6f
        const val MUSCLE_AMBIENT = 0.34f
        /** Main (level 1): deep saturated orange, display #E78227 flat. */
        val HIGHLIGHT = floatArrayOf(0.80f, 0.22f, 0.02f)
        /**
         * Also (level 0.5): light peach, display #FFC58A flat: lighter than Main by more than 15 L* (UI critique M4 #1)
         * and more saturated than the ivory bones, so it reads as "lit, less" and never as bone.
         */
        val ALSO = floatArrayOf(1.0f, 0.558f, 0.254f)
        /** Rounds of blur from the opaque head, hands and feet into the glass skin (about 2–3 cm). */
        const val OPAQUE_BLEND_ROUNDS = 4
        /** Eyes: glossy (the catchlight), and a little less diffuse light (the lids shade them). */
        const val EYE_ROUGHNESS = 0.12f
        const val EYE_DIFFUSE = 0.85f
        /** Less of the room in the eyes (they read glassy and stuck on); the key adds one small catchlight. */
        const val EYE_SPECULAR = 0.55f

        /** The Light tone's skin, linear (sRGB about 225, 180, 152): the swatch and the target every tone scales. */
        val SKIN_BASE_LIN = floatArrayOf(0.75f, 0.46f, 0.31f)

        fun srgbToLinear(c: Float): Float = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

        /** The four skin tones (R6), linear multipliers of [SKIN_BASE_LIN]: Light, Medium, Brown, Deep. */
        val SKIN_TONES = arrayOf(
            floatArrayOf(1f, 1f, 1f),
            floatArrayOf(0.74f, 0.57f, 0.45f),
            floatArrayOf(0.40f, 0.25f, 0.175f),
            floatArrayOf(0.17f, 0.10f, 0.075f),
        )
    }
}
