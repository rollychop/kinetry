package app.klabs.kinetry.core.render3d

import java.nio.Buffer

/**
 * The thin slice of OpenGL ES 3.0 the 3D human renderer uses (R11b). The app implements it over
 * `android.opengl.GLES30`; the golden-image tests implement it over LWJGL on Mesa llvmpipe (tools/render-test, never
 * in the APK). So the goldens run the same renderer code and the same GLSL the phone runs.
 *
 * Buffers passed in must be direct and native-order. Names follow GL; ids are plain ints (0 = none).
 */
interface Gles {
    fun getError(): Int
    fun getString(name: Int): String?
    fun getInteger(name: Int): Int

    fun createShader(type: Int): Int
    fun shaderSource(shader: Int, source: String)
    fun compileShader(shader: Int)
    fun getShaderCompiled(shader: Int): Boolean
    fun getShaderInfoLog(shader: Int): String
    fun deleteShader(shader: Int)
    fun createProgram(): Int
    fun attachShader(program: Int, shader: Int)
    fun linkProgram(program: Int)
    fun getProgramLinked(program: Int): Boolean
    fun getProgramInfoLog(program: Int): String
    fun deleteProgram(program: Int)
    fun useProgram(program: Int)
    fun getUniformLocation(program: Int, name: String): Int

    fun uniform1i(loc: Int, v: Int)
    fun uniform1f(loc: Int, v: Float)
    fun uniform2f(loc: Int, x: Float, y: Float)
    fun uniform3f(loc: Int, x: Float, y: Float, z: Float)
    fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float)
    /** [count] vec3 values from [v] starting at 0. */
    fun uniform3fv(loc: Int, count: Int, v: FloatArray)
    /** [count] vec4 values from [v] starting at 0. */
    fun uniform4fv(loc: Int, count: Int, v: FloatArray)
    /** One column-major mat4 from [m] at [offset]. */
    fun uniformMatrix4fv(loc: Int, m: FloatArray, offset: Int)

    fun genBuffer(): Int
    fun deleteBuffer(id: Int)
    fun bindBuffer(target: Int, id: Int)
    /** Allocates [size] bytes and fills them from [data] (its position..limit), or leaves them undefined if null. */
    fun bufferData(target: Int, size: Int, data: Buffer?, usage: Int)
    fun bufferSubData(target: Int, offset: Int, size: Int, data: Buffer)

    fun genVertexArray(): Int
    fun deleteVertexArray(id: Int)
    fun bindVertexArray(id: Int)
    fun enableVertexAttribArray(index: Int)
    fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int)

    fun genTexture(): Int
    fun deleteTexture(id: Int)
    fun activeTexture(unit: Int)
    fun bindTexture(target: Int, id: Int)
    fun texParameteri(target: Int, name: Int, value: Int)
    fun texImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, format: Int, type: Int, data: Buffer?)
    fun compressedTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, data: Buffer)

    fun genFramebuffer(): Int
    fun deleteFramebuffer(id: Int)
    fun bindFramebuffer(target: Int, id: Int)
    fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int)
    fun framebufferRenderbuffer(target: Int, attachment: Int, rbTarget: Int, renderbuffer: Int)
    fun checkFramebufferStatus(target: Int): Int
    fun genRenderbuffer(): Int
    fun deleteRenderbuffer(id: Int)
    fun bindRenderbuffer(target: Int, id: Int)
    fun renderbufferStorageMultisample(target: Int, samples: Int, internalFormat: Int, width: Int, height: Int)
    fun blitFramebuffer(x0: Int, y0: Int, x1: Int, y1: Int, dx0: Int, dy0: Int, dx1: Int, dy1: Int, mask: Int, filter: Int)

    fun viewport(x: Int, y: Int, w: Int, h: Int)
    fun clearColor(r: Float, g: Float, b: Float, a: Float)
    fun clear(mask: Int)
    fun enable(cap: Int)
    fun disable(cap: Int)
    fun depthFunc(func: Int)
    fun depthMask(on: Boolean)
    fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean)
    fun cullFace(mode: Int)
    fun frontFace(mode: Int)
    fun blendFunc(src: Int, dst: Int)
    fun blendEquation(mode: Int)
    fun drawArrays(mode: Int, first: Int, count: Int)
    fun drawElements(mode: Int, count: Int, type: Int, offset: Int)
    /** RGBA8 pixels of the bound read framebuffer into [out] (tests and posters). */
    fun readPixels(x: Int, y: Int, w: Int, h: Int, out: Buffer)
}

