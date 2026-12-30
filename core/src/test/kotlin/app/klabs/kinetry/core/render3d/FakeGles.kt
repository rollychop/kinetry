package app.klabs.kinetry.core.render3d

import java.nio.Buffer

/**
 * A [Gles] that records nothing but counts: ids are handed out in order, shaders compile unless [failCompile] says
 * otherwise, and [pendingError] is returned once by [getError]. It allocates nothing per call, so the renderer's
 * per-frame allocation can be measured through it.
 */
class FakeGles : Gles {
    var next = 1
    var draws = 0
    var uploads = 0
    var uploadedBytes = 0L
    var compiled = 0
    var failCompile: (String) -> Boolean = { false }
    var pendingError = GL.NO_ERROR
    val sources = HashMap<Int, String>()
    var deleted = 0
    var boundFramebuffer = 0
    /** What GL_SAMPLES reports for the bound framebuffer. */
    var samples = 4
    var a2cOn = false
    /** Draws made while alpha-to-coverage was on. */
    var a2cDraws = 0
    /** The last uniform3f value per location (preallocated for small locations: the fake's location is the name's length). */
    val uniform3 = HashMap<Int, FloatArray>().apply { for (i in 0 until 32) put(i, FloatArray(3)) }
    private var program = 0
    var lastDrawProgram = 0
    private val attached = HashMap<Int, MutableList<Int>>()
    fun programSources(p: Int): String = attached[p].orEmpty().joinToString("\n") { sources[it].orEmpty() }

    override fun getError(): Int = pendingError.also { pendingError = GL.NO_ERROR }
    override fun getString(name: Int): String = "fake"
    override fun getInteger(name: Int) = if (name == GL.SAMPLES) samples else 4
    override fun createShader(type: Int) = next++
    override fun shaderSource(shader: Int, source: String) { sources[shader] = source }
    override fun compileShader(shader: Int) { compiled++ }
    override fun getShaderCompiled(shader: Int) = !failCompile(sources[shader].orEmpty())
    override fun getShaderInfoLog(shader: Int) = "0:1: fake compile error"
    override fun deleteShader(shader: Int) { deleted++ }
    /** Every program made, in order. */
    val programs = ArrayList<Int>()
    /** Every compressed format uploaded. */
    val compressedFormats = HashSet<Int>()
    override fun createProgram() = next++.also { programs += it }
    override fun attachShader(program: Int, shader: Int) { attached.getOrPut(program) { ArrayList() }.add(shader) }
    override fun linkProgram(program: Int) {}
    override fun getProgramLinked(program: Int) = true
    override fun getProgramInfoLog(program: Int) = ""
    override fun deleteProgram(program: Int) { deleted++ }
    override fun useProgram(program: Int) { this.program = program }
    override fun getUniformLocation(program: Int, name: String) = name.length
    override fun uniform1i(loc: Int, v: Int) {}
    override fun uniform1f(loc: Int, v: Float) {}
    override fun uniform2f(loc: Int, x: Float, y: Float) {}
    override fun uniform3f(loc: Int, x: Float, y: Float, z: Float) { uniform3[loc]?.let { it[0] = x; it[1] = y; it[2] = z } }
    override fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float) {}
    override fun uniform3fv(loc: Int, count: Int, v: FloatArray) { check(v.size >= 3 * count) }
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) { check(v.size >= 4 * count) }
    override fun uniformMatrix4fv(loc: Int, m: FloatArray, offset: Int) { check(m.size >= offset + 16) }
    override fun genBuffer() = next++
    override fun deleteBuffer(id: Int) { deleted++ }
    override fun bindBuffer(target: Int, id: Int) {}
    override fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int) {
        if (data != null) { check(data.isDirect); uploads++; uploadedBytes += size }
    }
    override fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer) { check(data.isDirect); uploads++; uploadedBytes += size }
    override fun genVertexArray() = next++
    override fun deleteVertexArray(id: Int) { deleted++ }
    override fun bindVertexArray(id: Int) {}
    override fun enableVertexAttribArray(index: Int) {}
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) {}
    override fun genTexture() = next++
    override fun deleteTexture(id: Int) { deleted++ }
    override fun activeTexture(unit: Int) {}
    override fun bindTexture(target: Int, id: Int) {}
    override fun texParameteri(target: Int, name: Int, value: Int) {}
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int, data: Buffer?) {
        if (data != null) check(data.remaining() == width * height * 4) { "texImage2D $width x $height got ${data.remaining()} bytes" }
    }
    override fun compressedTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, data: Buffer) {
        compressedFormats += internalFormat
        check(data.remaining() == Ktx1.levelBytes(internalFormat, width, height)) { "level of 0x${internalFormat.toString(16)} $width x $height" }
    }
    override fun genFramebuffer() = next++
    override fun deleteFramebuffer(id: Int) { deleted++ }
    override fun bindFramebuffer(target: Int, id: Int) { boundFramebuffer = id }
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int) {}
    override fun framebufferRenderbuffer(target: Int, attachment: Int, rbTarget: Int, renderbuffer: Int) {}
    override fun checkFramebufferStatus(target: Int) = GL.FRAMEBUFFER_COMPLETE
    override fun genRenderbuffer() = next++
    override fun deleteRenderbuffer(id: Int) { deleted++ }
    override fun bindRenderbuffer(target: Int, id: Int) {}
    override fun renderbufferStorageMultisample(target: Int, samples: Int, internalFormat: Int, width: Int, height: Int) {}
    override fun blitFramebuffer(x0: Int, y0: Int, x1: Int, y1: Int, dx0: Int, dy0: Int, dx1: Int, dy1: Int, mask: Int, filter: Int) {}
    override fun viewport(x: Int, y: Int, w: Int, h: Int) {}
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) {}
    override fun clear(mask: Int) {}
    override fun enable(cap: Int) { if (cap == GL.SAMPLE_ALPHA_TO_COVERAGE) a2cOn = true }
    override fun disable(cap: Int) { if (cap == GL.SAMPLE_ALPHA_TO_COVERAGE) a2cOn = false }
    override fun depthFunc(func: Int) {}
    override fun depthMask(on: Boolean) {}
    override fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean) {}
    override fun cullFace(mode: Int) {}
    override fun frontFace(mode: Int) {}
    override fun blendFunc(src: Int, dst: Int) {}
    override fun blendEquation(mode: Int) {}
    override fun drawArrays(mode: Int, first: Int, count: Int) { draws++ }
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) { draws++; lastDrawProgram = program; if (a2cOn) a2cDraws++ }
    override fun readPixels(x: Int, y: Int, w: Int, h: Int, out: Buffer) {}
}