/** The GL ES 3.0 enum values the renderer uses (identical on every implementation). */
object GL {
    const val NO_ERROR = 0
    const val CONTEXT_LOST = 0x0507
    const val VENDOR = 0x1F00
    const val RENDERER = 0x1F01
    const val VERSION = 0x1F02
    const val MAX_SAMPLES = 0x8D57
    const val MAX_TEXTURE_SIZE = 0x0D33
    /** Samples of the bound draw framebuffer (0 or 1: no MSAA). */
    const val SAMPLES = 0x80A9

    const val VERTEX_SHADER = 0x8B31
    const val FRAGMENT_SHADER = 0x8B30

    const val ARRAY_BUFFER = 0x8892
    const val ELEMENT_ARRAY_BUFFER = 0x8893
    const val STATIC_DRAW = 0x88E4
    const val STREAM_DRAW = 0x88E0
    const val DYNAMIC_DRAW = 0x88E8

    const val FLOAT = 0x1406
    const val UNSIGNED_BYTE = 0x1401
    const val UNSIGNED_SHORT = 0x1403
    const val UNSIGNED_INT = 0x1405
    const val HALF_FLOAT = 0x140B
    const val UNSIGNED_INT_5_9_9_9_REV = 0x8C3E

    const val TEXTURE_2D = 0x0DE1
    const val TEXTURE_CUBE_MAP = 0x8513
    const val TEXTURE_CUBE_MAP_POSITIVE_X = 0x8515
    const val TEXTURE0 = 0x84C0
    const val TEXTURE_MIN_FILTER = 0x2801
    const val TEXTURE_MAG_FILTER = 0x2800
    const val TEXTURE_WRAP_S = 0x2802
    const val TEXTURE_WRAP_T = 0x2803
    const val TEXTURE_WRAP_R = 0x8072
    const val TEXTURE_BASE_LEVEL = 0x813C
    const val TEXTURE_MAX_LEVEL = 0x813D
    const val NEAREST = 0x2600
    const val LINEAR = 0x2601
    const val LINEAR_MIPMAP_LINEAR = 0x2703
    const val CLAMP_TO_EDGE = 0x812F

    const val RGB = 0x1907
    const val RGBA = 0x1908
    const val RED = 0x1903
    const val R8 = 0x8229
    const val RGBA8 = 0x8058
    const val RGB9_E5 = 0x8C3D
    const val DEPTH_COMPONENT24 = 0x81A6
    const val DEPTH_COMPONENT16 = 0x81A5
    const val COMPRESSED_RGB8_ETC2 = 0x9274
    const val COMPRESSED_SRGB8_ETC2 = 0x9275
    const val COMPRESSED_R11_EAC = 0x9270
    const val COMPRESSED_RGBA8_ETC2_EAC = 0x9278
    const val COMPRESSED_SRGB8_ALPHA8_ETC2_EAC = 0x9279

    const val FRAMEBUFFER = 0x8D40
    const val READ_FRAMEBUFFER = 0x8CA8
    const val DRAW_FRAMEBUFFER = 0x8CA9
    const val RENDERBUFFER = 0x8D41
    const val COLOR_ATTACHMENT0 = 0x8CE0
    const val DEPTH_ATTACHMENT = 0x8D00
    const val FRAMEBUFFER_COMPLETE = 0x8CD5

    const val COLOR_BUFFER_BIT = 0x4000
    const val DEPTH_BUFFER_BIT = 0x0100

    const val DEPTH_TEST = 0x0B71
    const val CULL_FACE = 0x0B44
    const val BLEND = 0x0BE2
    const val SAMPLE_ALPHA_TO_COVERAGE = 0x809E
    const val LEQUAL = 0x0203
    const val LESS = 0x0201
    const val EQUAL = 0x0202
    const val SRC_ALPHA = 0x0302
    const val ONE_MINUS_SRC_ALPHA = 0x0303
    const val BACK = 0x0405
    const val CW = 0x0900
    const val CCW = 0x0901
    const val ONE = 1
    const val ZERO = 0
    const val FUNC_ADD = 0x8006
    const val MAX = 0x8008

    const val TRIANGLES = 0x0004
    const val TRIANGLE_STRIP = 0x0005
}

// java.nio's covariant overrides (ByteBuffer.position(int): ByteBuffer, Java 9+) aren't on every Android release
// this app supports, so buffer positions go through java.nio.Buffer's own methods.
internal fun <T : Buffer> T.at(position: Int): T { (this as Buffer).position(position); return this }
internal fun <T : Buffer> T.upTo(limit: Int): T { (this as Buffer).limit(limit); return this }
internal fun <T : Buffer> T.flipped(): T { (this as Buffer).flip(); return this }
internal fun <T : Buffer> T.rewound(): T { (this as Buffer).clear(); return this }
